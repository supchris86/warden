// Background features from Warden for Android, for the browser: clearing copied secrets from the clipboard, locking
// when the computer is idle or locked, breach alerts, scheduled backups, notifications for sign-in approvals, the
// right-click menu (generate a password into a field, open the vault) and keyboard shortcuts. Imported by background.js.
import * as bw from './bw.js';
import * as V from './vault.js';
import * as T from './tools.js';
import * as B from './backup.js';

const C = globalThis.chrome;
const local = C.storage.local, session = C.storage.session;
const DEFAULTS = { clipSeconds: 30, autoLock: 'restart', breachAlerts: false, approvals: true };
const settings = async () => ({ ...DEFAULTS, ...((await local.get('settings')).settings || {}) });
const openVault = async (hash = '') => {
  const url = C.runtime.getURL('app.html');
  const [tab] = await C.tabs.query({ url: `${url}*` });
  if (tab) { await C.tabs.update(tab.id, { active: true, ...(hash && { url: `${url}#${hash}` }) }); await C.windows.update(tab.windowId, { focused: true }).catch(() => {}); }
  else await C.tabs.create({ url: `${url}${hash ? `#${hash}` : ''}` });
};

// --- clipboard: cleared after the set time, only if it still holds what Warden copied ---------------------------------------

async function offscreen() {
  if (!C.offscreen) return false;
  if (await C.offscreen.hasDocument?.()) return true;
  await C.offscreen.createDocument({ url: 'offscreen.html', reasons: ['CLIPBOARD'], justification: 'Clear copied passwords from the clipboard after the time set in Settings' }).catch(() => {});
  return true;
}
const sha = async (s) => bw.b64(await bw.sha256(s || ''));
async function clipboardNow() { if (!(await offscreen())) return null; return (await C.runtime.sendMessage({ wardenClipCheck: true }).catch(() => null))?.now ?? null; }
async function scheduleClear() {
  const { clipSeconds } = await settings();
  if (!clipSeconds) return;
  const now = await clipboardNow();
  if (now == null || !now) return;
  await session.set({ clip: { hash: await sha(now), at: Date.now() + clipSeconds * 1000 } });
  if (clipSeconds >= 30 && C.alarms) C.alarms.create('warden-clip', { when: Date.now() + clipSeconds * 1000 });
  else setTimeout(clearIfSame, clipSeconds * 1000);
}
async function clearIfSame() {
  const { clip } = await session.get('clip');
  if (!clip) return;
  await session.remove('clip');
  const now = await clipboardNow();
  if (now != null && (await sha(now)) === clip.hash) await C.runtime.sendMessage({ wardenClipClear: true }).catch(() => {});
}

// --- locking --------------------------------------------------------------------------------------------------------------------

// timedOut: by the session timeout, which may be set to log out instead (Settings > Account security).
async function lockAll(timedOut) {
  if (timedOut && (await settings()).timeoutAction === 'logout') for (const a of await V.accounts()) await V.logOut(a).catch(() => {});
  await V.lockAll();
  C.notifications?.clear?.('warden-approval');
}
async function configureIdle() {
  if (!C.idle) return;
  const { autoLock } = await settings();
  const minutes = Number(autoLock);
  C.idle.setDetectionInterval(minutes > 0 ? Math.min(14400, Math.max(60, minutes * 60)) : 15 * 60); // Chrome's range: 15 s to 4 h
}
C.idle?.onStateChanged.addListener(async (state) => {
  const { autoLock } = await settings();
  if (autoLock === 'restart') return;
  if (state === 'locked' || (state === 'idle' && Number(autoLock) > 0)) await lockAll(true);
});
// "On browser restart" with Log out: the vaults are signed out when the browser starts again (Never lock keeps them).
C.runtime.onStartup?.addListener(async () => {
  const s = await settings(), { neverLock } = await local.get('neverLock');
  if (s.timeoutAction === 'logout' && s.autoLock === 'restart' && !neverLock) for (const a of await V.accounts()) await V.logOut(a).catch(() => {});
});

// --- the minute tick: approvals, breach alerts, backups (only while a vault is open) ----------------------------------------------

const unlockedAccounts = async () => { const out = []; for (const a of await V.accounts()) { const k = await V.keyOf(a); if (k) out.push([a, k]); } return out; };
async function tick() {
  const s = await settings(), open = await unlockedAccounts();
  if (!open.length) return;
  if (s.approvals) for (const [a] of open) {
    try {
      const reqs = await V.authRequests(a);
      const { seen = [] } = await session.get('seen');
      const fresh = reqs.filter((r) => !seen.includes(r.id));
      if (fresh.length) {
        await session.set({ seen: [...seen, ...fresh.map((r) => r.id)].slice(-50) });
        C.notifications?.create('warden-approval', { type: 'basic', iconUrl: 'icons/128.png', title: 'Sign-in request', priority: 2, requireInteraction: true,
          message: `${fresh[0].device}${fresh[0].ip ? ` (${fresh[0].ip})` : ''} wants to log in to ${a.email}. Open Warden to check the fingerprint phrase and approve.` });
      }
    } catch {}
  }
  const { breachLast = 0, backupLast = 0 } = await local.get(['breachLast', 'backupLast']);
  if (s.breachAlerts && Date.now() - breachLast > 86400e3) {
    await local.set({ breachLast: Date.now() });
    breachCheck(open).catch(() => {});
  }
  if (Date.now() - backupLast > 3600e3) {
    await local.set({ backupLast: Date.now() });
    for (const [a, k] of open) await B.maybeRun(a, k).catch((e) => C.notifications?.create(`warden-backup-${a.id}`, { type: 'basic', iconUrl: 'icons/128.png', title: 'Backup didn\'t work', message: e.message }));
  }
}
/** Notifies when a password is in a breach it wasn't in before. Item names stay out of the notification. */
async function breachCheck(open) {
  let items = [];
  for (const [a, k] of open) { const saved = await V.savedSync(a); if (saved) items = items.concat((await V.openSync(saved, k, a.id)).items); }
  const counts = await T.exposed(items);
  const { breachSeen = {} } = await local.get('breachSeen');
  const hashes = {};
  for (const i of items) if (counts[`${i.a}:${i.id}`]) hashes[`${i.a}:${i.id}`] = (await bw.sha256(i.login.password)).slice(0, 8).join(',');
  const fresh = Object.entries(hashes).filter(([k, hsh]) => breachSeen[k] !== hsh);
  await local.set({ breachSeen: hashes });
  if (fresh.length) C.notifications?.create('warden-breach', { type: 'basic', iconUrl: 'icons/128.png', title: 'A password showed up in a breach',
    message: `${fresh.length} of your passwords ${fresh.length === 1 ? 'is' : 'are'} in a data breach. Open Watchtower to change ${fresh.length === 1 ? 'it' : 'them'}.` });
}

C.notifications?.onClicked.addListener((id) => {
  C.notifications.clear(id);
  if (id === 'warden-approval') openVault('view=approvals');
  else if (id === 'warden-breach') openVault('view=watchtower');
  else if (id.startsWith('warden-backup')) openVault('view=settings');
});

C.alarms?.onAlarm.addListener((a) => {
  if (a.name === 'warden-clip') clearIfSame();
  if (a.name === 'warden-tick') tick().catch(() => {});
});
C.alarms?.create('warden-tick', { periodInMinutes: 1 });

// --- right-click menu and shortcuts -------------------------------------------------------------------------------------------------

const newPassword = async () => T.password((await local.get('gen')).gen?.pw || undefined);
async function menus() {
  if (!C.contextMenus) return;
  const { contextMenu = true } = await settings(); // Settings > Autofill > Show context menu options
  C.contextMenus.removeAll(() => {
    if (!contextMenu) return;
    C.contextMenus.create({ id: 'warden-generate', title: 'Generate a password here', contexts: ['editable'] });
    C.contextMenus.create({ id: 'warden-open', title: 'Open the Warden vault', contexts: ['action'] });
    C.contextMenus.create({ id: 'warden-lock', title: 'Lock Warden', contexts: ['action'] });
  });
}
// Warden as Brave's password manager (Settings > Autofill): asked for again when the browser starts, in case Brave
// dropped it, so "Offer to save passwords and passkeys" stays off.
async function keepManager() {
  if (!(await settings()).defaultManager || !C.privacy?.services) return;
  for (const k of ['passwordSavingEnabled', 'autofillAddressEnabled', 'autofillCreditCardEnabled']) await C.privacy.services[k]?.set({ value: false }).catch(() => {});
}
C.runtime.onInstalled?.addListener(() => keepManager().catch(() => {}));
C.runtime.onStartup?.addListener(() => keepManager().catch(() => {}));
C.runtime.onInstalled?.addListener(menus);
C.runtime.onStartup?.addListener(menus);
C.contextMenus?.onClicked.addListener(async (info, tab) => {
  if (info.menuItemId === 'warden-open') return openVault();
  if (info.menuItemId === 'warden-lock') return lockAll();
  if (info.menuItemId === 'warden-generate' && tab?.id) {
    const pw = await newPassword();
    await C.scripting.executeScript({ target: { tabId: tab.id, frameIds: [info.frameId || 0] }, args: [pw], func: (p) => {
      const el = document.activeElement;
      if (!el || !('value' in el)) return;
      const set = Object.getOwnPropertyDescriptor(Object.getPrototypeOf(el), 'value')?.set;
      set ? set.call(el, p) : (el.value = p);
      el.dispatchEvent(new Event('input', { bubbles: true }));
      el.dispatchEvent(new Event('change', { bubbles: true }));
    } }).catch(() => {});
  }
});
C.commands?.onCommand.addListener(async (command) => {
  if (command === 'open-vault') openVault();
  if (command === 'lock') lockAll();
  if (command === 'generate-password') {
    if (!(await offscreen())) return;
    const pw = await newPassword();
    await C.runtime.sendMessage({ wardenClipWrite: pw }).catch(() => {});
    scheduleClear();
    C.notifications?.create('warden-gen', { type: 'basic', iconUrl: 'icons/128.png', title: 'Warden', message: 'A new password is copied.' });
  }
});

// The full vault back to the toolbar popup: close its tab, then open the popup in that window. Where the browser
// won't open the popup for us, a popup-sized window at the top right does the same job.
async function shrinkTo(tab) {
  const win = await C.windows.get(tab.windowId).catch(() => null);
  await C.tabs.remove(tab.id).catch(() => {});
  try { await C.action.openPopup({ windowId: tab.windowId }); return; } catch { /* fall through */ }
  const width = 400, height = 600;
  await C.windows.create({ url: C.runtime.getURL('popup.html'), type: 'popup', width, height, focused: true,
    ...(win && { left: Math.max(0, win.left + win.width - width - 16), top: win.top + 80 }) })
    .catch(() => C.windows.create({ url: C.runtime.getURL('popup.html'), type: 'popup', width, height, focused: true })); // a place off the screen is refused
}

// The toolbar popup opened over the full vault: that tab closes, and the popup stays (or opens again if closing the
// tab took it away).
async function closeVaultTab(id) {
  const tab = await C.tabs.get(id).catch(() => null);
  if (!tab || !String(tab.url || '').startsWith(C.runtime.getURL('app.html'))) return;
  await C.tabs.remove(id).catch(() => {});
  // Closing the tab on screen can take the toolbar popup with it. Watch for a second; if it went, open it again, and
  // where the browser won't, open the same page in a popup-sized window, so pressing the button always shows Warden.
  for (let i = 0; i < 6; i++) {
    await new Promise((r) => setTimeout(r, 180));
    const open = await C.runtime.getContexts?.({ contextTypes: ['POPUP'] }).catch(() => null);
    if (open && open.length) continue;
    const win = await C.windows.get(tab.windowId).catch(() => null);
    try { await C.action.openPopup(win ? { windowId: tab.windowId } : {}); return; } catch { /* fall through */ }
    const width = 400, height = 600;
    await C.windows.create({ url: C.runtime.getURL('popup.html'), type: 'popup', width, height, focused: true,
      ...(win && { left: Math.max(0, win.left + win.width - width - 16), top: win.top + 80 }) })
      .catch(() => C.windows.create({ url: C.runtime.getURL('popup.html'), type: 'popup', width, height, focused: true })).catch(() => {}); // a place off the screen is refused
    return;
  }
}

// --- the Windows Hello window ------------------------------------------------------------------------------------------------
// Windows Hello needs a page with the focus, which the toolbar popup loses as soon as the prompt opens. So the popup and the
// vault tab both ask here: one popup-sized Warden window at the top right of the browser (where the toolbar popup sits), or
// the one already open brought to the front. from: 'popup' (it reopens the toolbar popup when done) or 'tab' (the vault tab
// that asked unlocks by itself and comes back to the front).
async function helloWindow(from = 'popup', center = null) {
  const url = C.runtime.getURL(`popup.html#unlock=${from === 'tab' ? 'hello-tab' : 'hello'}`);
  const open = await C.tabs.query({ url: C.runtime.getURL('popup.html') + '*' }).catch(() => []);
  // A Windows Hello window left from before (stuck behind Windows' prompt, or hidden after a Hello that never answered) is
  // closed, never brought back: each try starts fresh, so a stuck window can't swallow every later click.
  for (const t of open.filter((x) => /#unlock=hello/.test(x.url || x.pendingUrl || ''))) await C.windows.remove(t.windowId).catch(() => {});
  const win = await C.windows.getLastFocused({ windowTypes: ['normal'] }).catch(() => null);
  // From the toolbar popup: small and blank in the middle of the screen, where Windows' own Windows Hello prompt covers it,
  // so all you see is that prompt (it grows into the unlock screen if Hello is cancelled). Otherwise where the popup sits.
  // hidden behind Windows' prompt (small and blank in the middle of the screen), as in 0.9.17; it grows into the unlock
  // screen only if Hello is cancelled, fails or doesn't answer within 20 s
  const hide = from === 'popup' && center && Number.isFinite(center.x) && Number.isFinite(center.y);
  const width = hide ? 300 : 400, height = hide ? 200 : 600;
  const where = hide ? { left: Math.round(center.x - width / 2), top: Math.round(center.y - height / 2) }
    : win && { left: Math.max(0, win.left + win.width - width - 16), top: win.top + 80 };
  // Chrome refuses a place that's mostly off the screen (a small or odd screen): then wherever it puts windows
  await C.windows.create({ url, type: 'popup', width, height, focused: true, ...where })
    .catch(() => C.windows.create({ url, type: 'popup', width, height, focused: true }));
}

// Stray Windows Hello windows from an earlier run (the browser closed mid-unlock, or the extension restarted) are closed
// whenever the background starts, so nothing invisible is left holding the focus.
async function closeStrayHelloWindows() {
  const open = await C.tabs.query({ url: C.runtime.getURL('popup.html') + '*' }).catch(() => []);
  for (const t of open.filter((x) => /#unlock=hello/.test(x.url || x.pendingUrl || ''))) await C.windows.remove(t.windowId).catch(() => {});
}
C.runtime.onStartup?.addListener(() => closeStrayHelloWindows().catch(() => {}));
C.runtime.onInstalled?.addListener(() => closeStrayHelloWindows().catch(() => {}));

// --- messages ---------------------------------------------------------------------------------------------------------------------

C.runtime.onMessage.addListener((m, sender) => {
  if (sender.id !== C.runtime.id) return;
  if (m?.wardenClip) scheduleClear().catch(() => {});
  if (m?.wardenSettings) { // The Windows Hello window asks for the toolbar popup from here when the browser won't open it from that window.
C.runtime.onMessage.addListener((m, sender, reply) => {
  if (sender.id !== C.runtime.id || !('wardenOpenPopup' in (m || {}))) return;
  (async () => {
    const id = Number.isInteger(m.wardenOpenPopup) ? m.wardenOpenPopup : undefined;
    for (let i = 0; i < 3; i++) {
      try {
        if (id !== undefined) await C.windows.update(id, { focused: true }).catch(() => {});
        await new Promise((ok) => setTimeout(ok, 150));
        await C.action.openPopup(id !== undefined ? { windowId: id } : {});
        return true;
      } catch { await new Promise((ok) => setTimeout(ok, 250)); }
    }
    return false;
  })().then(reply, () => reply(false));
  return true;
});
configureIdle().catch(() => {}); menus().catch(() => {}); }
  if (m?.wardenShrink && sender.tab) shrinkTo(sender.tab).catch(() => {});
  if (Number.isInteger(m?.wardenCloseVaultTab) && !sender.tab) closeVaultTab(m.wardenCloseVaultTab).catch(() => {});
  if (m?.wardenOpen) openVault(typeof m.wardenOpen === 'string' ? m.wardenOpen : '');
  if (m?.wardenHello) helloWindow(m.wardenHello, m.center).catch(() => {});
  if (m?.wardenReload) C.runtime.reload();
});
configureIdle().catch(() => {});
