plugins {
    id("com.android.application")
}

android {
    namespace = "ir.familyroute.installer"
    compileSdk = 35

    defaultConfig {
        applicationId = "ir.familyroute.installer"
        minSdk = 21
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
