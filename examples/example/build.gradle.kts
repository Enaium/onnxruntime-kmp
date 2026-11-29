import java.io.File
import org.gradle.internal.os.OperatingSystem
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.Executable
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinNativeCompile
import org.jetbrains.kotlin.gradle.tasks.KotlinNativeLink
import org.jetbrains.kotlin.konan.target.HostManager

// =========================================================================
// Desktop example: JVM + Kotlin/Native executables for every host buildable
// target. Runs a real MNIST CNN inference with the bundled mnist-8.onnx
// model, and hosts the per-platform tests (commonTest).
//
// Consumes the :onnxruntime-kmp project directly.
// =========================================================================

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

val hostOs = OperatingSystem.current()
val hostArch = System.getProperty("os.arch").lowercase()

val nativeTargets = mutableListOf<String>()

kotlin {
    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_21)
        }
    }

    // The js target (onnxruntime-web wasm backend) builds and tests on any
    // host; the example consumes it through the project dependency.
    js {
        nodejs()
    }

    // The wasmJs target (wasm-gc build of the same onnxruntime-web backend)
    // builds and tests on any host as well.
    wasmJs {
        nodejs()
    }

    if (hostOs.isMacOsX) {
        macosArm64 { binaries.executable() }
        macosX64 { binaries.executable() }
        nativeTargets += listOf("macosArm64", "macosX64")
    } else if (hostOs.isLinux) {
        linuxX64 { binaries.executable() }
        nativeTargets += "linuxX64"
        if (hostArch == "aarch64") {
            linuxArm64 { binaries.executable() }
            nativeTargets += "linuxArm64"
        }
    } else if (hostOs.isWindows) {
        mingwX64 { binaries.executable() }
        nativeTargets += "mingwX64"
    }

    // With kotlin.mpp.applyDefaultHierarchyTemplate=false (set project-wide)
    // there is no intermediate nativeMain source set; share the native entry
    // point across all native targets explicitly.
    targets.withType<KotlinNativeTarget>().configureEach {
        compilations.getByName("main").defaultSourceSet.kotlin.srcDir("src/nativeMain/kotlin")
        binaries.withType<Executable>().configureEach {
            entryPoint = "cn.enaium.onnxruntime.example.main"
        }
    }

    sourceSets {
        getByName("commonMain") {
            dependencies {
                implementation(project(":onnxruntime-kmp"))
            }
        }

        getByName("commonTest") {
            dependencies {
                implementation(kotlin("test"))
            }
        }
    }
}

// =========================================================================
// ONNX Runtime shared library at runtime
//
// The klib embeds the link-time library path and an @loader_path / $ORIGIN
// rpath, so the only thing the executables need is the shared library next
// to the binary. Per target:
//   macosArm64   -> libonnxruntime.dylib (install name @rpath/libonnxruntime.dylib)
//   macosX64     -> libonnxruntime.dylib (install name @rpath/libonnxruntime.dylib)
//   linuxX64/Arm64 -> libonnxruntime.so  (SONAME libonnxruntime.so)
//   mingwX64     -> onnxruntime.dll
// =========================================================================

data class RuntimeLib(val targetName: String, val key: String, val version: String, val fileName: String)

val onnxVersion = "1.31.0"

val runtimeLibs = listOf(
    RuntimeLib("macosArm64", "osx-arm64", onnxVersion, "libonnxruntime.dylib"),
    RuntimeLib("macosX64", "osx-x86_64", onnxVersion, "libonnxruntime.dylib"),
    RuntimeLib("linuxX64", "linux-x64", onnxVersion, "libonnxruntime.so"),
    RuntimeLib("linuxArm64", "linux-aarch64", onnxVersion, "libonnxruntime.so"),
    RuntimeLib("mingwX64", "win-x64", onnxVersion, "onnxruntime.dll"),
).associateBy { it.targetName }

val modelPath = rootProject.projectDir.resolve("examples/example/model/mnist-8.onnx")
val nativeRoot = rootProject.projectDir.resolve("native")

// Copies the matching libonnxruntime shared library next to the binary so the
// embedded @loader_path / $ORIGIN rpath can find it at runtime.
fun runtimeCopyTask(linkTaskProvider: TaskProvider<KotlinNativeLink>, taskName: String, targetName: String) {
    val spec = runtimeLibs.getValue(targetName)
    val source = nativeRoot.resolve(spec.key).resolve("lib").resolve(spec.fileName)
    tasks.register<Copy>(taskName) {
        group = "example"
        description = "Copies $source next to the $targetName binary."
        dependsOn(linkTaskProvider)
        // The extracted package belongs to :onnxruntime-kmp; keep the ordering
        // explicit so the copy never races the extraction.
        dependsOn(":onnxruntime-kmp:extractNativeLib_$targetName")
        // Refresh unconditionally so stale copies from previous extractions
        // never linger.
        outputs.upToDateWhen { false }
        doFirst {
            File(linkTaskProvider.get().outputFile.get().parentFile, spec.fileName).delete()
        }
        from(source) {
            rename { spec.fileName }
        }
        into(linkTaskProvider.get().outputFile.get().parentFile)
    }
}

