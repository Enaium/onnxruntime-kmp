import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import org.gradle.internal.os.OperatingSystem
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinNativeLink

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.maven.publish)
}

group = rootProject.group
version = rootProject.version

// =========================================================================
// Prebuilt ONNX Runtime shared libraries
//
// Instead of building onnxruntime from source, we download CPU-only prebuilt
// packages from the csukuangfj/onnxruntime-libs GitHub releases (which, unlike
// the official releases, keep shipping Intel-mac builds) and link against the
// bundled shared library (libonnxruntime). The C API headers ship inside the
// same package, so cinterop consumes them directly.
// =========================================================================

val onnxRuntimeVersion = "1.31.0"

// Official ONNX Runtime web package (npm) used by the js and wasmJs targets.
// The npm package has no stable 1.31.0 release, so the 1.31 line is used.
val onnxRuntimeWebVersion = "1.31.1"

data class NativeLibSpec(
    val targetName: String,
    val key: String,
    val artifact: String,
    val version: String,
    val url: String,
    val zip: Boolean,
    val runtimeFile: String,
)

val nativeRoot = rootProject.projectDir.resolve("native")
val downloadsDir = nativeRoot.resolve("downloads")

fun nativeLibs(): Map<String, NativeLibSpec> {
    val release = "https://github.com/csukuangfj/onnxruntime-libs/releases/download"
    return listOf(
        NativeLibSpec(
            targetName = "macosArm64",
            key = "osx-arm64",
            artifact = "onnxruntime-osx-arm64-$onnxRuntimeVersion.zip",
            version = onnxRuntimeVersion,
            url = "$release/v$onnxRuntimeVersion/onnxruntime-osx-arm64-$onnxRuntimeVersion.zip",
            zip = true,
            runtimeFile = "libonnxruntime.dylib",
        ),
        NativeLibSpec(
            targetName = "macosX64",
            key = "osx-x86_64",
            artifact = "onnxruntime-osx-x86_64-$onnxRuntimeVersion.zip",
            version = onnxRuntimeVersion,
            url = "$release/v$onnxRuntimeVersion/onnxruntime-osx-x86_64-$onnxRuntimeVersion.zip",
            zip = true,
            runtimeFile = "libonnxruntime.dylib",
        ),
        NativeLibSpec(
            targetName = "linuxX64",
            key = "linux-x64",
            artifact = "onnxruntime-linux-x64-glibc2_17-Release-$onnxRuntimeVersion.zip",
            version = onnxRuntimeVersion,
            url = "$release/v$onnxRuntimeVersion/onnxruntime-linux-x64-glibc2_17-Release-$onnxRuntimeVersion.zip",
            zip = true,
            runtimeFile = "libonnxruntime.so",
        ),
        NativeLibSpec(
            targetName = "linuxArm64",
            key = "linux-aarch64",
            artifact = "onnxruntime-linux-aarch64-glibc2_17-Release-$onnxRuntimeVersion.zip",
            version = onnxRuntimeVersion,
            url = "$release/v$onnxRuntimeVersion/onnxruntime-linux-aarch64-glibc2_17-Release-$onnxRuntimeVersion.zip",
            zip = true,
            runtimeFile = "libonnxruntime.so",
        ),
        NativeLibSpec(
            targetName = "mingwX64",
            key = "win-x64",
            artifact = "onnxruntime-win-x64-MD-Release-$onnxRuntimeVersion.tar.bz2",
            version = onnxRuntimeVersion,
            url = "$release/v$onnxRuntimeVersion/onnxruntime-win-x64-MD-Release-$onnxRuntimeVersion.tar.bz2",
            zip = false,
            runtimeFile = "onnxruntime.dll",
        ),
    ).associateBy { it.targetName }
}

val nativeLibSpecs = nativeLibs()

// =========================================================================
// Download + extract tasks (one pair per native target)
// =========================================================================

