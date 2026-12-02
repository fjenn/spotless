// The shared Rust core for Android: UniFFI's Kotlin bindings (generated, committed) over
// libencore_ffi.so, plus libmpv and FFmpeg. scripts/build-android-core.sh fills src/main/jniLibs
// and regenerates the bindings; see README.md.
plugins {
    id("com.android.library")
}

android {
    namespace = "app.spotless.core.ffi"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// Fail early, with the fix, instead of at the first UnsatisfiedLinkError on a device.
tasks.named("preBuild") {
    val jniLibs = layout.projectDirectory.dir("src/main/jniLibs")
    doFirst {
        check(jniLibs.asFileTree.matching { include("*/libencore_ffi.so") }.files.isNotEmpty()) {
            "No libencore_ffi.so under ${jniLibs.asFile}: run scripts/build-android-core.sh first."
        }
    }
}

dependencies {
    // UniFFI's Kotlin bindings call the library through JNA, and their async functions are
    // suspend functions.
    api("net.java.dev.jna:jna:5.17.0@aar")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")

    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
}
