plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.android.kmp.library) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.maven.publish) apply false
}

allprojects {
    group = "cn.enaium.onnxruntime"
    // Project version; the final segment tracks the bundled ONNX Runtime
    // version, which is also set in gradle/libs.versions.toml and the native
    // build scripts.
    version = "1.0.5-fixed.1.31.0"
}
