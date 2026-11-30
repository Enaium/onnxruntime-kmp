# onnxruntime-kmp

Kotlin Multiplatform bindings for [ONNX Runtime](https://onnxruntime.ai/) (CPU only):
one common Kotlin API over the official ONNX Runtime distributions, with no
source builds — every target consumes a prebuilt runtime.

| Target | Runtime | Integration |
| --- | --- | --- |
| JVM | [`com.microsoft.onnxruntime:onnxruntime`](https://central.sonatype.com/artifact/com.microsoft.onnxruntime/onnxruntime) | Maven, pulled in transitively |
| Android | [`com.microsoft.onnxruntime:onnxruntime-android`](https://central.sonatype.com/artifact/com.microsoft.onnxruntime/onnxruntime-android) | Maven AAR, pulled in transitively |
| JS (browser / node) | [`onnxruntime-web`](https://www.npmjs.com/package/onnxruntime-web) (wasm execution provider) | npm, pulled in transitively |
| Wasm (`wasmJs`) | [`onnxruntime-web`](https://www.npmjs.com/package/onnxruntime-web) (wasm execution provider) | npm, pulled in transitively |
| macOS arm64 / x64 | prebuilt `libonnxruntime` 1.31.0, **statically embedded in the klib** | dependency only |
| Linux x64 / arm64 | prebuilt `libonnxruntime` 1.31.0, **statically embedded in the klib** | dependency only |
| Windows x64 | prebuilt `onnxruntime.dll` 1.31.0 (shared; see [Windows](#windows-x64)) | dependency + runtime DLL |

Current version: `1.0.5-fixed.1.31.0` — the suffix tracks the bundled ONNX
Runtime version. The js/wasm backends use `onnxruntime-web` 1.31.1 (the newest
stable 1.31 npm release; npm has no 1.31.0).

The Kotlin/Native packages come from the
[csukuangfj/onnxruntime-libs](https://github.com/csukuangfj/onnxruntime-libs)
releases: the official Microsoft releases stopped shipping Intel-mac
(`osx-x86_64`) packages after 1.23.2, so macOS x64 would otherwise be stuck on an
old runtime.

## How it works

- **JVM / Android** — wraps the official Java `ai.onnxruntime` API; the Maven
  packages bundle the per-platform native library and load it automatically.
- **JS / Wasm** — wraps `onnxruntime-web`. Its API is promise-based, so
  `createSession` and `Session.run` are `suspend` functions.
- **Kotlin/Native** — cinterop consumes the C API header and **embeds the
  prebuilt static archive into the klib** (`staticLibraries`), so consumers link
  nothing themselves and ship no runtime. On Linux the klib also embeds a modern
  libstdc++ plus a few glibc compatibility shims, because Kotlin/Native's sysroot
  predates the C++17 filesystem ABI used by the prebuilt objects.

`createSession` and `Session.run` are `suspend` on every target. On JVM, Android
and Kotlin/Native they complete synchronously inside the suspend call; on
Kotlin/JS and Kotlin/Wasm they really suspend.

## Installation

Published to Maven Central since `1.0.0`.

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

// module build.gradle.kts
kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation("cn.enaium.onnxruntime:onnxruntime-kmp:1.0.5-fixed.1.31.0")
        }
    }
}
```

The Gradle metadata resolves the matching variant per target. Maven
(JVM/Android), npm (js/wasmJs) and the Kotlin/Native static runtime are all
pulled in transitively; no extra setup is required.

### JVM only

```kotlin
// module build.gradle.kts
dependencies {
    implementation("cn.enaium.onnxruntime:onnxruntime-kmp-jvm:1.0.5-fixed.1.31.0")
}
```

### Android

```kotlin
// module build.gradle.kts
dependencies {
    implementation("cn.enaium.onnxruntime:onnxruntime-kmp-android:1.0.5-fixed.1.31.0")
}
```

The `.so` files live in the official `onnxruntime-android` AAR and are loaded via
`System.loadLibrary`.

### JS / Wasm

Nothing beyond the dependency above: the `onnxruntime-web` npm package travels
with the Gradle module metadata. Both browser and node environments work (the
example tests run under node).

### Windows x64

The Windows static archive is built with MSVC and cannot be linked by the mingw
toolchain, so the Windows klib links the shared `onnxruntime.dll` instead. Ship
that DLL next to the executable; it is available in
`cn.enaium.onnxruntime:onnxruntime-lib-mingwx64:1.0.5-fixed.1.31.0`.
macOS and Linux need no such step.

## Usage

```kotlin
import cn.enaium.onnxruntime.*

suspend fun classify(modelPath: String, pixels: FloatArray): Int {
    val env = createEnv()
    try {
        val session = createSession(env, modelPath)
        try {
            val input = pixels.toTensor(longArrayOf(1, 1, 28, 28))
            val result = session.run("Input3" to input)
            val logits = result.getValue("Plus214_Output_0") as FloatTensor
            return logits.argMax()
        } finally {
            session.close()
        }
    } finally {
        env.close()
    }
}
```

Outside coroutine code, wrap the call: `runBlocking { classify(path, pixels) }`.

### API overview

- `createEnv(logLevel, logId): Env` — environment; owns sessions, exposes
  `version`. On JVM it wraps the process-global `OrtEnvironment` (closing is a
  no-op); on native it owns a real `OrtEnv*`.
- `createSessionOptions(): SessionOptions` — intra/inter-op threads, graph
  optimization level, session log level, config entries.
- `createRunOptions(): RunOptions` — per-run termination control.
- `createSession(env, modelPath | modelBytes, options?): Session` — suspend; loads
  an `.onnx`/`.ort` model from a file or from memory.
- `Session.inputNames` / `outputNames`; `Session.run(inputs, outputs?, runOptions?)`
  — suspend; returns `Map<String, Tensor>`.
- Tensors: `FloatTensor`, `DoubleTensor`, `LongTensor`, `IntTensor`, `StringTensor`
  with `shape`, `size`, `data`; convert with `FloatArray.toTensor(shape)` etc.
- Errors: `OnnxRuntimeException(code, message)`.

### Tensor conveniences

- Operators `+`, `-`, `*`, `/` (tensor or scalar), `unaryMinus`; `get`/`set` with
  multi-dimensional indices; `iterator()`.
- `FloatTensor.dot(other)` (2-D matrix multiply), `normalizeInPlace()`, `argMax()`.
- `Session.run(inputName, tensor)` and `Session.run(vararg inputs: Pair<String, Tensor>)`.

## Examples

- `examples/example` — MNIST inference (`model/mnist-8.onnx`, committed) on JVM,
  Kotlin/Native, Kotlin/JS and Kotlin/Wasm; also hosts the per-platform tests.
- `examples/example-android` — Android app + instrumented test using the
  `onnxruntime-android` AAR.

## Building from this repository

Requirements: JDK 21, Gradle 9.7 (wrapper), Xcode for the Apple targets and
the Android SDK for the Android modules. On the first build the prebuilt
packages are downloaded and extracted into `native/` (git-ignored); the Linux
targets additionally fetch the pinned Debian GCC runtime archives that are
embedded into their klibs.

```bash
./gradlew build                        # all host buildable targets + tests
./gradlew :example:run                 # JVM MNIST example
./gradlew :example:runMacosArm64       # native MNIST example (per host target)
./gradlew :example:macosArm64Test      # per-platform tests (jvmTest, linuxX64Test, ...)
./gradlew :example:jsNodeTest          # Kotlin/JS example tests (node)
./gradlew :example:wasmJsNodeTest      # Kotlin/Wasm example tests (node)
./gradlew :example-android:assembleDebug
./gradlew publishToMavenLocal          # publish the library locally
```

## Repository layout

- `onnxruntime-kmp` — the multiplatform library: common API, JVM/Android Java API
  wrappers, Kotlin/Native cinterop (with the embedded static runtime) and the
  js/wasm `onnxruntime-web` backends. `src/nativeInterop/linux` holds the glibc
  compatibility shims used by the Linux klibs.
- `lib/onnxruntime-lib-mingwx64` — the runtime artifact for Windows consumers.
- `examples/…` — the example projects listed above.
- `.github/workflows/test.yml` / `publish.yml` — CI (test workflow) and Maven
  Central publishing (manual dispatch).

## Notes

- CPU execution provider only; GPU/CUDA packages are deliberately not included.
- The Kotlin/Native klibs are large (roughly 21–26 MB per target) because they
  carry the static runtime; consumers' executables grow by a similar amount.
- Linux executables require glibc ≥ 2.24, the baseline of the prebuilt static
  ONNX Runtime.
- The js/wasm backends only configure the global `ort.env` (closing the env is a
  no-op), and `RunOptions.setTerminate` affects only runs started afterwards —
  `onnxruntime-web` cannot interrupt an in-flight inference through its options.

## License

MIT, see [LICENSE](LICENSE).
