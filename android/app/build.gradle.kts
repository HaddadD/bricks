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
        versionCode = 8
        versionName = "1.3"

        // For trying the update screen against real releases, never for an upload: a
        // copy that believes it's an older version, and one that skips the day of grace
        // (UpdateCheck.swift's) so a release that just came out counts. See android/README.md.
        //   -Pbricks.testVersionName=1.1.0 -Pbricks.testVersionCode=3 -Pbricks.updateGraceHours=0
        // CI (.github/workflows) numbers every upload itself, so versionCode isn't bumped by hand.
        (findProperty("bricks.versionCode") as String?)?.let { versionCode = it.toInt() }
        (findProperty("bricks.testVersionName") as String?)?.let { versionName = it }
        (findProperty("bricks.testVersionCode") as String?)?.let { versionCode = it.toInt() }
        val graceHours = (findProperty("bricks.updateGraceHours") as String?)?.toLong() ?: 24L
        buildConfigField("long", "UPDATE_GRACE_MILLIS", "${graceHours * 60 * 60 * 1000}L")
    }

    // Two channels, one app: the same application id, so a GitHub copy keeps its game when
    // switching. Each gets its updates from where it came from (ChannelUpdates.kt).
    flavorDimensions += "channel"
    productFlavors {
        // Google Play: updates through Play's In-App Updates. `bundlePlayRelease`.
        create("play") {
            dimension = "channel"
            isDefault = true
            buildConfigField("String", "CHANNEL", "\"play\"")
        }
        // The APK attached to GitHub releases: updates itself from them, so it alone asks
        // to install packages (src/github/AndroidManifest.xml). `assembleGithubRelease`.
        create("github") {
            dimension = "channel"
            buildConfigField("String", "CHANNEL", "\"github\"")
        }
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
// Only the play flavor goes to Google Play: the github one is switched off here, so it
// gets no publish tasks.
play {
    track.set("alpha") // Closed testing
    defaultToAppBundles.set(true)
    releaseStatus.set(com.github.triplet.gradle.androidpublisher.ReleaseStatus.DRAFT)
}
android {
    playConfigs {
        register("github") { enabled.set(false) }
    }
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
    // Google Play Games Services v2: sign-in, achievements, leaderboards, Saved Games, and
    // the server auth code that signs the player in to the worldwide board.
    implementation("com.google.android.gms:play-services-games-v2:22.1.0")
    // Google Play In-App Updates, for the Play build's required updates.
    "playImplementation"("com.google.android.play:app-update-ktx:2.1.0")
    // Play services bring Fragment 1.1, which predates the activity result API Play's
    // update flow reports back through.
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
}
