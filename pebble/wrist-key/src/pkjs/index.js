/*
 * Wrist Key - the phone side. Calls the Home Assistant webhook for each action, then reads the answer Home
 * Assistant writes to /local/wrist-key/<webhook id>.json (webhooks can't send data back themselves).
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3.
 */
var configPage = require('./config');

function settings() {
  var s;
  try { s = JSON.parse(localStorage.getItem('wk') || '{}'); } catch (e) { s = {}; }
  // 0.3.0 to 0.3.4 saved the word "true" as the two-step key when the box was left empty: drop it and take it off the watch.
  if (s.totp === 'true') { s.totp = ''; s.clearPending = true; localStorage.setItem('wk', JSON.stringify(s)); }
  return s;
}

function send(dict, done) {
  Pebble.sendAppMessage(dict, function () { if (done) done(true); }, function () {
    setTimeout(function () { Pebble.sendAppMessage(dict, function () { if (done) done(true); }, function () { if (done) done(false); }); }, 500);
  });
}
/** Removing the key is remembered until the watch has it: a watch that wasn't running Wrist Key gets it the next time. */
function clearDone(ok) {
  if (!ok) return;
  var s = settings();
  if (s.clearPending) { delete s.clearPending; localStorage.setItem('wk', JSON.stringify(s)); }
}

/** "JBSW Y3DP EHPK 3PXP" or an otpauth:// link → the secret's bytes. Null when it isn't valid base32. */
function base32(text) {
  var t = String(text || '').trim();
  var m = /[?&]secret=([^&]+)/i.exec(t);
  if (m) t = decodeURIComponent(m[1]);
  t = t.replace(/[\s=-]/g, '').toUpperCase();
  if (!t) return [];
  var alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567', bits = 0, value = 0, out = [];
  for (var i = 0; i < t.length; i++) {
    var v = alphabet.indexOf(t.charAt(i));
    if (v < 0) return null;
    value = (value << 5) | v; bits += 5;
    if (bits >= 8) { out.push((value >>> (bits - 8)) & 0xFF); bits -= 8; }
  }
  return out.length && out.length <= 64 ? out : null;
}

function base(s) { return (s.url || '').replace(/\/+$/, ''); }

function request(method, url, body, done) {
  var x = new XMLHttpRequest();
  x.open(method, url, true);
  x.timeout = 10000;
  if (body) x.setRequestHeader('Content-Type', 'application/json');
  x.onload = function () { done(x.status, x.responseText); };
  x.onerror = function () { done(0, ''); };
  x.ontimeout = function () { done(-1, ''); };
  x.send(body ? JSON.stringify(body) : null);
}

/** Polls the answer file until it carries our nonce. */
function waitForAnswer(s, nonce, tries, done) {
  request('GET', base(s) + '/local/wrist-key/' + encodeURIComponent(s.hook) + '.json?t=' + Date.now(), null, function (status, text) {
    var a = null;
    if (status === 200) { try { a = JSON.parse(text); } catch (e) { a = null; } }
    if (a && a.nonce === nonce) return done(a);
    if (tries <= 0) return done(null);
    setTimeout(function () { waitForAnswer(s, nonce, tries - 1, done); }, 1000);
  });
}

function statusFields(a) {
  var d = {};
  if (a.running !== undefined) d.RUNNING = a.running ? 'Running' : 'Stopped';
  if (a.version) d.VERSION = String(a.version);
  if (a.last_backup) d.LAST_BACKUP = String(a.last_backup);
  if (a.pc) d.PC_STATE = String(a.pc);
  if (a.autolock !== undefined) d.AUTOLOCK = a.autolock ? 1 : 0;
  return d;
}

function act(action, code) {
  var s = settings();
  if (!s.url || !s.hook) {
    return send({ RESULT_OK: 0, RESULT_TEXT: 'Set up Wrist Key: Pebble app, Wrist Key, Settings.' });
  }
  var nonce = String(Date.now()) + Math.floor(Math.random() * 1e6);
  var body = { action: action, nonce: nonce };
  if (code) body.code = code;
  request('POST', base(s) + '/api/webhook/' + encodeURIComponent(s.hook), body, function (status) {
    body = null; code = null;
    if (status === -1 || status === 0) return send({ RESULT_OK: 0, RESULT_TEXT: "Can't reach Home Assistant. Is Tailscale on?" });
    if (status >= 400) return send({ RESULT_OK: 0, RESULT_TEXT: 'Home Assistant said ' + status + '. Check the address.' });
    waitForAnswer(s, nonce, action === 'backup' ? 90 : 15, function (a) {
      if (!a) return send({ RESULT_OK: 0, RESULT_TEXT: 'No answer from Home Assistant. Is the Wrist Key package installed?' });
      var d = statusFields(a);
      if (action !== 'status') { d.RESULT_OK = a.ok ? 1 : 0; d.RESULT_TEXT = String(a.message || ''); }
      send(d);
    });
  });
}

