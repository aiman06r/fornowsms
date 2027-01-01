package com.dhananjaytech.messages

import android.app.Application
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.testing.DrainedLooper
import com.dhananjaytech.messages.testing.PHONE
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * The round button shows on Messages and Reminders only. The bar must not get wider without it: every tab keeps its
 * size on every page, and the bar stands in the middle where there is no button.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = PHONE, application = Application::class)
class BarWidthTest {
    @get:Rule(order = 0) val drained = DrainedLooper()
    @get:Rule(order = 1) val rule = createComposeRule()

    private val isTab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    /** The tabs of the bottom bar, from the left. A page can have tabs of its own; the bar's are the lowest ones. */
    private fun bar(): List<SemanticsNode> {
        rule.waitForIdle()
        val tabs = rule.onAllNodes(isTab).fetchSemanticsNodes()
        val lowest = tabs.maxOf { it.boundsInRoot.top }
        return tabs.filter { abs(it.boundsInRoot.top - lowest) < 1f }.sortedBy { it.boundsInRoot.left }
    }

    private fun SemanticsNode.name() = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString()

    private fun open(tab: String) {
        val id = bar().first { it.name().startsWith(tab) }.id
        rule.onNode(SemanticsMatcher("the tab $tab") { it.id == id }).performClick()
        rule.waitForIdle()
    }

    @Test
    fun theFourTabsHaveTheSameWidthOnEveryPage() {
        val graph = FakeAppGraph(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), settings = AppSettings(startDone = true))
        rule.setContent { MessagesApp(graph, null) {} }
        val screen = rule.onRoot().fetchSemanticsNode().boundsInRoot.width
        fun widths() = bar().map { it.boundsInRoot.width }
        fun span() = bar().let { Rect(it.first().boundsInRoot.left, 0f, it.last().boundsInRoot.right, 1f) }

        val onMessages = widths()
        val atMessages = span()
        assertEquals(listOf("Messages", "Reminders", "Money", "Settings"), bar().map { it.name().substringBefore(',') })
        // Beside the round button: more room at the end than at the start.
        assertTrue("the bar leaves room for the button", screen - atMessages.right > atMessages.left + 40f)

        for (tab in listOf("Reminders", "Money", "Settings", "Messages")) {
            open(tab)
            val now = widths()
            onMessages.zip(now).forEachIndexed { i, (was, isNow) -> assertEquals("tab $i on $tab", was, isNow, 0.5f) }
            val at = span()
            assertEquals("the width of the bar on $tab", atMessages.width, at.width, 0.5f)
            when (tab) {
                // No button: the bar stands in the middle.
                "Money", "Settings" -> assertEquals("in the middle on $tab", at.left, screen - at.right, 2f)
                // A button (the pencil, the plus of Reminders): the bar is back at its side.
                else -> assertEquals("beside the button on $tab", atMessages.left, at.left, 0.5f)
            }
        }
    }
}
