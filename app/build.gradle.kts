plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("messages.compose.compiler")
    id("androidx.baselineprofile")
}

// -Pmessages.uiOnly builds the app without the real core modules: screens on dummy data only.
// Use it for UI work while :core:data or :core:telephony do not compile. Never for a release.
val uiOnly = providers.gradleProperty("messages.uiOnly").isPresent
// :core:ai with the model pack and the LiteRT library is in the app as soon as the pack ml/v10/pack exists.
// -Pmessages.model=off leaves it out; `modelPack` in build-logic has the details.
val withModel = !uiOnly && modelPack() != null

android {
    namespace = "com.dhananjaytech.messages"
    // RealGraph.kt: src/real wires the real repositories; src/uiOnly is a stand-in that needs no real module.
    sourceSets["main"].kotlin.directories.add(if (uiOnly) "src/uiOnly/kotlin" else "src/real/kotlin")
    if (!uiOnly) sourceSets["main"].kotlin.directories.add(if (withModel) "src/model/kotlin" else "src/noModel/kotlin")
    // PlayUpdates.kt: a newer version on Google Play, with Google's library. src/noPlay is a stand-in without it.
    sourceSets["main"].kotlin.directories.add(if (withGoogle()) "src/play/kotlin" else "src/noPlay/kotlin")
    if (withGoogle()) sourceSets["test"].kotlin.directories.add("src/testPlay/kotlin")
    // Tests of what is in src/real.
    if (!uiOnly) sourceSets["test"].kotlin.directories.add("src/testReal/kotlin")
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        applicationId = "com.dhananjaytech.messages"
        minSdk = 26
        targetSdk = 36
        versionCode = 9
        versionName = "0.3.6"
    }
    androidResources {
        localeFilters += listOf("en", "hi", "mr", "gu", "ta", "te", "bn", "kn", "ml", "pa")
    }
    buildTypes {
        release {
            // No signing config here: the user signs the release (see docs/BUILD_PLAN.md).
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // The release build signed with the debug key, only to measure speed and to check R8 on an emulator or a
        // test phone: ./gradlew :app:assemblePreview. Never for the Play Store.
        create("preview") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
        // The preview build with the application id com.dhananjaytech.messages.speed and invented messages in the app's
        // own files (src/phone): to measure speed on a real phone without the SMS role and without any access to the
        // phone's messages. ./gradlew :app:assemblePhone. Never for the Play Store.
        create("phone") {
            initWith(getByName("preview"))
            applicationIdSuffix = ".speed"
            matchingFallbacks += "release"
        }
        // The preview build with an application id of its own, to try it beside the app of Google Play.
        // An update needs the same debug key.
        // Never for the Play Store.
        create("daily") {
            initWith(getByName("preview"))
            applicationIdSuffix = ".daily"
            matchingFallbacks += "release"
        }
    }
    sourceSets["preview"].kotlin.directories.add("src/release/kotlin")
    sourceSets["daily"].kotlin.directories.add("src/release/kotlin")
    sourceSets["phone"].kotlin.directories.add("src/release/kotlin")
    // StandIn.kt of src/real: only the build type "phone" has one.
    if (!uiOnly) listOf("debug", "release", "preview", "daily").forEach { sourceSets[it].kotlin.directories.add("src/noStandIn/kotlin") }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // The app has its own Language page. With a split per language Google Play would send only the languages of the phone.
    bundle { language { enableSplit = false } }
    // The undo texts leave out the number for "one". In some languages "one" is also 0, but UndoBar never shows 0.
    lint { disable += "ImpliedQuantity" }
    buildFeatures { compose = true }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            // Robolectric's SDK 36 sandbox reaches into jdk.internal.access on JDK 17+.
            it.jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED", "--add-opens=java.base/java.io=ALL-UNNAMED")
            it.maxHeapSize = "1536m"
        }
    }
}

// The methods that Android compiles at the installation, and the classes that stand together at the start of the app's code:
// src/main/generated/baselineProfiles, one pair of files for the release and the preview build. docs/build/ARCHITECTURE.md
// ("The start profile") says how to write them again.
baselineProfile {
    mergeIntoMain = true
    dexLayoutOptimization = true
}

/** See `writeLocales` below. The candidates are the languages of `AppLanguage` in `:core:model`. */
abstract class LocalesTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val strings: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val out: DirectoryProperty

    @TaskAction
    fun write() {
        val entry = Regex("""<(?:string|plurals|string-array)\s[^>]*>""")
        val name = Regex("""name="([^"]+)"""")
        fun names(file: File): Set<String> =
            entry.findAll(file.readText()).map { it.value }.filter { "translatable=\"false\"" !in it }.mapNotNull { name.find(it)?.groupValues?.get(1) }.toSet()
        var complete = setOf("hi", "mr", "gu", "ta", "te", "bn", "kn", "ml", "pa")
        // One res folder is one module. A module without texts of its own decides nothing.
        for (files in strings.files.groupBy { it.parentFile.parentFile }.values) {
            val wanted = files.firstOrNull { it.parentFile.name == "values" }?.let(::names).orEmpty()
            if (wanted.isEmpty()) continue
            complete = complete.intersect(files.filter { names(it).containsAll(wanted) }.map { it.parentFile.name.removePrefix("values-") }.toSet())
        }
        val file = out.get().file("xml/locales.xml").asFile
        file.parentFile.mkdirs()
        file.writeText(
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<!-- Written by the task writeLocales of :app. Do not edit. -->\n" +
                "<locale-config xmlns:android=\"http://schemas.android.com/apk/res/android\">\n" +
                (listOf("en") + complete.sorted()).joinToString("") { "    <locale android:name=\"$it\" />\n" } + "</locale-config>\n",
        )
    }
}

// res/xml/locales.xml is written by the build: English, and each language whose strings.xml has every text of every
// module. So Android's "App languages" screen and the Language page never offer a language without words, and a
// language appears by itself when its last file is complete.
val writeLocales = tasks.register<LocalesTask>("writeLocales") {
    strings.from(rootProject.allprojects.map { fileTree(it.projectDir.resolve("src/main/res")) { include("values/strings.xml", "values-*/strings.xml") } })
}
androidComponents {
    onVariants { variant -> variant.sources.res?.addGeneratedSourceDirectory(writeLocales, LocalesTask::out) }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:design"))
    if (!uiOnly) {
        implementation(project(":core:data"))
        implementation(project(":core:telephony"))
        implementation(project(":core:intel"))
        if (withModel) implementation(project(":core:ai"))
        implementation(project(":core:backup"))
        // HostApplication gives WorkManager its configuration.
        implementation(libs.androidx.work.runtime)
    }
    implementation(project(":feature:inbox"))
    implementation(project(":feature:chat"))
    implementation(project(":feature:plan"))
    implementation(project(":feature:look"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:start"))
    // Dummy data. Debug builds only; a release never contains it.
    debugImplementation(project(":core:fake"))

    baselineProfile(project(":baselineprofile"))
    // Compiles the profile on a phone that did not get the app from the Play Store.
    implementation(libs.androidx.profileinstaller)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.kotlinx.serialization.json)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.compose.material3)
    if (withGoogle()) implementation(libs.play.update)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(project(":core:testing"))
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
