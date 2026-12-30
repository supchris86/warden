// Automatic backups, as in Warden for Android: a password-protected export on a schedule (daily or weekly), saved to
// your Downloads folder (in "Warden backups") or a WebDAV server (Nextcloud, ownCloud, Synology, a NAS). The newest 10
// are kept. The backup password is separate from the master password; Warden keeps only the key made from it, wrapped
// with the vault key, so backups are made only while the vault is open. Runs in the tab and the background.
import * as bw from './bw.js';
import * as V from './vault.js';
import { exportJson, protectedKey, protectedWith } from './data.js';

const local = globalThis.chrome?.storage?.local;
const KEEP = 10, PREFIX = 'Warden backup';
const td = new TextDecoder();

export async function config(a) {
  const k = `${a.id}:backup`, { [k]: c } = await local.get(k);
  return { schedule: 'off', dest: 'downloads', ...(c || {}) };
}
export const saveConfig = async (a, patch) => local.set({ [`${a.id}:backup`]: { ...(await config(a)), ...patch } });
/** Remembers the key made from the backup password (never the password). */
export async function setPassword(a, userKey, password) {
  if (password.length < 8) throw new Error('Use at least 8 characters for the backup password');
  const salt = bw.b64(crypto.getRandomValues(new Uint8Array(16)));
  const key = await protectedKey(password, salt);
  await saveConfig(a, { salt, key: await bw.encrypt(bw.b64(key), userKey) });
}
export async function setWebDav(a, userKey, url, user, password) {
  await saveConfig(a, { webdav: { url: normalise(url), user, password: await bw.encrypt(password, userKey) } });
}

// --- WebDAV -------------------------------------------------------------------------------------------------------------

export function normalise(url) {
  const u = /:\/\//.test(url.trim()) ? url.trim() : `https://${url.trim()}`;
  const i = u.indexOf('/', u.indexOf('://') + 3);
  if (i < 0) return `${u}/`;
  const path = u.slice(i).split('/').map((s) => (s.includes('%') ? s : encodeURIComponent(s))).join('/');
  return `${u.slice(0, i)}${path.replace(/\/+$/, '')}/`;
}
async function dav(d, method, url, body, headers = {}) {
  let r;
  try { r = await fetch(url, { method, body, headers: { Authorization: `Basic ${btoa(unescape(encodeURIComponent(`${d.user}:${d.pass}`)))}`, ...headers }, cache: 'no-store' }); }
  catch (e) { throw new Error(`Couldn't reach ${new URL(url).host}: ${e.message}`); }
  return { code: r.status, text: await r.text() };
}
const check = (code, what) => {
  if (code >= 200 && code < 300) return;
  if (code === 401 || code === 403) throw new Error('The WebDAV server didn\'t accept that user name and password');
  if (code === 404 || code === 409) throw new Error('The WebDAV folder\'s parent doesn\'t exist. Check the address.');
  if (code === 507) throw new Error('The WebDAV storage is full');
  throw new Error(`${what} didn't work (the server answered ${code})`);
};
const PROPFIND = '<?xml version="1.0"?><d:propfind xmlns:d="DAV:"><d:prop><d:displayname/></d:prop></d:propfind>';
async function toWebDav(d, name, data) {
  const folder = d.url;
  const p = await dav(d, 'PROPFIND', folder, '', { Depth: '0', 'Content-Type': 'application/xml' });
  if (p.code === 404) check((await dav(d, 'MKCOL', folder)).code, 'Making the backups folder'); else check(p.code, 'Opening the backups folder');
  check((await dav(d, 'PUT', folder + encodeURIComponent(name), data, { 'Content-Type': 'application/json' })).code, 'Uploading the backup');
  const list = await dav(d, 'PROPFIND', folder, PROPFIND, { Depth: '1', 'Content-Type': 'application/xml' });
  check(list.code, 'Listing the backups folder');
  const names = [...new Set([...list.text.matchAll(/<(?:[a-zA-Z0-9]+:)?href>([^<]+)<\/(?:[a-zA-Z0-9]+:)?href>/g)]
    .map((m) => decodeURIComponent(m[1].trim().replace(/\/+$/, '').split('/').pop())).filter((n) => n.startsWith(PREFIX)))].sort();
  for (const old of names.slice(0, Math.max(0, names.length - KEEP))) await dav(d, 'DELETE', folder + encodeURIComponent(old)).catch(() => {});
}

// --- Downloads ------------------------------------------------------------------------------------------------------------

async function toDownloads(a, name, data) {
  const url = `data:application/json;base64,${bw.b64(new TextEncoder().encode(data))}`;
  const id = await chrome.downloads.download({ url, filename: `Warden backups/${name}`, conflictAction: 'uniquify', saveAs: false });
  const c = await config(a);
  const files = [...(c.files || []), id];
  for (const old of files.slice(0, Math.max(0, files.length - KEEP))) await chrome.downloads.removeFile(old).catch(() => {}).then(() => chrome.downloads.erase({ id: old }).catch(() => {}));
  await saveConfig(a, { files: files.slice(-KEEP) });
}

// --- running ------------------------------------------------------------------------------------------------------------------

const stamp = (d = new Date()) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')} ${String(d.getHours()).padStart(2, '0')}${String(d.getMinutes()).padStart(2, '0')}`;
/** Makes a backup now. Throws with a message to show when it can't. */
export async function run(a, userKey) {
  const c = await config(a);
  try {
    if (!c.key || !c.salt) throw new Error('Set a backup password first');
    const saved = await V.savedSync(a);
    if (!saved) throw new Error('Sync the vault first');
    const model = await V.openSync(saved, userKey, a.id);
    const key = bw.unb64(td.decode(await bw.decrypt(c.key, userKey)));
    const data = await protectedWith(exportJson(model), key, c.salt);
    const name = `${PREFIX} ${(a.label || a.email).replace(/[^\w@. -]/g, '')} ${stamp()}.json`;
    if (c.dest === 'webdav') {
      if (!c.webdav?.url) throw new Error('Set up the WebDAV folder first');
      await toWebDav({ url: c.webdav.url, user: c.webdav.user, pass: td.decode(await bw.decrypt(c.webdav.password, userKey)) }, name, data);
    } else await toDownloads(a, name, data);
    await saveConfig(a, { last: Date.now(), error: null });
    return name;
  } catch (e) {
    await saveConfig(a, { error: e.message });
    throw e;
  }
}
/** Runs the backup when it's due (daily or weekly). */
export async function maybeRun(a, userKey) {
  const c = await config(a);
  if (c.schedule === 'off' || !c.key) return null;
  const every = (c.schedule === 'weekly' ? 7 : 1) * 86400e3 - 3600e3;
  if (Date.now() - (c.last || 0) < every) return null;
  return run(a, userKey);
}
