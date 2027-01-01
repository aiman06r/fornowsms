import org.gradle.api.Project

/**
 * False with `-Pmessages.google=off`: a build without Google's libraries. Free software only is a build with
 * `-Pmessages.model=off` as well: the AI model has terms of its own. It has no backup to Google
 * Drive (`:core:backup`) and does not tell about updates on Google Play (`:app`), and none of Google's libraries for them.
 */
fun Project.withGoogle(): Boolean = providers.gradleProperty("messages.google").orNull != "off"
