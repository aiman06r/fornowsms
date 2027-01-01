// The Compose compiler, for every module that draws.
import org.jetbrains.kotlin.compose.compiler.gradle.ComposeCompilerGradlePluginExtension

pluginManager.withPlugin("org.jetbrains.kotlin.plugin.compose") {
    extensions.configure<ComposeCompilerGradlePluginExtension> {
        // Types of modules without Compose that never change after they are made. See the file.
        stabilityConfigurationFiles.add(rootProject.layout.projectDirectory.file("gradle/compose-stable.conf"))
        // -Pmessages.composeReports: which composables can be skipped and which parameters are unstable, in
        // <module>/build/reports/compose. Read the reports of a release or preview build; a debug build says less.
        if (providers.gradleProperty("messages.composeReports").isPresent) {
            reportsDestination.set(layout.buildDirectory.dir("reports/compose"))
            metricsDestination.set(layout.buildDirectory.dir("reports/compose"))
        }
    }
}
