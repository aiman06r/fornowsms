package com.dhananjaytech.messages

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.testing.Compositions
import com.dhananjaytech.messages.testing.DrainedLooper
import com.dhananjaytech.messages.testing.PHONE
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What a page change makes the pages do. Every run of a whole page falls into the few frames of its movement. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = PHONE, application = Application::class)
class PageWorkTest {
    @get:Rule(order = 0) val drained = DrainedLooper()
    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()
    @get:Rule(order = 2) val runs = Compositions()

    private val graph = FakeAppGraph(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), settings = AppSettings(startDone = true))

    @Test fun aPageThatLeavesIsNotDrawnAgainAndANewOneOnlyOnce() {
        open()
        val tabs = listOf("Reminders", "Money", "Settings", "Messages")
        tabs.forEach { tab(it); rule.waitForIdle() }
        var from = tabs.last()
        for (to in tabs) {
            val done = change("$from to $to") { tab(to) }
            assertEquals("$from, which leaves for $to", 0, done.of(from))
            assertEquals("$to, which comes after $from", 1, done.of(to))
            from = to
        }
    }

    @Test fun homeIsNotDrawnAgainWhenAChatOpens() {
        open()
        val opened = change("Messages to a chat") { rule.onAllNodesWithText("Rohan Kulkarni").onFirst().performClick() }
        assertEquals("Home, which leaves", 0, opened.of("Messages"))
        assertEquals("the chat, which comes", 1, opened["ChatScreen"] ?: 0)
        val back = change("a chat to Messages") { rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() } }
        assertEquals("the chat, which leaves", 0, back["ChatScreen"] ?: 0)
        assertEquals("Home, which comes back", 1, back.of("Messages"))
    }

    private fun open() {
        rule.setContent { MessagesApp(graph, null) {} }
        repeat(20) { Thread.sleep(20); rule.waitForIdle() }
    }

    private fun tab(name: String) {
        rule.onNode(hasContentDescription(name, substring = true) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).performClick()
    }

    private fun Map<String, Int>.of(tab: String) = this[if (tab == "Messages") "InboxScreen" else tab + "Screen"] ?: 0

    /** All runs of one page change, frame by frame, so that no frame is left out. */
    private fun change(name: String, tap: () -> Unit): Map<String, Int> {
        rule.mainClock.autoAdvance = false
        runs.take()
        tap()
        val frames = List(60) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle(); Thread.sleep(8); runs.take() }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        println("PAGE CHANGE $name: ${frames.sumOf { it.values.sum() }} runs, ${frames.maxOf { it.values.sum() }} in the fullest frame")
        return frames.flatMap { it.entries }.groupingBy { it.key }.fold(0) { sum, run -> sum + run.value }
    }
}
