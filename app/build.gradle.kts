plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val PHONE = "arm64-v8a"
val EMULATOR = "x86_64"

android {
    namespace = "app.tacet.chat"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "app.tacet.chat"
        minSdk = 36
        targetSdk = 37
        versionCode = 8
        versionName = "0.9.1"
        manifestPlaceholders["label"] = "@string/app_name"
        testInstrumentationRunner = "app.tacet.chat.EmulatorTests"
    }

    buildTypes {
        debug {
            // Lets a test build and the later release build live side by side.
            applicationIdSuffix = ".debug"
            manifestPlaceholders["label"] = "Tacet (test)"
            ndk.abiFilters += listOf(PHONE, EMULATOR)
        }
        release {
            // Signed afterwards, by GitHub or tools/sign_release.sh, so that no build file ever needs the password.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // The app says nothing about the repository it was built from.
            vcsInfo.include = false
            // Tinfoil's checker takes 20 MB for each kind of processor, so the emulator's comes along only on request.
            ndk.abiFilters += if (providers.gradleProperty("emulator").isPresent) listOf(PHONE, EMULATOR) else listOf(PHONE)
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    // Libraries stay exactly as their authors have published them. Otherwise the app would differ from computer to computer.
    packaging.jniLibs.keepDebugSymbols += "**/*.so"

    // Tables for a signature method that nothing here uses. They come with Tinfoil's library.
    packaging.resources.excludes += "org/bouncycastle/pqc/crypto/picnic/**"

    // A list of all libraries that only Google can read. It is for the Play Store.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    testOptions {
        // OkHttp calls a few Android functions that do not exist in tests on the computer.
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.activity.compose)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui)
    implementation(libs.coroutines.android)
    implementation(libs.datastore.preferences)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.okhttp)
    implementation(libs.serialization.json)
    implementation(libs.sqlcipher)
    implementation(libs.sqlite)
    implementation(libs.tinfoil)

    testImplementation(libs.junit)
    androidTestImplementation(libs.junit)
}
