#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p .build/preview-check
out=$(mktemp -d "$PWD/.build/preview-check/edit.XXXXXX")
echo "$out"
codesign --verify --strict ".build/voice/Voice Dictation.app"
swiftc -parse-as-library -module-cache-path .build/ModuleCache \
    Sources/VoiceDictation/{History,AudioRecovery}.swift Tools/InterruptionCheck.swift -o "$out/check"
"$out/check" | tee "$out/result"
