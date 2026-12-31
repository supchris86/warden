// The whole vault for Warden's tab and the background: every item type (logins, secure notes, cards, identities, SSH
// keys), custom fields, password history, attachments, folders, collections, organizations and Sends, and writing all
// of them. It uses the popup's storage and locks (coord.js), so a change made here shows in the popup, autofill and the
// page menu straight away. Ported from Warden for Android (Vault.kt, VaultWriter.kt).
import * as bw from './bw.js';
import * as cose from './cose.js';
import { withStateLock } from './coord.js';

const local = globalThis.chrome?.storage?.local, session = globalThis.chrome?.storage?.session;
const te = new TextEncoder(), td = new TextDecoder('utf-8', { ignoreBOM: true });
export const collator = new Intl.Collator(undefined, { sensitivity: 'base', numeric: true });

export const TYPES = { 1: 'Login', 2: 'Secure note', 3: 'Card', 4: 'Identity', 5: 'SSH key' };
export const IDENTITY_FIELDS = [
  ['title', 'Title'], ['firstName', 'First name'], ['middleName', 'Middle name'], ['lastName', 'Last name'],
  ['username', 'Username'], ['company', 'Company'], ['email', 'Email'], ['phone', 'Phone'],
  ['address1', 'Address'], ['address2', 'Address 2'], ['address3', 'Address 3'], ['city', 'City'],
  ['state', 'State / province'], ['postalCode', 'Postal code'], ['country', 'Country'],
  ['ssn', 'Social Security number'], ['passportNumber', 'Passport number'], ['licenseNumber', 'License number'],
];
export const FIELD = { TEXT: 0, HIDDEN: 1, BOOLEAN: 2, LINKED: 3 };

// --- accounts and keys (the same records the popup keeps) ------------------------------------------------------------

const validAccount = (a) => {
  if (!a || !/^[\w-]{1,64}$/.test(a.id) || typeof a.server !== 'string' || typeof a.email !== 'string') return false;
  try { return /^https?:$/i.test(new URL(a.server).protocol); } catch { return false; }
};
export async function accounts() {
  const { accounts: list } = await local.get('accounts');
  const seen = new Set();
  return (Array.isArray(list) ? list : []).filter((a) => validAccount(a) && !seen.has(a.id) && seen.add(a.id));
}
const keyBytes = (s) => { try { const k = typeof s === 'string' ? bw.unb64(s) : null; return bw.isKey(k) ? k : null; } catch { return null; } };
/** The account's vault key while it is unlocked, else null. */
export async function keyOf(a) {
  const k = (await session.get(`${a.id}:key`))[`${a.id}:key`];
  return keyBytes(k);
}
export const patchAccount = (id, patch) => withStateLock(async () => {
  const list = await accounts();
  await local.set({ accounts: list.map((x) => (x.id === id ? { ...x, ...patch } : x)) });
});
/** An API session for bw.api(); new tokens are saved for every window. */
export const sess = (a) => ({ server: a.server, tokens: a.tokens, onTokens: (tokens) => patchAccount(a.id, { tokens }) });

/** Master password → this account's key; stores it as the popup does (session, or on disk with Never lock). */
export async function unlock(a, password) {
  const key = await bw.unlock(password, a.email, a.kdf, a.protectedKey);
  await storeKey(a, key);
  return key;
}
export async function storeKey(a, key) {
  await withStateLock(async () => {
    const list = await accounts();
    if (!list.some((x) => x.id === a.id)) return;
    const k = bw.b64(key), { neverLock } = await local.get('neverLock');
    await local.set({ accounts: list.map((x) => { if (x.id !== a.id) return x; const c = { ...x }; if (neverLock) c.persistKey = k; else delete c.persistKey; return c; }) });
    const had = (await session.get(`${a.id}:key`))[`${a.id}:key`];
    if (had && had !== k) await session.remove(`${a.id}:list`);
    await session.set({ [`${a.id}:key`]: k });
  });
}
/** True when the master password opens this account's key (re-prompt, export, travel mode). */
export async function checkPassword(a, password) {
  const k = await bw.unlock(password, a.email, a.kdf, a.protectedKey).catch(() => null);
  const now = await keyOf(a);
  return !!k && (!now || bw.b64(k) === bw.b64(now));
}
/** Settings > Account security > Timeout action "Log out": the vault is removed from this browser (sign in again to get it
 * back). A vault with changes still waiting to go to the server is only locked, so nothing is lost. */
export async function logOut(a) {
  const p = `${a.id}:`;
  if (((await local.get(`${p}outbox`))[`${p}outbox`] || []).length) return false;
  await withStateLock(async () => {
    const list = await accounts();
    if (!list.some((x) => x.id === a.id)) return;
    await local.set({ accounts: list.filter((x) => x.id !== a.id) });
    const ids = (await local.get(`${p}ids`))[`${p}ids`];
    await local.remove([`${p}index`, `${p}index2`, `${p}index3`, `${p}index4`, `${p}index5`, `${p}eq`, `${p}ids`, `${p}profile`, `${p}full`, `${p}outbox`, `${p}travel`, `${p}pin`, `${p}bio`, `${p}genhist`,
      ...(Array.isArray(ids) ? ids : []).map((id) => `${p}c:${id}`)]);
    await session.remove([`${p}key`, `${p}list`, `${p}writes`]);
    const { used = {} } = await local.get('used');
    await local.set({ used: Object.fromEntries(Object.entries(used || {}).filter(([k]) => !k.startsWith(p))) });
  });
  return true;
}

