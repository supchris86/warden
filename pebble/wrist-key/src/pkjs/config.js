module.exports = [
  { "type": "heading", "defaultValue": "Wrist Key" },
  { "type": "text", "defaultValue": "Unlock and lock Bitwarden on your PC through Home Assistant. Setup steps: github.com/supchris86/warden/tree/main/pebble/wrist-key" },
  {
    "type": "section",
    "items": [
      { "type": "heading", "defaultValue": "Home Assistant" },
      { "type": "input", "messageKey": "HA_URL", "label": "Address", "description": "Your Tailscale address, e.g. https://homeassistant.tail1234.ts.net",
        "attributes": { "placeholder": "https://homeassistant.tailXXXX.ts.net", "type": "url", "autocapitalize": "off", "autocorrect": "off" } },
      { "type": "input", "messageKey": "WEBHOOK", "label": "Webhook ID", "description": "The wrist_key_webhook value from your secrets.yaml. Anyone with it (and your code) can unlock Bitwarden while your PC is unlocked; change it in secrets.yaml to revoke.",
        "attributes": { "type": "password", "autocapitalize": "off", "autocorrect": "off" } }
    ]
  },
  {
    "type": "section",
    "items": [
      { "type": "heading", "defaultValue": "Unlock code" },
      { "type": "select", "messageKey": "CODE_LEN", "label": "Digits", "defaultValue": "4",
        "description": "Must match the length of wrist_key_code in secrets.yaml. The code itself is never stored on the watch or the phone: you key it in each time.",
        "options": [ { "label": "No code", "value": "0" }, { "label": "4 digits", "value": "4" }, { "label": "6 digits", "value": "6" } ] }
    ]
  },
  {
    "type": "section",
    "items": [
      { "type": "heading", "defaultValue": "Sign-in code" },
      { "type": "text", "defaultValue": "Your watch can show Vaultwarden's two-step code, like an authenticator app. In the Vaultwarden web vault, go to Settings, Security, Two-step login, Authenticator app, and copy the key (the letters under the QR code) here. To approve sign-ins with a tap instead, turn on Sign-in approvals in the Warden app: the requests appear on your Pebble with Approve and Deny." },
      { "type": "input", "messageKey": "TOTP_TEXT", "label": "Two-step key", "description": "Saved on your watch, so codes work even when your phone is away. Leave empty to keep the one already there. Anyone holding your unlocked watch can read codes; your master password is still needed to sign in.",
        "attributes": { "type": "password", "autocapitalize": "characters", "autocorrect": "off" } },
      { "type": "toggle", "messageKey": "TOTP_REMOVE", "label": "Remove the key from my watch", "defaultValue": false }
    ]
  },
  { "type": "submit", "defaultValue": "Save" }
];
