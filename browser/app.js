// Warden's vault in a browser tab: everything the Android app does with a vault, on a big screen. The toolbar popup
// stays the quick way to fill; this is where items are read, made, changed and looked after. Tools and Settings are in
// app-tools.js.
import * as bw from './bw.js';
import * as V from './vault.js';
import * as T from './tools.js';
import * as U from './unlock.js';
import { artSvg } from './art.js';
import { h, icon, iconButton, toast, dialog, confirmDialog, promptDialog, busy, copy, qr, colored, fmtDate, download } from './ui.js';

const local = chrome.storage.local, session = chrome.storage.session;
const root = document.getElementById('app');

export const S = {
  accounts: [], keys: {}, data: {}, status: {}, route: { view: 'home' }, query: '', sel: null, editing: null,
  settings: {}, closed: new Set(), revealed: new Set(), reprompted: new Set(), used: {}, loading: false,
};
export const DEFAULTS = { icons: true, clipSeconds: 30, autoLock: 'restart', autoBio: true, breachAlerts: false, approvals: true, theme: 'system' };
const KEY = (i) => `${i.a}:${i.id}`;
export const acct = (id) => S.accounts.find((a) => a.id === id);
export const unlockedAccounts = () => S.accounts.filter((a) => S.keys[a.id]);
export const allItems = () => Object.values(S.data).flatMap((d) => d.items);
const allOf = (k) => Object.values(S.data).flatMap((d) => d[k]);
export const findItem = (k) => allItems().find((i) => KEY(i) === k);
const multi = () => S.accounts.length > 1;

// --- settings and theme -------------------------------------------------------------------------------------------------

export async function loadSettings() {
  const { settings } = await local.get('settings');
  S.settings = { ...DEFAULTS, ...(settings || {}) };
  applyTheme();
}
export async function saveSetting(k, v) {
  S.settings[k] = v;
  await local.set({ settings: S.settings });
  if (k === 'theme') applyTheme();
  chrome.runtime.sendMessage({ wardenSettings: true }).catch(() => {});
}
function applyTheme() {
  const t = S.settings.theme;
  if (t === 'light' || t === 'dark') document.documentElement.dataset.theme = t; else delete document.documentElement.dataset.theme;
  try { localStorage.theme = t === 'system' ? '' : t; } catch {}
}

// --- loading ------------------------------------------------------------------------------------------------------------

async function readKeys() {
  S.accounts = await V.accounts();
  S.keys = {};
  for (const a of S.accounts) { const k = await V.keyOf(a); if (k) S.keys[a.id] = k; }
  S.used = (await local.get('used')).used || {};
}

/** Shows what this computer has at once, then sends waiting changes and syncs. */
async function loadAccount(a, { network = true } = {}) {
  const key = S.keys[a.id];
  if (!key) return;
  const saved = await V.savedSync(a);
  if (saved && !S.data[a.id]) S.data[a.id] = await V.openSync(V.overlay(saved, await V.readOutbox(a)), key, a.id);
  if (!network) return;
  const problems = [];
  try {
    if ((await V.readOutbox(a)).length) {
      const kr = await V.keyring(saved?.profile, key);
      const names = Object.fromEntries((S.data[a.id]?.items || []).map((i) => [i.id, i.name]));
      const r = await V.flush(a, kr, names);
      problems.push(...r.problems);
      if (r.offline) throw new TypeError('offline');
    }
    const answer = await V.sync(a, key);
    S.data[a.id] = await V.openSync(V.overlay(answer, await V.readOutbox(a)), key, a.id);
    S.status[a.id] = { online: true, at: Date.now(), problems };
  } catch (e) {
    if (!S.data[a.id]) throw e;
    S.status[a.id] = { online: false, message: V.offline(e) ? 'Can\'t reach the server: showing what this computer has. Changes wait until it answers.' : e.message, problems };
  }
  S.data[a.id].pending = (await V.readOutbox(a)).length;
}
export async function reload(which = unlockedAccounts()) {
  S.loading = true;
  render({ data: true });
  const res = await Promise.allSettled(which.map((a) => loadAccount(a)));
  S.loading = false;
  const bad = res.map((r, n) => r.status === 'rejected' && `${which[n].label || which[n].email}: ${r.reason?.message}`).filter(Boolean);
  if (bad.length) toast(bad.join('\n'));
  render({ data: true });
}
/** After a change: the account is synced again (or shows the waiting change). */
export async function refreshAccount(aid) { await loadAccount(acct(aid)).catch((e) => toast(e.message)); render({ data: true }); }

// --- lock screen ----------------------------------------------------------------------------------------------------------

async function lockView() {
  const locked = S.accounts.filter((a) => !S.keys[a.id]);
  const pins = [], bios = [];
  for (const a of locked) { if (await U.hasPin(a)) pins.push(a); if (await U.hasBio(a)) bios.push(a); }
  const err = h('p', { className: 'err' });
  const pw = h('input', { type: 'password', placeholder: 'Master password', autocomplete: 'current-password', required: true });
  const pin = h('input', { type: 'password', inputMode: 'numeric', placeholder: 'PIN', autocomplete: 'off', pattern: '\\d{4,12}', required: true });
  let usePin = pins.length > 0;
  const btn = h('button', { className: 'primary' }, 'Unlock');
  const opened = async (n) => {
    if (!n) throw new Error('Nothing opened');
    await readKeys(); await start();
    // the success check over the vault, as in the toolbar popup (skipped with reduced motion)
    if (!globalThis.matchMedia?.('(prefers-reduced-motion: reduce)').matches) {
      document.documentElement.dataset.arrive = '1';
      setTimeout(() => delete document.documentElement.dataset.arrive, 1100);
    }
  };
  const form = h('form', { className: 'edit', onsubmit: (e) => {
    e.preventDefault();
    busy(btn, async () => {
      let n = 0;
      if (usePin) {
        const msgs = [];
        for (const a of pins) try { await V.storeKey(a, await U.unlockWithPin(a, pin.value)); n++; } catch (x) { msgs.push(x.message); }
        if (!n) throw new Error(msgs[0] || 'Wrong PIN');
        await local.set({ lastUnlock: 'pin' });
      } else {
        const msgs = [];
        for (const a of locked) try { await V.unlock(a, pw.value); n++; } catch (x) { msgs.push(x.message); }
        if (!n) throw new Error([...new Set(msgs)].join('\n') || 'Wrong master password');
        await local.set({ lastUnlock: 'password' });
      }
      await opened(n);
    }, err);
  } });
  const bioBtn = bios.length && U.bioSupported() && h('button', { type: 'button', className: 'tonal', onclick: () => bioUnlock() }, icon('fp'), 'Unlock with Biometrics');
  // Windows Hello runs in Warden's popup-sized window at the top right, not in this tab; the tab unlocks by itself when
  // the window is done (the vault key arrives in session storage).
  async function bioUnlock() {
    await busy(bioBtn, async () => {
      await chrome.runtime.sendMessage({ wardenHello: 'tab' });
    }, err);
  }
  const swap = h('button', { type: 'button', className: 'text', onclick: () => { usePin = !usePin; paint(); } });
  function paint() {
    form.replaceChildren(usePin ? pin : pw, btn, pins.length ? swap : '', err);
    swap.textContent = usePin ? 'Use master password' : 'Use PIN';
    (usePin ? pin : pw).focus();
  }
  paint();
  root.replaceChildren(h('div', { className: 'lock' }, h('div', { className: 'box' },
    h('img', { src: 'icons/128.png', alt: '' }), h('h1', {}, 'Warden is locked'),
    h('p', {}, locked.map((a) => a.email).join(', ')), form, bioBtn || '')));
  // Straight to Windows Hello when that's how you unlocked last time (Settings → Security to turn off).
  const { lastUnlock } = await local.get('lastUnlock');
  if (bioBtn && S.settings.autoBio && lastUnlock === 'bio' && document.hasFocus() && !autoAsked) { autoAsked = true; setTimeout(bioUnlock, 250); }
}

// the automatic Windows Hello window opens once per lock, not again each time the lock screen redraws
let autoAsked = false;
chrome.storage.onChanged.addListener((changes, area) => { if (area === 'session' && Object.keys(changes).some((k) => k.endsWith(':key') && changes[k].newValue)) autoAsked = false; });

function noAccounts() {
  root.replaceChildren(h('div', { className: 'lock' }, h('div', { className: 'box' },
    h('img', { src: 'icons/128.png', alt: '' }), h('h1', {}, 'Welcome to Warden'),
    h('p', {}, 'Add your Vaultwarden or Bitwarden account with the Warden button in the toolbar, then come back here.'),
    h('button', { className: 'primary', onclick: () => chrome.action.openPopup?.().catch(() => toast('Click the Warden button in the toolbar')) }, 'Open Warden in the toolbar'))));
}

