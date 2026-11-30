import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import org.gradle.internal.os.OperatingSystem
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.maven.publish)
}

group = rootProject.group
version = rootProject.version

// =========================================================================
// Prebuilt ONNX Runtime packages
//
// Instead of building onnxruntime from source, we download CPU-only prebuilt
// packages from the csukuangfj/onnxruntime-libs GitHub releases (which, unlike
// the official releases, keep shipping Intel-mac builds). The packages carry
// the static library plus the C API headers, so cinterop embeds the archive
// into the klib and consumers only depend on the published artifact.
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
    /** Static archive embedded into the klib, or null when the target links a shared library. */
    val staticArchive: String?,
    /** Shared runtime file consumers must ship when [staticArchive] is null. */
    val runtimeFile: String?,
)

val nativeRoot = rootProject.projectDir.resolve("native")
val downloadsDir = nativeRoot.resolve("downloads")

fun nativeLibs(): Map<String, NativeLibSpec> {
    val release = "https://github.com/csukuangfj/onnxruntime-libs/releases/download"
    return listOf(
        NativeLibSpec(
            targetName = "macosArm64",
            key = "osx-arm64",
            artifact = "onnxruntime-osx-arm64-static_lib-$onnxRuntimeVersion.zip",
            version = onnxRuntimeVersion,
            url = "$release/v$onnxRuntimeVersion/onnxruntime-osx-arm64-static_lib-$onnxRuntimeVersion.zip",
            zip = true,
            staticArchive = "libonnxruntime.a",
            runtimeFile = null,
        ),
        NativeLibSpec(
            targetName = "macosX64",
            key = "osx-x86_64",
            artifact = "onnxruntime-osx-x86_64-static_lib-$onnxRuntimeVersion.zip",
            version = onnxRuntimeVersion,
            url = "$release/v$onnxRuntimeVersion/onnxruntime-osx-x86_64-static_lib-$onnxRuntimeVersion.zip",
            zip = true,
            staticArchive = "libonnxruntime.a",
            runtimeFile = null,
        ),
        NativeLibSpec(
            targetName = "linuxX64",
            key = "linux-x64",
            artifact = "onnxruntime-linux-x64-static_lib-$onnxRuntimeVersion-glibc2_24.zip",
            version = onnxRuntimeVersion,
            url = "$release/v$onnxRuntimeVersion/onnxruntime-linux-x64-static_lib-$onnxRuntimeVersion-glibc2_24.zip",
            zip = true,
            staticArchive = "libonnxruntime.a",
            runtimeFile = null,
        ),
        NativeLibSpec(
            targetName = "linuxArm64",
            key = "linux-aarch64",
            artifact = "onnxruntime-linux-aarch64-static_lib-$onnxRuntimeVersion-glibc2_24.zip",
            version = onnxRuntimeVersion,
            url = "$release/v$onnxRuntimeVersion/onnxruntime-linux-aarch64-static_lib-$onnxRuntimeVersion-glibc2_24.zip",
            zip = true,
            staticArchive = "libonnxruntime.a",
            runtimeFile = null,
        ),
        // The Windows static archive is built with MSVC and cannot be linked by
        // the mingw toolchain, so Windows keeps linking the shared library.
        NativeLibSpec(
            targetName = "mingwX64",
            key = "win-x64",
            artifact = "onnxruntime-win-x64-MD-Release-$onnxRuntimeVersion.tar.bz2",
            version = onnxRuntimeVersion,
            url = "$release/v$onnxRuntimeVersion/onnxruntime-win-x64-MD-Release-$onnxRuntimeVersion.tar.bz2",
            zip = false,
            staticArchive = null,
            runtimeFile = "onnxruntime.dll",
        ),
    ).associateBy { it.targetName }
}

val nativeLibSpecs = nativeLibs()

// =========================================================================
// Linux libstdc++
//
// Kotlin/Native's Linux sysroot ships GCC 8, whose libstdc++ predates the
// __cxx11 std::filesystem ABI used by the prebuilt ONNX Runtime objects. The
// build therefore embeds a pinned Debian bookworm libstdc++ (GCC 12) into the
// klib as well, together with the glibc shims in src/nativeInterop/linux.
// =========================================================================

data class LibstdcxxPackage(val deb: String, val member: String, val archive: String)

data class LibstdcxxSpec(val packages: List<LibstdcxxPackage>)

