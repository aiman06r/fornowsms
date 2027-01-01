plugins {
    id("messages.kotlin")
    id("org.jetbrains.kotlin.plugin.serialization")
}

dependencies {
    api(project(":core:intel"))
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)
    api(libs.androidx.paging.common)
}
