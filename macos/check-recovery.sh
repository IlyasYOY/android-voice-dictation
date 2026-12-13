#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p .build/preview-check
out=$(mktemp -d "$PWD/.build/preview-check/recovery.XXXXXX")
echo "$out"
swiftc -parse-as-library -module-cache-path .build/ModuleCache Sources/VoiceDictation/{History,AudioRecovery,Spectrum,CurrentMotion}.swift Tools/RecoveryCheck.swift -o "$out/check"
for phase in interrupt finish; do
    code=0
    "$out/check" "$phase" "$out/$phase" || code=$?
    test "$code" -eq 71
    if [[ "$phase" == interrupt ]]; then
        pcm=$(find "$out/$phase" -name '*.pcm' -print)
        test -s "$pcm"
        test "$(stat -f %Lp "$pcm")" = 600
        # Simulate one torn sample and a second crash during a previous repair.
        printf x >> "$pcm"
        printf partial > "$out/$phase/$(basename "$pcm" .pcm).repair.m4a"
    else
        test -z "$(find "$out/$phase" -name '*.pcm' -print)"
    fi
    "$out/check" recover "$out/$phase" | tee "$out/$phase.log"
done
