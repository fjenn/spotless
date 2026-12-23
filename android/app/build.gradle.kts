plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// ── Release config (android/RELEASING.md): version, signing, per-ABI APKs ─────────────────────────
fun releaseProp(name: String): String? =
    providers.gradleProperty(name).orElse(providers.environmentVariable(name)).orNull?.takeIf { it.isNotBlank() }

// The version every platform is released under (src-tauri/tauri.conf.json), or -PappVersion=….
val appVersion: String = releaseProp("appVersion")
    ?: providers.fileContents(rootProject.layout.projectDirectory.file("../src-tauri/tauri.conf.json")).asText.orNull
        ?.let { Regex("(?m)^  \"version\": \"([^\"]+)\"").find(it)?.groupValues?.get(1) }
    ?: "1.0.4"

// 1.2.3-rc.4 → 1020304, 1.2.3 → 1020399: grows with every release candidate and with the final.
val appVersionCode: Int = Regex("^(\\d+)\\.(\\d+)\\.(\\d+)(?:-\\D*(\\d+)?.*)?$").find(appVersion)?.destructured
    ?.let { (major, minor, patch, pre) ->
        val n = if ("-" in appVersion) (pre.toIntOrNull() ?: 0) else 99
        check(minor.toInt() < 100 && patch.toInt() < 100 && n < 100) { "version $appVersion does not fit the versionCode scheme" }
        major.toInt() * 1_000_000 + minor.toInt() * 10_000 + patch.toInt() * 100 + n
    } ?: error("cannot derive a versionCode from version '$appVersion'")

// The release key, from the environment or Gradle properties; without it release builds are
// debug-signed (installable, never published).
val releaseKeystore: String? = releaseProp("ANDROID_KEYSTORE_FILE")

android {
    namespace = "app.spotless"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.spotlessmusic.android"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersion
    }

    signingConfigs {
        if (releaseKeystore != null) create("release") {
            storeFile = file(releaseKeystore)
            storePassword = releaseProp("ANDROID_KEYSTORE_PASSWORD")
            keyAlias = releaseProp("ANDROID_KEY_ALIAS") ?: "spotless"
            keyPassword = releaseProp("ANDROID_KEY_PASSWORD") ?: releaseProp("ANDROID_KEYSTORE_PASSWORD")
        }
    }

    // `-PabiSplits` (CI): one APK per ABI plus a universal one. `-PabiSplits=arm64-v8a` for a subset.
    // Off by default, so a local build stays the single app-debug.apk.
    releaseProp("abiSplits")?.let { abis ->
        splits.abi {
            isEnable = true
            reset()
            include(*(if (abis == "true") listOf("arm64-v8a", "armeabi-v7a", "x86_64") else abis.split(",")).toTypedArray())
            isUniversalApk = true
        }
        // JNA also brings its library for ABIs the core is not built for; a device of one of those
        // would take the universal APK and then find no core in it.
        packaging.jniLibs.excludes += listOf("lib/armeabi/**", "lib/mips/**", "lib/mips64/**", "lib/x86/**")
    }

    buildTypes {
        // `-PidSuffix=.lib` installs a debug build beside the others (parallel work on one emulator).
        debug {
            providers.gradleProperty("idSuffix").orNull?.let { applicationIdSuffix = it }
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        // android.util.Log and friends answer defaults in JVM unit tests instead of throwing.
        unitTests.isReturnDefaultValues = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    sourceSets {
        getByName("main") {
            // The desktop devmock fixtures (real YouTube Music captures), bundled straight from the
            // repo as ios/Encore/project.yml does. No copy. They land at the assets ROOT:
            // context.assets.open("album_ram.json").
            assets.srcDir(rootProject.file("../ui/src/lib/devmock/fixtures"))
            // The same Figtree TTFs the iPhone app bundles, also at the assets root (Typo.family).
            assets.srcDir(rootProject.file("../ios/Encore/Encore/Resources/Fonts"))
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        freeCompilerArgs.addAll(
            "-opt-in=kotlin.RequiresOptIn",
            "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
            "-opt-in=kotlinx.serialization.ExperimentalSerializationApi",
        )
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.util)
    implementation(libs.compose.foundation)
    implementation(libs.compose.animation)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.activity.compose)
    implementation(libs.core.ktx)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.process)
    implementation(libs.coroutines.core)
    implementation(libs.coroutines.android)
    implementation(libs.serialization.json)
    // The shared Rust core (UniFFI bindings + libencore_ffi.so + libmpv): app.spotless.playback.CoreLink.
    implementation(project(":core"))
    // MediaSessionCompat + the media-style notification (app.spotless.playback).
    implementation(libs.androidx.media)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    // Device sync (app.spotless.screens.Devices): the QR code shown and scanned (ZXing), the camera (CameraX).
    implementation(libs.zxing.core)
    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    // JVM unit tests (app/src/test): the ports of ios/Encore/EncoreTests for the core and app layers.
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    // A stand-in for Android's ConnectivityManager (NetworkConditionsTests).
    testImplementation(libs.robolectric)
}

// `-Ponly=design,components,app,core,gallery` compiles just those packages (plus MainActivity):
// lets a UI agent check and run its own layer while another package is mid-port and doesn't
// compile. Without `playback`, a stand-in for the manifest's Application class is compiled.
providers.gradleProperty("only").orNull?.let { only ->
    val keep = only.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    if ("playback" !in keep) android.sourceSets.getByName("main").kotlin.directories.add("src/only/java")
    tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
        exclude { f ->
            val p = f.relativePath.pathString
            p.startsWith("app/spotless/") && !f.isDirectory && p.removePrefix("app/spotless/").contains("/") &&
                !f.file.path.contains("/src/only/") && keep.none { p.startsWith("app/spotless/$it/") }
        }
    }
}
