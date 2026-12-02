plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.github.triplet.play")
}

android {
    namespace = "ca.wilsonlam.bricks"
    compileSdk = 36

    defaultConfig {
        applicationId = "ca.wilsonlam.bricks"
        minSdk = 26
        targetSdk = 36
        versionCode = 4
        versionName = "1.1.1"
    }

    // The upload key lives outside the repo (~/.keys/bricks-upload.jks, password in the
    // macOS Keychain); android/tools/play.sh passes both in. Without them a release build
    // is simply unsigned. Google Play re-signs with the app signing key it holds.
    val uploadStore = System.getenv("BRICKS_UPLOAD_STORE")
    signingConfigs {
        if (uploadStore != null) {
            create("upload") {
                storeFile = file(uploadStore)
                storePassword = System.getenv("BRICKS_UPLOAD_PASSWORD")
                keyAlias = "upload"
                keyPassword = System.getenv("BRICKS_UPLOAD_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("upload")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    androidResources {
        // Matches the per-app language list in res/xml/locales_config.xml.
        generateLocaleConfig = false
    }
    testOptions {
        unitTests.all { it.testLogging { events("failed"); showStandardStreams = false } }
    }
}

// Google Play uploads (Gradle Play Publisher). Credentials come from the
// ANDROID_PUBLISHER_CREDENTIALS environment variable, which android/tools/play.sh fills
// from ~/.keys/play-bricks.json. Listing text and graphics are in src/main/play.
play {
    track.set("alpha") // Closed testing
    defaultToAppBundles.set(true)
    releaseStatus.set(com.github.triplet.gradle.androidpublisher.ReleaseStatus.DRAFT)
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    // Google Play Games Services v2: sign-in, achievements, leaderboards, Saved Games.
    implementation("com.google.android.gms:play-services-games-v2:22.1.0")
    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
}
