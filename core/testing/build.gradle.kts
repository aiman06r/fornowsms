// Test helper only: the shared screenshot base class. Nothing here ships in the app.
plugins {
    id("messages.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
}

android { namespace = "com.dhananjaytech.messages.testing" }

dependencies {
    api(libs.junit)
    api(libs.robolectric)
    api(libs.roborazzi)
    api(libs.roborazzi.compose)
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.ui.test.junit4)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
}
