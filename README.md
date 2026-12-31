<p align="center"><img src="docs/icon.png" width="128" alt="Warden icon"></p>

<h1 align="center">Warden</h1>

<p align="center">A native Android app and a Brave extension for your own <a href="https://github.com/dani-garcia/vaultwarden">Vaultwarden</a> server.</p>

Warden is a password manager for people who run their own Vaultwarden. It's written in Kotlin with Jetpack Compose and set in the Geist font. It talks only to your server, and everything stays encrypted on the phone until you unlock it.

**Highlights**

- **Works offline**: add and edit items with no connection; changes sync when your server is back.
- **Watchtower**: one security score, with exposed, reused and weak passwords, missing 2-step logins, http:// sites,
  expiring cards and duplicates, plus breach alerts in the background.
- **Hands-free unlock**: opens straight to your fingerprint or face, with nothing to tap.
- **Passkeys and autofill** everywhere, with a fallback for apps that ignore Android's autofill, and identities for
  address and sign-up forms.
- **Travel mode**: keep only chosen folders on the phone while you travel.
- **Moving between apps**: Credential Exchange with other password managers, imports from 1Password, LastPass and
  Keeper, and encrypted, password-protected or CSV exports.
- **Automatic encrypted backups** to a folder or a WebDAV server (Nextcloud, Synology…).
- **1Password-style extras**: ready-made item types (Wi-Fi, bank account, passport…), Markdown notes, Wi-Fi QR codes,
  Large Type, share by link, an Emergency Kit, PINs and memorable passwords, and a Quick Access search widget.