// --- the shell --------------------------------------------------------------------------------------------------------------

const LIST_VIEWS = new Set(['home', 'all', 'favorites', 'type', 'folder', 'nofolder', 'collection', 'archive', 'trash', 'codes']);
export function go(route) { S.route = route; S.editing = null; S.query = ''; if (!LIST_VIEWS.has(route.view)) S.sel = null; render(); }
let toolsMod;
let rendering = 0;
/** Draws the tab. data: only new data arrived (a sync): a tool page keeps what's on it and just gets a fresh rail. */
export async function render({ data = false } = {}) {
  if (!S.accounts.length) return noAccounts();
  if (!unlockedAccounts().length) return lockView();
  const r = S.route;
  if (data && (S.editing || (!LIST_VIEWS.has(r.view) && root.querySelector('.shell.wide')))) { root.querySelector('nav.rail')?.replaceWith(rail()); return; } // keeps a form you're filling in
  if (LIST_VIEWS.has(r.view)) {
    const focus = document.activeElement?.classList.contains('search');
    root.replaceChildren(h('div', { className: 'shell' }, rail(), listPane(), h('section', { className: 'detail' }, detailPane())));
    if (focus) { const q = root.querySelector('.search'); q.focus(); q.setSelectionRange(q.value.length, q.value.length); }
  } else {
    const n = ++rendering;
    toolsMod ??= await import('./app-tools.js');
    const body = h('section', { className: 'detail' });
    await toolsMod.tool(r, body);
    if (n === rendering) root.replaceChildren(h('div', { className: 'shell wide' }, rail(), body)); // built first, so it never shows blank
  }
}

function count(fn) { return allItems().filter(fn).length || ''; }
const active = (i) => !i.deleted && !i.archived;
function rail() {
  const r = S.route;
  const nav = (label, name, route, n) => {
    const on = r.view === route.view && (route.id == null || (r.id === route.id && r.a === route.a)) && (route.type == null || r.type === route.type);
    return h('a', { className: `nav${on ? ' on' : ''}`, tabIndex: 0, onclick: () => go(route), onkeydown: (e) => e.key === 'Enter' && go(route) },
      icon(name), h('span', { className: 'lbl' }, label), n ? h('span', { className: 'n' }, n) : '');
  };
  const folders = allOf('folders'), collections = allOf('collections');
  const pending = Object.values(S.data).reduce((n, d) => n + (d.pending || 0), 0);
  return h('nav', { className: 'rail' },
    h('div', { className: 'brand' }, h('img', { src: 'icons/48.png', alt: '' }), h('span', {}, 'Warden'),
      h('button', { className: 'shrink', title: 'Back to the small window', 'aria-label': 'Back to the small window', onclick: shrink }, icon('shrink'))),
    nav('Vault', 'home', { view: 'home' }),
    nav('All items', 'all', { view: 'all' }, count(active)),
    nav('Favorites', 'star', { view: 'favorites' }, count((i) => active(i) && i.favorite)),
    nav('Verification codes', 'code', { view: 'codes' }, count((i) => active(i) && i.login?.totp)),
    h('div', { className: 'sect' }, 'Categories'),
    nav('Logins', 'login', { view: 'type', type: 1 }, count((i) => active(i) && i.type === 1)),
    nav('Cards', 'card', { view: 'type', type: 3 }, count((i) => active(i) && i.type === 3)),
    nav('Identities', 'identity', { view: 'type', type: 4 }, count((i) => active(i) && i.type === 4)),
    nav('Secure notes', 'note', { view: 'type', type: 2 }, count((i) => active(i) && i.type === 2)),
    nav('SSH keys', 'ssh', { view: 'type', type: 5 }, count((i) => active(i) && i.type === 5)),
    h('div', { className: 'sect' }, 'Folders', h('button', { title: 'New folder', onclick: newFolder }, '+')),
    folders.map((f) => nav(multi() ? `${f.name} · ${acct(f.a)?.label || ''}` : f.name, 'folder', { view: 'folder', id: f.id, a: f.a }, count((i) => active(i) && i.a === f.a && i.folderId === f.id))),
    nav('No folder', 'folder', { view: 'nofolder' }, count((i) => active(i) && !i.folderId && !i.organizationId)),
    collections.length ? h('div', { className: 'sect' }, 'Collections') : '',
    collections.map((c) => nav(c.name, 'collection', { view: 'collection', id: c.id, a: c.a }, count((i) => active(i) && i.collectionIds.includes(c.id)))),
    h('div', { className: 'sect' }, 'Tools'),
    nav('Generator', 'gen', { view: 'generator' }),
    nav('Send', 'send', { view: 'send' }, allOf('sends').length || ''),
    nav('Watchtower', 'shield', { view: 'watchtower' }),
    nav('Sign-in approvals', 'approve', { view: 'approvals' }),
    nav('Archive', 'archive', { view: 'archive' }, count((i) => i.archived && !i.deleted)),
    nav('Trash', 'trash', { view: 'trash' }, count((i) => i.deleted)),
    h('div', { className: 'foot' },
      pending ? h('div', { className: 'badge warn', style: 'margin:0 12px 6px;justify-self:start' }, `${pending} waiting to sync`) : '',
      nav('Import', 'import', { view: 'import' }), nav('Export', 'export', { view: 'export' }), nav('Settings', 'settings', { view: 'settings' }),
      h('a', { className: 'nav', tabIndex: 0, onclick: () => reload(), title: 'Sync now' }, icon('sync'), h('span', { className: 'lbl' }, S.loading ? 'Syncing…' : 'Sync')),
      h('a', { className: 'nav', tabIndex: 0, onclick: lock }, icon('lock'), h('span', { className: 'lbl' }, 'Lock'))));
}
// Back to the toolbar popup's size: the background closes this tab and opens the popup (or a popup-sized window).
function shrink() { chrome.runtime.sendMessage({ wardenShrink: true }).catch(() => {}); }
export async function lock() { await V.lockAll(); S.keys = {}; S.data = {}; S.sel = null; S.reprompted.clear(); S.revealed.clear(); render(); }

async function newFolder() {
  const a = await pickAccount('New folder');
  if (!a) return;
  const name = await promptDialog('New folder', { label: 'Name', ok: 'Create' });
  if (!name?.trim()) return;
  try { await V.createFolder(a, S.keys[a.id], name.trim()); toast('Folder created'); await refreshAccount(a.id); } catch (e) { toast(V.offline(e) ? 'Folders need the server; try again when it answers' : e.message); }
}
/** With more than one vault open, asks which one; otherwise the open one. */
export async function pickAccount(title) {
  const open = unlockedAccounts();
  if (open.length < 2) return open[0];
  return dialog((close) => [h('h2', {}, title), h('p', { className: 'muted', style: 'margin:0' }, 'Which vault?'),
    ...open.map((a) => h('button', { onclick: () => close(a) }, a.label || a.email)), h('div', { className: 'acts' }, h('button', { onclick: () => close() }, 'Cancel'))]);
}

// --- icons ---------------------------------------------------------------------------------------------------------------

const AV = ['#4285f4', '#34a853', '#ea4335', '#f9ab00', '#9334e6', '#00acc1'];
const TYPE_ICON = { 1: 'login', 2: 'note', 3: 'card', 4: 'identity', 5: 'ssh' };
const TYPE_COLOR = { 1: '#4285f4', 2: '#f9ab00', 3: '#34a853', 4: '#ea4335', 5: '#9334e6' };
const TEMPLATE_ICON = { wifi: 'wifi', bank: 'bank', passport: 'passport', license: 'car', software: 'disc', server: 'server', crypto: 'coin' };
const iconBase = (a) => (/^https:\/\/vault\.bitwarden\.(com|eu)$/.test(a.server) ? 'https://icons.bitwarden.net' : `${a.server.replace(/\/$/, '')}/icons`);
export function itemIcon(i, big = false) {
  const tpl = T.templateOf(i);
  const host = i.type === 1 ? V.hostOf(i.login?.uris?.find((u) => /^https?:|^[\w-]+\.[\w.]+/.test(u.uri))?.uri || '') : '';
  let x = 0;
  for (const c of i.name || '?') x = (x * 31 + c.codePointAt(0)) >>> 0;
  const color = i.type === 1 && !tpl ? AV[x % AV.length] : TYPE_COLOR[i.type];
  const box = h('span', { className: `ic${big ? ' big' : ''}`, style: `--av:${color}` });
  const fallback = () => box.replaceChildren(i.type === 1 && !tpl ? (i.name || '?').replace(/^www\./i, '')[0]?.toUpperCase() || '?' : icon(tpl ? TEMPLATE_ICON[tpl.id] : TYPE_ICON[i.type]));
  if (host && S.settings.icons && acct(i.a)) {
    const img = h('img', { src: `${iconBase(acct(i.a))}/${host}/icon.png`, alt: '', loading: 'lazy', referrerPolicy: 'no-referrer' });
    img.onerror = fallback;
    box.append(img);
  } else fallback();
  return box;
}

