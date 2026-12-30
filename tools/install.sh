#!/usr/bin/env bash
# Installs holdshort.apk on the phone connected by USB and fills in the keys from .env.
# --fresh removes the app first, with all its flights and settings.
set -euo pipefail
cd "$(dirname "$0")/.."
env="${ENV_FILE:-.env}"
export PATH="$PATH:$HOME/Android/Sdk/platform-tools"
# Checked before anything is removed: a fresh install without keys would leave the app empty.
grep -qE '^[A-Z_]+ *= *[^ ]' "$env" || { echo "No keys in $env yet. Fill it in first."; exit 1; }
adb get-state >/dev/null
[ "${1:-}" != --fresh ] || adb uninstall dev.fabi.holdshort || true
adb install -r holdshort.apk
adb shell content write --uri content://dev.fabi.holdshort.keys/env < "$env"
echo "Installed, keys sent."
