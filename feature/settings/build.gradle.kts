plugins { id("messages.feature") }

android {
    namespace = "com.dhananjaytech.messages.settings"
    buildFeatures { buildConfig = true }
    // For the list of licences.
    defaultConfig { buildConfigField("boolean", "GOOGLE", withGoogle().toString()) }
}
