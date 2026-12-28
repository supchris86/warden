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
  { "type": "submit", "defaultValue": "Save" }
];