// Native tests: the model is resolved by the common test code through the
// ONNX_MODEL_PATH env var, the onnx.model.path system property, or relative
// paths (the test binaries run with the example module as working dir).
nativeTargets.forEach { targetName ->
    val capitalized = targetName.replaceFirstChar { it.uppercase() }
    val linkTask = tasks.named<KotlinNativeLink>("linkDebugTest$capitalized")
    runtimeCopyTask(linkTask, "copyRuntimeLib_$targetName", targetName)
    tasks.named("${targetName}Test") {
        dependsOn("copyRuntimeLib_$targetName")
    }
}

// The example's link tasks also resolve -lonnxruntime from the extracted
// package, so order them after the extraction as well.
tasks.withType<KotlinNativeLink>().configureEach {
    val targetName = nativeTargets.firstOrNull { name.endsWith(it.replaceFirstChar { c -> c.uppercase() }) }
    if (targetName != null) {
        dependsOn(":onnxruntime-kmp:extractNativeLib_$targetName")
    }
}

// JVM test: pass the model path as a system property.
tasks.withType<Test>().configureEach {
    if (name.contains("Test", ignoreCase = true)) {
        systemProperty("onnx.model.path", modelPath.absolutePath)
    }
}

// JS test: the node test process runs with the aggregated test package as
// its working directory (rootProject/build/js/packages/<package>), so copy
// the model there for the relative-path candidate to resolve.
val jsTestPackageDir = rootProject.layout.buildDirectory.dir("js/packages/${rootProject.name}-${project.name}-test")
tasks.register<Copy>("copyModelForJsTest") {
    group = "example"
    description = "Copies the mnist-8.onnx model next to the js test package."
    from(modelPath)
    into(jsTestPackageDir.map { it.dir("model") })
}
tasks.named("jsNodeTest") {
    dependsOn("copyModelForJsTest")
}

// WasmJs test: same as js, but the test package lives under
// rootProject/build/wasm/packages.
val wasmJsTestPackageDir = rootProject.layout.buildDirectory.dir("wasm/packages/${rootProject.name}-${project.name}-test")
tasks.register<Copy>("copyModelForWasmJsTest") {
    group = "example"
    description = "Copies the mnist-8.onnx model next to the wasmJs test package."
    from(modelPath)
    into(wasmJsTestPackageDir.map { it.dir("model") })
}
tasks.named("wasmJsNodeTest") {
    dependsOn("copyModelForWasmJsTest")
}

// =========================================================================
// Run tasks
// =========================================================================

// JVM: run the desktop example.
val jvmMainCompilation = kotlin.targets.getByName("jvm").compilations.getByName("main")

tasks.register<JavaExec>("run") {
    group = "application"
    description = "Runs the JVM example."
    mainClass.set("cn.enaium.onnxruntime.example.MainKt")
    classpath = (jvmMainCompilation.runtimeDependencyFiles ?: files()) +
        jvmMainCompilation.output.allOutputs
    environment("ONNX_MODEL_PATH", modelPath.absolutePath)
}

// Native: link the debug executable, copy the runtime library next to it and
// run it. mingwX64 executables must be copied to a Windows machine, so no run
// task is registered for them.
nativeTargets.forEach { targetName ->
    if (targetName.startsWith("mingw")) return@forEach
    val capitalized = targetName.replaceFirstChar { it.uppercase() }
    val linkTask = tasks.named<KotlinNativeLink>("linkDebugExecutable$capitalized")
    runtimeCopyTask(linkTask, "copyRuntimeLibExec_$targetName", targetName)
    tasks.register<Exec>("run$capitalized") {
        group = "application"
        description = "Runs the $targetName example."
        dependsOn("copyRuntimeLibExec_$targetName")
        environment("ONNX_MODEL_PATH", modelPath.absolutePath)
        val libDir = linkTask.get().outputFile.get().parentFile
        when (runtimeLibs.getValue(targetName).key) {
            "osx-arm64", "osx-x86_64" -> environment("DYLD_LIBRARY_PATH", libDir.absolutePath)
            "linux-x64", "linux-aarch64" -> environment("LD_LIBRARY_PATH", libDir.absolutePath)
        }
        doFirst {
            commandLine(linkTask.get().outputFile.get().absolutePath)
        }
    }
}
