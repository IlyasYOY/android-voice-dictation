# Screenshot provenance

The macOS capture `macos-history.png` is the English history view from the native UI check on 2026-12-13. It uses an isolated profile, synthetic recordings and simulated editing responses. It shows the development build without Accessibility access.

## Android

These are inspected real application pixels, not generated mockups. No personal dictation or credential is pictured.

- `dictation-light.png`: accepted signed 0.19.2 (42), source `0c5fc220e09d94df02a4a897bf4503571f146c51`, captured on cloud Android API 28 on 2026-11-07. Main at publication preparation has the same application source tree.
- `history-light.png`, `history-dark.png`: current 0.19.2 code, `TextProcessingRuntimeTest.latestLinkedMessageHasNoOverflowAndCopiesOnlyTheSelectedVersion`, recaptured 2026-11-10 on API 28. The meeting text and audio placeholders are synthetic fixture data.
- `text-models.png`: `TextProcessingRuntimeTest.dropdownRefreshAndExplicitSaveKeepTheChoiceAcrossErrorsMissingModelsAndRecreation`, recaptured 2026-11-10 on API 28. Predefined/test model-list responses; no provider request. The test notice is intentionally visible.

Both selected runtime tests passed in this preparation. API 28 does not establish API 33+ accessibility transport behavior. Dates, times and data in captures are demonstration/test state. Old historical streaming/prototype screenshots are not used as current product screenshots.