val libstdcxxSpecs = mapOf(
    "linuxX64" to LibstdcxxSpec(
        listOf(
            LibstdcxxPackage(
                "libstdc++-12-dev_12.2.0-14+deb12u1_amd64.deb",
                "./usr/lib/gcc/x86_64-linux-gnu/12/libstdc++.a",
                "libstdc++.a",
            ),
        ),
    ),
    "linuxArm64" to LibstdcxxSpec(
        listOf(
            LibstdcxxPackage(
                "libstdc++-12-dev_12.2.0-14+deb12u1_arm64.deb",
                "./usr/lib/gcc/aarch64-linux-gnu/12/libstdc++.a",
                "libstdc++.a",
            ),
            // The aarch64 libstdc++ objects use the outline-atomics helpers
            // from libgcc.
            LibstdcxxPackage(
                "libgcc-12-dev_12.2.0-14+deb12u1_arm64.deb",
                "./usr/lib/gcc/aarch64-linux-gnu/12/libgcc.a",
                "libgcc.a",
            ),
        ),
    ),
)

// =========================================================================
// Download + extract tasks (one pair per native target)
// =========================================================================

fun registerNativeLibTasks(spec: NativeLibSpec) {
    val targetName = spec.targetName
    val libDir = nativeRoot.resolve(spec.key)
    val marker = File(libDir, ".onnxruntime-version")
    // The artifact name is part of the stamp: the static and shared packages of
    // a release share the version but must not reuse each other's extraction.
    val stamp = "${spec.artifact} ${spec.version}"
    val archive = downloadsDir.resolve(spec.artifact)

    val downloadTask = tasks.register("downloadNativeLib_$targetName") {
        group = "onnxruntime"
        description = "Downloads the onnxruntime $targetName prebuilt package."
        onlyIf {
            val upToDate = marker.isFile && marker.readText().trim() == stamp &&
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
                !(marker.isFile && marker.readText().trim() == stamp &&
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
                marker.writeText(stamp)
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
                !(marker.isFile && marker.readText().trim() == stamp &&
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
                marker.writeText(stamp)
            }
        }
    }
}

// cinterop must run after the matching package is downloaded and extracted;
// it embeds the static archive into the klib, so the archive is an input too.
tasks.configureEach {
    if (name.startsWith("cinteropOnnxruntime")) {
        val targetName = name
            .removePrefix("cinteropOnnxruntime")
            .replaceFirstChar { it.lowercase() }
        if (nativeLibSpecs.containsKey(targetName)) {
            val spec = nativeLibSpecs.getValue(targetName)
            dependsOn("downloadNativeLib_$targetName", "extractNativeLib_$targetName")
            spec.staticArchive?.let {
                inputs.file(nativeRoot.resolve(spec.key).resolve("lib").resolve(it))
            }
            if (targetName in libstdcxxSpecs) {
                dependsOn("downloadLibstdcxx_$targetName", "extractLibstdcxx_$targetName")
                inputs.file(nativeRoot.resolve(spec.key).resolve("libstdcxx").resolve("libstdc++.a"))
            }
        }
    }
}

nativeLibSpecs.values.forEach { registerNativeLibTasks(it) }

fun registerLibstdcxxTasks(targetName: String, spec: LibstdcxxSpec) {
    val key = nativeLibSpecs.getValue(targetName).key
    val outDir = nativeRoot.resolve(key).resolve("libstdcxx")
    val marker = File(outDir, ".libstdcxx-version")
    val markerValue = spec.packages.joinToString(" ") { it.deb }
    val upToDate = {
        marker.isFile && marker.readText().trim() == markerValue &&
            spec.packages.all { File(outDir, it.archive).isFile }
    }

    val downloadTask = tasks.register("downloadLibstdcxx_$targetName") {
        group = "onnxruntime"
        description = "Downloads the pinned GCC runtime packages for $targetName."
        onlyIf { !upToDate() }
        doLast {
            downloadsDir.mkdirs()
            for (pkg in spec.packages) {
                val archive = downloadsDir.resolve(pkg.deb)
                if (archive.isFile) continue
                val url = "https://deb.debian.org/debian/pool/main/g/gcc-12/${pkg.deb}"
                val connection = URI(url).toURL().openConnection()
                connection.setRequestProperty("User-Agent", "onnxruntime-kmp-gradle")
                connection.connect()
                if ((connection as HttpURLConnection).responseCode != 200) {
                    error("Failed to download $url: HTTP ${connection.responseCode}")
                }
                val tmp = File.createTempFile("libstdcxx", ".part", downloadsDir)
                connection.inputStream.use { input ->
                    tmp.outputStream().use { output -> input.copyTo(output) }
                }
                tmp.renameTo(archive)
            }
        }
    }

    tasks.register<Exec>("extractLibstdcxx_$targetName") {
        group = "onnxruntime"
        description = "Extracts the GCC runtime archives from the pinned Debian packages."
        dependsOn(downloadTask)
        onlyIf { !upToDate() }
        doFirst { outDir.mkdirs() }
        doFirst {
            commandLine = listOf(
                "bash", "-c",
                spec.packages.joinToString(" && ") { pkg ->
                    val archive = downloadsDir.resolve(pkg.deb)
                    "ar p '${archive.absolutePath}' data.tar.xz | " +
                        "tar -xJ -C '${outDir.absolutePath}' '${pkg.member}' && " +
                        "mv '${outDir.absolutePath}/${pkg.member.substring(2)}' " +
                        "'${outDir.absolutePath}/${pkg.archive}' && rm -rf '${outDir.absolutePath}/usr'"
                },
            )
        }
        doLast { marker.writeText(markerValue) }
    }
}

libstdcxxSpecs.forEach { (targetName, spec) -> registerLibstdcxxTasks(targetName, spec) }

// =========================================================================
// cinterop def file: bindings are generated from the bundled C API header,
// and the static runtime is embedded into the produced klib, so consumers
// don't need to configure anything.
// =========================================================================

fun onnxruntimeDefFile(targetName: String): File {
    val spec = nativeLibSpecs.getValue(targetName)
    // Forward slashes everywhere: the .def file parser interprets backslash
    // escapes (e.g. "C:\native" would break at "\n"), and clang/ld accept
    // forward slashes on Windows too.
    val libDir = nativeRoot.resolve(spec.key).resolve("lib").absolutePath.replace('\\', '/')
    val includeDir = nativeRoot.resolve(spec.key).resolve("include").absolutePath.replace('\\', '/')

    val dir = layout.buildDirectory.dir("def").get().asFile
    dir.mkdirs()
    val file = File(dir, "onnxruntime-$targetName.def")
    file.writeText(
        buildString {
            appendLine("headers = onnxruntime_c_api.h")
            appendLine("compilerOpts = -std=c11 -I$includeDir")
            val staticArchive = spec.staticArchive
            if (staticArchive != null) {
                // The archive is embedded into the klib, so consumers link
                // nothing themselves; the options below only add the platform
                // libraries it needs.
                val staticLibraries = mutableListOf(staticArchive)
                val libraryPaths = mutableListOf(libDir)
                if (targetName in libstdcxxSpecs) {
                    staticLibraries += libstdcxxSpecs.getValue(targetName).packages.map { it.archive }
                    staticLibraries += "libortshims.a"
                    libraryPaths += nativeRoot.resolve(spec.key).resolve("libstdcxx")
                        .absolutePath.replace('\\', '/')
                    libraryPaths += project.file("src/nativeInterop/linux")
                        .resolve(if (targetName == "linuxX64") "x86_64" else "aarch64")
                        .absolutePath.replace('\\', '/')
                }
                appendLine("staticLibraries = ${staticLibraries.joinToString(" ")}")
                appendLine("libraryPaths = ${libraryPaths.joinToString(" ")}")
                val platformLibs = when (targetName) {
                    "macosArm64", "macosX64" -> "-framework Foundation -framework CoreFoundation"
                    "linuxX64", "linuxArm64" -> "-ldl -lpthread -lrt"
                    else -> ""
                }
                if (platformLibs.isNotEmpty()) {
                    appendLine("linkerOpts = $platformLibs")
                }
            } else {
                // Targets that cannot embed the static archive (Windows) link
                // the shared library; consumers ship the runtime file.
                appendLine("linkerOpts = -L$libDir -lonnxruntime " + when (targetName) {
                    "mingwX64" -> "-ladvapi32 -lws2_32 -lshlwapi -ldbghelp -lole32 -loleaut32 -luuid -luser32"
                    else -> ""
                })
            }
        },
    )
    return file
}

// Shared-library targets (Windows) need the runtime next to the test binary;
// the static targets are self-contained.
kotlin.targets.withType<KotlinNativeTarget>().configureEach {
    val targetName = name
    val spec = nativeLibSpecs.getValue(targetName)
    val runtimeFile = spec.runtimeFile ?: return@configureEach
    tasks.register<Copy>("copyRuntimeLib_$targetName") {
        group = "onnxruntime"
        description = "Copies the $targetName runtime next to the test binary."
        dependsOn(
            "linkDebugTest${targetName.replaceFirstChar { it.uppercase() }}",
            "extractNativeLib_$targetName",
        )
        outputs.upToDateWhen { false }
        from(nativeRoot.resolve(spec.key).resolve("lib").resolve(runtimeFile))
        into(layout.buildDirectory.dir("bin/$targetName/debugTest"))
    }
    tasks.configureEach {
        if (name == "${targetName}Test") {
            dependsOn("copyRuntimeLib_$targetName")
        }
    }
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
                "Windows x64) embed the prebuilt libonnxruntime static library (csukuangfj/onnxruntime-libs); " +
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
