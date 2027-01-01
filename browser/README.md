# Warden for Brave

Warden's browser extension for Brave (and Chrome, Edge or any Chromium browser). It opens the same Vaultwarden or
Bitwarden vault as the Android app, with the same look: Geist, deep slate with cyan, rounded cards, pill buttons and
icons for sites. Light or dark mode follows your system.

It comes in two parts. The **toolbar popup** is for quick filling. The **vault tab** is the whole Warden app in a
browser tab: every item type, the tools and the settings.

<p>
  <img src="screenshots/vault-dark.png" width="640" alt="Warden's vault tab in dark mode: the rail, the vault list and a login with its 2-step code">
</p>
<p>
  <img src="screenshots/vault-light.png" width="420" alt="The vault tab in light mode">
  <img src="screenshots/watchtower.png" width="420" alt="Watchtower with the vault's score and what to fix">
</p>
<p>
  <img src="screenshots/wifi.png" width="420" alt="A Wi-Fi item with a QR code guests can scan">
  <img src="screenshots/generator.png" width="420" alt="The generator: passwords, memorable passwords, PINs and usernames">
</p>
<p>
  <img src="screenshots/popup-dark.png" width="260" alt="The popup's Vault screen in dark mode">
  <img src="screenshots/popup-menu.png" width="260" alt="A login card's copy menu">
  <img src="screenshots/popup-settings.png" width="260" alt="The popup's Settings tab">
</p>
<p>
  <img src="screenshots/menu.png" width="260" alt="Warden's login menu under a username field">
  <img src="screenshots/save.png" width="300" alt="Warden offering to save a login">
</p>

## Contents

