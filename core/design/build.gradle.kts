plugins {
    id("messages.android.compose")
    id("messages.screenshots")
}

android { namespace = "com.dhananjaytech.messages.design" }

dependencies {
    api(project(":core:model"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    testImplementation(project(":core:fake"))
}
