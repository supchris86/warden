#!/bin/sh
# Builds dist/warden-<version>-brave.zip: unzip it and use Load unpacked at brave://extensions (Developer mode on).
# dist/warden stays unpacked, for test-browser.mjs and for loading straight from here.
set -eu
cd "$(dirname "$0")"
v=$(sed -n 's/.*"version": "\(.*\)".*/\1/p' manifest.json)
rm -rf dist && mkdir -p dist/warden
cp -R manifest.json popup.html popup.css popup.js theme.js bw.js argon2.js cose.js background.js background-extra.js bridge.js page.js inpage.js autofill.js coord.js \
  app.html app.css app.js app-tools.js ui.js art.js vault.js tools.js unlock.js data.js backup.js formfill.js prefs.js rules.js offscreen.html offscreen.js icons fonts data vendor LICENSE dist/warden/
rm dist/warden/vendor/psl.sh dist/warden/vendor/public_suffix_list.dat # psl.sh builds public_suffix_list.js from the .dat; only the .js is loaded
(cd dist && zip -qrX "warden-$v-brave.zip" warden)
ls -l dist
