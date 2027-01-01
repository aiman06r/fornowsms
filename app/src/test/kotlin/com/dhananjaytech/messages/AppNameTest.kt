package com.dhananjaytech.messages

import android.app.Application
import com.dhananjaytech.messages.design.R as DesignR
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The name of the app stands in one place: `name.xml` of `:core:design`. docs/build/NAME.md says how to change it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class AppNameTest {
    private val root = File("..").canonicalFile
    private val place = File(root, "core/design/src/main/res/values/name.xml")
    private val name = Regex("""name="app_name"[^>]*>([^<]+)<""").find(place.readText())!!.groupValues[1]

    /** The texts and the code of every module, without tests and build output. */
    private val sources = listOf("app", "core", "feature").flatMap { part ->
        File(root, part).walk().onEnter { it.name !in setOf("build", "androidTest", "generated", "assets", "schemas") && !it.name.startsWith("test") }
            .filter { it.extension in setOf("xml", "kt") }.toList()
    }

    @Test fun noTextAndNoCodeWritesTheNameDirectly() {
        assertTrue("only ${sources.size} files found", sources.size > 300)
        // The older names stay forbidden.
        val names = setOf("DT Messages", "Sandesh", name).map { Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(it) + "(?![\\p{L}\\p{N}])") }
        val direct = sources.filter { it != place }.filter { file -> file.readText().let { text -> names.any { it.containsMatchIn(text) } } }
        assertEquals(emptyList<File>(), direct)
        assertEquals(listOf(place), sources.filter { "name=\"app_name\"" in it.readText() })
    }

    @Test fun theLauncherShowsTheName() {
        val app = RuntimeEnvironment.getApplication()
        assertEquals(name, app.applicationInfo.loadLabel(app.packageManager).toString())
        assertEquals(name, app.getString(DesignR.string.app_name))
    }

    /** tools/rename.py changes them together. The public repository does not have all of them. */
    @Test fun theDocumentsHaveTheSameName() {
        val documents = listOf("README.md", "PRIVACY.md", "store/LISTING.md", "store/feature.svg", "tools/publish.py", "tools/emulator/phase-store.sh")
        documents.map { File(root, it) }.filter { it.exists() }.forEach { assertTrue("$it", name in it.readText()) }
    }
}
