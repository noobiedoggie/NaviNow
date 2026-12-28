// The Android plugin is only needed by :app. Without it, :core builds anywhere (see settings.gradle.kts).
buildscript {
    val coreOnly = providers.gradleProperty("coreOnly").isPresent
    repositories { if (!coreOnly) google(); maven("https://maven-central.storage-download.googleapis.com/maven2/"); mavenCentral() }
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.2.21")
        if (!coreOnly) {
            classpath("org.jetbrains.kotlin:compose-compiler-gradle-plugin:2.2.21")
            classpath("com.android.tools.build:gradle:8.13.0")
        }
    }
}
