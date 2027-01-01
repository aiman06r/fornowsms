import org.gradle.api.file.FileCollection
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Internal
import org.gradle.process.CommandLineArgumentProvider
import java.io.File

/** Gives a test process the agent :core:steady, and the folder for its signs of life. */
class Steady(@get:Classpath val agent: FileCollection, @get:Internal val signs: File) : CommandLineArgumentProvider {
    override fun asArguments() = listOf("-javaagent:${agent.singleFile}=$signs")
}
