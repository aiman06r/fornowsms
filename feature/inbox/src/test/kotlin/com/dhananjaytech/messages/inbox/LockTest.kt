package com.dhananjaytech.messages.inbox

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.performTextReplacement
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.fake.FakeData
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.SendRequest
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.HomeSectionKind
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import com.dhananjaytech.messages.model.settings.SectionSize
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

private const val TALL = "en-rIN-w1200dp-h2600dp-xhdpi"

/** What a closed lock must hide on every page of this module: each lock alone, in pairs, and all three. */
@Config(qualifiers = TALL)
class LockTest : Stage() {
    private val money = LockScope.MONEY
    private val chats = LockScope.CHOSEN_CHATS
    private val app = LockScope.WHOLE_APP

    /** The code, a bill, a friend, a parcel with a code, and a trip. */
    private val chosen = setOf("t1", "t4", "t5", "t6", "t7").map(::ConversationId).toSet()

    private val chatWords = listOf("482 916", "482916", "4 8 2 9 1 6", "Myntra", "Due 28 Dec", "2,084", "final deck", "6071", "6 0 7 1", "Desk lamp", "Mumbai", "C2 41", "Deccan")
    private val moneyWords = listOf("1,856", "DMart", "2,084", "14,320", "716", "2,499", "92,500", "Salary", "1,73,144", "1,18,240", "799", "1,640")

    private fun locked(vararg parts: LockScope): FakeAppGraph {
        val sections = listOf(HomeSectionKind.REMINDERS, HomeSectionKind.BALANCES, HomeSectionKind.UNREAD).fold(Proto) { s, kind -> s.section(kind, size = SectionSize.LARGE) }
        return graph(sections.with(*parts))
    }
    private fun AppSettings.with(vararg parts: LockScope) = copy(lock = parts.fold(LockSettings(chats = chosen)) { l, part -> l.with(part, true) })

    /** Every word on the screen, and every word that TalkBack would say. */
    private fun words(): String = rule.onAllNodes(SemanticsMatcher("any") { true }, useUnmergedTree = true).fetchSemanticsNodes().flatMap { node ->
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    }.joinToString("\n")

    private fun hidden(list: List<String>, on: String) = words().let { all -> list.forEach { assertFalse("\"$it\" is shown $on", it in all) } }
    /** Words come from the background, so they may need a moment. A lock may not take one: see [hidden]. */
    private fun shown(list: List<String>, on: String) {
        runCatching { rule.waitUntil(8_000) { words().let { all -> list.all { it in all } } } }
        words().let { all -> list.forEach { assertTrue("\"$it\" is missing $on", it in all) } }
    }

    private fun check(vararg parts: LockScope) {
        val graph = locked(*parts)
        home(graph)
        // Open: everything is there.
        shown(listOf("482 916", "2,084", "final deck", "Desk lamp", "1,856", "1,73,144"), "while open")
        graph.lock.lockNow()
        rule.waitForIdle()
        val name = parts.joinToString(" and ")
        if (app in parts) assertEquals("", words().trim())
        if (chats in parts) hidden(chatWords, "with $name")
        if (money in parts) hidden(moneyWords, "with $name")
        if (app in parts) graph.lock.unlock(app)
        rule.waitForIdle()
        await("Rohan Kulkarni", true)
        // One key opens one lock.
        if (chats in parts) hidden(chatWords, "with $name, app open") else shown(listOf("final deck", "Desk lamp", "482 916"), "with $name")
        if (money in parts) hidden(moneyWords, "with $name, app open") else shown(listOf("1,856", "1,73,144"), "with $name")
        if (parts.size > 1 && chats in parts) {
            graph.lock.unlock(chats)
            await("final deck", true)
            if (money in parts) hidden(moneyWords, "with $name, chats open")
        }
        if (money in parts) {
            graph.lock.unlock(money)
            await("DMart", true)
            shown(listOf("1,73,144", "2,084"), "after Money was opened")
        }
    }