fun registerNativeLibTasks(spec: NativeLibSpec) {
    val targetName = spec.targetName
    val libDir = nativeRoot.resolve(spec.key)
    val marker = File(libDir, ".onnxruntime-version")
    val archive = downloadsDir.resolve(spec.artifact)

    val downloadTask = tasks.register("downloadNativeLib_$targetName") {
        group = "onnxruntime"
        description = "Downloads the onnxruntime $targetName prebuilt package."
        onlyIf {
            val upToDate = marker.isFile && marker.readText().trim() == spec.version &&
                File(libDir, "include").isDirectory && File(libDir, "lib").isDirectory
            !upToDate
        }
        doLast {
            downloadsDir.mkdirs()
            val connection = URI(spec.url).toURL().openConnection()
            connection.setRequestProperty("User-Agent", "onnxruntime-kmp-gradle")
            connection.connect()
            if ((connection as HttpURLConnection).responseCode != 200) {
                error("Failed to download ${spec.url}: HTTP ${connection.responseCode}")
            }
            val tmp = File.createTempFile("onnxruntime", ".part", downloadsDir)
            connection.inputStream.use { input ->
                tmp.outputStream().use { output -> input.copyTo(output) }
            }
            tmp.renameTo(archive)
        }
    }

    val extractTask = if (spec.zip) {
        // The macOS and Linux packages are plain zips without symlinks, so
        // Gradle's zipTree is used (GNU tar on Linux cannot read zips).
        tasks.register<Copy>("extractNativeLib_$targetName") {
            group = "onnxruntime"
            description = "Extracts the onnxruntime $targetName package into native/${spec.key}."
            dependsOn(downloadTask)
            onlyIf {
                !(marker.isFile && marker.readText().trim() == spec.version &&
                    File(libDir, "include").isDirectory && File(libDir, "lib").isDirectory)
            }
            from(zipTree(archive)) {
                include("**/include/**", "**/lib/**")
                exclude("**/*.pdb")
                // Strip the top-level "onnxruntime-<platform>-<version>/" directory.
                eachFile {
                    relativePath = RelativePath(true, *relativePath.segments.drop(1).toTypedArray())
                }
            }
            into(libDir)
            doLast {
                // zipTree materializes the stripped top-level directory as an
                // empty folder; drop it.
                libDir.listFiles()
                    ?.filter { it.isDirectory && it.name.startsWith("onnxruntime-") }
                    ?.forEach { it.deleteRecursively() }
                marker.writeText(spec.version)
            }
        }
    } else {
        // The Windows package is a tar.bz2; the system tar auto-detects the
        // compression (bsdtar on macOS, GNU tar on Linux). The archives carry
        // a top-level "onnxruntime-<platform>-<version>/" directory (possibly
        // behind a leading "./"), so probe the first entry for the strip count.
        tasks.register<Exec>("extractNativeLib_$targetName") {
            group = "onnxruntime"
            description = "Extracts the onnxruntime $targetName package into native/${spec.key}."
            dependsOn(downloadTask)
            onlyIf {
                !(marker.isFile && marker.readText().trim() == spec.version &&
                    File(libDir, "include").isDirectory && File(libDir, "lib").isDirectory)
            }
            doFirst { libDir.mkdirs() }
            doFirst {
                val first = ProcessBuilder("tar", "-tf", archive.absolutePath)
                    .redirectErrorStream(true)
                    .start()
                    .inputStream.bufferedReader()
                    .use { it.readLine() }
                val stripComponents = if (first.orEmpty().startsWith("./")) 2 else 1
                commandLine = listOf(
                    "tar", "-xf", archive.absolutePath,
                    "--strip-components=$stripComponents", "-C", libDir.absolutePath,
                    "--exclude=*.pdb", "--exclude=*.exp", "--exclude=*.dSYM",
                )
            }
            doLast {
                marker.writeText(spec.version)
            }
        }
    }
}

// cinterop must run after the matching prebuilt package is downloaded and
// extracted.
tasks.configureEach {
    if (name.startsWith("cinteropOnnxruntime")) {
        val targetName = name
            .removePrefix("cinteropOnnxruntime")
            .replaceFirstChar { it.lowercase() }
        if (nativeLibSpecs.containsKey(targetName)) {
            dependsOn("downloadNativeLib_$targetName", "extractNativeLib_$targetName")
        }
    }
}

