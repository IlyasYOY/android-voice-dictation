#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
app="${VOICE_BUNDLE_DIR:-$PWD/.build/voice}/Voice Dictation.app"
phase=desktop
if [[ "${1:-}" == --toggle ]]; then phase=desktop-toggle; fi
out="$PWD/.build/preview-check"
id=$(uuidgen)
mkdir -p "$out"
echo "$out/$id"
swiftc -module-cache-path "$PWD/.build/ModuleCache" Tools/DesktopCheck.swift -o "$out/check-desktop"
codesign --verify --strict "$app"
open -n --stdout "$out/$id.log" --stderr "$out/$id.errors" "$app" --args --exercise-ui "$PWD/.build/fixtures" "$out" "$id" "$phase"
"$out/check-desktop" "$out/$id" "$app" "$phase"
sleep 1
cat "$out/$id.log"
grep -q 'PASS Dock reopen' "$out/$id.log"
