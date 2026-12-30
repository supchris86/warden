// The background's hands on the clipboard (a service worker has none): reads it to check it still holds what Warden
// copied, clears it after the time set in Settings, and writes a new password from the "copy a new password" shortcut.
const box = () => document.getElementById('t');
function write(text) {
  const put = (e) => { e.clipboardData.setData('text/plain', text); e.preventDefault(); };
  document.addEventListener('copy', put, { once: true });
  box().focus();
  document.execCommand('copy');
}
chrome.runtime.onMessage.addListener((m, _sender, reply) => {
  if (m?.wardenClipCheck) {
    const t = box();
    t.value = '';
    t.focus();
    document.execCommand('paste');
    reply({ now: t.value });
    t.value = '';
    return true;
  }
  if (m?.wardenClipClear) write('');
  if (typeof m?.wardenClipWrite === 'string') write(m.wardenClipWrite);
});
