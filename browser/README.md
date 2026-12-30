# Warden for Brave

Warden's browser extension for Brave (and Chrome, Edge or any Chromium browser). It opens the same Vaultwarden or
Bitwarden vault as the Android app and has the same look: Geist, deep slate with cyan, rounded cards, pill buttons, letter
icons for sites, and light or dark mode following your system.

<p>
  <img src="screenshots/popup-dark.png" width="300" alt="Warden popup in dark mode with logins and 2-step codes">
  <img src="screenshots/popup-light.png" width="300" alt="Warden popup in light mode">
</p>
<p>
  <img src="screenshots/menu.png" width="300" alt="Warden's login menu under a username field">
  <img src="screenshots/save.png" width="300" alt="Warden offering to save a login">
</p>

## What it does

- **Search and fill** your logins. Click a login field and that site's logins show in a menu right under it.
  **Ctrl+Shift+L** (Cmd+Shift+L on a Mac) fills the top one without opening the popup.
- **2-step codes**: logins with a 2-step key show their code; one click copies it. It's also copied when you fill.
- **Passkeys**: create and sign in with passkeys, stored the way Bitwarden stores them, so Warden on Android and
  the official apps can use them too. One button hands a request back to Brave for a phone or security key.
- **Save and update**: after you sign in somewhere, a small bar offers **Review save**; you confirm in Warden's own window.
- **Add and edit logins**, saved on your server, plus **re-prompt** for logins that ask for the master password.
- **More than one vault**: add as many accounts as you like (your own Vaultwarden, bitwarden.com or bitwarden.eu).
  They show as one list, with a coloured dot for each vault.
- **Sync** when you open it (if it's been more than 5 minutes), or straight away with the sync button (Ctrl+S).
- **Lock** clears the keys from memory. **Never lock** keeps them on this computer, like Bitwarden's Never timeout.

Secure notes, cards and identities aren't shown in the extension yet; use the Android app for those.

## Install in Brave

1. Download `warden-<version>-brave.zip` from the latest **Warden for Brave** release and unzip it somewhere permanent.
2. Go to `brave://extensions` and turn on **Developer mode** (top right).
3. Click **Load unpacked** and pick the `warden` folder.
4. Pin Warden from the puzzle-piece menu, click it, and sign in with your server address, email and master password.

Optional: in Brave's Settings → Autofill and passwords → Password Manager, turn off **Offer to save passwords** so Brave
and Warden don't both ask.

## Security

Your master password never leaves the popup. The vault key and the decrypted list live in the browser's memory-only
session storage and are gone when you lock or quit the browser. Cached vault data on disk is encrypted. Nothing is filled
without a click or the shortcut, and the in-page menu only fills on a real click on the visible menu. The extension has
no third-party code: Argon2id, Bitwarden's V2 encryption and the rest are plain JavaScript on the browser's WebCrypto.
See [SECURITY.md](SECURITY.md) and [PRIVACY.md](PRIVACY.md).

The menu and save bar on web pages use Geist too. The background sends the font to the page as data, so the extension's
files stay unreachable from websites and sites can't probe for Warden being installed.

## Development

No build step and no dependencies.

```sh
node test.mjs                                        # offline checks
sh pack.sh && node test.mjs --package                # dist/warden-<version>-brave.zip, and checks it
CHROME=$(which google-chrome) node test-browser.mjs  # the extension in a real Chromium against a fake vault and sites
```

`SHOTS=<dir> PART=app ONLY=screenshots CHROME=… node test-browser.mjs` takes the screenshots above. CI
(`.github/workflows/browser.yml`) runs all of it on every change under `browser/` and attaches the zip to a draft release.

## Credits

Built on [BW Lite](https://github.com/yowmamasita/bw-lite) by Ben Adrian Sarmiento (MIT), restyled for Warden. This folder
stays under the MIT licence (see [LICENSE](LICENSE)). Geist by Vercel: SIL Open Font License 1.1 ([fonts/OFL.txt](fonts/OFL.txt)).
The Public Suffix List (`vendor/`) is under the Mozilla Public License 2.0. Not affiliated with Bitwarden, Inc.
