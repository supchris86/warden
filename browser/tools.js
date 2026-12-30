// Warden's tools, ported from the Android app: the generator (passwords, memorable passwords, PINs, usernames, email
// aliases), password health and Watchtower, templates, Markdown notes, the fingerprint phrase. No vault access here.
import * as bw from './bw.js';
import { hostOf, IDENTITY_FIELDS } from './vault.js';

const te = new TextEncoder();

// --- randomness ------------------------------------------------------------------------------------------------------

/** A uniform random integer below n (rejection sampling, no modulo bias). */
export function rand(n) {
  const max = Math.floor(0x100000000 / n) * n, b = new Uint32Array(1);
  do crypto.getRandomValues(b); while (b[0] >= max);
  return b[0] % n;
}
const pick = (s) => s[rand(s.length)];

// --- words (the EFF large wordlist, as the Android app uses) ------------------------------------------------------------

let wordsP;
export const words = () => (wordsP ??= fetch(chrome.runtime.getURL('data/eff_large_wordlist.txt')).then((r) => r.text()).then((t) => t.split('\n').map((w) => w.trim()).filter(Boolean)));

// --- generator -------------------------------------------------------------------------------------------------------

const UPPER = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ', LOWER = 'abcdefghijklmnopqrstuvwxyz', DIGITS = '0123456789', SYMBOLS = '!@#$%^&*-_=+?', AMBIGUOUS = 'Il1O0o';
export const PASSWORD_DEFAULTS = { length: 20, upper: true, lower: true, digits: true, symbols: true, avoidAmbiguous: true, minDigits: 1, minSymbols: 1 };
export function password(o = PASSWORD_DEFAULTS) {
  const set = (s) => (o.avoidAmbiguous ? [...s].filter((c) => !AMBIGUOUS.includes(c)).join('') : s);
  let groups = [o.upper && set(UPPER), o.lower && set(LOWER), o.digits && set(DIGITS), o.symbols && SYMBOLS].filter(Boolean);
  if (!groups.length) groups = [set(LOWER)];
  const all = groups.join(''), length = Math.min(128, Math.max(5, o.length | 0));
  const chars = groups.map(pick);
  if (o.digits) for (let i = 1; i < (o.minDigits || 1); i++) chars.push(pick(set(DIGITS)));
  if (o.symbols) for (let i = 1; i < (o.minSymbols || 1); i++) chars.push(pick(SYMBOLS));
  while (chars.length < length) chars.push(pick(all));
  for (let i = chars.length - 1; i > 0; i--) { const j = rand(i + 1); [chars[i], chars[j]] = [chars[j], chars[i]]; }
  return chars.slice(0, length).join('');
}
export function passwordBits(o) {
  let size = (o.upper ? (o.avoidAmbiguous ? 24 : 26) : 0) + (o.lower ? (o.avoidAmbiguous ? 24 : 26) : 0) + (o.digits ? (o.avoidAmbiguous ? 8 : 10) : 0) + (o.symbols ? SYMBOLS.length : 0);
  return o.length * Math.log2(size || 24);
}
export const PHRASE_DEFAULTS = { words: 5, separator: '-', capitalize: true, includeNumber: true };
export async function passphrase(o = PHRASE_DEFAULTS) {
  const list = await words(), n = Math.min(20, Math.max(3, o.words | 0));
  const chosen = Array.from({ length: n }, () => list[rand(list.length)]).map((w) => (o.capitalize ? w[0].toUpperCase() + w.slice(1) : w));
  if (o.includeNumber) { const i = rand(n); chosen[i] += rand(10); }
  return chosen.join(o.separator ?? '-');
}
export const passphraseBits = (o) => o.words * Math.log2(7776);
/** A PIN; ones anyone would try first (all one digit, a straight run up or down) are skipped. */
export function pin(length = 6) {
  const n = Math.min(12, Math.max(4, length | 0));
  for (;;) { const p = Array.from({ length: n }, () => DIGITS[rand(10)]).join(''); if (!isObviousPin(p)) return p; }
}
export function isObviousPin(p) {
  if (new Set(p).size === 1) return true;
  const steps = new Set([...p].slice(1).map((c, i) => (Number(c) - Number(p[i]) + 10) % 10));
  return steps.size === 1 && (steps.has(1) || steps.has(9));
}
export const pinBits = (n) => n * Math.log2(10);
export const strengthLabel = (bits) => (bits >= 100 ? 'Very strong' : bits >= 75 ? 'Strong' : bits >= 50 ? 'Fair' : 'Weak');

