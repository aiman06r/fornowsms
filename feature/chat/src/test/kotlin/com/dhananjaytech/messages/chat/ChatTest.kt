package com.dhananjaytech.messages.chat

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performTouchInput
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.ComposerRepository
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MmsWaiting
import com.dhananjaytech.messages.model.SendRequest
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.SystemState
import com.dhananjaytech.messages.model.settings.ChatOptions
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val Aai = ConversationId("t2")

class ChatTest : Stage() {
    private fun box(): String = rule.onAllNodes(hasSetTextAction()).onLast().fetchSemanticsNode().config[SemanticsProperties.EditableText].text
    private fun hold(text: String) {
        rule.onAllNodes(named(text, true) and tappable).onFirst().performTouchInput { longClick() }
        await("Copy a part")
    }

    @Test fun sendingEmptiesTheBoxAndShowsTheMessage() {
        val graph = chat("t2", spec = Moving)
        await("Reach by 1")
        type("On my way")
        tap("Send", part = true)
        await("On my way")
        assertEquals("On my way", graph.last("t2").body)
        assertEquals("", box())
        assertNull(now(graph.composer.draft(Aai)))
    }

    /** The draft is telephony's to remove. A full disk there must not make a sent message look unsent. */
    @Test fun aSentMessageNeverLooksUnsentBecauseOfItsDraft() {
        val fake = graph()
        val graph = object : AppGraph by fake {
            override val composer = object : ComposerRepository by fake.composer {
                override suspend fun saveDraft(conversationId: ConversationId, draft: Draft?) = if (draft == null) throw java.io.IOException("disk full") else fake.composer.saveDraft(conversationId, draft)
            }
        }
        chat("t2", graph)
        await("Reach by 1")
        type("On my way")
        tap("Send", part = true)
        rule.waitUntil(10_000) { fake.last("t2").body == "On my way" }
        rule.waitForIdle()
        assertEquals("", box())
        rule.onAllNodes(named("The message was not sent", true)).assertCountEquals(0)
    }

    @Test fun aNewMessageLeavesTheOlderDraftOfTheChat() {
        val graph = graph()
        runBlocking { graph.composer.saveDraft(Aai, Draft("Half a sen")) }
        val aai = now(graph.conversations.conversation(Aai))!!.participants.single().address
        show { NewMessageScreen(graph, freshNav, to = listOf(aai), body = "Dinner on Sunday?") }
        rule.waitForIdle()
        tap("Send", part = true)
        await("Send with")
        tap("Jio", part = true)
        rule.waitUntil(10_000) { graph.last("t2").body == "Dinner on Sunday?" }
        assertEquals("Half a sen", now(graph.composer.draft(Aai))?.body)
    }

    @Test fun undoPutsTheTextBackInTheBox() {
        val graph = graph(Proto.copy(sending = Proto.sending.copy(delaySeconds = 5)))
        chat("t2", graph)
        await("Reach by 1")
        type("On my way")
        tap("Send", part = true)
        rule.waitUntil(10_000) { graph.undo.pending.value != null }
        runBlocking { graph.undo.undo(graph.undo.pending.value!!.id) }
        rule.waitUntil(10_000) { box() == "On my way" }
        assertFalse(graph.last("t2").outgoing)
    }

    @Test fun aReadyReplyFillsTheBoxAndDoesNotSend() {
        val graph = chat("t2", spec = Moving)
        await("Will call you")
        tap("Will call you")
        rule.waitUntil(10_000) { box() == "Will call you" }
        assertFalse(graph.last("t2").outgoing)
    }

    @Test fun readyRepliesCanBeSwitchedOff() {
        val graph = graph(Proto.copy(screens = Proto.screens.copy(chat = ChatOptions(readyReplies = false, remindSuggestion = false))))
        chat("t2", graph)
        await("Reach by 1")
        awaitGone("Will call you")
        awaitGone("Remind me at")
    }

    @Test fun theDraftIsThereAgain() {
        val graph = graph()
        runBlocking { graph.composer.saveDraft(Aai, Draft("Half a sen")) }
        chat("t2", graph)
        rule.waitUntil(10_000) { box() == "Half a sen" }
    }

    @Test fun oneTapChangesTheSimThatSends() {
        val graph = chat("t2")
        await("Reach by 1")
        tap("Sending with Airtel")
        await("Sending with Jio")
        type("Hi")
        tap("Send", part = true)
        rule.waitUntil(10_000) { graph.last("t2").outgoing }
        assertEquals(SimId(2), graph.last("t2").simId)
    }

    @Test fun aScheduledMessageCanBeCancelled() {
        val graph = graph()
        runBlocking { graph.composer.send(SendRequest(Aai, "Happy birthday!", SimId(1), sendAt = at(26, 9, 0))) }
        chat("t2", graph)
        await("Happy birthday!")
        tap("Cancel")
        rule.waitUntil(10_000) { now(graph.composer.scheduled()).isEmpty() }
        rule.waitUntil(10_000) { box() == "Happy birthday!" }
    }

    @Test fun aFailedMessageOffersToTryAgain() {
        val chat = person("s1", "Isha Rao")
        val message = Message(MessageId("f1"), chat.id, "+91 90000 00042", "Are you there?", at(25, 9, 0), true, state = DeliveryState.FAILED, simId = SimId(1))
        chat("s1", OneChat(graph(), chat, listOf(message)))
        await("Not sent")
        await("Try again")
    }