// --- account security: devices and the master password ---------------------------------------------------------------

export const devices = async (a) => ((await bw.api(sess(a), '/devices')).data || []);
export async function removeDevice(a, id) {
  try { await bw.api(sess(a), `/devices/${id}/deactivate`, 'POST'); } catch { await bw.api(sess(a), `/devices/${id}`, 'DELETE'); }
}
/** Changes the master password: the vault key stays the same, wrapped with the new password's key. The server signs
 * every device out after it, so this one logs in again with the new password straight away (2-step login remembered
 * from the last login, when there is one). Returns false when that login needs a code. */
export async function changePassword(a, userKey, current, next, hint) {
  if (!(await checkPassword(a, current))) throw new Error('Wrong current master password');
  const oldKey = await bw.makeMasterKey(current, a.email, a.kdf), newKey = await bw.makeMasterKey(next, a.email, a.kdf);
  const key = await bw.encrypt(userKey, await bw.stretch(newKey));
  await bw.api(sess(a), '/accounts/password', 'POST', {
    masterPasswordHash: await bw.passwordHash(oldKey, current), newMasterPasswordHash: await bw.passwordHash(newKey, next),
    masterPasswordHint: hint || null, key });
  await patchAccount(a.id, { protectedKey: key });
  const { deviceId } = await local.get('deviceId');
  try {
    const r = await bw.login(a.server, a.email, next, deviceId, null, a.twoFactorToken);
    await patchAccount(a.id, { kdf: r.kdf, protectedKey: r.protectedKey, tokens: r.tokens, ...(r.twoFactorToken && { twoFactorToken: r.twoFactorToken }) });
    return true;
  } catch { return false; }
}

export async function lockAll() {
  await withStateLock(async () => {
    const list = await accounts();
    await local.set({ accounts: list.map((a) => { const c = { ...a }; delete c.persistKey; return c; }) });
    await session.clear();
  });
}

// --- reading ---------------------------------------------------------------------------------------------------------

