plugins { id("messages.android.library") }

android {
    namespace = "com.dhananjaytech.messages.telephony"
    testOptions {
        unitTests.all {
            // Robolectric's SDK 36 sandbox reaches into jdk.internal.access on JDK 17+.
            it.jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED", "--add-opens=java.base/java.io=ALL-UNNAMED")
            it.maxHeapSize = "1536m"
        }
    }
}

dependencies {
    api(project(":core:model"))
    // Only for texts that a page and a notification share.
    implementation(project(":core:design"))
    implementation(libs.androidx.core.ktx)
    testImplementation(project(":core:fake"))
    testImplementation(libs.robolectric)
}
