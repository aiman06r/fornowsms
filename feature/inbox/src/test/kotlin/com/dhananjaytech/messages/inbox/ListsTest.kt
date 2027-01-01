package com.dhananjaytech.messages.inbox

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.paging.PagingData
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.Folder
import com.dhananjaytech.messages.model.SearchHit
import com.dhananjaytech.messages.model.SearchQuery
import com.dhananjaytech.messages.model.SearchRepository
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ListsTest : Stage() {
    @Test fun aWordIsFoundOpenedAndRemembered() {
        val graph = graph()
        show { SearchScreen(graph, list) }
        rule.onNode(hasSetTextAction()).performTextInput("cake")
        await("1 message")
        rule.onNode(hasContentDescription("Can you bring a cake", substring = true)).performClick()
        assertEquals(listOf("chat t2 m2e"), opened)
        assertEquals(listOf("cake"), runBlocking { graph.search.recent.first() })
    }

    /** Nobody waits for a pause in typing, and the search for "ca" stops when "cak" is asked. */
    @Test fun everyLetterIsAskedAndOlderSearchesStop() {
        val base = graph()
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
        val open = java.util.concurrent.CopyOnWriteArrayList<String>()
        val slow = object : SearchRepository by base.search {
            override fun search(query: SearchQuery): Flow<PagingData<SearchHit>> = flow<PagingData<SearchHit>> { asked += query.text; open += query.text; awaitCancellation() }.onCompletion { open -= query.text }
        }
        show { SearchScreen(object : AppGraph by base { override val search: SearchRepository = slow }, list) }
        rule.mainClock.autoAdvance = false
        val began = rule.mainClock.currentTime
        // A letter reaches the results in a few frames. The real time is for a busy machine and plays no role.
        "cake".forEachIndexed { i, letter ->
            rule.onNode(hasSetTextAction()).performTextInput(letter.toString())
            rule.waitForIdle()
            var tries = 0
            while ("cake".take(i + 1) !in open && tries++ < 200) {
                if (tries % 40 == 0) rule.mainClock.advanceTimeByFrame()
                rule.waitForIdle()
                Thread.sleep(5)
            }
            assertTrue("not asked: ${"cake".take(i + 1)}", "cake".take(i + 1) in open)
        }
        assertTrue("no pause", rule.mainClock.currentTime - began < 4 * 5 * 17)
        assertEquals(listOf("c", "ca", "cak", "cake"), asked)
        assertEquals(listOf("cake"), open)
    }

    @Test fun filtersWorkAloneAndTogether() {
        show { SearchScreen(graph(), list) }
        rule.waitForIdle()
        text("Amount").performClick()
        shoot("search_amount_limits")
        text("Up to ₹100").assertExists()
        text("At least ₹10,000").performClick()
        await("ICICI Bank", true)
        text("Date").performClick()
        await("Last 7 days")
        text("Today").performClick()
        await("Nothing found")
        text("Remove filters").performClick()
        await("Suggestions")
    }

    @Test fun oneCompanyFindsCodesAndArchivedPaymentsTogether() {
        val graph = graph()
        graph.does(ConversationAction.ARCHIVE, "t3")
        show { SearchScreen(graph, list) }
        text("Person").performClick()
        await("Amazon")
        val inPicker = hasAnyAncestor(isDialog())
        rule.onNode(hasSetTextAction() and inPicker).performTextInput("HDFC")
        awaitGone("Amazon")
        rule.waitForIdle()
        shoot("search_company")
        // The search suggestions behind the sheet also include HDFC Bank.
        rule.onNode(hasText("HDFC Bank") and inPicker).performClick()
        await("DMART", true)
        await("MYNTRA", true)
    }

    @Test fun aPersonAloneIsAQuestion() {
        show { SearchScreen(graph(), list) }
        rule.waitForIdle()
        text("Person").performClick()
        await("Name or number")
        await("Amazon")
        rule.onAllNodes(hasSetTextAction()).let { it[it.fetchSemanticsNodes().lastIndex].performTextInput("Aai") }
        awaitGone("Amazon")
        rule.onAllNodesWithText("Aai").let { it[it.fetchSemanticsNodes().lastIndex].performClick() }
        await("6 messages")
    }

    @Test fun theArchiveGivesAChatBack() {
        val graph = graph()
        graph.does(ConversationAction.ARCHIVE, "t5")
        show { ArchiveScreen(graph, list) }
        await("Rohan Kulkarni", true)
        text("Unarchive").performClick()
        await("Nothing archived")
        assertTrue("t5" in graph.ids())
    }

    @Test fun aStarCanBeTakenAway() {
        show { StarredScreen(graph(), list) }
        await("Neha Joshi", true)
        say("Remove star, Neha Joshi").performClick()
        await("Nothing starred")
    }

    @Test fun theBinAsksBeforeItIsEmptied() {
        val graph = graph()
        graph.does(ConversationAction.DELETE, "t5", "t12")
        show { BinScreen(graph, list) }
        await("Swiggy", true)
        text("Empty the bin").performClick()
        await("Empty the bin?")
        text("Cancel").performClick()
        rule.waitForIdle()
        assertEquals(2, graph.ids(Folder.BIN).size)
        text("Empty the bin").performClick()
        await("Empty the bin?")
        rule.onAllNodesWithText("Empty the bin").let { it[it.fetchSemanticsNodes().lastIndex].performClick() }
        await("The bin is empty")
    }

    @Test fun theBinCountsTheDaysOfTheSetting() {
        val graph = graph(Proto.copy(bin = Proto.bin.copy(keepDays = 7)))
        graph.does(ConversationAction.DELETE, "t5")
        show { BinScreen(graph, list) }
        await("7 days left", true)
        runBlocking { graph.settings.update { it.copy(bin = it.bin.copy(keepDays = 15)) } }
        await("15 days left", true)
    }

    @Test fun aDeletedChatCanBeReadAndRestored() {
        val graph = graph()
        graph.does(ConversationAction.DELETE, "t5")
        show { BinScreen(graph, list) }
        await("Rohan Kulkarni", true)
        rule.onNodeWithText("Rohan Kulkarni", useUnmergedTree = true).performClick()
        await("Sent you the final deck. Can you check slide 7 before Monday?")
        rule.onAllNodesWithText("Restore").let { it[it.fetchSemanticsNodes().lastIndex].performClick() }
        await("The bin is empty")
        assertTrue("t5" in graph.ids())
    }

    @Test fun severalChatsLeaveTheArchiveTogether() {
        val graph = graph()
        graph.does(ConversationAction.ARCHIVE, "t5", "t12")
        show { ArchiveScreen(graph, list) }
        await("Swiggy", true)
        rule.onNodeWithText("Swiggy", useUnmergedTree = true).performTouchInput { longClick() }
        await("All 2")
        text("All 2").performClick()
        await("2 selected")
        text("Unarchive").performClick()
        await("Nothing archived")
    }
}
