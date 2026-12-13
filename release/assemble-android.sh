#!/usr/bin/env bash
# Run in a disposable, detached checkout. AGP 8.11 reads .git/HEAD directly
# beneath Gradle's root project and does not search parent directories.
set -euo pipefail

if [[ -f android/gradlew ]]; then
    test -d .git && test -f .git/HEAD || { echo "Use a full Git checkout" >&2; exit 1; }
    if [[ -e android/.git || -L android/.git ]]; then
        echo "Refusing to overwrite an existing android/.git" >&2
        exit 1
    fi
    if [[ "$(cat .git/HEAD)" != "$(git rev-parse --verify HEAD)" ]]; then
        echo "Use a detached checkout of the exact source SHA" >&2
        exit 1
    fi
    cd android
    ln -s ../.git .git
    trap 'if [[ -L .git && "$(readlink .git)" == ../.git ]]; then unlink .git; fi' EXIT
fi
# Older source revisions have Gradle and Git at the same root.
bash gradlew --no-daemon :app:assembleRelease "$@"
