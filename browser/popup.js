import * as bw from './bw.js';
import { ART, artSvg } from './art.js';
import { fillTab } from './autofill.js';
import { withLock, withStateLock, mutateAccounts } from './coord.js';

const app = document.getElementById('app');
const local = chrome.storage.local, session = chrome.storage.session; // session = memory only, gone when the browser quits
const td = new TextDecoder();
const collator = new Intl.Collator();

// accounts: ordered list (the order is the autofill priority) of
//   { id, server, email, label, kdf, protectedKey, tokens, lastSync, persistKey? }
// Per account in local storage: `${id}:index5` (encrypted list; entries carry passkeys, match types, note flag), `${id}:ids`,
// `${id}:profile`, `${id}:eq` (equivalent domain groups), `${id}:c:${cipherId}` (raw).
// Per account in session storage: `${id}:key` and `${id}:list` (decrypted list, so an open is a read + JSON.parse).
let st, accounts = [], keys = Object.create(null), lists = Object.create(null), vault = [], equiv = new Map(), tab, host, pageUrl, query = '', wide = false;
// Opened by background.js for a page: #pk=<key> a passkey request or #save=<key>
// an extension-owned save confirmation window. pk / sv are hand-offs from session storage.
const [mode, modeKey] = location.hash.slice(1).split('=');
let pk, sv;
let saveCancelled = false;
let saveTimer;
let saveSent = false; // the save went out: its window stays until there is an answer to read
let saveDropped = false; // the offer was withdrawn after that (a newer password was sent): not to be saved again

function h(tag, props = {}, ...kids) {
  const el = document.createElement(tag);
  for (const [k, v] of Object.entries(props)) {
    if (k.startsWith('on')) el.addEventListener(k.slice(2), v);
    else if (v != null && v !== false) { if (k.includes('-')) el.setAttribute(k, v === true ? '' : String(v)); else el[k] = v; } // data-*, aria-*: attributes
  }
  el.append(...present(kids));
  return el;
}
const present = (kids) => kids.flat().filter((k) => k != null && k !== false && k !== '' && k !== 0); // `n && node` children
/** The success check: it pops in over the vault (or the "Vault added" page) and fades, after a sign-in or an unlock. */
function celebrate() {
  if (globalThis.matchMedia?.('(prefers-reduced-motion: reduce)').matches) return;
  document.documentElement.dataset.arrive = '1';
  setTimeout(() => delete document.documentElement.dataset.arrive, 1100);
}
const render = (...kids) => { app.className = ''; if (app.style) app.style.height = ''; app.replaceChildren(...present(kids)); }; // which would print the others as "false" or "null"
const field = (label, el) => h('label', {}, label, el);
const brandMark = () => h('img', { className: 'mark', src: 'icons/48.png', alt: '' });
const title = (text) => h('h1', {}, h('span', {}, brandMark(), text), themeButton());
const newId = () => crypto.randomUUID().slice(0, 8);
const strip = ({ raw, key, notes, ...listFields }) => (notes ? { ...listFields, note: true } : listFields);
const validList = (items) => Array.isArray(items) && items.every((i) => i && typeof i.id === 'string' && Array.isArray(i.uris)
  && i.uris.every((u) => typeof u === 'string') && (!i.passkeys || Array.isArray(i.passkeys)));
const keyBytes = (encoded) => {
  try {
    const key = typeof encoded === 'string' ? bw.unb64(encoded) : null;
    return bw.isKey(key) ? key : null;
  } catch { return null; }
};
const validAccount = (a) => {
  if (!a || !/^[\w-]{1,64}$/.test(a.id) || typeof a.server !== 'string' || typeof a.email !== 'string') return false;
  try { return /^https?:$/i.test(new URL(a.server).protocol); } catch { return false; }
};
const normalizedAccounts = (list) => {
  const seen = new Set();
  return (Array.isArray(list) ? list : []).filter((a) => validAccount(a) && !seen.has(a.id) && seen.add(a.id));
};
// Keep object identity for buttons/forms while adopting a current storage snapshot.
const adoptAccounts = (next) => {
  const old = new Map(accounts.map((a) => [a.id, a]));
  accounts = normalizedAccounts(next).map((raw) => {
    const a = old.get(raw.id);
    if (!a) return raw;
    // A storage snapshot is authoritative. Remove fields omitted by it so a
    // stale persisted key cannot survive a lock or removal in another window.
    for (const key of Object.keys(a)) if (!Object.prototype.hasOwnProperty.call(raw, key)) delete a[key];
    return Object.assign(a, raw);
  });
  if (st) st.accounts = accounts;
  return accounts;
};
const acct = (id) => accounts.find((a) => a.id === id);
const unlocked = () => accounts.filter((a) => keys[a.id]);
const locked = () => accounts.filter((a) => !keys[a.id]);
const rank = (id) => accounts.findIndex((a) => a.id === id);

// Account changes are patches against the latest storage value. No popup writes
// its old complete array back after another popup has changed it.
const updateAccounts = (mutate) => mutateAccounts(local, async (current) => normalizedAccounts(await mutate(normalizedAccounts(current))))
  .then((next) => adoptAccounts(next));
const patchAccountsUnlocked = async (id, patch) => {
  const current = normalizedAccounts((await local.get('accounts')).accounts);
  const next = current.map((a) => a.id === id ? { ...a, ...patch } : a);
  await local.set({ accounts: next });
  adoptAccounts(next);
  return acct(id);
};
const update = (a, patch) => updateAccounts((list) => list.map((x) => x.id === a.id ? { ...x, ...patch } : x));
const sess = (a, locked = false) => ({
  server: a.server,
  tokens: a.tokens,
  onTokens: (tokens) => locked ? patchAccountsUnlocked(a.id, { tokens }) : update(a, { tokens }),
});
const accountTask = (a, fn) => withStateLock(async () => {
  const latest = normalizedAccounts((await local.get('accounts')).accounts);
  if (!latest.some((x) => x.id === a.id)) return;
  adoptAccounts(latest);
  const current = acct(a.id);
  const cached = await session.get(`${a.id}:key`);
  if (!keys[a.id] || bw.b64(keys[a.id]) !== cached[`${a.id}:key`]) return;
  return fn(current);
});
// A site's letter on a tinted circle, like Warden's item icons on Android; the colour comes from the name.
const AVATARS = ['#4285f4', '#34a853', '#ea4335', '#f9ab00', '#9334e6', '#00acc1'];
const avatar = (name) => {
  const n = (name || '?').replace(/^(https?:\/\/)?(www\.)?/i, '').trim();
  let x = 0;
  for (const c of n) x = (x * 31 + c.codePointAt(0)) >>> 0;
  return h('span', { className: 'avatar', style: `--av: ${AVATARS[x % AVATARS.length]}` }, (n[0] || '?').toUpperCase());
};
// One color per vault, by its place in the vault order.
const COLORS = ['#4dd0e1', '#f9ab00', '#34a853', '#9334e6', '#ea4335'];
const vaultTag = (id) => h('span', { className: 'vault', title: 'Vault' }, h('i', { style: `background: ${COLORS[rank(id) % COLORS.length]}` }), h('span', {}, acct(id)?.label));
// used: { 'account:cipher': time of last fill or passkey sign-in }, kept on this computer only, like Bitwarden's last used.
const markUsed = (i) => {
  if (mode === 'pk' && !pk) return Promise.resolve();
  st.used = { ...(st.used && typeof st.used === 'object' ? st.used : {}), [`${i.a}:${i.id}`]: Date.now() };
  return chrome.runtime.sendMessage({ bwliteUsed: { a: i.a, id: i.id } }).catch(() => {});
};
const byName = (a, b) => collator.compare(a.name, b.name) || collator.compare(a.username, b.username);

// Follows the system's light or dark mode until you pick one; the choice is a per-browser convenience, so localStorage is enough.
function themeButton() {
  const root = document.documentElement;
  const dark = () => (root.dataset.theme ? root.dataset.theme === 'dark' : !!globalThis.matchMedia?.('(prefers-color-scheme: dark)').matches);
  const label = () => (dark() ? 'Light' : 'Dark');
  const b = h('button', {
    type: 'button', className: 'quiet', title: 'Switch between light and dark',
    onclick: () => {
      root.dataset.theme = dark() ? 'light' : 'dark';
      try { localStorage.theme = root.dataset.theme; } catch {}
      b.textContent = label();
    },
  }, label());
  return b;
}

// Disables the button while fn runs and shows any error under the form.
async function run(btn, err, fn) {
  btn.disabled = true;
  err.textContent = '';
  try {
    await fn();
  } catch (e) {
    err.textContent = e?.message || String(e);
  } finally {
    btn.disabled = false;
  }
}

async function start() {
  let s;
  [st, s, [tab]] = await Promise.all([
    local.get(['accounts', 'used', 'deviceId', 'neverLock', 'server', 'email', 'kdf', 'protectedKey', 'tokens', 'persistKey', 'rememberEmail', 'loginServer', 'settings', 'neverSave']),
    session.get(null), chrome.tabs.query({ active: true, currentWindow: true })]);
  // The Windows Hello window (#unlock=hello) fills the page you were on, not itself, and fills its own window.
  if (mode === 'unlock') {
    document.documentElement.dataset.windowed = '1';
    if (modeKey === 'hello') document.documentElement.dataset.hellowait = '1';
    const win = await chrome.windows.getLastFocused({ windowTypes: ['normal'] }).catch(() => null);
    if (win) [tab] = await chrome.tabs.query({ active: true, windowId: win.id }).catch(() => [tab]);
  }
  bw.setDefaultMatch?.(st.settings?.uriMatch); // Settings > Autofill > Default URI match detection
  // The toolbar button pressed while the full vault is the tab on screen: back to the small window (that tab closes).
  // (0.9.20) The vault tab is left alone when the popup opens over it: closing the tab on screen closed the popup too in
  // Brave, which then wouldn't reopen it, so Warden ended up in a separate window.
  if (mode === 'pk') {
    if (!(pk = s[`pk:${modeKey}`])) return window.close();
    if (!['create', 'get'].includes(pk.kind) || typeof pk.id !== 'string' || !Number.isInteger(pk.tabId)
      || typeof pk.origin !== 'string' || !pk.options || typeof pk.options !== 'object') {
      session.remove(`pk:${modeKey}`);
      return window.close();
    }
    tab = { id: pk.tabId, url: pk.url || pk.origin }; // the whole URL: a login may match only part of the site
    addEventListener('pagehide', () => answer(CANCEL)); // closing the window cancels
    pkTimer = setTimeout(() => answer(TIMEOUT), pk.expires - Date.now()); // a missing expires times out at once
  }
  if (mode === 'save') {
    if (!(sv = s[`save:${modeKey}`])) return closeSave();
    saveCancelled = false;
    let offer;
    try { offer = new URL(sv.origin); } catch { return closeSave(); }
    if (!['add', 'update'].includes(sv.kind) || !/^https?:$/i.test(offer.protocol) || offer.origin !== sv.origin
      || !Number.isFinite(sv.expires) || sv.expires <= Date.now() || typeof sv.password !== 'string'
      || (sv.kind === 'update' && (!/^[\w-]{1,64}$/.test(sv.a) || typeof sv.id !== 'string'))) return closeSave();
    // The background authenticated the originating tab and origin before it
    // opened this extension window. Do not rely on whichever tab happens to
    // be active now, and never allow a web page to frame this view.
    if (!Number.isInteger(sv.tabId) || window !== top) return closeSave();
    tab = { id: sv.tabId, url: sv.origin };
    saveTimer = setTimeout(closeSave, sv.expires - Date.now());
  } else if (window !== top) return; // a web page framing the full popup gets nothing
  pageUrl = /^https?:\/\//i.test(tab?.url) ? tab.url : null;
  host = pageUrl && new URL(pageUrl).hostname;
  if (!st.accounts && st.protectedKey) s = await migrate();
  const rawAccounts = st.accounts;
  accounts = normalizedAccounts(rawAccounts);
  // Persisted keys are restored under the same state lock as lock/removal.
  // Re-read each account before publishing a key so a suspended decrypt cannot
  // resurrect an account that another popup just removed.
  await withStateLock(async () => {
    const latest = normalizedAccounts((await local.get('accounts')).accounts);
    adoptAccounts(latest);
    const currentSession = await session.get(null);
    for (const a of accounts) {
      const sessionKey = keyBytes(currentSession[`${a.id}:key`]);
      const persisted = keyBytes(a.persistKey);
      const key = sessionKey || persisted;
      if (!key) continue;
      keys[a.id] = key;
      if (!sessionKey) await session.set({ [`${a.id}:key`]: bw.b64(key) });
    }
    if (!Array.isArray(rawAccounts) || accounts.length !== rawAccounts.length) {
      const clean = normalizedAccounts(accounts);
      await local.set({ accounts: clean });
      adoptAccounts(clean);
    }
  });
  // The save offer is a tiny extension-owned window. It must never fall
  // through to the full login/unlock/vault views when its account closed.
  if (mode === 'save' && (!accounts.length || !unlocked().length)) return closeSave();
  // the popup closes when you go and read the mail with the code: carry on where that login was
  const waiting = !mode && Date.now() - s.login?.at < CODE_LASTS && s.login;
  if (mode === 'login') return altLoginView(modeKey);
  // Just unlocked with Windows Hello: the vault arrives with a check that fades, so it follows on from the prompt.
  if (!mode && Date.now() - (s.arrive || 0) < 10000) {
    session.remove('arrive').catch(() => {});
    if (!matchMedia('(prefers-reduced-motion: reduce)').matches) {
      document.documentElement.dataset.arrive = '1';
      setTimeout(() => delete document.documentElement.dataset.arrive, 1100);
    }
  }
  if (mode === 'sendfile') return unlocked().length ? sendFormView(true) : accounts.length ? unlockView() : loginView();
  if (!accounts.length) return loginView(waiting);
  if (!unlocked().length) return waiting ? loginView(waiting) : unlockView();
  const loading = loadVaults(await session.get(null)); // not s: another window may have synced since
  // an offer can be shown without the lists, so a server that doesn't answer must not keep its window empty
  const problems = await (mode === 'save' ? Promise.race([loading, new Promise((r) => setTimeout(r, 3000))]) : loading);
  if (waiting) return loginView(waiting);
  vaultView();
  if (problems) status(problems);
  if (mode !== 'save') refreshStale(); // for a passkey too: it may have been made on another device
}

// 0.1/0.2 stored one account in flat keys. Move it into the accounts list; its cached vault is re-synced.
async function migrate() {
  return withStateLock(async () => {
    const latest = await local.get(['accounts', 'server', 'email', 'kdf', 'protectedKey', 'tokens', 'persistKey', 'deviceId', 'neverLock']);
    if (Array.isArray(latest.accounts)) return session.get(null);
    const a = { id: newId(), server: latest.server, email: latest.email, label: latest.email, kdf: latest.kdf,
      protectedKey: latest.protectedKey, tokens: latest.tokens };
    if (latest.neverLock && latest.persistKey) a.persistKey = latest.persistKey;
    st = { deviceId: latest.deviceId, neverLock: latest.neverLock, accounts: [a] };
    await local.clear();
    await local.set(st);
    await session.clear();
    return {};
  });
}

// "Never lock" (like Bitwarden's Never timeout) also keeps the key in local storage so it survives a browser restart.
// from: the protected key it was unlocked from.
async function setKey(a, key, from) {
  await withStateLock(async () => {
    const latest = normalizedAccounts((await local.get('accounts')).accounts);
    if (!latest.some((x) => x.id === a.id)) return;
    adoptAccounts(latest);
    if (from && acct(a.id).protectedKey !== from) throw new Error('Logged in again in another window meanwhile; try once more');
    const current = acct(a.id);
    const k = bw.b64(key);
    const { neverLock } = await local.get('neverLock');
    const next = latest.map((x) => {
      if (x.id !== a.id) return x;
      const copy = { ...x };
      if (neverLock) copy.persistKey = k;
      else delete copy.persistKey;
      return copy;
    });
    keys[a.id] = key;
    await local.set({ accounts: next });
    adoptAccounts(next);
    const had = (await session.get(`${a.id}:key`))[`${a.id}:key`];
    if (had && had !== k) { // logged in again after a change of keys elsewhere: the old list must not pass for the new key's
      delete lists[a.id];
      await session.remove(`${a.id}:list`);
      await local.remove([`${a.id}:index5`, `${a.id}:profile`]);
    }
    await session.set({ [`${current.id}:key`]: k });
  });
}

async function setList(a, items, persist = true) {
  if (acct(a.id) !== a || !keys[a.id]) return;
  if (!validList(items)) throw new Error('Vault cache is invalid');
  lists[a.id] = items;
  merge();
  const list = JSON.stringify(items);
  await Promise.all([
    session.set({ [`${a.id}:list`]: list }),
    persist && local.set({ [`${a.id}:index5`]: await bw.encrypt(list, keys[a.id]) }),
  ]);
}

function merge() {
  const parts = unlocked().map((a) => Array.isArray(lists[a.id]) ? lists[a.id] : []);
  vault = parts.length === 1 ? parts[0] : parts.flat().sort(byName);
}

// Loads every unlocked account that isn't loaded yet; one failing account doesn't block the others.
async function loadVaults(s = {}) {
  const todo = unlocked().filter((a) => !lists[a.id]);
  const res = await Promise.allSettled(todo.map((a) => accountTask(a, () => loadAccount(a, s)).then((r) => r === 'sync' && syncAccount(a))));
  merge();
  await loadEquiv();
  return failures(todo, res);
}

async function loadAccount(a, s) {
  if (acct(a.id) !== a || !keys[a.id] || lists[a.id]) return; // another window's sync may have brought the list already
  const cachedKey = s[`${a.id}:key`];
  if (s[`${a.id}:list`] && keyBytes(cachedKey) && bw.b64(keys[a.id]) === cachedKey) {
    try {
      const cached = JSON.parse(s[`${a.id}:list`]);
      if (validList(cached)) return (lists[a.id] = cached);
    } catch {}
    await session.remove(`${a.id}:list`);
  } else if (s[`${a.id}:list`]) {
    await session.remove([`${a.id}:list`, `${a.id}:key`]);
  }
  const { [`${a.id}:index5`]: index } = await local.get(`${a.id}:index5`);
  if (!index) {
    await local.remove([`${a.id}:index`, `${a.id}:index2`, `${a.id}:index3`, `${a.id}:index4`]);
    return 'sync'; // loadVaults syncs it after the lock is released
  }
  try {
    const cached = JSON.parse(td.decode(await bw.decrypt(index, keys[a.id])));
    if (!validList(cached)) throw new Error('cached list is invalid');
    await setList(a, cached, false);
  } catch {
    await local.remove([`${a.id}:index`, `${a.id}:index2`, `${a.id}:index3`, `${a.id}:index4`, `${a.id}:index5`]);
    return 'sync'; // loadVaults syncs it after the lock is released
  }
}

const loadEquiv = async () => {
  const stored = await local.get(accounts.map((a) => `${a.id}:eq`));
  equiv = new Map(accounts.map((a) => [a.id, bw.equivalents(stored[`${a.id}:eq`])]));
  return equiv;
};

const failures = (todo, res) =>
  res.map((r, i) => r.status === 'rejected' && `${todo[i].label}: ${r.reason?.message || String(r.reason)}`).filter(Boolean).join('\n');

// Sync button / Ctrl+S, refreshStale() on open, and an account with no local data yet. Unchanged items aren't decrypted again.
// The download runs outside the state lock so background.js (autofill, badge) isn't blocked while it waits on the network.
// `<account>:writes` changes with every server answer applied in any window (a sync, save or delete). A sync that was asked
// for before the last change may be older than it and would undo it here, so then the vault is downloaded again instead.
const marker = async (a) => { // call it in an accountTask
  const name = `${a.id}:writes`, { [name]: now } = await session.get(name);
  return now || mark(a); // locking clears it, so a missing one must not look unchanged
};
const mark = async (a) => { const id = newId(); await session.set({ [`${a.id}:writes`]: id }); return id; };
// Travel mode (set in Warden's tab): only the chosen folders are kept on this computer.
const travelOnly = async (a, sync) => {
  const k = `${a.id}:travel`, { [k]: t } = await local.get(k);
  if (!Array.isArray(t?.folders)) return sync;
  const keep = new Set(t.folders);
  return { ...sync, ciphers: (sync.ciphers || []).filter((c) => c.folderId && keep.has(c.folderId) && !c.organizationId) };
};
const syncAccount = async (a) => {
  if (acct(a.id) !== a || !keys[a.id]) return;
  const before = await accountTask(a, () => marker(a));
  if (!before) return; // locked or removed
  const sync = await travelOnly(a, await bw.api(sess(a), '/sync'));
  const res = await accountTask(a, async () => {
    if (await marker(a) !== before) return 'again';
    await mark(a);
    return syncAccountNow(a, sync);
  });
  return res === 'again' ? syncAccount(a) : res;
};
async function syncAccountNow(a, sync) {
  const p = `${a.id}:`;
  if (acct(a.id) !== a || !keys[a.id]) return;
  const prev = new Map((Array.isArray(lists[a.id]) ? lists[a.id] : []).map((i) => [i.id, i]));
  const items = (await bw.decryptVault(sync, keys[a.id], prev)).map((i) => ({ ...strip(i), a: a.id }));
  if (acct(a.id) !== a || !keys[a.id]) return;
  const ids = sync.ciphers.map((c) => c.id), keep = new Set(ids);
  const stored = await local.get(`${p}ids`);
  const old = Array.isArray(stored[`${p}ids`]) ? stored[`${p}ids`] : [];
  // raw ciphers stored one key per item so editing reads just the one it needs
  await local.remove(old.filter((id) => !keep.has(id)).map((id) => `${p}c:${id}`));
  const d = sync.domains || {};
  const eq = [...(d.equivalentDomains || []), ...(d.globalEquivalentDomains || []).filter((g) => !g.excluded).map((g) => g.domains)];
  // only what decrypting needs; the rest of the profile (hint, names, security stamp) stays off disk
  const profile = { privateKey: sync.profile.privateKey, organizations: (sync.profile.organizations || []).map(({ id, key }) => ({ id, key })) };
  await local.set({ [`${p}profile`]: profile, [`${p}ids`]: ids, [`${p}eq`]: eq, ...Object.fromEntries(sync.ciphers.map((c) => [`${p}c:${c.id}`, c])) });
  await setList(a, items);
  await local.set({ [`${p}full`]: { folders: sync.folders || [], collections: sync.collections || [], sends: sync.sends || [], profile: { ...sync.profile }, ciphers: sync.ciphers || [], at: Date.now() } });
  await patchAccountsUnlocked(a.id, { lastSync: Date.now() });
  await loadEquiv();
}

