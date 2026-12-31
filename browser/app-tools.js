// Warden's tools and settings in the tab: Generator, Send, Watchtower, sign-in approvals, import, export, Emergency
// Kit, fingerprint phrase, and Settings (appearance, security, protection, accounts).
import * as bw from './bw.js';
import * as V from './vault.js';
import * as T from './tools.js';
import * as U from './unlock.js';
import * as B from './backup.js';
import { S, acct, unlockedAccounts, allItems, go, reload, refreshAccount, saveSetting, pickAccount, findItem, lock } from './app.js';
import { h, icon, iconButton, toast, dialog, confirmDialog, promptDialog, busy, copy, qr, colored, fmtDate, download } from './ui.js';

const local = chrome.storage.local;
const pane = (...kids) => h('div', { className: 'pane' }, ...kids);
const head = (title, sub) => h('div', { className: 'pane-head' }, h('div', { className: 'grow' }, h('h1', {}, title), sub && h('div', { className: 'sub' }, sub)));
const card = (title, ...kids) => h('div', { className: 'card' }, title && h('h3', {}, title), ...kids);
const row = (main, sub, ...acts) => h('div', { className: 'row' }, h('div', { className: 'grow' }, h('div', { className: 'val' }, main), sub && h('div', { className: 'lbl' }, sub)), acts.length ? h('div', { className: 'acts' }, ...acts) : '');
const chips = (opts, get, set) => { const box = h('div', { className: 'chips' }); const paint = () => box.replaceChildren(...opts.map(([v, l]) => h('button', { type: 'button', className: `chip${get() === v ? ' on' : ''}`, onclick: () => { set(v); paint(); } }, l))); paint(); return box; };
const openItem = (i) => { S.route = { view: 'all' }; S.sel = `${i.a}:${i.id}`; S.editing = null; S.query = ''; import('./app.js').then((m) => m.render()); };

export async function tool(r, body) {
  const views = { generator, send, watchtower, approvals, import: importView, export: exportView, settings, kit };
  try { body.append(await (views[r.view] || settings)(r)); }
  catch (e) { body.append(pane(h('div', { className: 'notice err' }, `Something went wrong: ${e.message}`))); console.error(e); }
}

// --- generator ---------------------------------------------------------------------------------------------------------------