// --- the list -------------------------------------------------------------------------------------------------------------

// What a page says while it has nothing to show: a picture, what it's for, and the button that fills it.
function emptyPage(q) {
  const r = S.route, add = (label = 'Add') => h('button', { className: 'primary', onclick: newItemMenu }, icon('plus'), label);
  const vaultName = unlockedAccounts().length === 1 ? 'your vault' : 'your vaults';
  const [pic, heading, text, act] = q ? ['search', 'No matching items', `Nothing in ${vaultName} matches “${q}”. Try fewer words, or search for a site or username.`]
    : r.view === 'type' ? ({
      1: ['vault', 'No logins yet', 'Save the sites you sign in to, and Warden fills them for you.', add('Add a login')],
      2: ['note', 'No secure notes yet', 'Keep Wi-Fi passwords, recovery codes and anything else private here, encrypted.', add('Add a note')],
      3: ['cards', 'No cards yet', 'Add a payment card and Warden fills checkout forms for you.', add('Add a card')],
      4: ['identity', 'No identities yet', 'Save your name, address and contact details to fill long forms in one go.', add('Add an identity')],
      5: ['key', 'No SSH keys yet', 'Make or store SSH keys alongside your passwords.', add('Add an SSH key')] }[r.type] || ['vault', 'Nothing here yet', '', add()])
    : ({
      favorites: ['star', 'No favorites yet', 'Mark the items you use most with the star, and they gather here.'],
      codes: ['codes', 'No verification codes yet', 'Add an authenticator key to a login, and its two-step codes show here.'],
      trash: ['trash', 'No items in the trash', 'Items you delete wait here for 30 days, so you can bring them back, then they\'re deleted for good.'],
      archive: ['archive', 'Nothing archived', 'Archive items you want to keep but no longer see in your vault or in autofill.'],
      folder: ['folder', 'This folder is empty', 'Move items here from their edit page, or add a new one.', add()],
      nofolder: ['folder', 'Every item has a folder', 'Items without a folder show here.'],
      collection: ['folder', 'This collection is empty', 'Items your organization shares in this collection show here.'],
    }[r.view] || ['vault', `No items in ${vaultName}`, 'Add logins, cards, identities and other items to get started.', add()]);
  return h('div', { className: 'empty' }, artSvg(pic), h('b', {}, heading), text ? h('p', {}, text) : '', act || '');
}

// --- Get started: a checklist for new Warden users, on the vault page until it's done or dismissed --------------------------
// Each step checks itself: the vault is there, it has items (imported or made), Warden is pinned to the toolbar, Warden is
// Brave's password manager, and a PIN or Windows Hello is set up.
const OB = { state: null, open: true, asking: false };
async function onboardingCheck() {
  if (OB.asking) return;
  OB.asking = true;
  try {
    const { onboardDismissed, ...rest } = await local.get(['onboardDismissed', ...S.accounts.flatMap((a) => [`${a.id}:pin`, `${a.id}:bio`])]);
    const pinned = await chrome.action.getUserSettings?.().then((u) => !!u.isOnToolbar).catch(() => null);
    const pm = await chrome.privacy?.services?.passwordSavingEnabled?.get({}).catch(() => null);
    const next = {
      dismissed: !!onboardDismissed,
      pinned, manager: pm ? pm.levelOfControl === 'controlled_by_this_extension' && pm.value === false : null,
      managerOther: pm?.levelOfControl === 'controlled_by_other_extensions', managerBlocked: pm?.levelOfControl === 'not_controllable',
      quick: Object.values(rest).some(Boolean),
    };
    const changed = JSON.stringify(next) !== JSON.stringify(OB.state);
    OB.state = next;
    if (changed) render();
  } finally { OB.asking = false; }
}
function onboarding() {
  if (!OB.state) { onboardingCheck(); return null; }
  const o = OB.state;
  if (o.dismissed || S.loading) return null;
  const pin = (e) => {
    e.target.closest('.ob-step').querySelector('.ob-how').hidden = !e.target.closest('.ob-step').querySelector('.ob-how').hidden;
    setTimeout(onboardingCheck, 4000);
  };
  const steps = [
    { done: true, title: 'Add your vault', text: 'Warden is signed in to your Vaultwarden or Bitwarden account.' },
    { done: allItems().length > 0, title: 'Import your passwords', text: 'Bring in logins from another password manager or a browser export, or add them yourself.',
      act: h('button', { className: 'primary', onclick: () => go({ view: 'import' }) }, icon('import'), 'Import passwords') },
    o.pinned !== null && { done: o.pinned, title: 'Pin Warden to the toolbar', text: 'One click away to fill, generate and unlock.',
      act: h('button', { onclick: pin }, icon('plus'), 'Show me how'),
      how: 'Click the puzzle-piece Extensions button at the top right of Brave, then the pin next to Warden.' },
    o.manager !== null && !o.managerBlocked && { done: o.manager, title: 'Make Warden your password manager', text: o.managerOther
      ? 'Another extension is in charge of saving passwords. Turn it off in Brave\'s password settings, and Warden takes over.'
      : 'Brave stops offering to save passwords, passkeys, addresses and cards, so only Warden asks.',
      act: h('button', { onclick: async () => {
        try {
          for (const k of ['passwordSavingEnabled', 'autofillAddressEnabled', 'autofillCreditCardEnabled']) await chrome.privacy.services[k]?.set({ value: false });
          await saveSetting('defaultManager', true); await saveSetting('defaultAsked', true);
          toast('Warden is the password manager');
        } catch (e) { toast(e.message); }
        onboardingCheck();
      } }, icon('shield'), 'Turn on') },
    { done: o.quick, title: 'Unlock in a tap', text: 'Set up biometrics (Windows Hello or Touch ID) or a PIN, so you don\'t type your master password every time.',
      act: h('button', { onclick: () => go({ view: 'settings' }) }, icon('lock'), 'Set up') },
  ].filter(Boolean);
  const done = steps.filter((x) => x.done).length;
  if (done === steps.length) return null;
  const dismiss = async () => { await local.set({ onboardDismissed: true }); OB.state = { ...o, dismissed: true }; render(); };
  return h('section', { className: 'onboard' },
    h('div', { className: 'ob-head', onclick: () => { OB.open = !OB.open; render(); } },
      h('img', { className: 'ob-mark', src: 'icons/48.png', alt: '' }),
      h('div', { className: 'ob-titles' }, h('b', {}, 'Get started with Warden'), h('small', {}, 'A few steps to get the most from your vault')),
      h('span', { className: 'ob-count' }, `${done} of ${steps.length} done`),
      h('span', { className: `ob-caret${OB.open ? ' open' : ''}`, 'aria-hidden': 'true' }, icon('chevron'))),
    OB.open && [
      ...steps.map((x) => h('div', { className: `ob-step${x.done ? ' done' : ''}` },
        h('div', { className: 'ob-text' }, h('b', {}, x.title), !x.done && h('small', {}, x.text), x.how ? h('small', { className: 'ob-how', hidden: true }, x.how) : ''),
        x.done ? h('span', { className: 'ob-done' }, icon('check'), 'Done') : x.act || '')),
      h('button', { className: 'ob-dismiss', onclick: dismiss }, 'Dismiss this checklist')]);
}
// steps can be finished elsewhere (the popup, Brave's settings, the toolbar): look again when you come back to the tab
document.addEventListener('visibilitychange', () => { if (!document.hidden && OB.state && !OB.state.dismissed) onboardingCheck(); });

