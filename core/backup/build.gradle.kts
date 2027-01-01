import java.util.Properties

plugins {
    id("messages.android.library")
    id("org.jetbrains.kotlin.plugin.serialization")
}

/**
 * The Android client id from Google Cloud (docs/build/DRIVE_SETUP.md). Empty = the app does not offer Google Drive, and has
 * no internet permission.
 */
val driveClientId: Provider<String> = if (!withGoogle()) providers.provider { "" } else providers
    .fileContents(rootProject.layout.projectDirectory.file("local.properties")).asText.orElse("")
    .map { text -> Properties().apply { load(text.reader()) }.getProperty("drive.clientId", "").filter { it.isLetterOrDigit() || it in ".-" } }

android {
    namespace = "com.dhananjaytech.messages.backup"
    // The sign-in window with Google's library, or a stand-in that needs no library.
    sourceSets {
        named("main") { kotlin.directories.add(if (withGoogle()) "src/google/kotlin" else "src/noGoogle/kotlin") }
        if (withGoogle()) named("test") { kotlin.directories.add("src/testGoogle/kotlin") }
    }
    buildFeatures { buildConfig = true }
    defaultConfig { buildConfigField("String", "DRIVE_CLIENT_ID", "\"${driveClientId.get()}\"") }
    testOptions {
        unitTests.all {
            // Small on purpose: LargeBackupTest proves that 100,000 messages do not need more.
            it.maxHeapSize = "512m"
            it.jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED", "--add-opens=java.base/java.io=ALL-UNNAMED")
        }
    }
}

// Without the Drive backup the app has no internet permission at all.
androidComponents.onVariants { variant ->
    if (withGoogle()) variant.sources.manifests.addStaticManifestFile("src/google/AndroidManifest.xml")
    if (driveClientId.get().isNotEmpty()) variant.sources.manifests.addStaticManifestFile("src/drive/AndroidManifest.xml")
}

dependencies {
    api(project(":core:model"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.work.runtime)
    // Only Google's sign-in window and access token. Drive itself is called with HttpURLConnection.
    if (withGoogle()) implementation(libs.play.services.auth)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.work.testing)
}