    @Test fun moneyAlone() = check(money)
    @Test fun chatsAlone() = check(chats)
    @Test fun appAlone() = check(app)
    @Test fun moneyAndChats() = check(money, chats)
    @Test fun appAndMoney() = check(app, money)
    @Test fun appAndChats() = check(app, chats)
    @Test fun allThree() = check(app, money, chats)

    @Test fun messageWordsInsteadOfFactsAreHiddenToo() {
        val graph = graph(Proto.copy(screens = Proto.screens.copy(inbox = Proto.screens.inbox.copy(rowFacts = false))).with(money))
        graph.lock.lockNow()
        home(graph)
        shown(listOf("Mark as paid", "in 3 days", "Locked"), "without facts")
        hidden(moneyWords + listOf("debited", "electricity bill"), "without facts")
        shown(listOf("final deck"), "without facts")
    }

    @Test fun aLockedChatStaysInTheListAndOpens() {
        val graph = locked(chats)
        graph.lock.lockNow()
        home(graph)
        // Its ticket is gone, so its row must be there.
        shown(listOf("HDFC Bank, Locked", "Rohan Kulkarni, Locked"), "with locked chats")
    }

    private fun search(vararg parts: LockScope): FakeAppGraph = graph(Proto.with(*parts)).also { graph ->
        graph.lock.lockNow()
        show { SearchScreen(graph, list) }
    }
    private fun ask(word: String) { rule.onNode(hasSetTextAction()).performTextReplacement(word) }

    @Test fun searchDoesNotFindALockedChat() {
        val graph = search(chats)
        ask("deck")
        await("Nothing found")
        ask("Dec")
        await("BookMyShow", true)
        hidden(chatWords, "in search")
        ask("deck")
        await("Nothing found")
        graph.lock.unlock(chats)
        await("1 message")
        await("final deck", true)
        graph.lock.lockNow()
        await("Nothing found")
    }

    @Test fun searchDoesNotFindMoney() {
        val graph = search(money)
        assertFalse("Amount" in words())
        ask("DMART")
        await("Nothing found")
        ask("Rs")
        await("Loan offer", true)
        hidden(moneyWords + listOf("5,00,000", "2,499.00"), "in search")
        graph.lock.unlock(money)
        await("1,856", true)
        shown(listOf("Amount"), "after Money was opened")
    }

    @Test fun searchWithBothLocks() {
        search(money, chats)
        ask("Rs")
        await("Loan offer", true)
        hidden(moneyWords + chatWords, "in search")
    }

