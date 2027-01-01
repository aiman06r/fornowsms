// Android library: SDK levels and Java level in one place. Kotlin is built into AGP 9.
plugins { id("com.android.library") }

android {
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

dependencies {
    implementation(lib("kotlinx-coroutines-android"))
    testImplementation(lib("junit"))
    testImplementation(lib("kotlin-test-junit"))
    testImplementation(lib("kotlinx-coroutines-test"))
}
