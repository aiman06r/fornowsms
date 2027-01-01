plugins { `kotlin-dsl` }

dependencies {
    implementation(libs.plugin.android)
    implementation(libs.plugin.kotlin)
    implementation(libs.plugin.compose)
    implementation(libs.plugin.serialization)
    implementation(libs.plugin.ksp)
    implementation(libs.plugin.roborazzi)
    implementation(libs.plugin.baselineprofile)
}
