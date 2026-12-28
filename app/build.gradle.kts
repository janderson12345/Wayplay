plugins {
    id("com.android.application")
}

android {
    namespace = "com.jaylynnconsulting.videoplayer"
    compileSdk = 36
    // (The version already installed on the PC that builds the app.)
    buildToolsVersion = "37.0.0"

    defaultConfig {
        // The name on Google Play: permanent once uploaded.
        applicationId = "com.jaylynnconsulting.wayplay"
        minSdk = 29          // Android 10+ on the phone; Android Auto's parked apps need Android 15+
        targetSdk = 36
        // release.ps1 passes the number (-PversionCode=...): Google Play refuses one it has already had.
        versionCode = providers.gradleProperty("versionCode").orNull?.toInt() ?: 1
        versionName = "0.1"
    }

    buildFeatures { buildConfig = true }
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

dependencies {
	implementation("androidx.car.app:app:1.8.0")
	implementation("androidx.car.app:app-projected:1.8.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.media3:media3-exoplayer:1.11.2")
    implementation("androidx.media3:media3-datasource-okhttp:1.11.2")   // so the sign-in can stay behind on a redirect
    implementation("androidx.media3:media3-exoplayer-hls:1.11.2")   // what the server converts comes this way
    implementation("androidx.media3:media3-session:1.11.2")
    implementation("androidx.media3:media3-ui:1.11.2")
    implementation("androidx.media:media:1.8.0")
    implementation("org.osmdroid:osmdroid-android:6.1.20")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    constraints {
        // (Media3 asks for an older one, with CVE-2026-102554.)
        implementation("com.google.guava:guava:33.7.2-android")
    }

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20261213")   // Android's own is only a stub in unit tests
}
