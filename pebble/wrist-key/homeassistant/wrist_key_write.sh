#!/bin/sh
# Wrist Key: writes Home Assistant's answer for the watch. $1 = webhook id, $2 = the answer as base64 JSON.
# Copy to /config/wrist_key_write.sh and run: chmod +x /config/wrist_key_write.sh
case "$1" in *[!A-Za-z0-9_-]*|"") exit 1;; esac
mkdir -p /config/www/wrist-key
printf '%s' "$2" | base64 -d > "/config/www/wrist-key/$1.json.tmp" && mv "/config/www/wrist-key/$1.json.tmp" "/config/www/wrist-key/$1.json"
