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
| macOS arm64 / x64 | prebuilt `libonnxruntime` 1.31.0 | cinterop + dynamic library |
| Linux x64 / arm64 | prebuilt `libonnxruntime` 1.31.0 (glibc 2.17 build) | cinterop + dynamic library |
| Windows x64 | prebuilt `onnxruntime.dll` 1.31.0 | cinterop + dynamic library |

Current version: `1.0.4-fixed.1.31.0` — the suffix tracks the bundled ONNX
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
- **Kotlin/Native** — cinterop over the C API header shipped in the prebuilt
  package. The klib embeds the link configuration (`-L`, `-lonnxruntime`, and an
  `@loader_path` / `$ORIGIN` rpath); the runtime itself ships separately (see
  [Kotlin/Native](#kotlin-native-extra-step)).

`createSession` and `Session.run` are `suspend` on every target. On JVM, Android
and Kotlin/Native they complete synchronously inside the suspend call; on
Kotlin/JS and Kotlin/Wasm they really suspend.

## Installation

Published to Maven Central since `1.0.0`.

### Multiplatform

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
            implementation("cn.enaium.onnxruntime:onnxruntime-kmp:1.0.4-fixed.1.31.0")
        }
    }
}
```

The Gradle metadata resolves the matching variant per target, including the
transitive Maven (JVM/Android) and npm (js/wasmJs) runtime dependencies. No
extra setup is needed for those targets.

### JVM only

```kotlin
// module build.gradle.kts
dependencies {
    implementation("cn.enaium.onnxruntime:onnxruntime-kmp-jvm:1.0.4-fixed.1.31.0")
}
```

### Android

```kotlin
// module build.gradle.kts
dependencies {
    implementation("cn.enaium.onnxruntime:onnxruntime-kmp-android:1.0.4-fixed.1.31.0")
}
```

The `.so` files live in the official `onnxruntime-android` AAR and are loaded via
`System.loadLibrary`.

### JS / Wasm

Nothing beyond the dependency above: the `onnxruntime-web` npm package travels
with the Gradle module metadata. Both browser and node environments work (the
example tests run under node).

### Kotlin/Native (extra step)

A klib cannot embed a shared library, and the build-machine path baked into the
published klib does not exist on consumer machines. Kotlin/Native consumers
therefore provide the linker search path and ship the library themselves:

1. Obtain the runtime for the target from the published artifact (the jar contains
   the shared library) or from the matching `csukuangfj/onnxruntime-libs` release.
2. Point the linker at it and ship it next to the final binary — the embedded
   `@loader_path` (macOS) / `$ORIGIN` (Linux) rpath finds it there.

```kotlin
// e.g. for linuxX64
val libDir = layout.projectDirectory.dir("onnxruntime-lib") // directory holding libonnxruntime.so

kotlin {
    targets.withType<org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget>().configureEach {
        binaries.all {
            linkerOpts("-L${libDir.asFile.absolutePath}", "-lonnxruntime")
        }
    }
}
```

| Platform | Artifact to resolve | Runtime file to ship |
| --- | --- | --- |
| macOS arm64 | `cn.enaium.onnxruntime:onnxruntime-lib-macosarm64:1.0.4-fixed.1.31.0` | `libonnxruntime.dylib` |
| macOS x64 | `cn.enaium.onnxruntime:onnxruntime-lib-macosx64:1.0.4-fixed.1.31.0` | `libonnxruntime.dylib` |
| Linux x64 | `cn.enaium.onnxruntime:onnxruntime-lib-linuxx64:1.0.4-fixed.1.31.0` | `libonnxruntime.so` |
| Linux arm64 | `cn.enaium.onnxruntime:onnxruntime-lib-linuxarm64:1.0.4-fixed.1.31.0` | `libonnxruntime.so` |
| Windows x64 | `cn.enaium.onnxruntime:onnxruntime-lib-mingwx64:1.0.4-fixed.1.31.0` | `onnxruntime.dll` |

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

Outside coroutine code, wrap the call: `runBlocking { classify(path, pixels) }`
(JVM/Android/Native).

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
the Android SDK for the Android modules. The Kotlin/Native prebuilt packages are
downloaded and extracted into `native/` (git-ignored) automatically on the first
build.

```bash
./gradlew build                        # all host buildable targets + tests
./gradlew :example:run                 # JVM MNIST example
./gradlew :example:runMacosArm64       # native MNIST example (per host target)
./gradlew :example:macosArm64Test      # per-platform tests (jvmTest, linuxX64Test, ...)
./gradlew :example:jsNodeTest          # Kotlin/JS example tests (node)
./gradlew :example:wasmJsNodeTest      # Kotlin/Wasm example tests (node)
./gradlew :example-android:assembleDebug
./gradlew publishToMavenLocal          # publish the library and runtime artifacts locally
```

## Repository layout

- `onnxruntime-kmp` — the multiplatform library: common API, JVM/Android Java API
  wrappers, Kotlin/Native cinterop, and the js/wasm `onnxruntime-web` backends.
- `lib/onnxruntime-lib-<platform>` — the five artifacts that package the prebuilt
  runtime for Kotlin/Native consumers.
- `examples/…` — the example projects listed above.
- `.github/workflows/test.yml` / `publish.yml` — CI (test workflow) and Maven
  Central publishing (manual dispatch).

## Notes

- CPU execution provider only; GPU/CUDA packages are deliberately not included.
- The js/wasm backends only configure the global `ort.env` (closing the env is a
  no-op), and `RunOptions.setTerminate` affects only runs started afterwards —
  `onnxruntime-web` cannot interrupt an in-flight inference through its options.

## License

MIT, see [LICENSE](LICENSE).
