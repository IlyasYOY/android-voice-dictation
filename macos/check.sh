#!/bin/bash
# Non-interactive checks and a portable debug archive. No microphone or AX grants.
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p .build
out=$(mktemp -d "$PWD/.build/ci.XXXXXX")
unset VOICE_BUNDLE_DIR
bash build-local.sh "${1:-}" "$out"
bash check-geometry.sh
bash check-recovery.sh
bash check-limit.sh

name="Voice Dictation.app"
zip="$out/Voice-Dictation-macOS-arm64.zip"
ditto -c -k --keepParent "$out/$name" "$zip"
ditto -x -k "$zip" "$out/unpacked"
app="$out/unpacked/$name"
codesign --verify --deep --strict "$app"
plutil -lint "$app/Contents/Info.plist"
test -s "$app/Contents/Resources/AppIcon.icns"
test -s "$app/Contents/Resources/Licenses/FluidAudio-LICENSE"
test -d "$app/Contents/Resources/FluidAudio_FluidAudio.bundle"
lipo "$app/Contents/MacOS/VoiceDictation" -verify_arch arm64
"$app/Contents/MacOS/VoiceDictation" --self-test
mv "$zip" .build/
shasum -a 256 .build/Voice-Dictation-macOS-arm64.zip
