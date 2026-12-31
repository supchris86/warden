// Small UI helpers for Warden's tab: elements, icons, dialogs, toasts and the clipboard.
import qrcode from './vendor/qrcode.mjs';

export function h(tag, props = {}, ...kids) {
  const el = document.createElement(tag);
  for (const [k, v] of Object.entries(props || {})) {
    if (v == null || v === false) continue;
    if (k.startsWith('on') && typeof v === 'function') el.addEventListener(k.slice(2), v);
    else if (k === 'style' && typeof v === 'string') el.style.cssText = v;
    else if (k === 'dataset') Object.assign(el.dataset, v);
    else if (k in el && k !== 'list') el[k] = v;
    else el.setAttribute(k, v === true ? '' : v);
  }
  el.append(...kids.flat(Infinity).filter((x) => x != null && x !== false && x !== ''));
  return el;
}

// Icons (24px, stroked), drawn for Warden.
const PATHS = {
  shrink: 'M4 14h6v6M20 10h-6V4M14 10l7-7M3 21l7-7',
  home: 'M3 11 12 4l9 7v9a1 1 0 0 1-1 1h-5v-6H9v6H4a1 1 0 0 1-1-1z',
  all: 'M4 6h16M4 12h16M4 18h16',
  star: 'm12 3 2.8 5.7 6.2.9-4.5 4.4 1 6.2L12 17.3 6.5 20.2l1-6.2L3 9.6l6.2-.9z',
  clock: 'M12 7v5l3 2M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18z',
  login: 'M15 7a4 4 0 1 1-4 6.7L4 21H2v-3h2v-2h2v-2l2.3-2.3A4 4 0 0 1 15 7zM16.5 8.5h.01',
  card: 'M3 6h18v12H3zM3 10h18M7 15h3',
  identity: 'M4 5h16v14H4zM9 11a2 2 0 1 0 0-4 2 2 0 0 0 0 4zM6 16c.6-1.6 1.7-2.5 3-2.5s2.4.9 3 2.5M14 9h4M14 13h4',
  note: 'M6 3h9l4 4v14H6zM14 3v5h5M9 12h7M9 16h7',
  ssh: 'M4 5h16v14H4zM7 10l3 2-3 2M12 15h5',
  folder: 'M3 6h6l2 2h10v11H3z',
  collection: 'M4 7h16v12H4zM7 4h10',
  archive: 'M3 4h18v4H3zM5 8v12h14V8M10 12h4',
  trash: 'M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13',
  code: 'M12 7v5l3 2M5 3 3 5M19 3l2 2M12 21a8 8 0 1 0 0-16 8 8 0 0 0 0 16z',
  gen: 'M4 20 14 10M14 4v3M14 13v3M10 7h3M18 7h3M17 4l1 1M17 10l1-1M20 13l-1-1',
  send: 'm4 12 16-8-6 16-2-7z',
  shield: 'M12 3 4 6v6c0 5 3.5 8 8 9 4.5-1 8-4 8-9V6zM9 12l2 2 4-4',
  import: 'M12 3v12M7 10l5 5 5-5M4 19h16',
  export: 'M12 15V3M7 8l5-5 5 5M4 19h16',
  kit: 'M6 3h12v18H6zM9 7h6M9 11h6M9 15h3',
  settings: 'M12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM19.4 15a1.7 1.7 0 0 0 .3 1.8l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.7 1.7 0 0 0-1.8-.3 1.7 1.7 0 0 0-1 1.5V21a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-1.1-1.5 1.7 1.7 0 0 0-1.8.3l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.7 1.7 0 0 0 .3-1.8 1.7 1.7 0 0 0-1.5-1H3a2 2 0 1 1 0-4h.1a1.7 1.7 0 0 0 1.5-1.1 1.7 1.7 0 0 0-.3-1.8l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.7 1.7 0 0 0 1.8.3H9a1.7 1.7 0 0 0 1-1.5V3a2 2 0 1 1 4 0v.1a1.7 1.7 0 0 0 1 1.5 1.7 1.7 0 0 0 1.8-.3l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.7 1.7 0 0 0-.3 1.8V9a1.7 1.7 0 0 0 1.5 1H21a2 2 0 1 1 0 4h-.1a1.7 1.7 0 0 0-1.5 1z',
  lock: 'M6 11h12v10H6zM8 11V7a4 4 0 0 1 8 0v4',
  sync: 'M20 11a8 8 0 0 0-14.9-3M4 4v4h4M4 13a8 8 0 0 0 14.9 3M20 20v-4h-4',
  plus: 'M12 5v14M5 12h14',
  chevron: 'M6 15l6-6 6 6',
  copy: 'M9 9h11v11H9zM5 15H4V4h11v1',
  eye: 'M2 12s3.6-7 10-7 10 7 10 7-3.6 7-10 7-10-7-10-7zM12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6z',
  eyeOff: 'M3 3l18 18M10.6 5.1A10 10 0 0 1 12 5c6.4 0 10 7 10 7a17 17 0 0 1-3.2 4M6.6 6.6A17 17 0 0 0 2 12s3.6 7 10 7a9.7 9.7 0 0 0 5.4-1.6M9.9 9.9a3 3 0 0 0 4.2 4.2',
  open: 'M14 4h6v6M20 4l-9 9M18 14v6H4V6h6',
  edit: 'M4 20h4L19 9l-4-4L4 16zM14 6l4 4',
  clone: 'M8 8h12v12H8zM4 16V4h12',
  share: 'M18 8a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM6 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM18 22a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM8.6 13.5l6.8 4M15.4 6.5l-6.8 4',
  large: 'M4 7V4h16v3M9 20h6M12 4v16',
  key: 'M15 7a4 4 0 1 1-4 6.7L4 21H2v-3h2v-2h2v-2l2.3-2.3A4 4 0 0 1 15 7z',
  wifi: 'M2 9a15 15 0 0 1 20 0M5 12.5a10 10 0 0 1 14 0M8.5 16a5 5 0 0 1 7 0M12 19.5h.01',
  bank: 'M3 10 12 4l9 6M5 10v8M9 10v8M15 10v8M19 10v8M3 20h18',
  passport: 'M6 3h12v18H6zM12 13a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM9 17h6',
  car: 'M5 17h14v-5l-2-5H7l-2 5zM7 17v2M17 17v2M5 12h14',
  disc: 'M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM12 14a2 2 0 1 0 0-4 2 2 0 0 0 0 4z',
  server: 'M4 4h16v6H4zM4 14h16v6H4zM8 7h.01M8 17h.01',
  coin: 'M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM9 9h4.5a1.5 1.5 0 0 1 0 3H9m0 0h5a1.5 1.5 0 0 1 0 3H9M9 9v6M11 7v2M11 15v2',
  attach: 'M21 11l-8.5 8.5a5 5 0 0 1-7-7L14 4a3.5 3.5 0 0 1 5 5l-8.5 8.5a2 2 0 0 1-3-3L15 7',
  download: 'M12 4v11M7 10l5 5 5-5M5 20h14',
  history: 'M3 12a9 9 0 1 0 3-6.7L3 8M3 3v5h5M12 8v4l3 2',
  qr: 'M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h2v2h-2zM18 14h2v2h-2zM14 18h2v2h-2zM18 18h2v2h-2z',
  scan: 'M4 8V4h4M16 4h4v4M20 16v4h-4M8 20H4v-4M4 12h16',
  bell: 'M6 16V11a6 6 0 0 1 12 0v5l2 2H4zM10 21h4',
  check: 'M5 12l5 5 9-10',
  x: 'M6 6l12 12M18 6 6 18',
  user: 'M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4 21c1-4 4-6 8-6s7 2 8 6',
  sun: 'M12 17a5 5 0 1 0 0-10 5 5 0 0 0 0 10zM12 1v2M12 21v2M4.2 4.2l1.4 1.4M18.4 18.4l1.4 1.4M1 12h2M21 12h2M4.2 19.8l1.4-1.4M18.4 5.6l1.4-1.4',
  moon: 'M21 12.8A9 9 0 1 1 11.2 3 7 7 0 0 0 21 12.8z',
  change: 'M4 12a8 8 0 0 1 14-5.3L20 9M20 4v5h-5M20 12a8 8 0 0 1-14 5.3L4 15M4 20v-5h5',
  plane: 'M10 14 3 11l1-2 8 1 4-5c1-1 3-1 3 0s0 2-1 3l-5 4 1 8-2 1-3-7z',
  print: 'M6 9V3h12v6M6 18H4v-7h16v7h-2M7 14h10v7H7z',
  fp: 'M12 11v3a8 8 0 0 1-2 5M8 8.5A5 5 0 0 1 17 11v2a12 12 0 0 1-1 5M5 13v-2a7 7 0 0 1 1-3.6M18.6 7A9 9 0 0 1 21 13M12 3a9 9 0 0 1 3.6.8',
  approve: 'M9 12l2 2 4-4M12 3 4 6v6c0 5 3.5 8 8 9 4.5-1 8-4 8-9V6z',
};
export function icon(name, extra = '') {
  const s = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  s.setAttribute('viewBox', '0 0 24 24');
  s.setAttribute('class', `i ${extra}`);
  const p = document.createElementNS('http://www.w3.org/2000/svg', 'path');
  p.setAttribute('d', PATHS[name] || PATHS.note);
  s.append(p);
  return s;
}
export const iconButton = (name, title, onclick, cls = '') => h('button', { type: 'button', className: `icon ${cls}`, title, 'aria-label': title, onclick }, icon(name));

