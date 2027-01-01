package com.dhananjaytech.messages.chat

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onFirst
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.ScamReason
import com.dhananjaytech.messages.intel.SenderInfo
import com.dhananjaytech.messages.intel.SenderSuffix
import com.dhananjaytech.messages.intel.SmsInsight
import com.dhananjaytech.messages.intel.Why
import com.dhananjaytech.messages.intel.WhyCode
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.Participant
import com.dhananjaytech.messages.model.SettingsRepository
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.chat
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.MoneySettings
import com.dhananjaytech.messages.model.settings.OtpAutoDelete
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val Full = "The phone is full, so nothing was changed"
private const val Trap = "Your bank account closes today. Update now: http://kyc-update.example/verify"

/** A scam from a phone number, which the app takes for a person. Every name and number is invented. */
internal fun stranger(canReply: Boolean = true): Conversation =
    (if (canReply) person("s9", "+91 90000 00077", Participant("+91 90000 00077")) else company("s9", "Sample sender", "VM-SAMPLE-S", CategoryId.SPAM)).copy(category = CategoryId.SPAM)

internal fun trap(chat: Conversation, id: String = "z1", minute: Int = 0): Message {
    val from = chat.participants.first().address
    val link = "http://kyc-update.example/verify"
    return Message(
        MessageId(id), chat.id, from, Trap, at(25, 9, minute), simId = SimId(1),
        insight = SmsInsight(
            MessageKind.SCAM, 0.97f, SenderInfo(from, from, null, SenderSuffix.NONE, isPhoneNumber = true), null, listOf(ScamReason.LINK_NOT_FROM_SENDER, ScamReason.URGENT_THREAT),
            listOf(Trap.indexOf("closes today").let { it until it + 12 }), listOf(link), null, emptyList(), listOf(Why(WhyCode.SCAM_PERSONAL_NUMBER)), 1,
        ),
    )
}

/** The five "must" points of review 3 and the rule for a full phone. */
class ReviewTest : Stage() {
    private fun count(text: String) = rule.onAllNodes(named(text)).fetchSemanticsNodes().size
    private fun hidden() = graph(Proto.copy(money = MoneySettings(hideAmounts = true)))

    // 4.1

    @Test fun theBarOfAPageWorksOnThisMessageOnly() {
        detail("m3")
        await("DMart")
        listOf("Star", "Copy text", "Move", "Remind me", "Delete").forEach { assertEquals(it, 1, count(it)) }
        listOf("Pin", "Archive", "Tab").forEach { assertEquals(it, 0, count(it)) }
        tap("More")
        listOf("Forward", "Pin chat", "Archive chat").forEach { await(it) }
    }

    @Test fun remindMeIsThereOnce() {
        detail("m4")
        await("Tata Power")
        assertEquals(1, count("Remind me"))
    }

    // 4.3

    private fun amounts() = everything().let { all -> listOf("1,856", "1,73,144").filter { it in all } }

    @Test fun hiddenAmountsAreHiddenInTheSmsToo() {
        detail("m3", hidden())
        await("DMart")
        assertEquals(emptyList<String>(), amounts())
        tap("₹••••", part = true)
        await("₹1,856")
        assertEquals("one tap shows both", listOf("1,856", "1,73,144"), amounts())
        await("debited")
    }

    @Test fun hiddenAmountsAreHiddenInTheChatToo() {
        chat("t3", hidden())
        await("DMart")
        assertEquals(emptyList<String>(), amounts())
        assertTrue("4821" in everything())
    }

    // 4.4

    @Test fun aScamFromANumberHasNoEasyAnswer() {
        val chat = stranger()
        chat("s9", OneChat(graph(), chat, listOf(trap(chat))))
        await("Likely a scam")
        await("Reply anyway")
        assertEquals(1, count("Block"))
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        assertEquals(0, rule.onAllNodes(named("Call", true)).fetchSemanticsNodes().size)
        await("Link blocked")
        assertFalse("kyc-update.example" in everything())
        shoot("chat_scam_person")
        tap("Reply anyway")
        rule.waitUntil(6_000) { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size == 1 }
        assertEquals(0, count("Block"))
    }

    @Test fun aScamThatCannotBeAnsweredOffersBlockAndReport() {
        val chat = stranger(canReply = false)
        chat("s9", OneChat(graph(), chat, listOf(trap(chat))))
        await("Likely a scam")
        assertEquals(1, count("Block"))
        assertEquals(1, count("Report"))
        assertEquals(0, count("Reply anyway"))
        tap("Report")
        await("Report to 1909")
    }

    @Test fun aNewerGoodMessageBringsTheBoxBack() {
        val chat = stranger()
        val good = Message(MessageId("z2"), chat.id, chat.participants.first().address, "Sorry, wrong number", at(25, 9, 30), simId = SimId(1))
        chat("s9", OneChat(graph(), chat, listOf(trap(chat), good)))
        await("wrong number")
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(1)
    }

    // 4.5

    @Test fun theRuleForAllCodesDoesNotLookLikeAButtonForThisOne() {
        detail("m1")
        await("Delete codes automatically")
        assertEquals(0, count("Delete this code"))
        val row = rule.onAllNodes(named("Delete codes automatically", true)).onFirst().fetchSemanticsNode().positionInRoot.y
        val sms = rule.onAllNodes(named("Original SMS", true)).onFirst().fetchSemanticsNode().positionInRoot.y
        assertTrue("below the SMS, away from the code", row > sms)
    }

    // A full phone

    /** Everything works, but the settings do not fit on the phone any more. */
    private class NoSpace(private val fake: AppGraph) : AppGraph by fake {
        override val settings = object : SettingsRepository by fake.settings {
            override suspend fun update(change: (AppSettings) -> AppSettings): Unit = throw IOException("no space left")
        }
    }

    private fun once() {
        await(Full)
        assertEquals(1, count(Full))
    }

    @Test fun aFullPhoneDoesNotChangeTheRuleForCodes() {
        val graph = graph()
        detail("m1", NoSpace(graph))
        await("Original SMS")
        tap("Never", part = true)
        await("After 24 hours")
        tap("After 24 hours")
        once()
        await("Never")
        assertEquals(OtpAutoDelete.NEVER, graph.settings.settings.value.otp.autoDelete)
    }

    @Test fun aFullPhoneDoesNotChangeTheTextOfAChat() {
        val graph = graph()
        chat("t2", NoSpace(graph))
        await("Reach by 1")
        val larger = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)).fetchSemanticsNodes()
            .flatMap { it.config[SemanticsActions.CustomActions] }.first { it.label == "Larger text" }
        rule.runOnIdle { larger.action() }
        once()
        assertEquals(null, graph.settings.settings.value.chat(ConversationId("t2")).look)
    }
}
