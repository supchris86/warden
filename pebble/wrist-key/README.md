# Wrist Key

Unlock and lock Bitwarden on your PC from your Pebble, through Home Assistant. Built for the Pebble Steel and
runs on every Pebble.

```
Pebble  ──AppMessage──▶  phone (PebbleKit JS)  ──HTTPS over Tailscale──▶  Home Assistant  ──HASS.Agent──▶  PC
```

**On the watch:** once you add your two-step key, the home screen opens with the **Authenticator**: the live code, the seconds left and a bar, with a short buzz each time a new code starts. Below it, each with its icon: Unlock vault · Lock PC + vault · Vaultwarden (running, version, last backup, PC state) · Back up
now · Auto-lock on/off. Unlocking asks for a short code you key in with Up/Down/Select. A double vibe and an opening
padlock mean done; a long vibe means it didn't work, with the reason.

**Approve sign-ins from your wrist.** Wrist Key and [Warden](../..) together work like Facebook's login approvals:

1. On a computer, choose **Log in with device** on the Vaultwarden sign-in page.
2. Your Pebble buzzes with **Are you trying to sign in?** from Warden (Settings → Sign-in approvals). Press **Approve**
   or **Deny** right on the watch.
3. If you sign in with your master password instead, open **Sign-in code** on the watch for Vaultwarden's two-step
   code. It's worked out on the watch (30-second codes, RFC 6238), so it works even when your phone isn't nearby.

To set up the code: in the Vaultwarden web vault go to Settings → Security → Two-step login → Authenticator app, copy
the key under the QR code, and paste it into Wrist Key's settings in the Pebble app. The watch needs the right time,
which it gets from your phone.

## What's stored where

| Where | What |
| --- | --- |
| Watch | The code length, and your Vaultwarden two-step key if you add one (in the watch's app storage). |
| Phone (Pebble app settings) | Your Home Assistant address, the webhook ID and the two-step key (so it's sent to the watch again each time Wrist Key starts, in case the watch missed it). A new install of Wrist Key starts without a key: the phone forgets the old one. |
| Home Assistant `secrets.yaml` | The webhook ID and the unlock code. |
| PC | Your Bitwarden master password, encrypted with Windows DPAPI (only your Windows account can read it). |

Unlocking types the master password into Bitwarden, so it has to live on the PC. Home Assistant only works when
**all** of these hold: the webhook ID is right, the code is right (3 wrong codes lock it out for 15 minutes), and
Windows is unlocked (HASS.Agent's session sensor). The script types only when Bitwarden's own window is in front.
To revoke the watch, change `wrist_key_webhook`. To remove the password, delete `%LOCALAPPDATA%\WristKey`.

## Setup

### 1. PC (HASS.Agent)

1. Copy the three scripts in `windows/` to e.g. `C:\Users\<you>\WristKey\`.
2. Run `Save-WristKeyPassword.ps1` once and enter your Bitwarden master password.
3. In **HASS.Agent → Commands → Add**, add two **PowerShell** commands (run them in the HASS.Agent app, not the
   Satellite service, so they can reach your desktop):
   - `WristKeyUnlock`: `powershell -ExecutionPolicy Bypass -WindowStyle Hidden -File C:\Users\<you>\WristKey\WristKey-Unlock.ps1`
   - `WristKeyLock`: `powershell -ExecutionPolicy Bypass -WindowStyle Hidden -File C:\Users\<you>\WristKey\WristKey-Lock.ps1`
   Entity type **Button**. They show up in Home Assistant as `button.<pc>_wristkeyunlock` and `button.<pc>_wristkeylock`.
4. Make sure HASS.Agent's **SessionState** sensor is on (`sensor.<pc>_sessionstate`).

### 2. Home Assistant

1. If you don't use packages yet, add to `configuration.yaml`:
   ```yaml
   homeassistant:
     packages: !include_dir_named packages
   ```
2. Copy `homeassistant/wrist_key.yaml` to `/config/packages/`, and edit the names under *Your entities* (the two
   buttons, the session sensor, `person.<you>` for auto-lock, and the Vaultwarden add-on's sensors; turn on the
   *running* and *version* entities of the add-on under Settings → Devices → Vaultwarden if they're disabled).
3. Copy `homeassistant/wrist_key_write.sh` to `/config/` and make it executable (`chmod +x /config/wrist_key_write.sh`,
   e.g. from the Terminal add-on).
4. Add to `secrets.yaml`:
   ```yaml
   wrist_key_webhook: <long random id, e.g. openssl rand -hex 24>
   wrist_key_code: "4271"
   ```
5. Restart Home Assistant (once, so it serves `/config/www` at `/local`). Needs Home Assistant 2025.4 or newer.

### 3. Watch

Install `wrist-key.pbw` (from the draft release) with the Pebble app, open its **Settings** (a page in Warden's look:
Geist, slate and cyan), and enter your Home Assistant Tailscale address, the webhook ID, how many digits your code has
and, if you like, your two-step key. The settings page is `config/settings.html`; `config/build.py` puts it into
`src/pkjs/config.js`.

## How an action works

The phone posts `{"action": "unlock", "code": "4271", "nonce": "…"}` to `/api/webhook/<id>`. Webhooks can't answer
with data, so the automation writes its answer (ok, message, Vaultwarden status, PC state) to
`/config/www/wrist-key/<id>.json`, and the phone reads `/local/wrist-key/<id>.json` until it sees its own nonce, then
tells the watch.

## Building

`pebble build` in this folder (Pebble SDK 4.x). `WK_DEMO=1 pebble build` makes a copy that tours the screens with
sample answers, for screenshots. CI (`.github/workflows/wrist-key.yml`) builds it and puts the `.pbw` and
screenshots on a draft release.
