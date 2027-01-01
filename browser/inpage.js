// Content script in every frame: fills logins, shows the login menu under login fields, notices submitted logins and
// shows the "save this login?" bar (popup.html in a frame). fillTab (autofill.js) also injects it into tabs opened
// before the extension was loaded, hence the guard.
if (!globalThis.bwliteFill) {
  // Every message to Warden goes through here. When Warden is reloaded or updated, pages opened before keep this old
  // script, and Chrome then throws "Extension context invalidated" straight away instead of failing the promise, which
  // showed up as an error in the extension. Now that's a quiet no: the page simply has no Warden until it's reloaded.
  const toWarden = (m) => {
    try { return chrome.runtime.sendMessage(m) ?? Promise.resolve(); }
    catch (e) { return Promise.reject(e); }
  };
  const WARDEN_FONT = "'Warden Geist', Geist, system-ui, sans-serif";
  // off-screen, invisible or untabbable fields are honeypots, not the username. Not opacity: sites animate it.
  // reading: a name that can't be changed still says whose password this is; so does a hidden one marked as the username.
  const visible = (i, reading) => {
    const fixed = i.disabled || i.readOnly;
    if (reading && (fixed || i.type === 'hidden') && /[*•●…]/.test(i.value)) return false; // a***@example.com says nothing
    if (reading && i.value && /\busername\b/i.test(i.getAttribute('autocomplete'))) return true;
    if (fixed ? !reading || i.type === 'password' : i.tabIndex === -1) return false;
    const r = i.getBoundingClientRect();
    return r.width > 0 && r.right + scrollX > 0 && r.bottom + scrollY > 0 && getComputedStyle(i).visibility !== 'hidden'; // page, not viewport: scrolled-off fields are real
  };
  // Only the focused field's form, so a search box elsewhere on the page is never taken for the username.
  // loose: with no password field, fall back to the only text field (the username step of a two-step login).
  // user is an input or undefined, never false: `false?.value` is undefined, so capture()'s .trim() would throw.
  // ponytail: fields inside shadow DOM aren't seen.
  // Password fields, so one switched to text by a "show password" button still counts. A page may also reuse the element
  // for something else (the code of the next step), which changes more than its type.
  const passwords = new WeakMap();
  const kind = (i) => i.getAttribute('autocomplete') || ''; // Firefox's property hides values it does not know
  const identity = (i) => [i.name, i.id, kind(i), i.inputMode, i.maxLength, i.placeholder].join('\n');
  // Some sites mask a one-time code like a password.
  const isCode = (i) => {
    const name = `${i.name} ${i.id}`;
    return /one-time-code/i.test(kind(i)) || (!/password/i.test(kind(i)) && !/passw|pwd/i.test(name) && /(^|[^a-zA-Z])t?otp|O(TP|tp)|2fa|2FA|mfa|M(FA|fa)/.test(name))
      || (!/current-password/i.test(kind(i)) && !/passw|pwd/i.test(name) && /(verif[a-z]*|auth[a-z]*|security|recovery|backup|sms|login)[-_]?code|verification|two[-_]?factor/i.test(name));
  };
  // "Show password" changes the type, or puts another field in its place that says what it is or has the same telling name.
  // Any other name proves nothing: the next step may use it for the username.
  const secrets = new Set(), names = (i) => [i.name, i.id].filter((n) => /pass|pwd|secret|pin|old|current|new/i.test(n)); // telling names of password fields seen here
  const certain = (i) => i.type === 'password' || (i.type === 'text' && passwords.get(i) === identity(i)); // the others only may be one
  const isPassword = (i) => !isCode(i) && (certain(i) || (i.type === 'text' && (/current-password/i.test(kind(i)) // not new-password: sites put that on any field to keep the browser from filling it
    || (names(i).some((n) => secrets.has(n)) && !/user|mail/i.test(kind(i))))));
  // An unmasked field that sent a password and whose text the page changed since: a second try or the next step's code,
  // nobody can tell, unless it was unmasked already when it sent it and is still called or marked as a password.
  const left = new WeakMap(), changed = new WeakSet(); // field that sent a password -> how the user left it
  const note = (i, v = i.value) => left.set(i, { v, shown: i.type === 'text' });
  const moved = (i) => left.has(i) && left.get(i).v !== i.value && !(left.get(i).shown && (/passw|pwd/i.test(`${i.name} ${i.id}`) || /current-password/i.test(kind(i))));
  const unclear = (i) => i.type === 'text' && (changed.has(i) || moved(i));
  addEventListener('beforeinput', (e) => { const i = e.composedPath()[0]; if (e.isTrusted && i.type === 'text' && moved(i)) changed.add(i); }, true);
  addEventListener('input', (e) => { const i = e.composedPath()[0]; if (e.isTrusted && left.has(i)) (note(i), i.type === 'password' && changed.delete(i)); }, true);
  let sent = ''; // the last password sent from this page
  const fromVault = new Set(), typed = new Set(); // passwords filled in here; those in a password field at a click or submit
  // Fill assist (Settings > Autofill): the site's own rule from rules.js, asked once; null where there is none or it's off.
  let rule = null;
  toWarden({ wardenRule: true }).then((r) => { if (r && typeof r === 'object') rule = r; }).catch(() => {});
  const ruled = (sel, reading) => { try { return sel ? [...document.querySelectorAll(sel)].find((i) => i instanceof HTMLInputElement && visible(i, reading)) : undefined; } catch { return undefined; } };
  const loginFields = (loose, reading) => {
    if (rule) {
      const pw = ruled(rule.password, reading), user = ruled(rule.username, reading);
      if (pw || user) return { fields: pw ? [pw] : [], user, pw, guess: false };
    }
    const root = document.activeElement?.closest('form') || document;
    const all = [...root.querySelectorAll('input')].filter((i) => visible(i, reading));
    for (const i of all) if (i.type === 'password') (passwords.set(i, identity(i)), names(i).forEach((n) => secrets.add(n)));
    const isName = (i) => i.type === 'email' || /user|mail|login/i.test(kind(i) + i.name + i.id);
    const shown = (i) => i.type === 'text' && !isCode(i) && !isName(i);
    let fields = all.filter((i) => isPassword(i) || (shown(i) && typed.has(i.value)));
    // one put in its place that says nothing: it has the text sent at that click, or more
    if (!fields.length && sent) fields = all.filter((i) => shown(i) && i.value.startsWith(sent)).slice(0, 1);
    const pw = fields[0], beside = (i) => !pw || i.form === pw.form; // not from another form on the page
    fields = fields.filter(beside);
    const texts = (pw ? all.slice(0, all.indexOf(pw)) : all).filter((i) => beside(i) && ['text', 'email', 'tel', reading && 'hidden'].includes(i.type) && !fields.includes(i)
      && !(isCode(i) && (/one-time-code/i.test(kind(i)) || ![i.name, i.id].some((n) => /user[-_]?name|user([-_[]?(id|e?mail))?\]?$/i.test(n)))));
    const named = texts.find(isName);
    // the last one before the password, but a display name is not the username where another field clearly is
    const account = (i) => !(texts.at(-1).type === 'tel' && /tel|phone|mobile|cell|handy/i.test(texts.at(-1).name + texts.at(-1).id)) && /^account$|\[account\]$/i.test(i.name || i.id); // the company's before a phone number
    const marked = (i) => /\busername\b/i.test(kind(i)), clear = (i) => account(i) || i.type === 'email' || /mail|username|userid/i.test(kind(i) + i.name + i.id) || /user[-_](name|id)$|^(user|login)$|\[(user|login)\]$/i.test(i.name || i.id);

    const last = (test) => texts.findLast((i) => test(i) && !isCode(i)); // a code only where there is nothing else
    const user = pw ? last(marked) || (reading && all.find((i) => beside(i) && marked(i) && i.value)) || last(clear) || last(() => true) || texts.at(-1)
      || (reading && fields.length > 1 && [...root.querySelectorAll('input[type=hidden]')].find((i) => beside(i) && i.value && /^(user(name)?|login|e?mail)$/i.test(i.name))) || undefined : named || (loose && texts.length === 1 ? texts[0] : undefined);
    return { fields, user, pw, guess: !pw && user !== named };
  };

  const nameless = (i) => i.type === 'text' && !i.name && !i.id && !kind(i); // maybe a password that Show put there
  // What is filled (the table in test-browser.mjs has a page for each case):
  // - The password goes into the first password field of the form, also when "show password" made it a text field.
  // - Nothing where another field only may be a password: this one could be the new one, or the username the old one.
  // - Nothing into a form for a new password. Some login forms are marked as one, too, to keep the browser from filling them.
  // - Nothing where the password can't fit: too long, or letters where only digits go. That is a field for a code.
  // - The username never beside a password that isn't its own.
  const refuses = (user, pw, fields) => fields.some((i) => !certain(i) || unclear(i))
    || (pw && !/current-password/i.test(kind(pw)) && [pw.name, pw.id].some((n) => /new[-_]?pass[^[]*$/i.test(n))) || (fields.length === 2 && /confirm|repeat|again|retype|verify/i.test(`${fields[1].name} ${fields[1].id}`)) || (/new-password/i.test(pw && kind(pw))
    && (fields.length > 1 || (user && nameless(user))));
  const fits = (i, v) => (i.maxLength < 0 || v.length <= i.maxLength) && !(i.inputMode === 'numeric' && /\D/.test(v));
  const ours = new WeakMap(); // field -> what was filled there
  let filling = false; // the fill focuses the fields; that must not reopen the menu under them
  globalThis.bwliteFill = (username, password, code) => {
    const { user, pw, fields } = loginFields(true);
    if (refuses(user, pw, fields) || (pw && password && !fits(pw, password))) return false;
    if (pw?.value && !password && ours.get(pw) !== pw.value) return false; // its username beside another login's password
    let filled = false;
    const set = (el, v) => {
      filling = true;
      el.focus();
      filling = false;
      if (left.has(el)) note(el, v);
      Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(el, v);
      el.dispatchEvent(new Event('input', { bubbles: true }));
      el.dispatchEvent(new Event('change', { bubbles: true }));
      filled = true;
    };
    for (const [i, v] of [[user, username], [pw, password]]) {
      if (i && v) (i === pw && fromVault.add(v), set(i, v), ours.set(i, v)); // first: the page may submit at once
      else if (i?.value && ours.get(i) === i.value) set(i, ''); // from another login, filled before: never mix the two
    }
    if (code) navigator.clipboard?.writeText(code).catch(() => {});
    const codeField = code && rule && ruled(rule.totp);
    if (codeField && !codeField.value) set(codeField, code), (filled = true);
    return filled;
  };

  // Geist, fetched once from the background as a data: URL (see geist() in background.js).
  let fontAsked;
  const loadFont = () => fontAsked ??= toWarden({ wardenFont: true }).then((url) => {
    if (typeof url === 'string' && url.startsWith('data:font/woff2;base64,')) return new FontFace('Warden Geist', `url(${url})`, { weight: '100 900' }).load().then((f) => document.fonts.add(f));
  }).catch(() => {});

  // --- menu under a login field: logins for this frame's site, from background.js. A closed shadow root keeps the
  // usernames out of the page's reach; only a real click fills.
  let menu, menuFor, asked = 0;
  const closeMenu = () => (asked++, menu?.remove(), (menu = menuFor = null)); // also drops an answer still on its way
  const el = (tag, text) => Object.assign(document.createElement(tag), { textContent: text });
  // entries: [{ title, sub, letter, pick }]; pick runs on a real click on the visible menu.
  function showMenu(field, entries) {
    loadFont();
    const r = field.getBoundingClientRect();
    menuFor = field;
    menu = document.createElement('bwlite-menu');
    menu.style.cssText = `all: initial; position: fixed; z-index: 2147483647; left: ${r.left}px; top: ${r.bottom + 2}px;`;
    const root = menu.attachShadow({ mode: 'closed' });
    root.append(el('style', `
      div { min-width: ${Math.max(r.width, 240)}px; max-width: 360px; padding: 4px; border-radius: 16px; background: #171c1f;
        color: #e8ecee; border: 1px solid #283035; box-shadow: 0 10px 30px #0006; font: 13px/1.4 ${WARDEN_FONT}; }
      @media (prefers-color-scheme: light) { div { background: #fff; color: #14191c; border-color: #dce3e6; box-shadow: 0 10px 30px #0002; } }
      button { all: unset; display: flex; align-items: center; gap: 10px; box-sizing: border-box; width: 100%; height: 46px; padding: 0 10px;
        border-radius: 12px; cursor: pointer; }
      button:hover { background: #4dd0e122; }
      i { flex: none; display: grid; place-items: center; width: 28px; height: 28px; border-radius: 50%; background: #4dd0e122;
        color: #4dd0e1; font: normal 700 12px/1 ${WARDEN_FONT}; }
      @media (prefers-color-scheme: light) { i { color: #00838f; background: #00838f1a; } button:hover { background: #00838f14; } }
      span { min-width: 0; }
      b, small { display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
      b { font-weight: 600; line-height: 18px; } small { opacity: .65; font-size: 12px; line-height: 16px; }`));
    const box = root.appendChild(document.createElement('div'));
    for (const x of entries) {
      const b = box.appendChild(document.createElement('button'));
      const text = document.createElement('span');
      text.append(el('b', x.title), el('small', x.sub));
      b.append(el('i', x.letter), text);
      b.addEventListener('click', async (e) => {
        if (!e.isTrusted) return;
        // the page can focus the field itself, hide this menu and draw a decoy under it: fill only a click on the visible menu
        const cs = getComputedStyle(menu);
        if (cs.opacity !== '1' || cs.visibility !== 'visible' || document.elementFromPoint(e.clientX, e.clientY) !== menu) return closeMenu();
        closeMenu();
        x.pick();
      });
    }
    root.addEventListener('mousedown', (e) => e.preventDefault()); // keep focus in the field so the click lands
    document.documentElement.append(menu);
  }
  const letter = (name) => ((name || '?').replace(/^(www\.)/i, '')[0] || '?').toUpperCase();
  const loginEntry = (l) => ({ title: l.username || '(no username)', sub: l.name, letter: letter(l.name), pick: async () => {
    const c = await toWarden({ bwliteFillKey: l.k }).catch(() => null);
    if (!c || !bwliteFill(c.username, c.password, c.code)) return;
    const [a, ...id] = l.k.split(':');
    toWarden({ bwliteUsed: { a, id: id.join(':') } }).catch(() => {});
  } });
  // Card and address fields, by their autocomplete attribute first, then by what they're called (as formfill.js reads them).
  const CARD_AC = /^cc-(name|number|exp|exp-month|exp-year|csc)$/;
  const CARD_WORDS = /(card.?number|cc.?num|cardnum|card.?holder|name.?on.?card|cvv|cvc|security.?code|expir|exp.?date|valid.?thru)/i;
  const ID_AC = /^(name|given-name|additional-name|family-name|organization|street-address|address-line[123]|address-level[12]|postal-code|country(-name)?|tel(-national)?|email)$/;
  const ID_WORDS = /(first.?name|last.?name|full.?name|surname|street|address|city|town|zip|postal|post.?code|province|country|phone|mobile)/i;
  const formKind = (f) => {
    if (!(f instanceof HTMLInputElement) || !['text', 'tel', 'email', 'number', ''].includes(f.type) || f.disabled || f.readOnly) return null;
    const ac = kind(f).replace(/^(section-\S+\s+)?(shipping|billing)\s+/, '').trim().toLowerCase();
    if (/^(off|false|username|current-password|new-password|one-time-code)$/.test(ac)) return null;
    const words = [f.name, f.id, f.placeholder, f.getAttribute('aria-label'), f.labels?.[0]?.textContent].filter(Boolean).join(' ');
    if (CARD_AC.test(ac) || (!ac && CARD_WORDS.test(words))) return 'card';
    if (ID_AC.test(ac) || (!ac && ID_WORDS.test(words) && !/search|coupon|promo/i.test(words))) return 'identity';
    return null;
  };
  async function maybeShow(f, how) {
    if (filling || f === menuFor) return;
    closeMenu();
    const ask = asked;
    if (rule?.totp && f === ruled(rule.totp)) { // fill assist: the site's 2-step code field gets the logins with codes
      const logins = await toWarden({ bwliteMenu: true, how }).catch(() => null);
      if (logins?.length && document.activeElement === f && asked === ask) showMenu(f, logins.map((l) => ({ ...loginEntry(l), sub: `2-step code · ${l.name}`, pick: async () => {
        const c = await toWarden({ bwliteFillKey: l.k, totpField: true }).catch(() => null);
        if (c?.code && document.contains(f)) { filling = true; f.focus(); filling = false; Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(f, c.code); f.dispatchEvent(new Event('input', { bubbles: true })); f.dispatchEvent(new Event('change', { bubbles: true })); }
      } })));
      return;
    }
    const { user, pw, fields } = loginFields(false);
    if (f === user || f === pw) {
      if (refuses(user, pw, fields) || kind(f) === 'new-password') return;
      // Instant: the logins asked for when the page loaded (see warm) show at once; a fresh answer replaces them.
      const early = how === 'click' || !menuOnClick ? fresh() : null;
      if (early?.length) showMenu(f, early.map(loginEntry));
      const logins = await toWarden({ bwliteMenu: true, how }).catch(() => null);
      if (Array.isArray(logins)) known = { at: Date.now(), logins: how === 'click' || !menuOnClick ? logins : known?.logins };
      if (asked !== ask || document.activeElement !== f) return;
      const same = early && logins && early.length === logins.length && early.every((l, n) => l.k === logins[n].k);
      if (same) return;
      if (early?.length) { closeMenu(); if (!logins?.length) return; }
      if (logins?.length) showMenu(f, logins.map(loginEntry));
      return;
    }
    const fk = pw ? null : formKind(f); // not beside a password: that's a login or a sign-up form
    if (!fk || (how !== 'click' && menuOnClick)) return;
    const items = await toWarden({ wardenForms: fk }).catch(() => null);
    if (items?.length && document.activeElement === f && asked === ask) showMenu(f, items.map((x) => ({ title: x.title, sub: x.sub, letter: letter(x.title),
      pick: () => toWarden({ wardenFormFill: x.k }).catch(() => {}) })));
  }
  // Settings > Autofill > Display suggestions only when a field is clicked: the login menu asks the background itself.
  let menuOnClick = false;
  try { chrome.storage?.local?.get('settings').then(({ settings }) => { menuOnClick = !!settings?.menuOnClick; }).catch(() => {}); } catch {}
  // The logins for this page, asked for as soon as a login field shows up (this also wakes the background), so the
  // menu opens the moment a field is focused instead of waiting for the background. Kept a minute; any change to
  // Warden's storage (unlock, lock, a new login, settings) drops it.
  let known = null, warming = false;
  const fresh = () => (known && Date.now() - known.at < 60e3 ? known.logins : null);
  const warm = () => {
    if (warming || fresh() || !document.querySelector?.('input[type=password], input[autocomplete~=username]')) return;
    warming = true;
    toWarden({ bwliteMenu: true, how: 'click' }).then((logins) => { if (Array.isArray(logins)) known = { at: Date.now(), logins }; })
      .catch(() => {}).finally(() => { warming = false; });
  };
  try { chrome.storage?.onChanged?.addListener(() => { known = null; }); } catch {}
  // click too: a field the page focused before this script ran (autofocus) gets no focusin when clicked
  document.addEventListener('focusin', (e) => maybeShow(e.target, 'focus'), true);
  document.addEventListener('click', (e) => e.isTrusted && e.target === document.activeElement && maybeShow(e.target, 'click'), true);
  if (document.activeElement instanceof HTMLInputElement) maybeShow(document.activeElement, 'focus');

  // Autofill on page load, when turned on in Settings: once per page, into a visible password field that's still empty.
  let autoloaded = false;
  const autoload = async () => {
    if (autoloaded) return;
    const pw = [...document.querySelectorAll('input[type=password]')].find((i) => visible(i) && !i.value && kind(i) !== 'new-password');
    if (!pw) return;
    autoloaded = true;
    const c = await toWarden({ wardenAutoload: true }).catch(() => null);
    if (c?.password && !pw.value) bwliteFill(c.username, c.password, null);
  };
  // and once more when the page is idle: pages that draw their login form after loading
  const autoloadTwice = () => { autoload(); globalThis.requestIdleCallback?.(() => autoload(), { timeout: 2000 }); };
  // As soon as the page's HTML is in (not after every image has loaded), again at load, and when the page is idle.
  const ready = () => { warm(); autoload(); };
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', ready, { once: true }); else if (document.readyState === 'interactive') ready();
  if (document.readyState === 'complete') { warm(); autoloadTwice(); } else addEventListener('load', () => { warm(); autoloadTwice(); }, { once: true });
  document.addEventListener('pointerover', (e) => e.target instanceof HTMLInputElement && warm(), { capture: true, passive: true });
  document.addEventListener('focusout', (e) => e.target === menuFor && closeMenu(), true);
  document.addEventListener('keydown', (e) => e.key === 'Escape' && closeMenu(), true);
  addEventListener('scroll', closeMenu, true);
  addEventListener('resize', closeMenu);

  // --- logins being submitted: background.js offers to save them after the page navigates
  let last, lastAt = 0;
  const send = (m) => { // one sign-in is a key press, a click and a submit: the same thing again says nothing new
    const text = JSON.stringify(m), again = text === last && Date.now() - lastAt < 1000;
    [last, lastAt] = [text, Date.now()];
    if (!again) toWarden({ bwliteSubmit: { ...m, href: location.href } }).catch(() => {});
    return !again;
  };
  let look; // what the last click did, once the page has handled it; before the next click or key at the latest
  function capture(button) {
    look?.();
    const { fields, user, guess } = loginFields(true, true), pws = fields.filter((i) => i.value);
    for (const i of pws) typed.add(i.value);
    // a button on a form that isn't filled in, or whose repeated password differs (Cancel, Show): takes back what an earlier click sent
    const unfinished = pws.length < fields.length || (pws.length > 2 && pws.at(-1).value !== pws.at(-2).value);
    const doubt = pws.some(unclear);
    for (const i of fields) if (!unclear(i)) note(i); // also an empty one, about to be shown, and one from the vault: the page may reuse its field
    if (unfinished) return send({ username: pws.length ? '' : user?.value.trim() || '', password: '', guess, unfinished });
    // a password filled from the vault is saved already, whoever's it is
    // (and a nameless field before a new one may be the old one, shown)
    const unsure = doubt || (!!user && nameless(user) && (pws.length > 1 || /new-password/i.test(pws[0] && kind(pws[0])))) || fromVault.has(pws.at(-1)?.value);
    if (pws.length) sent = pws.at(-1).value;
    // Cancel or Show on a filled-in password change that has a submit button of its own
    if (pws.length > 1 && button?.type === 'button' && [...button.form?.elements || []].some((i) => i.type === 'submit')) return send({ username: '', password: '', unfinished: true });
    const username = user && !(isCode(user) && (pws.length ? /^\d+$/.test(user.value) : !user.value.includes('@'))) ? user.value.trim() : '';
    // no password yet: the username step of a two-step login, remembered for the password step
    const news = (pws.length || username) && send({ username, password: pws.at(-1)?.value || '', guess, unsure, old: pws.length > 1 ? pws[0].value : undefined });
    // A click that changed a password field's type, or put one of another type with the same text in its place, was on Show or Hide: nothing was sent.
    if (!news || !button || !pws.length) return;
    const was = pws.map((i) => [i, i.type, i.value]);
    look = () => {
      look = null;
      const inputs = [...document.querySelectorAll('input')];
      if (!was.some(([i, type, v]) => (i.isConnected ? [i] : inputs).some((x) => x.value === v && x.type !== type && ['text', 'password'].includes(x.type)))) return; // the same type again is a page redrawing itself
      last = ''; // the same again is the submission
      toWarden({ bwliteSubmit: { username: '', password: '', onlyShown: true } }).catch(() => {});
    };
    setTimeout(() => look?.());
  }
  document.addEventListener('submit', () => capture(), true);
  document.addEventListener('keydown', (e) => e.key === 'Enter' && e.target instanceof HTMLInputElement && capture(), true);
  document.addEventListener('click', (e) => {
    look?.();
    const button = e.isTrusted && e.target.closest?.('button, input[type=submit], [role=button]');
    if (button) capture(button);
  }, true);

  // --- the save bar, top frame only
  let bar, barKey;
  const removeBar = () => { bar?.remove(); bar = null; };
  const drop = (key, left) => { removeBar(); toWarden({ bwliteSaveDrop: key, left }).catch(() => {}); }; // and forget the password
  const button = (root, text, onclick) => {
    const b = document.createElement('button');
    b.textContent = text;
    b.addEventListener('click', onclick);
    root.append(b);
    return b;
  };
  const showSave = (key) => {
    removeBar();
    loadFont();
    barKey = key;
    bar = document.createElement('bwlite-save');
    bar.style.cssText = 'all: initial; position: fixed; top: 12px; right: 12px; z-index: 2147483647;';
    const root = bar.attachShadow({ mode: 'closed' });
    const style = document.createElement('style');
    style.textContent = `
      :host { all: initial; }
      div { box-sizing: border-box; width: 340px; padding: 16px; border-radius: 20px; background: #171c1f; color: #e8ecee;
        border: 1px solid #283035; box-shadow: 0 12px 36px #0007; font: 14px/1.4 ${WARDEN_FONT}; }
      p { margin: 0 0 12px; font-weight: 600; }
      button { box-sizing: border-box; width: 110px; height: 32px; margin-right: 4px; padding: 0; border: 0; border-radius: 999px; background: #4dd0e1; color: #00242a;
        font: 600 13px/1 ${WARDEN_FONT}; cursor: pointer; }
      button + button { width: 40px; background: #262d31; color: #e8ecee; }
      @media (prefers-color-scheme: light) {
        div { background: #fff; color: #14191c; border-color: #dce3e6; box-shadow: 0 12px 36px #0002; }
        button { background: #00838f; color: #fff; } button + button { background: #e9eef0; color: #14191c; } }`;
    root.append(style);
    const box = document.createElement('div');
    const message = document.createElement('p');
    message.textContent = 'Warden found a login to save.';
    box.append(message);
    const review = button(box, 'Review save', async (e) => {
      if (!e.isTrusted) return;
      review.disabled = true;
      const result = await toWarden({ bwliteSaveOpen: key }).catch(() => null);
      if (result?.opened) removeBar();
      else review.disabled = false;
    });
    button(box, '×', (e) => e.isTrusted && drop(key)).title = 'Dismiss';
    root.append(box);
    document.documentElement.append(bar);
    const shownBar = bar;
    setTimeout(() => bar === shownBar && drop(key), 60e3); // the offer expires then
  };
  addEventListener('pagehide', () => bar && drop(barKey, true)); // the bar goes with the page
  chrome.runtime.onMessage.addListener((m) => {
    if (m?.bwliteBar === false) return removeBar(); // a later login made it pointless
    if (typeof m?.bwliteBar !== 'string' || !/^[0-9a-f-]{20,100}$/.test(m.bwliteBar) || window !== top) return;
    showSave(m.bwliteBar);
  });
}
