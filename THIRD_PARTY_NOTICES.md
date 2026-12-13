# Third party notices

The project's MIT license does not relicense third-party components. Keep their notices and terms when redistributing source or APKs. This inventory describes the 0.19.2 release runtime; test/build tools have their own licenses and are not all shipped in the app.

| Runtime family | License / upstream |
| --- | --- |
| AndroidX, Jetpack Compose, Material 3 | Apache-2.0; [AndroidX source](https://android.googlesource.com/platform/frameworks/support/) |
| Kotlin standard library, kotlinx.coroutines and runtime annotation dependencies | Apache-2.0; [Kotlin](https://github.com/JetBrains/kotlin), [coroutines](https://github.com/Kotlin/kotlinx.coroutines), [annotations](https://github.com/JetBrains/java-annotations) |
| OkHttp 4.12.0 and Okio | Apache-2.0; [OkHttp](https://github.com/square/okhttp/tree/parent-4.12.0), [Okio](https://github.com/square/okio) |
| OkHttp bundled Public Suffix List data | MPL-2.0, as stated by the upstream `okhttp3/internal/publicsuffix/NOTICE`; [list source](https://publicsuffix.org/list/), [license](https://mozilla.org/MPL/2.0/) |

Unmodified license texts are in `LICENSES/`. The APK also carries the project license, Apache-2.0, MPL-2.0 and attribution information in `assets/licenses/`; the upstream OkHttp public-suffix NOTICE remains in the dependency resources. Corresponding upstream source is available at the links above. No project modification to the bundled Public Suffix List is introduced by this change.

Before each release, inspect the resolved `releaseRuntimeClasspath` and relevant upstream POM/source notices for added/changed dependencies. Record the resolved dependency report with release verification evidence. This file is not an exhaustive license certification of arbitrary future dependency graphs, development tools or modified builds.


## Optional on-device speech recognition

- [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx/tree/v2.0.3), Apache-2.0, provides the native runtime and uses [ONNX Runtime](https://github.com/microsoft/onnxruntime), MIT.
- [Parakeet Ultra](https://huggingface.co/moondream/parakeet-ultra), by Moondream, adapted from [NVIDIA Parakeet TDT 0.6B v3](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3), CC BY 4.0. The [pinned Android download](https://huggingface.co/Alexqwqw/parakeet-ultra-sherpa-onnx-int8/tree/3e585661a664da28ff5d9293c5baaca22f930b8e) is an ONNX INT8 conversion by Alexqwqw under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Model weights are downloaded separately and are not bundled in the APK.

## macOS

The Apple Silicon build uses [FluidAudio 0.17.3](https://github.com/FluidInference/FluidAudio/tree/a6b826ce9a09028fc685a4b32a8927ec920c3188) under Apache-2.0. The ASR build patches its package manifest to omit the optional NeMo text processing binary. The library source is unchanged. The packaged app carries the project license, FluidAudio license and upstream third-party notices under Contents/Resources/Licenses. Upstream notices also cover optional components.

The Core ML versions of Parakeet Ultra and the optional Parakeet CTC vocabulary model download separately through FluidAudio. No model weights or test recordings ship in the ZIP. See the [FluidAudio model catalogue](https://github.com/FluidInference/FluidAudio/tree/v0.17.3) and each model card for applicable terms.
