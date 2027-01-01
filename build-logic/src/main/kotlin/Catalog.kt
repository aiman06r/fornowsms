import org.gradle.api.Project
import org.gradle.api.artifacts.MinimalExternalModuleDependency
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.provider.Provider

/** `lib("androidx-core-ktx")` reads gradle/libs.versions.toml from a convention plugin. */
fun Project.lib(alias: String): Provider<MinimalExternalModuleDependency> =
    extensions.getByType(VersionCatalogsExtension::class.java).named("libs").findLibrary(alias).get()
