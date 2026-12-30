import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}
android {
    namespace = "io.github.riquelmechile.clipoteca"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.github.riquelmechile.clipoteca"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1-a1"
        ndk { abiFilters += "arm64-v8a" }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
}
dependencies {
    implementation(project(":core"))
    implementation(libs.serialization)
    implementation(libs.coroutines)
    implementation(platform(libs.compose.bom))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation(libs.activity.compose)
    implementation(libs.media3.transformer)
    implementation(libs.media3.effect)
    implementation(libs.media3.common)
    implementation(libs.media3.muxer)
    implementation(libs.media3.inspector)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation("androidx.exifinterface:exifinterface:1.4.1")
    implementation("androidx.core:core-ktx:1.17.0")
}
val checkNoEspeak by tasks.registering {
    dependsOn("packageRelease")
    val folder = layout.buildDirectory.dir("outputs/apk/release")
    inputs.dir(folder)
    doLast {
        val apks = folder.get().asFile.walkTopDown().filter { it.isFile && it.extension == "apk" }.toList()
        check(apks.isNotEmpty()) { "Release APK not found" }
        val markers = listOf("espeak_", "espeak-ng", "piper_phonemize", "piper-phonemize")
        apks.forEach { apk ->
            ZipFile(apk).use { zip ->
                zip.entries().asSequence().filter { it.name.endsWith(".so") }.forEach { entry ->
                    check(entry.name.startsWith("lib/arm64-v8a/")) { "Unexpected ABI: " + entry.name }
                    val contents = zip.getInputStream(entry).use { it.readBytes() }.toString(Charsets.ISO_8859_1)
                    check(markers.none { contents.contains(it, ignoreCase = true) }) { "Forbidden native marker in " + entry.name }
                }
            }
        }
    }
}
tasks.matching { it.name == "assembleRelease" }.configureEach { finalizedBy(checkNoEspeak) }
