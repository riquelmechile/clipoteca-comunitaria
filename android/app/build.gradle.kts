import java.util.zip.ZipFile
import java.net.URI
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}
val sherpaAar = layout.buildDirectory.file("verified/sherpa-onnx-2.0.4.aar")
val sherpaSha = "1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc"
val fetchSherpa = tasks.register("fetchSherpa") {
    outputs.file(sherpaAar)
    outputs.upToDateWhen { false }
    doLast {
        val target = sherpaAar.get().asFile
        fun valid(file: File): Boolean {
            if (!file.isFile || file.length() != 58117176L) return false
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(65536)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) } == sherpaSha
        }
        if (!valid(target)) {
            target.delete()
            target.parentFile.mkdirs()
            val part = File(target.parentFile, target.name + ".part")
            try {
                val connection = URI(
                    "https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar"
                ).toURL().openConnection()
                connection.connectTimeout = 10000
                connection.readTimeout = 30000
                connection.getInputStream().use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(65536)
                        var total = 0L
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            total += n
                            check(total <= 58117176L) { "AAR excede tamaño esperado" }
                            output.write(buffer, 0, n)
                        }
                    }
                }
                check(valid(part)) { "AAR sherpa-onnx: tamaño o SHA-256 incorrecto" }
                check(part.renameTo(target)) { "No se pudo guardar AAR verificado" }
            } finally {
                part.delete()
            }
        }
    }
}

// Qualcomm's QNN headers and HTP runtime libraries for the on-device generator. They are not
// stored in the repository: tools/fetch_qnn.py reads them out of the vendor's public SDK archive,
// checks them against pinned SHA-256 digests and leaves them under the build directory.
val qnnDir = layout.buildDirectory.dir("qnn")
val fetchQnn = tasks.register<Exec>("fetchQnn") {
    val script = rootProject.file("tools/fetch_qnn.py")
    inputs.file(script)
    outputs.dir(qnnDir)
    commandLine("python3", "-I", script.absolutePath, qnnDir.get().asFile.absolutePath)
}
tasks.named("preBuild") { dependsOn(fetchQnn) }

// The Java binding of ONNX Runtime. Maven only has 1.28.0, whose JNI library asks for symbols tagged
// VERS_1.28.0, while the one libonnxruntime.so the app ships (1.28.2, inside sherpa-onnx) tags them
// VERS_1.28.2: Android refuses to load the pair. tools/fetch_onnx_java.py fetches the AAR with a
// pinned SHA-256 and rewrites that one tag.
val onnxJavaAar = layout.buildDirectory.file("verified/onnxruntime-android-1.28.0-vers-1.28.2.aar")
val fetchOnnxJava = tasks.register<Exec>("fetchOnnxJava") {
    val script = rootProject.file("tools/fetch_onnx_java.py")
    inputs.file(script)
    outputs.file(onnxJavaAar)
    commandLine("python3", "-I", script.absolutePath, onnxJavaAar.get().asFile.absolutePath)
}

val buildNumberText = providers.gradleProperty("versionCode")
    .orElse(providers.environmentVariable("GITHUB_RUN_NUMBER"))
    .orElse("1").get()
val buildNumber = requireNotNull(buildNumberText.toIntOrNull()?.takeIf { it > 0 }) {
    "versionCode debe ser un entero positivo: " + buildNumberText
}
val buildName = providers.gradleProperty("versionName").orElse("0.1." + buildNumber).get()
val updatesBase = providers.gradleProperty("updatesUrl")
    .orElse("https://github.com/riquelmechile/clipoteca-comunitaria/releases/download/android/").get()
val updatesUri = URI(updatesBase)
require(
    updatesBase.startsWith("https://") && updatesBase.endsWith("/") &&
        updatesUri.host != null && updatesUri.rawQuery == null && updatesUri.rawFragment == null &&
        updatesUri.userInfo == null && !updatesBase.contains('"') && !updatesBase.contains('\\')
) { "updatesUrl debe ser una URL HTTPS terminada en /" }

