// Autofill and notification settings, kept in the same `settings` object as the vault tab's (local storage), shared by
// the popup, the vault tab and the service worker.
export const AUTOFILL = {
  inlineMenu: true, // the menu under login fields
  menuCards: true, menuIdentities: true, // ...and under card and address fields
  menuOnClick: false, // only when the field is clicked, not when it gets focus
  vaultCards: false, vaultIdentities: false, // cards and identities among the popup's Autofill suggestions
  autoload: false, autoloadDefault: true, // fill on page load, and whether logins without their own choice do
  fillAssist: true, contextMenu: true, copyTotp: true, uriMatch: 0, blocked: [],
  askPasskeys: true, askAdd: true, askUpdate: true,
};
export const MATCHES = [[0, 'Base domain (recommended)'], [1, 'Host'], [2, 'Starts with'], [4, 'Regular expression'], [3, 'Exact'], [5, 'Never']];

export const withDefaults = (s) => {
  const out = { ...AUTOFILL, ...(s && typeof s === 'object' ? s : {}) };
  if (!Array.isArray(out.blocked)) out.blocked = [];
  return out;
};
/** A host written the way people do (with or without https:// or a path) as a bare lower-case host, or ''. */
export function cleanHost(text) {
  const t = String(text || '').trim().toLowerCase();
  if (!t) return '';
  try { return new URL(/^[a-z][\w+.-]*:\/\//.test(t) ? t : `https://${t}`).hostname.replace(/^www\./, '').replace(/\.$/, ''); } catch { return ''; }
}
/** Whether the page's host is one of these or under one of them (blocking example.com blocks www.example.com). */
export function blockedHost(list, url) {
  let host;
  try { host = new URL(url).hostname.toLowerCase().replace(/\.$/, ''); } catch { return false; }
  return (list || []).some((b) => typeof b === 'string' && b && (host === b || host.endsWith(`.${b}`)));
}