let toastTimer;
export function toast(text) {
  let t = document.getElementById('toast');
  if (!t) document.body.append((t = h('div', { id: 'toast', role: 'status' })));
  t.textContent = text;
  t.classList.add('show');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => t.classList.remove('show'), 2600);
}

/** A modal dialog. build(close) returns its content; resolves with what close() was given. */
export function dialog(build) {
  return new Promise((resolve) => {
    const d = h('dialog', {});
    const close = (v) => { d.close(); d.remove(); resolve(v); };
    d.addEventListener('cancel', (e) => { e.preventDefault(); close(undefined); });
    d.append(h('div', { className: 'dlg' }, build(close)));
    document.body.append(d);
    d.showModal();
    d.querySelector('input, textarea, select')?.focus();
  });
}
export const confirmDialog = (title, text, ok = 'OK', danger = false) => dialog((close) => [
  h('h2', {}, title), text && h('p', { className: 'muted', style: 'margin:0' }, text),
  h('div', { className: 'acts' }, h('button', { onclick: () => close(false) }, 'Cancel'), h('button', { className: danger ? 'danger' : 'primary', onclick: () => close(true) }, ok)),
]);
/** Asks for one value; resolves with it, or undefined when cancelled. */
export const promptDialog = (title, { label = '', value = '', type = 'text', ok = 'OK', text = '' } = {}) => dialog((close) => {
  const input = h('input', { type, value, required: true, autocomplete: type === 'password' ? 'current-password' : 'off' });
  return h('form', { className: 'edit', onsubmit: (e) => { e.preventDefault(); close(input.value); } },
    h('h2', {}, title), text && h('p', { className: 'muted', style: 'margin:0' }, text), h('label', { className: 'f' }, label, input),
    h('div', { className: 'acts' }, h('button', { type: 'button', onclick: () => close(undefined) }, 'Cancel'), h('button', { className: 'primary' }, ok)));
});