// Usernames
const tag = (n = 8) => Array.from({ length: n }, () => pick('abcdefghijklmnopqrstuvwxyz0123456789')).join('');
export async function usernameWord(capitalize = false, number = true) {
  const list = await words();
  let w = list[rand(list.length)];
  if (capitalize) w = w[0].toUpperCase() + w.slice(1);
  return number ? w + (1000 + rand(9000)) : w;
}
/** you+site@example.com */
export function plusAddress(email, website) {
  const at = email.indexOf('@');
  if (at <= 0) return email;
  const t = (website && hostOf(website).split('.')[0].toLowerCase().replace(/[^a-z0-9]/g, '').slice(0, 16)) || tag();
  return `${email.slice(0, at)}+${t}${email.slice(at)}`;
}
export const catchAll = (domain) => `${tag()}@${domain.trim().replace(/^@/, '')}`;

// Email aliases: the same services and requests as Bitwarden's generator. The API key goes only to that service.
export const ALIAS_SERVICES = {
  simplelogin: { label: 'SimpleLogin', keyLabel: 'API key', server: 'https://app.simplelogin.io', help: 'SimpleLogin: Settings → API Keys' },
  addy: { label: 'addy.io', keyLabel: 'API token', needsDomain: true, server: 'https://app.addy.io', help: 'addy.io: Settings → API → Create new token' },
  relay: { label: 'Firefox Relay', keyLabel: 'API key', help: 'relay.firefox.com: Settings → API key' },
  duck: { label: 'DuckDuckGo', keyLabel: 'Token', help: 'DuckDuckGo Email Protection: the token from duckduckgo.com/email' },
  fastmail: { label: 'Fastmail', keyLabel: 'API token', help: 'Fastmail: Settings → Privacy & Security → API tokens, with Masked Email access' },
  forwardemail: { label: 'Forward Email', keyLabel: 'API key', needsDomain: true, help: 'Forward Email: My Account → Security → API token' },
};
async function call(url, init, label) {
  let r;
  try { r = await fetch(url, { ...init, headers: { Accept: 'application/json', ...init.headers } }); } catch (e) { throw new Error(`Couldn't reach ${label}: ${e.message}`); }
  const text = await r.text();
  if (r.status === 401 || r.status === 403) throw new Error(`${label} didn't accept the key`);
  if (!r.ok) { let m = ''; try { const j = JSON.parse(text); m = j.error || j.message || j.detail || ''; } catch {} throw new Error(`${label} answered ${r.status}${m ? `: ${m}` : ''}`); }
  try { return JSON.parse(text); } catch { throw new Error(`${label} sent an answer Warden doesn't understand`); }
}
export async function emailAlias(s, website) {
  const svc = ALIAS_SERVICES[s.service];
  if (!svc) throw new Error('Pick an alias service');
  const key = (s.apiKey || '').trim(), domain = (s.domain || '').trim();
  if (!key) throw new Error(`Enter your ${svc.label} ${svc.keyLabel}`);
  if (svc.needsDomain && !domain) throw new Error('Enter the domain for your aliases');
  const note = `Generated by Warden.${website ? ` Website: ${website}` : ''}`;
  const server = ((s.server || '').trim() || svc.server || '').replace(/\/+$/, '');
  const json = (o) => ({ method: 'POST', body: JSON.stringify(o), headers: { 'Content-Type': 'application/json' } });
  let j;
  switch (s.service) {
    case 'simplelogin':
      j = await call(`${server}/api/alias/random/new${website ? `?hostname=${encodeURIComponent(website)}` : ''}`, { ...json({ note }), headers: { 'Content-Type': 'application/json', Authentication: key } }, svc.label);
      if (j.alias) return j.alias; break;
    case 'addy':
      j = await call(`${server}/api/v1/aliases`, { ...json({ domain, description: note }), headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${key}`, 'X-Requested-With': 'XMLHttpRequest' } }, svc.label);
      if (j.data?.email) return j.data.email; break;
    case 'relay':
      j = await call('https://relay.firefox.com/api/v1/relayaddresses/', { ...json({ enabled: true, generated_for: website || '', description: note }), headers: { 'Content-Type': 'application/json', Authorization: `Token ${key}` } }, svc.label);
      if (j.full_address) return j.full_address; break;
    case 'duck':
      j = await call('https://quack.duckduckgo.com/api/email/addresses', { method: 'POST', headers: { Authorization: `Bearer ${key}` } }, svc.label);
      if (j.address) return `${j.address}@duck.com`; break;
    case 'forwardemail':
      j = await call(`https://api.forwardemail.net/v1/domains/${encodeURIComponent(domain)}/aliases`, { ...json({ labels: '', description: note }), headers: { 'Content-Type': 'application/json', Authorization: `Basic ${btoa(`${key}:`)}` } }, svc.label);
      if (j.name) return `${j.name}@${j.domain?.name || domain}`; break;
    case 'fastmail': {
      const cap = 'https://www.fastmail.com/dev/maskedemail', auth = { Authorization: `Bearer ${key}` };
      const session = await call('https://api.fastmail.com/jmap/session', { headers: auth }, svc.label);
      const account = session.primaryAccounts?.[cap];
      if (!account) throw new Error('This Fastmail token can\'t make masked emails. Give it Masked Email access.');
      j = await call(session.apiUrl || 'https://api.fastmail.com/jmap/api/', { ...json({ using: ['urn:ietf:params:jmap:core', cap],
        methodCalls: [['MaskedEmail/set', { accountId: account, create: { warden: { state: 'enabled', description: note, forDomain: website || '', emailPrefix: '' } } }, '0']] }),
        headers: { 'Content-Type': 'application/json', ...auth } }, svc.label);
      const res = j.methodResponses?.[0]?.[1];
      if (res?.created?.warden?.email) return res.created.warden.email;
      throw new Error(`Fastmail didn't make the masked email${res?.notCreated?.warden?.description ? `: ${res.notCreated.warden.description}` : ''}`);
    }
  }
  throw new Error(`${svc.label} didn't send an address`);
}

// --- password health and Watchtower ------------------------------------------------------------------------------------

const COMMON = ['password', '123456', 'qwerty', 'letmein', 'welcome', 'admin', 'iloveyou', 'abc123', '111111', 'monkey', 'dragon'];
export function isWeak(p) {
  const lo = /[a-z]/.test(p), up = /[A-Z]/.test(p), di = /\d/.test(p), sy = /[^A-Za-z0-9]/.test(p);
  const kinds = [lo, up, di, sy].filter(Boolean).length;
  const pool = (lo ? 26 : 0) + (up ? 26 : 0) + (di ? 10 : 0) + (sy ? 32 : 0);
  const bits = Math.min(new Set(p).size, p.length) * Math.log2(Math.max(pool, 2));
  const common = COMMON.some((c) => p.toLowerCase().includes(c));
  return p.length < 8 || bits < 50 || (common && p.length < 14) || (kinds <= 1 && p.length < 16);
}
const sha1hex = async (s) => [...new Uint8Array(await crypto.subtle.digest('SHA-1', te.encode(s)))].map((b) => b.toString(16).padStart(2, '0')).join('').toUpperCase();
const liveLogins = (items) => items.filter((i) => i.type === 1 && !i.deleted && !i.problems && i.login?.password);
/** How often each login's password is in Have I Been Pwned (only 5 characters of each SHA-1 hash leave the computer). */
export async function exposed(items, progress = () => {}) {
  const byHash = new Map();
  for (const i of liveLogins(items)) { const h = await sha1hex(i.login.password); byHash.set(h, [...(byHash.get(h) || []), i]); }
  const out = {};
  let done = 0;
  for (const [hash, group] of byHash) {
    const r = await fetch(`https://api.pwnedpasswords.com/range/${hash.slice(0, 5)}`, { headers: { 'Add-Padding': 'true' }, cache: 'no-store' }).catch(() => null);
    if (r?.ok) {
      const line = (await r.text()).split('\n').find((l) => l.toUpperCase().startsWith(hash.slice(5)));
      const n = line ? parseInt(line.split(':')[1], 10) || 0 : 0;
      if (n > 0) for (const i of group) out[`${i.a}:${i.id}`] = n;
    }
    progress(++done, byHash.size);
  }
  return out;
}
/** How many breaches one password is in (k-anonymity: 5 characters of its SHA-1 hash leave the computer); 0 offline. */
export async function pwnedCount(password, base = 'https://api.pwnedpasswords.com') {
  const hash = await sha1hex(password);
  const r = await fetch(`${base}/range/${hash.slice(0, 5)}`, { headers: { 'Add-Padding': 'true' }, cache: 'no-store', signal: AbortSignal.timeout(10e3) }).catch(() => null);
  if (!r?.ok) return 0;
  const line = (await r.text()).split('\n').find((l) => l.toUpperCase().startsWith(hash.slice(5)));
  return line ? parseInt(line.split(':')[1], 10) || 0 : 0;
}
export function isInsecure(uri) {
  if (!/^http:\/\//i.test(uri.trim())) return false;
  let host;
  try { host = new URL(uri.trim()).hostname.toLowerCase(); } catch { return false; }
  return !(host === 'localhost' || /\.(local|lan|home\.arpa|ts\.net)$/.test(host) || /^(10|127|100)\./.test(host) || host.startsWith('192.168.')
    || /^172\.(1[6-9]|2\d|3[01])\./.test(host) || !host.includes('.'));
}
export function onList(host, sites) {
  let h = host.toLowerCase().replace(/^www\./, '');
  for (;;) {
    if (sites.has(h)) return true;
    const dot = h.indexOf('.');
    if (dot < 0 || h.indexOf('.', dot + 1) < 0) return false;
    h = h.slice(dot + 1);
  }
}
export function expiry(card, now = new Date()) {
  const m = parseInt(card.card?.expMonth, 10);
  let y = parseInt(card.card?.expYear, 10);
  if (!m || !y) return null;
  if (y < 100) y += 2000;
  const months = (y - now.getFullYear()) * 12 + (m - (now.getMonth() + 1));
  return months < 0 ? 'Expired' : months <= 2 ? `Expires ${String(m).padStart(2, '0')}/${y}` : null;
}
const firstHost = (i) => (i.login?.uris || []).map((u) => hostOf(u.uri)).find(Boolean) || '';
/** The newest breach of a login's site that came out after its password was last changed. */
export function compromisedBy(i, breaches) {
  const host = firstHost(i);
  if (!host) return null;
  const changed = Date.parse(i.login?.passwordRevisionDate || i.created || i.rev || '');
  if (!changed) return null;
  return breaches.filter((b) => b.domain && onList(host, new Set([b.domain])) && b.added > changed).sort((x, y) => y.added - x.added)[0] || null;
}
const k = (i) => `${i.a}:${i.id}`;
export function report(items, { exposed: ex = {}, twoFactor = new Set(), breaches = [], passkeys = new Set(), now = new Date() } = {}) {
  const live = items.filter((i) => !i.deleted && !i.problems), logins = live.filter((i) => i.type === 1 && i.login), withPw = liveLogins(live);
  const groups = new Map();
  for (const i of withPw) groups.set(i.login.password, [...(groups.get(i.login.password) || []), i]);
  const reused = [...groups.values()].filter((g) => g.length > 1);
  const weak = withPw.filter((i) => isWeak(i.login.password));
  const inactive2fa = twoFactor.size ? logins.filter((i) => !i.login.totp && !i.login.passkeys && firstHost(i) && onList(firstHost(i), twoFactor)) : [];
  const unsecured = logins.filter((i) => i.login.uris.some((u) => isInsecure(u.uri)));
  const expiring = live.filter((i) => i.type === 3).map((c) => [c, expiry(c, now)]).filter(([, e]) => e);
  const dupMap = new Map();
  for (const i of logins) if (i.login.username && firstHost(i)) { const key = `${firstHost(i)}\0${i.login.username.toLowerCase()}`; dupMap.set(key, [...(dupMap.get(key) || []), i]); }
  const duplicates = [...dupMap.values()].filter((g) => g.length > 1);
  const compromised = logins.map((i) => [i, compromisedBy(i, breaches)]).filter(([, b]) => b);
  const passkeysAvailable = passkeys.size ? logins.filter((i) => !i.login.passkeys && firstHost(i) && onList(firstHost(i), passkeys)) : [];
  const ids = (list) => new Set(list.map(k));
  const reusedIds = new Set(reused.flat().map(k)), weakIds = ids(weak), inIds = ids(inactive2fa), unIds = ids(unsecured), coIds = new Set(compromised.map(([i]) => k(i)));
  const penalty = logins.reduce((sum, i) => {
    let p = 0;
    if (ex[k(i)]) p += 1;
    if (coIds.has(k(i))) p += 0.6;
    if (reusedIds.has(k(i))) p += 0.6;
    if (weakIds.has(k(i))) p += 0.6;
    if (inIds.has(k(i))) p += 0.25;
    if (unIds.has(k(i))) p += 0.25;
    return sum + Math.min(p, 1);
  }, 0) + expiring.length * 0.25;
  const score = logins.length ? Math.round(Math.max(0, Math.min(100, 100 * (1 - penalty / logins.length)))) : 100;
  const label = score >= 90 ? 'Excellent' : score >= 75 ? 'Good' : score >= 50 ? 'Fair' : 'Needs work';
  return { score, label, logins: logins.length, exposed: withPw.filter((i) => ex[k(i)]), counts: ex, reused, weak, inactive2fa, unsecured, expiring, duplicates, compromised, passkeysAvailable };
}

// Public lists, downloaded whole (nothing about the vault leaves the computer) at most once a week.
async function cachedList(name, url) {
  const key = `list:${name}`, { [key]: c } = await chrome.storage.local.get(key);
  if (c && Date.now() - c.at < 7 * 86400e3) return c.data;
  try {
    const r = await fetch(url, { cache: 'no-store', signal: AbortSignal.timeout(20000) });
    if (r.ok) { const data = await r.json(); await chrome.storage.local.set({ [key]: { at: Date.now(), data } }); return data; }
  } catch {}
  return c?.data ?? null;
}
export async function twoFactorSites() {
  const data = await cachedList('2fa', 'https://api.2fa.directory/v3/totp.json');
  const out = new Set();
  for (const e of Array.isArray(data) ? data : []) {
    const o = e?.[1];
    if (o?.domain) out.add(o.domain.toLowerCase());
    for (const d of o?.['additional-domains'] || []) out.add(String(d).toLowerCase());
  }
  return out;
}
export async function breaches() {
  const data = await cachedList('hibp', 'https://haveibeenpwned.com/api/v3/breaches');
  return (Array.isArray(data) ? data : []).filter((o) => !o.IsFabricated && !o.IsSpamList && o.IsVerified !== false && Date.parse(o.AddedDate))
    .map((o) => ({ name: o.Title || o.Name, domain: String(o.Domain || '').toLowerCase(), added: Date.parse(o.AddedDate) }));
}
export async function passkeySites() {
  const data = await cachedList('passkeys', 'https://passkeys-api.2fa.directory/v1/supported.json');
  return new Set(Object.keys(data && typeof data === 'object' ? data : {}).map((d) => d.toLowerCase()));
}

// --- templates (as in 1Password), stored as normal items with custom fields ---------------------------------------------

const T = 0, H = 1;
export const TEMPLATES = [
  { id: 'wifi', label: 'Wi-Fi network', type: 2, fields: [['Network name', T], ['Password', H], ['Security', T]] },
  { id: 'bank', label: 'Bank account', type: 2, fields: [['Bank name', T], ['Account holder', T], ['Account type', T], ['Account number', H], ['Routing number', T], ['SWIFT / BIC', T], ['IBAN', H], ['PIN', H]] },
  { id: 'passport', label: 'Passport', type: 4, fields: [['Issuing country', T], ['Nationality', T], ['Date of birth', T], ['Issued on', T], ['Expires on', T]] },
  { id: 'license', label: "Driver's licence", type: 4, fields: [['Class', T], ['Issued by', T], ['Issued on', T], ['Expires on', T]] },
  { id: 'software', label: 'Software licence', type: 2, fields: [['Product', T], ['Version', T], ['Licensed to', T], ['Email', T], ['Licence key', H], ['Order number', T], ['Purchased on', T]] },
  { id: 'server', label: 'Server', type: 1, fields: [['Hostname', T], ['Port', T], ['Admin console', T]] },
  { id: 'crypto', label: 'Crypto wallet', type: 2, fields: [['Wallet name', T], ['Recovery phrase', H], ['Wallet address', T], ['Wallet password', H], ['Network', T]] },
];
/** The template an item looks like it came from: same type and at least two of its fields by name. */
export function templateOf(i) {
  if ((i.fields || []).length < 2) return null;
  const names = new Set(i.fields.map((f) => f.name.trim().toLowerCase()));
  let best = null, hits = 0;
  for (const t of TEMPLATES.filter((t) => t.type === i.type)) {
    const n = t.fields.filter(([f]) => names.has(f.toLowerCase())).length;
    if (n >= Math.min(2, t.fields.length) && n * 2 >= t.fields.length && n > hits) (best = t), (hits = n);
  }
  return best;
}
/** WIFI:T:WPA;S:name;P:password;; (what phone cameras read to join a network). */
export function wifiQrText(i) {
  const f = (n) => i.fields.find((x) => x.name.toLowerCase() === n.toLowerCase())?.value || '';
  const esc = (s) => s.replace(/([\\;,:"])/g, '\\$1');
  const ssid = f('Network name') || i.name, pw = f('Password'), sec = f('Security');
  const t = !pw ? 'nopass' : /wep/i.test(sec) ? 'WEP' : 'WPA';
  return `WIFI:T:${t};S:${esc(ssid)};${pw ? `P:${esc(pw)};` : ''};`;
}

// --- Markdown notes: headings, lists, checklists, quotes, code, bold, italic, struck, links ------------------------------

const escHtml = (s) => s.replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const INLINE = /\*\*(.+?)\*\*|__(.+?)__|~~(.+?)~~|`([^`]+)`|\[([^\]]+)\]\((https?:\/\/[^)\s]+)\)|(?<![\w*])\*(?!\s)(.+?)(?<!\s)\*(?![\w*])|(?<!\w)_(?!\s)(.+?)(?<!\s)_(?!\w)|(https?:\/\/[^\s)]+)/g;
function inline(text) {
  let out = '', at = 0;
  for (const m of text.matchAll(INLINE)) {
    out += escHtml(text.slice(at, m.index));
    const g = m;
    if (g[1] || g[2]) out += `<strong>${inline(g[1] || g[2])}</strong>`;
    else if (g[3]) out += `<s>${inline(g[3])}</s>`;
    else if (g[4]) out += `<code>${escHtml(g[4])}</code>`;
    else if (g[5]) out += `<a href="${escHtml(g[6])}" target="_blank" rel="noopener noreferrer">${escHtml(g[5])}</a>`;
    else if (g[7] || g[8]) out += `<em>${inline(g[7] || g[8])}</em>`;
    else if (g[9]) { const u = g[9].replace(/[.,;:]+$/, ''); out += `<a href="${escHtml(u)}" target="_blank" rel="noopener noreferrer">${escHtml(u)}</a>${escHtml(g[9].slice(u.length))}`; }
    at = m.index + m[0].length;
  }
  return out + escHtml(text.slice(at));
}
/** Safe HTML for a note (everything is escaped; only the tags made here appear). */
export function markdown(src) {
  const lines = String(src || '').replace(/\r\n/g, '\n').split('\n');
  const out = [];
  let code = null;
  for (const raw of lines) {
    const line = raw.trimEnd(), t = line.trimStart();
    if (t.startsWith('```')) { if (code) { out.push(`<pre><code>${escHtml(code.join('\n'))}</code></pre>`); code = null; } else code = []; continue; }
    if (code) { code.push(raw); continue; }
    let m;
    if ((m = t.match(/^(#{1,6})\s+(.*)/))) out.push(`<h${Math.min(m[1].length + 2, 6)}>${inline(m[2])}</h${Math.min(m[1].length + 2, 6)}>`);
    else if (/^(---|\*\*\*|___)$/.test(t)) out.push('<hr>');
    else if ((m = t.match(/^[-*+]\s+\[( |x|X)\]\s+(.*)/))) out.push(`<div class="md-check${m[1] !== ' ' ? ' done' : ''}"><span>${m[1] !== ' ' ? '☑' : '☐'}</span> ${inline(m[2])}</div>`);
    else if ((m = t.match(/^[-*+]\s+(.*)/))) out.push(`<div class="md-li" style="padding-left:${((line.length - t.length) >> 1) + 1}em">• ${inline(m[1])}</div>`);
    else if ((m = t.match(/^(\d+[.)])\s+(.*)/))) out.push(`<div class="md-li">${escHtml(m[1])} ${inline(m[2])}</div>`);
    else if (t.startsWith('>')) out.push(`<blockquote>${inline(t.replace(/^>\s*/, ''))}</blockquote>`);
    else out.push(t ? `<p>${inline(line)}</p>` : '<p class="md-gap"></p>');
  }
  if (code) out.push(`<pre><code>${escHtml(code.join('\n'))}</code></pre>`);
  return out.join('');
}

// --- fingerprint phrase (compare with the web vault's) ------------------------------------------------------------------

export async function fingerprint(userId, publicKeySpki) {
  const list = await words();
  const prk = await crypto.subtle.importKey('raw', await bw.sha256(publicKeySpki), { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']);
  // HKDF-Expand(prk, info = user id, 32 bytes): one block
  const hash = new Uint8Array(await crypto.subtle.sign('HMAC', prk, bw.concat(te.encode(userId), [1])));
  let n = Math.ceil(64 / Math.log2(list.length)), num = 0n;
  for (const b of hash) num = (num << 8n) | BigInt(b);
  const size = BigInt(list.length), out = [];
  while (n-- > 0) { out.push(list[Number(num % size)]); num /= size; }
  return out.join('-');
}

/** One login's text for sharing by link. */
export function shareText(i, { notes = false, totp = false } = {}) {
  const L = [i.name];
  if (i.login) {
    for (const u of i.login.uris) if (!u.uri.startsWith('androidapp://')) L.push(`Website: ${u.uri}`);
    if (i.login.username) L.push(`Username: ${i.login.username}`);
    if (i.login.password) L.push(`Password: ${i.login.password}`);
    if (totp && i.login.totp) L.push(`2-step key: ${i.login.totp}`);
  }
  if (i.card) {
    if (i.card.cardholderName) L.push(`Name on card: ${i.card.cardholderName}`);
    if (i.card.number) L.push(`Number: ${i.card.number}`);
    if (i.card.expMonth || i.card.expYear) L.push(`Expires: ${i.card.expMonth || ''}/${i.card.expYear || ''}`);
    if (i.card.code) L.push(`Security code: ${i.card.code}`);
  }
  for (const [f, label] of IDENTITY_FIELDS) if (i.identity?.[f]) L.push(`${label}: ${i.identity[f]}`);
  for (const f of i.fields || []) if (f.type !== 3 && f.value) L.push(`${f.name}: ${f.value}`);
  if (notes && i.notes?.trim()) L.push('', i.notes);
  return L.join('\n').trimEnd();
}
