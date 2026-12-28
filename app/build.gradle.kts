import java.net.URI
import java.security.MessageDigest

plugins {
    id("com.android.application")
    kotlin("android")
    kotlin("plugin.compose")
}

val sherpaVersion = "2.0.4"
val sherpaSha256 = providers.gradleProperty("sherpaSha256").orNull
val sherpaAar = layout.projectDirectory.file("libs/sherpa-onnx-$sherpaVersion.aar").asFile

// The offline wake word engine, from the official sherpa-onnx release.
if (!sherpaAar.exists()) {
    sherpaAar.parentFile.mkdirs()
    val bytes = URI("https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaVersion/sherpa-onnx-$sherpaVersion.aar").toURL().readBytes()
    val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    logger.lifecycle("sherpa-onnx-$sherpaVersion.aar sha256=$sha")
    require(sherpaSha256.isNullOrBlank() || sherpaSha256 == sha) { "sherpa-onnx checksum mismatch: $sha" }
    sherpaAar.writeBytes(bytes)
}

android {
    namespace = "app.navinow"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.navinow"
        minSdk = 31
        targetSdk = 36
        versionCode = 6
        versionName = "1.4.1"
        androidResources.localeFilters += listOf("fr", "en")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            ndk { abiFilters += "arm64-v8a" }
        }
        // The release, plus the test hooks in src/rehearsal: what the CI emulator runs is what the phone gets.
        create("rehearsal") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            signingConfig = signingConfigs.getByName("debug")
            ndk { abiFilters.clear(); abiFilters += "x86_64" }
        }
    }

    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
    buildFeatures { compose = true }
    androidResources { noCompress += "onnx" }
    packaging { resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "DebugProbesKt.bin", "META-INF/versions/**") }
    // Smaller download: compressed libraries, without the C and C++ interfaces that nothing here uses.
    packaging { jniLibs { useLegacyPackaging = true; excludes += setOf("**/libsherpa-onnx-c-api.so", "**/libsherpa-onnx-cxx-api.so") } }
    lint { checkReleaseBuilds = false }
}

dependencies {
    implementation(project(":core"))
    implementation(files(sherpaAar))
    implementation(platform("androidx.compose:compose-bom:2025.12.00"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.activity:activity-compose:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.savedstate:savedstate-ktx:1.4.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("io.github.kyant0:backdrop:1.0.2")
}
