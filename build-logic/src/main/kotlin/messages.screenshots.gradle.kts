// JVM screenshot tests: Robolectric draws the screen, Roborazzi writes the PNG. No emulator.
// Record: ./gradlew :feature:inbox:recordRoborazziDebug  ->  <module>/build/outputs/roborazzi/*.png
import com.android.build.api.dsl.LibraryExtension

plugins {
    id("com.android.library")
    id("io.github.takahirom.roborazzi")
}

extensions.configure<LibraryExtension> {
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            // Robolectric's SDK 36 sandbox reaches into jdk.internal.access on JDK 17+.
            it.jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED", "--add-opens=java.base/java.io=ALL-UNNAMED")
            it.maxHeapSize = "1536m"
        }
    }
}

dependencies {
    "testImplementation"(project(":core:testing"))
    "debugImplementation"(platform(lib("androidx-compose-bom")))
    "debugImplementation"(lib("androidx-compose-ui-test-manifest"))
}