    @Test fun remindMeOpensTheTimeAndSavesOneReminder() {
        val graph = chat("t2")
        await("Remind me at")
        tap("Remind me at", part = true)
        await("Previous month")
        tap("Remind me today", part = true)
        rule.waitUntil(10_000) { now(graph.reminders.forMessage(MessageId("m2"))) != null }
        assertEquals(at(25, 12, 15), now(graph.reminders.forMessage(MessageId("m2")))!!.at)
        await("Reminder set")
    }

    @Test fun theMenuStarsAndDeletes() {
        val graph = chat("t2")
        await("Best news")
        hold("Best news")
        tap("Star")
        rule.waitUntil(10_000) { now(graph.messages.message(MessageId("m2d")))!!.starred }
        hold("Best news")
        tap("Delete")
        rule.waitUntil(10_000) { now(graph.messages.message(MessageId("m2d")))!!.binnedAt != null }
        awaitGone("Best news of the week")
    }

    @Test fun talkBackCanOpenTheMenuToo() {
        chat("t2")
        await("Best news")
        val node = rule.onAllNodes(named("Best news", true) and tappable).onFirst().fetchSemanticsNode()
        assertEquals("Message menu", node.config[SemanticsActions.OnLongClick].label)
    }

    @Test fun theLastMessageIsRead() {
        val graph = chat("t2")
        await("Reach by 1")
        rule.waitUntil(10_000) { now(graph.conversations.conversation(Aai))!!.unreadCount == 0 }
    }

    @Test fun aCompanyMessageOpensItsDetails() {
        chat("t3")
        await("DMart")
        tap("DMart", part = true)
        assertEquals(listOf("message m3"), opened)
    }

    @Test fun theCodeIsCopiedAsItCame() {
        chat("t1")
        await("482 916")
        tap("Copy", part = true)
        assertEquals("482916", clip())
    }

    @Test fun anotherSmsAppMeansNoBox() {
        val graph = graph()
        graph.system.current.value = SystemState(isDefaultSmsApp = false, granted = emptySet(), batteryUnrestricted = true)
        chat("t2", graph)
        await("not your SMS app")
        assertEquals(0, rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size)
    }

    @Test fun aNewMessageGoesToTheChosenPerson() {
        val graph = graph()
        show { NewMessageScreen(graph, freshNav) }
        await("Rohan Kulkarni")
        tap("Rohan Kulkarni", part = true)
        await("Remove Rohan Kulkarni")
        type("Deck looks good")
        // A new message has no last SIM, so the app asks; one tap chooses.
        tap("Send", part = true)
        await("Send with")
        tap("Jio", part = true)
        rule.waitUntil(10_000) { graph.last("t5").outgoing }
        assertEquals("Deck looks good", graph.last("t5").body)
        assertTrue("chat t5" in opened)
    }

    @Test fun sendWithoutAPersonAsksForOne() {
        show { NewMessageScreen(graph(), freshNav, body = "Hello") }
        await("Hello")
        tap("Send", part = true)
        await("Choose a person")
        assertTrue(opened.isEmpty())
        assertEquals("Hello", box())
    }

    @Test fun talkBackOpensALinkAsAnAction() {
        val chat = person("s1", "Isha Rao")
        chat("s1", OneChat(graph(Proto.copy(screens = Proto.screens.copy(chat = Proto.screens.chat.copy(linkPreviewWarning = true)))), chat, listOf(Message(MessageId("s-1"), chat.id, "+91 90000 00042", "The plan: https://club.example/plan", at(25, 9, 1)))))
        await("club.example")
        val actions = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)).fetchSemanticsNodes().flatMap { it.config[SemanticsActions.CustomActions] }
        val link = actions.single { it.label.startsWith("Open") && "club.example" in it.label }
        rule.runOnIdle { link.action() }
        await("Open link?")
    }

    @Test fun aWaitingPictureIsFetchedWithOneTap() {
        val chat = person("s1", "Isha Rao")
        val message = Message(MessageId("w1"), chat.id, "+91 90000 00042", "", at(25, 9, 0), simId = SimId(1), waiting = MmsWaiting(240_000, at(28, 9, 0)))
        val graph = OneChat(graph(), chat, listOf(message))
        chat("s1", graph)
        await("Picture message")
        tap("Picture message", part = true)
        rule.waitUntil(10_000) { graph.downloads == listOf(message.id) }
    }

    @Test fun aPictureThatIsGoneCannotBeFetched() {
        val chat = person("s1", "Isha Rao")
        val message = Message(MessageId("w1"), chat.id, "+91 90000 00042", "", at(20, 9, 0), simId = SimId(1), waiting = MmsWaiting(240_000, at(24, 9, 0), failed = true))
        chat("s1", OneChat(graph(), chat, listOf(message)))
        await("No longer available")
        awaitGone("Try again")
    }

    @Test fun theChatShowsWhatTheUserCorrected() {
        val graph = graph()
        runBlocking { graph.money.correct(MessageId("m3"), Correction(amount = rupees(1_900)), false) }
        chat("t3", graph)
        await("1,900")
        runBlocking { graph.money.correct(MessageId("m3"), Correction(notMoney = true), false) }
        awaitGone("1,900")
    }

    @Test fun readingAChatOffersNoUndo() {
        val graph = chat("t2")
        await("Reach by 1")
        rule.waitUntil(10_000) { now(graph.conversations.conversation(Aai))!!.unreadCount == 0 }
        assertNull(graph.undo.pending.value)
    }
}
