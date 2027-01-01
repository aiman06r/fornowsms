// One screen group. Depends on :core:model and :core:design only; :core:fake for tests. Never on another feature.
plugins {
    id("messages.android.compose")
    id("messages.screenshots")
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:design"))
    testImplementation(project(":core:fake"))

    implementation(lib("androidx-core-ktx"))
    implementation(lib("androidx-activity-compose"))
    implementation(lib("androidx-lifecycle-runtime-compose"))
    implementation(lib("androidx-lifecycle-viewmodel-compose"))
    implementation(lib("androidx-paging-compose"))
}
