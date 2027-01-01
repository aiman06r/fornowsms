plugins {
    id("messages.android.library")
    id("com.google.devtools.ksp")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.dhananjaytech.messages.data"
    // BenchTest takes minutes, so it runs only when asked: `-Pmessages.bench … --tests '*BenchTest.small'`.
    val bench = providers.gradleProperty("messages.bench").isPresent
    testOptions {
        unitTests.all {
            it.inputs.dir("../intel/src/test/resources/exam").withPathSensitivity(PathSensitivity.RELATIVE)
            it.systemProperty("messages.bench", bench)
            if (bench) {
                // The memory is fixed, so that collections do not blur the times.
                it.maxHeapSize = "3g"
                it.jvmArgs("-Xms3g", "-Xmn2g", "-XX:+UseParallelGC")
            }
        }
    }
}

// Room writes the database layout of each version here; commit the files.
ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    api(project(":core:model"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.room.paging)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.paging.runtime)
    implementation(libs.androidx.datastore)
    implementation(libs.androidx.work.runtime)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.androidx.work.testing)
    testImplementation("androidx.paging:paging-testing:${libs.versions.paging.get()}")
    testImplementation("androidx.test:core:1.6.1")
}
