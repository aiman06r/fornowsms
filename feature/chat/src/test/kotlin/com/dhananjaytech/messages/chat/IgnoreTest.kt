package com.dhananjaytech.messages.chat

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.MessageId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The page of a message that the app made something of: the SMS first, and "Ignore" beside it. */
class IgnoreTest : Stage() {
    private val body = "Dear Customer, your Sample Mart voucher worth Rs 1000 expires on 28-12-2026. Shop for Rs 4999 or more and pay less. T&C apply."
    private val shop = company("i1", "Sample Mart", "VM-SMPLMT-S", CategoryId.MONEY)
    private fun sms(detail: Detail?, kind: MessageKind) = companyMessage("i-1", shop, body, detail, kind)

    private fun top(text: String) = rule.onAllNodes(named(text, true), useUnmergedTree = true).onFirst().fetchSemanticsNode().boundsInWindow.top
    private fun count(text: String) = rule.onAllNodes(named(text)).fetchSemanticsNodes().size

    @Test fun theSmsStandsAboveWhatTheAppMadeOfIt() {
        detail("i-1", OneChat(graph(), shop, listOf(sms(Detail.Bill("Sample Mart", rupees(1000), null, at(28, 0, 0), null, "bills"), MessageKind.BILL))))
        await("Mark as paid")
        rule.onNodeWithText("Dear Customer", substring = true).assertIsDisplayed()
        assertTrue(top("Dear Customer") < top("Mark as paid"))
        assertEquals(1, count("Ignore"))
    }

    @Test fun anIgnoredBillIsOnlyAMessage() {
        val graph = graph()
        val one = OneChat(graph, shop, listOf(sms(Detail.Bill("Sample Mart", rupees(1000), null, at(28, 0, 0), null, "bills"), MessageKind.BILL)))
        detail("i-1", one)
        await("Mark as paid")
        tap("Ignore")
        await("Ignored")
        awaitGone("Mark as paid")
        assertNotNull("the undo of the app", graph.undo.pending.value)
        rule.onNodeWithText("Dear Customer", substring = true).assertIsDisplayed()
        assertEquals("the message stays", body, now(one.messages.message(MessageId("i-1")))!!.body)
        tap("Restore")
        await("Mark as paid")
        assertEquals(1, count("Ignore"))
    }

    /** In the chat it is only a message too: no card, and nothing that makes the reminder again. */
    @Test fun anIgnoredBillHasNoButtonInTheChat() {
        val graph = graph()
        val bill = MessageId("m4")
        chat(now(graph.messages.message(bill))!!.conversationId.value, graph)
        await("Mark as paid")
        runBlocking { graph.ignored.ignore(bill) }
        awaitGone("Mark as paid")
        assertTrue(now(graph.ignored.isIgnored(bill)))
    }

    @Test fun anIgnoredPaymentLeavesTheList() {
        val graph = graph()
        val entry = now(graph.money.recent(1)).single()
        detail(entry.messageId.value, graph)
        await("Ignore")
        tap("Ignore")
        await("Ignored")
        assertNull(now(graph.money.entry(entry.messageId)))
        tap("Restore")
        await("Ignore", part = false)
        assertEquals(entry, now(graph.money.entry(entry.messageId)))
    }

    @Test fun anOrdinaryMessageHasNothingToIgnore() {
        detail("i-1", OneChat(graph(), shop, listOf(sms(null, MessageKind.SERVICE))))
        await("Remind me")
        assertEquals(0, count("Ignore"))
    }

    @Test fun aCodeStaysFirst() {
        detail("m1")
        await("Original SMS")
        assertEquals(0, count("Ignore"))
    }
}
