plugins { id("messages.android.library") }

// The pack that goes into the app (see `modelPack` in build-logic). Without one this module still compiles and is
// tested, with the test pack; then :app does not use the module.
val packFolder = modelPack() ?: rootProject.file("ml/v10/pack-test")
val packTask = tasks.register<PackTask>("pack") { pack.set(packFolder) }
// The test pack with the optional limits that it does not have, for LimitsTest.
val limitsPack = tasks.register<Sync>("limitsPack") {
    from(rootProject.file("ml/v10/pack-test"))
    into(layout.buildDirectory.dir("limits-pack"))
    filesMatching("labels.json") { filter { line -> line.replace("\"trust\": {", "\"trust\": { \"unscam\": 0.95, \"pay_bare\": 0.9, \"scam_phone\": 0.81, \"scam_new\": 0.82, \"scam_known\": 0.96, \"pay_way\": 0.83, \"pay_proof\": 0.84, \"pay_doubt\": 0.5,") } }
}
val limitsTask = tasks.register<PackTask>("packWithLimits") {
    pack.fileProvider(limitsPack.map { it.destinationDir })
    out = layout.buildDirectory.dir("limits")
}
val casesTask = tasks.register<CasesTask>("cases") { from.from(packFolder.resolve("cases.json"), packFolder.resolve("decode_cases.json")) }

android {
    namespace = "com.dhananjaytech.messages.ai"
    defaultConfig { testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
    sourceSets { for (name in listOf("test", "androidTest")) named(name) { kotlin.directories.add("src/sharedTest/kotlin") } }
    testOptions {
        unitTests.all {
            val packed = packTask.flatMap { task -> task.out }
            val cases = casesTask.flatMap { task -> task.out }
            val limits = limitsTask.flatMap { task -> task.out }
            it.inputs.files(packed, cases, limits).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("pack")
            it.jvmArgumentProviders.add { listOf("-Dpack=${packed.get()}/model10", "-Dcases=${cases.get()}", "-Dlimits=${limits.get()}/model10") }
        }
    }
}
androidComponents {
    onVariants {
        it.sources.assets?.addGeneratedSourceDirectory(packTask, PackTask::out)
        it.androidTest?.sources?.assets?.addGeneratedSourceDirectory(casesTask, CasesTask::out)
    }
}

dependencies {
    api(project(":core:intel"))
    implementation(libs.litert)
    testImplementation(libs.kotlinx.serialization.json)
    testImplementation(project(":core:data"))
    androidTestImplementation(libs.kotlinx.serialization.json)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.kotlin.test.junit)
}