function routeTitle() {
  const r = S.route;
  return { home: 'Vault', all: 'All items', favorites: 'Favorites', codes: 'Verification codes', nofolder: 'No folder', archive: 'Archive', trash: 'Trash',
    type: { 1: 'Logins', 2: 'Secure notes', 3: 'Cards', 4: 'Identities', 5: 'SSH keys' }[r.type],
    folder: allOf('folders').find((f) => f.id === r.id && f.a === r.a)?.name || 'Folder',
    collection: allOf('collections').find((c) => c.id === r.id && c.a === r.a)?.name || 'Collection' }[r.view];
}
function inRoute(i) {
  const r = S.route;
  switch (r.view) {
    case 'trash': return i.deleted;
    case 'archive': return i.archived && !i.deleted;
    default: if (!active(i)) return false;
  }
  switch (r.view) {
    case 'favorites': return i.favorite;
    case 'codes': return !!i.login?.totp;
    case 'type': return i.type === r.type;
    case 'folder': return i.a === r.a && i.folderId === r.id;
    case 'nofolder': return !i.folderId && !i.organizationId;
    case 'collection': return i.collectionIds.includes(r.id);
    default: return true;
  }
}
function itemRow(i) {
  const sub = V.subtitle(i);
  const badges = [i.pending && h('span', { className: 'badge warn' }, 'waiting'), i.organizationId && !i.edit && h('span', { className: 'badge' }, 'view only'),
    multi() && h('span', { className: 'badge' }, acct(i.a)?.label || '')];
  const row = h('div', { className: `item${S.sel === KEY(i) ? ' on' : ''}`, tabIndex: 0, onclick: () => select(i), onkeydown: (e) => e.key === 'Enter' && select(i) },
    itemIcon(i), h('div', { className: 'txt' }, h('b', {}, i.name || '(no name)'), sub && h('small', {}, i.reprompt && i.type === 1 ? (i.login?.username || '') : sub)), badges);
  if (S.route.view === 'codes') row.append(codeChip(i));
  return row;
}
function select(i) { S.sel = KEY(i); S.editing = null; render(); }
function listPane() {
  const q = S.query.trim().toLowerCase();
  const search = h('input', { className: 'search', type: 'search', placeholder: 'Search the vault', value: S.query,
    oninput: (e) => { S.query = e.target.value; const keep = e.target.selectionStart; render(); const n = root.querySelector('.search'); n.focus(); n.setSelectionRange(keep, keep); } });
  const r = S.route, folderActs = r.view === 'folder' && h('span', { style: 'display:flex;gap:2px;margin-left:auto' },
    iconButton('edit', 'Rename folder', async () => {
      const f = allOf('folders').find((x) => x.id === r.id && x.a === r.a);
      const name = await promptDialog('Rename folder', { label: 'Name', value: f?.name || '', ok: 'Rename' });
      if (!name?.trim()) return;
      try { await V.renameFolder(acct(r.a), S.keys[r.a], r.id, name.trim()); toast('Renamed'); await refreshAccount(r.a); } catch (e) { toast(e.message); }
    }),
    iconButton('trash', 'Delete folder', async () => {
      if (!(await confirmDialog('Delete this folder?', 'Its items stay in your vault, with no folder.', 'Delete', true))) return;
      try { await V.deleteFolder(acct(r.a), r.id); toast('Folder deleted'); go({ view: 'nofolder' }); await refreshAccount(r.a); } catch (e) { toast(e.message); }
    }));
  const head = h('header', {}, h('h2', {}, routeTitle(), folderActs, r.view !== 'trash' && r.view !== 'archive' ? h('button', { className: 'primary', onclick: newItemMenu }, icon('plus'), 'New') : ''), search);
  const list = h('div', { className: 'items' });
  let items = allItems().filter((i) => (q ? (S.route.view === 'home' ? active(i) : inRoute(i)) && V.haystack(i).includes(q) : inRoute(i)));
  if (S.route.view === 'home' && !q) {
    const groups = [
      ['Favorites', items.filter((i) => i.favorite)],
      ['Recently used', items.filter((i) => S.used[KEY(i)]).sort((x, y) => S.used[KEY(y)] - S.used[KEY(x)]).slice(0, 8)],
      ['Recently changed', [...items].sort((x, y) => Date.parse(y.rev || 0) - Date.parse(x.rev || 0)).slice(0, 8)],
    ];
    for (const [title, g] of groups) if (g.length) {
      const closed = S.closed.has(title);
      list.append(h('div', { className: `group-title${closed ? ' closed' : ''}`, onclick: () => { closed ? S.closed.delete(title) : S.closed.add(title); render(); } }, `${title} · ${g.length}`));
      if (!closed) list.append(...g.map(itemRow));
    }
    const status = unlockedAccounts().map((a) => S.status[a.id]).find((s) => s && !s.online);
    if (status) list.prepend(h('div', { className: 'notice warn' }, status.message));
    const probs = unlockedAccounts().flatMap((a) => S.status[a.id]?.problems || []);
    if (probs.length) list.prepend(h('div', { className: 'notice warn' }, probs.join(' ')));
    if (!list.children.length) list.append(S.loading ? h('div', { className: 'empty' }, 'Loading your vault…') : emptyPage());
  } else {
    if (S.route.view === 'trash' && items.length) list.append(h('p', { className: 'muted', style: 'margin:4px 8px 8px;font-size:13px' }, 'Items in the trash are deleted for good after 30 days.'));
    // no folders at all: say what they're for, with the button that makes one, above the items that have none
    if (S.route.view === 'nofolder' && !q && !allOf('folders').length) list.append(h('div', { className: 'empty nofolders' }, artSvg('folder'), h('b', {}, 'You have no folders'),
      h('p', {}, 'Use folders to sort your items. They\'re only for you: no one you share with sees them.'), h('button', { className: 'primary', onclick: newFolder }, icon('plus'), 'Add folder')));
    list.append(...items.slice(0, 500).map(itemRow));
    if (!items.length && !list.querySelector('.nofolders')) list.append(S.loading && !q ? h('div', { className: 'empty' }, 'Loading…') : emptyPage(q));
    if (items.length > 500) list.append(h('p', { className: 'muted', style: 'text-align:center' }, `First 500 of ${items.length}; search to narrow it down.`));
  }
  return h('section', { className: 'list' }, head, list);
}

// --- verification codes -----------------------------------------------------------------------------------------------------

const ticking = new Set();
function codeChip(i) {
  const ring = h('span', { className: 'totp-ring' }), code = h('span', { className: 'code', style: 'font-size:16px' }, '······');
  const el = h('span', { style: 'display:flex;align-items:center;gap:8px', title: 'Copy code', onclick: async (e) => { e.stopPropagation(); if (await gate(i)) copy((await bw.totp(i.login.totp)).code, 'Code copied'); } }, code, ring);
  el._tick = async () => {
    if (i.reprompt && !S.reprompted.has(KEY(i))) { code.textContent = '••••••'; return; }
    try { const t = await bw.totp(i.login.totp); code.textContent = t.code.length === 6 ? `${t.code.slice(0, 3)} ${t.code.slice(3)}` : t.code; ring.style.setProperty('--p', t.remaining / (t.period || 30)); ring.classList.toggle('low', t.remaining <= 5); }
    catch { code.textContent = 'bad key'; }
  };
  el._tick();
  ticking.add(el);
  return el;
}
setInterval(() => { for (const el of ticking) { if (!el.isConnected) ticking.delete(el); else el._tick(); } }, 1000);

// --- re-prompt ----------------------------------------------------------------------------------------------------------------

/** Items marked to ask for the master password ask once each time they're opened. */
export async function gate(i) {
  if (!i.reprompt || S.reprompted.has(KEY(i))) return true;
  const pw = await promptDialog('Master password', { type: 'password', label: `${i.name} asks for your master password`, ok: 'Continue' });
  if (pw == null) return false;
  if (!(await V.checkPassword(acct(i.a), pw))) { toast('Wrong master password'); return false; }
  S.reprompted.add(KEY(i));
  return true;
}

// --- item detail -----------------------------------------------------------------------------------------------------------------

function detailPane() {
  if (S.editing) return editor(S.editing);
  const i = S.sel && findItem(S.sel);
  if (!i) {
    // with nothing picked, the wide right side holds the Get started checklist while it's there
    const start = onboarding();
    if (start) return h('div', { className: 'obpane' }, start);
    return h('div', { className: 'empty pick', style: 'margin-top:14vh' }, artSvg('vault'), h('p', {}, 'Pick an item to see it here.'));
  }
  return itemView(i);
}
function secretRow(label, value, { k, mono = true, hidden = true, i, extra = [] } = {}) {
  const shown = !hidden || S.revealed.has(k);
  const val = h('div', { className: `val${mono ? ' mono' : ''}` }, shown ? colored(value) : '•'.repeat(Math.min(value.length, 16)));
  return h('div', { className: 'row' }, h('div', { className: 'grow' }, h('div', { className: 'lbl' }, label), val),
    h('div', { className: 'acts' }, ...extra,
      hidden && iconButton(shown ? 'eyeOff' : 'eye', shown ? 'Hide' : 'Show', async () => { if (await gate(i)) { shown ? S.revealed.delete(k) : S.revealed.add(k); render(); } }),
      iconButton('copy', `Copy ${label.toLowerCase()}`, async () => { if (await gate(i)) copy(value, `${label} copied`); })));
}
function plainRow(label, value, { copyable = true, href, mono = false } = {}) {
  return h('div', { className: 'row' }, h('div', { className: 'grow' }, h('div', { className: 'lbl' }, label),
    h('div', { className: `val${mono ? ' mono' : ''}` }, href ? h('a', { href, target: '_blank', rel: 'noopener noreferrer' }, value) : value)),
    h('div', { className: 'acts' }, href && iconButton('open', 'Open', () => window.open(href, '_blank', 'noopener')), copyable && iconButton('copy', `Copy ${label.toLowerCase()}`, () => copy(value, `${label} copied`, false))));
}
const launchable = (u) => /^https?:\/\//i.test(u) ? u : /^[\w-]+(\.[\w-]+)+(:\d+)?(\/|$)/.test(u) ? `https://${u}` : null;

