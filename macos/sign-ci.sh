#!/bin/bash
# This controller runs only on a fresh macOS signer, not on a contributor's branch.
set -euo pipefail
umask 077
[[ $# -eq 2 ]] || { echo "Usage: bash macos/sign-ci.sh BUILD_ZIP OUT_ZIP" >&2; exit 2; }
: "${RUNNER_TEMP:?}" "${MACOS_SIGNING_P12:?}" "${MACOS_SIGNING_P12_PASSWORD:?}" "${MACOS_SIGNING_LEAF_SHA1:?}"
archive="$1"
output="$2"
[[ "$MACOS_SIGNING_LEAF_SHA1" =~ ^[[:xdigit:]]{40}$ ]] || { echo "Invalid signer fingerprint" >&2; exit 2; }
identity=$(printf '%s' "$MACOS_SIGNING_LEAF_SHA1" | tr '[:lower:]' '[:upper:]')
script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
tmp=$(mktemp -d "$RUNNER_TEMP/voice-macos-sign.XXXXXX")
keychain="$tmp/signer.keychain-db"
cleanup() {
  /usr/bin/security delete-keychain "$keychain" >/dev/null 2>&1 || true
  /bin/rm -rf -- "$tmp"
}
trap cleanup EXIT
python3 "$script_dir/unpack-signing-artifact.py" "$archive" "$tmp/unpacked"
app="$tmp/unpacked/Voice Dictation.app"
bundle='io.github.ilyasyoy.voicedictation.mac'
test "$(/usr/libexec/PlistBuddy -c 'Print CFBundleIdentifier' "$app/Contents/Info.plist")" = "$bundle"
/usr/bin/codesign --verify --strict "$app"
/usr/bin/lipo "$app/Contents/MacOS/VoiceDictation" -verify_arch arm64
# Nothing from the artifact is executed or sourced. Keep the keychain local to
# this runner and leave the system/user trust and keychain search lists unchanged.
printf '%s' "$MACOS_SIGNING_P12" | /usr/bin/base64 -D > "$tmp/identity.p12"
unset MACOS_SIGNING_P12
kp=$(/usr/bin/openssl rand -hex 32)
/usr/bin/security create-keychain -p "$kp" "$keychain"
/usr/bin/security unlock-keychain -p "$kp" "$keychain"
/usr/bin/security import "$tmp/identity.p12" -f pkcs12 -k "$keychain" -P "$MACOS_SIGNING_P12_PASSWORD" -T /usr/bin/codesign >/dev/null
unset MACOS_SIGNING_P12_PASSWORD
/bin/rm -f "$tmp/identity.p12"
/usr/bin/security set-key-partition-list -S apple-tool:,apple: -s -k "$kp" "$keychain" >/dev/null
unset kp
requirement="identifier = \"$bundle\" and certificate leaf = H\"$identity\""
/usr/bin/codesign --force --sign "$identity" --keychain "$keychain" --timestamp=none -r "=designated => $requirement" "$app"
/usr/bin/codesign --verify --strict -R "=$requirement" "$app"
/usr/bin/ditto -c -k --norsrc --keepParent "$app" "$output"
