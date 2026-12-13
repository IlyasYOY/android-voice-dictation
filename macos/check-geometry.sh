#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
out="$PWD/.build/geometry"
mkdir -p "$out"
audio="../android/app/src/main/java/io/github/ilyasyoy/voicedictation/audio"
if command -v kotlinc >/dev/null; then
    kotlinc "$audio"/{CurrentGeometry,VoiceLevels}.kt Tools/GeometryReference.kt -include-runtime -d "$out/check.jar"
    java -jar "$out/check.jar" > "$out/reference"
else
    lib=("$HOME"/.gradle/wrapper/dists/gradle-8.13-bin/*/gradle-8.13/lib)
    java -cp "$lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-reflect -no-stdlib \
        -classpath "$lib/kotlin-stdlib-2.0.21.jar" -d "$out/check.jar" \
        "$audio"/{CurrentGeometry,VoiceLevels}.kt Tools/GeometryReference.kt
    java -cp "$lib/*:$out/check.jar" io.github.ilyasyoy.voicedictation.audio.GeometryReferenceKt > "$out/reference"
fi
swiftc -parse-as-library -module-cache-path "$out/cache" Sources/VoiceDictation/{CurrentMotion,AudioRecovery,Spectrum}.swift Tools/GeometryCheck.swift -o "$out/check"
"$out/check" < "$out/reference"
