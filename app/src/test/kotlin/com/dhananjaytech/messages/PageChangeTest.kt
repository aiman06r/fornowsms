package com.dhananjaytech.messages

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.DeepLink
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.ThemeMode
import com.dhananjaytech.messages.testing.DrainedLooper
import com.dhananjaytech.messages.testing.PHONE
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The bar belongs to the page: both follow one gesture. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = PHONE, application = Application::class)
class PageChangeTest {
    @get:Rule(order = 0) val drained = DrainedLooper()
    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val graph = FakeAppGraph(scope, settings = AppSettings(startDone = true))

    private fun frames(count: Int) = repeat(count) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }
    private fun barTop() = rule.onNode(hasContentDescription("Money", substring = true) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab), useUnmergedTree = false).fetchSemanticsNode().positionInRoot.y

    @Test fun theBarFollowsTheBackGesture() {
        var link by mutableStateOf<DeepLink?>(null)
        rule.setContent { MessagesApp(graph, link) { link = null } }
        rule.waitForIdle()
        val home = barTop()
        val screen = rule.onRoot().fetchSemanticsNode().size.height
        // A chat: the page for a new message has its own Back, which Android shows no preview for.
        rule.runOnIdle { link = DeepLink.Chat(ConversationId("t2")) }
        rule.waitForIdle()
        assertTrue("gone on a page without a bar: ${barTop()}", barTop() >= screen)
        rule.mainClock.autoAdvance = false
        val back = rule.activity.onBackPressedDispatcher
        rule.runOnUiThread { back.dispatchOnBackStarted(BackEventCompat(0f, 300f, 0f, BackEventCompat.EDGE_LEFT)) }
        // Early in the gesture: the curve of the page change is fast at its start, for the page and for the bar.
        frames(2)
        rule.runOnUiThread { back.dispatchOnBackProgressed(BackEventCompat(60f, 300f, 0.12f, BackEventCompat.EDGE_LEFT)) }
        frames(4)
        val half = barTop()
        assertTrue("on its way with the page: $home $half $screen", half > home + 20f && half < screen)
        // The page under it is composed during the first frames; then nothing moves until the finger does.
        val rests = List(60) { frames(1); barTop() }
        println("bar while the finger rests: $half $rests")
        assertEquals("it waits for the finger: $rests", rests[15], rests.last(), 0.5f)
        assertTrue("still on its way: $rests", rests.last() > home + 20f && rests.last() < screen)
        rule.runOnUiThread { back.dispatchOnBackCancelled() }
        frames(40)
        assertTrue("and goes with a cancelled gesture: ${barTop()}", barTop() >= screen)
    }

    private fun picture(): Bitmap {
        val file = File("build/outputs/roborazzi/page_change_frame.png")
        rule.onRoot().captureRoboImage(file.path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        return BitmapFactory.decodeFile(file.path).also { file.delete() }
    }

    /** The face of the chat travels between its row and the header. It is on the screen in every frame, also when the way is turned round. */
    @Test fun theFaceIsNeverAwayOnItsWay() {
        rule.setContent { MessagesApp(graph, null) {} }
        rule.waitUntil(10_000) { rule.onAllNodesWithText(NAME, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
        val name = rule.onAllNodesWithText(NAME, useUnmergedTree = true).onFirst()
        // The ground of the face, above its letters. No other face has this colour.
        val face = name.fetchSemanticsNode().positionInRoot.let { picture().getPixel((it.x - 33 * rule.density.density).toInt(), (it.y + rule.density.density).toInt()) }
        fun seen(): Int {
            val now = picture()
            val line = IntArray(now.width)
            return (0 until now.height step 2).sumOf { y -> now.getPixels(line, 0, now.width, 0, y, now.width, 1); line.count { near(it, face) } }
        }
        val whole = seen()
        assertTrue("the face was found: $whole", whole > 500)
        rule.mainClock.autoAdvance = false
        fun watch(what: String, count: Int) = repeat(count) { frames(1); seen().let { n -> assertTrue("$what, frame $it: $n of $whole", n > whole / 5) } }

        name.performTouchInput { down(center); advanceEventTime(60); up() }
        watch("opening", 7)
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        watch("turned round", 24)

        name.performTouchInput { down(center); advanceEventTime(60); up() }
        watch("opened", 40)
    }

    /** Home comes back with its rows, not some frames later: the name of the chat flies to its row. */
    @Test fun homeComesBackWithItsRows() {
        rule.setContent { MessagesApp(graph, null) {} }
        fun there(text: String) = rule.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        fun open() {
            rule.waitUntil(10_000) { there(NAME) && there(OTHER) }
            rule.waitForIdle()
            rule.onAllNodesWithText(NAME, useUnmergedTree = true).onFirst().performTouchInput { down(center); advanceEventTime(60); up() }
            rule.waitUntil(10_000) { !there(OTHER) }
            rule.waitForIdle()
        }
        // The first visit reads the new messages, and that changes the list. The second one changes nothing.
        open()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        open()
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        val seen = List(12) { rule.mainClock.advanceTimeByFrame(); there(PINNED) to there(OTHER) }
        assertTrue("Home came back: $seen", seen.any { it.first })
        assertTrue("never without its rows: $seen", seen.all { it.first == it.second })
    }

    private fun near(a: Int, b: Int) = abs(Color.red(a) - Color.red(b)) < 4 && abs(Color.green(a) - Color.green(b)) < 4 && abs(Color.blue(a) - Color.blue(b)) < 4

    @Test fun aNewLookIsWrittenDownOnce() {
        rule.setContent { MessagesApp(graph, null) {} }
        rule.waitForIdle()
        var writes = 0
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == "background") writes++ }
        val memory = rule.activity.getSharedPreferences(ShellMemory::class.java.getDeclaredField("FILE").run { isAccessible = true; get(null) as String }, Context.MODE_PRIVATE)
        memory.registerOnSharedPreferenceChangeListener(listener)
        rule.runOnIdle { scope.launch { graph.settings.update { it.copy(look = it.look.copy(mode = ThemeMode.BLACK)) } } }
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        assertEquals(1, writes)
    }

    private companion object {
        const val NAME = "Rohan Kulkarni"
        const val PINNED = "Aai"
        const val OTHER = "Tata Power"
    }
}
