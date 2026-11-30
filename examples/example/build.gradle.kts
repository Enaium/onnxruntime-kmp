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

val modelPath = rootProject.projectDir.resolve("examples/example/model/mnist-8.onnx")

// Windows links the shared onnxruntime.dll, so copy it next to the test
// binary for local test runs.
if (nativeTargets.contains("mingwX64")) {
    val testBinDir = layout.buildDirectory.dir("bin/mingwX64/debugTest")
    tasks.register<Copy>("copyRuntimeLib_mingwX64") {
        group = "example"
        description = "Copies onnxruntime.dll next to the mingwX64 test binary."
        dependsOn(
            "linkDebugTestMingwX64",
            ":onnxruntime-kmp:extractNativeLib_mingwX64",
        )
        outputs.upToDateWhen { false }
        from(rootProject.projectDir.resolve("native/win-x64/lib/onnxruntime.dll"))
        into(testBinDir)
    }
    tasks.named("mingwX64Test") {
        dependsOn("copyRuntimeLib_mingwX64")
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

// Native: link the debug executable and run it. mingwX64 executables must be
// copied to a Windows machine, so no run task is registered for them.
nativeTargets.forEach { targetName ->
    if (targetName.startsWith("mingw")) return@forEach
    val capitalized = targetName.replaceFirstChar { it.uppercase() }
    val linkTask = tasks.named<KotlinNativeLink>("linkDebugExecutable$capitalized")
    tasks.register<Exec>("run$capitalized") {
        group = "application"
        description = "Runs the $targetName example."
        dependsOn(linkTask)
        environment("ONNX_MODEL_PATH", modelPath.absolutePath)
        doFirst {
            commandLine(linkTask.get().outputFile.get().absolutePath)
        }
    }
}