- **Warden for Brave**: the same vault in your browser, with an instant login menu under login fields, autofill for
  cards and addresses, passkeys, 2-step codes, Send, the generator and a full vault tab. See [Warden for Brave](#warden-for-brave).
- **Built for self-hosting**: several accounts and servers, Tailscale, client certificates (mutual TLS), sign-in
  approvals, archive, email aliases, file Sends and 2-step codes on your watch.

> Warden is an independent project. It isn't made by, endorsed by, or affiliated with Bitwarden, Inc. or the Vaultwarden project.

## Screenshots

<table align="center">
  <tr><td align="center"><img src="docs/screenshots/1-home.png" width="240" alt="Vault"><br><sub>Vault</sub></td><td align="center"><img src="docs/screenshots/4-item.png" width="240" alt="An item"><br><sub>An item</sub></td><td align="center"><img src="docs/screenshots/3-codes.png" width="240" alt="2-step codes"><br><sub>2-step codes</sub></td></tr>
  <tr><td align="center"><img src="docs/screenshots/2-list.png" width="240" alt="All items"><br><sub>All items</sub></td><td align="center"><img src="docs/screenshots/6-generator.png" width="240" alt="Generator"><br><sub>Generator</sub></td><td align="center"><img src="docs/screenshots/9-health.png" width="240" alt="Watchtower"><br><sub>Watchtower</sub></td></tr>
  <tr><td align="center"><img src="docs/screenshots/5-settings.png" width="240" alt="Settings"><br><sub>Settings</sub></td><td align="center"><img src="docs/screenshots/8-locked.png" width="240" alt="Locked"><br><sub>Locked</sub></td><td align="center"><img src="docs/screenshots/7-signin.png" width="240" alt="Sign in"><br><sub>Sign in</sub></td></tr>
</table>

**Generator**

<table align="center">
  <tr><td align="center"><img src="docs/screenshots/6-generator.png" width="180" alt="Password generator"><br><sub>Password</sub></td><td align="center"><img src="docs/screenshots/6b-generator-passphrase.png" width="180" alt="Passphrase generator"><br><sub>Passphrase</sub></td><td align="center"><img src="docs/screenshots/6c-generator-pin.png" width="180" alt="PIN generator"><br><sub>PIN</sub></td><td align="center"><img src="docs/screenshots/6d-generator-username.png" width="180" alt="Username generator"><br><sub>Username</sub></td></tr>
</table>

<sub>Taken automatically by the build (demo vault, no real data).</sub>

**Warden for Brave**

<table align="center">
  <tr><td align="center"><img src="docs/screenshots/brave-popup.png" width="220" alt="Popup vault with the Type filter"><br><sub>Popup vault</sub></td><td align="center"><img src="docs/screenshots/brave-generator.png" width="220" alt="Generator"><br><sub>Generator</sub></td><td align="center"><img src="docs/screenshots/brave-send.png" width="220" alt="New Send"><br><sub>New Send</sub></td></tr>
  <tr><td align="center"><img src="docs/screenshots/brave-autofill.png" width="220" alt="Autofill settings"><br><sub>Autofill settings</sub></td><td align="center"><img src="docs/screenshots/brave-security.png" width="220" alt="Account security"><br><sub>Account security</sub></td><td align="center"><img src="docs/screenshots/brave-menu.png" width="220" alt="Login menu under a field"><br><sub>Login menu on a page</sub><br><br><img src="docs/screenshots/brave-save.png" width="220" alt="Offer to save a login"><br><sub>Offer to save a login</sub></td></tr>
</table>

<p align="center"><img src="docs/screenshots/brave-vault-dark.png" width="640" alt="The full vault tab"><br><sub>The full vault tab</sub></p>
<p align="center"><img src="docs/screenshots/brave-watchtower.png" width="640" alt="Watchtower in the vault tab"><br><sub>Watchtower</sub></p>

<sub>Taken automatically by the extension's browser tests (demo vault, no real data).</sub>

## Contents

- [Screenshots](#screenshots)
- [Features](#features)
- [Getting started](#getting-started)
- [Client certificates (mutual TLS)](#client-certificates-mutual-tls)
- [Self-hosting over Tailscale](#self-hosting-over-tailscale)
- [How Warden keeps your vault safe](#how-warden-keeps-your-vault-safe)
- [Autofill and passkeys](#autofill-and-passkeys)
- [Sign-in approvals](#sign-in-approvals)
- [Warden for Brave](#warden-for-brave)
- [Building](#building)
- [Project layout](#project-layout)
- [Version history](#version-history)
- [Credits and licences](#credits-and-licences)

## Features

**Your vault**
- **Vault screen**:
  - Quick cards copy a password or a live 2-step code with one tap.
  - Favorites, Recently used and Recently changed sections fold open and closed.
  - Categories, folders, collections and tools follow below.
- **Search**: a slim search bar that looks through names, usernames, websites, notes, cards and identities.
- **Item types**: logins, secure notes, cards, identities and SSH keys, plus ready-made **Wi-Fi network, bank account,
  passport, driver's licence, software licence, server and crypto wallet** items (as in 1Password) with the right fields
  filled in. They're stored as normal Bitwarden items with custom fields, so every Bitwarden app can open them.
- **Notes in Markdown**: headings, lists, checklists, quotes, code, bold, italic and tappable links.
- **Wi-Fi QR code**: a Wi-Fi item shows a code guests scan with their camera to join the network.
- **Large Type**: show a password in big letters, one numbered box per character, to read across a room or type on a TV.
- **Share by link**: send someone a copy of an item through an encrypted, self-deleting link (1, 7 or 30 days; once, five
  times or more; optional password). The key is only in the link. Items keep their custom fields, password history and passkeys.
- **2-step codes**: live codes (standard and Steam) with a countdown, plus a Verification codes list with all of them.
- **Website icons** from your own server's icon service. You can turn them off.
- **Organizations and collections**: filter by either. Items you may only view can't be edited.

**Changing things**
- **Add, edit, clone and delete** items.
  - An edit starts from the item exactly as the server sent it. Anything Warden doesn't show (passkeys, attachments, URI match rules, linked fields, the item's own key) stays as it was.
  - A changed password goes into the password history.
- **Archive**: tuck away items you rarely use. They stay in your vault (and in Password health) but leave your lists,
  search and autofill. Open the Archive from the Vault screen or the menu to find one or put it back. Archiving is per user, like
  favorites, and needs Vaultwarden 1.37 or later.
- **Works offline**: add, edit, archive and delete items with no connection (no signal, off Tailscale, the server
  restarting). Changes are saved on the phone right away, marked "waiting to sync", and go to the server in order as
  soon as Warden reaches it. If an item changed on the server meanwhile, your offline version is kept as a separate
  item, "… (changed offline)", so nothing is lost. Attachments, folders and Sends still need the server.
- **One-tap password change**: on a login, Change password makes a new password, copies it and opens the site's
  change-password page. The old password stays until you confirm the change worked; then the new one is saved and the
  old one goes to the password history.
- **Trash**: restore items, or delete them for good.
- **Folders**: create, rename and delete them.
- **QR codes**: scan one to add an authenticator key.
- **Attachments**: open an item's files (decrypted on the phone and removed when Warden locks), add new ones (up to
  100 MB, encrypted on the phone with a key of their own before upload) and delete them.
- **Import from 1Password, LastPass and Keeper** (Settings, Your data): 1Password's 1PUX or CSV, LastPass's CSV, Keeper's JSON or CSV. Logins (with verification codes, extra websites and password history), cards, identities, SSH keys and secure notes keep their shape; other kinds (Wi-Fi, bank accounts, licences…) become secure notes with their fields. 1Password vaults, LastPass groups and Keeper folders become folders. Everything is encrypted on the phone and saved in one go; documents (files) and trashed items are left out.
- **Move to or from another app on the phone** (Android 14+): Credential Exchange lets Warden send passwords, passkeys,
  2-step keys, cards, addresses and notes straight to another password manager, or bring them in from one, with no
  file in between. Warden shows what will be shared and asks you to unlock and confirm first.
- **Automatic backups** (Settings, Protection): a password-protected export on a schedule (daily or weekly), saved to
  **a folder** (on the phone, or any storage app that offers folders: Files, Google Drive, Dropbox, OneDrive, a USB
  stick) or a **WebDAV** server (Nextcloud, ownCloud, Synology, a NAS). The newest 10 are kept. The backup password is
  separate from your master password, so a backup restores into any Bitwarden or Vaultwarden account; Warden keeps only
  the key made from it, sealed on the phone. Backups are made while the vault is open, after a sync.
- **Export** (asks for your master password first), in the formats Bitwarden and Vaultwarden import:
  - **Encrypted (this account)**: items stay encrypted with your account key; only this account can import it.
  - **Password protected**: encrypted with a password you choose (PBKDF2, 600,000 rounds); any account can import it.
  - **JSON** or **CSV** without encryption. CSV holds logins and notes only, as Bitwarden's does.

**Tools**
- **Generator**:
  - Passwords, memorable passwords (words from the EFF large wordlist) and PINs (4 to 12 digits, never an obvious one
    like 1234 or 0000).
  - Usernames: a random word, plus addressing (you+site@...), a catch-all domain, or an **email alias** from
    SimpleLogin, addy.io, Firefox Relay, DuckDuckGo, Fastmail or Forward Email (your own SimpleLogin or addy.io server
    works too). The service's API key goes only to that service and is kept sealed on the phone.
  - A history of what it made, sealed on the phone.
- **Send**: share text or a file (up to 100 MB) by link.
  - It's encrypted on the phone, and the key is only in the link.
  - It deletes itself after a set time or number of views, and can have a password.
- **Watchtower**: one security score for the vault, and what to fix: exposed, reused and weak passwords, sites that
  offer 2-step login you haven't turned on (from the public 2fa.directory list, downloaded whole so nothing about your
  vault leaves the phone), sites saved with http://, cards about to expire and duplicate logins. It also flags
  **compromised websites** (the site had a breach, from Have I Been Pwned's public list, after you last changed the
  password) and **passkeys available** (from the Passkeys Directory: sites where you could swap the password for a passkey).
  - Exposed passwords are checked with Have I Been Pwned. Only the first 5 characters of a SHA-1 hash leave the phone.
- **Breach alerts**: Warden runs the same exposed-password check on its own, at most once a day while the vault is open,
  and notifies you when a password shows up in a breach it wasn't in before. Item names stay off the lock screen.
- **2-step codes on your watch**: turn on On my watch for logins with a code, then tap the Codes on watch tile (or Send
  on the item). The Pebble app mirrors the notification, which shows the current code, the next one and when the
  current one runs out, so it never expires while you type. It's hidden on the phone's lock screen and removes itself.
- **Emergency Kit** (Settings, Your data): a page to print with your server, email and a box to write your master
  password in by hand, plus a QR code for setting up a new phone. Warden never puts the master password in it.
- **Fingerprint phrase**: the five-word phrase to compare with the web vault's.
- **Quick Access**: a home-screen search widget (tap to search the vault, or the key to copy a new password) and app
  shortcuts on Warden's icon (Search, New item, New password). The widget never shows anything from the vault.
- **Quick Settings tiles**: open the vault, copy a new password, lock Warden, fill the app on screen, and send codes to
  your watch.

**Accounts**
- **Several accounts**, on one server or different ones: add one from Settings or the lock screen, and switch between
  them. Each has its own sealed vault copy, PIN, biometric key and settings; only the open one is unlocked.
  Signing out removes just that account. Autofill, passkeys and sign-in approvals use the account that's open.

**Security**
- **Unlocking**: biometric unlock (Android Keystore), a PIN (Argon2id; five wrong tries removes it), and auto-lock after a time you choose.
- **Straight to the fingerprint**: when you unlocked with your fingerprint (or face) last time, Warden opens with that
  prompt already showing, each time you come back to it, with nothing to tap: face unlock signs straight in without a
  Confirm button, and the lock screen only shows the password if you cancel. Turn it off in Settings, Security.
- **Master password re-prompt** for items marked to ask for it.
- **Travel mode** (Settings, Protection): before a trip, keep only the folders you choose on this phone. Everything else
  is removed from it (not hidden): it isn't in the sealed vault copy, search, autofill or exports. Nothing on the screen
  says travel mode is on, except in Settings. Turning it off needs the master password (not the PIN or a fingerprint)
  and syncs everything back. The server and your other devices keep it all.
- **Clipboard**: copied passwords are marked sensitive and cleared after a set time.
- **Screenshots** are blocked unless you allow them. Nothing is backed up.
- **Autofill** in apps and browsers. **Passkeys** through Credential Manager (Android 14 and later).
- **Sign-in approvals**: approve "Log in with device" from a notification, the app or your watch, with no master password typed on the other device.

## Getting started

1. Install Warden. Each `build-v<version>` release has the APK and the Play bundle.
2. Enter your server's https address, such as `https://vault.example.com` or `https://<machine>.<tailnet>.ts.net:8443`. A pasted web-vault address (ending in `/#/login`) works too.
3. Sign in with your email and master password.
   - If your account has two-step login, enter the code from your authenticator app or from email.
   - Tick **Remember this phone** to skip the code next time.
4. In Settings:
   - Turn on **Unlock with biometrics**.
   - Choose Warden for **Autofill**.
   - On Android 14+, turn Warden on under **Passwords, passkeys & accounts**.
   - Optional: turn on **Fallback autofill** for apps that ignore Android's autofill.
   - Using Chrome or Brave? Tap **Fill in Chrome** / **Fill in Brave** under Filling in, and choose
     **Autofill using another service** in the browser's Autofill services page.
5. Optional: add Warden's tiles from the Quick Settings edit screen (pull down twice, then the pencil).
6. Moving from another password manager on the same phone? Settings → Import → **Another app on this phone**.
7. Optional: add the **Warden search** widget to your home screen, or touch and hold Warden's icon for its shortcuts.
8. Optional: in Settings → Protection, set up **Automatic backups** and look over **Breach alerts** and **Travel mode**.

## Client certificates (mutual TLS)

If your server only lets in devices that show a certificate of their own (for example a reverse proxy with client
authentication turned on), give Warden that certificate:

- On the sign-in screen: **Advanced → Server needs a client certificate?** (it also shows up by itself when the
  server asks for one). For an account you're already in: **Settings → Account → Client certificate**.
- **Import a certificate file**: a `.p12` or `.pfx` file with its password. Warden seals it with the phone's Keystore,
  like the vault, and it never leaves the phone.
- **Use one installed on this phone**: pick a certificate from Android's own store (Settings → Security → Encryption &
  credentials). Android asks you once to let Warden use it.

Warden offers the certificate only to that server, on every connection it makes there: sign-in, sync, attachments,
icons, live updates and sign-in approvals. Each server can have its own. Signing out leaves the certificate in place;
remove it from the same screen.

## Self-hosting over Tailscale

- **Warden must be in the tunnel.** Check the mode of Tailscale's **App split tunneling**:
  - In "exclude" mode, Warden must be unticked.
  - In "only allow" mode, Warden must be ticked.

  Reconnect Tailscale after changing it. Apps outside the tunnel can't look up `*.ts.net` names or reach `100.x` addresses.
- **Private DNS.** If the phone can't find a `*.ts.net` name (common with Private DNS on), Warden asks Tailscale's resolver at `100.100.100.100` directly.
- **Advanced → Server's Tailscale IP.** Connects to the IP you enter, without looking up the name. HTTPS still checks the certificate for the real name.
- **Advanced → Test connection.** Shows each step and what happened:
  - the phone's DNS
  - Tailscale's DNS
  - the connection to each address, and which local address it went out from
  - an HTTPS request to `/alive`

  A connection that goes out from a 192.168.x.x address means Warden isn't in the tunnel.

## How Warden keeps your vault safe

Warden implements the Bitwarden client protocol itself, with the platform's Java crypto and Bouncy Castle. It doesn't use the Bitwarden SDK, so the whole app is GPL-3.0.

| Step | What happens |
| --- | --- |
| Master key | PBKDF2-SHA256 or Argon2id, with your account's settings |
| Login | Only a hash of the master key is sent; the master password never leaves the phone |
| Account key | Stretched with HKDF and decrypted on the phone |
| Items | AES-256-CBC + HMAC-SHA256, with per-item keys where an item has one |
| Organizations | RSA-OAEP organization keys, opened with your private key |
| Sends | A random 16-byte secret per Send, stretched with HKDF, only in the link |
| Passkeys | ES256 (P-256), saved in Bitwarden's format so they also work in Bitwarden's apps |

On the phone:
- The session and the vault copy are sealed with AES-GCM under a key that stays in the Android Keystore.
- Decrypted keys exist only in memory while Warden is unlocked, and are wiped when it locks.
- Biometric unlock uses a second Keystore key. It works only right after a strong biometric check, and adding a new fingerprint or face makes it stop working.

## Autofill and passkeys

**Autofill**
- Suggestions show in the drop-down, and in the keyboard's suggestion strip on Android 11+.
- While the vault is open, Warden offers matching logins for apps (`androidapp://`) and sites.
- While it's locked, it offers **Unlock Warden**. **Search Warden** lets you pick any login.
- When you pick a login with a 2-step key, its code is copied, ready for the next screen (from the keyboard's
  suggestions too). Turn it off in Settings, Filling in.
- After you sign in somewhere new, Warden offers to save the login.
- **Identities** fill address, name, email and phone forms (shipping, sign-up, checkout) in apps and browsers.
- **Fill on request**: a keyboard's Fill password button (as in [WM Keyboard](https://github.com/wasi-master/wmkeyboard)) or a
  text box's own **Autofill** menu item works in any field, even one that doesn't look like a sign-in: Warden takes that
  box as the password field and offers the app's or site's logins, plus **Search Warden**.

**Keyboards (WM Keyboard and others)**
- Warden's logins show as chips in the keyboard's suggestion strip (Android 11 and later), in the keyboard's own colours
  where it sets them. WM Keyboard shows up to six.
- WM Keyboard's password-manager button opens Warden; what you copy there comes back on its paste chip, masked, since
  Warden marks copied passwords and codes as sensitive. Keyboards that respect that mark (WM Keyboard does) keep them out
  of their clipboard history.

**Chrome and Brave**
- Chrome (135 and later) and Brave (1.81 and later) only let a password manager fill in websites after you choose
  **Settings → Autofill services → Autofill using another service** in the browser. Until then they use their own.
- Warden checks each Chrome and Brave on the phone (stable, beta, dev, canary, nightly), shows **On** or **Off** for each under
  Settings, Filling in, and opens the right page with one tap. If one is still off, the Vault screen shows a one-time reminder.
- Other browsers (Firefox, Edge, Samsung Internet, Vivaldi and others) work without a setting.

**Fallback autofill** (for apps that ignore Android's autofill)
- Turn it on in Settings, Autofill. It uses an Android accessibility service, and only when you ask: from the
  accessibility button or the Fill tile, never by itself.
- It reads the screen once to find the username and password boxes and the app or site, lets you pick a login, then
  types it in. It sends nothing anywhere and keeps nothing it read.

**Passkeys** (Android 14+)
- **Making one**: Warden asks whether to save it in a new login or an existing one.
- **Using one**: Warden checks it's you first, with a fingerprint, face or screen lock.
- **Who can use them**:
  - Browsers must be on Google's privileged-browser list. Warden downloads it and refreshes it daily.
  - Apps must be listed in the site's `/.well-known/assetlinks.json`.

## Sign-in approvals

Like Facebook's "Was this you?": on a computer, choose **Log in with device** on the Vaultwarden or Bitwarden sign-in
page instead of typing your master password. Warden shows **Are you trying to sign in?** with the device, its IP address
and the fingerprint phrase, plus **Approve** and **Deny**.

- **Turn it on**: Settings → Sign-in approvals → *Ask me on this phone*. Warden keeps a small "Watching for sign-in
  requests" notification so Android lets it listen (you can hide that channel).
- **Live**: Warden listens on Vaultwarden's live-updates socket (`/notifications/hub`), so requests arrive in a second.
  It also checks every 3 minutes in case the socket drops. If your reverse proxy doesn't pass WebSockets, you'll only
  get the 3-minute checks.
- **Watches**: the notification carries its buttons to watches, so the Pebble (or Wear OS) shows Approve and Deny.
  Pair it with [Wrist Key](pebble/wrist-key)'s sign-in code for two-step logins.
- **Check the phrase**: approve only if the words match the ones on the device you're signing in on.
- **Approving sends your account key**, encrypted for that device's one-time public key (RSA-OAEP), the same way
  Bitwarden's own apps do it. Denying sends nothing. Requests expire after 15 minutes.
- **While Warden is locked**: approving needs your account key. It's only in memory while Warden is open, so by
  default you unlock Warden to approve (Deny always works). *Approve while Warden is locked* keeps a copy sealed by the
  Android Keystore so you can approve from the watch without unlocking. That's more convenient but weaker: anyone with
  your unlocked phone could approve a sign-in, though they'd still need your email and the request on their screen.
  Signing out deletes the copy.

## Warden for Brave

A browser extension for Brave (or any Chromium browser) with Warden's look: Geist, slate and cyan, rounded cards. It
signs in to the same Vaultwarden (or Bitwarden) server, self-hosted by default, and keeps the vault encrypted until you
unlock it.

**In the toolbar popup**

- Your vault with search and a Type filter (logins, cards, identities, notes, SSH keys), 2-step codes, and a full-size
  vault tab one click away (and a button there to go back to the small window).
- The generator (password, passphrase, PIN, username) with its history, and Send for text and files.
- Sign in with a password, a passkey or single sign-on (including a 2-step code, Key Connector and trusted devices).
- Settings for autofill, notifications and account security: Windows Hello or a PIN, session timeout, devices, the
  fingerprint phrase and changing the master password.

**On web pages**

- A login menu under login fields that opens the moment you click (the page's logins are ready before you get there),
  plus menus for card and address fields.
- Autofill on page load if you want it, fill assist for awkward sites (including their 2-step code field), passkeys,
  and an offer to save or update a login after you sign in.
- It can take over from Brave's own "Offer to save passwords and passkeys", so only Warden asks.

**In the vault tab**

Everything this app does with a vault: every item type and template, Markdown notes, Wi-Fi QR codes, share links,
attachments, archive and trash, offline changes, Send, Watchtower, sign-in approvals, import and export, travel mode,
breach alerts and automatic backups.

**Installing**

1. Download `warden-<version>-brave.zip` from the latest **Warden for Brave** release and unzip it.
2. Open `brave://extensions`, turn on **Developer mode**, choose **Load unpacked** and pick the unzipped `warden` folder.
3. Pin Warden to the toolbar, open it and sign in to your server.

Details, what's different from Android, and the tests: [browser/README.md](browser/README.md).

## Building

You need JDK 25 and the Android SDK with platform 37.2.

```
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug :app:assembleRelease :app:bundleRelease
```

CI runs the tests and builds the debug APK, the release APK and the Play bundle on every push. They're attached to a draft release named `build-v<version>`, and release builds are signed outside CI. The crypto tests use vectors made independently by `tools/make-vectors.py`.

## Project layout

```
app/src/main/java/com/williamsfyi/warden/
  Warden.kt     app state: session, keys, screens, saving, syncing
  Biometric.kt  biometric key wrapping
  api/          Vaultwarden API, Tailscale DNS fallback, connection test, client certificates
  crypto/       KDFs, EncStrings, RSA, HKDF, TOTP
  vault/        reading and writing items, generator, Watchtower and breach alerts,
                fingerprint, imports, exports, Credential Exchange format, email aliases,
                item templates, offline changes, travel mode, password changes
  store/        Keystore-sealed files
  approvals/    sign-in approvals service, notification and its buttons
  autofill/     autofill service and its unlock / picker screen
  passkey/      Credential Manager provider, WebAuthn, origin checks
  exchange/     Credential Exchange: sending to and importing from other apps
  accessibility/ fallback autofill (accessibility service and its picker)
  tile/         Quick Settings tiles
  quick/        Quick Access: the search widget and app shortcuts
  watch/        2-step codes on your watch
  backup/       automatic encrypted backups (folder, WebDAV)
  ui/           Compose screens
```

## Version history

| Version | Highlights |
| --- | --- |
| 0.14.1 | The generator's tabs fit: Passphrase is no longer cut short |
| 0.14.0 | Generator laid out like Warden for Brave's: Password, Passphrase, PIN and Username tabs, the result with ↻ and copy, Length typed in (5 to 128), Include A-Z, a-z, 0-9, symbols, minimum numbers and special characters, avoid ambiguous characters, and Generator history on its own screen. Pictures on empty screens (vault, search, Sends, folders, sign-in approvals, history) |
| 0.13.2 | Works with WM Keyboard's Fill password button (and any keyboard or text box that asks for a fill by hand) |
| 0.13.1 | Autofill in Chrome and Brave: checks each browser's "Autofill using another service" setting and opens it in one tap |
| 0.13.0 | Watchtower: compromised websites and passkeys available; Emergency Kit; Wi-Fi QR codes; Markdown notes; PINs and memorable passwords; 2-step code copied after any autofill |
| 0.12.0 | Watchtower, ready-made item types, Large Type, share by link, Quick Access widget and shortcuts |
| 0.11.3 | Fix: the fingerprint or face prompt really does open by itself on the lock screen |
| 0.11.2 | Hands-free unlock: no buttons while the fingerprint or face check runs, and no Confirm after face unlock |
| 0.11.1 | Opens straight to the fingerprint prompt when you used it last time; backups to a WebDAV server too |
| 0.11.0 | Works offline; breach alerts; 2-step codes on your watch; one-tap password change; travel mode; automatic backups |
| 0.10.1 | The main screen is called Vault instead of Home |
| 0.10.0 | Archive items; client certificates (mutual TLS) for self-hosted servers |
| 0.9.0 | Credential Exchange with other password managers; encrypted, password-protected and CSV exports; identity autofill; fallback autofill; Quick Settings tiles |
| 0.8.0 | Several accounts; add and delete attachments; file Sends; email aliases in the username generator |
| 0.7.0 | Sign-in approvals: approve "Log in with device" from a notification, the app or your watch |
| 0.6.0 | Import from 1Password, LastPass and Keeper |
| 0.5.0 | PIN unlock, attachments, keyboard autofill suggestions, vault export; screenshot-checked polish (cyan chips, matching buttons, list cards, item icons) |
| 0.4.1 | New shield-and-padlock icon; full write-up |
| 0.4.0 | Home screen in Geist with quick cards and folding sections; Warden's own colours |
| 0.3.0 | Slim search, icons, verification codes, trash, clone, folders, collections, Send, password health, username generator, history, QR scan, fingerprint |
| 0.2.2 | Test connection |
| 0.2.1 | Tailscale DNS fix; optional server IP |
| 0.2.0 | Biometric unlock, editing, generator, autofill, passkeys |
| 0.1.0 | Sign in with 2-step, unlock, browse, view, auto-lock |

## Credits and licences

- **Warden**: GPL-3.0 (see [LICENSE](LICENSE)).
- **Geist** by Vercel: SIL Open Font License 1.1 (`app/src/main/assets/GEIST_LICENSE.txt`).
- **Warden for Brave** (`browser/`): built on [BW Lite](https://github.com/yowmamasita/bw-lite) by Ben Adrian Sarmiento, MIT.
- **EFF large wordlist**: CC BY 3.0 US.
- **ZXing core**: Apache 2.0.
- **Bouncy Castle**: MIT-style. **OkHttp**, **AndroidX**, **Compose**: Apache 2.0.
