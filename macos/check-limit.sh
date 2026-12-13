#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p .build/preview-check
out=$(mktemp -d "$PWD/.build/preview-check/limit.XXXXXX")
echo "$out"
swiftc -O -parse-as-library -module-cache-path .build/ModuleCache \
    Sources/VoiceDictation/{History,AudioRecovery,Spectrum,CurrentMotion}.swift \
    Tools/LimitCheck.swift -o "$out/check"
"$out/check" "$out/recordings" | tee "$out/result"
