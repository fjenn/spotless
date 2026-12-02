pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Spotless"
include(":app")
// The shared Rust core (UniFFI bindings + .so), built by its own module when present.
if (file("core/build.gradle.kts").exists()) include(":core")