async function genHistory(add) {
  const a = unlockedAccounts()[0], key = S.keys[a.id], k = `${a.id}:genhist`;
  const { [k]: enc } = await local.get(k);
  let list = [];
  try { list = enc ? JSON.parse(new TextDecoder().decode(await bw.decrypt(enc, key))) : []; } catch {}
  if (add) { list = [{ v: add, at: Date.now() }, ...list.filter((x) => x.v !== add)].slice(0, 50); await local.set({ [k]: await bw.encrypt(JSON.stringify(list), key) }); }
  return list;
}
async function generator() {
  const { gen } = await local.get('gen');
  const st = { mode: 'password', pw: { ...T.PASSWORD_DEFAULTS }, ph: { ...T.PHRASE_DEFAULTS }, pinLen: 6, user: 'word', uw: { capitalize: false, number: true }, email: '', domain: '', site: '', ...(gen || {}) };
  st.pw = { ...T.PASSWORD_DEFAULTS, ...st.pw }; st.ph = { ...T.PHRASE_DEFAULTS, ...st.ph }; st.uw = { capitalize: false, number: true, ...st.uw };
  const save = () => local.set({ gen: { mode: st.mode, pw: st.pw, ph: st.ph, pinLen: st.pinLen, user: st.user, uw: st.uw, email: st.email, domain: st.domain } });
  const out = h('div', { className: 'gen-out' }), meter = h('div', { className: 'bar' }, h('i')), strength = h('div', { className: 'lbl', style: 'padding:0 18px 12px' });
  const opts = h('div', { style: 'padding:6px 18px 16px;display:grid;gap:12px' });
  const err = h('p', { className: 'err', style: 'padding:0 18px' });
  const hist = h('div');
  let value = '';
  const show = (v, bits) => { value = v; out.replaceChildren(...colored(v)); const p = Math.min(1, (bits || 0) / 120); meter.firstChild.style.width = `${p * 100}%`; strength.textContent = bits ? `${T.strengthLabel(bits)} · about ${Math.round(bits)} bits` : ''; };
  async function make() {
    err.textContent = '';
    try {
      if (st.mode === 'password') show(T.password(st.pw), T.passwordBits(st.pw));
      else if (st.mode === 'phrase') show(await T.passphrase(st.ph), T.passphraseBits(st.ph));
      else if (st.mode === 'pin') show(T.pin(st.pinLen), T.pinBits(st.pinLen));
      else {
        if (st.user === 'word') show(await T.usernameWord(st.uw.capitalize, st.uw.number));
        else if (st.user === 'plus') { if (!st.email.includes('@')) throw new Error('Enter your email address'); show(T.plusAddress(st.email, st.site)); }
        else if (st.user === 'catchall') { if (!st.domain.trim()) throw new Error('Enter your domain'); show(T.catchAll(st.domain)); }
        else if (st.user === 'alias') { out.textContent = 'Asking the alias service…'; show(await T.emailAlias(await aliasSettings(), st.site)); }
      }
    } catch (e) { err.textContent = e.message; }
    save();
  }
  const num = (label, min, max, get, set, hint) => { const i = h('input', { type: 'number', min, max, value: get(), onchange: (e) => { const v = Math.min(max, Math.max(min, Math.round(Number(e.target.value) || min))); e.target.value = v; set(v); make(); } }); return h('label', { className: 'f' }, label, i, hint ? h('small', { className: 'muted' }, hint) : ''); };
  const tog = (obj, k, l) => h('label', { className: 'check' }, h('input', { type: 'checkbox', checked: obj[k], onchange: (e) => { obj[k] = e.target.checked; make(); } }), l);
  function paintOpts() {
    opts.replaceChildren();
    // The same options, labels and order as the popup's generator and Warden for Android's.
    if (st.mode === 'password') opts.append(num('Length', 5, 128, () => st.pw.length, (v) => (st.pw.length = v), 'Between 5 and 128. Use 14 characters or more for a strong password.'),
      h('div', { className: 'f' }, 'Include', h('div', { className: 'genchecks' }, tog(st.pw, 'upper', 'A-Z'), tog(st.pw, 'lower', 'a-z'), tog(st.pw, 'digits', '0-9'), tog(st.pw, 'symbols', '!@#$%^&*'))),
      h('div', { className: 'grid2' }, num('Minimum numbers', 0, 9, () => st.pw.minDigits, (v) => (st.pw.minDigits = v)), num('Minimum special', 0, 9, () => st.pw.minSymbols, (v) => (st.pw.minSymbols = v))),
      tog(st.pw, 'avoidAmbiguous', 'Avoid ambiguous characters'));
    if (st.mode === 'phrase') opts.append(num('Number of words', 3, 20, () => st.ph.words, (v) => (st.ph.words = v), 'Between 3 and 20. Words from the EFF large wordlist (7,776 words).'),
      h('label', { className: 'f' }, 'Word separator', h('input', { value: st.ph.separator, maxLength: 3, oninput: (e) => { st.ph.separator = e.target.value; make(); } })),
      tog(st.ph, 'capitalize', 'Capitalize'), tog(st.ph, 'includeNumber', 'Include number'));
    if (st.mode === 'pin') opts.append(num('Digits', 4, 12, () => st.pinLen, (v) => (st.pinLen = v), 'Never an obvious one like 1234, 9876 or 0000.'));
    if (st.mode === 'user') {
      opts.append(h('label', { className: 'f' }, 'Type', h('select', { onchange: (e) => { st.user = e.target.value; paintOpts(); make(); } },
        ...[['word', 'Random word'], ['plus', 'Plus addressed email'], ['catchall', 'Catch-all email'], ['alias', 'Forwarded email alias']].map(([v, l]) => h('option', { value: v, selected: st.user === v }, l)))));
      if (st.user === 'word') opts.append(tog(st.uw, 'capitalize', 'Capitalize'), tog(st.uw, 'number', 'Include number'));
      if (st.user === 'plus') opts.append(h('label', { className: 'f' }, 'Your email', h('input', { type: 'email', value: st.email, placeholder: 'you@example.com', oninput: (e) => { st.email = e.target.value; } })));
      if (st.user === 'catchall') opts.append(h('label', { className: 'f' }, 'Your domain', h('input', { value: st.domain, placeholder: 'example.com', oninput: (e) => { st.domain = e.target.value; } })));
      if (st.user === 'plus' || st.user === 'alias') opts.append(h('label', { className: 'f' }, 'For website (optional)', h('input', { value: st.site, placeholder: 'example.com', oninput: (e) => { st.site = e.target.value; } })));
      if (st.user === 'alias') opts.append(h('button', { className: 'text', style: 'justify-self:start', onclick: aliasSetup }, icon('settings'), 'Alias service settings'));
    }
  }
  const modeChips = chips([['password', 'Password'], ['phrase', 'Passphrase'], ['pin', 'PIN'], ['user', 'Username']], () => st.mode, (v) => { st.mode = v; paintOpts(); make(); });
  const paintHist = async () => {
    const list = await genHistory();
    hist.replaceChildren(card(`History · ${list.length}`, list.length ? list.slice(0, 20).map((x) => row(h('span', { className: 'mono' }, colored(x.v)), fmtDate(x.at), iconButton('copy', 'Copy', () => copy(x.v, 'Copied'))))
      : h('p', { className: 'muted', style: 'padding:6px 18px' }, 'What you copy from here is kept, encrypted, for next time.')));
  };
  paintOpts(); await make(); paintHist();
  return pane(head('Generator', 'Passwords, passphrases, PINs and usernames'), h('div', { style: 'margin-bottom:14px' }, modeChips),
    card(null, out, meter, strength, h('div', { className: 'toolbar', style: 'padding:0 18px 14px;margin:0' },
      h('button', { className: 'primary', onclick: async () => { if (!value) return; await copy(value, 'Copied', st.mode !== 'user'); await genHistory(value); paintHist(); } }, icon('copy'), 'Copy'),
      h('button', { onclick: make }, icon('sync'), 'Make another')), err), card('Options', opts), hist);
}
async function aliasSettings() {
  const a = unlockedAccounts()[0], k = `${a.id}:alias`, { [k]: enc } = await local.get(k);
  try { return enc ? JSON.parse(new TextDecoder().decode(await bw.decrypt(enc, S.keys[a.id]))) : { service: 'simplelogin' }; } catch { return { service: 'simplelogin' }; }
}
async function aliasSetup() {
  const s = await aliasSettings(), a = unlockedAccounts()[0];
  const svc = h('select', {}, Object.entries(T.ALIAS_SERVICES).map(([k, v]) => h('option', { value: k, selected: s.service === k }, v.label)));
  const key = h('input', { type: 'password', value: s.apiKey || '', autocomplete: 'off' }), domain = h('input', { value: s.domain || '' }), server = h('input', { value: s.server || '', placeholder: 'Only for your own SimpleLogin or addy.io' });
  const help = h('p', { className: 'muted', style: 'margin:0;font-size:13px' });
  const paint = () => { const v = T.ALIAS_SERVICES[svc.value]; help.textContent = v.help; domain.closest('label').hidden = !v.needsDomain; server.closest('label').hidden = !v.server; };
  svc.onchange = paint;
  const ok = await dialog((close) => {
    setTimeout(paint);
    return [h('h2', {}, 'Email alias service'), h('p', { className: 'muted', style: 'margin:0' }, 'Each site gets its own address that forwards to you. Your key goes only to that service, and Warden keeps it encrypted.'),
      h('label', { className: 'f' }, 'Service', svc), help, h('label', { className: 'f' }, 'API key', key), h('label', { className: 'f' }, 'Domain', domain), h('label', { className: 'f' }, 'Server', server),
      h('div', { className: 'acts' }, h('button', { onclick: () => close(false) }, 'Cancel'), h('button', { className: 'primary', onclick: () => close(true) }, 'Save'))];
  });
  if (!ok) return;
  await local.set({ [`${a.id}:alias`]: await bw.encrypt(JSON.stringify({ service: svc.value, apiKey: key.value.trim(), domain: domain.value.trim(), server: server.value.trim() }), S.keys[a.id]) });
  toast('Saved');
}

