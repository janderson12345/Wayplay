plugins {
    id("com.android.application")
}

android {
    namespace = "com.jaylynnconsulting.youtubeplayer"
    compileSdk = 36
    // (The version already installed on the PC that builds the app.)
    buildToolsVersion = "37.0.0"

    defaultConfig {
        // The name on Google Play: permanent once uploaded.
        applicationId = "com.jaylynnconsulting.youtubeplayer"
        minSdk = 29          // Android 10+ on the phone; Android Auto's parked apps need Android 15+
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
    }

    buildTypes {
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // (CI runs the full lint; the release one crashes on a PC that has the android-37.0 platform.)
    lint { checkReleaseBuilds = false }
}
