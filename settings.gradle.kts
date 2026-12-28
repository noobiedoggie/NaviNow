pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositories { google(); mavenCentral() }
}
rootProject.name = "NaviNow"
include(":core")
// The brain (:core) is plain Kotlin and builds without the Android SDK: ./gradlew :core:test -PcoreOnly
if (!providers.gradleProperty("coreOnly").isPresent) include(":app")
