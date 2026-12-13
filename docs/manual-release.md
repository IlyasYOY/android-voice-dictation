# Manual release preparation

The [protected worker](signed-releases.md) handles Android distribution. The following instructions cover manual verification and separately approved recovery work. Run build commands inside `android/`. Do not replace the active key or reset the version ledger.

## Legacy update identity

The owner subsequently chose a new locally generated release identity, accepting a reinstall boundary. Follow [signing-key.md](signing-key.md) before uninstalling anything. The fingerprint below remains the manual verifier's legacy default for old APK checks; the new CI requires the owner's explicit fingerprint and pins it in its ledger, with no legacy fallback. For a new-key manual candidate, supply `--certificate` with its public SHA-256. Do not treat a new-key build as an update to the legacy installation.

The accepted sideloaded APK uses certificate SHA-256:

```text
66088e33b7734f65bc26a0268c63f47875babe65c1a81558bc6f806e23b85a68
```

This is public certificate metadata, not a private key. Its subject is the legacy Android Debug identity. Keep the existing private keystore outside Git and access-controlled; do not upload it as an artifact or copy it into Actions. The verifier deliberately defaults to this certificate so a silently generated debug/new key cannot pass as an update. Independent builds signed with another key cannot update existing installs.

The legacy certificate preserves current sideload compatibility, but it is not a Play Store production-signing plan. Android's [signing guide](https://developer.android.com/studio/publish/app-signing) distinguishes debug and release signing. Decide a production/store identity and a user-data/update migration separately if those distribution channels are wanted. Do not rotate the current key as incidental publication cleanup.

## Build in a trusted clean checkout

Use a disposable full clone checked out with `git checkout --detach <reviewed-sha>`. The release helper briefly links the Git directory under the Android build root so the Android plugin reads the original HEAD. Run no concurrent Git operations in that directory. Use the wrapper and existing approved SDK/JDK; no license acceptance or package installation is performed by these commands. Python 3 is required for the verifier and its offline unit tests.

```sh
bash scripts/check.sh
(cd .. && bash release/assemble-android.sh)
./gradlew --no-daemon :app:dependencies --configuration releaseRuntimeClasspath
```

Record the dependency report outside Git and inspect license/NOTICE changes against THIRD_PARTY_NOTICES.md. The APK includes MIT, Apache-2.0, MPL-2.0 and attribution text under `assets/licenses/`. Upstream terms still apply; the project's MIT license does not replace them.

Use only the unsigned APK produced from this trusted checkout. Revision metadata is useful for mismatch detection but is not proof that an arbitrary downloaded APK was built from the claimed source. Do not feed PR-supplied/downloaded binaries to a signing session with the maintainer key.

## Sign without exposing the key/password

Use `zipalign` and `apksigner` from the installed pinned Build Tools (35.0.0). Keep all candidates and reports in a private directory outside the checkout. Set `SIGNING_KEYSTORE` and `SIGNING_ALIAS` to the existing identity. Enter passwords privately into the environment variables `VD_SIGN_STORE_PASS` and `VD_SIGN_KEY_PASS`; never put literal passwords in CLI arguments, shell history, PR text or trace logs. Disable shell tracing. These examples assume those variables are already set privately and exported.

```sh
set +x
zipalign -f -p 4 app/build/outputs/apk/release/app-release-unsigned.apk "$PRIVATE_OUTPUT/aligned.apk"
apksigner sign --ks "$SIGNING_KEYSTORE" --ks-key-alias "$SIGNING_ALIAS" \
  --ks-pass env:VD_SIGN_STORE_PASS --key-pass env:VD_SIGN_KEY_PASS \
  --out "$PRIVATE_OUTPUT/voice-dictation.apk" "$PRIVATE_OUTPUT/aligned.apk"
unset VD_SIGN_STORE_PASS VD_SIGN_KEY_PASS
```

No new key is generated. Verify the signer against the trusted fingerprint, package/version, v2/v3 signatures, alignment, required license entries and full source-revision metadata:

```sh
python3 scripts/verify-release.py "$PRIVATE_OUTPUT/voice-dictation.apk" \
  --revision "$(git rev-parse HEAD)" --version-code 42 --version-name 0.19.2 \
  --build-tools "$ANDROID_HOME/build-tools/35.0.0" \
  --report "$PRIVATE_OUTPUT/verification.json"
```

Adjust version arguments deliberately when releasing a newer version. The report destination must not already exist; the verifier never signs, uploads or publishes. Inspect its result and record the APK SHA-256, certificate, version and source commit. The report verifies bytes/declared metadata, not reproducible source provenance.

## Acceptance and publication gates

For a same-key update, install a previous build signed with the selected identity, create synthetic history/settings, then install the higher-versionCode candidate with `adb install -r` without uninstalling between them. This does not test migration from the legacy key to a new one: that boundary requires uninstalling, which deletes local data as described in [signing-key.md](signing-key.md). Verify version, preserved app UID, startup and representative retained synthetic data; UID alone does not establish that every record survived. Check playback/history, explicit transcription/post-processing with a separately consented synthetic provider scenario, and floating behavior on a supported Android 13+ phone. State unrun scenarios explicitly. Do not send personal dictation or paid API requests from automated tests.

Before a public Release, accept all publication PRs, rebuild/verify their final merged source, resolve the audit's unavailable artifacts/logs and owner decisions, review vulnerability reporting and the legacy signing limitation. Publish only the reviewed APK plus verification/checksum and license/notice information, with honest device/provider limitations. Do not include private test data, raw logs, keys, temporary aligned APKs or development fixture APKs. Release/tag creation and public visibility are separate owner-authorized actions, not effects of this document or verifier.
