/*
 * Wrist Key - the phone side. Calls the Home Assistant webhook for each action, then reads the answer Home
 * Assistant writes to /local/wrist-key/<webhook id>.json (webhooks can't send data back themselves).
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3.
 */
var Clay = require('./clay');
var clay = new Clay(require('./config'), null, { autoHandleEvents: false });

function settings() {
  try { return JSON.parse(localStorage.getItem('wk') || '{}'); } catch (e) { return {}; }
}

function send(dict) {
  Pebble.sendAppMessage(dict, function () {}, function () { setTimeout(function () { Pebble.sendAppMessage(dict); }, 500); });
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
  send({ CODE_LEN: s.codeLen === undefined ? 4 : s.codeLen, READY: 1 });
  if (s.url && s.hook) act('status');
});

Pebble.addEventListener('appmessage', function (e) {
  var p = e.payload;
  if (p.ACTION) act(p.ACTION, p.CODE);
});

Pebble.addEventListener('showConfiguration', function () {
  var s = settings();
  // Fill the form with what's saved (Clay keeps its own copy too).
  try {
    var c = JSON.parse(localStorage.getItem('clay-settings') || '{}');
    if (s.url) c.HA_URL = s.url; if (s.hook) c.WEBHOOK = s.hook; if (s.codeLen !== undefined) c.CODE_LEN = String(s.codeLen);
    localStorage.setItem('clay-settings', JSON.stringify(c));
  } catch (e) {}
  Pebble.openURL(clay.generateUrl());
});

Pebble.addEventListener('webviewclosed', function (e) {
  if (!e || !e.response) return;
  var v = clay.getSettings(e.response, false);
  function val(k) { return v[k] && v[k].value !== undefined ? v[k].value : v[k]; }
  var s = { url: String(val('HA_URL') || '').trim(), hook: String(val('WEBHOOK') || '').trim(), codeLen: parseInt(val('CODE_LEN') || '4', 10) || 0 };
  localStorage.setItem('wk', JSON.stringify(s));
  var msg = { CODE_LEN: s.codeLen };
  var key = base32(val('TOTP_TEXT'));
  // The key goes to the watch and isn't kept on the phone; the form shows it blank next time.
  if (key && key.length) msg.TOTP_SECRET = key;
  else if (val('TOTP_REMOVE') === true || val('TOTP_REMOVE') === 'true') msg.TOTP_CLEAR = 1;
  else if (key === null) msg.RESULT_TEXT = "That two-step key isn't valid";
  try { var c = JSON.parse(localStorage.getItem('clay-settings') || '{}'); delete c.TOTP_TEXT; delete c.TOTP_REMOVE; localStorage.setItem('clay-settings', JSON.stringify(c)); } catch (err) {}
  send(msg);
  if (s.url && s.hook) act('status');
});
