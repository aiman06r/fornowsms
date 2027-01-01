package com.dhananjaytech.messages.inbox

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import com.dhananjaytech.messages.model.ConversationId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which chat the app may read before a tap ends, and when it hears that no chat opens. */
class TouchAheadTest : Stage() {
    private val told = mutableListOf<ConversationId?>()
    private val watched = InboxNav(nav.openChat, nav.openMessage, nav.openSearch, nav.newMessage, nav.openArchive, nav.openStarred, nav.openBin, nav.editReminder, nav.openTabs, touchChat = { told += it })

    private fun touch(row: String = "Rohan Kulkarni", what: TouchInjectionScope.() -> Unit) {
        rule.onNodeWithText(row, useUnmergedTree = true).performTouchInput(what)
        rule.waitForIdle()
    }

    /** The row's own chat is what a tap on it opens. */
    private fun chat(): ConversationId = ConversationId(opened.last { it.startsWith("chat ") }.removePrefix("chat "))

    @Test fun aTapTellsItsChatWhileTheFingerIsDown() {
        home(nav = watched)
        touch { down(center) }
        rule.mainClock.advanceTimeBy(60)
        val early = told.toList()
        assertEquals("the chat opened before the finger went up", emptyList<String>(), opened)
        touch { up() }
        assertEquals(listOf(chat()), early)
        assertEquals("a tap is not taken back", early, told)
    }

    @Test fun aShortTapTellsItsChatWhenItEnds() {
        home(nav = watched)
        touch { down(center); advanceEventTime(8); up() }
        assertEquals(listOf(chat()), told.toList())
    }

    @Test fun aScrollTellsNothing() {
        home(nav = watched)
        touch { down(center); repeat(8) { moveBy(Offset(0f, -40f), 8) }; up() }
        assertEquals(emptyList<ConversationId?>(), told)
        assertEquals(emptyList<String>(), opened)
    }

    @Test fun aScrollThatBeginsLateTakesTheChatBack() {
        home(nav = watched)
        touch { down(center); advanceEventTime(120); repeat(8) { moveBy(Offset(0f, -40f), 8) }; up() }
        assertEquals("$told", 2, told.size)
        assertTrue("$told", told[0] != null && told[1] == null)
        assertEquals(emptyList<String>(), opened)
    }

    @Test fun aHoldTakesTheChatBackAndPickingTellsNothing() {
        home(nav = watched)
        touch { down(center); advanceEventTime(900); up() }
        assertEquals("$told", 2, told.size)
        assertTrue("$told", told[0] != null && told[1] == null)
        awaitPicking()
        touch { down(center); advanceEventTime(60); up() }
        assertEquals("$told", 2, told.size)
        assertEquals(emptyList<String>(), opened)
    }
}
