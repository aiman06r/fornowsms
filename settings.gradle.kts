pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Messages"
include(
    ":app", ":baselineprofile",
    ":core:intel", ":core:model", ":core:fake", ":core:data", ":core:telephony",
    ":core:ai", ":core:backup", ":core:design", ":core:testing", ":core:steady",
    ":feature:inbox", ":feature:chat", ":feature:plan", ":feature:look", ":feature:settings", ":feature:start",
)
