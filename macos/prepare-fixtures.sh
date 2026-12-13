#!/bin/bash
# Input is a local checkout of https://github.com/rhasspy/piper-samples.
set -euo pipefail
samples="$(cd "${1:?pass the piper-samples directory}" && pwd)/samples"
cd "$(dirname "$0")"
dir="$PWD/.build/fixtures"
mkdir -p "$dir"
for voice in en/en_US/lessac ru/ru_RU/irina; do
    mkdir -p "$dir/source/samples/$voice/medium"
    if [[ ! "$samples/$voice/medium/sample.txt" -ef "$dir/source/samples/$voice/medium/sample.txt" ]]; then
        cp "$samples/$voice/medium/sample.txt" "$dir/source/samples/$voice/medium/"
    fi
    ffmpeg -n -loglevel error -i "$samples/$voice/medium/speaker_0.mp3" \
        -ar 16000 -ac 1 -b:a 64k "$dir/${voice%%/*}.m4a"
done
word="$(mktemp -d "$dir/word.XXXXXX")/word.aiff"
say -v Milena -o "$word" "молоко"
ffmpeg -n -loglevel error -i "$word" -af 'adelay=400:all=1,apad=pad_dur=0.6' \
    -ar 16000 -ac 1 -b:a 64k "$dir/word.m4a"
