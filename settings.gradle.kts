pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
    plugins {
        kotlin("jvm") version "2.2.21"
        kotlin("android") version "2.2.21"
        kotlin("plugin.compose") version "2.2.21"
        id("com.android.application") version "8.13.0"
    }
}
dependencyResolutionManagement {
    repositories { google(); mavenCentral() }
}
rootProject.name = "NaviNow"
include(":core")
// The brain (:core) is plain Kotlin and builds without the Android SDK: ./gradlew :core:test -PcoreOnly
if (!providers.gradleProperty("coreOnly").isPresent) include(":app")
