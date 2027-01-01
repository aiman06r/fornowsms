// Android library with Compose and Material 3.
plugins {
    id("messages.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
    id("messages.compose.compiler")
}

android { buildFeatures { compose = true } }

dependencies {
    implementation(platform(lib("androidx-compose-bom")))
    implementation(lib("androidx-compose-ui"))
    implementation(lib("androidx-compose-ui-graphics"))
    implementation(lib("androidx-compose-foundation"))
    implementation(lib("androidx-compose-animation"))
    implementation(lib("androidx-compose-material3"))
    implementation(lib("androidx-compose-ui-tooling-preview"))
    debugImplementation(lib("androidx-compose-ui-tooling"))
}
