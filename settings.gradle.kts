pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
    repositories {
        google()
        mavenCentral()
        // Node.js and Yarn distributions used by the Kotlin/JS toolchain.
        // The plugin adds its own repositories, which PREFER_SETTINGS ignores,
        // so they must be declared here with matching Ivy patterns.
        exclusiveContent {
            forRepository {
                ivy("https://nodejs.org/dist/") {
                    name = "Node Distributions at $url"
                    patternLayout { artifact("v[revision]/[artifact](-v[revision]-[classifier]).[ext]") }
                    metadataSources { artifact() }
                    content { includeModule("org.nodejs", "node") }
                }
            }
            filter { includeGroup("org.nodejs") }
        }
        exclusiveContent {
            forRepository {
                ivy("https://github.com/yarnpkg/yarn/releases/download") {
                    name = "Yarn Distributions at $url"
                    patternLayout { artifact("v[revision]/[artifact](-v[revision]).[ext]") }
                    metadataSources { artifact() }
                    content { includeModule("com.yarnpkg", "yarn") }
                }
            }
            filter { includeGroup("com.yarnpkg") }
        }
    }
}

rootProject.name = "onnxruntime-kmp"

include(":onnxruntime-kmp")

// The examples live under examples/ but keep their original project paths.
include(":example")
project(":example").projectDir = file("examples/example")
include(":example-android")
project(":example-android").projectDir = file("examples/example-android")

// Per-platform artifacts that ship the prebuilt libonnxruntime shared
// library (the klib cannot embed dynamic libraries).
listOf(
    "macosarm64",
    "macosx64",
    "linuxx64",
    "linuxarm64",
    "mingwx64",
).forEach { classifier ->
    val name = ":onnxruntime-lib-$classifier"
    include(name)
    project(name).projectDir = file("lib/onnxruntime-lib-$classifier")
}