function itemView(i) {
  const a = acct(i.a), k = KEY(i), tpl = T.templateOf(i), canEdit = i.edit && !i.sealed;
  const cards = [];
  const toolbar = h('div', { className: 'toolbar' });
  if (i.deleted) {
    toolbar.append(
      h('button', { className: 'tonal', onclick: () => doChange(i, 'restore') }, icon('history'), 'Restore'),
      h('button', { className: 'danger', onclick: async () => { if (await confirmDialog('Delete for good?', `“${i.name}” can't be brought back.`, 'Delete', true)) doChange(i, 'destroy'); } }, icon('trash'), 'Delete for good'));
  } else {
    if (i.edit && (!i.sealed || i.type === 1)) toolbar.append(h('button', { className: 'primary', onclick: async () => { if (await gate(i)) { S.editing = { item: i, draft: draftOf(i) }; render(); } } }, icon('edit'), 'Edit'));
    if (canEdit) toolbar.append(iconButton('star', i.favorite ? 'Remove from favorites' : 'Add to favorites', () => doFavorite(i), i.favorite ? 'on' : ''));
    toolbar.append(h('button', { onclick: async () => { if (await gate(i)) { const d = draftOf(i); d.name = `${i.name} (copy)`; S.editing = { item: null, draft: d, account: i.a }; render(); } } }, icon('clone'), 'Clone'),
      h('button', { onclick: async () => { if (await gate(i)) shareDialog(i); } }, icon('share'), 'Share link'),
      i.edit && h('button', { onclick: () => doChange(i, i.archived ? 'unarchive' : 'archive') }, icon('archive'), i.archived ? 'Take out of archive' : 'Archive'),
      i.edit && h('button', { className: 'danger', onclick: async () => { if (await confirmDialog('Move to trash?', `You can restore “${i.name}” from the trash for 30 days.`, 'Move to trash', true)) doChange(i, 'trash'); } }, icon('trash'), 'Delete'));
  }
  const notices = [];
  if (i.pending) notices.push(h('div', { className: 'notice warn' }, 'Waiting to sync: this change goes to the server as soon as Warden reaches it.'));
  if (i.problems) notices.push(h('div', { className: 'notice err' }, 'Some of this item couldn\'t be decrypted on this computer.'));
  if (i.sealed && i.type !== 1) notices.push(h('div', { className: 'notice' }, 'This item uses Bitwarden\'s newest format. Warden can show it; edit it in the web vault.'));
  if (i.archived) notices.push(h('div', { className: 'notice' }, 'Archived: kept in your vault, but out of lists, search and autofill.'));

  // login
  if (i.type === 1 && i.login) {
    const L = i.login, rows = [];
    if (L.username) rows.push(plainRow('Username', L.username, { mono: false }));
    if (L.password && i.viewPassword) rows.push(secretRow('Password', L.password, { k: `${k}:pw`, i, extra: [iconButton('large', 'Large Type', async () => { if (await gate(i)) largeType(L.password); })] }));
    else if (L.password) rows.push(plainRow('Password', 'Hidden by your organization', { copyable: false }));
    if (L.totp) {
      const chip = codeChip(i);
      rows.push(h('div', { className: 'row' }, h('div', { className: 'grow' }, h('div', { className: 'lbl' }, /^steam:/i.test(L.totp) ? 'Steam Guard code' : 'Verification code'), chip),
        h('div', { className: 'acts' }, iconButton('copy', 'Copy code', async () => { if (await gate(i)) copy((await bw.totp(L.totp)).code, 'Code copied'); }))));
    }
    if (L.passkeys) rows.push(plainRow('Passkey', `${L.passkeys === 1 ? 'A passkey is' : `${L.passkeys} passkeys are`} saved on this login`, { copyable: false }));
    if (rows.length) cards.push(h('div', { className: 'card' }, rows));
    if (L.uris.length) cards.push(h('div', { className: 'card' }, h('h3', {}, L.uris.length > 1 ? 'Websites' : 'Website'),
      L.uris.map((u) => plainRow(V.hostOf(u.uri) || 'Address', u.uri, { href: launchable(u.uri) }))));
    if (L.password && canEdit && !i.deleted) cards.push(passwordChange(i));
  }
  if (i.type === 3 && i.card) {
    const C = i.card, rows = [];
    if (C.cardholderName) rows.push(plainRow('Name on card', C.cardholderName));
    if (C.brand) rows.push(plainRow('Brand', C.brand, { copyable: false }));
    if (C.number) rows.push(secretRow('Number', C.number.replace(/(.{4})(?=.)/g, '$1 '), { k: `${k}:num`, i }));
    if (C.expMonth || C.expYear) rows.push(plainRow('Expires', `${String(C.expMonth || '').padStart(2, '0')} / ${C.expYear || ''}`));
    if (C.code) rows.push(secretRow('Security code', C.code, { k: `${k}:cvv`, i }));
    const exp = T.expiry(i);
    if (exp) notices.push(h('div', { className: 'notice warn' }, `${exp}.`));
    cards.push(h('div', { className: 'card' }, rows));
  }
  if (i.type === 4 && i.identity) {
    const secret = new Set(['ssn', 'passportNumber', 'licenseNumber']);
    cards.push(h('div', { className: 'card' }, V.IDENTITY_FIELDS.filter(([f]) => i.identity[f]).map(([f, label]) =>
      secret.has(f) ? secretRow(label, i.identity[f], { k: `${k}:${f}`, i, mono: false }) : plainRow(label, i.identity[f]))));
  }
  if (i.type === 5 && i.ssh) {
    cards.push(h('div', { className: 'card' },
      i.ssh.publicKey && plainRow('Public key', i.ssh.publicKey, { mono: true }),
      i.ssh.fingerprint && plainRow('Fingerprint', i.ssh.fingerprint, { mono: true }),
      i.ssh.privateKey && secretRow('Private key', i.ssh.privateKey, { k: `${k}:ssh`, i })));
  }
  if (i.fields.length) {
    cards.push(h('div', { className: 'card' }, h('h3', {}, tpl ? tpl.label : 'Custom fields'), i.fields.map((f, n) =>
      f.type === 1 ? secretRow(f.name || 'Hidden field', f.value, { k: `${k}:f${n}`, i, mono: false })
        : f.type === 2 ? plainRow(f.name || 'Option', f.value === 'true' ? 'Yes' : 'No', { copyable: false })
          : f.type === 3 ? plainRow(f.name || 'Linked field', `Linked to ${['', 'username', 'password'][f.linkedId] || 'another field'}`, { copyable: false })
            : plainRow(f.name || 'Field', f.value, { href: launchable(f.value) && /^https?:/.test(f.value) ? f.value : null }))));
  }
  if (tpl?.id === 'wifi') cards.push(h('div', { className: 'card' }, h('h3', {}, 'Join this network'),
    h('div', { className: 'qr' }, qr(T.wifiQrText(i)), h('p', { className: 'muted', style: 'margin:10px 0 0;font-size:13px' }, 'Guests scan this with their phone camera to join.'))));
  if (i.notes) cards.push(h('div', { className: 'card' }, h('h3', {}, 'Notes'), (() => { const n = h('div', { className: 'notes' }); n.innerHTML = T.markdown(i.notes); return n; })()));
  cards.push(attachmentsCard(i));
  if (i.history.length) cards.push(historyCard(i));
  const folder = allOf('folders').find((f) => f.a === i.a && f.id === i.folderId);
  const org = allOf('orgs').find((o) => o.a === i.a && o.id === i.organizationId);
  return h('div', { className: 'pane' },
    h('div', { className: 'pane-head' }, itemIcon(i, true), h('div', { className: 'grow' }, h('h1', {}, i.name),
      h('div', { className: 'sub' }, [tpl ? tpl.label : V.TYPES[i.type], folder?.name, org?.name, multi() && (a?.label || a?.email)].filter(Boolean).join(' · '), i.reprompt && h('span', { className: 'badge cyan' }, 'asks for master password')))),
    toolbar, notices, cards,
    h('div', { className: 'meta' }, i.rev && h('span', {}, `Changed ${fmtDate(i.rev)}`), i.created && h('span', {}, `Created ${fmtDate(i.created)}`),
      i.login?.passwordRevisionDate && h('span', {}, `Password changed ${fmtDate(i.login.passwordRevisionDate)}`)));
}

