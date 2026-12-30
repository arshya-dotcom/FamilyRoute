import java.util.Base64

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The same shared debug key as :app, so this tiny APK goes through exactly the same
// signing path as FamilyRoute.apk. If it installs, the device accepts our signature.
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
    namespace = "ir.familyroute.installtest"
    compileSdk = 35

    defaultConfig {
        applicationId = "ir.familyroute.installtest"
        minSdk = 21
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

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
    if (name == "preBuild" || name.startsWith("validateSigning")) {
        dependsOn(prepareDebugKeystore)
    }
}