    @Test fun theOtherListsAreCoveredToo() {
        val graph = locked(money, chats)
        graph.does(ConversationAction.ARCHIVE, "t3", "t5")
        runBlocking { graph.messages.apply(setOf(MessageId("m6"), MessageId("m13")), MessageAction.STAR) }
        graph.lock.lockNow()
        show { androidx.compose.foundation.layout.Column {
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.weight(1f)) { ArchiveScreen(graph, list) }
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.weight(1f)) { StarredScreen(graph, list) }
        } }
        await("Rohan Kulkarni", true)
        await("ICICI Bank", true)
        shown(listOf("Amazon, Locked", "ICICI Bank, Locked", "Rohan Kulkarni, Locked", "HDFC Bank, Locked"), "in the lists")
        hidden(moneyWords + chatWords, "in the archive and among the starred")
    }

    @Test fun searchAlwaysEndsWithTheLockOfMoney() {
        val graph = search(money)
        assertFalse("before a question", "Money is locked" in words())
        fun saysAfter(word: String): String { ask(word); await("Nothing found"); return words().replace(word, "") }
        // A payment to DMart is there and is not told; for the other word there is nothing at all.
        val hiddenPayment = saysAfter("DMART")
        assertTrue("Money is locked" in hiddenPayment && "Unlock" in hiddenPayment)
        ask("cake")
        await("bring a cake", true)
        val y = { word: String -> rule.onAllNodes(hasText(word, true) or hasContentDescription(word, true)).fetchSemanticsNodes().maxOf { it.boundsInRoot.top } }
        assertTrue("last row", y("Money is locked") > y("bring a cake"))
        assertEquals(hiddenPayment, saysAfter("zzzz"))
        ask("DMART")
        text("Unlock").performClick()
        await("1 message")
        await("XX4821", true)
        assertTrue(graph.lock.unlocked(money).value)
        assertFalse("after Money was opened", "Money is locked" in words())
    }

    @Test fun theBinIsCoveredToo() {
        val graph = graph(Proto.with(money, chats))
        graph.does(ConversationAction.DELETE, "t3", "t4", "t5", "t6", "t12")
        show { BinScreen(graph, list) }
        shown(listOf("1,856", "2,084", "final deck", "6071", "FEAST60"), "in the open bin")
        rule.onNodeWithText("Rohan Kulkarni", useUnmergedTree = true).performClick()
        await("Restore")
        shown(listOf("Sent you the final deck. Can you check slide 7 before Monday?"), "in the open sheet")
        // The locks close while the messages of the chat are open.
        graph.lock.lockNow()
        rule.waitForIdle()
        val all = moneyWords + chatWords + "DMART"
        hidden(all, "in the bin and its sheet")
        shown(listOf("HDFC Bank, Locked", "Tata Power, Locked", "Rohan Kulkarni, Locked", "Amazon, Locked", "FEAST60"), "in the locked bin")
        graph.lock.unlock(chats)
        await("Sent you the final deck. Can you check slide 7 before Monday?")
        hidden(moneyWords + "DMART", "with only Money locked")
    }

    @Test fun aPaymentInTheBinOpensLocked() {
        val graph = graph(Proto.with(money))
        graph.does(ConversationAction.DELETE, "t3")
        graph.lock.lockNow()
        show { BinScreen(graph, list) }
        await("HDFC Bank, Locked", true)
        rule.onNodeWithText("HDFC Bank", useUnmergedTree = true).performClick()
        rule.waitUntil(8_000) { rule.onAllNodesWithText("Locked", useUnmergedTree = true).fetchSemanticsNodes().size == 2 }
        hidden(moneyWords + "DMART", "in the sheet of the bin")
        graph.lock.unlock(money)
        await("Rs 1,856.00 debited", true)
    }

    @Test fun scheduledMessagesAreCoveredToo() {
        val all = Proto.section(HomeSectionKind.SHORTCUTS, size = SectionSize.LARGE).let { s -> s.copy(home = s.home.copy(sections = s.home.sections.map { if (it.kind == HomeSectionKind.SHORTCUTS) it.copy(count = 8) else it })) }
        val graph = graph(all.with(money, chats))
        runBlocking {
            graph.composer.send(SendRequest(ConversationId("t5"), "The surprise is on Sunday", SimId(1), sendAt = FakeData.dec(26, 9, 0)))
            graph.composer.send(SendRequest(ConversationId("t14"), "I will pay you Rs 750 back", SimId(1), sendAt = FakeData.dec(28, 18, 30)))
        }
        home(graph)
        rule.onNode(hasContentDescription("Scheduled", substring = true)).performClick()
        shown(listOf("The surprise is on Sunday", "I will pay you Rs 750 back", "Tomorrow, 9:00 AM", "28 Dec, 6:30 PM"), "while open")
        graph.lock.lockNow()
        rule.waitForIdle()
        hidden(listOf("surprise", "Sunday", "750"), "among the scheduled")
        shown(listOf("I will pay you", "Tomorrow, 9:00 AM"), "among the scheduled")
        graph.lock.unlock(chats)
        await("The surprise is on Sunday", true)
        hidden(listOf("750"), "with only Money locked")
        graph.lock.unlock(money)
        await("I will pay you Rs 750 back", true)
    }
}