// --- Send ---------------------------------------------------------------------------------------------------------------------

async function send() {
  const sends = Object.values(S.data).flatMap((d) => d.sends);
  const list = sends.length ? sends.map((s) => row(s.name, `${s.type === 1 ? `File · ${s.file?.fileName || ''}` : 'Text'} · ${s.accessCount}${s.maxAccessCount ? ` of ${s.maxAccessCount}` : ''} views · deletes ${fmtDate(s.deletionDate)}${s.hasPassword ? ' · password' : ''}`,
    iconButton('copy', 'Copy link', () => copy(V.sendLink(acct(s.a), s), 'Link copied', false)),
    iconButton('trash', 'Delete', async () => { if (await confirmDialog('Delete this Send?', 'The link stops working.', 'Delete', true)) { try { await V.deleteSend(acct(s.a), s.id); toast('Deleted'); await reload([acct(s.a)]); } catch (e) { toast(e.message); } } })))
    : h('p', { className: 'muted', style: 'padding:6px 18px' }, 'No Sends yet.');
  // the popup's Create > File comes here (a file picker would close the popup)
  if (/[#&]new=file\b/.test(location.hash)) { history.replaceState(null, '', '#view=send'); setTimeout(() => newSend(true), 50); }
  return pane(head('Send', 'Share text or a file by link. It\'s encrypted here, and the key is only in the link.'),
    h('div', { className: 'toolbar' }, h('button', { className: 'primary', onclick: () => newSend(false) }, icon('plus'), 'New text Send'), h('button', { onclick: () => newSend(true) }, icon('attach'), 'New file Send')),
    card(`Your Sends · ${sends.length}`, list));
}
async function newSend(isFile) {
  const a = await pickAccount('New Send');
  if (!a) return;
  let days = 7, views = 0;
  const name = h('input', { placeholder: isFile ? 'The file\'s name' : 'Send', required: !isFile }), text = h('textarea', { rows: 5, required: !isFile }), notes = h('input', { placeholder: 'Only for you' });
  const file = h('input', { type: 'file', required: isFile }), pw = h('input', { type: 'password', placeholder: 'Optional', autocomplete: 'new-password' }), hidden = h('input', { type: 'checkbox' });
  const err = h('p', { className: 'err' }), make = h('button', { className: 'primary' }, 'Make link');
  await dialog((close) => h('form', { className: 'edit', onsubmit: (e) => {
    e.preventDefault();
    busy(make, async () => {
      const s = await V.createSend(a, S.keys[a.id], { name: name.value || (isFile ? file.files[0]?.name : 'Send'), text: text.value, hidden: hidden.checked, notes: notes.value, file: isFile ? file.files[0] : null, days, maxViews: views || null, password: pw.value });
      const link = V.sendLink(a, s);
      await copy(link, 'Link copied', false);
      close();
      toast('Link copied');
      await reload([a]);
    }, err);
  } }, h('h2', {}, isFile ? 'New file Send' : 'New text Send'), h('label', { className: 'f' }, 'Name', name), isFile ? h('label', { className: 'f' }, 'File (up to 100 MB)', file) : h('label', { className: 'f' }, 'Text', text),
  !isFile && h('label', { className: 'check' }, hidden, 'Hide the text until they choose to see it'),
  h('label', { className: 'f' }, 'Deletes itself after', chips([[1, '1 day'], [7, '7 days'], [30, '30 days']], () => days, (v) => (days = v))),
  h('label', { className: 'f' }, 'Can be opened', chips([[1, 'Once'], [5, '5 times'], [0, 'No limit']], () => views, (v) => (views = v))),
  h('label', { className: 'f' }, 'Password', pw), h('label', { className: 'f' }, 'Notes', notes), err, h('div', { className: 'acts' }, h('button', { type: 'button', onclick: () => close() }, 'Cancel'), make)));
}

// --- Watchtower ---------------------------------------------------------------------------------------------------------------

let exposedCache = null;
async function watchtower() {
  const items = allItems();
  const box = pane(head('Watchtower', 'One score for your vault, and what to fix'), h('p', { className: 'muted' }, 'Loading the public lists…'));
  // the public lists come from cache, or the network once a week; offline, the checks that don't need them still show
  const lists = await Promise.race([Promise.all([T.twoFactorSites(), T.breaches(), T.passkeySites()]), new Promise((r) => setTimeout(() => r([new Set(), [], new Set()]), 3000))]);
  const r = T.report(items, { exposed: exposedCache || {}, twoFactor: lists[0], breaches: lists[1], passkeys: lists[2] });
  const color = r.score >= 90 ? 'var(--ok)' : r.score >= 75 ? 'var(--primary)' : r.score >= 50 ? 'var(--warn)' : 'var(--err)';
  const itemRow = (i, note) => h('div', { className: 'row', style: 'cursor:pointer', onclick: () => openItem(i) }, h('div', { className: 'grow' }, h('div', { className: 'val' }, i.name), h('div', { className: 'lbl' }, note || V.subtitle(i))), icon('open'));
  const section = (title, why, list, note) => list.length ? card(`${title} · ${list.length}`, h('p', { className: 'muted', style: 'margin:0 18px 6px;font-size:13px' }, why), list.slice(0, 50).map((x) => itemRow(...(Array.isArray(x) ? x : [x, note?.(x)])))) : '';
  const check = h('button', { className: 'primary', onclick: () => busy(check, async () => {
    check.textContent = 'Checking…';
    exposedCache = await T.exposed(items, (d, n) => { check.textContent = `Checking ${d} of ${n}…`; });
    await local.set({ breachLast: Date.now() });
    go({ view: 'watchtower' });
  }) }, icon('shield'), exposedCache ? 'Check again' : 'Check for exposed passwords');
  box.replaceChildren(head('Watchtower', 'One score for your vault, and what to fix'),
    h('div', { className: 'card' }, h('div', { className: 'score' }, h('div', { className: 'ring', style: `--p:${r.score / 100};--c:${color}` }, h('b', {}, r.score)),
      h('div', {}, h('h2', { style: 'margin:0' }, r.label), h('p', { className: 'muted', style: 'margin:4px 0 12px' }, `${r.logins} logins checked${exposedCache ? '' : '. Exposed passwords aren\'t checked yet.'}`), check))),
    section('Exposed passwords', 'Found in data breaches (Have I Been Pwned). Only 5 characters of each password\'s hash leave this computer. Change these first.', r.exposed, (i) => `Seen ${r.counts[`${i.a}:${i.id}`].toLocaleString()} times`),
    section('Compromised websites', 'The site had a breach after you last changed the password.', r.compromised.map(([i, b]) => [i, `${b.name}, ${new Date(b.added).toLocaleDateString()}`])),
    section('Reused passwords', 'The same password on more than one login: one breach opens them all.', r.reused.flat(), (i) => `${r.reused.find((g) => g.includes(i)).length} logins share it`),
    section('Weak passwords', 'Short, simple or common.', r.weak),
    section('2-step login available', 'These sites offer authenticator codes you haven\'t added (from the public 2fa.directory list).', r.inactive2fa),
    section('Passkeys available', 'These sites take passkeys: you could replace the password with one (Passkeys Directory).', r.passkeysAvailable),
    section('Unsecured websites', 'Saved with http://, so the password travels unencrypted.', r.unsecured),
    section('Cards expiring', 'Expired or ending within two months.', r.expiring.map(([c, e]) => [c, e])),
    section('Duplicate logins', 'More than one login for the same site and username.', r.duplicates.flat()));
  return box;
}

// --- sign-in approvals ----------------------------------------------------------------------------------------------------------

async function approvals() {
  const box = pane(head('Sign-in approvals', 'Approve "Log in with device" from another Bitwarden app, with no master password typed there'), h('p', { className: 'muted' }, 'Looking for requests…'));
  const all = [];
  for (const a of unlockedAccounts()) try { for (const r of await V.authRequests(a)) all.push({ a, r, fp: await T.fingerprint(a.email.toLowerCase(), r.publicKey) }); } catch (e) { all.push({ a, error: e.message }); }
  const rows = all.map(({ a, r, fp, error }) => error ? h('div', { className: 'notice err' }, `${a.label || a.email}: ${error}`) : card(null,
    row(`${r.device}${r.ip ? ` · ${r.ip}` : ''}`, `${a.email} · ${fmtDate(r.created)}`),
    h('div', { className: 'row' }, h('div', { className: 'grow' }, h('div', { className: 'lbl' }, 'Fingerprint phrase: check it matches the other device'), h('div', { className: 'val mono' }, fp))),
    h('div', { className: 'toolbar', style: 'padding:6px 18px 12px;margin:0' },
      h('button', { className: 'primary', onclick: async () => { try { await V.answerAuthRequest(a, S.keys[a.id], r, true); toast('Approved'); go({ view: 'approvals' }); } catch (e) { toast(e.message); } } }, icon('check'), 'Approve'),
      h('button', { className: 'danger', onclick: async () => { try { await V.answerAuthRequest(a, S.keys[a.id], r, false); toast('Denied'); go({ view: 'approvals' }); } catch (e) { toast(e.message); } } }, icon('x'), 'Deny'))));
  box.replaceChildren(head('Sign-in approvals', 'Approve "Log in with device" from another Bitwarden app, with no master password typed there'),
    h('div', { className: 'toolbar' }, h('button', { onclick: () => go({ view: 'approvals' }) }, icon('sync'), 'Look again')),
    rows.length ? rows : card(null, h('p', { className: 'muted', style: 'padding:10px 18px' }, 'No sign-in is waiting. When one is, Warden also shows a notification (Settings → Protection).')));
  return box;
}

// --- import ---------------------------------------------------------------------------------------------------------------------

async function importView() {
  const D = await import('./data.js');
  let source = '1password', plan = null;
  const err = h('p', { className: 'err' }), info = h('div'), how = h('p', { className: 'muted', style: 'margin:0 18px 10px' });
  const file = h('input', { type: 'file', hidden: true, onchange: () => busy(null, async () => {
    const f = file.files[0];
    if (!f) return;
    plan = await D.readImport(source, new Uint8Array(await f.arrayBuffer()), () => promptDialog('Export password', { type: 'password', label: 'The password this export was protected with' }));
    paintPlan();
  }, err) });
  const paintHow = () => { how.textContent = D.SOURCES[source].howTo; file.accept = D.SOURCES[source].accept; };
  function paintPlan() {
    if (!plan) return info.replaceChildren();
    const counts = {};
    for (const it of plan.items) counts[it.draft.type] = (counts[it.draft.type] || 0) + 1;
    const go2 = h('button', { className: 'primary' }, `Import ${plan.items.length} items`);
    info.replaceChildren(card(`Ready to import (${plan.format})`,
      ...Object.entries(counts).map(([t, n]) => row(`${n} ${V.TYPES[t].toLowerCase()}${n === 1 ? '' : 's'}`)),
      plan.documents ? row(`${plan.documents} documents left out`, 'Files aren\'t brought over') : '', plan.trashed ? row(`${plan.trashed} trashed items left out`) : '',
      h('div', { className: 'toolbar', style: 'padding:8px 18px 14px;margin:0' }, go2, h('button', { onclick: () => { plan = null; paintPlan(); } }, 'Cancel'))));
    go2.onclick = () => busy(go2, async () => {
      const a = await pickAccount('Import into');
      if (!a) return;
      const n = await D.importItems(a, S.keys[a.id], plan.items, S.data[a.id]?.folders || []);
      toast(`Imported ${n} items`);
      plan = null; paintPlan();
      await refreshAccount(a.id);
    }, err);
  }
  paintHow();
  return pane(head('Import', 'Bring your passwords from another password manager'),
    card('From', h('div', { style: 'padding:4px 18px 10px' }, chips(Object.entries(D.SOURCES).map(([k, v]) => [k, v.label]), () => source, (v) => { source = v; plan = null; paintHow(); paintPlan(); })), how,
      h('div', { style: 'padding:0 18px 14px' }, h('button', { className: 'primary', onclick: () => file.click() }, icon('import'), 'Choose the export file'), file)),
    err, info,
    h('p', { className: 'muted', style: 'font-size:13px' }, 'Everything is read and encrypted on this computer, then saved in one go. Logins (with codes, extra websites and password history), cards, identities, SSH keys and notes keep their shape; other kinds become secure notes with their fields. Delete the export file afterwards: it isn\'t encrypted.'));
}

// --- export ---------------------------------------------------------------------------------------------------------------------

async function exportView() {
  const D = await import('./data.js');
  let fmt = 'protected';
  const pw = h('input', { type: 'password', autocomplete: 'new-password', placeholder: 'At least 8 characters' }), pw2 = h('input', { type: 'password', autocomplete: 'new-password' });
  const pwBox = h('div', { className: 'grid2' }, h('label', { className: 'f' }, 'Export password', pw), h('label', { className: 'f' }, 'Again', pw2));
  const err = h('p', { className: 'err' }), go2 = h('button', { className: 'primary' }, icon('export'), 'Export');
  const why = h('p', { className: 'muted', style: 'margin:0 18px 10px;font-size:13px' });
  const WHY = { account: 'Items stay encrypted with this account\'s key; only this account can import it again.', protected: 'Encrypted with a password you choose (PBKDF2, 600,000 rounds); any Bitwarden-compatible account can import it.',
    json: 'Not encrypted: anyone who gets the file can read everything.', csv: 'Not encrypted, and holds logins and notes only, as Bitwarden\'s CSV does.' };
  const paint = () => { pwBox.hidden = fmt !== 'protected'; why.textContent = WHY[fmt]; };
  go2.onclick = () => busy(go2, async () => {
    const a = await pickAccount('Export which vault?');
    if (!a) return;
    const m = await promptDialog('Master password', { type: 'password', label: 'Exporting asks for your master password', ok: 'Export' });
    if (m == null) return;
    if (!(await V.checkPassword(a, m))) throw new Error('Wrong master password');
    const model = S.data[a.id], date = new Date().toISOString().slice(0, 10), base = `warden_export_${date}`;
    if (fmt === 'account') download(`${base}_encrypted.json`, await D.exportAccountEncrypted(await V.savedSync(a), S.keys[a.id]), 'application/json');
    else if (fmt === 'protected') {
      if (pw.value.length < 8) throw new Error('Use at least 8 characters'); if (pw.value !== pw2.value) throw new Error('The passwords don\'t match');
      download(`${base}_password_protected.json`, await D.exportPasswordProtected(model, pw.value), 'application/json');
    } else if (fmt === 'json') download(`${base}.json`, D.exportJson(model), 'application/json');
    else download(`${base}.csv`, D.exportCsv(model), 'text/csv');
    toast('Exported');
  }, err);
  paint();
  return pane(head('Export', 'In the formats Bitwarden and Vaultwarden import'),
    card('Format', h('div', { style: 'padding:4px 18px 10px' }, chips([['protected', 'Password protected'], ['account', 'Encrypted (this account)'], ['json', 'JSON'], ['csv', 'CSV']], () => fmt, (v) => { fmt = v; paint(); })), why,
      h('div', { style: 'padding:0 18px 14px;display:grid;gap:12px' }, pwBox, err, h('div', {}, go2))),
    h('p', { className: 'muted', style: 'font-size:13px' }, 'Personal items only; organization items stay with the organization. Attachments aren\'t included.'));
}

// --- Emergency Kit -------------------------------------------------------------------------------------------------------------

async function kit() {
  const a = await pickAccount('Emergency Kit for') || unlockedAccounts()[0];
  return h('div', { className: 'pane' }, h('div', { className: 'toolbar no-print' }, h('button', { className: 'primary', onclick: () => print() }, icon('print'), 'Print or save as PDF'), h('button', { onclick: () => go({ view: 'settings' }) }, 'Back')),
    h('div', { className: 'card', style: 'padding:28px' },
      h('div', { style: 'display:flex;align-items:center;gap:14px' }, h('img', { src: 'icons/128.png', style: 'width:56px;height:56px;border-radius:14px' }), h('div', {}, h('h1', { style: 'margin:0' }, 'Warden Emergency Kit'), h('div', { className: 'muted' }, `Made ${new Date().toLocaleDateString()}`))),
      h('p', {}, 'Keep this somewhere safe, like with your passport. It\'s what you need to get into your vault on a new device.'),
      h('div', { className: 'grid2', style: 'align-items:start' },
        h('div', { style: 'display:grid;gap:14px' },
          h('div', {}, h('div', { className: 'lbl muted' }, 'Server'), h('div', { className: 'mono', style: 'font-size:16px' }, a.server)),
          h('div', {}, h('div', { className: 'lbl muted' }, 'Email'), h('div', { className: 'mono', style: 'font-size:16px' }, a.email)),
          h('div', {}, h('div', { className: 'lbl muted' }, 'Master password (write it here by hand)'), h('div', { style: 'height:56px;border:2px dashed var(--outline);border-radius:12px;margin-top:6px' }))),
        h('div', { className: 'qr', style: 'padding:0' }, qr(`${a.server}\n${a.email}`), h('div', { className: 'muted', style: 'font-size:12px;margin-top:6px' }, 'Scan to fill in the server and email'))),
      h('p', { className: 'muted', style: 'font-size:13px' }, 'Warden never puts your master password in this kit.')));
}

// --- settings -------------------------------------------------------------------------------------------------------------------

const sel = (value, opts, onchange) => h('select', { style: 'width:auto', onchange: (e) => onchange(e.target.value) }, opts.map(([v, l]) => h('option', { value: v, selected: String(value) === String(v) }, l)));
const toggle = (checked, onchange) => h('input', { type: 'checkbox', checked, onchange: (e) => onchange(e.target.checked) });

async function settings() {
  const s = S.settings, accs = unlockedAccounts();
  const perAccount = [];
  for (const a of accs) {
    const hasPin = await U.hasPin(a), hasBio = await U.hasBio(a), travel = await V.travelFolders(a), bk = await B.config(a);
    const label = accs.length > 1 ? ` · ${a.label || a.email}` : '';
    perAccount.push(card(`Unlocking${label}`,
      row('PIN', hasPin ? 'Set. Five wrong tries removes it.' : 'Unlock with a PIN instead of the master password.',
        hasPin ? h('button', { onclick: async () => { await U.removePin(a); toast('PIN removed'); go({ view: 'settings' }); } }, 'Remove') : h('button', { className: 'tonal', onclick: async () => {
          const p = await promptDialog('Set a PIN', { type: 'password', label: '4 to 12 digits', ok: 'Next' });
          if (!p) return;
          const p2 = await promptDialog('Set a PIN', { type: 'password', label: 'The same PIN again', ok: 'Set PIN' });
          if (p !== p2) return toast('The PINs don\'t match');
          try { await U.setPin(a, S.keys[a.id], p); toast('PIN set'); go({ view: 'settings' }); } catch (e) { toast(e.message); }
        } }, 'Set PIN')),
      row('Unlock with Biometrics', hasBio ? 'On: unlock with your fingerprint, face or Windows PIN.' : 'Unlock with your computer\'s own sign-in (Windows Hello, Touch ID).',
        hasBio ? h('button', { onclick: async () => { await U.removeBio(a); toast('Turned off'); go({ view: 'settings' }); } }, 'Turn off') : h('button', { className: 'tonal', onclick: async () => {
          try { await U.setBio(a, S.keys[a.id]); await local.set({ lastUnlock: 'bio' }); toast('Unlock with Biometrics is on'); go({ view: 'settings' }); } catch (e) { toast(e.name === 'NotAllowedError' ? 'Cancelled' : e.message); }
        } }, 'Turn on'))));
    perAccount.push(card(`Protection${label}`,
      row('Travel mode', travel ? `On: only ${travel.length} folder${travel.length === 1 ? '' : 's'} on this computer.` : 'Before a trip, keep only the folders you choose on this computer. Turning it off needs the master password.',
        travel ? h('button', { className: 'tonal', onclick: () => travelOff(a) }, 'Turn off') : h('button', { onclick: () => travelOn(a) }, icon('plane'), 'Turn on')),
      row('Automatic backups', bk.schedule === 'off' ? 'Off' : `${bk.schedule === 'daily' ? 'Daily' : 'Weekly'} to ${bk.dest === 'webdav' ? 'WebDAV' : 'Downloads'}${bk.last ? ` · last ${fmtDate(bk.last)}` : ''}${bk.error ? ` · problem: ${bk.error}` : ''}`,
        h('button', { onclick: () => backupSetup(a) }, 'Set up'))));
    perAccount.push(card(`Account${label}`,
      row(a.email, a.server),
      row('Fingerprint phrase', 'Compare it with the web vault\'s (Settings, My account).', h('button', { onclick: async () => {
        try {
          const saved = await V.savedSync(a), kr = await V.keyring(saved.profile, S.keys[a.id]);
          const fp = await T.fingerprint(saved.profile.id, await V.publicKey(kr.priv));
          dialog((close) => [h('h2', {}, 'Fingerprint phrase'), h('p', { className: 'mono', style: 'font-size:18px;margin:0' }, fp), h('div', { className: 'acts' }, h('button', { className: 'primary', onclick: () => close() }, 'Done'))]);
        } catch (e) { toast(`Sync first (${e.message})`); }
      } }, 'Show')),
      row('Emergency Kit', 'A page to print with your server and email, and a box for your master password.', h('button', { onclick: () => go({ view: 'kit' }) }, icon('kit'), 'Open'))));
  }
  return pane(head('Settings'),
    card('Appearance',
      row('Theme', 'Follows your system unless you pick one.', sel(s.theme, [['system', 'System'], ['light', 'Light'], ['dark', 'Dark']], (v) => saveSetting('theme', v))),
      row('Website icons', 'From your own server\'s icon service.', toggle(s.icons, (v) => saveSetting('icons', v).then(() => go({ view: 'settings' }))))),
    card('Security',
      row('Lock Warden', 'When nobody uses the computer for a while, or when it locks.', sel(s.autoLock, [['restart', 'When the browser closes'], ['1', 'After 1 minute idle'], ['5', 'After 5 minutes idle'], ['15', 'After 15 minutes idle'], ['30', 'After 30 minutes idle'], ['60', 'After 1 hour idle'], ['240', 'After 4 hours idle'], ['locked', 'When the computer locks']], (v) => saveSetting('autoLock', v))),
      row('Straight to Windows Hello', 'When you unlocked with Windows Hello last time, the lock screen asks for it straight away.', toggle(s.autoBio, (v) => saveSetting('autoBio', v))),
      row('Clear the clipboard', 'Copied passwords and codes are removed after this long.', sel(s.clipSeconds, [[0, 'Never'], [10, '10 seconds'], [20, '20 seconds'], [30, '30 seconds'], [60, '1 minute'], [120, '2 minutes'], [300, '5 minutes']], (v) => saveSetting('clipSeconds', Number(v)))),
      row('Lock now', '', h('button', { onclick: lock }, icon('lock'), 'Lock'))),
    card('Notifications',
      row('Breach alerts', 'Once a day while Warden is open, check your passwords against Have I Been Pwned and tell you when one shows up in a new breach. Item names stay out of the notification.', toggle(s.breachAlerts, (v) => saveSetting('breachAlerts', v))),
      row('Sign-in approvals', 'Show a notification when another Bitwarden app asks to log in with this device.', toggle(s.approvals, (v) => saveSetting('approvals', v)))),
    perAccount,
    card('Keyboard shortcuts',
      row('Fill the top login', 'Ctrl+Shift+L'), row('Open the vault, copy a new password, lock', 'Set your own at brave://extensions/shortcuts', h('button', { onclick: () => chrome.tabs.create({ url: 'chrome://extensions/shortcuts' }) }, 'Open'))),
    h('p', { className: 'muted', style: 'font-size:13px' }, `Warden for Brave ${chrome.runtime.getManifest().version}. Client certificates (mutual TLS) for your server come from Windows' certificate store: Brave asks which one to use.`));
}

async function travelOn(a) {
  const folders = S.data[a.id]?.folders || [];
  if (!folders.length) return toast('Make a folder for what you\'ll travel with first');
  const picked = new Set();
  const ok = await dialog((close) => [h('h2', {}, 'Travel mode'), h('p', { className: 'muted', style: 'margin:0' }, 'Keep only these folders on this computer. Everything else is removed from it (not hidden). The server and your other devices keep it all.'),
    ...folders.map((f) => h('label', { className: 'check' }, h('input', { type: 'checkbox', onchange: (e) => (e.target.checked ? picked.add(f.id) : picked.delete(f.id)) }), f.name)),
    h('div', { className: 'acts' }, h('button', { onclick: () => close(false) }, 'Cancel'), h('button', { className: 'primary', onclick: () => close(true) }, 'Turn on'))]);
  if (!ok) return;
  if (!picked.size) return toast('Pick at least one folder');
  await local.set({ [`${a.id}:travel`]: { folders: [...picked], at: Date.now() } });
  await local.remove(`${a.id}:full`);
  delete S.data[a.id];
  toast('Travel mode is on');
  await reload([a]);
  go({ view: 'settings' });
}
async function travelOff(a) {
  const pw = await promptDialog('Turn off travel mode', { type: 'password', label: 'Your master password (not the PIN or Windows Hello)', ok: 'Turn off' });
  if (pw == null) return;
  if (!(await V.checkPassword(a, pw))) return toast('Wrong master password');
  await local.remove(`${a.id}:travel`);
  toast('Travel mode is off; syncing everything back');
  await reload([a]);
  go({ view: 'settings' });
}
async function backupSetup(a) {
  const c = await B.config(a);
  let schedule = c.schedule, dest = c.dest;
  const pw = h('input', { type: 'password', autocomplete: 'new-password', placeholder: c.key ? 'Leave empty to keep the one you set' : 'At least 8 characters' });
  const url = h('input', { value: c.webdav?.url || '', placeholder: 'https://cloud.example.com/remote.php/dav/files/you/Warden backups/' });
  const user = h('input', { value: c.webdav?.user || '' }), pass = h('input', { type: 'password', placeholder: c.webdav ? 'Leave empty to keep it' : 'Use an app password where the service has them', autocomplete: 'off' });
  const davBox = h('div', { style: 'display:grid;gap:12px' }, h('label', { className: 'f' }, 'WebDAV folder', url), h('div', { className: 'grid2' }, h('label', { className: 'f' }, 'User name', user), h('label', { className: 'f' }, 'Password', pass)));
  const err = h('p', { className: 'err' }), saveBtn = h('button', { className: 'primary' }, 'Save'), nowBtn = h('button', {}, 'Back up now');
  const paint = () => { davBox.hidden = dest !== 'webdav'; };
  await dialog((close) => {
    const persist = async () => {
      if (pw.value) await B.setPassword(a, S.keys[a.id], pw.value);
      else if (!c.key && schedule !== 'off') throw new Error('Set a backup password');
      if (dest === 'webdav' && url.value.trim()) await B.setWebDav(a, S.keys[a.id], url.value, user.value, pass.value || (c.webdav ? new TextDecoder().decode(await bw.decrypt(c.webdav.password, S.keys[a.id])) : ''));
      await B.saveConfig(a, { schedule, dest });
      chrome.runtime.sendMessage({ wardenSettings: true }).catch(() => {});
    };
    saveBtn.onclick = () => busy(saveBtn, async () => { await persist(); toast('Saved'); close(); go({ view: 'settings' }); }, err);
    nowBtn.onclick = () => busy(nowBtn, async () => { await persist(); const n = await B.run(a, S.keys[a.id]); toast(`Backed up: ${n}`); }, err);
    setTimeout(paint);
    return [h('h2', {}, 'Automatic backups'), h('p', { className: 'muted', style: 'margin:0' }, 'A password-protected export (any Bitwarden or Vaultwarden account can import it), made while Warden is open. The newest 10 are kept.'),
      h('label', { className: 'f' }, 'How often', chips([['off', 'Off'], ['daily', 'Daily'], ['weekly', 'Weekly']], () => schedule, (v) => (schedule = v))),
      h('label', { className: 'f' }, 'Where', chips([['downloads', 'Downloads folder'], ['webdav', 'WebDAV']], () => dest, (v) => { dest = v; paint(); })),
      davBox, h('label', { className: 'f' }, 'Backup password (separate from your master password)', pw), err,
      h('div', { className: 'acts' }, h('button', { onclick: () => close() }, 'Cancel'), nowBtn, saveBtn)];
  });
}