function historyCard(i) {
  const k = `${KEY(i)}:hist`, open = S.revealed.has(k);
  return h('div', { className: 'card' }, h('h3', { style: 'display:flex;justify-content:space-between;align-items:center' }, `Password history · ${i.history.length}`,
    h('button', { className: 'text', onclick: async () => { if (await gate(i)) { open ? S.revealed.delete(k) : S.revealed.add(k); render(); } } }, open ? 'Hide' : 'Show')),
  open ? i.history.map((p) => h('div', { className: 'row' }, h('div', { className: 'grow' }, h('div', { className: 'val mono' }, colored(p.password)), p.lastUsedDate && h('div', { className: 'lbl' }, fmtDate(p.lastUsedDate))),
    iconButton('copy', 'Copy', () => copy(p.password, 'Password copied')))) : '');
}

function attachmentsCard(i) {
  const a = acct(i.a);
  const pick = h('input', { type: 'file', hidden: true, onchange: async () => {
    const f = pick.files[0];
    if (!f) return;
    toast(`Encrypting and uploading ${f.name}…`);
    try { await V.addAttachment(a, i, f); toast('File added'); await refreshAccount(i.a); } catch (e) { toast(V.offline(e) ? 'Files need the server; try again when it answers' : e.message); }
  } });
  if (!i.attachments.length && (!i.edit || i.deleted || i.pending || V.isLocal(i.id))) return '';
  return h('div', { className: 'card' }, h('h3', { style: 'display:flex;justify-content:space-between;align-items:center' }, `Attachments${i.attachments.length ? ` · ${i.attachments.length}` : ''}`,
    i.edit && !i.deleted && !V.isLocal(i.id) ? h('button', { className: 'text', onclick: () => pick.click() }, icon('attach'), 'Add file') : ''), pick,
  i.attachments.map((f) => h('div', { className: 'row' }, h('div', { className: 'grow' }, h('div', { className: 'val' }, f.fileName), h('div', { className: 'lbl' }, f.sizeName)),
    h('div', { className: 'acts' },
      iconButton('download', 'Download', async () => { if (!(await gate(i))) return; toast('Downloading…'); try { download(f.fileName, await V.downloadAttachment(a, i, f)); } catch (e) { toast(e.message); } }),
      i.edit && iconButton('trash', 'Delete file', async () => { if (await confirmDialog('Delete this file?', f.fileName, 'Delete', true)) { try { await V.deleteAttachment(a, i, f); toast('File deleted'); await refreshAccount(i.a); } catch (e) { toast(e.message); } } })))));
}

// One-tap password change: a new password is made and copied, and the site's change-password page opens. The old one
// stays until you say the change worked; then the new one is saved (and the old goes to the password history).
function passwordChange(i) {
  const k = `pwchange:${KEY(i)}`;
  const card = h('div', { className: 'card' });
  local.get(k).then(({ [k]: p }) => {
    if (!p) {
      card.append(h('div', { className: 'row' }, h('div', { className: 'grow' }, h('div', { className: 'val' }, 'Change this password'),
        h('div', { className: 'lbl' }, 'Makes a strong new password, copies it and opens the site\'s change-password page.')),
      h('button', { className: 'tonal', onclick: async () => {
        if (!(await gate(i))) return;
        const pw = T.password(T.PASSWORD_DEFAULTS);
        await local.set({ [k]: { password: pw, at: Date.now() } });
        await copy(pw, 'New password copied');
        const site = i.login.uris.map((u) => launchable(u.uri)).find(Boolean);
        if (site) window.open(`${new URL(site).origin}/.well-known/change-password`, '_blank', 'noopener');
        render();
      } }, icon('change'), 'Change password')));
      return;
    }
    card.append(h('div', { className: 'notice', style: 'margin:10px 12px' }, h('div', {},
      h('b', {}, 'Did the change work?'), h('div', { style: 'margin:4px 0 10px;font-size:13px' }, 'Your new password is ready. Save it once the site has accepted it; until then the old one stays.'),
      h('div', { className: 'with-btn' },
        h('button', { className: 'primary', onclick: async () => {
          const d = draftOf(i);
          d.login.password = p.password;
          try { await V.save(acct(i.a), S.keys[i.a], d, i); await local.remove(k); toast('New password saved'); await refreshAccount(i.a); } catch (e) { toast(e.message); }
        } }, 'Save new password'),
        h('button', { onclick: () => copy(p.password, 'New password copied') }, 'Copy it again'),
        h('button', { className: 'text', onclick: async () => { await local.remove(k); render(); } }, 'Cancel')))));
  });
  return card;
}

function largeType(text) {
  dialog((close) => [h('h2', {}, 'Large Type'), h('div', { className: 'large' },
    [...text].map((c, n) => h('span', {}, h('b', { className: /\d/.test(c) ? 'd' : /[^A-Za-z0-9]/.test(c) ? 's' : '' }, c === ' ' ? '␣' : c), h('small', {}, n + 1)))),
  h('div', { className: 'acts' }, h('button', { className: 'primary', onclick: () => close() }, 'Done'))]);
}

async function shareDialog(i) {
  const a = acct(i.a);
  let days = 1, views = 1;
  const notes = h('input', { type: 'checkbox' }), totp = h('input', { type: 'checkbox' }), pw = h('input', { type: 'password', placeholder: 'Optional', autocomplete: 'new-password' });
  const err = h('p', { className: 'err' });
  const chips = (opts, get, set) => { const box = h('div', { className: 'chips' }); const paint = () => box.replaceChildren(...opts.map(([v, l]) => h('button', { type: 'button', className: `chip${get() === v ? ' on' : ''}`, onclick: () => { set(v); paint(); } }, l))); paint(); return box; };
  await dialog((close) => {
    const make = h('button', { className: 'primary' }, 'Make link');
    return h('form', { className: 'edit', onsubmit: (e) => {
      e.preventDefault();
      busy(make, async () => {
        const s = await V.createSend(a, S.keys[a.id], { name: i.name, text: T.shareText(i, { notes: notes.checked, totp: totp.checked }), hidden: true, days, maxViews: views || null, password: pw.value });
        const link = V.sendLink(a, s);
        await copy(link, 'Link copied', false);
        close();
        dialog((c2) => [h('h2', {}, 'Link ready'), h('p', { className: 'muted', style: 'margin:0' }, `Anyone with this link can open it ${views === 1 ? 'once' : views ? `${views} times` : 'any number of times'} in the next ${days === 1 ? 'day' : `${days} days`}.${pw.value ? ' They\'ll need the password too.' : ''} It's copied.`),
          h('input', { value: link, readOnly: true, onfocus: (e2) => e2.target.select() }), h('div', { className: 'acts' }, h('button', { onclick: () => copy(link, 'Link copied', false) }, 'Copy again'), h('button', { className: 'primary', onclick: () => c2() }, 'Done'))]);
        await reload([a]);
      }, err);
    } },
    h('h2', {}, 'Share by link'), h('p', { className: 'muted', style: 'margin:0' }, 'A copy of this item goes into an encrypted link that deletes itself. The key is only in the link. Changing the item later doesn\'t change what you shared.'),
    h('label', { className: 'f' }, 'Link works for', chips([[1, '1 day'], [7, '7 days'], [30, '30 days']], () => days, (v) => (days = v))),
    h('label', { className: 'f' }, 'Can be opened', chips([[1, 'Once'], [5, '5 times'], [0, 'No limit']], () => views, (v) => (views = v))),
    h('label', { className: 'f' }, 'Password', pw),
    h('label', { className: 'check' }, notes, 'Include notes'), i.login?.totp ? h('label', { className: 'check' }, totp, 'Include the 2-step key') : '',
    err, h('div', { className: 'acts' }, h('button', { type: 'button', onclick: () => close() }, 'Cancel'), make));
  });
}

async function doFavorite(i) {
  try { await V.setFavorite(acct(i.a), S.keys[i.a], i, !i.favorite); await refreshAccount(i.a); } catch (e) { toast(e.message); }
}
async function doChange(i, what) {
  const a = acct(i.a);
  try {
    if (what === 'trash' || what === 'archive' || what === 'unarchive') await V.change(a, i.id, what);
    else if (what === 'restore') await V.restore(a, i.id);
    else if (what === 'destroy') await V.destroy(a, i.id);
    toast({ trash: 'Moved to the trash', archive: 'Archived', unarchive: 'Back in your vault', restore: 'Restored', destroy: 'Deleted for good' }[what]);
    if (what === 'destroy' || what === 'trash') S.sel = null;
    await refreshAccount(i.a);
  } catch (e) { toast(e.message); }
}

// --- the editor --------------------------------------------------------------------------------------------------------------