Pebble.addEventListener('ready', function () {
  var s = settings();
  var hello = { CODE_LEN: s.codeLen === undefined ? 4 : s.codeLen, READY: 1 };
  // The two-step key again on every launch: a watch that missed it (the app wasn't open when you saved) gets it now.
  var key = s.totp ? base32(s.totp) : null;
  if (key && key.length) hello.TOTP_SECRET = key;
  else if (s.clearPending) hello.TOTP_CLEAR = 1;
  send(hello, hello.TOTP_CLEAR ? clearDone : null);
  if (s.url && s.hook) act('status');
});

Pebble.addEventListener('appmessage', function (e) {
  var p = e.payload;
  if (p.FIRST_RUN) { // Wrist Key was just installed: start without a two-step key from before
    var s = settings();
    if (s.totp || s.clearPending) { s.totp = ''; delete s.clearPending; localStorage.setItem('wk', JSON.stringify(s)); }
  }
  if (p.ACTION) act(p.ACTION, p.CODE);
});

function stamp(what) {
  var d = new Date(), hh = d.getHours(), mm = ('0' + d.getMinutes()).slice(-2);
  return (hh % 12 || 12) + ':' + mm + (hh < 12 ? ' AM' : ' PM') + (what ? ': ' + what : '');
}
// Messages from the settings page while it's open (Core Devices' Pebble app): what's saved now, and Remove.
Pebble.addEventListener('configmessage', function (e) {
  var d = e.data;
  if (typeof d === 'string') { try { d = JSON.parse(d); } catch (x) { d = {}; } }
  d = d || {};
  var s = settings();
  if (d.removeKey) {
    s.totp = ''; s.clearPending = true; s.lastSaved = stamp('two-step key removed');
    localStorage.setItem('wk', JSON.stringify(s));
    send({ TOTP_CLEAR: 1 }, clearDone);
  }
  if (e.respond) e.respond({ hasTotp: !!s.totp, last: s.lastSaved || '' });
});

Pebble.addEventListener('showConfiguration', function () {
  Pebble.openURL(configPage(settings()));
});

Pebble.addEventListener('webviewclosed', function (e) {
  if (!e || !e.response || e.response === 'CANCELLED') return;
  // The answer as the page sent it (encoded), already decoded, or (some Pebble apps) with the whole pebblejs:// address.
  var raw = String(e.response), v = null;
  [raw, (function () { try { return decodeURIComponent(raw); } catch (x) { return raw; } })()].forEach(function (t) {
    if (v) return;
    var i = t.indexOf('{');
    try { v = JSON.parse(i > 0 ? t.slice(i) : t); } catch (x) { v = null; }
  });
  if (!v || typeof v !== 'object') return;
  var old = settings();
  // An address or webhook left empty keeps the saved one: only what you change is changed.
  var s = { url: String(v.url || '').trim() || old.url || '', hook: String(v.hook || '').trim() || old.hook || '',
    codeLen: v.codeLen === undefined ? (old.codeLen === undefined ? 4 : old.codeLen) : parseInt(v.codeLen, 10) || 0, totp: old.totp || '' };
  var msg = { CODE_LEN: s.codeLen };
  // Only a typed key (a string) counts: 0.3.0 to 0.3.4 could send true here, which read as the key "TRUE".
  var key = typeof v.totp === 'string' ? base32(v.totp) : [];
  if (key && key.length) { s.totp = v.totp.trim(); msg.TOTP_SECRET = key; }
  else if (v.totpRemove) { s.totp = ''; s.clearPending = true; msg.TOTP_CLEAR = 1; }
  else if (old.clearPending) s.clearPending = true;
  // What this save did, shown at the top of the settings page next time: proof the phone got it.
  s.lastSaved = stamp(msg.TOTP_CLEAR ? 'two-step key removed' : msg.TOTP_SECRET ? 'two-step key saved' : '');
  localStorage.setItem('wk', JSON.stringify(s));
  localStorage.removeItem('clay-settings'); // from the old settings page
  send(msg, msg.TOTP_CLEAR ? clearDone : null);
  if (s.url && s.hook) act('status');
});