/** Disables a button while fn runs; shows the error in el (or a toast). */
export async function busy(btn, fn, errEl) {
  if (btn) btn.disabled = true;
  if (errEl) errEl.textContent = '';
  try { return await fn(); } catch (e) { const m = e?.message || String(e); if (errEl) errEl.textContent = m; else toast(m); return undefined; } finally { if (btn) btn.disabled = false; }
}

/** Copies text; secrets are cleared from the clipboard after the time set in Settings (by the background). */
export async function copy(text, what = 'Copied', secret = true) {
  try { await navigator.clipboard.writeText(text); } catch { toast('Couldn\'t copy: click in the page and try again'); return; }
  toast(what);
  if (secret) chrome.runtime.sendMessage({ wardenClip: true }).catch(() => {});
}

/** A QR code as an SVG element (UTF-8 text). */
export function qr(text) {
  const q = qrcode(0, 'M');
  q.addData(unescape(encodeURIComponent(text)), 'Byte');
  q.make();
  const box = h('div', {});
  box.innerHTML = q.createSvgTag({ cellSize: 6, margin: 2, scalable: true });
  return box.firstElementChild;
}

/** Characters coloured by kind (digits, symbols), as Warden shows passwords. */
export function colored(text) {
  return [...text].map((c) => (/\d/.test(c) ? h('span', { className: 'd' }, c) : /[^A-Za-z0-9]/.test(c) ? h('span', { className: 's' }, c) : c));
}
export const fmtDate = (s) => { const d = new Date(s); return Number.isNaN(+d) ? '' : d.toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'short' }); };
export const download = (name, data, type = 'application/octet-stream') => {
  const url = URL.createObjectURL(data instanceof Blob ? data : new Blob([data], { type }));
  h('a', { href: url, download: name }).click();
  setTimeout(() => URL.revokeObjectURL(url), 10000);
};