export function draftOf(i) {
  return { type: i.type, name: i.name, notes: i.notes || '', folderId: i.folderId, favorite: i.favorite, reprompt: i.reprompt, organizationId: i.organizationId,
    login: { username: i.login?.username || '', password: i.login?.password || '', totp: i.login?.totp || '', uris: (i.login?.uris || []).map((u) => u.uri) },
    card: { ...(i.card || {}) }, identity: { ...(i.identity || {}) }, ssh: { ...(i.ssh || {}) }, fields: (i.fields || []).map((f) => ({ ...f })) };
}
export function blankDraft(type, tpl) {
  const d = draftOf({ type, name: '', fields: [], favorite: false, reprompt: false });
  if (S.route.view === 'folder') d.folderId = S.route.id;
  if (S.route.view === 'favorites') d.favorite = true;
  if (tpl) d.fields = tpl.fields.map(([name, t]) => ({ name, value: '', type: t, linkedId: null }));
  if (type === 1) d.login.uris = [''];
  return d;
}
async function newItemMenu() {
  const choice = await dialog((close) => [h('h2', {}, 'New item'),
    h('div', { className: 'grid2' }, ...[[1, 'Login', 'login'], [3, 'Card', 'card'], [4, 'Identity', 'identity'], [2, 'Secure note', 'note'], [5, 'SSH key', 'ssh']].map(([t, l, ic]) =>
      h('button', { onclick: () => close({ type: t }) }, icon(ic), l))),
    h('p', { className: 'muted', style: 'margin:6px 0 0;font-size:13px' }, 'Ready-made'),
    h('div', { className: 'grid2' }, ...T.TEMPLATES.map((t) => h('button', { onclick: () => close({ type: t.type, tpl: t }) }, icon(TEMPLATE_ICON[t.id]), t.label))),
    h('div', { className: 'acts' }, h('button', { onclick: () => close() }, 'Cancel'))]);
  if (!choice) return;
  const a = await pickAccount('New item');
  if (!a) return;
  if (choice.type === 5 && !choice.tpl) {
    S.editing = { item: null, draft: blankDraft(5), account: a.id };
    const kp = await sshKeyPair().catch(() => null);
    if (kp) Object.assign(S.editing.draft.ssh, kp);
  } else S.editing = { item: null, draft: blankDraft(choice.type, choice.tpl), account: a.id };
  render();
}

/** A new Ed25519 key in OpenSSH format, as Bitwarden's apps make them. */
async function sshKeyPair() {
  const kp = await crypto.subtle.generateKey({ name: 'Ed25519' }, true, ['sign', 'verify']);
  const pub = new Uint8Array(await crypto.subtle.exportKey('raw', kp.publicKey));
  const pkcs8 = new Uint8Array(await crypto.subtle.exportKey('pkcs8', kp.privateKey));
  const seed = pkcs8.slice(-32);
  const te = new TextEncoder(), u32 = (n) => [(n >>> 24) & 255, (n >>> 16) & 255, (n >>> 8) & 255, n & 255];
  const str = (b) => [...u32(b.length), ...b];
  const keyType = te.encode('ssh-ed25519'), pubBlob = new Uint8Array([...str(keyType), ...str(pub)]);
  const check = crypto.getRandomValues(new Uint8Array(4));
  let priv = [...check, ...check, ...str(keyType), ...str(pub), ...str(new Uint8Array([...seed, ...pub])), ...str(te.encode('warden'))];
  for (let n = 1; priv.length % 8; n++) priv.push(n);
  const blob = new Uint8Array([...te.encode('openssh-key-v1\0'), ...str(te.encode('none')), ...str(te.encode('none')), ...str(new Uint8Array()), ...u32(1), ...str(pubBlob), ...str(new Uint8Array(priv))]);
  const b64 = bw.b64(blob).replace(/(.{70})/g, '$1\n');
  const fp = `SHA256:${bw.b64(await bw.sha256(pubBlob)).replace(/=+$/, '')}`;
  return { privateKey: `-----BEGIN OPENSSH PRIVATE KEY-----\n${b64}\n-----END OPENSSH PRIVATE KEY-----\n`, publicKey: `ssh-ed25519 ${bw.b64(pubBlob)}`, fingerprint: fp };
}

function editor(ed) {
  const d = ed.draft, item = ed.item, aid = item?.a || ed.account || unlockedAccounts()[0].id, a = acct(aid);
  const err = h('p', { className: 'err' });
  const field = (label, input) => h('label', { className: 'f' }, label, input);
  const bind = (obj, k, props = {}) => h(props.tag || 'input', { ...props, tag: undefined, value: obj[k] ?? '', oninput: (e) => { obj[k] = e.target.value; } });
  const folders = allOf('folders').filter((f) => f.a === aid);
  const parts = [];
  parts.push(field('Name', bind(d, 'name', { required: true, placeholder: d.type === 1 ? 'e.g. GitHub' : '' })));
  if (d.type === 1) {
    const pw = bind(d.login, 'password', { type: 'password', className: 'mono', autocomplete: 'new-password' });
    const totpIn = bind(d.login, 'totp', { placeholder: 'Secret key or otpauth:// link', className: 'mono' });
    parts.push(field('Username', bind(d.login, 'username', { autocomplete: 'off' })),
      field('Password', h('div', { className: 'with-btn' }, pw,
        iconButton('eye', 'Show', () => { pw.type = pw.type === 'password' ? 'text' : 'password'; }),
        iconButton('gen', 'Generate a password', async () => { const g = await generatorDialog(); if (g) { pw.value = d.login.password = g; pw.type = 'text'; } }))),
      field('Verification code key', h('div', { className: 'with-btn' }, totpIn, iconButton('scan', 'Scan a QR code (from a tab or an image)', async () => {
        const got = await scanQrDialog();
        if (got) { totpIn.value = d.login.totp = got; toast('Key added'); }
      }))));
    const uris = h('div', { style: 'display:grid;gap:6px' });
    const paintUris = () => uris.replaceChildren(...d.login.uris.map((u, n) => h('div', { className: 'with-btn' },
      h('input', { value: u, placeholder: 'https://example.com', oninput: (e) => { d.login.uris[n] = e.target.value; } }),
      iconButton('x', 'Remove', () => { d.login.uris.splice(n, 1); paintUris(); }))),
    h('button', { type: 'button', className: 'text', style: 'justify-self:start', onclick: () => { d.login.uris.push(''); paintUris(); } }, icon('plus'), 'Add website'));
    paintUris();
    parts.push(field('Websites', uris));
  } else if (d.type === 3) {
    parts.push(field('Name on card', bind(d.card, 'cardholderName')),
      h('div', { className: 'grid2' }, field('Number', bind(d.card, 'number', { inputMode: 'numeric', className: 'mono', autocomplete: 'off' })),
        field('Brand', h('select', { onchange: (e) => { d.card.brand = e.target.value; } }, ['', 'Visa', 'Mastercard', 'Amex', 'Discover', 'Diners Club', 'JCB', 'Maestro', 'UnionPay', 'RuPay', 'Other']
          .map((b) => h('option', { value: b, selected: (d.card.brand || '') === b }, b || '—'))))),
      h('div', { className: 'grid3' }, field('Expiry month', bind(d.card, 'expMonth', { placeholder: 'MM', inputMode: 'numeric' })),
        field('Expiry year', bind(d.card, 'expYear', { placeholder: 'YYYY', inputMode: 'numeric' })), field('Security code', bind(d.card, 'code', { type: 'password', inputMode: 'numeric', autocomplete: 'off' }))));
  } else if (d.type === 4) {
    const g = h('div', { className: 'grid2' });
    for (const [f, label] of V.IDENTITY_FIELDS) g.append(field(label, bind(d.identity, f)));
    parts.push(g);
  } else if (d.type === 5) {
    parts.push(field('Private key', bind(d.ssh, 'privateKey', { tag: 'textarea', className: 'mono', rows: 6 })),
      field('Public key', bind(d.ssh, 'publicKey', { className: 'mono' })), field('Fingerprint', bind(d.ssh, 'fingerprint', { className: 'mono' })));
  }
  // custom fields
  const fbox = h('div', { className: 'fields-edit' });
  const paintFields = () => fbox.replaceChildren(...d.fields.map((f, n) => h('div', { className: 'frow' },
    h('input', { value: f.name, placeholder: 'Name', oninput: (e) => { f.name = e.target.value; } }),
    f.type === 2 ? h('select', { onchange: (e) => { f.value = e.target.value; } }, h('option', { value: 'true', selected: f.value === 'true' }, 'Yes'), h('option', { value: 'false', selected: f.value !== 'true' }, 'No'))
      : f.type === 3 ? h('input', { value: 'Linked field', disabled: true })
        : h('input', { value: f.value, type: f.type === 1 ? 'password' : 'text', placeholder: 'Value', oninput: (e) => { f.value = e.target.value; } }),
    h('select', { title: 'Kind', onchange: (e) => { f.type = Number(e.target.value); if (f.type === 2) f.value = f.value === 'true' ? 'true' : 'false'; paintFields(); } },
      [[0, 'Text'], [1, 'Hidden'], [2, 'Yes / no']].map(([v, l]) => h('option', { value: v, selected: f.type === v }, l)), f.type === 3 && h('option', { value: 3, selected: true }, 'Linked')),
    iconButton('x', 'Remove field', () => { d.fields.splice(n, 1); paintFields(); }))),
  h('button', { type: 'button', className: 'text', onclick: () => { d.fields.push({ name: '', value: '', type: 0, linkedId: null }); paintFields(); } }, icon('plus'), 'Add field'));
  paintFields();
  if (!item?.sealed) parts.push(field('Custom fields', fbox));
  parts.push(field('Notes (Markdown works: # headings, - lists, - [ ] checklists, **bold**, links)', bind(d, 'notes', { tag: 'textarea', rows: 5 })));
  if (!item?.sealed) {
    parts.push(field('Folder', h('select', { onchange: (e) => { d.folderId = e.target.value || null; } }, h('option', { value: '' }, 'No folder'),
      folders.map((f) => h('option', { value: f.id, selected: d.folderId === f.id }, f.name)))));
    const fav = h('input', { type: 'checkbox', checked: d.favorite, onchange: (e) => { d.favorite = e.target.checked; } });
    const rp = h('input', { type: 'checkbox', checked: d.reprompt, onchange: (e) => { d.reprompt = e.target.checked; } });
    parts.push(h('label', { className: 'check' }, fav, 'Favorite'), h('label', { className: 'check' }, rp, 'Ask for the master password to show or fill this'));
  }
  const save = h('button', { className: 'primary' }, item ? 'Save' : 'Create');
  const form = h('form', { className: 'edit', onsubmit: (e) => {
    e.preventDefault();
    busy(save, async () => {
      if (d.type === 1 && d.login.totp.trim() && d.login.totp.trim() !== (item?.login?.totp || '')) await bw.totp(d.login.totp.trim()).catch(() => { throw new Error('That verification code key doesn\'t look right'); });
      const saved = await V.save(a, S.keys[aid], d, item);
      toast(saved?._wardenPending ? 'Saved on this computer; it goes to the server when Warden reaches it' : item ? 'Saved' : 'Created');
      S.editing = null;
      await refreshAccount(aid);
      const now = S.data[aid]?.items.find((x) => x.id === saved.id) || allItems().find((x) => x.id === saved.id);
      if (now) S.sel = KEY(now);
      render();
    }, err);
  } }, parts, err, h('div', { className: 'with-btn' }, save, h('button', { type: 'button', onclick: () => { S.editing = null; render(); } }, 'Cancel')));
  const tpl = T.templateOf({ type: d.type, fields: d.fields });
  return h('div', { className: 'pane' }, h('div', { className: 'pane-head' }, h('h1', {}, item ? `Edit ${tpl ? tpl.label.toLowerCase() : V.TYPES[d.type].toLowerCase()}` : `New ${tpl ? tpl.label.toLowerCase() : V.TYPES[d.type].toLowerCase()}`)),
    item?.sealed ? h('div', { className: 'notice' }, 'This login uses Bitwarden\'s newest format: Warden edits its name, username, password, code, websites and notes.') : '', form);
}

