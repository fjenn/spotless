// Standalone build of the core module (scripts/build-android-core.sh, then
// `./gradlew connectedDebugAndroidTest` here). The app's root project at android/ includes this
// directory as `:core` and ignores this file; keep the versions in step with its catalog.
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    plugins {
        id("com.android.library") version "9.2.1"
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "spotless-core"