nativeLibSpecs.values.forEach { registerNativeLibTasks(it) }

// The linker resolves `-lonnxruntime` from the extracted package; Gradle does
// not track that file by itself, so feed it in as an input to relink whenever
// the bundled library changes.
tasks.withType<KotlinNativeLink>().configureEach {
    val targetName = nativeLibSpecs.keys.firstOrNull { key ->
        name.endsWith(key.replaceFirstChar { it.uppercase() })
    } ?: return@configureEach
    val spec = nativeLibSpecs.getValue(targetName)
    // The extractor Copy task owns native/<key>, so declare the ordering
    // explicitly (a cached link would otherwise prune the dependency chain).
    dependsOn("extractNativeLib_$targetName")
    inputs.file(nativeRoot.resolve(spec.key).resolve("lib").resolve(spec.runtimeFile))
}

// =========================================================================
// cinterop def file: bindings are generated from the bundled C API header,
// and the linker options embed the shared library location + rpath into the
// produced klib, so consumers don't need to configure anything.
// =========================================================================

fun onnxruntimeDefFile(targetName: String): File {
    val spec = nativeLibSpecs.getValue(targetName)
    // Forward slashes everywhere: the .def file parser interprets backslash
    // escapes (e.g. "C:\native" would break at "\n"), and clang/ld accept
    // forward slashes on Windows too.
    val libDir = nativeRoot.resolve(spec.key).resolve("lib").absolutePath.replace('\\', '/')
    val includeDir = nativeRoot.resolve(spec.key).resolve("include").absolutePath.replace('\\', '/')

    val linkerOpts = mutableListOf(
        "-L$libDir",
        "-lonnxruntime",
    )
    when (spec.targetName) {
        "macosArm64", "macosX64" -> linkerOpts += "-rpath @loader_path"
        "linuxX64", "linuxArm64" -> linkerOpts += "-rpath ${'$'}ORIGIN"
    }

    val dir = layout.buildDirectory.dir("def").get().asFile
    dir.mkdirs()
    val file = File(dir, "onnxruntime-$targetName.def")
    file.writeText(
        buildString {
            appendLine("headers = onnxruntime_c_api.h")
            appendLine("compilerOpts = -std=c11 -I$includeDir")
            appendLine("linkerOpts = ${linkerOpts.joinToString(" ")}")
        },
    )
    return file
}

kotlin {
    // ==================== JVM ====================
    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_21)
        }
        testRuns["test"].executionTask.configure {
            useJUnitPlatform()
        }
    }

    // ==================== Android ====================
    android {
        namespace = "cn.enaium.onnxruntime"
        compileSdk = 37
        minSdk = 24

        compilations.configureEach {
            compileTaskProvider.configure {
                compilerOptions {
                    jvmTarget.set(JvmTarget.JVM_21)
                }
            }
        }
    }
    // ==================== JS (onnxruntime-web, wasm) ====================
    js {
        nodejs()
    }

    // ==================== Wasm (onnxruntime-web, wasm) ====================
    wasmJs {
        nodejs()
    }

    // ==================== Native (desktop only) ====================
    macosArm64()
    macosX64()

    linuxX64()
    linuxArm64()

    mingwX64()

// ==================== cinterop for all native targets ====================
targets.withType<KotlinNativeTarget> {
    val targetName = this.name
    compilations.getByName("main") {
        cinterops {
            create("onnxruntime") {
                defFile(onnxruntimeDefFile(targetName))
                packageName("onnxruntime")
                includeDirs(
                    project.file("src/nativeInterop/cinterop"),
                    nativeRoot.resolve(nativeLibSpecs.getValue(targetName).key).resolve("include"),
                )
            }
        }
        defaultSourceSet.kotlin.srcDir("src/nativeMain/kotlin")
    }
}