// --- small dialogs used by the editor ------------------------------------------------------------------------------------------

/** A quick generator; resolves with the password to use. */
export function generatorDialog() {
  return dialog((close) => {
    const o = { ...T.PASSWORD_DEFAULTS };
    const out = h('div', { className: 'gen-out', style: 'padding:12px 4px' });
    const len = h('input', { type: 'range', min: 8, max: 64, value: o.length });
    const lbl = h('span', {}, `Length ${o.length}`);
    let value = '';
    const make = () => { o.length = Number(len.value); lbl.textContent = `Length ${o.length}`; value = T.password(o); out.replaceChildren(...colored(value)); };
    len.oninput = make;
    const opt = (k, l) => h('label', { className: 'check' }, h('input', { type: 'checkbox', checked: o[k], onchange: (e) => { o[k] = e.target.checked; make(); } }), l);
    make();
    return [h('h2', {}, 'New password'), out, h('label', { className: 'f' }, lbl, len), h('div', { className: 'grid2' }, opt('upper', 'A–Z'), opt('lower', 'a–z'), opt('digits', '0–9'), opt('symbols', '!@#$')),
      h('div', { className: 'acts' }, h('button', { onclick: make }, icon('sync'), 'Again'), h('button', { onclick: () => close() }, 'Cancel'), h('button', { className: 'primary', onclick: () => close(value) }, 'Use it'))];
  });
}

/** Reads an authenticator QR code from the tab you were on (a picture of it) or an image file. */
export function scanQrDialog() {
  return dialog((close) => {
    const err = h('p', { className: 'err' });
    const read = async (img) => {
      const jsQR = (await import('./vendor/jsqr.mjs')).default;
      const c = document.createElement('canvas');
      c.width = img.naturalWidth || img.width; c.height = img.naturalHeight || img.height;
      const g = c.getContext('2d');
      g.drawImage(img, 0, 0);
      const data = g.getImageData(0, 0, c.width, c.height);
      const r = jsQR(data.data, c.width, c.height, { inversionAttempts: 'attemptBoth' });
      if (!r?.data) throw new Error('No QR code found');
      if (!/^otpauth:\/\//i.test(r.data) && !/^steam:/i.test(r.data)) throw new Error('That QR code isn\'t an authenticator key');
      close(r.data);
    };
    const load = (src) => new Promise((ok, no) => { const im = new Image(); im.onload = () => ok(im); im.onerror = () => no(new Error('Couldn\'t read the picture')); im.src = src; });
    const file = h('input', { type: 'file', accept: 'image/*', hidden: true, onchange: () => busy(null, async () => read(await load(URL.createObjectURL(file.files[0]))), err) });
    const tabBtn = h('button', { className: 'primary', onclick: () => busy(tabBtn, async () => {
      const [t] = await chrome.tabs.query({ active: true, lastFocusedWindow: true, url: ['https://*/*', 'http://*/*'] });
      const tabs = t ? [t] : (await chrome.tabs.query({ url: ['https://*/*', 'http://*/*'] })).sort((x, y) => (y.lastAccessed || 0) - (x.lastAccessed || 0));
      if (!tabs[0]) throw new Error('Open the page with the QR code in a tab first');
      await chrome.tabs.update(tabs[0].id, { active: true });
      await new Promise((r) => setTimeout(r, 400));
      const shot = await chrome.tabs.captureVisibleTab(tabs[0].windowId, { format: 'png' });
      await chrome.tabs.update((await chrome.tabs.getCurrent()).id, { active: true });
      await read(await load(shot));
    }, err) }, icon('scan'), 'Scan the last tab I used');
    return [h('h2', {}, 'Scan a QR code'), h('p', { className: 'muted', style: 'margin:0' }, 'Leave the site\'s QR code showing in its tab and Warden takes a picture of that tab, or pick a screenshot.'),
      tabBtn, h('button', { onclick: () => file.click() }, icon('import'), 'Pick an image'), file, err, h('div', { className: 'acts' }, h('button', { onclick: () => close() }, 'Cancel'))];
  });
}

// --- start -----------------------------------------------------------------------------------------------------------------------

async function start() {
  if (!S.accounts.length) return render();
  if (!unlockedAccounts().length) return render();
  for (const a of unlockedAccounts()) await loadAccount(a, { network: false }).catch(() => {});
  const want = new URLSearchParams(location.hash.slice(1));
  if (want.get('view')) S.route = { view: want.get('view'), ...(want.get('type') && { type: Number(want.get('type')) }) };
  if (want.get('item')) S.sel = want.get('item'); // from the popup's Open in the full vault
  render();
  reload();
}

chrome.storage.onChanged.addListener(async (changes, area) => {
  if (area === 'session' && Object.keys(changes).some((k) => k.endsWith(':key'))) {
    const before = unlockedAccounts().length;
    await readKeys();
    if (!unlockedAccounts().length) { S.data = {}; S.sel = null; S.editing = null; S.reprompted.clear(); S.revealed.clear(); render(); }
    else if (unlockedAccounts().length !== before) start();
  }
  if (area === 'local' && changes.used) S.used = changes.used.newValue || {};
});
window.addEventListener('online', () => { if (unlockedAccounts().length) reload(); });
// The popup opens a view or an item in a tab that may be open already: only the part after # changes.
window.addEventListener('hashchange', () => {
  const want = new URLSearchParams(location.hash.slice(1));
  if (!want.get('view')) return;
  S.route = { view: want.get('view'), ...(want.get('type') && { type: Number(want.get('type')) }) };
  S.sel = want.get('item') || null;
  S.editing = null;
  render();
});
document.addEventListener('keydown', (e) => {
  if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'f' && root.querySelector('.search')) { e.preventDefault(); root.querySelector('.search').focus(); }
  if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 's' && !S.editing) { e.preventDefault(); reload(); }
});

(async () => {
  await loadSettings();
  await readKeys();
  await start();
})();
