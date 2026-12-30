// Your data in and out, ported from Warden for Android: imports from 1Password (1PUX or CSV), LastPass (CSV), Keeper
// (JSON or CSV) and Bitwarden (JSON or CSV), and exports in the formats Bitwarden and Vaultwarden import (encrypted for
// this account, password protected, JSON, CSV). Backups use the password-protected kind.
import * as bw from './bw.js';
import * as V from './vault.js';

const te = new TextEncoder(), td = new TextDecoder();

// --- helpers -----------------------------------------------------------------------------------------------------------

/** RFC 4180 CSV: quoted fields may hold commas, quotes ("") and line breaks. */
export function csv(text) {
  const rows = []; let row = [], f = '', q = false;
  for (let i = 0; i < text.length; i++) {
    const c = text[i];
    if (q) { if (c === '"') { if (text[i + 1] === '"') { f += '"'; i++; } else q = false; } else f += c; }
    else if (c === '"') q = true;
    else if (c === ',') { row.push(f); f = ''; }
    else if (c === '\n') { row.push(f); f = ''; rows.push(row); row = []; }
    else if (c !== '\r') f += c;
  }
  if (f || row.length) { row.push(f); rows.push(row); }
  return rows.filter((r) => r.some((x) => x.trim()));
}
const cell = (v) => (/[",\n\r]/.test(v) ? `"${v.replace(/"/g, '""')}"` : v);
const draft = (o = {}) => ({ type: 1, name: '(no name)', notes: '', folderId: null, favorite: false, reprompt: false,
  login: { username: '', password: '', totp: '', uris: [] }, card: {}, identity: {}, ssh: {}, fields: [], ...o });
const nonEmpty = (o) => Object.fromEntries(Object.entries(o).filter(([, v]) => v));

/** Files out of a zip (stored or deflated), with the browser's own decompressor. */
async function unzip(bytes, want) {
  const dv = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  let eocd = -1;
  for (let i = bytes.length - 22; i >= Math.max(0, bytes.length - 65557); i--) if (dv.getUint32(i, true) === 0x06054b50) { eocd = i; break; }
  if (eocd < 0) throw new Error('That isn\'t a zip file');
  const count = dv.getUint16(eocd + 10, true);
  let p = dv.getUint32(eocd + 16, true);
  for (let n = 0; n < count; n++) {
    const method = dv.getUint16(p + 10, true), size = dv.getUint32(p + 20, true), nameLen = dv.getUint16(p + 28, true);
    const extraLen = dv.getUint16(p + 30, true), commentLen = dv.getUint16(p + 32, true), off = dv.getUint32(p + 42, true);
    const name = td.decode(bytes.subarray(p + 46, p + 46 + nameLen));
    p += 46 + nameLen + extraLen + commentLen;
    if (!want(name)) continue;
    const start = off + 30 + dv.getUint16(off + 26, true) + dv.getUint16(off + 28, true);
    const data = bytes.subarray(start, start + size);
    if (method === 0) return data;
    if (method !== 8) throw new Error('That zip uses a compression Warden can\'t read');
    return new Uint8Array(await new Response(new Blob([data]).stream().pipeThrough(new DecompressionStream('deflate-raw'))).arrayBuffer());
  }
  return null;
}

// --- 1Password -----------------------------------------------------------------------------------------------------------

const brand = (t) => ({ visa: 'Visa', mc: 'Mastercard', mastercard: 'Mastercard', amex: 'Amex', 'american express': 'Amex', discover: 'Discover', diners: 'Diners Club',
  'diners club': 'Diners Club', jcb: 'JCB', unionpay: 'UnionPay', maestro: 'Maestro' }[String(t).toLowerCase()] || (t ? t[0].toUpperCase() + t.slice(1) : ''));
function sectionText(v) {
  const kind = Object.keys(v)[0];
  if (!kind) return null;
  const x = v[kind];
  switch (kind) {
    case 'concealed': case 'creditCardNumber': return [String(x ?? ''), true];
    case 'string': case 'url': case 'phone': case 'menu': case 'gender': case 'reference': return [String(x ?? ''), false];
    case 'totp': return [String(x ?? ''), true];
    case 'creditCardType': return [brand(x || ''), false];
    case 'email': return [x?.email_address ?? String(x ?? ''), false];
    case 'date': return x > 0 ? [new Date(x * 1000).toISOString().slice(0, 10), false] : null;
    case 'monthYear': return x > 0 ? [`${String(x % 100).padStart(2, '0')}/${Math.floor(x / 100)}`, false] : null;
    case 'address': return x ? [['street', 'city', 'state', 'zip', 'country'].map((k) => x[k]).filter(Boolean).join(', '), false] : null;
    case 'sshKey': return x?.privateKey ? [x.privateKey, true] : null;
    default: return ['string', 'number', 'boolean'].includes(typeof x) ? [String(x), false] : null;
  }
}
const CLAIMS = { '002': ['cardholder', 'type', 'ccnum', 'cvv', 'expiry'], '004': ['firstname', 'initial', 'lastname', 'company', 'email', 'username', 'defphone', 'cellphone', 'homephone', 'busphone', 'address'] };
function onePasswordItem(item, folder) {
  const ov = item.overview || {}, det = item.details || {}, cat = item.categoryUuid || '001';
  let notes = det.notesPlain || '';
  const fields = [];
  let username = '', password = '', totp = '';
  for (const f of det.loginFields || []) {
    if (f.value == null) continue;
    if (f.designation === 'username' && !username) username = f.value;
    else if (f.designation === 'password' && !password) password = f.value;
    else if (f.fieldType === 'P') fields.push({ name: f.name || 'Password', value: f.value, type: 1 });
    else if (['T', 'E', 'U', 'N', 'TEL'].includes(f.fieldType)) fields.push({ name: f.name || 'Field', value: f.value, type: 0 });
  }
  if (!password && det.password) password = det.password;
  const urls = (ov.urls || []).map((u) => u.url).filter(Boolean);
  if (ov.url && !urls.includes(ov.url)) urls.unshift(ov.url);
  const known = {};
  for (const s of det.sections || []) for (const f of s.fields || []) {
    const id = f.id || '', v = f.value;
    if (!v) continue;
    if ('totp' in v && !totp) { totp = v.totp || ''; continue; }
    if ('file' in v) continue;
    if (id && !(id in known) && ((CLAIMS[cat] || []).includes(id) || (cat === '114' && 'sshKey' in v))) { known[id] = v; continue; }
    const t = sectionText(v);
    if (t && t[0]) fields.push({ name: f.title || id || 'Field', value: t[0], type: t[1] ? 1 : 0 });
  }
  const history = (det.passwordHistory || []).map((h) => h.value).filter((p) => p && p !== password).slice(0, 5);
  const k = (id) => (known[id] ? sectionText(known[id])?.[0] || '' : '');
  const base = { name: ov.title || '(no name)', favorite: (item.favIndex || 0) > 0, fields };
  let d;
  if (cat === '001' || cat === '005') d = draft({ ...base, login: { username, password, totp, uris: urls } });
  else if (cat === '002') {
    const exp = known.expiry?.monthYear;
    d = draft({ ...base, type: 3, card: nonEmpty({ cardholderName: k('cardholder'), brand: brand(k('type')), number: k('ccnum'), code: k('cvv'), expMonth: exp ? String(exp % 100) : '', expYear: exp ? String(Math.floor(exp / 100)) : '' }) });
  } else if (cat === '004') {
    const ad = known.address?.address || {};
    d = draft({ ...base, type: 4, identity: nonEmpty({ firstName: k('firstname'), middleName: k('initial'), lastName: k('lastname'), company: k('company'), email: k('email'), username: k('username'),
      phone: ['defphone', 'cellphone', 'homephone', 'busphone'].map(k).find(Boolean) || '', address1: ad.street, city: ad.city, state: ad.state, postalCode: ad.zip, country: ad.country }) });
  } else if (cat === '114') {
    const key = Object.values(known).find((v) => v.sshKey)?.sshKey, meta = key?.metadata || {};
    d = draft({ ...base, type: 5, ssh: { privateKey: key?.privateKey || meta.privateKey || '', publicKey: meta.publicKey || '', fingerprint: meta.fingerprint || '' } });
  } else {
    const extra = [username && { name: 'Username', value: username, type: 0 }, password && { name: 'Password', value: password, type: 1 },
      totp && { name: 'One-time password', value: totp, type: 1 }, ...urls.map((u) => ({ name: 'Website', value: u, type: 0 }))].filter(Boolean);
    d = draft({ ...base, type: 2, fields: [...extra, ...fields] });
  }
  if (ov.tags?.length) notes += `${notes ? '\n\n' : ''}Tags: ${ov.tags.join(', ')}`;
  d.notes = notes;
  return { draft: d, folder, history };
}
async function onePassword(bytes) {
  if (bytes[0] === 0x50 && bytes[1] === 0x4b) {
    const data = await unzip(bytes, (n) => n.split('/').pop() === 'export.data');
    if (!data) throw new Error('That zip isn\'t a 1Password export (no export.data inside)');
    const rootJ = JSON.parse(td.decode(data));
    const vaults = (rootJ.accounts || []).flatMap((a) => a.vaults || []);
    if (!rootJ.accounts) throw new Error('That file isn\'t a 1Password export');
    const items = []; let documents = 0, trashed = 0;
    for (const v of vaults) for (const raw of v.items || []) {
      const it = raw.item || raw;
      if (it.trashed || it.state === 'deleted') { trashed++; continue; }
      if (it.categoryUuid === '006') { documents++; continue; }
      items.push(onePasswordItem(it, vaults.length > 1 ? v.attrs?.name : null));
    }
    return { items, documents, trashed, format: '1PUX' };
  }
  const rows = csv(td.decode(bytes).replace(/^\uFEFF/, ''));
  if (!rows.length) throw new Error('That file is empty');
  const head = rows[0].map((x) => x.trim().toLowerCase());
  const col = (...names) => names.map((n) => head.indexOf(n)).find((i) => i >= 0);
  const title = col('title', 'name');
  if (title == null) throw new Error('That CSV doesn\'t look like a 1Password export (no Title column)');
  const url = col('url', 'website', 'urls', 'login_uri'), user = col('username', 'login_username'), pass = col('password', 'login_password');
  const otp = col('otpauth', 'one-time password', 'totp', 'login_totp'), notes = col('notes', 'notesplain', 'note'), fav = col('favorite'), tags = col('tags');
  const items = rows.slice(1).map((r) => {
    const g = (i) => (i == null ? '' : (r[i] || '').trim());
    return { draft: draft({ name: g(title) || '(no name)', favorite: ['true', '1', 'yes'].includes(g(fav).toLowerCase()),
      notes: [g(notes), g(tags) && `Tags: ${g(tags)}`].filter(Boolean).join('\n\n'),
      login: { username: g(user), password: g(pass), totp: g(otp), uris: g(url).split(/[\n ]/).map((x) => x.trim()).filter(Boolean) } }), folder: null, history: [] };
  });
  return { items, documents: 0, trashed: 0, format: 'CSV' };
}

// --- LastPass ------------------------------------------------------------------------------------------------------------

const MONTHS = ['january', 'february', 'march', 'april', 'may', 'june', 'july', 'august', 'september', 'october', 'november', 'december'];
function lastPassNote(base, extra) {
  if (!extra.startsWith('NoteType:')) return draft({ ...base, type: 2, notes: extra });
  const lines = extra.split(/\r?\n/), type = lines[0].slice(9).trim(), values = new Map();
  let notes = '';
  for (let i = 1; i < lines.length; i++) {
    const at = lines[i].indexOf(':'), k = at > 0 ? lines[i].slice(0, at) : '', v = at > 0 ? lines[i].slice(at + 1) : '';
    if (k === 'Notes') { notes = [v, ...lines.slice(i + 1)].join('\n').trim(); break; }
    if (k && v.trim()) values.set(k, v.trim());
  }
  const take = (...ks) => { for (const k of ks) if (values.has(k)) { const v = values.get(k); values.delete(k); return v; } return ''; };
  const rest = (hidden = () => false) => [...values].map(([k, v]) => ({ name: k, value: v, type: hidden(k) ? 1 : 0 }));
  if (type === 'Credit Card') {
    const exp = take('Expiration Date').split(',');
    const m = MONTHS.indexOf((exp[0] || '').trim().toLowerCase());
    return draft({ ...base, type: 3, notes, card: nonEmpty({ cardholderName: take('Name on Card'), brand: take('Type'), number: take('Number'), code: take('Security Code'),
      expMonth: m >= 0 ? String(m + 1) : '', expYear: (exp[1] || '').trim() }), fields: rest() });
  }
  if (type === 'Address') return draft({ ...base, type: 4, notes, identity: nonEmpty({ title: take('Title'), firstName: take('First Name'), middleName: take('Middle Name'), lastName: take('Last Name'),
    username: take('Username'), company: take('Company'), email: take('Email Address'), phone: take('Phone', 'Mobile Phone', 'Evening Phone'), address1: take('Address 1'),
    address2: take('Address 2'), address3: take('Address 3'), city: take('City / Town'), state: take('State'), postalCode: take('Zip / Postal Code'), country: take('Country') }), fields: rest() });
  if (type === 'SSH Key') return draft({ ...base, type: 5, notes, ssh: { privateKey: take('Private Key'), publicKey: take('Public Key'), fingerprint: '' }, fields: rest((k) => /pass/i.test(k)) });
  return draft({ ...base, type: 2, notes, fields: [{ name: 'Type', value: type, type: 0 }, ...rest((k) => /password/i.test(k) || k === 'PIN')] });
}
function lastPass(text) {
  const rows = csv(text);
  if (!rows.length) throw new Error('That file is empty');
  const head = rows[0].map((x) => x.trim().toLowerCase());
  if (!head.includes('url') || !head.includes('name')) throw new Error('That CSV doesn\'t look like a LastPass export (it needs url and name columns)');
  const items = rows.slice(1).map((r) => {
    const g = (n) => (head.indexOf(n) >= 0 ? r[head.indexOf(n)] || '' : '');
    const folder = g('grouping').trim().replace(/\\/g, '/');
    const base = { name: g('name').trim() || '(no name)', favorite: g('fav').trim() === '1' };
    const d = g('url').trim() === 'http://sn' ? lastPassNote(base, g('extra'))
      : draft({ ...base, notes: g('extra'), login: { username: g('username'), password: g('password'), totp: g('totp').trim(), uris: [g('url').trim()].filter((u) => u && u !== 'http://') } });
    return { draft: d, folder: folder && folder !== '(none)' ? folder : null, history: [] };
  });
  return { items, documents: 0, trashed: 0, format: 'CSV' };
}

// --- Keeper --------------------------------------------------------------------------------------------------------------

const keeperLabel = (k) => { const s = k.split(':').slice(1).join(':') || k; const t = s.replace(/^\$/, '').replace(/([a-z])([A-Z])/g, '$1 $2'); return (t[0]?.toUpperCase() || '') + t.slice(1).split(':')[0]; };
const flatten = (v) => (Array.isArray(v) ? v.map(flatten).join(', ') : v && typeof v === 'object' ? Object.values(v).filter((x) => x != null && x !== '').map(String).join(', ') : String(v));
function keeper(text) {
  if (text.trimStart().startsWith('{')) {
    const j = JSON.parse(text);
    if (!Array.isArray(j.records)) throw new Error('That file isn\'t a Keeper export (no records)');
    const items = j.records.map((r) => {
      const f0 = r.folders?.[0], folder = f0 ? [f0.shared_folder, f0.folder].filter(Boolean).join('/') : '';
      let totp = '', card = null;
      const fields = [];
      for (const [k, v] of Object.entries(r.custom_fields || {})) {
        if (k.startsWith('$oneTimeCode') || k.startsWith('TFC:')) { if (!totp) totp = String(v); }
        else if (k.startsWith('$paymentCard') && v && typeof v === 'object') card = v;
        else if (v && typeof v === 'object') fields.push({ name: keeperLabel(k), value: flatten(v), type: 0 });
        else if (v != null && String(v)) fields.push({ name: keeperLabel(k), value: String(v), type: /pin|secret/i.test(k) ? 1 : 0 });
      }
      const base = { name: r.title || '(no name)', notes: r.notes || '', fields };
      let d;
      if (card) {
        const exp = String(card.cardExpirationDate || '').split('/');
        d = draft({ ...base, type: 3, card: nonEmpty({ number: card.cardNumber, code: card.cardSecurityCode, expMonth: (exp[0] || '').replace(/^0/, ''), expYear: exp[1], cardholderName: r.custom_fields?.['text:cardholderName'] }) });
      } else if (r.login == null && r.password == null && r.login_url == null && r.$type && r.$type !== 'login') d = draft({ ...base, type: 2 });
      else d = draft({ ...base, login: { username: r.login || '', password: r.password || '', totp, uris: r.login_url ? [r.login_url] : [] } });
      if (d.type !== 1 && totp) d.fields.push({ name: 'One-time code', value: totp, type: 1 });
      return { draft: d, folder: folder || null, history: [] };
    });
    return { items, documents: 0, trashed: 0, format: 'JSON' };
  }
  const rows = csv(text);
  if (!rows.length) throw new Error('That file is empty');
  if (rows[0].length < 6) throw new Error('That CSV doesn\'t look like a Keeper export');
  return { items: rows.map((r) => {
    const g = (i) => r[i] || '';
    let totp = '';
    const fields = [];
    for (let i = 7; i + 1 < r.length; i += 2) { const [k, v] = [g(i), g(i + 1)]; if (k.startsWith('TFC:') && !totp) totp = v; else if (k.trim() || v.trim()) fields.push({ name: k.trim() || 'Field', value: v, type: 0 }); }
    const folder = [g(6), g(0)].map((x) => x.trim()).filter(Boolean).join('/').replace(/\\/g, '/');
    return { draft: draft({ name: g(1).trim() || '(no name)', notes: g(5), fields, login: { username: g(2), password: g(3), totp, uris: [g(4).trim()].filter(Boolean) } }), folder: folder || null, history: [] };
  }), documents: 0, trashed: 0, format: 'CSV' };
}

// --- Bitwarden (and Vaultwarden, and Warden's own exports) ---------------------------------------------------------------------

async function bitwarden(bytes, askPassword) {
  const text = td.decode(bytes).replace(/^\uFEFF/, '');
  if (!text.trimStart().startsWith('{')) {
    const rows = csv(text), head = rows[0]?.map((x) => x.trim().toLowerCase()) || [];
    if (!head.includes('login_password')) throw new Error('That CSV doesn\'t look like a Bitwarden export');
    return { items: rows.slice(1).map((r) => {
      const g = (n) => (head.indexOf(n) >= 0 ? r[head.indexOf(n)] || '' : '');
      const fields = g('fields').split('\n').filter(Boolean).map((l) => { const at = l.indexOf(': '); return { name: at > 0 ? l.slice(0, at) : l, value: at > 0 ? l.slice(at + 2) : '', type: 0 }; });
      return { draft: draft({ type: g('type') === 'note' ? 2 : 1, name: g('name') || '(no name)', notes: g('notes'), favorite: g('favorite') === '1', reprompt: g('reprompt') === '1', fields,
        login: { username: g('login_username'), password: g('login_password'), totp: g('login_totp'), uris: g('login_uri').split(',').map((u) => u.trim()).filter(Boolean) } }), folder: g('folder') || null, history: [] };
    }), documents: 0, trashed: 0, format: 'CSV' };
  }
  let j = JSON.parse(text);
  if (j.encrypted && j.passwordProtected) {
    const pw = await askPassword();
    if (pw == null) throw new Error('Cancelled');
    const key = await protectedKey(pw, j.salt, j.kdfIterations || 600000);
    try { await bw.decrypt(j.encKeyValidation_DO_NOT_EDIT, key); } catch { throw new Error('Wrong password for that export'); }
    j = JSON.parse(td.decode(await bw.decrypt(j.data, key)));
  } else if (j.encrypted) throw new Error('That export is encrypted for one account: import it with that account in the Bitwarden web vault');
  const folders = Object.fromEntries((j.folders || []).map((f) => [f.id, f.name]));
  return { items: (j.items || []).filter((i) => [1, 2, 3, 4, 5].includes(i.type)).map((i) => ({ folder: folders[i.folderId] || null,
    history: (i.passwordHistory || []).map((h) => h.password).filter(Boolean),
    draft: draft({ type: i.type, name: i.name || '(no name)', notes: i.notes || '', favorite: !!i.favorite, reprompt: i.reprompt === 1,
      fields: (i.fields || []).map((f) => ({ name: f.name || '', value: f.value ?? '', type: f.type ?? 0, linkedId: f.linkedId ?? null })),
      login: { username: i.login?.username || '', password: i.login?.password || '', totp: i.login?.totp || '', uris: (i.login?.uris || []).map((u) => u.uri).filter(Boolean) },
      card: nonEmpty(i.card || {}), identity: nonEmpty(i.identity || {}), ssh: { privateKey: i.sshKey?.privateKey || '', publicKey: i.sshKey?.publicKey || '', fingerprint: i.sshKey?.keyFingerprint || '' } }) })),
  documents: 0, trashed: 0, format: 'JSON' };
}

export const SOURCES = {
  '1password': { label: '1Password', accept: '.1pux,.zip,.csv', howTo: 'In 1Password 8 on a computer: File, Export, pick the account, and choose 1PUX (keeps cards, identities and SSH keys) or CSV.' },
  lastpass: { label: 'LastPass', accept: '.csv', howTo: 'In the LastPass extension or web vault: Account, Fix a problem yourself, Advanced, Export, and save the CSV file.' },
  keeper: { label: 'Keeper', accept: '.json,.csv', howTo: 'In Keeper\'s web vault or desktop app: Settings, Export, and choose JSON (keeps more) or CSV.' },
  bitwarden: { label: 'Bitwarden', accept: '.json,.csv', howTo: 'From Bitwarden, Vaultwarden or Warden: an unencrypted or password-protected JSON export, or a CSV.' },
};
/** Reads an export into { items: [{ draft, folder, history }], documents, trashed, format }. */
export async function readImport(source, bytes, askPassword) {
  const text = () => td.decode(bytes).replace(/^\uFEFF/, '');
  if (source === '1password') return onePassword(bytes);
  if (source === 'lastpass') return lastPass(text());
  if (source === 'keeper') return keeper(text());
  return bitwarden(bytes, askPassword);
}
/** Saves the items in one request (Vaultwarden's import). Folders are matched by name. */
export async function importItems(a, userKey, items, existingFolders) {
  if (!items.length) return 0;
  const names = [...new Set(items.map((i) => i.folder).filter(Boolean))];
  const byName = Object.fromEntries(existingFolders.map((f) => [f.name, f.id]));
  const folders = await Promise.all(names.map(async (n) => ({ name: await bw.encrypt(n, userKey), ...(byName[n] && { id: byName[n] }) })));
  const now = new Date().toISOString();
  const ciphers = await Promise.all(items.map(async (it) => {
    const r = await V.request(it.draft, null, userKey, userKey);
    if (it.history?.length) r.passwordHistory = await Promise.all(it.history.slice(0, 5).map(async (p) => ({ password: await bw.encrypt(p, userKey), lastUsedDate: now })));
    return r;
  }));
  const folderRelationships = items.map((it, n) => it.folder && { key: n, value: names.indexOf(it.folder) }).filter(Boolean);
  await bw.api(V.sess(a), '/ciphers/import', 'POST', { ciphers, folders, folderRelationships });
  return items.length;
}

// --- exports ---------------------------------------------------------------------------------------------------------------------

const personal = (items) => items.filter((i) => !i.deleted && !i.organizationId && !i.problems && !V.isLocal(i.id));
const n = (s) => (s ? s : null);
export function exportJson(model) {
  const folders = model.folders.map((f) => ({ id: f.id, name: f.name }));
  const items = personal(model.items).map((i) => {
    const o = { id: i.id, organizationId: null, folderId: n(i.folderId), type: i.type, reprompt: i.reprompt ? 1 : 0, name: i.name, notes: n(i.notes), favorite: i.favorite, collectionIds: null,
      fields: i.fields.map((f) => ({ name: f.name, value: f.value, type: f.type, linkedId: f.linkedId ?? null })) };
    if (i.type === 1) o.login = { username: n(i.login.username), password: n(i.login.password), totp: n(i.login.totp), uris: i.login.uris.map((u) => ({ uri: u.uri, match: u.match ?? null })) };
    if (i.type === 2) o.secureNote = { type: 0 };
    if (i.type === 3) o.card = Object.fromEntries(['cardholderName', 'brand', 'number', 'expMonth', 'expYear', 'code'].map((k) => [k, n(i.card?.[k])]));
    if (i.type === 4) o.identity = Object.fromEntries(V.IDENTITY_FIELDS.map(([k]) => [k, n(i.identity?.[k])]));
    if (i.type === 5) o.sshKey = { privateKey: n(i.ssh?.privateKey), publicKey: n(i.ssh?.publicKey), keyFingerprint: n(i.ssh?.fingerprint) };
    if (i.history.length) o.passwordHistory = i.history.map((h) => ({ password: h.password, lastUsedDate: n(h.lastUsedDate) }));
    return o;
  });
  return JSON.stringify({ encrypted: false, folders, items }, null, 2);
}
export function exportCsv(model) {
  const folders = Object.fromEntries(model.folders.map((f) => [f.id, f.name]));
  const rows = ['folder,favorite,type,name,notes,fields,reprompt,login_uri,login_username,login_password,login_totp'];
  for (const i of personal(model.items).filter((x) => x.type === 1 || x.type === 2)) {
    rows.push([folders[i.folderId] || '', i.favorite ? '1' : '', i.type === 1 ? 'login' : 'note', i.name, i.notes || '', i.fields.map((f) => `${f.name}: ${f.value}`).join('\n'),
      i.reprompt ? '1' : '0', (i.login?.uris || []).map((u) => u.uri).join(','), i.login?.username || '', i.login?.password || '', i.login?.totp || ''].map(cell).join(','));
  }
  return `${rows.join('\n')}\n`;
}
/** Items stay encrypted with this account's keys; only this account can import the file again. */
export async function exportAccountEncrypted(saved, userKey) {
  const folders = (saved.folders || []).map((f) => ({ id: f.id, name: f.name }));
  const items = (saved.ciphers || []).filter((c) => !c.organizationId && !c.deletedDate && !V.isLocal(c.id)).map((c) => {
    const o = structuredClone(c);
    for (const k of ['object', 'edit', 'viewPassword', 'permissions', 'attachments', 'organizationUseTotp', 'data', 'deletedDate', '_wardenPending']) delete o[k];
    o.organizationId = null; o.collectionIds = null;
    return o;
  });
  return JSON.stringify({ encrypted: true, encKeyValidation_DO_NOT_EDIT: await bw.encrypt(crypto.randomUUID(), userKey), folders, items }, null, 2);
}
export const PROTECTED_ITERATIONS = 600000;
/** The key for a password-protected export: PBKDF2-SHA256 of the password with the salt (as text), then stretched. */
export async function protectedKey(password, salt, iterations = PROTECTED_ITERATIONS) {
  const k = await crypto.subtle.importKey('raw', te.encode(password), 'PBKDF2', false, ['deriveBits']);
  const mk = new Uint8Array(await crypto.subtle.deriveBits({ name: 'PBKDF2', hash: 'SHA-256', salt: te.encode(salt), iterations }, k, 256));
  return bw.stretch(mk);
}
export async function protectedWith(plainJson, key, salt) {
  return JSON.stringify({ encrypted: true, passwordProtected: true, salt, kdfType: 0, kdfIterations: PROTECTED_ITERATIONS, kdfMemory: null, kdfParallelism: null,
    encKeyValidation_DO_NOT_EDIT: await bw.encrypt(crypto.randomUUID(), key), data: await bw.encrypt(plainJson, key) }, null, 2);
}
export async function exportPasswordProtected(model, password) {
  const salt = bw.b64(crypto.getRandomValues(new Uint8Array(16)));
  return protectedWith(exportJson(model), await protectedKey(password, salt), salt);
}