// Native tests run against the prebuilt shared library: copy it next to the
// test binary, where the embedded @loader_path / $ORIGIN rpath finds it.
kotlin.targets.withType<KotlinNativeTarget>().configureEach {
    val targetName = this.name
    val spec = nativeLibSpecs.getValue(targetName)
    val capitalized = targetName.replaceFirstChar { it.uppercase() }
    val linkTask = tasks.named<KotlinNativeLink>("linkDebugTest$capitalized")
    tasks.register<Copy>("copyRuntimeLib_$targetName") {
        group = "onnxruntime"
        description = "Copies the $targetName libonnxruntime next to the test binary."
        dependsOn(linkTask)
        dependsOn("extractNativeLib_$targetName")
        // Refresh unconditionally so stale copies from previous extractions
        // never linger.
        outputs.upToDateWhen { false }
        doFirst {
            File(linkTask.get().outputFile.get().parentFile, spec.runtimeFile).delete()
        }
        from(nativeRoot.resolve(spec.key).resolve("lib").resolve(spec.runtimeFile)) {
            rename { spec.runtimeFile }
        }
        into(linkTask.get().outputFile.get().parentFile)
    }
    tasks.configureEach {
        if (name == "${targetName}Test") {
            dependsOn("copyRuntimeLib_$targetName")
        }
    }
}

    // ==================== Source sets ====================
    sourceSets {
        getByName("commonMain") {
            dependencies {
                implementation(kotlin("stdlib-common"))
            }
        }

        getByName("commonTest") {
            dependencies {
                implementation(libs.kotlin.test)
            }
        }

        getByName("jvmMain") {
            dependencies {
                // Official ONNX Runtime Java package: bundles the per-platform
                // native library and loads it automatically.
                api(libs.onnxruntime)
            }
        }

        getByName("androidMain") {
            dependencies {
                // Official ONNX Runtime Android package: the .so files live in
                // the AAR's jniLibs, loaded via System.loadLibrary.
                api(libs.onnxruntime.android)
            }
            // Same ai.onnxruntime Java API as the desktop artifact, so the
            // implementation source is shared with the JVM target.
            kotlin.srcDir("src/jvmMain/kotlin")
        }
        getByName("jsMain") {
            dependencies {
                // Official ONNX Runtime web package (wasm backend), consumed as npm.
                implementation(npm("onnxruntime-web", onnxRuntimeWebVersion))
            }
        }

        getByName("wasmJsMain") {
            dependencies {
                // Official ONNX Runtime web package (wasm backend), consumed as npm.
                implementation(npm("onnxruntime-web", onnxRuntimeWebVersion))
            }
        }

        getByName("jvmTest") {
            dependencies {
                implementation(libs.junit.jupiter)
                runtimeOnly(libs.junit.platform.launcher)
            }
        }
    }
}

// ==================== Publishing ====================
mavenPublishing {
    publishToMavenCentral(automaticRelease = true)
    signAllPublications()

    coordinates(
        groupId = group.toString(),
        artifactId = "onnxruntime-kmp",
        version = null,
    )

    pom {
        name.set("onnxruntime-kmp")
        description.set(
            "Kotlin Multiplatform bindings for ONNX Runtime (CPU). JVM and Android use the official " +
                "com.microsoft.onnxruntime packages; Kotlin/Native targets (macOS x64/arm64, Linux x64/arm64, " +
                "Windows x64) link prebuilt libonnxruntime shared libraries (csukuangfj/onnxruntime-libs); " +
                "Kotlin/JS and Kotlin/Wasm use the official onnxruntime-web npm package (wasm).",
        )
        url.set("https://github.com/Enaium/onnxruntime-kmp")
        inceptionYear.set("2026")

        licenses {
            license {
                name.set("MIT")
                url.set("https://opensource.org/licenses/MIT")
                distribution.set("repo")
            }
        }

        developers {
            developer {
                id.set("Enaium")
            }
        }

        scm {
            url.set("https://github.com/Enaium/onnxruntime-kmp")
            connection.set("scm:git:git@github.com:Enaium/onnxruntime-kmp.git")
            developerConnection.set("scm:git:git@github.com:Enaium/onnxruntime-kmp.git")
        }

        issueManagement {
            system.set("GitHub")
            url.set("https://github.com/Enaium/onnxruntime-kmp/issues")
        }
    }
}
