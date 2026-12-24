plugins {
    alias(libs.plugins.android.application) apply false
    // Also decides which Kotlin version the Android plugin compiles with.
    alias(libs.plugins.kotlin.compose) apply false
}
