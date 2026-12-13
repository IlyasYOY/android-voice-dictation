#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
app="${VOICE_BUNDLE_DIR:-$PWD/.build/voice}/Voice Dictation.app"
mkdir -p .build/preview-check
out=$(mktemp -d "$PWD/.build/preview-check/keyboard.XXXXXX")
id=$(uuidgen)
echo "$out/$id"
codesign --verify --strict "$app"
swiftc -module-cache-path .build/ModuleCache Tools/KeyboardCheck.swift -o "$out/check"
open -n --stdout "$out/app.log" --stderr "$out/errors" "$app" --args --exercise-ui "$PWD/.build/fixtures" "$out" "$id" desktop
"$out/check" "$out/$id" "$app" "$@" | tee "$out/result"
