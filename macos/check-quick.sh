#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
app="${VOICE_BUNDLE_DIR:-$PWD/.build/voice}/Voice Dictation.app"
out="$PWD/.build/preview-check"
mkdir -p "$out"
id=$(uuidgen)
echo "$out/$id"
codesign --verify --strict "$app"
swiftc -module-cache-path .build/ModuleCache Tools/KeyboardCheck.swift -o "$out/check-$id"
open -n -W --stdout "$out/$id.log" --stderr "$out/$id.errors" "$app" --args --exercise-ui "$PWD/.build/fixtures" "$out" "$id" quick &
launch=$!
"$out/check-$id" "$out/$id" "$app" --quick | tee "$out/$id-driver.log"
wait "$launch"
cat "$out/$id.log"
grep -qx 'PASS quick' "$out/$id.log"
open -n -W --stdout "$out/$id-restart.log" --stderr "$out/$id-restart.errors" "$app" --args --exercise-ui "$PWD/.build/fixtures" "$out" "$id" quick-restart
cat "$out/$id-restart.log"
grep -qx 'PASS quick restart' "$out/$id-restart.log"
