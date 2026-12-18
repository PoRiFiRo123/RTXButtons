pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
// MotoPlay: the ride map uses Mapbox, whose Maven needs a secret token with the DOWNLOADS:READ
// scope (MAPBOX_DOWNLOADS_TOKEN, an environment variable or a Gradle property). Without one the
// app builds without the map (app/build.gradle.kts, "Ride map").
val mapboxDownloadsToken: String? = providers.environmentVariable("MAPBOX_DOWNLOADS_TOKEN")
    .orElse(providers.gradleProperty("MAPBOX_DOWNLOADS_TOKEN")).orNull?.takeIf { it.isNotBlank() }

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // libsu (Android Auto engine root helper) is only published on JitPack.
        maven {
            url = uri("https://jitpack.io")
            content { includeGroup("com.github.topjohnwu.libsu") }
        }
        if (mapboxDownloadsToken != null) {
            maven {
                url = uri("https://api.mapbox.com/downloads/v2/releases/maven")
                authentication { create<BasicAuthentication>("basic") }
                credentials {
                    username = "mapbox"
                    password = mapboxDownloadsToken
                }
                content { includeGroupByRegex("com\\.mapbox.*") }
            }
        }
    }
}

rootProject.name = "CarLink"

// The shipped APK: CarLink's screens, the floating switcher and the app wiring.
include(":app")

// Generates the app's baseline and startup profiles and benchmarks them (Macrobenchmark,
// docs/LOW_END_PERFORMANCE.md "Round 2"). Runs on a CarLink emulator; never part of the APK.
include(":baselineprofile")

// The connection backend as a reusable library (detection, sessions, engine adapters, settings).
include(":carlink-core")

// CarPlay engine, imported from DiPlay (git subtree at vendor/diplay).
include(":carplay-shared")
project(":carplay-shared").projectDir = file("vendor/diplay/shared")
include(":carplay-common")
project(":carplay-common").projectDir = file("vendor/diplay/common")

// Android Auto engine, imported from DiAuto (git subtree at vendor/diauto).
include(":androidauto")
project(":androidauto").projectDir = file("vendor/diauto/app")
include(":androidauto-contract")
project(":androidauto-contract").projectDir = file("vendor/diauto/contract")
