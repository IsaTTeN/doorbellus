import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ktlint)
}

// Release signing: keystore.properties lives in the project root and is never
// committed. Without it, release builds are simply left unsigned.
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) keystorePropertiesFile.inputStream().use { load(it) }
}

android {
    namespace = "io.github.isatten.doorbellus"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        // Permanent on Google Play: never change.
        applicationId = "io.github.isatten.doorbellus"
        minSdk = 28
        targetSdk = 37
        versionCode = 10
        versionName = "1.0.0"

        // PJSIP is only built for arm64 (third_party/pjsip/build-android.sh, ABIS).
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    signingConfigs {
        // Shared debug key, committed on purpose: not a secret, only for test builds
        // (Play never accepts it). Same key on every PC and in CI, so test APKs from
        // anyone install over each other without uninstalling.
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (keystorePropertiesFile.exists()) {
            create("release") {
                storeFile = file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    // Every language in every install: the app's language can be chosen in Settings
    // (#75), and Play would otherwise deliver only the phone's languages from the bundle.
    bundle {
        language {
            enableSplit = false
        }
    }
}

dependencies {
    implementation(project(":pjsip"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.telecom)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.rtsp)
    implementation(libs.androidx.media3.ui)
    implementation(libs.androidx.datastore.preferences)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
}

// Code style: rules live in .editorconfig (shared with Android Studio).
// `./gradlew ktlintFormat` fixes what it can; CI runs `ktlintCheck`.
ktlint {
    version.set(libs.versions.ktlint.get())
    verbose.set(true)
}
