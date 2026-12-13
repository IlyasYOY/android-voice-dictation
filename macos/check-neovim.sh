#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
app="$PWD/.build/voice/Voice Dictation.app"
binary="$app/Contents/MacOS/VoiceDictation"
mkdir -p .build/preview-check
test_dir=$(mktemp -d "$PWD/.build/preview-check/neovim.XXXXXX")
echo "$test_dir"
export NVIM_LOG_FILE="$test_dir/nvim.log"
codesign --verify --strict "$app"
nvim=$(command -v nvim)
"$binary" --transcribe-fixture "$PWD/.build/fixtures/word.m4a" > "$test_dir/word" 2> "$test_dir/local.log"
grep -Fxq 'Молоко.' "$test_dir/word"
args=(-u NONE -i NONE -n --noplugin -c "luafile Tools/NeovimCheck.lua")
if [[ "${1:-}" == "--rex" ]]; then
    rex="/Applications/Rex.app/Contents/Helpers/Rex Server.rex/Contents/MacOS/rex"
    "$rex" session new "Voice Dictation · $(basename "$test_dir")" --cwd "$PWD" --shell=none \
        --env "VD_TEST_DIR=$test_dir" --env VD_REX_TEST=1 --env NVIM_LOG_FILE -- "$nvim" "${args[@]}"
    for ((n=0; n<100; n++)); do
        if [[ -s "$test_dir/result" ]]; then break; fi
        sleep 0.1
    done
else
    VD_TEST_DIR="$test_dir" "$nvim" --headless "${args[@]}" || { cat "$test_dir/result"; exit 1; }
fi
cat "$test_dir/result"
grep -q '^PASS ' "$test_dir/result"