// Opening or unlocking the popup syncs vaults last synced over 5 minutes ago, in the background, so a change made in another
// client (a new TOTP secret, a changed password) shows up without pressing sync.
const refreshStale = () => syncAccounts(unlocked().filter((a) => Date.now() - (a.lastSync || 0) > 5 * 60e3));
const syncAll = () => syncAccounts(unlocked());
let syncing = false; // the sync button was clicked and isn't done
let notice = ''; // a sync problem the list has yet to show
async function syncAccounts(todo) {
  if (!todo.length) return;
  const res = await Promise.allSettled(todo.map(syncAccount));
  const shown = refreshView(), problems = failures(todo, res);
  if (!shown) notice = problems; // an edit form or another view is open; the list shows it when it returns
  else if (problems) status(problems);
}

// Redraws the login or passkey list with new data. False if something else is open: it is left alone.
function refreshView() {
  merge();
  const q = document.getElementById('search');
  if (q) {
    const focused = document.activeElement === q, at = q.selectionStart;
    vaultView();
    const fresh = document.getElementById('search');
    if (focused) (fresh.focus(), fresh.setSelectionRange?.(at, at));
    return true;
  }
  if (!pk || pkBusy || !document.getElementById('passkeys')) return false;
  const target = document.getElementById('target')?.value;
  const focused = document.activeElement?.closest('button'), key = (b) => b.value || b.textContent; // value: its passkey or login
  passkeyView();
  if (target) document.getElementById('target').value = target;
  if (focused) [...app.querySelectorAll('button')].find((b) => key(b) === key(focused))?.focus();
  return true;
}

const CODE_LASTS = 5 * 60e3; // what Bitwarden gives an emailed code

// waiting: a login whose code was emailed before the popup closed: { server, email, message, kind, provider, at }
// Two steps, laid out like Bitwarden's: your email first (with the server picked at the bottom: bitwarden.com,
// bitwarden.eu or your own), then the master password, then a two-step code if the account asks for one.
const REGIONS = [['https://vault.bitwarden.com', 'bitwarden.com'], ['https://vault.bitwarden.eu', 'bitwarden.eu']];
/** A login that worked (master password, passkey or single sign-on): the vault is added, or the same one updated in place. */
async function addLoggedIn(srv, mail, r) {
  const old = accounts.find((a) => a.server === srv && a.email.toLowerCase() === mail.toLowerCase());
  const fields = { kdf: r.kdf, protectedKey: r.protectedKey, tokens: r.tokens, ...(r.twoFactorToken && { twoFactorToken: r.twoFactorToken }) };
  const a = old || { id: newId(), server: srv, email: mail, label: mail, ...fields }; // named after its email; rename it in Vaults
  await (old ? update(old, fields) : updateAccounts((list) => [...list, a]));
  await setKey(a, r.userKey);
  await syncAccount(a);
  merge();
  return a;
}

