package com.dhananjaytech.messages.chat

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performTouchInput
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.ReminderHint
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MessageRepository
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** While Money is locked, a payment in a chat is only the word "Locked". Everything else stays as it is. Every name and number is invented. */
class MoneyLockTest : Stage() {
    private val bank = company("i1", "Sample Bank", "JD-SAMPLE-S", CategoryId.MONEY)
    private val paid = companyMessage(
        "p1", bank, "Rs 1,357 paid to Corner Shop from A/c XX2468. More: sample-bank.example/help", Detail.Transaction(rupees(1357), false, "Corner Shop", "2468", null, null, at(25, 9, 0), "groceries", null), MessageKind.TRANSACTION,
    ).let { it.copy(at = at(25, 9, 0), insight = it.insight!!.copy(reminderHint = ReminderHint(at(25, 20, 0), 0, 2), quickReplies = listOf("Paid 1,357"))) }
    private val bill = companyMessage("p2", bank, "Card bill of Rs 8,642 is due on 28 Dec.", Detail.Bill("Sample Card", rupees(8642), null, at(28, 0, 0), "1470", "credit_card_bill"), MessageKind.BILL).copy(at = at(25, 9, 10))
    /** The engine was sure of the kind, but found no facts. */
    private val bare = companyMessage("p3", bank, "Your payment of 9753 could not be read.", null, MessageKind.TRANSACTION).copy(at = at(25, 9, 20))
    private val code = companyMessage("c1", bank, "161803 is the code for Login at Sample Bank.", Detail.Otp("161803", "Login", null, at(25, 9, 50)), MessageKind.OTP).copy(at = at(25, 9, 30))
    private val news = companyMessage("s1", bank, "The branch is closed on 1 Jan. Pay by app.", null).copy(at = at(25, 9, 35))
    private val all = listOf(paid, bill, bare, code, news)
    private val secrets = listOf("1,357", "1357", "Corner Shop", "2468", "sample-bank", "8,642", "Sample Card", "1470", "28 Dec", "9753", "Remind me")

    private fun locked(vararg parts: LockScope = arrayOf(LockScope.MONEY)): FakeAppGraph =
        graph(Proto.copy(lock = parts.fold(LockSettings(chats = setOf(ConversationId("i1")))) { lock, part -> lock.with(part, true) }))

    private fun open(graph: FakeAppGraph, spec: DesignSpec = Light, list: List<Message> = all) = chat("i1", OneChat(graph, bank, list), spec)

    private fun quiet(at: String) = everything().let { all -> secrets.forEach { assertFalse("$at: \"$it\" is there", all.contains(it)) } }
    private fun covers() = rule.onAllNodes(named("Locked")).fetchSemanticsNodes().size

    private fun frame() {
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
    }

    private fun shotOf(name: String, spec: DesignSpec) {
        val graph = locked()
        graph.lock.lockNow()
        open(graph, spec)
        await("closed on 1 Jan")
        quiet(name)
        shoot(name)
    }

    @Test fun light() = shotOf("money_locked", Light)
    @Test fun dark() = shotOf("money_locked_dark", Dark)
    @Test fun big() = shotOf("money_locked_big", Big)

    @Test fun onlyPaymentsAreCoveredFromTheFirstFrame() {
        val graph = locked()
        graph.lock.lockNow()
        rule.mainClock.autoAdvance = false
        open(graph)
        repeat(30) { quiet("frame $it"); frame() }
        rule.mainClock.autoAdvance = true
        await("closed on 1 Jan")
        await("161 803")
        assertEquals(3, covers())
        quiet("at rest")
        assertTrue(rule.onAllNodes(named("Locked")).fetchSemanticsNodes().none { it.config.getOrNull(SemanticsActions.OnLongClick) != null })
    }

    @Test fun aTapOpensMoneyAndOnlyMoney() {
        val graph = locked(LockScope.MONEY, LockScope.CHOSEN_CHATS)
        graph.lock.lockNow()
        graph.lock.unlock(LockScope.CHOSEN_CHATS)
        open(graph)
        await("Locked")
        tap("Locked")
        await("Corner Shop")
        await("8,642")
        assertEquals(0, covers())
        assertTrue(graph.lock.unlocked(LockScope.MONEY).value)
        graph.lock.lockNow()
        tap("Unlock")
        await("Locked")
        assertFalse("the chat's lock does not open Money", graph.lock.unlocked(LockScope.MONEY).value)
        quiet("the chat is open, Money is not")
    }

