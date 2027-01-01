package com.dhananjaytech.messages.inbox

import android.database.sqlite.SQLiteFullException
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationRepository
import com.dhananjaytech.messages.model.Folder
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderRepository
import com.dhananjaytech.messages.model.SearchRepository
import com.dhananjaytech.messages.model.SettingsRepository
import com.dhananjaytech.messages.model.SimFilter
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.HomeSectionKind
import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

private const val FULL = "The phone is full, so nothing was changed"

/** Settings and database throw when the phone is full. The app stays open, changes nothing and says so. */
class FullPhoneTest : Stage() {
    private fun full(graph: AppGraph): AppGraph = object : AppGraph by graph {
        override val settings = object : SettingsRepository by graph.settings {
            override suspend fun update(change: (AppSettings) -> AppSettings) = throw IOException("No space left on device")
        }
        override val conversations = object : ConversationRepository by graph.conversations {
            override suspend fun apply(ids: Set<ConversationId>, action: ConversationAction) = throw SQLiteFullException("database or disk is full")
            override suspend fun apply(ids: Set<ConversationId>, action: ConversationAction, sim: SimFilter) = apply(ids, action)
        }
        override val reminders = object : ReminderRepository by graph.reminders {
            override suspend fun setDone(id: ReminderId, done: Boolean) = throw SQLiteFullException("database or disk is full")
        }
        override val search = object : SearchRepository by graph.search {
            override suspend fun clearRecent() = throw SQLiteFullException("database or disk is full")
        }
    }

    @Test fun aSwipedMessageComesBack() {
        val graph = graph()
        home(full(graph), Moving)
        rule.onAllNodesWithText("Rohan Kulkarni", useUnmergedTree = true).onFirst().performTouchInput { swipe(Offset(500f, 10f), Offset(-150f, 10f), 250) }
        await(FULL)
        assertTrue("t5" in graph.ids())
        await("Rohan Kulkarni", true)
    }

    @Test @Config(qualifiers = "en-rIN-w900dp-h1700dp-xhdpi") fun aBillIsNotShownAsPaid() {
        val graph = graph()
        home(full(graph), Moving)
        val before = rule.onAllNodesWithText("Mark as paid").fetchSemanticsNodes().size
        rule.onAllNodesWithText("Mark as paid")[0].performClick()
        await(FULL)
        shoot("phone_full")
        assertFalse(runBlocking { graph.reminders.reminder(ReminderId("r1")).first()!!.done })
        assertEquals(before, rule.onAllNodesWithText("Mark as paid").fetchSemanticsNodes().size)
    }

    @Test @Config(qualifiers = "en-rIN-w900dp-h1700dp-xhdpi") fun aSectionIsNotShownAsHidden() {
        val graph = graph()
        home(full(graph))
        rule.onAllNodesWithText("Tata Power", useUnmergedTree = true).onFirst().performTouchInput { longClick() }
        await("Hide")
        text("Hide").performClick()
        await(FULL)
        assertTrue(rule.onAllNodes(hasText(" hidden", substring = true)).fetchSemanticsNodes().isEmpty())
        assertTrue(graph.settings.settings.value.home.sections.first { it.kind == HomeSectionKind.BILLS }.on)
    }

    @Test fun theArchiveKeepsItsChat() {
        val graph = graph()
        graph.does(ConversationAction.ARCHIVE, "t5")
        show { ArchiveScreen(full(graph), list) }
        await("Rohan Kulkarni", true)
        text("Unarchive").performClick()
        await(FULL)
        assertTrue("t5" in graph.ids(Folder.ARCHIVE))
    }

    @Test fun theLastSearchesStay() {
        val graph = graph()
        runBlocking { graph.search.remember("cake") }
        show { SearchScreen(full(graph), list) }
        await("cake")
        text("Clear").performClick()
        await(FULL)
        assertTrue(rule.onAllNodes(hasText("cake") or hasContentDescription("cake")).fetchSemanticsNodes().isNotEmpty())
    }
}
