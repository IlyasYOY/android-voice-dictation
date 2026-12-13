#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
app="$PWD/.build/voice/Voice Dictation.app"
out="$PWD/.build/preview-check"
id=$(uuidgen)
mkdir -p "$out"
echo "$out/$id"
codesign --verify --strict "$app"
open -n -W --stdout "$out/$id.log" --stderr "$out/$id.errors" "$app" --args --exercise-ui "$PWD/.build/fixtures" "$out" "$id" motion
cat "$out/$id.log"
grep -q 'PASS motion' "$out/$id.log"
ffmpeg -loglevel error -framerate 20 -i "$out/$id/mark-%03d.png" -itsoffset 0.8 -i "$PWD/.build/fixtures/en.m4a" \
    -filter_complex "[0:v]format=rgba,split=2[a][b];[a]drawbox=x=0:y=0:w=iw:h=ih:color=0x211D2B:t=fill:replace=1[base];[base][b]overlay=0:0:format=rgb,format=yuv420p" \
    -c:v libx264 -crf 15 -c:a aac -movflags +faststart "$out/$id/Soft-Current.mp4"
ffprobe -v error -show_entries stream=codec_type,width,height,duration,nb_frames "$out/$id/Soft-Current.mp4"