    @Test fun withoutTheLockNothingIsCovered() {
        open(locked(LockScope.CHOSEN_CHATS))
        await("Corner Shop")
        assertEquals(0, covers())
    }

    /** [open] opens something over a payment; then Money closes. It goes at once, and it does not come back with the unlock. */
    private fun closes(over: String, open: () -> Unit) {
        val graph = locked()
        open(graph)
        await("Corner Shop")
        open()
        await(over)
        rule.mainClock.autoAdvance = false
        graph.lock.lockNow()
        frame()
        repeat(5) { quiet("frame $it"); frame() }
        assertEquals("a window is still open", 1, rule.onAllNodes(isRoot()).fetchSemanticsNodes().size)
        rule.mainClock.autoAdvance = true
        awaitGone(over)
        assertEquals(3, covers())
        graph.lock.unlock(LockScope.MONEY)
        await("Corner Shop")
        assertEquals(0, rule.onAllNodes(named(over, true)).fetchSemanticsNodes().size)
    }

    private fun hold(text: String) {
        rule.onAllNodes(named(text, true) and tappable).onFirst().performTouchInput { longClick() }
        await("Copy a part")
    }

    @Test fun theMenuCloses() = closes("Copy a part") { hold("Corner Shop") }
    @Test fun copyAPartCloses() = closes("Copy a part") { hold("Corner Shop"); tap("Copy a part"); rule.waitUntil(6_000) { rule.onAllNodes(isRoot()).fetchSemanticsNodes().size > 1 } }
    @Test fun forwardCloses() = closes("Forward to") { hold("Corner Shop"); tap("Forward") }
    @Test fun remindMeCloses() = closes("Previous month") { hold("Corner Shop"); tap("Remind me") }

    @Test fun theMenuOfACodeStaysOpen() {
        val graph = locked()
        open(graph)
        await("closed on 1 Jan")
        hold("closed on 1 Jan")
        graph.lock.lockNow()
        rule.waitForIdle()
        await("Copy a part")
        assertFalse(everything().contains("Corner Shop"))
    }

    private fun find(words: String) {
        tap("More")
        await("Search in this chat")
        tap("Search in this chat")
        type(words)
    }

    @Test fun searchDoesNotAnswerForAPayment() {
        val graph = locked()
        graph.lock.lockNow()
        open(graph)
        await("closed on 1 Jan")
        find("1,357")
        await("No match")
        // "Pay" is in two payments and in the news: only the news counts.
        type("pa")
        await("1 of 1")
        graph.lock.unlock(LockScope.MONEY)
        await("1 of 3")
        graph.lock.lockNow()
        await("1 of 1")
    }

    @Test fun aReadyReplyDoesNotTellThePayment() {
        val chat = bank.copy(canReply = true)
        val graph = locked()
        graph.lock.lockNow()
        chat("i1", OneChat(graph, chat, listOf(paid)))
        await("Locked")
        quiet("ready replies")
        graph.lock.unlock(LockScope.MONEY)
        await("Paid 1,357")
    }

    @Test fun aCoveredPaymentStaysUnread() {
        val read = mutableSetOf<MessageId>()
        val graph = locked()
        val one = OneChat(graph, bank, all.map { it.copy(read = false) })
        val watched = object : AppGraph by one {
            override val messages = object : MessageRepository by one.messages {
                override suspend fun apply(ids: Set<MessageId>, action: MessageAction) { if (action == MessageAction.MARK_READ) read += ids }
            }
        }
        graph.lock.lockNow()
        chat("i1", watched)
        await("closed on 1 Jan")
        rule.waitUntil(6_000) { read.isNotEmpty() }
        assertEquals(setOf(MessageId("c1"), MessageId("s1")), read)
        graph.lock.unlock(LockScope.MONEY)
        rule.waitUntil(6_000) { read.size == 5 }
    }

    @Test fun theDetailsOfAPaymentAskForMoney() {
        val graph = locked()
        graph.lock.lockNow()
        detail("p1", OneChat(graph, bank, all))
        await("Money is locked")
        quiet("details")
        shoot("money_locked_details")
        tap("Unlock")
        await("Corner Shop")
    }

    @Test fun theDetailsOfACodeDoNotAsk() {
        val graph = locked()
        graph.lock.lockNow()
        detail("c1", OneChat(graph, bank, all))
        await("Delete codes automatically")
    }
}
