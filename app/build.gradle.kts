import java.net.URI
import java.security.MessageDigest
import java.util.Base64
import org.gradle.api.GradleException

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Official prebuilt V2Ray core (AndroidLibV2rayLite release). Downloaded at build time so that
// the 70 MB binary does not live in git; the SHA-256 pins the exact file.
val libV2rayTag = "v5.57.2"
val libV2raySha256 = "e2c1ba8a2fbde7daa41158844cd124d083d375ec23f2d525ed315052cfb208b0"
val libV2rayFile = layout.projectDirectory.file("libs/libv2ray.aar")

val downloadLibV2ray = tasks.register("downloadLibV2ray") {
    description = "Downloads libv2ray.aar from the official AndroidLibV2rayLite release."
    outputs.file(libV2rayFile)
    doLast {
        val target = libV2rayFile.asFile
        target.parentFile.mkdirs()
        val url = URI(
            "https://github.com/2dust/AndroidLibV2rayLite/releases/download/$libV2rayTag/libv2ray.aar"
        ).toURL()
        val connection = url.openConnection()
        connection.connectTimeout = 30_000
        connection.readTimeout = 180_000
        connection.getInputStream().use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(target.readBytes())
        val hex = digest.joinToString("") { byte -> "%02x".format(byte) }
        if (!hex.equals(libV2raySha256, ignoreCase = true)) {
            target.delete()
            throw GradleException("libv2ray.aar checksum mismatch: $hex")
        }
    }
}

// The shared debug signing key is kept base64-encoded in the repository so every build
// (local and CI) signs with the same certificate and newer versions install as updates.
val debugKeystoreFile = layout.buildDirectory.file("signing/debug.keystore")

val prepareDebugKeystore = tasks.register("prepareDebugKeystore") {
    description = "Decodes signing/debug.keystore.b64 into the build directory."
    val source = rootProject.layout.projectDirectory.file("signing/debug.keystore.b64")
    inputs.file(source)
    outputs.file(debugKeystoreFile)
    doLast {
        val target = debugKeystoreFile.get().asFile
        target.parentFile.mkdirs()
        val text = source.asFile.readText().filterNot { it.isWhitespace() }
        target.writeBytes(Base64.getDecoder().decode(text))
    }
}

android {
    namespace = "ir.familyroute.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "ir.familyroute.app"
        minSdk = 21
        targetSdk = 34
        versionCode = 13
        versionName = "1.4.6"
        ndk {
            // One universal APK for every device: armeabi-v7a covers old 32-bit
            // phones, arm64-v8a modern ones, x86/x86_64 emulators and tablets.
            abiFilters.addAll(listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64"))
        }
    }

    // Load aligned native libraries directly from the APK on Android 6+.
    // Android 5 still extracts them during installation.
    packaging.jniLibs.useLegacyPackaging = false

    signingConfigs {
        create("sharedDebug") {
            enableV1Signing = true
            enableV2Signing = true
            storeFile = debugKeystoreFile.get().asFile
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("sharedDebug")
        }
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

tasks.configureEach {
    if (name == "preBuild" || name.contains("AarMetadata") || name.startsWith("compile") || name.startsWith("merge")) {
        dependsOn(downloadLibV2ray)
    }
    if (name == "preBuild" || name.startsWith("validateSigning")) {
        dependsOn(prepareDebugKeystore)
    }
}

dependencies {
    implementation(files("libs/libv2ray.aar"))
}
