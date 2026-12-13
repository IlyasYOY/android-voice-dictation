#!/bin/bash
# Recreate the optional ASR-only manifest from an exact, local upstream commit.
set -euo pipefail
cd "$(dirname "$0")"
source_dir="${1:-.build/upstream/FluidAudio}"
revision=a6b826ce9a09028fc685a4b32a8927ec920c3188
# CI and a fresh checkout need no SwiftPM cache or preinstalled model.
if [[ ! -d "$source_dir" && -z "${1:-}" ]]; then
    git clone --depth 1 --branch v0.17.3 --single-branch \
        https://github.com/FluidInference/FluidAudio.git "$source_dir"
fi
git -C "$source_dir" cat-file -e "$revision^{commit}"
mkdir -p .build
local_dir="$(mktemp -d "$PWD/.build/local-fluid.XXXXXX")/FluidAudio"
mkdir "$local_dir"
git -C "$source_dir" archive "$revision" | tar -xf - -C "$local_dir"
patch -s -d "$local_dir" -p0 < asr-only.patch
export VOICE_LOCAL_FLUIDAUDIO="$local_dir"
exec bash build.sh "${2:-$PWD/.build/voice}"