- [The toolbar popup](#the-toolbar-popup)
- [The vault tab](#the-vault-tab)
- [Tools](#tools)
- [Security](#security)
- [In the background](#in-the-background)
- [Features compared with Warden for Android](#features-compared-with-warden-for-android)
- [Install in Brave](#install-in-brave)
- [How Warden keeps your vault safe](#how-warden-keeps-your-vault-safe)
- [Development](#development)
- [Versions](#versions)
- [Credits](#credits)

## The toolbar popup

The popup's Vault screen is laid out like Bitwarden's, in Warden's own look: a large **Vault** title with **Add**, the
full vault, **Lock** and your account (its initials); search with **Sync**; **Autofill suggestions** for the page you're on
and **All items**, one card per login with its website's icon, **Fill**, open, copy (username or password) and more (edit,
Fill & save, note). Tabs along the bottom: **Vault**, **Generator** (a quick password generator), **Send** (opens Send in the
vault tab) and **Settings** (your vaults, Never lock, appearance, lock, Cards & addresses, the full vault's settings).

**Generator** has the same options, labels and order as the vault tab's and Warden for Android's: Password (length 5
to 128, A-Z, a-z, 0-9 and symbols, minimum numbers and special characters, avoid ambiguous characters), Passphrase
(number of words, separator, capitalize, include number), PIN and Username (random word, plus addressed email,
catch-all email, forwarded email alias), with ↻ and copy next to the result and **Generator history**. The two share
their settings. **Send** lists your Sends with Copy link. **Create** opens a menu: **Text** is a form right in the popup (name, text,
hide it by default, deletion date, anyone with the link or with a password, maximum access count, hide your email,
private note); **File** opens the same form in its own small window, since picking a file would close the popup. Save
makes the link and copies it. Screens with nothing on them
yet (no Sends, no history, no matching items, an empty vault) show a small picture and what to do.

<p>
  <img src="screenshots/popup-generator.png" width="260" alt="The popup's generator">
  <img src="screenshots/popup-send.png" width="260" alt="The Send tab with nothing sent yet">
  <img src="screenshots/popup-history.png" width="260" alt="Generator history, empty">
</p>

**Settings** has the same pages as Bitwarden's, in Warden's look:

- **Account security**: unlock with Windows Hello (and whether to ask for it straight away) or a PIN; the session timeout
  (1 minute to 4 hours idle, on system lock, on browser restart, never, or custom) and what it does (lock, or log out:
  the vault is removed from this browser, unless it has changes still waiting to sync); the devices signed in to the
  account (remove one, where your server supports it); the fingerprint phrase; two-step login (in your web vault); and
  **Change master password** (your vault key stays the same; this browser logs in again with the new password).
- **Autofill**: make Warden the browser's password manager: Brave's own **Offer to save passwords and passkeys** (and its
  address and card filling) goes off, as Bitwarden does it. The vault offers it once after you sign in. Where another
  extension (like Bitwarden) has that setting, Brave goes with the one installed last: Warden says so, and takes over once
  you press **Disable** next to it in Brave's password settings or remove it; the menu under login fields and now under card and address fields (cards and
  identities fill the whole form, also across a checkout's frames), or only when a field is clicked; cards and
  identities among the popup's Autofill suggestions; the autofill shortcut; autofill on page load (off by default,
  https only, never logins that re-prompt; logins keep their own choice from other Bitwarden apps); the right-click
  menu; copying the 2-step code after a fill; clearing the clipboard; the default URI match detection; and blocked
  domains (no menu, page-load filling or save offers there).
- **Notifications**: ask to save and use passkeys (off hands sites to the browser's own passkey prompt), ask to add
  logins, ask to update logins, and excluded domains (never asked to save).

<p>
  <img src="screenshots/popup-security.png" width="260" alt="Settings, Account security">
  <img src="screenshots/popup-autofill.png" width="260" alt="Settings, Autofill">
  <img src="screenshots/popup-notifications.png" width="260" alt="Settings, Notifications">
</p>

### Fill assist

Some sign-in pages split the login over several steps, rename their fields or put decoy inputs next to the real ones.
**Fill assist** (Settings > Autofill, on by default) uses rules for those sites, built into Warden (`rules.js`): which
field is the username, which the password and which the 2-step code, for Google, Microsoft, Apple, Amazon, GitHub,
Yahoo, PayPal, Facebook, Instagram, X, LinkedIn, Netflix, Discord, Reddit, eBay, Atlassian, Salesforce and Dropbox. On a
site's 2-step page the code field gets the menu too, and fills the login's current code. Nothing is collected or sent
anywhere; where a rule's fields aren't on the page, Warden's usual detection decides.

<img src="screenshots/popup-assist.png" width="260" alt="About fill assist">

**Type** under the search box picks what the list shows: Logins, Cards, Identities, Secure notes or SSH keys, each with
its count. Cards and identities fill forms on the page; every type has its own copy menu (card number, security code,
expiry; name, email, phone, address; the note; public key, fingerprint, private key) and opens in the full vault from
its more menu. Search works inside the chosen type; × clears it.

<p>
  <img src="screenshots/popup-types.png" width="260" alt="The Type menu: Logins, Cards, Identities, Secure notes and SSH keys with counts">
  <img src="screenshots/popup-cards.png" width="260" alt="The popup showing only cards">
</p>

<p>
  <img src="screenshots/login-dark.png" width="260" alt="Signing in: email, Remember email, Continue, Log in with passkey, Use single sign-on and the Accessing menu">
  <img src="screenshots/login-step2.png" width="260" alt="Signing in, step two: the master password">
</p>

- **Signing in** takes two steps: your email (with **Remember email**), then your master password, then a two-step code
  if the account asks for one. Pick the server with **Accessing:** at the bottom: self-hosted (the default, with a box
  for your server's address), bitwarden.com or bitwarden.eu. The last server you signed in to is filled in next time. **Not you?** goes back to the email. A new vault is named after its email; rename it in **Vaults**.
- **Log in with passkey** and **Use single sign-on** sit under Continue, as in Bitwarden. Both open a small Warden window
  (the toolbar popup closes when another tab takes the focus). A passkey is asked for in a tab of your server's web
  vault, because a passkey only answers its own site; it has to be one set up with encryption in the web vault
  (Settings > Security > Login with passkey), so it opens your vault without the master password. Single sign-on asks
  for your organization's SSO identifier, opens its sign-in page in a tab, asks for a 2-step code if your account has
  one (authenticator app or email), then opens the vault the way your organization does it: with your master password;
  with the organization's **Key Connector** (no master password); or as a **trusted device**: a new device is approved
  from another device of yours (compare the fingerprint phrase), by an administrator, or with your master password, and
  **Remember this device** lets the next single sign-on here open the vault straight away. A vault without a master
  password unlocks with **Unlock with single sign-on** on the lock screen (or a PIN or Windows Hello). Your server has to
  offer them: Bitwarden does; on Vaultwarden, single sign-on needs it turned on (SSO_ENABLED) and passkey login a
  version that has it.

- **Search and fill** your logins. Click a login field and that site's logins show in a menu right under it.
  **Ctrl+Shift+L** (Cmd+Shift+L on a Mac) fills the top one without opening the popup.
- **2-step codes**, standard and Steam Guard. One click copies the code, and it's copied when you fill too.
- **Cards & addresses**: fill a card or an identity into a checkout, sign-up or address form.
- **Passkeys**: create and sign in with passkeys, stored the way Bitwarden stores them, so Warden on Android and the
  official apps can use them too. One button hands a request back to Brave for a phone or security key.
- **Save and update**: after you sign in somewhere, a small bar offers **Review save**, and you confirm in Warden's own window.
- **Fill & save** (Bitwarden's Autofill and save): search finds a login that isn't saved for this site, and one click
  fills it and adds the site to its URLs, so it's offered here from then on. When you edit a login, **Add <site>** puts the
  page's address in its URLs.
- **Add and edit logins**, and **re-prompt** for logins that ask for the master password.
- **vault** opens the vault tab. **Unlock with a PIN** once you've set one.

## The vault tab

Open it with **vault** in the popup, **Open the Warden vault** on the toolbar button's right-click menu, or a shortcut
you choose at `brave://extensions/shortcuts`.

**Your vault**
- **Vault home**: Favorites, Recently used and Recently changed, which fold open and closed.
- **A rail** with All items, Favorites, Verification codes, the categories, your folders, collections, Archive and Trash.
- **Search** looks through names, usernames, websites, notes, cards and identities. Ctrl+F jumps to it.
- **Item types**: logins, secure notes, cards, identities and SSH keys, plus ready-made **Wi-Fi network, bank account,
  passport, driver's licence, software licence, server and crypto wallet** items. They're normal Bitwarden items with
  custom fields, so every Bitwarden app can open them.
- **Notes in Markdown**: headings, lists, checklists, quotes, code, bold, italic and links.
- **Wi-Fi QR code**: a Wi-Fi item shows a code guests scan with their phone camera to join.
- **Large Type**: a password in big letters, one numbered box per character.
- **Share by link**: send someone a copy of an item through an encrypted link that deletes itself (1, 7 or 30 days;
  once, five times or no limit; optional password). The key is only in the link.
- **Verification codes**: live codes with a countdown, and a list of all of them.
- **Website icons** from your own server's icon service. You can turn them off.
- **Organizations and collections**: filter by collection. Items you may only view can't be edited.

**Changing things**
- **Add, edit, clone and delete** items of every type, with custom fields (text, hidden, yes/no). An edit starts from
  the item exactly as the server sent it: passkeys, attachments, URI match rules and linked fields stay as they were.
  A changed password goes into the password history, which you can show and copy.
- **New SSH keys** are made for you (Ed25519, in OpenSSH format).
- **Archive** (Vaultwarden 1.37 or later) and **Trash** (restore, or delete for good).
- **Works offline**: add, edit, archive and delete with no connection. Changes are kept on this computer, marked
  "waiting to sync", and go to the server in order as soon as it answers. If an item changed on the server meanwhile,
  your offline version is kept as "… (changed offline)".
- **One-tap password change**: makes a new password, copies it and opens the site's change-password page. The old one
  stays until you say the change worked.
- **Folders**: create them from the rail.
- **Scan a QR code** for an authenticator key, from the tab showing it or from a picture.
- **Attachments**: download (decrypted here), add (up to 100 MB, encrypted here with a key of their own) and delete.

## Tools

- **Generator**: passwords, memorable passwords (EFF large wordlist), PINs (never an obvious one) and usernames: a
  random word, a plus address, a catch-all domain, or an **email alias** from SimpleLogin, addy.io, Firefox Relay,
  DuckDuckGo, Fastmail or Forward Email. A history of what you copied is kept, encrypted.
- **Send**: share text or a file by link. It's encrypted here, deletes itself after a set time or number of views, and can have a password.
- **Watchtower**: one score for the vault, and what to fix: exposed passwords (Have I Been Pwned, with only 5
  characters of each hash leaving the computer), compromised websites, reused and weak passwords, sites that offer
  2-step login or passkeys you aren't using, http:// sites, expiring cards and duplicate logins.
- **Sign-in approvals**: approve "Log in with device" from another Bitwarden app, after checking the fingerprint phrase.
- **Import** from 1Password (1PUX or CSV), LastPass (CSV), Keeper (JSON or CSV) and Bitwarden (JSON, password-protected JSON or CSV).
- **Export** (asks for your master password first): password protected, encrypted for this account, JSON or CSV.
- **Emergency Kit**: a page to print with your server, email and a box for your master password, plus a QR code.
- **Fingerprint phrase** to compare with the web vault's.

## Security

- **Unlock with a PIN** (Argon2id; five wrong tries removes it) or with **Windows Hello / Touch ID** (WebAuthn PRF:
  Windows 11 or a Mac with Touch ID). The PIN also works in the popup.
- **Straight to Windows Hello**: if you used it last time, the lock screen asks for it straight away. You can turn this off.
- **Auto-lock** when the browser closes (the default), after a time without use, or when the computer locks.
- **Re-prompt**: items marked to ask for the master password ask for it before showing, copying or filling.
- **Travel mode**: keep only the folders you choose on this computer. Everything else is removed from it, not hidden.
  Turning it off needs the master password.
- **Clipboard**: copied passwords and codes are cleared after the time you set, but only if the clipboard still holds
  what Warden put there.

## In the background

- **Breach alerts**: once a day while Warden is open, the exposed-password check runs on its own and notifies you of a
  password in a breach it wasn't in before. Item names stay out of the notification.
- **Automatic backups**: a password-protected export, daily or weekly, to your Downloads folder (in "Warden backups")
  or a WebDAV server (Nextcloud, ownCloud, Synology, a NAS). The newest 10 are kept. The backup password is separate
  from your master password.
- **Sign-in request notifications**, checked every minute while Warden is open.
- **Right-click menu**: **Generate a password here** in any text field; **Open the Warden vault** and **Lock Warden** on the toolbar button.
- **Shortcuts** (set them at `brave://extensions/shortcuts`): fill the top login, open the vault, copy a new password, lock.

## Features compared with Warden for Android

Everything the Android app does with a vault, the extension does too, except what only makes sense on a phone:

| Android | In the extension |
|---|---|
| Autofill service, fallback (accessibility) autofill, inline suggestions | The popup, the in-page login menu, Ctrl+Shift+L, and Cards & addresses |
| Fingerprint and face unlock | Windows Hello / Touch ID (WebAuthn PRF), where the computer supports it |
| Quick Settings tiles, home-screen widget, app shortcuts | Keyboard shortcuts and the right-click menu |
| Backups to a folder through Android's file picker | Backups to the Downloads folder, or WebDAV as on Android |
| Client certificates (mutual TLS) uploaded into the app | Brave uses the certificates in Windows' (or macOS') store and asks which one to use |
| 2-step codes on a Pebble watch | Not in the extension (it's a phone notification) |
| Credential Exchange with other apps on the phone | Not in the extension (an Android feature); use import and export |
| Blocking screenshots | Not possible in a browser |
| Approving sign-ins while Warden is locked | Approving needs the vault open |

## Install in Brave

1. Download `warden-<version>-brave.zip` from the latest **Warden for Brave** release and unzip it somewhere permanent.
2. Go to `brave://extensions` and turn on **Developer mode** (top right).
3. Click **Load unpacked** and pick the `warden` folder. To update, unzip the new version over it and click the reload
   arrow on Warden's card.
4. Pin Warden from the puzzle-piece menu, click it, and sign in with your server address, email and master password.

Optional: in Brave's Settings → Autofill and passwords → Password Manager, turn off **Offer to save passwords** so Brave
and Warden don't both ask.

## How Warden keeps your vault safe

Your master password never leaves Warden. The vault key and the decrypted list live in the browser's memory-only
session storage and are gone when you lock or quit the browser. **Never lock** (in the popup) keeps the key on disk
instead. The PIN and Windows Hello keep the key wrapped on disk: with Argon2id from your PIN, or with a secret your
computer gives only after your fingerprint, face or Windows PIN. The copy kept for offline use is your vault as the
server sends it, still encrypted.

Nothing is filled without a click or the shortcut, and the in-page menu only fills on a real click on the visible menu.
Notes in Markdown are escaped: only Warden's own tags appear. The menu and save bar use Geist too, but the font is sent
to the page as data, so the extension's files stay unreachable from websites and sites can't check for Warden.
Watchtower downloads the public lists whole, so nothing about your vault leaves the computer. Email alias keys go only
to that service and are kept encrypted. See [SECURITY.md](SECURITY.md) and [PRIVACY.md](PRIVACY.md).

## Development

No build step and no dependencies.

```sh
node test.mjs                                        # offline checks (crypto, imports, exports, Watchtower, the offline queue…)
sh pack.sh && node test.mjs --package                # dist/warden-<version>-brave.zip, and checks it
CHROME=$(which google-chrome) node test-browser.mjs  # the extension in a real Chromium against a fake vault and sites
CHROME=$(which google-chrome) V2=1 node test-browser.mjs  # the same with accounts on Bitwarden's V2 encryption
```

`SHOTS=<dir> PART=app ONLY=screenshots CHROME=… node test-browser.mjs` takes the screenshots above. CI
(`.github/workflows/browser.yml`) runs all of it on every change under `browser/` and attaches the zip to a draft release.

Files: `popup.*` (toolbar popup), `app.*`, `app-tools.js` and `ui.js` (vault tab), `vault.js` (every item type, folders,
Sends, sync, the offline queue, approvals), `tools.js` (generator, Watchtower, templates, Markdown), `data.js` (imports and
exports), `backup.js`, `unlock.js` (PIN and Windows Hello), `formfill.js` (cards and identities), `background.js` and
`background-extra.js` (service worker), `offscreen.*` (clipboard), `bw.js`, `cose.js` and `argon2.js` (crypto).

## Versions

| Version | What's new |
|---|---|
| 0.8.7 | A grey Warden icon in the toolbar while the vault is locked (like Bitwarden); pressing the button over the full vault tab always ends with Warden open: if closing the tab takes the popup with it, it opens again, or in a popup-sized window |
| 0.9.0 | A new lock screen laid out like Bitwarden's: a padlock picture, "Your vault is locked", the master password with an eye to show it, then Unlock with PIN, Unlock with Windows Hello, single sign-on and Log out, and the server it is reaching at the foot. Unlocking is automatic like Warden for Android: it starts with the way you unlocked last time (Windows Hello opens straight away in a small Warden window; the PIN box comes up by itself). Settings → Account security → "Unlock the way you did last time" turns that off. The vault tab's empty pages (an empty vault, no cards or notes yet, an empty trash or folder, no search results) get Warden's pictures, with a button to add the first item |
| 0.9.1 | **Get started with Warden**, a checklist for new users at the top of the vault page (like Bitwarden's): add your vault, import your passwords, pin Warden to the toolbar, make Warden Brave's password manager, and unlock with Windows Hello or a PIN. Each step checks itself, the list folds away, and it can be dismissed for good |
| 0.9.2 | The Windows Hello window opens where the toolbar popup was (top right of the browser window) instead of the left edge of the screen, fills its window with no sideways scrollbar, and waits until it has the focus before asking for Windows Hello, so the automatic unlock no longer fails with "timed out or was not allowed" |
| 0.9.3 | The popup's automatic unlock is off: the lock screen waits for you to pick the master password, PIN or Windows Hello. Turn it back on in Settings → Account security → "Unlock the way you did last time" |
| 0.9.4 | The Windows Hello window stays where it opened (top right) until the vault is unlocked, then closes itself and Warden opens in the toolbar again; pressing Windows Hello again brings the same window forward instead of making another |
| 0.9.5 | One press for Windows Hello: pressing Unlock with Windows Hello in the popup opens the Warden window and the Windows Hello prompt straight away, without a second press there. Your initials (in the vault and on the lock screen) open **Account actions**, like Bitwarden's: each vault with its server and whether it's unlocked, Add account, Manage vaults (rename, reorder, remove), Lock now and Log out |
| 0.9.6 | The lock screen drops its Vaults link: your initials at the top open Account actions, where Manage vaults is |
| 0.9.7 | The Windows Hello button is now **Unlock with Biometrics**, on the lock screen, in the vault tab and in Settings (it's Windows Hello on Windows and Touch ID on a Mac) |
| 0.9.8 | Two-step login gets a **Verify your identity** screen like Bitwarden's: a picture, the code (the master password isn't asked again), **Don't ask again on this device for 30 days**, Continue logging in, and **Use your recovery code**, which turns two-step login off for the account with the web vault's recovery code and logs you in. In the vault tab, the Get started checklist moves to the wide right side while no item is open |
| 0.9.9 | Windows Hello from the vault tab's lock screen (the button, or "Straight to Windows Hello") now opens in Warden's popup-sized window at the top right instead of in the tab; the tab unlocks by itself when it's done. There's only ever one Windows Hello window, and the windows Warden opens no longer fail to appear when Chrome refuses their place on the screen (it then puts them where it likes) |
| 0.9.10 | No more "Extension context invalidated" errors on the extension's page: tabs opened before Warden was updated keep the old page script, whose messages to Warden now fail quietly (reload the tab to get Warden there again) |
| 0.8.6 | Pressing the toolbar button while the full vault tab is on screen goes back to the small window: the tab closes and the popup stays |
| 0.8.5 | The login menu opens the moment a login field is focused: Warden starts with the page (not after it finishes loading) and has the page's logins ready in advance; Autofill on page load fills as soon as the form is there |
| 0.8.4 | A shrink button next to Warden in the full vault's sidebar closes the tab and opens the toolbar popup again (or a popup-sized window where the browser won't open it) |
| 0.8.3 | Create > File opens the New file page right in the popup on Windows (a joined Choose file box shows the file's name); the vault tab's sidebar keeps Settings, Sync and Lock on screen when a long list loads |
| 0.8.2 | The same title row on every popup screen: Add (Create on Send), the full vault, Lock and your account |
| 0.8.1 | Send: Create opens Text or File, each with a form like Bitwarden's (deletion date, password, access limit, hide email, private note); the link is copied when you save |
| 0.8.0 | Generator laid out like Bitwarden's and the same everywhere (popup, vault tab, Android): Password, Passphrase, PIN, Username; minimum numbers and special characters; Generator history. The Send tab lists your Sends. Pictures on empty screens |
| 0.7.0 | Warden takes over Brave's **Offer to save passwords and passkeys** (offered once in the vault, and in Settings > Autofill), says when another extension like Bitwarden has it, and keeps it after a restart |
| 0.6.2 | Fix: after logging in, the popup stayed as small as the login screen had made it |
| 0.6.1 | The server address is kept as you type it (Enter goes on to the email), so closing the popup doesn't lose it |
| 0.6.0 | Single sign-on with a **2-step code**, **Key Connector** and **trusted devices** (approve from another device or by an administrator, Remember this device); Unlock with single sign-on on the lock screen |
| 0.5.1 | The popup fits a zoomed browser: the tabs stay at the bottom and only the list scrolls, instead of the whole window |
| 0.5.0 | **Log in with passkey** (WebAuthn with PRF: opens the vault without the master password) and **Use single sign-on** (your organization's sign-in page, then the master password) on the login screen |
| 0.4.1 | **Fill assist**: built-in rules for sign-in pages (Google, Microsoft, Apple, Amazon, GitHub and more), including their 2-step code fields |
| 0.4.0 | Settings pages like Bitwarden's: **Account security** (Windows Hello and PIN, session timeout and timeout action, devices, fingerprint phrase, two-step login, change master password), **Autofill** (default password manager, suggestions under card and address fields, shortcut, autofill on page load, context menu, copy 2-step code, clear clipboard, default URI match, blocked domains) and **Notifications** (passkeys, add and update logins, excluded domains) |
| 0.3.2 | Sign-in starts on **self-hosted** with the server address box showing; bitwarden.com and bitwarden.eu are in the Accessing: menu |
| 0.3.1 | **Type** filter on the popup's Vault screen: Logins, Cards, Identities, Secure notes and SSH keys with counts, a copy menu for each type, fill for cards and identities |
| 0.3.0 | The popup's Vault screen redesigned: large title with Add, full vault, Lock and your account; search with Sync; Autofill suggestions and All items as cards with website icons and copy and more menus; Vault, Generator, Send and Settings tabs |
| 0.2.3 | Sign-in has no label box: a new vault is named after its email (rename it in Vaults) |
| 0.2.2 | A two-step sign-in screen: email first (Remember email, and an Accessing: menu for bitwarden.com, bitwarden.eu or self-hosted), then the master password |
| 0.2.1 | Fill & save: fill a login found by search and save the site to it; Add <site> in the edit form |
| 0.2.0 | The vault tab with everything Warden for Android does with a vault: every item type and template, Markdown notes, Wi-Fi QR codes, Large Type, share links, attachments, archive, trash, folders, offline changes, one-tap password change; Generator, Send, Watchtower, sign-in approvals, import, export, Emergency Kit; PIN and Windows Hello unlock, auto-lock, clipboard clearing, travel mode, breach alerts, automatic backups; Cards & addresses in the popup; Steam Guard codes |
| 0.1.0 | First release: BW Lite restyled with Warden's look and Geist |

## Credits

Built on [BW Lite](https://github.com/yowmamasita/bw-lite) by Ben Adrian Sarmiento (MIT), extended and restyled for
Warden. This folder stays under the MIT licence (see [LICENSE](LICENSE)). Geist by Vercel: SIL Open Font License 1.1
([fonts/OFL.txt](fonts/OFL.txt)). EFF large wordlist: CC BY 3.0 US. [QR Code Generator](https://github.com/kazuhikoarase/qrcode-generator)
by Kazuhiko Arase: MIT. [jsQR](https://github.com/cozmo/jsQR): Apache 2.0 ([vendor/jsqr-LICENSE.txt](vendor/jsqr-LICENSE.txt)).
The Public Suffix List (`vendor/`) is under the Mozilla Public License 2.0. Not affiliated with Bitwarden, Inc.
