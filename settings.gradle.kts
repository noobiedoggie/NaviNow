pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    // Google's mirror of Maven Central comes first: Central itself often throttles build servers.
    repositories { google(); maven("https://maven-central.storage-download.googleapis.com/maven2/"); mavenCentral() }
}
rootProject.name = "NaviNow"
include(":core")
// The brain (:core) is plain Kotlin and builds without the Android SDK: ./gradlew :core:test -PcoreOnly
if (!providers.gradleProperty("coreOnly").isPresent) include(":app")