android {
    namespace = "io.github.riquelmechile.clipoteca"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.github.riquelmechile.clipoteca"
        minSdk = 26
        targetSdk = 36
        versionCode = buildNumber
        versionName = buildName
        buildConfigField("String", "UPDATES_URL", "\"" + updatesBase + "\"")
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DANDROID_STL=c++_static",
                    "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON",
                    "-DQNN_INCLUDE=" + qnnDir.get().asFile.resolve("include").absolutePath,
                )
            }
        }
    }
    ndkVersion = "27.2.12479018"
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    // A plain path: the files appear when fetchQnn runs, which every build does before preBuild.
    sourceSets["main"].jniLibs.directories.add(qnnDir.get().asFile.resolve("jniLibs").absolutePath)
    packaging {
        // The generator opens the QNN libraries by path and hands their folder to the NPU, so
        // native libraries have to be real files on disk instead of pages inside the APK.
        jniLibs.useLegacyPackaging = true
        // Building native code brings the NDK, and with it the packager would start rewriting
        // the libraries that arrive already built. They ship exactly as their vendors made them.
        jniLibs.keepDebugSymbols += setOf("**/libQnn*.so", "**/libonnxruntime*.so", "**/libsherpa-onnx-jni.so")
        jniLibs.excludes += setOf("**/libsherpa-onnx-c-api.so", "**/libsherpa-onnx-cxx-api.so")
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        release {
            // Sin minificar mientras se descarta R8 como causa de un NullPointerException de ML Kit GenAI.
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
}
dependencies {
    implementation(project(":core"))
    implementation(files(onnxJavaAar).builtBy(fetchOnnxJava))
    implementation(files(sherpaAar).builtBy(fetchSherpa))
    implementation("org.apache.commons:commons-compress:1.28.0")
    implementation(libs.serialization)
    implementation(libs.coroutines)
    implementation("com.google.mlkit:genai-prompt:1.0.0")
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
    implementation("androidx.work:work-runtime-ktx:2.12.0")
}
val checkNoEspeak = tasks.register("checkNoEspeak") {
    dependsOn("packageRelease")
    val folder = layout.buildDirectory.dir("outputs/apk/release")
    inputs.dir(folder)
    doLast {
        val apks = folder.get().asFile.walkTopDown().filter { it.isFile && it.extension == "apk" }.toList()
        check(apks.isNotEmpty()) { "Release APK not found" }
        // 2.0.4 menciona fonemizadores externos en avisos; buscar huellas de la biblioteca real.
        val markers = listOf("espeak-ng-data", "phontab", "phonindex", "phondata", "espeak_ng_", "libespeak")
        apks.forEach { apk ->
            ZipFile(apk).use { zip ->
                val entries = zip.entries().asSequence().toList()
                val natives = entries.filter { it.name.endsWith(".so") }
                check(natives.any { it.name == "lib/arm64-v8a/libsherpa-onnx-jni.so" })
                check(natives.any { it.name == "lib/arm64-v8a/libonnxruntime.so" })
                // With the stock 1.28.0 JNI library the app builds and the visual review dies on the
                // phone with UnsatisfiedLinkError, so the installer is checked for the rebound one.
                val binding = entries.single { it.name == "lib/arm64-v8a/libonnxruntime4j_jni.so" }
                val bindingDigest = MessageDigest.getInstance("SHA-256")
                    .digest(zip.getInputStream(binding).use { it.readBytes() }).joinToString("") { "%02x".format(it) }
                check(bindingDigest == "784122ee634945519cadf68a1a84ed27110ea09900efc2eb1bc6b28bdc69a1c7") {
                    "libonnxruntime4j_jni.so is not the one bound to VERS_1.28.2"
                }
                check(entries.none { entry -> markers.any { entry.name.contains(it, ignoreCase = true) } })
                natives.forEach { entry ->
                    check(entry.name.startsWith("lib/arm64-v8a/")) { "Unexpected ABI: " + entry.name }
                    val contents = zip.getInputStream(entry).use { it.readBytes() }.toString(Charsets.ISO_8859_1)
                    check(markers.none { contents.contains(it, ignoreCase = true) }) { "Forbidden native marker in " + entry.name }
                }
            }
        }
    }
}
tasks.matching { it.name == "assembleRelease" }.configureEach { finalizedBy(checkNoEspeak) }