// --- Log in with passkey and Use single sign-on: in their own small window (#login=passkey / #login=sso), since the
// toolbar popup closes as soon as another tab takes the focus. The passkey is asked for in a tab of your server's web
// vault (a passkey only answers its own site); single sign-on ends at the web vault's sso-connector page, read here.
function openLoginWindow(kind, draft) {
  session.set({ loginDraft: { ...draft, at: Date.now() } }).then(() => chrome.windows.create({ url: chrome.runtime.getURL(`popup.html#login=${kind}`), type: 'popup', width: 400, height: 640, focused: true }))
    .catch((e) => status(e.message));
  if (!mode) window.close();
}
const b64uToBytes = (v) => bw.unb64(String(v).replace(/-/g, '+').replace(/_/g, '/') + '==='.slice((String(v).length + 3) % 4));
async function serverTab(server, path = '/') {
  const tab = await chrome.tabs.create({ url: `${server}${path}`, active: true });
  await chrome.windows.update(tab.windowId, { focused: true }).catch(() => {});
  for (let i = 0; i < 150; i++) { const t = await chrome.tabs.get(tab.id).catch(() => null); if (!t) throw new Error('The tab was closed'); if (t.status === 'complete') break; await new Promise((ok) => setTimeout(ok, 200)); }
  return tab;
}
async function altLoginView(kind) {
  const { loginDraft: d } = await session.get('loginDraft');
  if (!d?.server || Date.now() - d.at > 15 * 60e3) return loginView();
  if (!st.deviceId) await local.set({ deviceId: (st.deviceId = crypto.randomUUID()) });
  const err = h('p', { className: 'err' }), host = (() => { try { return new URL(d.server).host; } catch { return d.server; } })();
  const done = async (a) => {
    await session.remove('loginDraft');
    celebrate();
    render(title('Warden'), h('div', { className: 'altdone' }, icon('shield'), h('h2', {}, 'Vault added'), h('p', { className: 'muted' }, `${a.email} is ready. Open Warden from the toolbar.`)),
      h('button', { className: 'primary wide', onclick: () => window.close() }, 'Close'));
    setTimeout(() => window.close(), 2500);
  };
  if (kind === 'passkey') {
    const go = h('button', { className: 'primary wide' }, icon('key'), 'Use my passkey');
    const start = () => run(go, err, async () => {
      const { options, token } = await bw.passkeyOptions(d.server);
      const salt = bw.b64(await bw.loginPrfSalt());
      const tab = await serverTab(d.server);
      let res;
      try {
        [{ result: res }] = await chrome.scripting.executeScript({ target: { tabId: tab.id }, world: 'MAIN', args: [options, salt], func: async (o, saltB64) => {
          const buf = (v) => Uint8Array.from(atob(String(v).replace(/-/g, '+').replace(/_/g, '/') + '==='.slice((String(v).length + 3) % 4)), (c) => c.charCodeAt(0));
          const u = (b) => btoa(String.fromCharCode(...new Uint8Array(b))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
          try {
            const c = await navigator.credentials.get({ publicKey: { challenge: buf(o.challenge), rpId: o.rpId, timeout: o.timeout || 60000, userVerification: o.userVerification || 'required',
              allowCredentials: (o.allowCredentials || []).map((x) => ({ type: 'public-key', id: buf(x.id), transports: x.transports })),
              extensions: { prf: { eval: { first: buf(saltB64.replace(/\+/g, '-').replace(/\//g, '_')) } } } } });
            const prf = c.getClientExtensionResults().prf?.results?.first;
            return { assertion: { id: c.id, rawId: u(c.rawId), type: c.type, extensions: {}, response: { authenticatorData: u(c.response.authenticatorData),
              clientDataJSON: u(c.response.clientDataJSON), signature: u(c.response.signature), userHandle: c.response.userHandle ? u(c.response.userHandle) : null } }, prf: prf ? u(prf) : null };
          } catch (e) { return { error: e.name === 'NotAllowedError' ? 'Cancelled, or no passkey for this site' : e.message }; }
        } });
      } finally { chrome.tabs.remove(tab.id).catch(() => {}); chrome.windows.getCurrent?.().then((w) => chrome.windows.update(w.id, { focused: true })).catch(() => {}); }
      if (!res || res.error) throw new Error(res?.error || 'The passkey didn\'t answer');
      const r = await bw.passkeyLogin(d.server, token, res.assertion, res.prf && b64uToBytes(res.prf), st.deviceId);
      await done(await addLoggedIn(d.server, r.email, r));
    });
    render(title('Log in with passkey'),
      h('p', { className: 'muted' }, `Warden opens ${host} in a tab, where your browser or Windows asks for the passkey you saved for your account. The passkey needs encryption turned on (web vault: Settings > Security > Login with passkey).`),
      go, err, h('button', { className: 'link', onclick: () => window.close() }, 'Cancel'));
    go.onclick = start;
    return;
  }
  // single sign-on: the organization's identifier, its sign-in page in a tab, then the master password
  const ident = h('input', { required: true, value: d.sso || '', placeholder: 'your-organization', 'aria-label': 'SSO identifier' });
  const go = h('button', { className: 'primary wide' }, 'Log in');
  const form = h('form', { className: 'login', onsubmit: (e) => { e.preventDefault(); run(go, err, async () => {
    const id = ident.value.trim();
    await local.set({ ssoIdentifier: id });
    const redirect = `${d.server}/sso-connector.html`;
    const { url, verifier, state } = await bw.ssoStart(d.server, id, redirect);
    let tab; // the listeners first: the identity server may redirect before the tab is even returned
    const code = await new Promise((ok, no) => {
      const early = [];
      const seen = (tabId, info) => {
        if (!tab) return early.push([tabId, info]);
        if (tabId !== tab.id || !info.url?.startsWith(redirect)) return;
        stop();
        const q = new URL(info.url).searchParams;
        if (q.get('state') !== state) return no(new Error('The sign-in answered for another request; try again'));
        q.get('code') ? ok(q.get('code')) : no(new Error(q.get('error_description') || q.get('error') || 'Single sign-on didn\'t finish'));
      };
      const gone = (tabId) => tabId === tab.id && (stop(), no(new Error('The sign-in tab was closed')));
      const stop = () => { chrome.tabs.onUpdated.removeListener(seen); chrome.tabs.onRemoved.removeListener(gone); };
      chrome.tabs.onUpdated.addListener(seen); chrome.tabs.onRemoved.addListener(gone);
      chrome.tabs.create({ url, active: true }).then(async (t) => {
        tab = t;
        chrome.windows.update(t.windowId, { focused: true }).catch(() => {});
        for (const [id, info] of early) seen(id, info);
        const now = await chrome.tabs.get(t.id).catch(() => null);
        if (now?.url?.startsWith(redirect)) seen(t.id, { url: now.url });
      }, (e) => { stop(); no(e); });
    });
    chrome.tabs.remove(tab.id).catch(() => {});
    chrome.windows.getCurrent?.().then((w) => chrome.windows.update(w.id, { focused: true })).catch(() => {});
    await afterCode(id, code, verifier, redirect);
  }); } }, field('SSO identifier', ident), go, err);

  // the code from the sign-in page: a 2-step code if the account has one, then whichever way the vault opens
  const afterCode = async (identifier, code, verifier, redirect, twoFactor) => {
    let r;
    try { r = await bw.ssoLogin(d.server, code, verifier, redirect, st.deviceId, twoFactor); } catch (e) {
      if (e.need !== '2fa') throw e;
      return codeStep(e, (tf) => afterCode(identifier, code, verifier, redirect, tf));
    }
    r = { ...r, email: r.email || d.email };
    const finish = async (userKey, extra = {}) => {
      const a = await addLoggedIn(d.server, r.email, { ...r, userKey });
      await update(a, { sso: identifier, ...extra });
      await done(a);
    };
    if (r.keyConnectorUrl) { // the organization keeps the key that opens the vault
      const mk = await bw.keyConnectorKey(r.keyConnectorUrl, r.tokens.access);
      return finish(await bw.userKeyFromMasterKey(r.protectedKey, mk), { keyConnector: r.keyConnectorUrl });
    }
    if (r.tde) { // trusted devices: this one, if it was trusted before; else an approval (or the master password)
      const slot = `tde:${d.server}|${r.email.toLowerCase()}`, dk = (await local.get(slot))[slot];
      if (dk && r.tde.encryptedPrivateKey && r.tde.encryptedUserKey) {
        try { return await finish(await bw.trustedDeviceKey(r.tde, bw.unb64(dk)), { trusted: true }); } catch { await local.remove(slot); }
      }
      return approvalStep(r, slot, finish);
    }
    if (!r.protectedKey) throw new Error('Your organization opens vaults in a way Warden doesn\'t support yet');
    masterStep(r, finish);
  };
  const codeStep = (e, retry) => {
    let provider = e.canApp ? 0 : 1;
    const box = h('input', { inputMode: 'numeric', autocomplete: 'one-time-code', required: true, 'aria-label': 'Code' });
    const btn = h('button', { className: 'primary wide' }, 'Continue'), e2 = h('p', { className: 'err' });
    const label = h('p', { className: 'muted' });
    const paintLabel = () => { label.textContent = provider === 0 ? 'Enter the 6-digit code from your authenticator app.' : `Enter the code emailed to ${e.to || 'you'}.`; };
    const mail = h('button', { type: 'button', className: 'link', hidden: !e.canEmail, onclick: () => run(mail, e2, async () => {
      await bw.ssoSendEmail(d.server, e.email || d.email, e.session, st.deviceId);
      provider = 1; paintLabel(); mail.textContent = 'Send a new code'; box.focus();
    }) }, e.canApp ? 'Email me a code instead' : 'Email me a code');
    paintLabel();
    if (/didn't work/.test(e.message)) e2.textContent = e.message;
    render(title('Two-step login'), label, h('form', { className: 'login', onsubmit: (ev) => { ev.preventDefault(); run(btn, e2, () => retry({ provider, value: box.value.trim() })); } },
      field('Code', box), btn, mail, e2));
    if (!e.canApp && e.canEmail) mail.click();
    box.focus();
  };
  const masterStep = (r, finish) => {
    const pw = h('input', { type: 'password', required: true, autocomplete: 'current-password' });
    const btn = h('button', { className: 'primary wide' }, 'Unlock');
    const e2 = h('p', { className: 'err' });
    render(title('Single sign-on'), h('p', { className: 'muted' }, `Signed in as ${r.email}. Your organization keeps your vault locked with your master password: enter it to open it.`),
      h('form', { className: 'login', onsubmit: (e) => { e.preventDefault(); run(btn, e2, async () => finish(await bw.unlock(pw.value, r.email, r.kdf, r.protectedKey))); } },
        field('Master password', pw), btn, e2));
    pw.focus();
  };
  // A new device of an organization with trusted devices: approved from another device of yours or by an administrator
  // (Warden shows the fingerprint phrase to compare), or opened with the master password. Then remembered, if ticked.
  const approvalStep = (r, slot, finish) => {
    const remember = h('input', { type: 'checkbox', checked: true });
    const e2 = h('p', { className: 'err' });
    const trustAndFinish = async (userKey) => {
      let extra = {};
      if (remember.checked) {
        const dk = await bw.trustDevice({ server: d.server, tokens: r.tokens }, st.deviceId, userKey);
        await local.set({ [slot]: bw.b64(dk) });
        extra = { trusted: true };
      }
      await finish(userKey, extra);
    };
    const ask = (admin) => run({}, e2, async () => {
      const T = await import('./tools.js');
      const req = await bw.askApproval(d.server, r.email, st.deviceId, { admin, s: { server: d.server, tokens: r.tokens }, protectedKey: r.protectedKey });
      const phrase = await T.fingerprint(r.email, req.publicKey);
      let stopped = false;
      render(title(admin ? 'Admin approval requested' : 'Approve from your other device'),
        h('p', { className: 'muted' }, admin ? 'Your administrator has been asked to approve this device. This window finishes by itself once they do; you can leave it open.'
          : 'Open Bitwarden or Warden on a device that\'s logged in, and approve the request there. Check that it shows this fingerprint phrase:'),
        h('div', { className: 'phrase' }, ...phrase.split('-').map((w) => h('span', {}, w))),
        h('p', { className: 'context center' }, 'Waiting for approval…'), e2,
        h('button', { className: 'link', onclick: () => { stopped = true; approvalStep(r, slot, finish); } }, 'Back'));
      while (!stopped) {
        let key = null;
        try { key = await req.poll(); } catch (x) { if (/denied/.test(x.message)) { e2.textContent = x.message; return; } }
        if (key) return trustAndFinish(key);
        await new Promise((ok) => setTimeout(ok, admin ? 5000 : 2500));
      }
    });
    render(title('Log in initiated'), h('p', { className: 'muted' }, `Signed in as ${r.email}. This device isn't trusted yet: choose how to open your vault here.`),
      h('div', { className: 'altlogin' },
        r.tde.otherDevice ? h('button', { className: 'wide alt', onclick: () => ask(false) }, icon('users'), 'Approve from your other device') : '',
        r.tde.adminApproval ? h('button', { className: 'wide alt', onclick: () => ask(true) }, icon('shield'), 'Request admin approval') : '',
        r.protectedKey && r.hasMasterPassword ? h('button', { className: 'wide alt', onclick: () => masterStep(r, (k, extra) => trustAndFinish(k, extra)) }, icon('key'), 'Approve with master password') : ''),
      h('label', { className: 'check' }, remember, 'Remember this device'), e2);
  };
  render(title('Use single sign-on'), h('p', { className: 'muted' }, `Enter your organization's SSO identifier for ${host}. Its sign-in page opens in a tab.`), form,
    h('button', { className: 'link', onclick: () => window.close() }, 'Cancel'));
  ident.value ||= (await local.get('ssoIdentifier')).ssoIdentifier || '';
  ident.focus();
  if (d.sso && d.auto) form.requestSubmit?.(); // unlocking a vault that came from single sign-on
}

function loginView(waiting) {
  if (mode === 'save') return closeSave();
  const remembered = st.rememberEmail ?? null;
  const server = h('input', { value: waiting ? waiting.server : st.loginServer || accounts.at(-1)?.server || '', required: true, placeholder: 'https://vault.example.com', inputMode: 'url' });
  const email = h('input', { value: waiting ? waiting.email : remembered || '', inputMode: 'email', required: true, autocomplete: 'username' }); // not type=email: that refuses letters like ł
  const pw = h('input', { type: 'password', required: true, autocomplete: 'current-password' });
  const code = h('input', { autocomplete: 'one-time-code' });
  const codeField = h('label', { hidden: true }, h('span'), code);
  const remember = h('input', { type: 'checkbox', checked: remembered != null || !accounts.length });
  const btn = h('button', { className: 'primary wide' }, 'Continue');
  const err = h('p', { className: 'err' });
  const send = h('button', { type: 'button', className: 'link', hidden: true, onclick: () => form.reportValidity() && submit({ kind: 'send' }) });
  const app = h('button', { type: 'button', className: 'link', hidden: true, onclick: () => { ask({ ...need, provider: 0, message: 'Authenticator code' }); code.focus(); } }, 'Use the authenticator app instead');
  // "Verify your identity", like Bitwarden's: the code, "Don't ask again on this device for 30 days", and the recovery code
  const verifySub = h('p', { className: 'muted' });
  const verifyTop = h('div', { className: 'verifytop', hidden: true }, artSvg('verify'), h('h2', {}, 'Verify your identity'), verifySub);
  const rememberDevice = h('input', { type: 'checkbox', checked: true });
  const rememberRow = h('label', { className: 'check', hidden: true }, rememberDevice, 'Don\'t ask again on this device for 30 days');
  const recovery = h('input', { autocomplete: 'off', spellcheck: false, autocapitalize: 'characters' });
  const recoveryField = h('label', { hidden: true }, 'Recovery code', recovery,
    h('small', { className: 'muted' }, 'It turns two-step login off for this account and logs you in. Turn it back on afterwards in your web vault, and keep the new recovery code it gives you.'));
  let recovering = false;
  const useRecovery = h('button', { type: 'button', className: 'wide alt', hidden: true, onclick: () => { recovering = !recovering; paintVerify(); (recovering ? recovery : code).focus(); } }, 'Use your recovery code');
  const orLine = h('p', { className: 'or', hidden: true }, h('span', {}, 'or'));
  let need, cancelled = false, step = waiting ? 2 : 1;
  const ask = (n) => {
    need = n;
    code.value = '';
    codeField.hidden = false;
    codeField.firstChild.textContent = n.message;
    app.hidden = n.provider !== 1 || !n.canApp;
    if (n.provider === 0) session.remove('login'); else session.set({ login: n });
    send.hidden = n.provider === 0 && !n.canEmail;
    send.textContent = n.provider === 0 ? 'Email me a code instead' : 'Send a new code';
    recovering = false;
    paintVerify();
  };
  function paintVerify() {
    const on = !!need;
    verifyTop.hidden = rememberRow.hidden = !on || recovering;
    const twoStep = on && need.kind === '2fa';
    rememberRow.hidden ||= !twoStep;
    useRecovery.hidden = orLine.hidden = !twoStep;
    useRecovery.textContent = recovering ? 'Use a verification code' : 'Use your recovery code';
    recoveryField.hidden = !recovering;
    recovery.required = recovering;
    codeField.hidden = !on || recovering;
    if (recovering) send.hidden = app.hidden = true;
    else if (on) { app.hidden = need.provider !== 1 || !need.canApp; send.hidden = need.provider === 0 && !need.canEmail; }
    if (on) verifySub.textContent = need.kind === 'device' ? 'This device is new to your account. Enter the code that was emailed to you.'
      : need.provider === 1 ? 'Enter the code that was emailed to you' : 'Enter the code from your authenticator app';
    if (step === 2) paint();
  }
  // The server is kept as soon as it looks like one (and on Enter, which goes on to the email), so closing the popup
  // to copy the email from somewhere doesn't lose it.
  const keepServer = () => {
    const srv = server.value.trim().replace(/\/+$/, '');
    if (/^https?:\/\/[^\s/]+\.?[^\s/]*/i.test(srv) && srv !== st.loginServer) local.set({ loginServer: (st.loginServer = srv) }).catch(() => {});
  };
  server.addEventListener('input', keepServer);
  server.addEventListener('change', keepServer);
  server.addEventListener('keydown', (e) => {
    if (e.key !== 'Enter' || step !== 1 || email.value.trim()) return; // with an email in, Enter is Continue as before
    e.preventDefault();
    keepServer();
    if (/^https?:\/\/[^\s/]+/i.test(server.value.trim())) { err.textContent = ''; email.focus(); } else err.textContent = 'Enter your server\'s address, starting with https://';
  });
  server.oninput = email.oninput = () => { // a code is for the account it was asked for
    paintRegion();
    if (!need) return;
    need = null;
    codeField.hidden = send.hidden = app.hidden = true;
    session.remove('login');
    paintVerify();
  };
  // while a request runs only Cancel works, so its answer is always for what the form shows
  const lock = (on) => {
    for (const i of [server, email, pw, code, recovery]) i.readOnly = on;
    send.disabled = app.disabled = notYou.disabled = remember.disabled = regionBtn.disabled = useRecovery.disabled = rememberDevice.disabled = on;
  };
  const submit = (again) => !btn.disabled && run(btn, err, async () => {
    lock(true);
    const srv = server.value.trim().replace(/\/+$/, ''), mail = email.value.trim();
    // the same vault again (after a master password or KDF change elsewhere) is logged in again in place
    const old = accounts.find((a) => a.server === srv && a.email.toLowerCase() === mail.toLowerCase());
    if (!st.deviceId) await local.set({ deviceId: (st.deviceId = crypto.randomUUID()) }); // one id per install avoids new-device emails
    if (recovering && need?.server === srv && need.email === mail) { // the recovery code turns two-step login off, then the login goes on without a code
      await bw.recover(srv, mail, pw.value, recovery.value);
      need = null; recovering = false; recovery.value = '';
      await session.remove('login');
      status('Two-step login is off for this account. Turn it back on in your web vault.');
    }
    const given = !again && need?.server === srv && need.email === mail && { kind: need.kind, provider: need.provider, value: code.value.trim(), remember: rememberDevice.checked };
    try {
      const r = await bw.login(srv, mail, pw.value, st.deviceId, again || given, old?.twoFactorToken);
      if (cancelled) return;
      if (cancel) cancel.disabled = true; // the vault is being added
      await session.remove('login');
      await addLoggedIn(srv, mail, r);
      vaultView();
      celebrate(); // signed in
    } catch (e) {
      if (cancelled) return;
      if (!e.need) throw e;
      const typed = code.value;
      ask({ server: srv, email: mail, message: e.message, kind: e.need, provider: e.provider, canEmail: e.canEmail, canApp: e.canApp, at: given ? need.at : Date.now() });
      if (given) code.value = typed;
      code.focus();
    } finally {
      lock(false);
      if (cancel) cancel.disabled = false;
    }
  });
  // Step 1 → 2: the email (and server) first; with a password already in the box it goes straight on.
  const next = async () => {
    const mail = email.value.trim(), srv = server.value.trim();
    if (!mail) return email.reportValidity();
    if (!/^https?:\/\/[^\s/]+/i.test(srv)) { regionMenu.hidden = true; selfHosted = true; paintRegion(); err.textContent = 'Enter your server\'s address, starting with https://'; return server.focus(); }
    err.textContent = '';
    st.rememberEmail = remember.checked ? mail : null;
    await local.set({ rememberEmail: st.rememberEmail, loginServer: (st.loginServer = srv) }).catch(() => {});
    step = 2;
    paint();
    if (pw.value) return submit();
    pw.focus();
  };
  const cancel = accounts.length && h('button', { type: 'button', className: 'quiet', title: 'Back to your vaults', onclick: () => { cancelled = true; session.remove('login'); accountsView(); } }, 'Cancel');
  // "Accessing: bitwarden.com ⌄": the server, as Bitwarden's login picks it
  let selfHosted = !REGIONS.some(([u]) => u === server.value.trim());
  const regionName = () => REGIONS.find(([u]) => u === server.value.trim().replace(/\/+$/, ''))?.[1] || 'self-hosted';
  const regionBtn = h('button', { type: 'button', className: 'region', 'aria-haspopup': 'menu', onclick: () => { regionMenu.hidden = !regionMenu.hidden; } });
  const pick = (url) => {
    regionMenu.hidden = true;
    selfHosted = !url;
    if (url) server.value = url; else if (REGIONS.some(([u]) => u === server.value.trim())) server.value = '';
    server.oninput();
    paint();
    if (!url) server.focus();
  };
  const ticks = [...REGIONS, [null]].map(() => h('span', { className: 'tick' }));
  const regionMenu = h('div', { className: 'menu', role: 'menu', hidden: true },
    ...REGIONS.map(([u, n], i) => h('button', { type: 'button', role: 'menuitemradio', onclick: () => pick(u) }, ticks[i], n)),
    h('button', { type: 'button', role: 'menuitemradio', onclick: () => pick(null) }, ticks[REGIONS.length], 'self-hosted'));
  const paintRegion = () => {
    regionBtn.replaceChildren(h('span', { className: 'dim' }, 'Accessing: '), h('b', {}, selfHosted ? 'self-hosted' : regionName()), h('span', { className: 'chev' }, '⌄'));
    ticks.forEach((t, n) => { t.textContent = (n < REGIONS.length ? !selfHosted && regionName() === REGIONS[n][1] : selfHosted) ? '✓' : ''; });
  };
  const serverField = field('Server URL', server);
  const step1 = h('div', { className: 'stack' }, field('Email address', email), h('label', { className: 'check' }, remember, 'Remember email'));
  const who = h('p', { className: 'who' });
  const notYou = h('button', { type: 'button', className: 'link', onclick: () => { step = 1; need = null; recovering = false; codeField.hidden = send.hidden = app.hidden = true; session.remove('login'); paintVerify(); paint(); email.focus(); } }, 'Not you?');
  const pwField = field('Master password', pw);
  const step2 = h('div', { className: 'stack' }, verifyTop, pwField, codeField, recoveryField, rememberRow, h('div', { className: 'inline' }, send, app));
  const foot = h('div', { className: 'login-foot' }, regionBtn, regionMenu);
  function paint() {
    serverField.hidden = !(selfHosted && step === 1);
    // only what's on screen is required, or the browser won't let Continue through
    server.required = !serverField.hidden;
    pw.required = step === 2;
    step1.hidden = step !== 1;
    step2.hidden = step !== 2;
    who.hidden = step !== 2;
    who.replaceChildren(h('span', { className: 'dim' }, 'Logging in as '), h('b', {}, email.value.trim()), h('span', { className: 'dim' }, ` on ${regionName() === 'self-hosted' ? (() => { try { return new URL(server.value.trim()).host; } catch { return 'your server'; } })() : regionName()} · `),
      notYou);
    // asking for the code: the master password stays only if it's still needed (the popup was closed meanwhile)
    pwField.hidden = step === 2 && !!need && !!pw.value;
    btn.textContent = step === 1 ? 'Continue' : need ? (recovering ? 'Turn off two-step login and log in' : 'Continue logging in') : 'Log in with master password';
    alt.hidden = step !== 1;
    foot.hidden = step !== 1;
    paintRegion();
  }
  // Bitwarden's other two ways in, on the first step
  const draft = () => {
    const srv = server.value.trim().replace(/\/+$/, '');
    if (!/^https?:\/\/[^\s/]+/i.test(srv)) { selfHosted = true; paint(); err.textContent = 'Enter your server\'s address, starting with https://'; server.focus(); return null; }
    local.set({ loginServer: (st.loginServer = srv) }).catch(() => {});
    return { server: srv, email: email.value.trim() };
  };
  const alt = h('div', { className: 'altlogin' }, h('p', { className: 'or' }, h('span', {}, 'or')),
    h('button', { type: 'button', className: 'wide alt', onclick: () => { const d = draft(); if (d) openLoginWindow('passkey', d); } }, icon('key'), 'Log in with passkey'),
    h('button', { type: 'button', className: 'wide alt', onclick: () => { const d = draft(); if (d) openLoginWindow('sso', d); } }, icon('users'), 'Use single sign-on'));
  const form = h('form', { className: 'login', onsubmit: (e) => { e.preventDefault(); if (step === 1) next(); else submit(); } },
    who, serverField, step1, step2, btn, orLine, useRecovery, alt, err);
  render(h('div', { className: 'login-top' }, h('span', { className: 'brand' }, brandMark(), 'Warden'), cancel || themeButton()),
    h('h1', { className: 'login-title' }, accounts.length ? 'Add a vault' : 'Log in'), form, foot);
  paint();
  if (waiting) ask(waiting);
  (waiting ? pw : email).focus();
}

// One password box for every locked vault: each vault it opens unlocks, the rest stay locked.
// The full vault (app.html) in a tab, reusing one that's open.
const openVault = () => { chrome.runtime.sendMessage({ wardenOpen: true }).catch(() => {}); if (!mode) window.close(); };

// The lock screen, laid out like Bitwarden's: Warden's picture, "Your vault is locked", the master password (with an
// eye to show it), then the other ways in: a PIN, Windows Hello, single sign-on, and logging out. Like Warden for
// Android, it starts with the way you unlocked last time (Settings → Account security → "Ask for Windows Hello on
// launch" turns that off): Windows Hello straight away, or the PIN box.
function unlockView(opts = {}) {
  if (mode === 'save') return closeSave();
  if (!(opts && typeof opts === 'object' && !opts.target)) opts = {}; // also an onclick handler
  const todo = locked();
  const U = () => import('./unlock.js'); // only when a PIN or Windows Hello is used
  // which vaults have a PIN or Windows Hello is in storage: the screen shows at once and those buttons follow
  let pins = [], bios = [], canBio = false;
  const auto = st.settings?.autoUnlock === true && !opts.manual; // off unless turned on in Account security
  const opened = async (how) => {
    await local.set({ lastUnlock: how });
    // the Windows Hello window has done its job
    if (mode === 'unlock') {
      const win = await chrome.windows.getLastFocused({ windowTypes: ['normal'] }).catch(() => null);
      // asked for by the vault tab: it unlocks by itself, so it just comes back to the front
      if (modeKey === 'hello-tab') {
        render(head, intro, h('p', { className: 'lockdone' }, icon('check'), 'Unlocked'));
        const [tab] = await chrome.tabs.query({ url: chrome.runtime.getURL('app.html') + '*' }).catch(() => []);
        if (tab) { await chrome.tabs.update(tab.id, { active: true }).catch(() => {}); await chrome.windows.update(tab.windowId, { focused: true }).catch(() => {}); }
        return setTimeout(() => window.close(), 150);
      }
      // from the toolbar: the vault opens in the toolbar popup again. The browser opens the popup only in a focused
      // browser window, and this Windows Hello window has the focus, so the browser window comes to the front first
      // (which is also where you were). Once the popup is asked for, this window leaves without taking the focus back.
      render(head, intro, h('p', { className: 'lockdone' }, icon('check'), 'Unlocked'));
      await session.set({ arrive: Date.now() }); // the popup opens with a short "unlocked" arrival
      const openPopup = async () => {
        if (win) await chrome.windows.update(win.id, { focused: true }).catch(() => {});
        await new Promise((ok) => setTimeout(ok, 120));
        await chrome.action.openPopup(win ? { windowId: win.id } : {});
      };
      let opened = false;
      for (let i = 0; i < 3 && !opened; i++) {
        try { await openPopup(); opened = true; } catch { await new Promise((ok) => setTimeout(ok, 250)); }
      }
      // some browsers (Brave) refuse it from this window but allow the background to ask
      if (!opened) opened = await chrome.runtime.sendMessage({ wardenOpenPopup: win?.id ?? null }).then((r) => r === true).catch(() => false);
      if (opened) return setTimeout(() => window.close(), 100);
      // The browser wouldn't open the popup at all: this window becomes the vault instead (it closes when you click away).
      await unhide();
      await chrome.windows.getCurrent().then((w) => chrome.windows.update(w.id, { focused: true })).catch(() => {});
      window.addEventListener('blur', () => setTimeout(() => { if (!document.hasFocus()) window.close(); }, 1000));
    }
    const problems = await loadVaults();
    vaultView();
    celebrate(); // unlocked (password, PIN or Windows Hello)
    if (problems) status(problems);
    refreshStale();
  };
  const me = todo[0] || accounts[0];
  const avatar = h('button', { type: 'button', className: 'avatar', title: 'Account actions', 'aria-label': 'Account actions', onclick: accountActionsView },
    ((me?.label || me?.email || '?').match(/[A-Za-z0-9]/)?.[0] || '?').toUpperCase());
  const head = h('div', { className: 'lockhead' }, h('span', { className: 'brand' }, brandMark(), 'Warden'), h('span', { className: 'right' }, themeButton(), avatar));
  const pic = h('div', { className: 'art', 'aria-hidden': 'true' });
  pic.innerHTML = `<svg viewBox="0 0 120 110" xmlns="http://www.w3.org/2000/svg">${ART.locked}</svg>`;
  const intro = h('div', { className: 'lockintro' }, pic, h('h2', {}, todo.length > 1 ? 'Your vaults are locked' : 'Your vault is locked'),
    h('p', { className: 'muted' }, `Locked: ${todo.map((a) => a.label).join(', ')}`));
  const err = h('p', { className: 'err' });
  const servers = [...new Set(todo.map((a) => { try { return new URL(a.server).host; } catch { return ''; } }).filter(Boolean))];
  const foot = servers.length ? h('p', { className: 'lockfoot' }, `Accessing ${servers.join(', ')}`) : '';
  const logout = h('button', { type: 'button', className: 'wide alt', onclick: async () => {
    if (logout.dataset.sure !== '1') { logout.dataset.sure = '1'; logout.textContent = 'Log out? Tap again'; return; }
    for (const a of todo) await removeAccount(a);
  } }, 'Log out');

  // Windows Hello can't run inside the toolbar popup (its prompt takes the focus, which closes the popup), so it runs
  // in a popup-sized Warden window that then shows your vault.
  // It opens where the toolbar popup was: at the top right of the browser window, not wherever the system puts new windows.
  // the background opens it (or brings the open one forward), so the toolbar popup can close at once
  const helloWindow = async () => {
    // the middle of this screen: the Windows Hello window hides there, behind Windows' own prompt
    const sc = window.screen || {};
    const center = sc.availWidth ? { x: Math.round((sc.availLeft || 0) + sc.availWidth / 2), y: Math.round((sc.availTop || 0) + sc.availHeight / 2) } : null;
    // A short hand-off so your eyes follow it: the screen settles onto the lock, which glows, and says Windows Hello is
    // next, just before Windows' prompt takes over (skipped with reduced motion).
    if (!mode && !matchMedia('(prefers-reduced-motion: reduce)').matches) {
      document.documentElement.dataset.handoff = '1';
      await new Promise((ok) => setTimeout(ok, 380));
    }
    // remembered, so a Windows Hello that keeps failing doesn't reopen itself every time Warden opens (see below)
    await session.set({ helloTriedAt: Date.now() }).catch(() => {});
    let sent = true;
    await chrome.runtime.sendMessage({ wardenHello: 'popup', center }).catch((e) => { sent = false; status(e.message); });
    if (!sent) { delete document.documentElement.dataset.handoff; return; } // the background didn't answer: stay, with the lock screen
    if (!mode) window.close();
    // if the popup didn't close for any reason, it never stays faded out: the lock screen comes back
    setTimeout(() => delete document.documentElement.dataset.handoff, 1500);
  };
  // Windows Hello answers only a focused page: wait until the window has the focus (it may still be opening).
  const focused = () => (document.hasFocus() ? Promise.resolve() : new Promise((ok) => {
    const done = () => { window.removeEventListener('focus', done); ok(); };
    window.addEventListener('focus', done); setTimeout(done, 3000);
  }));
  // The Windows Hello window hides behind Windows' prompt (small and blank in the middle of the screen). If Windows Hello
  // is cancelled or fails, it grows into the usual unlock screen where the toolbar popup sits, for the master password.
  const unhide = async () => {
    if (!document.documentElement.dataset.hellowait) return;
    delete document.documentElement.dataset.hellowait;
    document.documentElement.dataset.appear = '1'; // the unlock screen fades in as the window grows
    setTimeout(() => delete document.documentElement.dataset.appear, 600);
    const [me, win] = await Promise.all([chrome.windows.getCurrent().catch(() => null), chrome.windows.getLastFocused({ windowTypes: ['normal'] }).catch(() => null)]);
    if (!me) return;
    const width = 400, height = 600;
    const where = win ? { left: Math.max(0, win.left + win.width - width - 16), top: win.top + 80 } : {};
    await chrome.windows.update(me.id, { width, height, focused: true, ...where }).catch(() => chrome.windows.update(me.id, { width, height }).catch(() => {}));
  };
  const hello = async () => {
    if (mode !== 'unlock') return helloWindow();
    await focused();
    await new Promise((ok) => setTimeout(ok, 200)); // let the new window settle before Windows Hello takes over
    let unlockedNow = false;
    const doneOpen = opened;
    await run(helloBtn, err, async () => {
      let n = 0;
      const u = await U();
      try { for (const a of bios) { await setKey(a, await u.unlockWithBio(a)); n++; } }
      catch (e) { if (e?.name === 'NotAllowedError' || /timed out or was not allowed/.test(e?.message)) throw new Error('Biometrics was cancelled or timed out. Press Unlock with Biometrics to try again, or use your master password.'); throw e; }
      if (!n) throw new Error('Windows Hello isn\'t set up for these vaults');
      unlockedNow = true;
      await doneOpen('bio');
    }).catch(() => {});
    if (!unlockedNow) await unhide();
  };
  const helloBtn = h('button', { type: 'button', className: 'wide alt', onclick: hello }, icon('shield'), 'Unlock with Biometrics');

  function pinForm() {
    const pin = h('input', { type: 'password', inputMode: 'numeric', required: true, pattern: '\\d{4,12}', autocomplete: 'off' });
    const pinBtn = h('button', { className: 'primary wide' }, 'Unlock');
    const pinErr = h('p', { className: 'err' });
    render(head, intro, h('form', { className: 'lockform', onsubmit: (e) => {
      e.preventDefault();
      run(pinBtn, pinErr, async () => {
        let n = 0, msg = '';
        const u = await U();
        for (const a of pins) try { await setKey(a, await u.unlockWithPin(a, pin.value)); n++; } catch (x) { msg = x.message; }
        if (!n) throw new Error(msg || 'Wrong PIN');
        await opened('pin');
      });
    } }, field('PIN', pin), pinBtn, pinErr),
    h('div', { className: 'altlogin' }, h('div', { className: 'or' }, 'or'),
      h('button', { type: 'button', className: 'wide alt', onclick: () => unlockView({ manual: true }) }, icon('key'), 'Use master password'),
      bios.length && canBio ? helloBtn : '', logout),
    foot);
    pin.focus();
  }

  const pw = h('input', { type: 'password', required: true, autocomplete: 'current-password' });
  const eye = h('button', { type: 'button', className: 'eyebtn', title: 'Show password', 'aria-label': 'Show password', onclick: () => {
    const show = pw.type === 'password'; pw.type = show ? 'text' : 'password';
    eye.title = show ? 'Hide password' : 'Show password'; eye.setAttribute('aria-label', eye.title); pw.focus();
  } }, icon('eye'));
  const btn = h('button', { className: 'primary wide' }, 'Unlock');
  const form = h('form', { className: 'lockform', onsubmit: (e) => {
    e.preventDefault();
    run(btn, err, async () => {
      const results = await Promise.all(todo.map((a) =>
        ((from) => bw.unlock(pw.value, a.email, a.kdf, from).then((k) => setKey(a, k, from)))(a.protectedKey).then(() => true, (e) => e)));
      if (!results.includes(true)) throw new Error([...new Set(results.map((e) => e?.message || String(e)))].join('\n'));
      await opened('password');
    });
  } },
    h('label', {}, `Master password${todo.length > 1 ? ' (tried on every locked vault)' : ''}`, h('span', { className: 'pwbox' }, pw, eye)),
    btn, unlocked().length ? h('button', { type: 'button', className: 'wide', onclick: vaultView }, 'Skip') : '', err);
  // vaults from single sign-on whose organization opens them without a master password: sign in again to unlock
  const viaSso = todo.filter((a) => a.sso && (a.keyConnector || a.trusted || !a.protectedKey));
  const ssoBtns = !pk && viaSso.map((a) => h('button', { type: 'button', className: 'wide alt', onclick: () => openLoginWindow('sso', { server: a.server, email: a.email, sso: a.sso, auto: true }) },
    icon('users'), viaSso.length > 1 ? `Unlock ${a.label} with single sign-on` : 'Unlock with single sign-on'));
  const usePin = h('button', { type: 'button', className: 'wide alt', onclick: pinForm }, icon('key'), 'Unlock with PIN');
  if (pk) {
    render(title('Warden'), intro, form, elsewhere());
    pw.focus();
    return fitWindow();
  }
  const or = h('div', { className: 'or' }, 'or');
  const ways = h('span', { className: 'ways' }, ...(ssoBtns || []));
  render(head, intro, form,
    h('div', { className: 'altlogin' }, ssoBtns?.length ? or : '', ways, logout),
    foot);
  pw.focus();
  if (!globalThis.chrome?.storage?.local) return;
  local.get([...todo.flatMap((a) => [`${a.id}:pin`, `${a.id}:bio`]), 'lastUnlock']).then(async (got) => {
    if (!form.isConnected) return;
    pins = todo.filter((a) => got[`${a.id}:pin`]); bios = todo.filter((a) => got[`${a.id}:bio`]);
    canBio = bios.length > 0 && !!globalThis.PublicKeyCredential;
    if (pins.length) ways.prepend(usePin);
    if (canBio) (pins.length ? usePin.after(helloBtn) : ways.prepend(helloBtn));
    if ((pins.length || canBio) && !or.isConnected) ways.before(or);
    // Like Warden for Android: straight to the way you unlocked last time (unless you've started typing).
    // You pressed Windows Hello to get here, so the window asks for it straight away: one press, not two.
    if (mode === 'unlock' && /^hello/.test(modeKey || '') && canBio) {
      // a Windows Hello that never answers doesn't leave this window hidden: after 40 s it shows the unlock screen
      setTimeout(() => { if (document.documentElement.dataset.hellowait) { status('Windows Hello didn\'t answer. Use your master password, or press Unlock with Biometrics again.'); unhide(); } }, 20000);
      return hello();
    }
    if (mode === 'unlock') unhide(); // nothing to ask Windows Hello for: show the unlock screen
    if (!auto || pw.value) return;
    if (got.lastUnlock === 'bio' && canBio && !mode) {
      const { helloTriedAt } = await session.get('helloTriedAt').catch(() => ({}));
      if (!(Date.now() - (helloTriedAt || 0) < 20000)) return helloWindow(); // tried in the last 20 s: wait for a press instead
    }
    if (got.lastUnlock === 'pin' && pins.length) pinForm();
  }).catch(() => {});
}

// Account actions, opened from your initials (like Bitwarden's): your vaults with their server and whether they're open,
// adding one, and Lock now / Log out. "Manage vaults" is the list for renaming, reordering and removing.
function accountActionsView() {
  if (mode === 'save') return closeSave();
  const me = accounts[0];
  const back = () => (unlocked().length ? vaultView() : unlockView({ manual: true }));
  const host = (a) => { try { return new URL(a.server).host; } catch { return a.server || ''; } };
  const card = (a) => {
    const open = !!keys[a.id];
    return h('button', { type: 'button', className: 'actcard', title: open ? 'Open your vault' : 'Unlock', onclick: () => (open ? vaultView() : unlockView({ manual: true })) },
      h('span', { className: 'av' }, initials(a)),
      h('span', { className: 'who' }, h('b', {}, a.email), h('small', {}, accounts.length > 1 && a.label !== a.email ? `${a.label} · ${host(a)}` : host(a)),
        h('em', { className: open ? 'on' : '' }, open ? 'unlocked' : 'locked')),
      icon(open ? 'checkcircle' : 'lock'));
  };
  const logout = h('button', { type: 'button', className: 'actrow', onclick: async () => {
    if (!logout.classList.contains('sure')) {
      logout.classList.add('sure');
      logout.lastChild.textContent = accounts.length > 1 ? `Log out of all ${accounts.length} vaults? Tap again` : 'Log out? Tap again';
      return;
    }
    for (const a of [...accounts]) await removeAccount(a);
  } }, icon('logout'), h('span', {}, 'Log out'));
  render(
    h('div', { className: 'acthead' },
      h('button', { type: 'button', className: 'back', title: 'Back', 'aria-label': 'Back', onclick: back }, icon('back')),
      h('h1', {}, 'Account actions'),
      h('button', { type: 'button', className: 'me', 'data-initials': initials(me), title: 'Your vault', 'aria-label': 'Your vault', onclick: back })),
    ...accounts.map(card),
    h('p', { className: 'actsec' }, 'Available accounts'),
    h('button', { type: 'button', className: 'actrow', onclick: () => loginView() }, icon('plus'), h('span', {}, 'Add account')),
    h('button', { type: 'button', className: 'actrow', onclick: accountsView }, icon('users'), h('span', {}, 'Manage vaults')),
    h('p', { className: 'actsec' }, 'Options'),
    unlocked().length ? h('button', { type: 'button', className: 'actrow', onclick: async () => { await lockAll(); } }, icon('lock'), h('span', {}, 'Lock now')) : '',
    logout);
}

function accountsView() {
  if (mode === 'save') return closeSave();
  const rows = accounts.map((a, i) => {
    const label = h('input', { value: a.label, title: 'Label shown on this vault\'s items', onchange: () => update(a, { label: label.value.trim() || a.email }) });
    const remove = h('button', {
      title: 'Log out and remove this vault from Warden',
      onclick: () => (remove.textContent === 'Sure?' ? removeAccount(a) : (remove.textContent = 'Sure?')),
    }, 'Remove');
    return h('div', { className: 'row' },
      h('div', { className: 'info' }, label, h('small', {}, accounts.length > 1 && vaultTag(a.id), `${a.email} · ${new URL(a.server).host}${keys[a.id] ? '' : ' · locked'}`)),
      h('div', { className: 'actions' },
        h('button', { title: 'Higher autofill priority', disabled: i === 0, onclick: () => move(i, -1) }, '↑'),
        h('button', { title: 'Lower autofill priority', disabled: i === accounts.length - 1, onclick: () => move(i, 1) }, '↓'),
        remove));
  });
  render(title('Vaults'),
    h('p', { className: 'muted' }, 'Order is the autofill priority: the first vault with a login for the site fills, unless you last used another one there.'),
    h('div', { className: 'list' }, rows),
    h('div', { className: 'inline' },
      h('button', { className: 'primary', onclick: () => loginView() }, 'Add vault'),
      h('button', { onclick: () => (unlocked().length ? vaultView() : unlockView()) }, 'Done')));
}

async function move(i, d) {
  const id = accounts[i]?.id;
  if (!id) return;
  await updateAccounts((list) => {
    const from = list.findIndex((a) => a.id === id), target = from + d;
    if (from < 0 || target < 0 || target >= list.length) return list;
    const next = [...list];
    [next[from], next[target]] = [next[target], next[from]];
    return next;
  });
  accountsView();
}

async function removeAccount(a) {
  const p = `${a.id}:`;
  await withStateLock(async () => {
    // Publish the removal before deleting session data so another popup cannot
    // reopen this account from its persisted key during the cleanup window.
    const latest = normalizedAccounts((await local.get('accounts')).accounts);
    if (!latest.some((x) => x.id === a.id)) return;
    const next = latest.filter((x) => x.id !== a.id);
    await local.set({ accounts: next });
    adoptAccounts(next);
    delete keys[a.id];
    delete lists[a.id];
    const stored = await local.get(`${p}ids`);
    const ids = Array.isArray(stored[`${p}ids`]) ? stored[`${p}ids`] : [];
    try {
      await local.remove([`${p}index`, `${p}index2`, `${p}index3`, `${p}index4`, `${p}index5`, `${p}eq`, `${p}ids`, `${p}profile`, `${p}full`, `${p}outbox`, `${p}travel`, `${p}pin`, `${p}bio`, `${p}genhist`, ...ids.map((id) => `${p}c:${id}`)]);
    } finally {
      await session.remove([`${p}key`, `${p}list`, `${p}writes`]);
    }
    const { used = {} } = await local.get('used');
    await local.set({ used: Object.fromEntries(Object.entries(used || {}).filter(([k]) => !k.startsWith(`${a.id}:`))) });
  });
  merge();
  if (accounts.length) accountsView();
  else loginView();
}

async function lockAll() {
  await withStateLock(async () => {
    const stored = await local.get('accounts');
    const latest = normalizedAccounts(stored.accounts);
    // A single global lock avoids deadlocks between two windows locking the
    // same accounts in different orders.
    adoptAccounts(latest);
    keys = Object.create(null);
    lists = Object.create(null);
    vault = [];
    const next = latest.map((a) => { const copy = { ...a }; delete copy.persistKey; return copy; });
    await local.set({ accounts: next }); // first, so background cannot reopen a persisted key in between
    adoptAccounts(next);
    // a passkey window that is still starting won't find its request any more, so answer its page here
    for (const [k, r] of Object.entries(await session.get(null))) if (k.startsWith('pk:') && r?.id) tell(r, CANCEL);
    await session.clear();
  });
  unlockView();
}

async function fullItem(a, raw) {
  if (!a || !keys[a.id] || !raw || typeof raw !== 'object') throw new Error('Login is no longer available; sync and try again');
  const { [`${a.id}:profile`]: profile } = await local.get(`${a.id}:profile`);
  if (!profile || typeof profile !== 'object') throw new Error('Login profile is missing; sync and try again');
  const [item] = await bw.decryptVault({ profile, ciphers: [raw] }, keys[a.id]);
  if (!item) throw new Error('Could not decrypt this login; sync and try again');
  return { ...item, a: a.id };
}

async function latestList(a) {
  const s = await session.get([`${a.id}:key`, `${a.id}:list`]);
  if (s[`${a.id}:key`] === bw.b64(keys[a.id]) && typeof s[`${a.id}:list`] === 'string') {
    try {
      const cached = JSON.parse(s[`${a.id}:list`]);
      if (validList(cached)) return cached;
    } catch {}
  }
  return Array.isArray(lists[a.id]) ? lists[a.id] : [];
}

// The list only holds what it shows; editing needs the raw cipher and its key.
async function loadItem(i) {
  const k = `${i.a}:c:${i.id}`;
  return fullItem(acct(i.a), (await local.get(k))[k]);
}
const openEdit = async (i, confirmed) => (i.reprompt && !confirmed ? repromptView(i, () => openEdit(i, true).catch((e) => status(e.message))) : editView(await loadItem(i)));

// Bitwarden's master password re-prompt: the password must open this vault's key again, then the list comes back and next runs.
function repromptView(i, next) {
  const a = acct(i.a);
  const pw = h('input', { type: 'password', required: true });
  const btn = h('button', { className: 'primary' }, 'Continue');
  const err = h('p', { className: 'err' });
  const form = h('form', {
    onsubmit: (e) => {
      e.preventDefault();
      run(btn, err, async () => {
        const k = a && keys[a.id] && await bw.unlock(pw.value, a.email, a.kdf, a.protectedKey);
        if (!k || !keys[a.id] || bw.b64(k) !== bw.b64(keys[a.id])) throw new Error('Wrong master password');
        const now = vault.find((x) => x.a === i.a && x.id === i.id);
        vaultView();
        if (!now) return status('This login was deleted meanwhile');
        await next(now).catch((e) => status(e?.message || String(e))); // this form is gone by now
      });
    },
  }, field(`Master password for ${i.name || 'this login'}`, pw), h('div', { className: 'inline' }, btn, h('button', { type: 'button', onclick: vaultView }, 'Cancel')), err);
  render(title('Warden'), form);
  pw.focus();
}

// Applies a saved cipher from the server's reply locally, no full sync needed. Another window may have got further
// meanwhile: an edited login that is gone was deleted there, and a newer revision stays.
async function storeCipher(a, raw, edited) {
  if (acct(a.id) !== a || !keys[a.id] || !raw?.id) return;
  const p = `${a.id}:`;
  const stored = await local.get(`${p}ids`);
  const ids = Array.isArray(stored[`${p}ids`]) ? stored[`${p}ids`] : [];
  const { [`${p}c:${raw.id}`]: now } = await local.get(`${p}c:${raw.id}`);
  if ((edited && !ids.includes(raw.id)) || Date.parse(now?.revisionDate) > Date.parse(raw.revisionDate)) return;
  await local.set({ [`${p}c:${raw.id}`]: raw, [`${p}ids`]: ids.includes(raw.id) ? ids : [...ids, raw.id] });
  const base = await latestList(a);
  await setList(a, [...base.filter((i) => i.id !== raw.id), strip(await fullItem(a, raw))].sort(byName));
  merge();
}

async function deleteItem(item) {
  const a = acct(item.a);
  if (!a || !keys[a.id]) return;
  await bw.deleteCipher(sess(a), item.id); // outside the lock, like syncAccount
  await accountTask(a, async () => {
    if (acct(a.id) !== a || !keys[a.id]) return;
    await mark(a);
    const p = `${a.id}:`;
    const stored = await local.get(`${p}ids`);
    const ids = Array.isArray(stored[`${p}ids`]) ? stored[`${p}ids`] : [];
    await local.remove(`${p}c:${item.id}`);
    await local.set({ [`${p}ids`]: ids.filter((id) => id !== item.id) });
    await setList(a, (await latestList(a)).filter((i) => i.id !== item.id));
    merge();
    vaultView();
  });
}

async function saveItem(a, item, value, authorize = async () => true, onSend = () => {}) {
  let saved = false;
  if (acct(a.id) !== a || !keys[a.id]) return saved;
  if (item && (!item.raw || item.raw.edit === false)) throw new Error(item?.raw?.edit === false ? 'This login is read-only' : 'Login is no longer available; sync and try again');
  // Keep the revision captured when the edit form opened. Reloading a newer
  // raw cipher here would turn a concurrent edit into an overwrite instead
  // of letting the server's lastKnownRevisionDate reject it.
  if (!await authorize()) return saved;
  // reading the answer needs it; found out only after sending, trying again would make a second login
  const { [`${a.id}:profile`]: profile } = await local.get(`${a.id}:profile`);
  if (!profile || (profile.privateKey && !await bw.decrypt(profile.privateKey, keys[a.id]).catch(() => null))) throw new Error('This vault has not been downloaded yet; sync and try again');
  let raw;
  try {
    raw = await bw.saveCipher(sess(a), keys[a.id], item, value, async () => { // outside the lock, like syncAccount
      if (!await authorize()) throw new Error('Cancelled');
      onSend();
    });
  } catch (e) {
    if (/\(409\)|out of date/i.test(e?.message || '')) throw new Error('Login changed elsewhere; sync and try again');
    throw e;
  }
  await accountTask(a, async () => {
    await mark(a);
    if (!await authorize()) return;
    const sessionKey = await session.get(`${a.id}:key`);
    if (acct(a.id) === a && keys[a.id] && sessionKey[`${a.id}:key`] === bw.b64(keys[a.id])) {
      await storeCipher(a, raw, !!item);
      saved = true;
    }
  }).catch((e) => { throw new Error(`Saved, but this list could not be updated; sync instead of saving again (${e.message})`); });
  return saved;
}

function status(msg) {
  const el = document.getElementById('status');
  if (el) el.textContent = msg;
}

async function copy(btn, text) {
  await navigator.clipboard.writeText(text);
  const old = btn.textContent;
  if (old === 'Copied') return; // clicked again: the first click's timer restores the label
  btn.textContent = 'Copied';
  setTimeout(() => (btn.textContent = old), 1000);
}

async function fill(item, confirmed) {
  const key = keys[item.a];
  if (!key) return status('Vault locked; unlock it before filling');
  if (item.reprompt && !confirmed) return repromptView(item, (now) => fill(now, true));
  let code = null;
  if (item.totp && st.settings?.copyTotp !== false) code = (await bw.totp(item.totp).catch(() => null))?.code;
  const guard = async () => {
    const current = await session.get(`${item.a}:key`);
    // a sync may have changed or removed the login meanwhile
    const now = vault.find((i) => i.a === item.a && i.id === item.id);
    return keys[item.a] === key && current[`${item.a}:key`] === bw.b64(key) && JSON.stringify(now) === JSON.stringify(item);
  };
  const ok = await fillTab(tab.id, item, equiv.get(item.a), code, guard).catch((e) => status(e.message));
  if (!ok) return ok === false && status(await guard() ? 'No login form for this login on the page' : 'This login was changed or locked meanwhile; try again');
  if (!await guard()) return status('Vault locked before filling finished');
  await markUsed(item); // before the clipboard, which can throw and leave the fill unrecorded
  if (code) await navigator.clipboard.writeText(code);
  window.close();
}

// Autofill and save, as in Bitwarden's extension: a login found by search that isn't saved for this site is filled,
// and the site is added to its URLs, so it's offered here from then on. The address saved is the page's origin.
const siteOrigin = () => { try { return /^https?:/i.test(pageUrl || '') ? new URL(pageUrl).origin : null; } catch { return null; } };
const canSaveSite = (i) => !!siteOrigin() && !!keys[i.a] && i.edit !== false && i.viewPassword !== false && (i.password || i.username);
async function fillAndSave(i, confirmed) {
  if (i.reprompt && !confirmed) return repromptView(i, (now) => fillAndSave(now, true));
  const a = acct(i.a), site = siteOrigin();
  const full = await loadItem(i);
  if (!full.uris.includes(site)) {
    status('Saving the site…');
    const saved = await saveItem(a, full, { name: full.name, username: full.username, password: full.password, totp: full.totp, notes: full.notes, uris: [...full.uris, site] });
    if (!saved) return status('Vault locked or removed before the save finished');
  }
  const now = vault.find((x) => x.a === i.a && x.id === i.id);
  if (!now) return status('This login was deleted meanwhile');
  await fill(now, true);
}

function totpButton(item) {
  const b = h('button', { className: 'quiet totp', title: 'Copy TOTP code', onclick: async () => {
    const send = async (now = item) => copy(b, (await bw.totp(now.totp)).code);
    return item.reprompt ? repromptView(item, (now) => send(now).then(() => status('Code copied'))) : send();
  } });
  if (item.reprompt) return (b.textContent = 'TOTP'), b; // like the password: not shown
  const tick = () => bw.totp(item.totp).then((t) => (b.textContent = `${t.code} · ${t.remaining}s`), () => (b.textContent = 'bad TOTP'));
  tick();
  b._tick = tick;
  return b;
}
setInterval(() => document.querySelectorAll('.totp').forEach((b) => b.textContent !== 'Copied' && b._tick?.()), 1000);

// The Vault screen, laid out like Bitwarden's popup in Warden's own look: a large title with Add, the full vault, Lock
// and your account; search with Sync; "Autofill suggestions" for the page and "All items", one card per login with its
// website's icon, Fill, open, copy and more; and tabs along the bottom (Vault, Generator, Send, Settings).
// Icon buttons keep their old words as hidden text (user, pass, edit, sync…), which the tests and screen readers use.
const icon = (name) => h('span', { className: `i i-${name}`, 'aria-hidden': 'true' });
const iconBtn = (name, label, word, onclick, extra = {}) => h('button', { type: 'button', className: 'ib', title: label, 'aria-label': label, onclick, ...extra }, icon(name), h('span', { className: 'sr' }, word));
const initials = (a) => (a?.label || a?.email || '?').replace(/@.*/, '').split(/[\s._-]+/).filter(Boolean).slice(0, 2).map((w) => w[0].toUpperCase()).join('') || '?';
const siteIcon = (i) => {
  const box = h('span', { className: 'site' }), a = acct(i.a);
  const host = (() => { for (const u of i.uris || []) { try { const x = new URL(/^[a-z][\w+.-]*:\/\//i.test(u) ? u : `https://${u}`); if (/^https?:$/.test(x.protocol)) return x.hostname; } catch {} } return ''; })();
  const letter = () => box.replaceChildren(avatar(i.name || host));
  if (host && a) {
    const base = /^https:\/\/vault\.bitwarden\.(com|eu)$/.test(a.server) ? 'https://icons.bitwarden.net' : `${a.server.replace(/\/$/, '')}/icons`;
    const img = h('img', { className: 'favicon', src: `${base}/${host}/icon.png`, alt: '', loading: 'lazy', referrerPolicy: 'no-referrer' });
    img.onerror = letter;
    box.append(img);
  } else letter();
  return box;
};
const launchable = (i) => (i.uris || []).map((u) => (/^https?:\/\//i.test(u) ? u : /^[\w-]+(\.[\w-]+)+/.test(u) ? `https://${u}` : null)).find(Boolean);
let openMenu = null; // the card menu that's open
// The Type filter: null shows logins (and the page's suggestions); 1–5 shows that kind of item. The other kinds come from
// the vault's whole (still encrypted) copy, decrypted here only while the popup is open.
let typeFilter = null, others = null, othersAt = 0;
const TYPE_INFO = { 1: ['Logins', 'Login', 'globe', '#4285f4'], 3: ['Cards', 'Card', 'card', '#34a853'], 4: ['Identities', 'Identity', 'idcard', '#ea4335'],
  2: ['Secure notes', 'Note', 'note', '#f9ab00'], 5: ['SSH keys', 'SSH key', 'terminal', '#9334e6'] };
async function loadOthers() {
  if (others && Date.now() - othersAt < 30e3) return others;
  const V = await import('./vault.js');
  const all = [];
  for (const a of unlocked()) {
    const saved = await V.savedSync(a);
    if (saved) all.push(...(await V.openSync({ ...saved, ciphers: saved.ciphers.filter((c) => c.type !== 1) }, keys[a.id], a.id)).items);
  }
  others = { V, items: all.filter((i) => !i.deleted && !i.archived && i.type !== 1) };
  othersAt = Date.now();
  return others;
}
const closeMenus = () => { if (openMenu) openMenu.hidden = true; openMenu = null; };
const menuItem = (label, word, onclick) => h('button', { type: 'button', className: 'mi', 'data-label': label, 'aria-label': label, onclick: (e) => { closeMenus(); onclick(e); } }, word);
const toggleMenu = (m) => (e) => { e.stopPropagation(); const was = !m.hidden; closeMenus(); if (!was) { m.hidden = false; openMenu = m; } };
if (globalThis.document?.addEventListener) document.addEventListener('click', closeMenus);

/** The title row of the tabbed screens, the same on each: the screen's name, then its main button (Add, or Create on Send),
 * the full vault, Lock and your account. */
function headBar(name, primary) {
  const multi = accounts.length > 1, me = acct(unlocked()[0]?.id) || accounts[0];
  return h('div', { className: 'titlebar' }, h('h1', {}, name),
    h('div', { className: 'tools' },
      primary || h('button', { type: 'button', className: 'primary add', title: 'Add a login', onclick: () => editView(null) }, icon('plus'), 'Add'),
      iconBtn('popout', 'Open the full vault in a tab: every item type, tools and settings', 'vault', openVault),
      iconBtn('lock', 'Lock all vaults', 'lock', lockAll),
      h('button', { type: 'button', className: 'me', 'data-initials': initials(me), title: 'Account actions', 'aria-label': 'Account actions', onclick: accountActionsView },
        h('span', { className: 'sr' }, 'Account actions'))));
}

/** The bottom tabs, on the Vault, Generator and Settings screens. */
function tabs(on) {
  const t = (name, label, go) => h('button', { type: 'button', className: `tab${on === label ? ' on' : ''}`, 'aria-current': on === label ? 'page' : null, onclick: go }, icon(name), h('span', {}, label));
  return h('nav', { className: 'tabs' }, t('vault', 'Vault', vaultView), t('gen', 'Generator', generatorView),
    t('send', 'Send', () => sendView().catch((e) => status(e.message))), t('gear', 'Settings', settingsView));
}
/** A tabbed screen fills the popup: header and tabs stay put, the middle scrolls. */
const renderTabbed = (...kids) => { render(...kids); app.className = 'tabbed'; fitTabbed(); };
// The tabbed screens are 590px tall, but a zoomed browser (or a smaller window) has less room: Chrome caps the popup at
// 600 device pixels, so at 125% zoom the page would scroll as a whole, tabs and all. Fit the window's height instead.
// Measured only after Chrome has had a moment to size the popup to the full 590px: measuring straight away would read
// the size the previous screen left (the login form is shorter) and pin the popup at that, which is what 0.5.1 did.
let fitTimer;
function fitTabbed() {
  if (app.className !== 'tabbed') return;
  app.style.height = '';
  clearTimeout(fitTimer);
  fitTimer = setTimeout(() => {
    if (app.className !== 'tabbed') return;
    const room = globalThis.innerHeight || 0;
    if (room >= 300 && room < 590) app.style.height = `${room}px`;
  }, 300);
}
globalThis.addEventListener?.('resize', fitTabbed);

function vaultView() {
  if (mode === 'save' && !sv) return closeSave();
  if (pk) return passkeyView();
  if (sv) return saveView();
  const multi = accounts.length > 1;
  let top, here = []; // top: the login autofill uses (first of the site's logins); Enter fills it
  const q = h('input', {
    id: 'search', type: 'search', placeholder: 'Search', value: query, 'aria-label': 'Search logins',
    oninput: () => ((query = q.value), draw()),
    onkeydown: (e) => e.key === 'Enter' && top && fill(top),
  });
  const context = h('p', { className: 'context' });
  const list = h('div', { className: 'list' });
  const quiet = (text, title, onclick) => h('button', { className: 'quiet', title, onclick }, text);
  const card = (i) => {
    const menu = h('div', { className: 'pop', hidden: true, onclick: (e) => e.stopPropagation() },
      menuItem('Edit', 'edit', () => openEdit(i).catch((e) => status(e.message))),
      i.note && menuItem('Open the note', 'note', () => openEdit(i).catch((e) => status(e.message))),
      canSaveSite(i) && !here.includes(i) && menuItem(`Fill, and save ${host} to it`, 'Fill & save', () => fillAndSave(i).catch((e) => status(e.message))));
    const copyMenu = h('div', { className: 'pop', hidden: true, onclick: (e) => e.stopPropagation() },
      i.username && menuItem('Copy username', 'user', (e) => copy(e.target, i.username).then(() => status('Username copied'))),
      i.password && i.viewPassword !== false && menuItem('Copy password', 'pass',
        (e) => (i.reprompt ? repromptView(i, (now) => copy(e.target, now.password).then(() => status('Password copied'))) : copy(e.target, i.password).then(() => status('Password copied')))));
    const site = launchable(i);
    return h('div', { className: `row card${i === top ? ' top' : ''}` },
      siteIcon(i),
      h('div', { className: 'info' },
        h('b', { title: i.name }, i.name || '(no name)'),
        h('small', {}, h('span', { className: 'who' }, i.username || (i.passkeys ? 'Passkey' : '(no username)')), multi && vaultTag(i.a), i.totp && totpButton(i), i.passkeys && i.username && h('span', { className: 'tag' }, 'passkey'))),
      h('div', { className: 'actions' },
        here.includes(i) && h('button', { className: i === top ? 'fill primary' : 'fill', title: i === top ? 'Fill (Enter)' : 'Fill', onclick: () => fill(i) }, 'Fill'),
        !here.includes(i) && site && iconBtn('open', 'Open the website', 'open', () => { chrome.tabs.create({ url: site }); window.close(); }),
        copyMenu.children.length && h('span', { className: 'anchor' }, iconBtn('copy', 'Copy', 'copy', toggleMenu(copyMenu)), copyMenu),
        h('span', { className: 'anchor' }, iconBtn('more', 'More', 'more', toggleMenu(menu)), menu)));
  };
  const section = (title, count, sub, rows) => h('section', { className: 'sect' }, h('h2', {}, h('span', {}, title), h('span', { className: 'count' }, String(count))), sub, ...rows);
  const draw = () => {
    closeMenus();
    paintChip();
    if (typeFilter && typeFilter !== 1) return drawOthers();
    const s = q.value.trim().toLowerCase();
    here = pageUrl ? bw.forSite(vault, pageUrl, (i) => equiv.get(i.a), rank, st.used) : [];
    const scoped = here.length > 0 && !wide; // a site with logins: search those first, the whole vault on request
    q.placeholder = scoped ? `Search ${host}` : 'Search';
    const items = s
      ? (scoped ? here : vault).filter((i) => `${i.name} ${i.username} ${i.uris.join(' ')}`.toLowerCase().includes(s))
      : host ? here : vault;
    top = here.includes(items[0]) ? items[0] : null;
    const shown = items.slice(0, 50);
    const n = `${items.length} login${items.length === 1 ? '' : 's'}`;
    context.replaceChildren(s ? `${items.length ? n : 'No logins'}${scoped ? ` for ${host}` : ''} matching “${q.value.trim()}”${items.length > 50 ? ', first 50 shown' : ''}`
      : host ? (items.length ? `${n} for ${host}` : `No logins for ${host}. Search to fill one from your vault.`)
      : `${n}${items.length > 50 ? ', first 50 shown' : ''}`,
    s && scoped ? quiet('search whole vault', 'Search all logins, not just this site\'s', () => ((wide = true), draw(), q.focus())) : '');
    const out = [];
    if (!vault.length && !s) { list.replaceChildren(emptyState('vault', 'Your vault is empty', 'Save a login here, or let Warden offer to save one the next time you sign in to a site.', h('button', { type: 'button', className: 'quiet', onclick: () => editView(null) }, 'Add a login'))); return; }
    if (s && !items.length) { list.replaceChildren(emptyState('search', 'No matching items', `No logins${scoped ? ` for ${host}` : ''} matching “${q.value.trim()}”.`, scoped ? quiet('search whole vault', 'Search all logins', () => ((wide = true), draw(), q.focus())) : '')); return; }
    if (s) out.push(section('Results', items.length, context, shown.map(card)));
    else if (host) {
      out.push(section('Autofill suggestions', items.length, context, shown.map(card)));
      const rest = vault.filter((i) => !here.includes(i));
      out.push(section('All items', vault.length, rest.length > 50 ? h('p', { className: 'context' }, 'First 50 shown: search to find the rest') : '', rest.slice(0, 50).map(card)));
    } else out.push(section('All items', items.length, context, shown.map(card)));
    list.replaceChildren(...out);
    // Settings > Autofill: cards and identities among the suggestions, on a page that can take them
    const kinds = [st.settings?.vaultCards && 3, st.settings?.vaultIdentities && 4].filter(Boolean);
    if (!s && host && kinds.length && tab?.id && /^https?:/i.test(pageUrl || '')) {
      const drawn = out[0];
      Promise.all([loadOthers(), import('./formfill.js')]).then(([o, F]) => {
        if (!drawn.isConnected) return;
        const extra = o.items.filter((i) => kinds.includes(i.type)).sort((x, y) => x.type - y.type || collator.compare(x.name, y.name)).slice(0, 10);
        if (!extra.length) return;
        drawn.append(...extra.map((i) => otherCard(i, o.V, F)));
        const count = drawn.querySelector?.('.count');
        if (count) count.textContent = String(items.length + extra.length);
      }).catch(() => {});
    }
  };
  // --- the Type filter -------------------------------------------------------------------------------------------------
  const chipIcon = h('span', { className: 'tile' }), chipLabel = h('span', {});
  const typeMenu = h('div', { className: 'typepop', hidden: true, role: 'menu', onclick: (e) => e.stopPropagation() });
  const chip = h('button', { type: 'button', className: 'typechip', 'aria-haspopup': 'menu', title: 'Show one kind of item', onclick: (e) => { e.stopPropagation(); const was = !typeMenu.hidden; closeMenus(); if (!was) { placeMenu(); typeMenu.hidden = false; openMenu = typeMenu; paintMenu(); } } },
    chipIcon, chipLabel, h('span', { className: 'chev' }, '⌄'));
  const clearChip = h('button', { type: 'button', className: 'typeclear', title: 'Show logins again', 'aria-label': 'Clear the type filter', onclick: () => { typeFilter = null; draw(); } }, '×');
  // The menu sits outside the frosted header (Chrome draws what's inside one as part of its frosting), under the chip.
  function placeMenu() {
    const c = chip.getBoundingClientRect?.(), box = app.getBoundingClientRect?.();
    if (c && box) typeMenu.style.cssText = `top:${Math.round(c.bottom - box.top + 6)}px;left:${Math.round(c.left - box.left)}px`;
  }
  function paintChip() {
    const t = TYPE_INFO[typeFilter];
    chipIcon.replaceChildren(icon(t ? t[2] : 'filter'));
    chipIcon.style.cssText = t ? `--c:${t[3]}` : '';
    chipLabel.textContent = t ? t[0] : 'Type';
    chip.className = `typechip${t ? ' on' : ''}`;
    clearChip.hidden = !t;
  }
  async function paintMenu() {
    const counts = { 1: vault.length };
    const opt = (t) => {
      const [label, , ic, color] = TYPE_INFO[t];
      return h('button', { type: 'button', role: 'menuitemradio', className: `typeopt${typeFilter === t ? ' on' : ''}`, onclick: () => { typeFilter = typeFilter === t ? null : t; closeMenus(); draw(); } },
        h('span', { className: 'tile', style: `--c:${color}` }, icon(ic)), h('span', { className: 'tl' }, label),
        h('span', { className: 'tc' }, counts[t] == null ? '…' : String(counts[t])), h('span', { className: 'tick' }, typeFilter === t ? '✓' : ''));
    };
    const paint = () => typeMenu.replaceChildren(h('p', { className: 'typehead' }, 'Show'), ...[1, 3, 4, 2, 5].map(opt));
    paint();
    const o = await loadOthers().catch(() => null);
    for (const t of [2, 3, 4, 5]) counts[t] = o ? o.items.filter((i) => i.type === t).length : 0;
    if (!typeMenu.hidden) paint();
  }
  const otherCard = (i, V, F) => {
    const t = TYPE_INFO[i.type], sub = V.subtitle(i);
    const copies = [];
    const add = (label, value) => value && copies.push(menuItem(`Copy ${label}`, label, (e) => copy(e.target, value).then(() => status(`${label[0].toUpperCase()}${label.slice(1)} copied`)).catch(() => status('Couldn\'t copy'))));
    if (!i.reprompt) {
      if (i.type === 3) { add('number', i.card.number); add('security code', i.card.code); add('name on card', i.card.cardholderName); if (i.card.expMonth || i.card.expYear) add('expiry', `${String(i.card.expMonth || '').padStart(2, '0')}/${i.card.expYear || ''}`); }
      if (i.type === 4) { const d = i.identity; add('name', ['firstName', 'middleName', 'lastName'].map((k) => d[k]).filter(Boolean).join(' ')); add('email', d.email); add('phone', d.phone); add('address', [d.address1, d.address2, d.city, d.state, d.postalCode, d.country].filter(Boolean).join(', ')); }
      if (i.type === 2) add('note', i.notes);
      if (i.type === 5) { add('public key', i.ssh.publicKey); add('fingerprint', i.ssh.fingerprint); add('private key', i.ssh.privateKey); }
      for (const f of i.fields.filter((x) => x.value && x.type !== 3).slice(0, 4)) add(f.name || 'field', f.value);
    }
    const copyMenu = h('div', { className: 'pop', hidden: true, onclick: (e) => e.stopPropagation() }, ...copies);
    const more = h('div', { className: 'pop', hidden: true, onclick: (e) => e.stopPropagation() },
      menuItem('Open in the full vault', 'open', () => { chrome.runtime.sendMessage({ wardenOpen: `view=type&type=${i.type}&item=${i.a}:${i.id}` }).catch(() => {}); window.close(); }));
    const canFill = (i.type === 3 || i.type === 4) && !i.reprompt && tab?.id && /^https?:/i.test(pageUrl || '');
    return h('div', { className: 'row card' },
      h('span', { className: 'site tile big', style: `--c:${t[3]}` }, icon(t[2])),
      h('div', { className: 'info' }, h('b', { title: i.name }, i.name || '(no name)'), h('small', {}, h('span', { className: 'who' }, i.reprompt ? 'Asks for your master password' : sub || t[1]), multi && vaultTag(i.a))),
      h('div', { className: 'actions' },
        canFill && h('button', { className: 'fill', title: `Fill into ${host}`, onclick: async () => {
          const res = await chrome.scripting.executeScript({ target: { tabId: tab.id, allFrames: true }, func: F.fillForm, args: [F.valuesOf(i)] }).catch((e) => (status(e.message), []));
          if (res.reduce((n, x) => n + (x.result || 0), 0)) window.close(); else status('No matching fields on this page');
        } }, 'Fill'),
        copies.length && h('span', { className: 'anchor' }, iconBtn('copy', 'Copy', 'copy', toggleMenu(copyMenu)), copyMenu),
        h('span', { className: 'anchor' }, iconBtn('more', 'More', 'more', toggleMenu(more)), more)));
  };
  async function drawOthers() {
    const t = TYPE_INFO[typeFilter], want = typeFilter;
    q.placeholder = `Search ${t[0].toLowerCase()}`;
    list.replaceChildren(h('p', { className: 'context' }, 'Opening…'));
    const [o, F] = await Promise.all([loadOthers().catch(() => null), import('./formfill.js')]);
    if (typeFilter !== want) return;
    const s = q.value.trim().toLowerCase();
    const items = (o?.items || []).filter((i) => i.type === want && (!s || o.V.haystack(i).includes(s)));
    const shown = items.slice(0, 50);
    const sub = h('p', { className: 'context' }, !o ? 'Couldn\'t open them; sync and try again'
      : items.length ? `${items.length} ${items.length === 1 ? t[1].toLowerCase() : t[0].toLowerCase()}${s ? ` matching “${q.value.trim()}”` : ''}${items.length > 50 ? ', first 50 shown' : ''}`
        : s ? `No ${t[0].toLowerCase()} matching “${q.value.trim()}”` : `No ${t[0].toLowerCase()} yet. Add them in the full vault.`);
    if (o && !items.length) return list.replaceChildren(emptyState(want === 3 || want === 4 ? 'cards' : s ? 'search' : 'vault', s ? 'No matching items' : `No ${t[0].toLowerCase()} yet`,
      s ? `No ${t[0].toLowerCase()} match “${q.value.trim()}”.` : `Add ${t[0].toLowerCase()} in the full vault and they show up here${want === 3 || want === 4 ? ', ready to fill forms' : ''}.`,
      h('button', { type: 'button', className: 'quiet', onclick: () => { chrome.runtime.sendMessage({ wardenOpen: `view=type&type=${want}` }).catch(() => {}); if (!mode) window.close(); } }, 'Open the full vault')));
    list.replaceChildren(section(t[0], items.length, sub, shown.map((i) => otherCard(i, o.V, F))));
  }

  const last = Math.min(...unlocked().map((a) => a.lastSync || 0));
  const ago = last ? Math.round((Date.now() - last) / 60e3) : null;
  const syncWord = h('span', { className: 'sr' }, syncing ? 'syncing…' : 'sync');
  const syncBtn = h('button', {
    id: 'sync', type: 'button', className: `ib${syncing ? ' spin' : ''}`, disabled: syncing, 'aria-label': 'Sync now',
    title: `Sync now (Ctrl+S)${ago == null ? '' : ` · last synced ${ago < 1 ? 'just now' : ago < 120 ? `${ago} min ago` : `${Math.round(ago / 60)} h ago`}`}`,
    onclick: async () => {
      syncing = true;
      syncWord.textContent = 'syncing…';
      syncBtn.className = 'ib spin';
      await run(syncBtn, document.getElementById('status'), syncAll);
      syncing = false;
      const b = document.getElementById('sync'); // the list may have been drawn again since
      if (b) { b.lastChild.textContent = 'sync'; b.disabled = false; b.className = 'ib'; }
    },
  }, icon('sync'), syncWord);
  const stillLocked = locked().length;
  const offer = h('div', { className: 'offer' });
  const me = acct(unlocked()[0]?.id) || accounts[0];
  renderTabbed(
    h('header', { className: 'head' },
      headBar('Vault'),
      h('div', { className: 'searchrow' }, q, syncBtn),
      h('div', { className: 'filterrow' }, chip, clearChip),
      stillLocked > 0 && h('div', { className: 'lockednote' }, icon('lock'), h('span', {}, `${stillLocked === 1 ? 'A vault is' : `${stillLocked} vaults are`} locked`), h('button', { className: 'link', onclick: unlockView }, `${stillLocked} locked`))),
    typeMenu,
    h('main', { className: 'scroll' }, offer, list, h('p', { id: 'status', className: 'err' })),
    tabs('Vault'));
  // Once: offer to take over Brave's "Offer to save passwords and passkeys", so the two don't both ask.
  if (!st.settings?.defaultAsked && !mode) managerState().then((m) => {
    if (m.wanted || m.level === 'not_controllable' || m.level === 'unknown' || !offer.isConnected) return;
    const note = h('p', {}, m.level === 'controlled_by_other_extensions' ? 'Another extension (like Bitwarden) has Brave\'s password saving now. Turn this on, then press Disable next to it in Brave\'s settings.' : 'Brave stops offering to save passwords and passkeys, and filling its own addresses and cards, so only Warden asks.');
    offer.replaceChildren(h('div', { className: 'offercard' }, h('span', { className: 'sicon' }, icon('shield')),
      h('div', {}, h('b', {}, 'Make Warden Brave\'s password manager'), note,
        h('div', { className: 'inline' },
          h('button', { type: 'button', className: 'primary', onclick: async () => { try { await setManager(true); offer.replaceChildren(); status('Warden is the password manager'); } catch (e) { status(e.message); } } }, 'Turn on'),
          h('button', { type: 'button', className: 'quiet', onclick: async () => { offer.replaceChildren(); await saveSettings({ defaultAsked: true }); } }, 'Not now')))));
  }).catch(() => {});
  draw();
  if (notice) status(notice), notice = '';
  q.focus();
}

// --- empty-state pictures: Warden's own little illustrations for screens with nothing on them yet ------------------------------
/** A picture, a heading, a line and optionally a button: what a screen says while it has nothing to show. */
function emptyState(name, heading, text, action) {
  const pic = h('div', { className: 'art', 'aria-hidden': 'true' });
  pic.innerHTML = `<svg viewBox="0 0 120 110" xmlns="http://www.w3.org/2000/svg">${ART[name] || ART.vault}</svg>`;
  return h('div', { className: 'empty' }, pic, h('b', {}, heading), text && h('p', {}, text), action || '');
}

// --- Generator: the same options as the vault tab's and Warden for Android's (Password, Passphrase, PIN, Username) -----------
async function genHistoryPopup(add) {
  const a = unlocked()[0];
  if (!a) return [];
  const k = `${a.id}:genhist`, { [k]: enc } = await local.get(k);
  let list = [];
  try { list = enc ? JSON.parse(td.decode(await bw.decrypt(enc, keys[a.id]))) : []; } catch {}
  if (add) { list = [{ v: add, at: Date.now() }, ...list.filter((x) => x.v !== add)].slice(0, 50); await local.set({ [k]: await bw.encrypt(JSON.stringify(list), keys[a.id]) }); }
  return list;
}
const colorize = (v) => [...v].map((c) => (/\d/.test(c) ? h('span', { className: 'd' }, c) : /[^A-Za-z0-9]/.test(c) ? h('span', { className: 's' }, c) : c));
async function generatorView() {
  const T = await import('./tools.js');
  const { gen } = await local.get('gen');
  const g = { mode: 'password', pw: { ...T.PASSWORD_DEFAULTS }, ph: { ...T.PHRASE_DEFAULTS }, pinLen: 6, user: 'word', uw: { capitalize: false, number: true }, email: '', domain: '', site: '', ...(gen || {}) };
  g.pw = { ...T.PASSWORD_DEFAULTS, ...g.pw }; g.ph = { ...T.PHRASE_DEFAULTS, ...g.ph }; g.uw = { capitalize: false, number: true, ...g.uw };
  const save = () => local.set({ gen: { mode: g.mode, pw: g.pw, ph: g.ph, pinLen: g.pinLen, user: g.user, uw: g.uw, email: g.email, domain: g.domain } }).catch(() => {});
  const out = h('div', { className: 'genout' }), meter = h('div', { className: 'meter' }, h('i')), strength = h('small', { className: 'strength' });
  const opts = h('div', { className: 'genopts' });
  let value = '';
  const show = (v, bits) => { value = v; out.replaceChildren(...colorize(v)); meter.firstChild.style.width = `${Math.min(100, (bits || 0) / 1.2)}%`; meter.hidden = !bits; strength.textContent = bits ? `${T.strengthLabel(bits)} · about ${Math.round(bits)} bits` : ''; };
  async function make() {
    try {
      if (g.mode === 'password') show(T.password(g.pw), T.passwordBits(g.pw));
      else if (g.mode === 'phrase') show(await T.passphrase(g.ph), T.passphraseBits(g.ph));
      else if (g.mode === 'pin') show(T.pin(g.pinLen), T.pinBits(g.pinLen));
      else if (g.user === 'plus') show(g.email.includes('@') ? T.plusAddress(g.email, g.site) : 'Enter your email below');
      else if (g.user === 'catchall') show(g.domain.trim() ? T.catchAll(g.domain) : 'Enter your domain below');
      else if (g.user === 'alias') show('Tap ↻ to make an alias');
      else show(await T.usernameWord(g.uw.capitalize, g.uw.number));
    } catch (e) { show(e.message); }
    save();
  }
  const makeAlias = async () => {
    const a = unlocked()[0], k = `${a.id}:alias`, { [k]: enc } = await local.get(k);
    let cfg = null;
    try { cfg = enc ? JSON.parse(td.decode(await bw.decrypt(enc, keys[a.id]))) : null; } catch {}
    if (!cfg?.apiKey) return status('Set up your alias service in the full vault first (Generator, Username, Email alias)');
    out.textContent = 'Asking the alias service…';
    try { show(await T.emailAlias(cfg, g.site)); } catch (e) { show(''); status(e.message); }
  };
  const num = (label, min, max, get, set, hint) => {
    const i = h('input', { type: 'number', min, max, value: get(), 'aria-label': label, onchange: () => { const v = Math.min(max, Math.max(min, Math.round(Number(i.value) || min))); i.value = v; set(v); make(); } });
    return h('label', { className: 'gfield' }, h('b', {}, label), i, hint ? h('small', {}, hint) : '');
  };
  const check = (obj, k, label) => h('label', { className: 'gcheck' }, h('input', { type: 'checkbox', className: 'box', checked: !!obj[k], onchange: (e) => { obj[k] = e.target.checked; make(); } }), h('span', {}, label));
  const text = (label, get, set, placeholder, type = 'text') => h('label', { className: 'gfield' }, h('b', {}, label),
    h('input', { type, value: get(), placeholder, oninput: (e) => { set(e.target.value); make(); } }));
  function paintOpts() {
    const groups = [];
    if (g.mode === 'password') groups.push(
      h('div', { className: 'panel' }, num('Length', 5, 128, () => g.pw.length, (v) => (g.pw.length = v), 'Between 5 and 128. Use 14 characters or more for a strong password.')),
      h('div', { className: 'panel' }, h('b', { className: 'ghead' }, 'Include'),
        h('div', { className: 'gchecks' }, check(g.pw, 'upper', 'A-Z'), check(g.pw, 'lower', 'a-z'), check(g.pw, 'digits', '0-9'), check(g.pw, 'symbols', '!@#$%^&*')),
        h('div', { className: 'gtwo' }, num('Minimum numbers', 0, 9, () => g.pw.minDigits, (v) => (g.pw.minDigits = v)), num('Minimum special', 0, 9, () => g.pw.minSymbols, (v) => (g.pw.minSymbols = v))),
        check(g.pw, 'avoidAmbiguous', 'Avoid ambiguous characters')));
    if (g.mode === 'phrase') groups.push(h('div', { className: 'panel' },
      num('Number of words', 3, 20, () => g.ph.words, (v) => (g.ph.words = v), 'Between 3 and 20. Words from the EFF large wordlist.'),
      text('Word separator', () => g.ph.separator, (v) => (g.ph.separator = v.slice(0, 3))),
      check(g.ph, 'capitalize', 'Capitalize'), check(g.ph, 'includeNumber', 'Include number')));
    if (g.mode === 'pin') groups.push(h('div', { className: 'panel' }, num('Digits', 4, 12, () => g.pinLen, (v) => (g.pinLen = v), 'Never an obvious one like 1234, 9876 or 0000.')));
    if (g.mode === 'user') {
      const type = h('select', { 'aria-label': 'Type', onchange: () => { g.user = type.value; paintOpts(); make(); } },
        ...[['word', 'Random word'], ['plus', 'Plus addressed email'], ['catchall', 'Catch-all email'], ['alias', 'Forwarded email alias']].map(([v, l]) => h('option', { value: v, selected: g.user === v }, l)));
      const box = h('div', { className: 'panel' }, h('label', { className: 'gfield' }, h('b', {}, 'Type'), type));
      if (g.user === 'word') box.append(check(g.uw, 'capitalize', 'Capitalize'), check(g.uw, 'number', 'Include number'));
      if (g.user === 'plus') box.append(text('Email', () => g.email, (v) => (g.email = v.trim()), 'you@example.com', 'email'));
      if (g.user === 'catchall') box.append(text('Domain name', () => g.domain, (v) => (g.domain = v.trim()), 'example.com'));
      if (g.user === 'plus' || g.user === 'alias') box.append(text('Website (optional)', () => g.site, (v) => (g.site = v.trim()), host || 'example.com'));
      if (g.user === 'alias') box.append(h('small', { className: 'muted' }, 'Uses the alias service set up in the full vault (SimpleLogin, addy.io, Firefox Relay, Fastmail, DuckDuckGo, Forward Email).'));
      groups.push(box);
    }
    opts.replaceChildren(...groups);
  }
  const seg = h('div', { className: 'seg', role: 'tablist' });
  const paintSeg = () => seg.replaceChildren(...[['password', 'Password'], ['phrase', 'Passphrase'], ['pin', 'PIN'], ['user', 'Username']].map(([v, l]) =>
    h('button', { type: 'button', role: 'tab', className: g.mode === v ? 'on' : '', 'aria-selected': String(g.mode === v), onclick: () => { g.mode = v; paintSeg(); paintOpts(); make(); } }, l)));
  const copyBtn = iconBtn('copy', 'Copy', 'copy', async () => {
    if (!value || / below$|^Tap /.test(value)) return;
    await genHistoryPopup(value).catch(() => {});
    await navigator.clipboard.writeText(value).catch(() => {});
    chrome.runtime.sendMessage({ wardenClip: true }).catch(() => {});
    status(g.mode === 'user' ? 'Username copied' : 'Copied');
  });
  paintSeg(); paintOpts(); await make();
  renderTabbed(h('header', { className: 'head' }, headBar('Generator')),
    h('main', { className: 'scroll' },
      seg,
      h('div', { className: 'panel genpanel' }, h('div', { className: 'genrow' }, out,
        h('div', { className: 'tools' }, iconBtn('sync', 'Make another', 'another', () => (g.mode === 'user' && g.user === 'alias' ? makeAlias() : make())), copyBtn)), meter, strength),
      h('h3', { className: 'sgtitle' }, 'Options'), opts,
      h('div', { className: 'sgroup' }, h('button', { type: 'button', className: 'setting', onclick: () => historyView() },
        h('span', { className: 'sicon' }, icon('sync')), h('span', { className: 'stext' }, h('b', {}, 'Generator history')), h('span', { className: 'chev' }, '›'))),
      h('p', { id: 'status', className: 'err' })),
    tabs('Generator'));
}

async function historyView() {
  const list = await genHistoryPopup().catch(() => []);
  const rows = h('div', { className: 'sgroup' });
  const paint = (items) => rows.replaceChildren(...items.map((x) => h('div', { className: 'setting' },
    h('span', { className: 'stext' }, h('b', { className: 'mono' }, ...colorize(x.v)), h('small', {}, new Date(x.at).toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'short' }))),
    iconBtn('copy', 'Copy', 'copy', () => navigator.clipboard.writeText(x.v).then(() => { chrome.runtime.sendMessage({ wardenClip: true }).catch(() => {}); status('Copied'); })))));
  const clear = h('button', { type: 'button', className: 'quiet', onclick: async () => {
    const a = unlocked()[0];
    if (a) await local.remove(`${a.id}:genhist`);
    historyView();
  } }, 'Clear history');
  if (list.length) paint(list);
  subPageOf('Generator')('Generator history', generatorView, ...(list.length ? [h('p', { className: 'context' }, 'What you copied from the generator, newest first, kept encrypted on this computer.'), rows, h('div', { className: 'inline' }, clear)]
    : [emptyState('history', 'Nothing in your history yet', 'Passwords and usernames you copy from the generator show up here, so you can find one again.')]));
}

// A file Send: on Windows the file picker leaves the toolbar popup open, so the New file page opens right here.
// Elsewhere (macOS, Linux) the picker closes the popup, so it's made in its own small window (#sendfile).
const pickerKeepsPopup = /win/i.test(navigator.userAgentData?.platform || navigator.platform || '');
function openFileSend() {
  if (pickerKeepsPopup || mode) return sendFormView(true);
  chrome.windows.create({ url: chrome.runtime.getURL('popup.html#sendfile=1'), type: 'popup', width: 400, height: 680, focused: true }).catch((e) => status(e.message));
  if (!mode) window.close();
}
// A text or file Send, laid out like Bitwarden's: details, then additional options; Save makes the link and copies it.
function sendFormView(isFile = mode === 'sendfile') {
  const open = unlocked();
  if (!open.length) return unlockView();
  const name = h('input', { required: true, 'aria-label': 'Send name' });
  const text = h('textarea', { required: true, rows: 3, 'aria-label': 'Text to share' });
  const fileName = h('span', { className: 'fname' }, 'No file selected');
  const file = h('input', { type: 'file', hidden: true, 'aria-label': 'File to share', onchange: () => {
    const f = file.files[0]; fileName.textContent = f ? f.name : 'No file selected'; fileName.classList.toggle('chosen', !!f);
    if (f && !name.value.trim()) name.value = f.name; } });
  const filePick = h('div', { className: 'filepick' }, h('button', { type: 'button', onclick: () => file.click() }, 'Choose file'), fileName, file);
  const leave = () => (mode === 'sendfile' ? window.close() : sendView());
  const hidden = h('input', { type: 'checkbox', className: 'box' });
  const days = h('select', { 'aria-label': 'Deletion date' }, ...[[1 / 24, '1 hour'], [1, '1 day'], [2, '2 days'], [3, '3 days'], [7, '7 days'], [14, '14 days'], [30, '30 days']]
    .map(([v, l]) => h('option', { value: String(v), selected: v === 7 }, l)));
  const pwBox = h('input', { type: 'password', autocomplete: 'new-password', 'aria-label': 'Password' });
  const pwField = h('label', { className: 'gfield', hidden: true }, h('b', {}, 'Password'), pwBox, h('small', {}, 'Share it some other way than the link.'));
  const who = h('select', { 'aria-label': 'Who can view', onchange: () => { pwField.hidden = who.value !== 'password'; if (!pwField.hidden) pwBox.focus(); } },
    h('option', { value: 'anyone' }, 'Anyone with the link'), h('option', { value: 'password' }, 'Anyone with a password'));
  const views = h('input', { type: 'number', min: 1, 'aria-label': 'Maximum access count' });
  const hideEmail = h('input', { type: 'checkbox', className: 'box' });
  const note = h('textarea', { rows: 3, 'aria-label': 'Private note' });
  const vaultPick = open.length > 1 ? h('select', { 'aria-label': 'Vault' }, ...open.map((a) => h('option', { value: a.id }, a.label || a.email))) : null;
  const field = (label, el, hint, req) => h('label', { className: 'gfield' }, h('b', {}, label, req ? h('span', { className: 'req' }, ' *') : ''), el, hint ? h('small', {}, hint) : '');
  const saveBtn = h('button', { type: 'submit', className: 'primary' }, 'Save');
  const err = h('p', { className: 'err' });
  const form = h('form', { className: 'sendform', onsubmit: (e) => { e.preventDefault(); run(saveBtn, err, async () => {
    if (!name.value.trim()) { name.focus(); throw new Error('Give it a name'); }
    if (!isFile && !text.value) { text.focus(); throw new Error('Type the text to share'); }
    if (isFile && !file.files[0]) throw new Error('Choose a file');
    if (isFile && file.files[0].size > 100 * 1024 * 1024) throw new Error('Files can be up to 100 MB');
    if (who.value === 'password' && !pwBox.value) { pwBox.focus(); throw new Error('Choose a password'); }
    const a = vaultPick ? open.find((x) => x.id === vaultPick.value) : open[0];
    const V = await import('./vault.js');
    const made = await V.createSend(a, keys[a.id], { name: name.value.trim(), ...(isFile ? { file: file.files[0] } : { text: text.value, hidden: hidden.checked }), days: Number(days.value),
      password: who.value === 'password' ? pwBox.value : null, maxViews: Number(views.value) || null, hideEmail: hideEmail.checked, notes: note.value.trim() || null });
    const link = V.sendLink(a, made);
    await navigator.clipboard.writeText(link).catch(() => {});
    await V.sync(a, keys[a.id]).catch(() => {}); // so the Send tab lists it
    if (mode === 'sendfile') {
      render(title('Warden'), h('div', { className: 'altdone' }, icon('send'), h('h2', {}, 'Send made'), h('p', { className: 'muted' }, 'Its link is copied. Paste it to whoever it\'s for.')),
        h('button', { className: 'primary wide', onclick: () => window.close() }, 'Close'));
      return;
    }
    await sendView();
    status('Send made, and its link copied');
  }); } },
    h('h3', { className: 'sgtitle' }, 'Send details'),
    h('div', { className: 'panel' }, vaultPick ? field('Vault', vaultPick) : '', field('Send name', name, null, true),
      isFile ? field('File to share', filePick, 'Up to 100 MB. It\'s encrypted here before it\'s uploaded.', true) : field('Text to share', text, null, true),
      isFile ? '' : h('label', { className: 'gcheck' }, hidden, h('span', {}, 'Hide text by default')),
      field('Deletion date', days, 'The Send will be permanently deleted on this date.', true), field('Who can view', who), pwField),
    h('h3', { className: 'sgtitle' }, 'Additional options'),
    h('div', { className: 'panel' }, field('Maximum access count', views, 'No one can view this Send after the limit is reached.'),
      h('label', { className: 'gcheck' }, hideEmail, h('span', {}, 'Hide my email address from recipients')),
      field('Private note', note, 'Only you see this.')),
    err,
    h('div', { className: 'formbar' }, saveBtn, h('button', { type: 'button', onclick: leave }, 'Cancel')));
  renderTabbed(h('header', { className: 'head' }, h('div', { className: 'titlebar sub' }, iconBtn('back', 'Back', 'back', leave), h('h1', {}, isFile ? 'New file' : 'New text'))),
    h('main', { className: 'scroll' }, form, h('p', { id: 'status', className: 'err' })), mode === 'sendfile' ? '' : tabs('Send'));
  name.focus();
}

// --- Send: the open vaults' Sends, newest first; making one happens in the vault tab -------------------------------------------
async function sendView() {
  // Create: Text (made right here) or File (in the vault tab: a file picker would close the popup)
  const createMenu = (anchorClass) => {
    const pop = h('div', { className: `pop createpop ${anchorClass}`, hidden: true, onclick: (e) => e.stopPropagation() },
      h('button', { type: 'button', className: 'mi2', onclick: () => { closeMenus(); sendFormView(); } }, icon('note'), h('span', {}, 'Text')),
      h('button', { type: 'button', className: 'mi2', onclick: () => { closeMenus(); openFileSend(); } },
        icon('attach'), h('span', {}, 'File'), pickerKeepsPopup ? '' : icon('popout')));
    return pop;
  };
  const topMenu = createMenu('right'), emptyMenu = createMenu('center');
  const create = (pop) => toggleMenu(pop);
  const list = h('div', { className: 'list' }, h('p', { className: 'context' }, 'Opening…'));
  renderTabbed(h('header', { className: 'head' }, headBar('Send', h('button', { type: 'button', className: 'primary add', 'aria-haspopup': 'menu', onclick: create(topMenu) }, icon('plus'), 'Create'))),
    topMenu, // outside the frosted header, which would show through it
    h('main', { className: 'scroll' }, list, h('p', { id: 'status', className: 'err' })), tabs('Send'));
  const V = await import('./vault.js');
  const sends = [];
  for (const a of unlocked()) {
    const saved = await V.savedSync(a).catch(() => null);
    if (saved?.sends?.length) sends.push(...(await V.openSync({ ...saved, ciphers: [] }, keys[a.id], a.id)).sends.map((x) => ({ ...x, acct: a })));
  }
  sends.sort((x, y) => String(y.raw?.revisionDate || '').localeCompare(String(x.raw?.revisionDate || '')));
  if (!sends.length) return list.replaceChildren(emptyState('send', 'Send sensitive information safely', 'Share text or a file with anyone, on any device. It stays end-to-end encrypted, and the link stops working when it expires.',
    h('span', { className: 'anchor' }, h('button', { type: 'button', className: 'quiet', 'aria-haspopup': 'menu', onclick: create(emptyMenu) }, 'Create Send'), emptyMenu)));
  const day = (d) => (d ? new Date(d).toLocaleDateString(undefined, { month: 'short', day: 'numeric' }) : '');
  list.replaceChildren(h('section', { className: 'sect' }, h('h2', {}, h('span', {}, 'All Sends'), h('span', { className: 'count' }, String(sends.length))),
    ...sends.map((x) => h('div', { className: 'row card' },
      h('span', { className: 'site tile', style: '--c:#9334e6' }, icon(x.type === 1 ? 'note' : 'send')),
      h('div', { className: 'info' }, h('b', { title: x.name }, x.name), h('small', {}, [x.type === 1 ? 'File' : 'Text', x.deletionDate && `deleted ${day(x.deletionDate)}`, x.disabled && 'turned off'].filter(Boolean).join(' · '))),
      h('div', { className: 'actions' }, iconBtn('copy', 'Copy link', 'copy link', () => navigator.clipboard.writeText(V.sendLink(x.acct, x)).then(() => status('Link copied')).catch(() => status('Couldn\'t copy'))))))));
}

/** Settings in the popup: your vaults, Never lock, theme, lock, cards and addresses, and the full vault's settings. */
function settingsView() {
  const multi = accounts.length > 1;
  const item = (name, label, sub, right, onclick) => h(onclick ? 'button' : 'div', { type: onclick ? 'button' : null, className: 'setting', onclick }, h('span', { className: 'sicon' }, icon(name)),
    h('span', { className: 'stext' }, h('b', {}, label), sub && h('small', {}, sub)), right || (onclick ? h('span', { className: 'chev' }, '›') : ''));
  const theme = themeButton();
  renderTabbed(h('header', { className: 'head' }, headBar('Settings')),
    h('main', { className: 'scroll' },
      h('div', { className: 'sgroup' },
        item('users', multi ? `Vaults (${accounts.length})` : 'Vaults', 'Add, rename, reorder or remove', null, accountsView),
        locked().length ? item('lock', `${locked().length} locked`, 'Unlock with your master password or PIN', null, unlockView) : ''),
      h('div', { className: 'sgroup' },
        item('shield', 'Account security', 'Unlock options, session timeout, devices, master password', null, () => securityView().catch((e) => status(e.message))),
        item('moon', 'Appearance', 'Follows your system until you pick one', theme),
        item('lock', 'Lock now', '', null, lockAll)),
      h('div', { className: 'sgroup' },
        item('wand', 'Autofill', 'Suggestions, shortcut, page load, clipboard, blocked sites', null, () => autofillView().catch((e) => status(e.message))),
        item('bell', 'Notifications', 'Asking to save logins and passkeys', null, () => notifyView().catch((e) => status(e.message)))),
      h('div', { className: 'sgroup' },
        tab?.id && /^https?:/i.test(pageUrl || '') ? item('card', 'Cards & addresses', `Fill a card or an address into ${host}`, null, () => formsView().catch((e) => status(e.message))) : '',
        item('popout', 'Open the full vault', 'Every item type, Watchtower, import and export', null, openVault),
        item('gear', 'More settings', 'PIN, Windows Hello, auto-lock, backups, travel mode', null, () => { chrome.runtime.sendMessage({ wardenOpen: 'view=settings' }).catch(() => {}); window.close(); })),
      h('p', { className: 'context center' }, `Warden for Brave ${chrome.runtime.getManifest?.().version || ''}`),
      h('p', { id: 'status', className: 'err' })),
    tabs('Settings'));
}

// --- Settings > Autofill and Notifications: laid out like Bitwarden's, kept in `settings` with the vault tab's ---------------

/** Never lock: keeps the vault keys on this computer after a browser restart (Account security > Timeout > Never). */
async function applyNeverLock(on) {
  await withStateLock(async () => {
    const latest = normalizedAccounts((await local.get('accounts')).accounts);
    const held = await session.get(latest.map((a) => `${a.id}:key`));
    const next = latest.map((a) => {
      const copy = { ...a }, key = held[`${a.id}:key`];
      if (on && key) copy.persistKey = key;
      else delete copy.persistKey;
      return copy;
    });
    await local.set({ neverLock: (st.neverLock = on), accounts: next });
    adoptAccounts(next);
  });
}

// --- Settings > Account security -----------------------------------------------------------------------------------------
// With several open vaults a picker on top says which one devices, the fingerprint phrase, two-step login and the
// master password are for; unlock options and the timeout are for all of them.
let secAccount = null;
const TIMEOUTS = [['1', '1 minute'], ['5', '5 minutes'], ['15', '15 minutes'], ['30', '30 minutes'], ['60', '1 hour'], ['240', '4 hours'],
  ['locked', 'On system lock'], ['restart', 'On browser restart'], ['never', 'Never'], ['custom', 'Custom']];
async function securityView() {
  const U = await import('./unlock.js');
  const open = unlocked();
  if (!open.length) return unlockView();
  const a = open.find((x) => x.id === secAccount) || open[0];
  secAccount = a.id;
  const sx = st.settings || {};
  const pins = await Promise.all(open.map((x) => U.hasPin(x))), bios = await Promise.all(open.map((x) => U.hasBio(x)));
  const hasPin = pins.some(Boolean), hasBio = bios.some(Boolean);

  const bioRow = toggle('Unlock with Biometrics', 'Windows Hello or Touch ID: your fingerprint, face or device PIN. Turned on in the full vault, where Windows can ask you.', hasBio, async (on, input) => {
    if (on) { input.checked = false; chrome.runtime.sendMessage({ wardenOpen: 'view=settings' }).catch(() => {}); if (!mode) window.close(); return; }
    for (const x of open) await U.removeBio(x);
    status('Unlock with Biometrics is off');
    paintBio(false);
  });
  const askBio = toggle('Unlock the way you did last time', 'Off: the lock screen waits for you. On: it opens Windows Hello (in a small window) or your PIN by itself', sx.autoUnlock === true, (on) => saveSettings({ autoUnlock: on }), { indent: true });
  const paintBio = (on) => { askBio.input.disabled = !on; askBio.className = `setting indent${on ? '' : ' off'}`; };
  paintBio(hasBio);

  const pin1 = h('input', { type: 'password', inputMode: 'numeric', autocomplete: 'off', placeholder: 'New PIN, 4 to 12 digits', 'aria-label': 'New PIN' });
  const pin2 = h('input', { type: 'password', inputMode: 'numeric', autocomplete: 'off', placeholder: 'The same PIN again', 'aria-label': 'The same PIN again' });
  const pinForm = h('form', { className: 'pinform', hidden: true, onsubmit: async (e) => {
    e.preventDefault();
    if (!/^\d{4,12}$/.test(pin1.value)) return status('A PIN is 4 to 12 digits');
    if (pin1.value !== pin2.value) return status('The PINs don\'t match');
    try { for (const x of open) await U.setPin(x, keys[x.id], pin1.value); } catch (err) { return status(err.message); }
    pin1.value = pin2.value = '';
    pinForm.hidden = true;
    pinRow.input.checked = true;
    status(`PIN set${open.length > 1 ? ' for your open vaults' : ''}. Five wrong tries removes it.`);
  } }, pin1, pin2, h('div', { className: 'inline' }, h('button', { type: 'submit', className: 'primary' }, 'Set PIN'),
    h('button', { type: 'button', onclick: () => { pinForm.hidden = true; pinRow.input.checked = false; } }, 'Cancel')));
  const pinRow = toggle('Unlock with PIN', 'Instead of the master password. Five wrong tries removes it.', hasPin, async (on) => {
    if (on) { pinForm.hidden = false; pin1.focus(); return; }
    pinForm.hidden = true;
    for (const x of open) await U.removePin(x);
    status('PIN removed');
  });

  const now = st.neverLock ? 'never' : String(sx.autoLock ?? 'restart');
  const known = TIMEOUTS.some(([v]) => v === now);
  const custom = h('input', { type: 'number', min: 1, max: 240, value: known ? 20 : Number(now) || 20, 'aria-label': 'Minutes', onchange: () => saveCustom() });
  const customRow = h('div', { className: 'customtime', hidden: known }, custom, h('span', {}, 'minutes idle (up to 4 hours)'));
  const saveCustom = async () => {
    const m = Math.min(240, Math.max(1, Math.round(Number(custom.value) || 0)));
    custom.value = m;
    if (st.neverLock) await applyNeverLock(false);
    await saveSettings({ autoLock: String(m) });
  };
  const timeout = choice('Timeout', 'When Warden locks by itself', known ? now : 'custom', TIMEOUTS, async (v) => {
    customRow.hidden = v !== 'custom';
    if (v === 'custom') return saveCustom();
    if (v === 'never') { await applyNeverLock(true); return status('Never lock: anyone with this browser profile can open your vaults'); }
    if (st.neverLock) await applyNeverLock(false);
    await saveSettings({ autoLock: v });
  });
  timeout.select.id = 'timeout';
  timeout.append(customRow);
  const action = choice('Timeout action', 'Log out removes the vault from this browser; you sign in again to get it back.', sx.timeoutAction === 'logout' ? 'logout' : 'lock',
    [['lock', 'Lock'], ['logout', 'Log out']], (v) => saveSettings({ timeoutAction: v }));
  action.select.id = 'timeout-action';

  const link = (label, sub, onclick, right = h('span', { className: 'chev' }, '›')) => h('button', { type: 'button', className: 'setting', onclick },
    h('span', { className: 'stext' }, h('b', {}, label), sub && h('small', {}, sub)), right);
  const picker = open.length > 1 ? choice('Vault', 'For devices, the fingerprint phrase, two-step login and the master password', a.id, open.map((x) => [x.id, x.label || x.email]), (v) => { secAccount = v; securityView(); }) : '';
  const web = a.server.replace(/\/$/, '');

  subPage('Account security', settingsView,
    picker && h('div', { className: 'sgroup' }, picker),
    sgTitle('Unlock options'),
    h('div', { className: 'sgroup' }, U.bioSupported() ? bioRow : '', U.bioSupported() ? askBio : '', pinRow, pinForm),
    sgTitle('Session timeout'),
    h('div', { className: 'sgroup' }, timeout, action),
    sgTitle('Manage devices'),
    h('div', { className: 'sgroup' }, link('Devices', 'Where this account is signed in', () => devicesView(a).catch((e) => status(e.message)))),
    sgTitle('Other options'),
    h('div', { className: 'sgroup' },
      link('Fingerprint phrase', '', () => fingerprintView(a).catch((e) => status(e.message))),
      link('Two-step login', 'Set up in your web vault', () => openBrowserPage(`${web}/#/settings/security/two-factor`), icon('open')),
      link('Change master password', '', () => passwordView(a))));
}

async function devicesView(a) {
  const V = await import('./vault.js');
  const list = h('div', { className: 'sgroup' }, h('p', { className: 'snote' }, 'Loading…'));
  subPage('Devices', securityView, h('p', { className: 'context' }, `Signed in to ${a.email}`), list);
  const KINDS = { 0: 'Android', 1: 'iPhone', 2: 'Chrome extension', 3: 'Firefox extension', 4: 'Opera extension', 5: 'Edge extension', 6: 'Windows', 7: 'Mac', 8: 'Linux',
    9: 'Chrome', 10: 'Firefox', 11: 'Opera', 12: 'Edge', 13: 'Internet Explorer', 14: 'Unknown browser', 15: 'Android', 16: 'Windows app', 17: 'Mac app', 18: 'Linux app',
    19: 'Safari extension', 20: 'Brave', 21: 'Vivaldi', 22: 'Vivaldi extension', 23: 'Safari', 24: 'Command line', 25: 'Windows CLI', 26: 'Mac CLI', 27: 'Linux CLI' };
  const draw = async () => {
    let devs;
    try { devs = await V.devices(a); } catch (e) { list.replaceChildren(h('p', { className: 'snote' }, `Couldn't load devices: ${e.message}`)); return; }
    devs.sort((x, y) => (y.identifier === st.deviceId) - (x.identifier === st.deviceId) || String(y.creationDate).localeCompare(String(x.creationDate)));
    list.replaceChildren(...(devs.length ? devs.map((d) => {
      const me = d.identifier === st.deviceId;
      const when = d.creationDate ? new Date(d.creationDate).toLocaleDateString(undefined, { year: 'numeric', month: 'short', day: 'numeric' }) : '';
      return h('div', { className: 'setting' }, h('span', { className: 'sicon' }, icon(me ? 'shield' : 'globe')),
        h('span', { className: 'stext' }, h('b', {}, d.name || KINDS[d.type] || 'Device'), h('small', {}, [KINDS[d.type], when && `since ${when}`].filter(Boolean).join(' · '))),
        me ? h('span', { className: 'tag' }, 'This device') : h('button', { type: 'button', className: 'quiet', title: 'Sign this device out', onclick: async (e) => {
          e.target.disabled = true;
          try { await V.removeDevice(a, d.id); status('Device removed'); await draw(); } catch (err) { e.target.disabled = false; status(`Your server didn't remove it (${err.message})`); }
        } }, 'Remove'));
    }) : [h('p', { className: 'snote' }, 'No devices.')]));
  };
  await draw();
}

async function fingerprintView(a) {
  const [V, T] = await Promise.all([import('./vault.js'), import('./tools.js')]);
  const saved = await V.savedSync(a);
  if (!saved) throw new Error('Open the full vault once to load your account');
  const kr = await V.keyring(saved.profile, keys[a.id]);
  const phrase = await T.fingerprint(saved.profile.id, await V.publicKey(kr.priv));
  subPage('Fingerprint phrase', securityView,
    h('p', { className: 'context' }, `For ${a.email}. Compare it with the one your web vault shows (Settings, My account) when you approve a sign-in or share with someone.`),
    h('div', { className: 'phrase' }, ...phrase.split('-').map((w) => h('span', {}, w))));
}

function passwordView(a) {
  const eye = (input) => h('button', { type: 'button', className: 'ib eye', title: 'Show', 'aria-label': 'Show', onclick: () => { input.type = input.type === 'password' ? 'text' : 'password'; } }, icon('eye'), h('span', { className: 'sr' }, 'show'));
  const field = (label, input, note) => h('label', { className: 'field' }, h('span', {}, label), h('span', { className: 'pw' }, input, input.type === 'password' && eye(input)), note);
  const cur = h('input', { type: 'password', autocomplete: 'current-password', required: true });
  const next = h('input', { type: 'password', autocomplete: 'new-password', required: true, minLength: 12, oninput: () => meter() });
  const again = h('input', { type: 'password', autocomplete: 'new-password', required: true });
  const hint = h('input', { type: 'text', maxLength: 50, oninput: () => (count.textContent = `${hint.value.length}/50`) });
  const count = h('span', {}, '0/50');
  const breach = h('input', { type: 'checkbox', checked: true });
  const bar = h('div', { className: 'meter' }, h('i'));
  const meter = () => { const v = next.value, kinds = [/[a-z]/, /[A-Z]/, /\d/, /[^\w]/].filter((r) => r.test(v)).length; bar.firstChild.style.width = `${Math.min(100, (v.length * 4 + kinds * 10))}%`; };
  const go = h('button', { type: 'submit', className: 'primary wide' }, 'Change master password');
  subPage('Change master password', securityView,
    h('div', { className: 'warnbox' }, h('b', {}, 'Warning'), 'After changing your password you need to log in with the new one. Active sessions on other devices are logged out within one hour.'),
    h('form', { className: 'pwform', onsubmit: async (e) => {
      e.preventDefault();
      if (next.value.length < 12) return status('The new master password needs at least 12 characters');
      if (next.value !== again.value) return status('The new passwords don\'t match');
      if (next.value === cur.value) return status('That\'s your current master password');
      if (hint.value && hint.value.toLowerCase().includes(next.value.toLowerCase())) return status('The hint can\'t contain your password');
      go.disabled = true;
      try {
        if (breach.checked) {
          const T = await import('./tools.js');
          const n = await T.pwnedCount?.(next.value).catch(() => 0);
          if (n) { go.disabled = false; return status(`This password is in ${n.toLocaleString()} known data breaches. Pick another, or untick the check.`); }
        }
        const V = await import('./vault.js');
        const ok = await V.changePassword(a, keys[a.id], cur.value, next.value, hint.value.trim());
        cur.value = next.value = again.value = '';
        await securityView();
        status(ok ? 'Master password changed' : 'Master password changed. Log in again with the new one: Vaults, then Add vault with the same email.');
      } catch (err) { go.disabled = false; status(err.message); }
    } },
      field('Current master password', cur),
      field('New master password', next, h('small', {}, h('b', {}, 'Important: '), 'your master password can\'t be recovered if you forget it. 12 character minimum.')), bar,
      field('Confirm new master password', again),
      field('Master password hint', hint, h('small', {}, 'If you forget your password, the hint can be sent to your email. ', count, ' character maximum.')),
      h('label', { className: 'check' }, breach, 'Check known data breaches for this password'),
      go));
  cur.focus();
}

async function saveSettings(patch) {
  await withLock('settings', async () => {
    const { settings } = await local.get('settings');
    st.settings = { ...(settings && typeof settings === 'object' ? settings : {}), ...patch };
    await local.set({ settings: st.settings });
  });
  if ('uriMatch' in patch) bw.setDefaultMatch?.(patch.uriMatch);
  chrome.runtime.sendMessage({ wardenSettings: true }).catch(() => {});
}
/** A sub-page of Settings: back arrow and title on top, the bottom tabs stay. */
const subPageOf = (tab) => (name, back, ...body) => renderTabbed(
  h('header', { className: 'head' }, h('div', { className: 'titlebar sub' }, iconBtn('back', 'Back', 'back', back), h('h1', {}, name))),
  h('main', { className: 'scroll' }, ...body, h('p', { id: 'status', className: 'err' })), tabs(tab));
const subPage = subPageOf('Settings');
const sgTitle = (text) => h('h3', { className: 'sgtitle' }, text);
/** A switch row; sub rows are indented under the one before. Returns the row, with .input. */
function toggle(label, sub, on, change, extra = {}) {
  const input = h('input', { type: 'checkbox', checked: !!on, onchange: () => change(input.checked, input) });
  const row = h('label', { className: `setting${extra.indent ? ' indent' : ''}` }, h('span', { className: 'stext' }, h('b', {}, label), sub && h('small', {}, sub)), input);
  row.input = input;
  return row;
}
function choice(label, sub, value, options, change) {
  const sel = h('select', { 'aria-label': label, onchange: () => change(sel.value) }, ...options.map(([v, text]) => h('option', { value: String(v), selected: String(v) === String(value) }, text)));
  const row = h('div', { className: 'setting choice' }, h('span', { className: 'stext' }, h('b', {}, label), sub && h('small', {}, sub)), sel);
  row.select = sel;
  return row;
}
const openBrowserPage = (url) => { chrome.tabs.create({ url }).catch(() => {}); window.close(); };

// --- Brave's "Offer to save passwords and passkeys": Warden takes it over (chrome.privacy), as Bitwarden does --------------
const MANAGER = ['passwordSavingEnabled', 'autofillAddressEnabled', 'autofillCreditCardEnabled'];
/** wanted: Warden was asked to be the password manager; level: who's in charge of Brave's setting now. Where several
 * extensions set it, Brave goes with the one installed last; Warden's own choice takes over once that one lets go. */
async function managerState() {
  const r = await chrome.privacy?.services?.passwordSavingEnabled?.get({}).catch(() => null);
  const level = r?.levelOfControl || 'unknown';
  return { wanted: !!st.settings?.defaultManager || (level === 'controlled_by_this_extension' && r.value === false), level, value: r?.value };
}
async function setManager(on) {
  if (!chrome.privacy?.services) throw new Error('This browser doesn\'t let extensions change that setting');
  for (const k of MANAGER) await (on ? chrome.privacy.services[k]?.set({ value: false }) : chrome.privacy.services[k]?.clear({}));
  await saveSettings({ defaultManager: on, defaultAsked: true });
}
const managerNote = (m) => h('small', { className: 'mstate' },
  m.level === 'controlled_by_other_extensions' ? h('span', {}, h('b', { className: 'warn' }, 'Another extension is in charge right now'), ' (Bitwarden, for example). Press ', h('b', {}, 'Disable'),
    ' next to it in Brave\'s password settings, or remove it, and Warden takes over. ', h('button', { type: 'button', className: 'link', onclick: (e) => { e.preventDefault(); openBrowserPage('chrome://password-manager/settings'); } }, 'Open Brave\'s password settings'))
  : m.level === 'not_controllable' ? 'A policy on this computer decides this setting.'
  : m.level === 'controlled_by_this_extension' && m.value === false ? h('span', {}, h('b', { className: 'ok' }, 'On'), ': Brave won\'t offer to save passwords or passkeys; Warden does. ',
    h('button', { type: 'button', className: 'link', onclick: (e) => { e.preventDefault(); openBrowserPage('chrome://password-manager/settings'); } }, 'Manage browser settings'))
  : h('button', { type: 'button', className: 'link', onclick: (e) => { e.preventDefault(); openBrowserPage('chrome://password-manager/settings'); } }, 'Manage browser settings'));

async function autofillView() {
  const P = await import('./prefs.js');
  const s = P.withDefaults(st.settings);
  const set = (k) => (v) => saveSettings({ [k]: v });
  // Make Warden the default: Brave's own "Offer to save passwords and passkeys" (and its address and card filling) off.
  const m = await managerState();
  const def = toggle('Make Warden your default password manager', 'Turns off Brave\'s own "Offer to save passwords and passkeys", and its address and card filling, so only Warden asks.', m.wanted, async (on, input) => {
    try { await setManager(on); def.querySelector?.('.mstate')?.replaceWith(managerNote(await managerState())); status(on ? 'Warden is the password manager' : 'Brave\'s own settings are back'); }
    catch (e) { input.checked = !on; status(e.message); }
  });
  def.querySelector?.('.stext')?.append(managerNote(m));
  const sub = [
    toggle('Display identities as suggestions', '', s.menuIdentities, set('menuIdentities'), { indent: true }),
    toggle('Display cards as suggestions', '', s.menuCards, set('menuCards'), { indent: true }),
    toggle('Display suggestions only when a field is clicked', 'Not as soon as the field gets focus', s.menuOnClick, set('menuOnClick'), { indent: true }),
  ];
  const paintSub = (on) => sub.forEach((r) => { r.input.disabled = !on; r.className = `setting indent${on ? '' : ' off'}`; });
  const inline = toggle('Show autofill suggestions on form fields', 'A menu of your logins under login fields, and of cards and identities under card and address fields', s.inlineMenu, (on) => { paintSub(on); set('inlineMenu')(on); });
  paintSub(s.inlineMenu);

  const shortcut = (await chrome.commands?.getAll?.().catch(() => []) || []).find((c) => c.name === 'autofill')?.shortcut;
  const loadDefault = choice('Default autofill setting for login items', 'Logins can turn page-load filling on or off for themselves in other Bitwarden apps; this is for the rest.', s.autoloadDefault ? 'on' : 'off',
    [['on', 'Autofill on page load'], ['off', 'Do not autofill on page load']], (v) => set('autoloadDefault')(v === 'on'));
  const paintLoad = (on) => { loadDefault.select.disabled = !on; loadDefault.className = `setting choice${on ? '' : ' off'}`; };
  paintLoad(s.autoload);

  // Fill assist, with a ? that opens what it is
  const about = h('div', { className: 'about', hidden: true, role: 'dialog', 'aria-label': 'About fill assist', onclick: (e) => e.stopPropagation() },
    h('div', { className: 'abouthead' }, h('b', {}, 'About fill assist'), h('button', { type: 'button', className: 'ib', title: 'Close', 'aria-label': 'Close', onclick: (e) => { e.preventDefault(); about.hidden = true; } }, '×')),
    h('p', {}, 'Fill assist improves autofill on sign-in pages that need it (Google, Microsoft, Apple, Amazon, GitHub and more) with rules for each site built into Warden: which field is the username, which the password and which the 2-step code. Nothing is collected or sent anywhere.'),
    h('button', { type: 'button', className: 'link', onclick: (e) => { e.preventDefault(); openBrowserPage('https://github.com/supchris86/warden/blob/main/browser/README.md#fill-assist'); } }, 'Learn more ', icon('open')));
  const assist = toggle('Turn on fill assist', '', s.fillAssist, set('fillAssist'));
  assist.querySelector?.('.stext b')?.append(h('button', { type: 'button', className: 'help', title: 'About fill assist', 'aria-label': 'About fill assist', onclick: (e) => { e.preventDefault(); e.stopPropagation(); about.hidden = !about.hidden; } }, '?'));
  if (globalThis.document?.addEventListener) document.addEventListener('click', () => { about.hidden = true; });
  subPage('Autofill', settingsView,
    sgTitle('Autofill suggestions'),
    h('div', { className: 'sgroup' }, def, inline, ...sub,
      toggle('Always show cards as Autofill suggestions on Vault view', '', s.vaultCards, set('vaultCards')),
      toggle('Always show identities as Autofill suggestions on Vault view', '', s.vaultIdentities, set('vaultIdentities'))),
    sgTitle('Autofill shortcut'),
    h('button', { type: 'button', className: 'shortcut', onclick: () => openBrowserPage('chrome://extensions/shortcuts') },
      h('span', { className: 'stext' }, h('b', {}, 'Manage shortcuts'),
        h('small', {}, shortcut ? `Fill the top login with ${shortcut}. Change it in the browser's settings.` : 'The autofill login shortcut is not set. Change this in the browser\'s settings.')),
      shortcut ? h('kbd', {}, shortcut) : '', icon('open')),
    sgTitle('Autofill on page load'),
    h('div', { className: 'sgroup' },
      h('p', { className: 'snote' }, 'If a login form is found, fill it as the page loads (https pages only, never logins that ask for the master password again). ', h('b', {}, 'Warning: '),
        'a compromised or untrusted website can misuse autofill on page load.'),
      toggle('Autofill on page load', '', s.autoload, (on) => { paintLoad(on); set('autoload')(on); }),
      loadDefault),
    sgTitle('Additional options'),
    h('div', { className: 'sgroup open' }, about, assist,
      toggle('Show context menu options', 'Generate a password from a field\'s right-click menu; open or lock Warden from the toolbar button\'s', s.contextMenu, set('contextMenu')),
      toggle('Copy verification code automatically', 'After filling a login that has 2-step codes', s.copyTotp, set('copyTotp')),
      choice('Clear clipboard', 'Automatically clear copied values from your clipboard.', st.settings?.clipSeconds ?? 30,
        [[0, 'Never'], [10, '10 seconds'], [20, '20 seconds'], [30, '30 seconds'], [60, '1 minute'], [120, '2 minutes'], [300, '5 minutes']], (v) => set('clipSeconds')(Number(v))),
      choice('Default URI match detection', 'How Warden matches a login\'s website to the page, for websites without their own setting.', s.uriMatch, P.MATCHES, (v) => set('uriMatch')(Number(v)))),
    h('div', { className: 'sgroup' }, h('button', { type: 'button', className: 'setting', onclick: () => blockedView() },
      h('span', { className: 'stext' }, h('b', {}, 'Blocked domains'), h('small', {}, s.blocked.length ? `${s.blocked.length} blocked` : 'No suggestions, page-load filling or save offers on these sites')), h('span', { className: 'chev' }, '›'))));
}

/** A list of sites with Remove on each and a box to add one. */
async function domainsView(name, intro, list, save, back) {
  const P = await import('./prefs.js');
  const box = h('input', { type: 'text', placeholder: 'example.com', 'aria-label': 'Website', inputMode: 'url' });
  const add = async (e) => {
    e?.preventDefault();
    const host = P.cleanHost(box.value);
    if (!host) return status('Enter a website, like example.com');
    if (!list.includes(host)) { list = [...list, host].sort(); await save(list); }
    box.value = '';
    draw();
  };
  const rows = h('div', { className: 'sgroup' });
  const draw = () => {
    rows.replaceChildren(...(list.length ? list.map((d) => h('div', { className: 'setting' }, h('span', { className: 'sicon' }, icon('globe')), h('span', { className: 'stext' }, h('b', {}, d)),
      h('button', { type: 'button', className: 'quiet', title: `Remove ${d}`, onclick: async () => { list = list.filter((x) => x !== d); await save(list); draw(); } }, 'Remove')))
      : [h('p', { className: 'snote' }, 'None yet.')]));
  };
  draw();
  subPage(name, back, h('p', { className: 'context' }, intro), rows,
    h('form', { className: 'addsite', onsubmit: add }, box, h('button', { type: 'submit', className: 'primary' }, icon('plus'), 'Add')));
  box.focus();
}
const blockedView = () => domainsView('Blocked domains', 'Warden won\'t show suggestions, fill on page load or offer to save logins on these sites or their subdomains. The popup and the shortcut still fill.',
  [...(st.settings?.blocked || [])], (list) => saveSettings({ blocked: list }), autofillView);
const excludedView = () => domainsView('Excluded domains', 'Warden won\'t ask to save logins on these sites or their subdomains. Never for this site in the save bar adds one here.',
  [...(st.neverSave || [])], async (list) => { st.neverSave = list; await local.set({ neverSave: list }); }, notifyView);

async function notifyView() {
  const P = await import('./prefs.js');
  const s = P.withDefaults(st.settings);
  const set = (k) => (v) => saveSettings({ [k]: v });
  const excluded = (st.neverSave || []).length;
  subPage('Notifications', settingsView,
    sgTitle('Save to vault options'),
    h('div', { className: 'sgroup' },
      toggle('Ask to save and use passkeys', 'Off: the browser\'s own passkey prompt answers sites instead', s.askPasskeys, set('askPasskeys')),
      toggle('Ask to add login', 'After you sign in with a login Warden doesn\'t have', s.askAdd, set('askAdd')),
      toggle('Ask to update existing login', 'After you sign in with a changed password', s.askUpdate, set('askUpdate'))),
    h('div', { className: 'sgroup' }, h('button', { type: 'button', className: 'setting', onclick: () => excludedView() },
      h('span', { className: 'stext' }, h('b', {}, 'Excluded domains'), h('small', {}, excluded ? `${excluded} excluded` : 'Never asked to save logins on these sites')), h('span', { className: 'chev' }, '›'))));
}

// Cards and identities from the full vault's copy (decrypted here, only while open), filled into the page's form.
async function formsView() {
  const [V, F] = await Promise.all([import('./vault.js'), import('./formfill.js')]);
  const rows = [], err = h('p', { id: 'status', className: 'err' });
  for (const a of unlocked()) {
    const saved = await V.savedSync(a);
    if (!saved) { rows.push(h('p', { className: 'muted' }, `${a.label}: open the full vault once to load cards and addresses.`)); continue; }
    const model = await V.openSync(saved, keys[a.id], a.id);
    for (const i of model.items.filter((x) => (x.type === 3 || x.type === 4) && !x.deleted && !x.archived)) {
      const sub = V.subtitle(i);
      rows.push(h('div', { className: 'row' }, h('div', { className: 'info' }, h('b', {}, i.name), h('small', {}, `${i.type === 3 ? 'Card' : 'Identity'}${sub ? ` · ${sub}` : ''}`)),
        h('div', { className: 'actions' }, i.reprompt ? h('button', { className: 'quiet', title: 'Asks for the master password: fill it from the full vault', onclick: openVault }, 'vault')
          : h('button', { onclick: async () => {
            const res = await chrome.scripting.executeScript({ target: { tabId: tab.id, allFrames: true }, func: F.fillForm, args: [F.valuesOf(i)] }).catch((e) => (status(e.message), []));
            const n = res.reduce((sum, x) => sum + (x.result || 0), 0);
            if (n) window.close(); else status('No matching fields on this page');
          } }, 'Fill'))));
    }
  }
  if (!rows.length) rows.push(h('p', { className: 'muted' }, 'No cards or identities yet. Add them in the full vault.'));
  render(title('Cards & addresses'), h('p', { className: 'context' }, `Fill into ${host || 'this page'}`), h('div', { className: 'list' }, rows), err,
    h('div', { className: 'inline' }, h('button', { onclick: vaultView }, 'Back'), h('button', { className: 'link', onclick: openVault }, 'Open the full vault')));
}

const genPassword = () => {
  const cs = 'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#$%^&*-_';
  return Array.from(crypto.getRandomValues(new Uint32Array(20)), (n) => cs[n % cs.length]).join('');
};

function editView(item) {
  if (mode === 'save') return closeSave();
  const name = h('input', { value: item ? item.name : host || '', required: true });
  const user = h('input', { value: item?.username || '' });
  const hidden = item?.viewPassword === false; // hidden by an organization policy: left empty, the saved one is kept
  const pass = h('input', { type: 'password', value: hidden ? '' : item?.password || '', placeholder: hidden ? 'Hidden by your organization' : null });
  const totp = h('input', { value: item?.totp || '', placeholder: 'Secret or otpauth:// URI' });
  const uris = h('textarea', { rows: 2, value: (item ? item.uris : host ? [new URL(tab.url).origin] : []).join('\n'), placeholder: 'One URL per line' });
  const notes = h('textarea', { rows: 3, value: item?.notes || '' });
  const target = !item && unlocked().length > 1 && h('select', {}, unlocked().map((a) => h('option', { value: a.id }, a.label)));
  const readOnly = item?.raw.edit === false;
  const btn = h('button', { className: 'primary', disabled: readOnly }, readOnly ? 'Read-only' : 'Save');
  const err = h('p', { className: 'err' });
  // second click confirms; the item goes to the server's trash
  const del = h('button', {
    type: 'button', className: 'danger', title: 'Move to the trash (restore it from the Bitwarden web vault)',
    onclick: () => (del.textContent === 'Sure?' ? run(del, err, () => deleteItem(item)) : (del.textContent = 'Sure?')),
  }, 'Delete');
  const form = h('form', {
    onsubmit: (e) => {
      e.preventDefault();
      if (readOnly) return;
      run(btn, err, async () => {
        const secret = totp.value.trim();
        if (secret && secret !== item?.totp?.trim()) await bw.totp(secret); // reject a bad new secret; one we can't read (Steam) stays editable
        const a = acct(item?.a || (target ? target.value : unlocked()[0].id));
        if (!await saveItem(a, item, {
          name: name.value.trim(), username: user.value, password: hidden && !pass.value ? item.password : pass.value, totp: secret, notes: notes.value,
          uris: uris.value.split('\n').map((u) => u.trim()).filter(Boolean),
        })) throw new Error('Vault locked or removed before the save finished');
        vaultView();
      });
    },
  },
    target && field('Vault', target),
    field('Name', name), field('Username', user),
    field('Password', h('div', { className: 'inline' }, pass,
      h('button', { type: 'button', onclick: () => (pass.type = pass.type === 'password' ? 'text' : 'password') }, 'Show'),
      h('button', { type: 'button', onclick: () => ((pass.value = genPassword()), (pass.type = 'text')) }, 'Gen'))),
    field('TOTP', totp), field('URLs', uris),
    item && siteOrigin() && !item.uris.includes(siteOrigin()) && h('div', { className: 'inline' },
      h('button', { type: 'button', title: `Add ${siteOrigin()} to the URLs`, onclick: (e) => {
        const list = uris.value.split('\n').map((u) => u.trim()).filter(Boolean);
        if (!list.includes(siteOrigin())) uris.value = [...list, siteOrigin()].join('\n');
        e.target.disabled = true;
      } }, `Add ${host}`)),
    field('Notes', notes),
    h('div', { className: 'inline' }, btn, h('button', { type: 'button', onclick: vaultView }, 'Cancel'), item && !readOnly && del), err);
  render(title(item ? 'Edit login' : 'Add login'), item && accounts.length > 1 && h('p', { className: 'muted' }, vaultTag(item.a)), form);
  name.focus();
}

const CANCEL = { error: { name: 'NotAllowedError', message: 'Cancelled' } };
const TIMEOUT = { error: { name: 'NotAllowedError', message: 'Timed out' } };
let pkTimer, pkBusy = false;

function closeSave() {
  const active = !!sv;
  saveCancelled = true;
  sv = null;
  if (saveTimer) clearTimeout(saveTimer), saveTimer = null;
  render();
  if (active) {
    session.remove(`save:${modeKey}`);
    window.close();
  } else if (mode === 'save') window.close();
}

// A lock/removal in another popup revokes this window's in-memory keys and any hand-off UI.
chrome.storage.onChanged.addListener((changes, area) => {
  if (area !== 'session') return;
  const has = (key) => Object.prototype.hasOwnProperty.call(changes, key);
  if (mode === 'save' && has(`save:${modeKey}`) && changes[`save:${modeKey}`].newValue === undefined) {
    if (!saveSent) return closeSave();
    saveDropped = true;
  }
  if (mode === 'pk' && has(`pk:${modeKey}`) && changes[`pk:${modeKey}`].newValue === undefined) return answer(CANCEL);
  let other = false; // another window changed a list
  for (const [k, v] of Object.entries(changes)) { // or logged in again with a new key
    const id = k.endsWith(':key') && k.slice(0, -4), key = id && keys[id] && keyBytes(v.newValue);
    if (key && bw.b64(key) !== bw.b64(keys[id])) (keys[id] = key, delete lists[id], other = true);
  }
  for (const [k, v] of Object.entries(changes)) {
    const id = k.endsWith(':list') && k.slice(0, -5);
    if (!id || !keys[id] || !v.newValue || v.newValue === JSON.stringify(lists[id])) continue;
    try { const list = JSON.parse(v.newValue); if (validList(list)) (lists[id] = list, other = true); } catch {}
  }
  if (other) refreshView();
  const removed = [...new Set(Object.entries(changes).filter(([k, v]) => /:key$/.test(k) && v.newValue === undefined)
    .map(([k]) => k.slice(0, k.lastIndexOf(':'))))];
  if (!removed.length) return;
  for (const id of removed) { delete keys[id]; delete lists[id]; }
  merge();
  if (pk) answer(CANCEL);
  else if (mode === 'save') closeSave();
  else if (st && accounts.length) unlocked().length ? vaultView() : unlockView();
});

// Firefox before 153 rejects a documentId option, even an undefined one; bridge.js runs only in the top frame.
const tell = ({ id, tabId, documentId }, res) =>
  chrome.tabs.sendMessage(tabId, { bwliteRes: id, ...res }, documentId ? { documentId } : { frameId: 0 }).catch(() => {});

// Sends the page its answer, once, and closes the window.
async function answer(res) {
  if (!pk) return;
  const request = pk, { id, tabId } = pk;
  pk = null;
  clearTimeout(pkTimer);
  // Cancel and timeout go out before any await: on pagehide (window closed) the document is gone after the first one.
  if (!res.error) {
    const handoff = await session.get(`pk:${modeKey}`).catch(() => ({}));
    if (handoff[`pk:${modeKey}`]?.id !== id) return window.close();
    // the page's own passkey UI needs its window focused
    if (res.fallback) {
      const t = await chrome.tabs.get(tabId).catch(() => null);
      if (t) await chrome.windows.update(t.windowId, { focused: true }).catch(() => {});
    }
  }
  tell(request, res);
  session.remove(`pk:${modeKey}`);
  window.close();
}

// Chrome sizes the window before the page renders; shrink or grow it to what the passkey view shows.
async function fitWindow() {
  try {
    const w = await chrome.windows.getCurrent();
    await chrome.windows.update(w.id, { height: Math.min(outerHeight - innerHeight + document.body.offsetHeight, 620) });
  } catch {}
}

// The ways out of a passkey window, also while the vaults are locked.
const elsewhere = () => h('div', { className: 'inline' },
  h('button', { type: 'button', onclick: () => answer({ fallback: true }) }, 'Use device or security key'),
  h('button', { type: 'button', onclick: () => answer(CANCEL) }, 'Cancel'));

// ponytail: user verification is the unlocked vault plus this click, and the master password for a re-prompt login.
function passkeyView() {
  const { kind, rpId, origin, options: o } = pk;
  const err = h('p', { id: 'status', className: 'err' });
  const multi = unlocked().length > 1;
  const pkRow = (text, sub, btn) => h('div', { className: 'row' },
    h('div', { className: 'info' }, h('b', { title: text }, text), sub && h('small', {}, sub)), h('div', { className: 'actions' }, btn));
  // one answer per request: while it is made nothing else here can be clicked
  const action = (text, primary, fn, value) => {
    const b = h('button', { type: 'button', value, className: primary ? 'primary' : '', onclick: () => {
      const all = [...app.querySelectorAll('button')];
      for (const x of all) x.disabled = true;
      pkBusy = true;
      return run(b, err, fn).finally(() => { pkBusy = false; for (const x of all) x.disabled = false; });
    } }, text);
    return b;
  };
  const authorized = async (a) => {
    const id = typeof a === 'string' ? a : a?.id || a?.a;
    const current = await session.get(`${id}:key`);
    return !!id && !!keys[id] && current[`${id}:key`] === bw.b64(keys[id]);
  };
  const ids = (list) => new Set((Array.isArray(list) ? list : [])
    .filter((c) => c && typeof c.id === 'string' && (c.type ?? 'public-key') === 'public-key').map((c) => c.id));
  const mine = vault.flatMap((i) => (i.passkeys || []).filter((p) => typeof p.rpId === 'string' && p.rpId.toLowerCase() === rpId).map((p) => {
    try { return { i, p, id: bw.b64u(bw.credIdBytes(p.credentialId)) }; } catch { return null; }
  }).filter(Boolean));
  const show = (heading, text, rows, extra = '') =>
    (render(title(heading), h('p', { className: 'muted' }, text, ' ',
      locked().length && h('button', { className: 'link', onclick: unlockView }, `${locked().length} locked`)),
    h('div', { id: 'passkeys', className: 'list' }, rows), extra, elsewhere(), err), fitWindow());

  if (kind === 'get') {
    const allow = ids(o.allowCredentials);
    // a non-empty allow list stays a restriction even when all its entries are of an unknown type
    const rows = mine.filter((m) => !o.allowCredentials?.length || allow.has(m.id)).map(({ i, p, id }) =>
      pkRow(p.userName || i.username || '(no username)', `${i.name}${multi ? ` · ${acct(i.a)?.label}` : ''}`,
        action('Use', true, async () => (i.reprompt ? repromptView(i, async (now) => {
          const current = now.passkeys?.find((x) => x.credentialId === p.credentialId);
          if (!current) throw new Error('This passkey was changed or deleted meanwhile');
          return sign(now, current);
        }) : sign(i, p)), id)));
    async function sign(i, p) {
      const result = await bw.passkeyGet(p, o, origin);
      if (!await authorized(i.a)) return answer(CANCEL);
      await markUsed(i);
      answer({ result });
    }
    return show('Sign in with passkey', rows.length ? `Passkeys for ${rpId}:` : `No passkey for ${rpId} in Warden.`, rows);
  }

  const exclude = ids(o.excludeCredentials);
  // no auto-answer: the user may still want to add a security key next to it
  if (mine.some((m) => exclude.has(m.id))) return show('Save passkey', 'This site\'s passkey is already in Warden.', []);
  const save = async (a, item) => {
    if (!a || !await authorized(a)) return answer(CANCEL);
    if (item?.passkeys) throw new Error('This login has a passkey by now; save this one as a new login'); // saved from another window
    const { passkey, result } = await bw.passkeyCreate(o, origin, rpId);
    if (!await authorized(a)) return answer(CANCEL);
    const v = item ? { ...item, passkey }
      : { name: o.rp.name || rpId, username: o.user.name || '', password: '', totp: '', notes: '', uris: [origin], passkey };
    if (!pk) return; // timed out or cancelled meanwhile: never store a passkey the site won't receive
    if (!await saveItem(a, item, v)) return answer(CANCEL);
    if (!await authorized(a)) return answer(CANCEL);
    answer({ result });
  };
  // existing logins for the site that have no passkey yet
  const rows = vault.filter((i) => bw.matches(i, pageUrl, equiv.get(i.a)) && !i.passkeys && i.edit !== false).map((i) =>
    pkRow(i.username || '(no username)', `${i.name}${multi ? ` · ${acct(i.a)?.label}` : ''}`,
      action('Save here', false, async () => save(acct(i.a), await loadItem(i)), `${i.a}:${i.id}`)));
  const target = multi && h('select', { id: 'target' }, unlocked().map((a) => h('option', { value: a.id }, a.label)));
  const create = h('div', { className: 'inline' }, target,
    action('Save as new login', true, () => save(target ? acct(target.value) : unlocked()[0])));
  show('Save passkey', `Save a passkey for ${o.user.name || 'this account'} on ${rpId}${rows.length ? ', in a new login or an existing one:' : '?'}`, rows, create);
}

// The "save this login?" bar. sv: { kind: 'add' | 'update', username, password, origin, a?, id? } from background.js.
function saveView() {
  if (mode !== 'save' || !sv) return closeSave();
  const { kind, username, password, origin } = sv;
  const offer = sv;
  let expires = sv.expires;
  const err = h('p', { className: 'err' });
  const close = closeSave;
  const live = () => sv === offer && !saveCancelled;
  const valid = () => live() && !saveDropped && expires > Date.now();
  // Asks the server first: another window's save may not have reached the list. The other vaults' lists are only as new as their
  // last sync, so a match there asks instead of dropping the login; they are read from the session because one may have been
  // unlocked after this window opened.
  let anyway; // the vault that was asked about
  const isSaved = async (a) => {
    let timer;
    await Promise.race([syncAccount(a), new Promise((_, no) => { timer = setTimeout(() => no(new Error(`${a.label}: the server does not answer. Nothing was saved; try again`)), 20e3); })])
      .finally(() => clearTimeout(timer));
    const lists = await session.get(accounts.map((x) => `${x.id}:list`));
    const has = ({ id }) => JSON.parse(lists[`${id}:list`] || '[]').some((i) => i.password === password
      && (i.username || '').toLowerCase() === (username || '').toLowerCase() && bw.matches(i, `${origin}/`, equiv.get(id)));
    if (has(a)) return true;
    const other = anyway !== a.id && accounts.find(has);
    if (other) {
      anyway = a.id;
      throw new Error(`Already saved in ${other.label}. Save again to add it to ${a.label} too`);
    }
    return false;
  };
  const target = kind === 'add' && unlocked().length > 1 && h('select', {}, unlocked().map((a) => h('option', { value: a.id }, a.label)));
  // the logins an update can mean: the same username may be saved for several apps of one site
  const choices = (kind === 'update' && sv.choices || []).filter((c) => keys[c.a]);
  const site = (uri) => uri.replace(/^https?:\/\//i, '').replace(/\/$/, '');
  const label = (c) => [c.name || '(no name)', new Set(choices.map((x) => x.username)).size > 1 && (c.username || '(no username)'), [...new Set(c.uris.map(site))].join(', '), accounts.length > 1 && acct(c.a)?.label].filter(Boolean).join(' · ');
  const which = choices.length > 1 && h('select', {}, choices.map((c, n) => h('option', { value: n }, label(c))));
  const save = h('button', {
    className: 'primary',
    onclick: () => run(save, err, async () => {
      if (!valid()) return close();
      clearTimeout(saveTimer); // pressed in time, so it no longer runs out
      try { await send(); } catch (e) {
        if (live()) expires = Date.now() + 60e3, saveTimer = setTimeout(close, 60e3); // time to read it and try again
        throw e;
      } finally { saveSent = false; }
    }),
  }, kind === 'add' ? 'Save' : 'Update');
  const send = async () => {
    const choice = choices[which ? which.value : 0];
    if (kind === 'update' && !choice) return close();
    const a = acct(choice?.a || (target ? target.value : unlocked()[0].id));
    if (!a || !keys[a.id]) return close();
    const item = choice ? await loadItem(choice) : null;
    if (!live()) return close();
    if (item?.password === password) return close(); // saved elsewhere meanwhile
    if (item && (item.username !== choice.username || item.rev !== choice.rev)) throw new Error('This login changed meanwhile; update it by hand');
    // one at a time, so that the second of two tabs offering a login sees it saved
    await withLock('bwlite:offer', async () => !(!item && await isSaved(a)) && saveItem(a, item, item ? { ...item, password }
      : { name: new URL(origin).hostname, username, password, totp: '', notes: '', uris: [origin] }, async () => live(), () => { saveSent = true; }));
    close();
  };
  const never = kind === 'add' && h('button', {
    title: `Never offer to save logins for ${new URL(origin).hostname}`,
    onclick: async () => {
      if (!valid()) return close();
      const { neverSave = [] } = await local.get('neverSave');
      const hostname = new URL(origin).hostname;
      await local.set({ neverSave: [...new Set((Array.isArray(neverSave) ? neverSave : []).concat(hostname))] });
      close();
    },
  }, 'Never');
  render(
    h('div', { className: 'bar' }, h('span', { className: 'brand' }, brandMark(), 'Warden')),
    h('p', {}, kind === 'add' ? `Save the login${username ? ` for ${username}` : ''}?` : `Update the password for ${new Set(choices.map((c) => c.username)).size > 1 ? 'which login' : (choices.length ? choices[0].username : username) || 'this login'}?`),
    choices.length === 1 && h('p', { className: 'muted' }, label(choices[0])), which && field('Login', which),
    h('div', { className: 'inline' }, target, save, never, h('button', { onclick: close }, 'Not now')), err);
}

document.addEventListener('keydown', (e) => {
  if ((e.ctrlKey || e.metaKey) && e.key === 's') {
    e.preventDefault();
    document.getElementById('sync')?.click();
  }
});

// If Warden can't open (an error, or something that never finishes), it says so and offers to restart itself, instead of
// a blank or frozen window.
function rescue(reason) {
  if (mode === 'save') return closeSave();
  delete document.documentElement.dataset.handoff; delete document.documentElement.dataset.hellowait;
  render(h('div', { className: 'lockintro' },
    h('h2', {}, 'Warden hit a snag'),
    h('p', { className: 'muted' }, reason || 'Something stopped Warden from opening.'),
    h('button', { type: 'button', className: 'primary wide', onclick: () => chrome.runtime.sendMessage({ wardenReload: true }).catch(() => chrome.runtime.reload()) }, 'Restart Warden'),
    h('p', { className: 'muted' }, 'Your vaults are safe: restarting only reloads the extension.')));
}
let started = false;
const emptyPopup = () => (app.childElementCount ?? app.children?.length ?? 1) === 0;
setTimeout(() => { if (!started && emptyPopup()) rescue('Warden took too long to open.'); }, 8000);
globalThis.addEventListener?.('unhandledrejection', (e) => { if (emptyPopup()) rescue(e.reason?.message || String(e.reason)); });
globalThis.addEventListener?.('error', (e) => { if (emptyPopup()) rescue(e.message); });
start().catch((e) => rescue(e?.message || String(e))).finally(() => { started = true; });