const dec = async (s, key) => (s ? td.decode(await bw.decrypt(s, key)) : '');
const jwtSub = (token) => JSON.parse(atob(token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/'))).sub;

export async function keyring(profile, userKey) {
  const orgs = {};
  let priv = null;
  try { priv = profile?.privateKey && (await bw.decrypt(profile.privateKey, userKey)); } catch {}
  for (const o of profile?.organizations || []) if (o.key && priv) {
    try { orgs[o.id] = await bw.rsaDecrypt(o.key, priv); } catch {}
  }
  return { user: userKey, orgs, priv };
}

/** The decrypted form of a sealed (V2) item's content Map, for any item type. */
function fromSealed(content) {
  const t = content.get('typeData') || new Map(), get = (k) => t.get(k) ?? '';
  const kind = t.get('type');
  const item = { name: content.get('name') || '', notes: content.get('notes') || '', sealed: true };
  const fields = content.get('fields');
  item.fields = Array.isArray(fields) ? fields.map((f) => ({ name: f.get('name') || '', value: String(f.get('value') ?? ''), type: Number(f.get('type')) || 0, linkedId: f.get('linkedId') ?? null })) : [];
  const hist = content.get('passwordHistory');
  item.history = Array.isArray(hist) ? hist.map((h) => ({ password: h.get('password') || '', lastUsedDate: h.get('lastUsedDate') || null })) : [];
  if (kind === 'login') {
    item.type = 1;
    item.login = { username: get('username'), password: get('password'), totp: get('totp'), passwordRevisionDate: t.get('passwordRevisionDate') || null,
      uris: (t.get('uris') || []).map((u) => ({ uri: u.get('uri') || '', match: u.get('match') ?? null })), passkeys: (t.get('fido2Credentials') || []).length };
  } else if (kind === 'card') {
    item.type = 3;
    item.card = Object.fromEntries(['cardholderName', 'brand', 'number', 'expMonth', 'expYear', 'code'].map((k) => [k, String(get(k))]));
  } else if (kind === 'identity') {
    item.type = 4;
    item.identity = Object.fromEntries(IDENTITY_FIELDS.map(([k]) => [k, String(get(k))]).filter(([, v]) => v));
  } else if (kind === 'sshKey') {
    item.type = 5;
    item.ssh = { privateKey: String(get('privateKey')), publicKey: String(get('publicKey')), fingerprint: String(get('keyFingerprint') || get('fingerprint')) };
  } else item.type = 2;
  return item;
}

/** One cipher from /sync, decrypted. Never throws: an item that can't be opened comes back with problems set. */
export async function readItem(c, keys, a) {
  const base = {
    id: c.id, a, type: c.type, organizationId: c.organizationId || null, folderId: c.folderId || null,
    collectionIds: c.collectionIds || [], favorite: !!c.favorite, reprompt: c.reprompt === 1, rev: c.revisionDate, created: c.creationDate || null,
    deleted: !!c.deletedDate, deletedDate: c.deletedDate || null, archived: !!c.archivedDate, edit: c.edit !== false, viewPassword: c.viewPassword !== false,
    pending: !!c._wardenPending, raw: c, fields: [], history: [], attachments: [], problems: 0, name: '', notes: '',
  };
  const outer = c.organizationId ? keys.orgs[c.organizationId] : keys.user;
  if (!outer) return { ...base, name: 'Organization item (no key)', problems: 1, edit: false };
  let key;
  try { key = c.key ? await bw.decrypt(c.key, outer) : outer; } catch { return { ...base, name: "Item (can't decrypt its key)", problems: 1, edit: false }; }
  base.key = key;
  let problems = 0;
  const d = async (s) => { if (!s) return ''; try { return await dec(s, key); } catch { problems++; return ''; } };
  base.attachments = await Promise.all((c.attachments || []).map(async (x) => ({ id: x.id, fileName: (await d(x.fileName)) || 'file', size: Number(x.size) || 0, sizeName: x.sizeName || '', key: x.key || null, url: x.url || null })));
  if (bw.isSealed(c)) {
    try { return { ...base, ...fromSealed(await bw.openSealed(c, key)) }; } catch { return { ...base, name: 'Item (made by a newer Bitwarden)', problems: 1, edit: false }; }
  }
  const item = { ...base, name: (await d(c.name)) || '(no name)', notes: await d(c.notes) };
  item.fields = await Promise.all((c.fields || []).map(async (f) => ({ name: await d(f.name), value: await d(f.value), type: f.type ?? 0, linkedId: f.linkedId ?? null })));
  item.history = (await Promise.all((c.passwordHistory || []).map(async (h) => ({ password: await d(h.password), lastUsedDate: h.lastUsedDate || null })))).filter((h) => h.password);
  if (c.type === 1) {
    const l = c.login || {};
    item.login = { username: await d(l.username), password: await d(l.password), totp: await d(l.totp), passwordRevisionDate: l.passwordRevisionDate || null,
      uris: (await Promise.all((l.uris || []).map(async (u) => ({ uri: await d(u.uri), match: u.match ?? null })))).filter((u) => u.uri), passkeys: (l.fido2Credentials || []).length };
  } else if (c.type === 3) {
    const k = c.card || {};
    item.card = Object.fromEntries(await Promise.all(['cardholderName', 'brand', 'number', 'expMonth', 'expYear', 'code'].map(async (f) => [f, await d(k[f])])));
  } else if (c.type === 4) {
    const o = c.identity || {};
    item.identity = Object.fromEntries((await Promise.all(IDENTITY_FIELDS.map(async ([f]) => [f, await d(o[f])]))).filter(([, v]) => v));
  } else if (c.type === 5) {
    const s = c.sshKey || {};
    item.ssh = { privateKey: await d(s.privateKey), publicKey: await d(s.publicKey), fingerprint: await d(s.keyFingerprint) };
  }
  item.problems = problems;
  return item;
}

/** /sync → everything Warden's tab shows, for one account. */
export async function openSync(sync, userKey, a) {
  const keys = await keyring(sync.profile, userKey);
  const items = (await Promise.all((sync.ciphers || []).map((c) => readItem(c, keys, a)))).sort((x, y) => collator.compare(x.name, y.name) || (x.id < y.id ? -1 : 1));
  const folders = (await Promise.all((sync.folders || []).map(async (f) => ({ id: f.id, a, name: (await dec(f.name, userKey).catch(() => '')) || 'Folder', rev: f.revisionDate }))))
    .sort((x, y) => collator.compare(x.name, y.name));
  const orgs = (sync.profile?.organizations || []).map((o) => ({ id: o.id, a, name: o.name || 'Organization' }));
  const collections = (await Promise.all((sync.collections || []).map(async (c) => ({ id: c.id, a, organizationId: c.organizationId,
    name: keys.orgs[c.organizationId] ? (await dec(c.name, keys.orgs[c.organizationId]).catch(() => '')) || 'Collection' : 'Collection', readOnly: !!c.readOnly }))))
    .sort((x, y) => collator.compare(x.name, y.name));
  const sends = (await Promise.all((sync.sends || []).map((s) => readSend(s, userKey, a)))).filter(Boolean);
  return { items, folders, orgs, collections, sends, keys, profile: sync.profile, a };
}

// --- writing ---------------------------------------------------------------------------------------------------------

const RESPONSE_ONLY = ['id', 'object', 'revisionDate', 'creationDate', 'deletedDate', 'edit', 'viewPassword', 'permissions', 'collectionIds',
  'attachments', 'organizationUseTotp', 'data', '_wardenPending'];

/** A draft (plain values, the shape readItem gives) → the request body for /ciphers. Starts from the raw cipher, so what
 *  Warden doesn't edit (passkeys, URI match rules, linked fields, attachments, the item's key) goes back unchanged. */
export async function request(draft, item, key, userKey, accessToken) {
  const e = async (s) => (s != null && String(s) !== '' ? bw.encrypt(String(s), key) : null);
  const now = new Date().toISOString();
  const r = item?.raw ? structuredClone(item.raw) : { organizationId: null };
  if (r.attachments) r.attachments2 = Object.fromEntries(r.attachments.map((x) => [x.id, { fileName: x.fileName, key: x.key }]));
  for (const k of RESPONSE_ONLY) delete r[k];
  if (!item) delete r.archivedDate;
  if (item?.raw?.revisionDate) r.lastKnownRevisionDate = item.raw.revisionDate;
  r.type = draft.type;
  r.folderId = draft.folderId || null;
  r.favorite = !!draft.favorite;
  r.reprompt = draft.reprompt ? 1 : 0;
  r.name = await e(String(draft.name || '').trim() || '(no name)');
  r.notes = await e(draft.notes);
  const fields = draft.fields || [];
  r.fields = fields.length || item?.raw?.fields ? await Promise.all(fields.map(async (f) => ({ name: await e(f.name), value: await e(f.value), type: f.type ?? 0, linkedId: f.linkedId ?? null }))) : null;
  for (const k of ['login', 'card', 'identity', 'secureNote', 'sshKey']) r[k] = null;
  if (draft.type === 1) {
    const l = item?.raw?.login ? structuredClone(item.raw.login) : {};
    delete l.uri;
    const L = draft.login || {};
    l.username = await e(L.username);
    l.totp = await e(String(L.totp || '').trim());
    l.password = await e(L.password);
    const old = item?.login?.password;
    if (old && old !== (L.password || '')) {
      r.passwordHistory = [{ password: await e(old), lastUsedDate: now }, ...(item.raw.passwordHistory || [])].slice(0, 5);
      l.passwordRevisionDate = now;
    }
    const oldUris = item?.login?.uris || [], oldRaw = item?.raw?.login?.uris || [];
    l.uris = await Promise.all((L.uris || []).map((u) => String(u.uri ?? u).trim()).filter(Boolean).map(async (u) => {
      const i = oldUris.findIndex((o) => o.uri === u);
      const o = i >= 0 && oldRaw[i] ? structuredClone(oldRaw[i]) : { match: null };
      o.uri = await bw.encrypt(u, key);
      o.uriChecksum = await bw.encrypt(bw.b64(await bw.sha256(u)), key);
      return o;
    }));
    r.login = l;
  } else if (draft.type === 2) r.secureNote = { type: 0 };
  else if (draft.type === 3) {
    const k = draft.card || {};
    r.card = { cardholderName: await e(k.cardholderName), brand: await e(k.brand), number: await e(String(k.number || '').replace(/\s/g, '')),
      expMonth: await e(k.expMonth), expYear: await e(k.expYear), code: await e(k.code) };
  } else if (draft.type === 4) {
    const o = draft.identity || {};
    r.identity = Object.fromEntries(await Promise.all(IDENTITY_FIELDS.map(async ([f]) => [f, await e(String(o[f] || '').trim())])));
  } else if (draft.type === 5) {
    const s = draft.ssh || {};
    r.sshKey = { privateKey: await e(s.privateKey), publicKey: await e(s.publicKey), keyFingerprint: await e(s.fingerprint) };
  }
  if (accessToken) r.encryptedFor = jwtSub(accessToken);
  if (userKey && userKey.length > 64 && !r.organizationId) r.encryptedByKeyId = cose.keyId(userKey);
  return r;
}

/** A new item gets a key of its own (as Bitwarden's apps make them), wrapped with the account's key. */
async function newItemKey(userKey) {
  const k = crypto.getRandomValues(new Uint8Array(64));
  const wrapped = userKey.length > 64 ? `7.${bw.b64(await cose.wrapKey(k, userKey))}` : await bw.encrypt(k, userKey);
  return { key: k, wrapped };
}

/** Saves a draft: a new item (item null), an edit, or a clone (item null, draft from another). Returns the saved cipher. */
export async function save(a, userKey, draft, item, { collectionIds } = {}) {
  if (item && item.edit === false) throw new Error('You can only view this item');
  if (item?.sealed) {
    if (item.type !== 1) throw new Error('This item uses Bitwarden\'s newest format; edit it in the web vault');
    const L = draft.login || {};
    const listItem = { ...item, username: item.login.username, password: item.login.password, totp: item.login.totp, uris: item.login.uris.map((u) => u.uri) };
    return bw.saveCipher(sess(a), userKey, listItem, { name: draft.name, notes: draft.notes, username: L.username, password: L.password, totp: L.totp,
      uris: (L.uris || []).map((u) => String(u.uri ?? u).trim()).filter(Boolean) });
  }
  const s = sess(a);
  let key = item?.key, wrapped;
  if (!item) ({ key, wrapped } = await newItemKey(userKey));
  const body = await request(draft, item, key, userKey, s.tokens.access);
  if (wrapped) body.key = wrapped;
  if (!item && draft.organizationId) throw new Error('Moving into an organization is done in the web vault');
  const local = item && isLocal(item.id);
  const queued = () => queue(a, { op: 'save', id: item?.id || newLocalId(), new: !item || local, request: body });
  if (local || (await readOutbox(a)).length) return queued(); // keeps changes in order
  try {
    const saved = item ? await bw.api(s, `/ciphers/${item.id}`, 'PUT', body)
      : collectionIds?.length ? await bw.api(s, '/ciphers/create', 'POST', { cipher: body, collectionIds }) : await bw.api(s, '/ciphers', 'POST', body);
    if (!saved?.id) throw new Error('The server did not answer as expected; sync and check before saving again');
    return saved;
  } catch (e) {
    if (!offline(e) || collectionIds?.length) throw e;
    return queued();
  }
}

// --- changes made offline (ported from Warden for Android's Outbox) ---------------------------------------------------
// Each change is kept as the request Warden would have sent, already encrypted. The tab shows it at once, marked
// "waiting to sync"; the requests go out in order the next time the server answers. An edit the server turns down
// (the item changed elsewhere meanwhile) is saved as a new item, "… (changed offline)", so nothing is lost.
const LOCAL = 'local-';
export const isLocal = (id) => String(id).startsWith(LOCAL);
const newLocalId = () => LOCAL + crypto.randomUUID();
/** No answer at all from the server (not "the server said no"). */
export const offline = (e) => e instanceof TypeError || /NetworkError|Failed to fetch|timed? ?out|aborted/i.test(e?.message || '');
export async function readOutbox(a) {
  const k = `${a.id}:outbox`, { [k]: ops } = await local.get(k);
  return Array.isArray(ops) ? ops : [];
}
const writeOutbox = (a, ops) => (ops.length ? local.set({ [`${a.id}:outbox`]: ops }) : local.remove(`${a.id}:outbox`));
/** Adds a change, folding it into what's waiting: an edit of an edit replaces it, trashing a never-sent item forgets it. */
export function fold(ops, op) {
  const out = [...ops];
  if (op.op === 'save') {
    const i = out.findIndex((x) => x.op === 'save' && x.id === op.id);
    const request = structuredClone(op.request);
    if (i >= 0) {
      const first = out[i];
      if (!first.new && first.request.lastKnownRevisionDate) request.lastKnownRevisionDate = first.request.lastKnownRevisionDate;
      if (first.new) delete request.lastKnownRevisionDate;
      out[i] = { ...op, new: first.new, request };
    } else {
      if (op.new) delete request.lastKnownRevisionDate;
      out.push({ ...op, request });
    }
  } else if (op.op === 'trash') {
    if (isLocal(op.id)) return out.filter((x) => x.id !== op.id);
    return [...out.filter((x) => !(x.op === 'archive' && x.id === op.id)), op];
  } else if (op.op === 'archive') return [...out.filter((x) => !(x.op === 'archive' && x.id === op.id)), op];
  return out;
}
async function queue(a, op) {
  await withStateLock(async () => writeOutbox(a, fold(await readOutbox(a), op)));
  return { id: op.id, _wardenPending: true };
}
/** Trash or archive, waiting for the server when it can't be reached. */
export async function change(a, id, what) {
  const op = what === 'trash' ? { op: 'trash', id } : { op: 'archive', id, archive: what === 'archive' };
  if (isLocal(id) || (await readOutbox(a)).length) return queue(a, op);
  try { return what === 'trash' ? await trash(a, id) : what === 'archive' ? await archive(a, id) : await unarchive(a, id); }
  catch (e) { if (!offline(e)) throw e; return queue(a, op); }
}
/** The saved sync answer with waiting changes laid over it, as the server would have them. */
export function overlay(sync, ops) {
  if (!ops.length) return sync;
  const ciphers = new Map((sync.ciphers || []).map((c) => [c.id, c]));
  const now = new Date().toISOString();
  for (const op of ops) {
    const prev = ciphers.get(op.id);
    if (op.op === 'save') {
      const c = { ...(prev || {}), ...op.request, id: op.id, revisionDate: now, _wardenPending: true };
      delete c.lastKnownRevisionDate;
      c.creationDate ||= now; c.edit ??= true; c.viewPassword ??= true;
      if (c.attachments2) delete c.attachments2;
      ciphers.set(op.id, c);
    } else if (op.op === 'trash' && prev) ciphers.set(op.id, { ...prev, deletedDate: now, _wardenPending: true });
    else if (op.op === 'archive' && prev) ciphers.set(op.id, { ...prev, archivedDate: op.archive ? now : null, _wardenPending: true });
  }
  return { ...sync, ciphers: [...ciphers.values()] };
}
/** Sends what waits, oldest first. Returns { offline, problems }. */
export async function flush(a, keys, names = {}) {
  let ops = await readOutbox(a);
  const s = sess(a), ids = {}, problems = [];
  while (ops.length) {
    const op = ops[0], id = ids[op.id] || op.id;
    try {
      if (op.op === 'save') {
        if (op.new || isLocal(id)) ids[op.id] = (await bw.api(s, '/ciphers', 'POST', op.request)).id;
        else await bw.api(s, `/ciphers/${id}`, 'PUT', op.request);
      } else if (!isLocal(id)) {
        if (op.op === 'trash') await trash(a, id);
        else if (op.archive) await archive(a, id); else await unarchive(a, id);
      }
    } catch (e) {
      if (offline(e)) { await writeOutbox(a, ops); return { offline: true, problems }; }
      const name = names[op.id] || 'An item';
      if (op.op === 'save') {
        try {
          const copy = structuredClone(op.request);
          delete copy.lastKnownRevisionDate;
          const key = copy.key ? await bw.decrypt(copy.key, keys.user).catch(() => null) : (copy.organizationId ? keys.orgs[copy.organizationId] : keys.user);
          if (key) copy.name = await bw.encrypt(`${name} (changed offline)`, key);
          await bw.api(s, '/ciphers', 'POST', copy);
          problems.push(`“${name}” changed on the server meanwhile: your offline version is saved as “${name} (changed offline)”.`);
        } catch (e2) { problems.push(`Couldn't save your offline change to “${name}”: ${e2.message}`); }
      } else problems.push(`Couldn't ${op.op === 'trash' ? 'delete' : 'archive'} “${name}”: ${e.message}`);
    }
    ops = ops.slice(1);
    await writeOutbox(a, ops);
  }
  return { offline: false, problems };
}

export const trash = (a, id) => bw.api(sess(a), `/ciphers/${id}/delete`, 'PUT');
export const restore = (a, id) => bw.api(sess(a), `/ciphers/${id}/restore`, 'PUT');
export const destroy = (a, id) => bw.api(sess(a), `/ciphers/${id}`, 'DELETE');
export const archive = (a, id) => bw.api(sess(a), `/ciphers/${id}/archive`, 'PUT');
export const unarchive = (a, id) => bw.api(sess(a), `/ciphers/${id}/unarchive`, 'PUT');
/** Favorite on or off, without touching anything else. */
export async function setFavorite(a, userKey, item, on) {
  if (item.sealed) throw new Error('Change favorites for this item in the web vault');
  const draft = { ...item, favorite: on };
  return save(a, userKey, draft, item);
}

// Folders: names are encrypted with the account's key.
export const createFolder = async (a, userKey, name) => bw.api(sess(a), '/folders', 'POST', { name: await bw.encrypt(name, userKey) });
export const renameFolder = async (a, userKey, id, name) => bw.api(sess(a), `/folders/${id}`, 'PUT', { name: await bw.encrypt(name, userKey) });
export const deleteFolder = (a, id) => bw.api(sess(a), `/folders/${id}`, 'DELETE');

// --- attachments -----------------------------------------------------------------------------------------------------

/** An attachment's bytes, decrypted. */
export async function downloadAttachment(a, item, att) {
  const s = sess(a);
  const info = await bw.api(s, `/ciphers/${item.id}/attachment/${att.id}`);
  const url = info?.url || att.url;
  if (!url) throw new Error('The server gave no address for this file');
  const full = /^https?:/.test(url) ? url : `${bw.urls(a.server).api}${url.startsWith('/') ? '' : '/'}${url}`;
  const r = await fetch(full, { cache: 'no-store', ...(full.startsWith(a.server) && { headers: { Authorization: `Bearer ${s.tokens.access}` } }) });
  if (!r.ok) throw new Error(`Download failed (${r.status})`);
  const blob = new Uint8Array(await r.arrayBuffer());
  const fileKey = att.key ? await bw.decrypt(att.key, item.key) : item.key;
  return decryptBytes(blob, fileKey);
}
// EncArrayBuffer: [type 2][iv 16][mac 32][ciphertext]
async function decryptBytes(buf, key) {
  if (buf[0] !== 2) throw new Error('Unsupported file encryption');
  const iv = buf.slice(1, 17), mac = buf.slice(17, 49), ct = buf.slice(49);
  const s = `2.${bw.b64(iv)}|${bw.b64(ct)}|${bw.b64(mac)}`;
  return bw.decrypt(s, key);
}
async function encryptBytes(data, key) {
  const s = await bw.encrypt(data, key);
  const [iv, ct, mac] = s.slice(2).split('|').map(bw.unb64);
  return bw.concat([2], iv, mac, ct);
}
/** Uploads an encrypted file where a v2 answer said (relative to /api). Only direct uploads, as Vaultwarden does them. */
async function upload(a, s, answer, encName, data) {
  if ((answer.fileUploadType ?? 0) !== 0) throw new Error('This server stores files somewhere Warden can\'t upload to');
  const url = answer.url || '';
  if (!url) throw new Error('The server didn\'t say where to upload');
  const full = /^https?:/.test(url) ? url : `${bw.urls(a.server).api}${url.startsWith('/') ? '' : '/'}${url}`;
  const form = new FormData();
  form.append('data', new Blob([data], { type: 'application/octet-stream' }), encName);
  const up = await fetch(full, { method: 'POST', body: form, headers: { Authorization: `Bearer ${s.tokens.access}`, 'Device-Type': '2' } });
  if (!up.ok) throw new Error(`Upload failed (${up.status})`);
}
/** Encrypts a file with a key of its own and uploads it to the item. */
export async function addAttachment(a, item, file) {
  if (!item.key || item.key.length > 64) throw new Error('This item can\'t take files yet; edit it once in the web vault');
  if (file.size > 100 * 1024 * 1024) throw new Error('Files can be up to 100 MB');
  const s = sess(a);
  const fileKey = crypto.getRandomValues(new Uint8Array(64));
  const data = await encryptBytes(new Uint8Array(await file.arrayBuffer()), fileKey);
  const meta = { key: await bw.encrypt(fileKey, item.key), fileName: await bw.encrypt(file.name, item.key), fileSize: data.length };
  const r = await bw.api(s, `/ciphers/${item.id}/attachment/v2`, 'POST', meta);
  await upload(a, s, r, meta.fileName, data);
  return r.cipherResponse || r;
}
export const deleteAttachment = (a, item, att) => bw.api(sess(a), `/ciphers/${item.id}/attachment/${att.id}`, 'DELETE');

// --- Sends -----------------------------------------------------------------------------------------------------------

/** A Send's key: HKDF-SHA256 of its 16 random bytes ("bitwarden-send" / "send"), 64 bytes. */
export async function sendKey(material) {
  const k = await crypto.subtle.importKey('raw', material, 'HKDF', false, ['deriveBits']);
  return new Uint8Array(await crypto.subtle.deriveBits({ name: 'HKDF', hash: 'SHA-256', salt: te.encode('bitwarden-send'), info: te.encode('send') }, k, 512));
}
async function readSend(o, userKey, a) {
  try {
    const material = await bw.decrypt(o.key, userKey);
    const key = await sendKey(material);
    const d = (s) => (s ? dec(s, key).catch(() => '') : '');
    return { id: o.id, a, accessId: o.accessId, type: o.type, name: (await d(o.name)) || '(Send)', notes: await d(o.notes), text: o.text ? await d(o.text.text) : '',
      hidden: !!o.text?.hidden, file: o.file ? { fileName: await d(o.file.fileName), sizeName: o.file.sizeName } : null, material, disabled: !!o.disabled,
      hasPassword: !!o.password, accessCount: o.accessCount || 0, maxAccessCount: o.maxAccessCount ?? null, deletionDate: o.deletionDate, expirationDate: o.expirationDate, raw: o };
  } catch { return null; }
}
const sendHash = async (password, material) => {
  const k = await crypto.subtle.importKey('raw', te.encode(password), 'PBKDF2', false, ['deriveBits']);
  return bw.b64(new Uint8Array(await crypto.subtle.deriveBits({ name: 'PBKDF2', hash: 'SHA-256', salt: material, iterations: 100000 }, k, 256)));
};
/** The link to open a Send: the key is only in the part after # (never sent to the server). */
export const sendLink = (a, send) => `${a.server.replace(/\/$/, '')}/#/send/${send.accessId}/${bw.b64u(send.material)}`;

/** Creates a text Send (or a file one with file set). opts: { name, text, hidden, notes, file, days, maxViews, password }. */
export async function createSend(a, userKey, opts) {
  const s = sess(a), material = crypto.getRandomValues(new Uint8Array(16)), key = await sendKey(material);
  const deletion = new Date(Date.now() + (opts.days || 7) * 86400e3).toISOString();
  const body = {
    type: opts.file ? 1 : 0, key: await bw.encrypt(material, userKey), name: await bw.encrypt(opts.name || 'Send', key),
    notes: opts.notes ? await bw.encrypt(opts.notes, key) : null, maxAccessCount: opts.maxViews || null, expirationDate: null,
    deletionDate: deletion, disabled: false, hideEmail: !!opts.hideEmail, password: opts.password ? await sendHash(opts.password, material) : null,
  };
  let saved;
  if (opts.file) {
    if (opts.file.size > 100 * 1024 * 1024) throw new Error('Files can be up to 100 MB');
    const data = await encryptBytes(new Uint8Array(await opts.file.arrayBuffer()), key);
    body.file = { fileName: await bw.encrypt(opts.file.name, key) };
    body.fileLength = data.length;
    const r = await bw.api(s, '/sends/file/v2', 'POST', body);
    try { await upload(a, s, r, body.file.fileName, data); } catch (e) { await deleteSend(a, r.sendResponse.id).catch(() => {}); throw e; }
    saved = r.sendResponse;
  } else {
    body.text = { text: await bw.encrypt(opts.text || '', key), hidden: !!opts.hidden };
    saved = await bw.api(s, '/sends', 'POST', body);
  }
  return { ...saved, material };
}
export const deleteSend = (a, id) => bw.api(sess(a), `/sends/${id}`, 'DELETE');

// --- sync, and keeping the popup's caches current ---------------------------------------------------------------------

/** Folders kept on this computer in travel mode (null when it's off). */
export async function travelFolders(a) {
  const k = `${a.id}:travel`, { [k]: t } = await local.get(k);
  return Array.isArray(t?.folders) ? t.folders : null;
}
/** In travel mode, everything outside the chosen folders is removed from what this computer keeps. */
export async function travelFilter(a, sync) {
  const keep = await travelFolders(a);
  if (!keep) return sync;
  const set = new Set(keep);
  return { ...sync, ciphers: (sync.ciphers || []).filter((c) => c.folderId && set.has(c.folderId) && !c.organizationId), sends: [] };
}

const strip = ({ raw, key, notes, ...listFields }) => (notes ? { ...listFields, note: true } : listFields);
/** The last sync answer kept on this computer (for offline use), or null. */
export async function savedSync(a) {
  const k = `${a.id}:full`, { [k]: full } = await local.get(k);
  return full && Array.isArray(full.ciphers) ? full : null;
}
/** Downloads the vault, keeps the popup's login list and cached ciphers up to date, and returns the (travel-filtered) answer. */
export async function sync(a, userKey) {
  const raw = await bw.api(sess(a), '/sync');
  const answer = await travelFilter(a, raw);
  await withStateLock(async () => {
    const p = `${a.id}:`;
    const cur = (await session.get(`${p}key`))[`${p}key`];
    if (cur !== bw.b64(userKey)) return; // locked meanwhile
    const items = (await bw.decryptVault(answer, userKey)).map((i) => ({ ...strip(i), a: a.id }));
    const ids = answer.ciphers.map((c) => c.id), keep = new Set(ids);
    const stored = await local.get(`${p}ids`);
    const old = Array.isArray(stored[`${p}ids`]) ? stored[`${p}ids`] : [];
    await local.remove(old.filter((id) => !keep.has(id)).map((id) => `${p}c:${id}`));
    const d = answer.domains || {};
    const eq = [...(d.equivalentDomains || []), ...(d.globalEquivalentDomains || []).filter((g) => !g.excluded).map((g) => g.domains)];
    const profile = { privateKey: answer.profile.privateKey, organizations: (answer.profile.organizations || []).map(({ id, key }) => ({ id, key })) };
    const list = JSON.stringify(items);
    await local.set({ [`${p}profile`]: profile, [`${p}ids`]: ids, [`${p}eq`]: eq, ...Object.fromEntries(answer.ciphers.map((c) => [`${p}c:${c.id}`, c])),
      [`${p}index5`]: await bw.encrypt(list, userKey) });
    await session.set({ [`${p}list`]: list, [`${p}writes`]: crypto.randomUUID().slice(0, 8) });
    // the whole answer (still encrypted, as the server sent it) for Warden's tab when the server can't be reached
    await local.set({ [`${p}full`]: { folders: answer.folders || [], collections: answer.collections || [], sends: answer.sends || [],
      profile: { ...answer.profile }, ciphers: answer.ciphers || [], at: Date.now() } });
    const accs = await accounts();
    await local.set({ accounts: accs.map((x) => (x.id === a.id ? { ...x, lastSync: Date.now() } : x)) });
  });
  return answer;
}

// --- small helpers shared by the tab and the background ---------------------------------------------------------------

export const hostOf = (u) => { try { return new URL(/^[a-z][\w+.-]*:\/\//i.test(u) ? u : `https://${u}`).hostname.replace(/^www\./, ''); } catch { return ''; } };
export function subtitle(i) {
  if (i.type === 1) return i.login?.username || hostOf(i.login?.uris?.[0]?.uri || '');
  if (i.type === 3) return [i.card?.brand, i.card?.number ? `•${i.card.number.slice(-4)}` : ''].filter(Boolean).join(', ');
  if (i.type === 4) return ['firstName', 'middleName', 'lastName'].map((k) => i.identity?.[k]).filter(Boolean).join(' ');
  if (i.type === 5) return i.ssh?.fingerprint || '';
  return (i.notes || '').split('\n').map((l) => l.replace(/^\s*(#{1,6}\s+|[-*+]\s+(\[[ xX]\]\s+)?|>\s*|\d+[.)]\s+)/, '').replace(/\*\*|__|~~|`/g, '').trim()).find(Boolean)?.slice(0, 80) || '';
}
/** What search looks through: names, usernames, websites, notes, cards and identities. */
export const haystack = (i) => [i.name, i.notes, i.login?.username, ...(i.login?.uris || []).map((u) => u.uri), i.card?.cardholderName, i.card?.brand,
  i.card?.number?.slice(-4), ...Object.values(i.identity || {}), ...(i.fields || []).filter((f) => f.type !== 1).map((f) => `${f.name} ${f.value}`)].join(' ').toLowerCase();

/** The public key (SPKI) that goes with the account's private key, for the fingerprint phrase and sign-in approvals. */
export async function publicKey(priv) {
  const k = await crypto.subtle.importKey('pkcs8', priv, { name: 'RSA-OAEP', hash: 'SHA-1' }, true, ['decrypt']);
  const jwk = await crypto.subtle.exportKey('jwk', k);
  const pub = await crypto.subtle.importKey('jwk', { kty: 'RSA', n: jwk.n, e: jwk.e, alg: 'RSA-OAEP', ext: true }, { name: 'RSA-OAEP', hash: 'SHA-1' }, true, ['encrypt']);
  return new Uint8Array(await crypto.subtle.exportKey('spki', pub));
}
export { jwtSub };

// --- sign-in approvals ("Log in with device") ----------------------------------------------------------------------------
// Approving sends the account key to the requesting app, encrypted with the one-time public key it made; the server never
// sees it. Both apps show the same fingerprint phrase (from that key and the email) so you can check it's yours.
export const DEVICE_TYPES = { 0: 'Android', 1: 'iPhone or iPad', 2: 'Chrome extension', 3: 'Firefox extension', 4: 'Opera extension', 5: 'Edge extension',
  6: 'Windows desktop app', 7: 'Mac desktop app', 8: 'Linux desktop app', 9: 'Chrome', 10: 'Firefox', 11: 'Opera', 12: 'Edge', 13: 'Internet Explorer',
  14: 'A web browser', 15: 'Android (Amazon)', 16: 'Windows app', 17: 'Safari', 18: 'Vivaldi', 19: 'Vivaldi extension', 20: 'Safari extension',
  21: 'SDK', 22: 'Server', 23: 'Windows command line', 24: 'Mac command line', 25: 'Linux command line' };
const parseRequest = (o) => {
  if (!o?.id || !o.publicKey) return null;
  const t = typeof o.requestDeviceTypeValue === 'number' ? o.requestDeviceTypeValue : typeof o.requestDeviceType === 'number' ? o.requestDeviceType : -1;
  const created = Date.parse(o.creationDate) || Date.now();
  const approved = o.requestApproved ?? null;
  return { id: o.id, publicKey: bw.unb64(o.publicKey), device: DEVICE_TYPES[t] || (typeof o.requestDeviceType === 'string' ? o.requestDeviceType : 'A Bitwarden app'),
    ip: o.requestIpAddress || '', created, approved, pending: approved === null && Date.now() - created < 15 * 60e3 };
};
export async function authRequests(a) {
  const r = await bw.api(sess(a), '/auth-requests');
  return (r?.data || []).map(parseRequest).filter((x) => x?.pending);
}
export async function answerAuthRequest(a, userKey, req, approve) {
  const { deviceId } = await local.get('deviceId');
  const fresh = parseRequest(await bw.api(sess(a), `/auth-requests/${req.id}`));
  if (!fresh) throw new Error('That sign-in request is gone');
  if (fresh.approved !== null) throw new Error(fresh.approved ? 'That sign-in was already approved' : 'That sign-in was already denied');
  if (!fresh.pending) throw new Error('That sign-in request expired');
  const body = { deviceIdentifier: deviceId, requestApproved: approve, masterPasswordHash: null, key: '' };
  if (approve) {
    const pub = await crypto.subtle.importKey('spki', fresh.publicKey, { name: 'RSA-OAEP', hash: 'SHA-1' }, false, ['encrypt']);
    body.key = `4.${bw.b64(new Uint8Array(await crypto.subtle.encrypt({ name: 'RSA-OAEP' }, pub, userKey)))}`;
  }
  return bw.api(sess(a), `/auth-requests/${req.id}`, 'PUT', body);
}
