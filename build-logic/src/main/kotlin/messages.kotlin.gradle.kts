// Pure Kotlin module: no Android types, fast JVM tests.
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins { id("org.jetbrains.kotlin.jvm") }

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    testImplementation(lib("junit"))
    testImplementation(lib("kotlin-test-junit"))
    testImplementation(lib("kotlinx-coroutines-test"))
}
