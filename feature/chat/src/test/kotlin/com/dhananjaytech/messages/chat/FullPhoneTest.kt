package com.dhananjaytech.messages.chat

import android.database.sqlite.SQLiteFullException
import android.os.Looper
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onLast
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Attachment
import com.dhananjaytech.messages.model.ComposerRepository
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.SendRequest
import com.dhananjaytech.messages.model.TooLargeToSendException
import com.dhananjaytech.messages.model.SimChoice
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.SimRule
import com.dhananjaytech.messages.model.settings.AppSettings
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** The phone is so full that nothing can be written. */
class FullPhoneTest : Stage() {
    private val chat = ConversationId("t2")
    private fun box(): String = rule.onAllNodes(hasSetTextAction()).onLast().fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    /** [full]: a message cannot be kept, as telephony tells it. */
    private class Phone(fake: FakeAppGraph, var full: Boolean = true) : AppGraph by fake {
        /** The draft store cannot be written at "send", so the draft stays there. */
        val stored = MutableSharedFlow<Draft?>(replay = 1).apply { tryEmit(null) }
        val draft get() = stored.replayCache.last()
        var sent = 0
        var asked = 0
        /** The send waits here. */
        var gate: CompletableDeferred<Unit>? = null
        /** The draft waits here. */
        var keeps: CompletableDeferred<Unit>? = null
        /** What the disk says. */
        var why: Exception = IOException("the phone is full")
        /** Every chat talks by group MMS, and a new message finds its chat only at the tap. */
        var groups = false
        /** The next look says group MMS, and nothing tells the page. */
        var turned = false
        var last: SendRequest? = null
        /** The chat whose draft was asked for: the page knows this chat. */
        var opened: ConversationId? = null
        override val composer = object : ComposerRepository by fake.composer {
            override fun draft(conversationId: ConversationId): Flow<Draft?> = stored.also { opened = conversationId }
            override suspend fun saveDraft(conversationId: ConversationId, draft: Draft?) { keeps?.await(); if (draft != null) stored.emit(draft) }
            override fun cost(body: String, attachments: Int, recipients: Int, conversationId: ConversationId?) =
                fake.composer.cost(body, attachments, recipients, conversationId).let { if (turned || groups && conversationId != null) it.copy(asMms = true, fixedMms = !turned) else it }
            override suspend fun send(request: SendRequest): MessageId {
                asked++
                last = request
                gate?.await()
                if (full) throw why
                sent++
                return fake.composer.send(request)
            }
        }
    }

    private fun refused(spec: DesignSpec, picture: String) {
        val phone = Phone(graph())
        chat("t2", phone, spec)
        await("Reach by 1")
        type("On my way")
        tap("Send", part = true)
        await("Not sent: the phone is full")
        assertEquals("On my way", box())
        // It is no short toast: it stays until something changes.
        rule.mainClock.advanceTimeBy(20_000)
        await("Not sent: the phone is full")
        shoot(picture)
        type("On my way now")
        awaitGone("Not sent: the phone is full")
        phone.full = false
        tap("Send", part = true)
        rule.waitUntil(10_000) { phone.sent == 1 }
        awaitGone("Not sent: the phone is full")
        assertEquals("", box())
    }

    @Test fun theTextStaysAndOneSentenceSaysWhy() = refused(Moving, "phone_full")
    @Test fun withLargeText() = refused(Big, "phone_full_big")

    @Test fun aNewMessageStaysToo() {
        val phone = Phone(graph())
        show { NewMessageScreen(phone, freshNav, to = listOf("+91 90000 00077"), body = "Dinner on Sunday?") }
        rule.waitForIdle()
        tap("Send", part = true)
        await("Send with")
        tap("Jio", part = true)
        await("Not sent: the phone is full")
        assertEquals("Dinner on Sunday?", box())
        assertEquals(emptyList<String>(), opened)
    }

    @Test fun aFileThatIsTooLargeStaysAndTheReasonIsSaid() {
        val phone = Phone(graph()).also { it.why = TooLargeToSendException() }
        chat("t2", phone, Moving)
        await("Reach by 1")
        type("The film")
        tap("Send", part = true)
        await("The file is too large")
        assertEquals("The film", box())
    }

    /** The user taps twice in a hurry, first on the full phone and then again when there is room. */
    private fun once(why: Exception) {
        val phone = Phone(graph()).also { it.why = why }
        chat("t2", phone, Moving)
        await("Reach by 1")
        type("On my way")
        tapTwice("Send", part = true)
        await("Not sent: the phone is full")
        assertEquals("On my way", box())
        phone.full = false
        tapTwice("Send", part = true)
        rule.waitUntil(10_000) { phone.sent == 1 }
        awaitGone("Not sent: the phone is full")
        assertEquals("", box())
        assertEquals("On my way", phone.last("t2").body)
        assertEquals(1, phone.sent)
    }

    @Test fun aFullDatabaseLosesNothingAndSendsNothingTwice() = once(SQLiteFullException("database or disk is full"))
    @Test fun aFullDiskLosesNothingAndSendsNothingTwice() = once(IOException("write failed: ENOSPC (No space left on device)"))

    /** A photo takes seconds. Nothing in the message changes meanwhile, and Back does not leave a second copy as a draft. */
    @Test fun aNewMessageIsClosedWhileItGoesOut() {
        val phone = Phone(graph(), full = false).apply { gate = CompletableDeferred() }
        show(Moving) { NewMessageScreen(phone, freshNav, to = listOf("+91 90000 00077"), body = "Dinner on Sunday?") }
        tap("Send", part = true)
        await("Send with")
        tap("Jio", part = true)
        rule.waitUntil(10_000) { phone.asked == 1 }
        assertFalse(rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().any { it.config.getOrNull(SemanticsProperties.EditableText)?.text == "Dinner on Sunday?" })
        tap("Back")
        assertEquals(emptyList<String>(), opened)
        phone.gate!!.complete(Unit)
        rule.waitUntil(10_000) { opened.size == 1 }
        assertEquals(1, phone.sent)
        assertEquals(null, phone.draft)
    }

    /** One tap on Back and one on Send: the text is kept as a draft or sent, never both. */
    @Test fun backAndSendNeverBothHappen() {
        val phone = Phone(graph(), full = false).apply { keeps = CompletableDeferred() }
        show(Moving) { NewMessageScreen(phone, freshNav, to = listOf("+91 90000 00077"), body = "Dinner on Sunday?") }
        rule.waitForIdle()
        tap("Back")
        tap("Send", part = true)
        rule.waitForIdle()
        assertEquals(0, rule.onAllNodes(named("Send with", true)).fetchSemanticsNodes().size)
        phone.keeps!!.complete(Unit)
        rule.waitUntil(10_000) { opened.isNotEmpty() }
        assertEquals(listOf("back"), opened)
        assertEquals(0, phone.sent)
        assertEquals("Dinner on Sunday?", phone.draft?.body)
    }

    /** One SMS to each person must not become a group message, where everybody sees the others, after the tap on Send. */
    @Test fun theWayToAGroupStaysAfterSend() {
        val phone = Phone(graph(), full = false).apply { gate = CompletableDeferred() }
        val before = phone.settings.settings.value.sending.groupAsMms
        show(Moving) { NewMessageScreen(phone, freshNav, to = listOf("+91 90000 00077", "+91 90000 00078"), body = "Dinner on Sunday?") }
        tap("Send", part = true)
        await("Send with")
        tap("Jio", part = true)
        rule.waitUntil(10_000) { phone.asked == 1 }
        listOf("SMS each", "Group MMS").forEach { way -> if (rule.onAllNodes(named(way, true) and tappable).fetchSemanticsNodes().isNotEmpty()) tap(way, part = true) }
        rule.onAllNodes(named("Remove", true) and tappable).fetchSemanticsNodes().let { assertFalse(it.isEmpty()) }
        tap("Remove", part = true)
        assertEquals(before, phone.settings.settings.value.sending.groupAsMms)
        assertFalse(rule.onAllNodes(named("Remove", true) and tappable).fetchSemanticsNodes().size < 2)
        phone.gate!!.complete(Unit)
        rule.waitUntil(10_000) { opened.size == 1 }
        assertEquals(1, phone.sent)
    }

    @Test fun aGroupThatIsFoundAtTheTapIsShownBeforeAnythingIsSent() {
        val phone = Phone(graph(), full = false).apply { groups = true }
        show(Moving) { NewMessageScreen(phone, freshNav, to = listOf("+91 90000 00077", "+91 90000 00078"), body = "Dinner on Sunday?") }
        await("One SMS to each")
        tap("Send", part = true)
        await("Send with")
        tap("Jio", part = true)
        await("Group MMS")
        assertEquals(0, phone.asked)
        assertEquals("Dinner on Sunday?", box())
        tap("Send", part = true)
        rule.waitUntil(10_000) { phone.sent == 1 }
    }

    /** What the page says counts, not what a new look would say: that one nobody has seen. */
    @Test fun theSendSaysWhatThePageSaid() {
        val phone = Phone(graph(), full = false)
        show(Moving) { NewMessageScreen(phone, freshNav, to = listOf("+91 90000 00077", "+91 90000 00078"), body = "Dinner on Sunday?") }
        await("One SMS to each")
        phone.turned = true
        tap("Send", part = true)
        await("Send with")
        tap("Jio", part = true)
        rule.waitUntil(10_000) { phone.asked == 1 }
        assertEquals(false, phone.last!!.asGroup)
    }

    /** The page knew the group, and a picture message came in there since. It must say so, and not only refuse. */
    @Test fun aKnownGroupThatTurnsIntoAGroupMmsIsShownToo() {
        val fake = graph()
        val phone = Phone(fake, full = false)
        val two = listOf("+91 90000 00077", "+91 90000 00078")
        val known = runBlocking { fake.conversations.findOrCreate(two).also { fake.composer.send(SendRequest(it, "Hello", fake.sims.sims.value.first().id)) } }
        show(Moving) { NewMessageScreen(phone, freshNav, to = two, body = "Dinner on Sunday?") }
        await("One SMS to each")
        rule.waitUntil(10_000) { phone.opened == known }
        rule.waitForIdle()
        // Only now: the page does not hear of it.
        phone.groups = true
        tap("Send", part = true)
        await("Send with")
        tap("Jio", part = true)
        await("Group MMS")
        assertEquals(0, phone.asked)
        tap("Send", part = true)
        rule.waitUntil(10_000) { phone.sent == 1 }
        assertEquals(true, phone.last!!.asGroup)
    }

    /** The user saw "One SMS to each". While the SIMs are open the page learns that it would be one group, where all see each other. */
    @Test fun aWayThatChangesBehindTheSimsIsNotSent() {
        val phone = Phone(graph(), full = false)
        show(Moving) { NewMessageScreen(phone, freshNav, to = listOf("+91 90000 00077", "+91 90000 00078"), body = "Dinner on Sunday?") }
        await("One SMS to each")
        tap("Send", part = true)
        await("Send with")
        runBlocking { phone.settings.update { it.copy(sending = it.sending.copy(groupAsMms = true)) } }
        rule.waitForIdle()
        tap("Jio", part = true)
        await("Group MMS")
        assertEquals(0, phone.asked)
        tap("Send", part = true)
        rule.waitUntil(10_000) { phone.sent == 1 }
        assertEquals(true, phone.last!!.asGroup)
    }

    /** "Ask each time" asks for each message, not only for the first one of a chat. */
    @Test fun askEachTimeAsksAgainForTheNextMessage() {
        val phone = Phone(graph(SimChoice(SimRule.ASK).let { Proto.copy(sims = Proto.sims.copy(replyWith = it)) }), full = false)
        chat("t2", phone)
        await("Reach by 1")
        repeat(2) { sent ->
            type("On my way")
            tap("Send", part = true)
            await("Send with")
            assertEquals(sent, phone.asked)
            tap("Jio", part = true)
            rule.waitUntil(10_000) { phone.sent == sent + 1 }
            awaitGone("Send with")
        }
    }

    private val fixedSim = SimChoice(SimRule.FIXED, SimId(2)).let { Proto.copy(sims = Proto.sims.copy(replyWith = it, newMessagesWith = it)) }

    /** The way changes while "Schedule" is open: nothing goes out until the user has seen it, with and without the SIMs in between. */
    private fun changesBehindSchedule(phone: Phone, picksSim: Boolean) {
        await("One SMS to each")
        tap("Attach")
        tap("Schedule send")
        await("Previous month")
        runBlocking { phone.settings.update { it.copy(sending = it.sending.copy(groupAsMms = true)) } }
        rule.waitForIdle()
        tap("Send ", part = true)
        if (picksSim) {
            await("Send with")
            tap("Jio", part = true)
        }
        await("Group MMS")
        assertEquals(0, phone.asked)
        assertEquals("Dinner on Sunday?", box())
        // With a chosen time the send button has this name.
        tap("Schedule")
        rule.waitUntil(10_000) { phone.sent == 1 }
        assertEquals(true, phone.last!!.asGroup)
    }

    private fun scheduleInANewMessage(settings: AppSettings, picksSim: Boolean) {
        val phone = Phone(graph(settings), full = false)
        show(Moving) { NewMessageScreen(phone, freshNav, to = listOf("+91 90000 00077", "+91 90000 00078"), body = "Dinner on Sunday?") }
        changesBehindSchedule(phone, picksSim)
    }

    private fun groupChat(settings: AppSettings = Proto): Phone {
        val fake = graph(settings)
        val phone = Phone(fake, full = false)
        chat(runBlocking { fake.conversations.findOrCreate(listOf("+91 90000 00077", "+91 90000 00078")) }.value, phone, Moving)
        await("Attach")
        type("Dinner on Sunday?")
        return phone
    }

    @Test fun aNewWayBehindScheduleAndTheSims() = scheduleInANewMessage(Proto, picksSim = true)
    @Test fun aNewWayBehindScheduleWithAFixedSim() = scheduleInANewMessage(fixedSim, picksSim = false)
    @Test fun aNewWayBehindScheduleInAChat() = changesBehindSchedule(groupChat(), picksSim = true)
    @Test fun aNewWayBehindScheduleInAChatWithAFixedSim() = changesBehindSchedule(groupChat(fixedSim), picksSim = false)

    /** The same words for the same SIM change nothing, so one tap is enough. */
    @Test fun theSameDraftBehindScheduleStopsNothing() {
        val phone = groupChat(fixedSim)
        await("One SMS to each")
        tap("Attach")
        tap("Schedule send")
        await("Previous month")
        phone.stored.tryEmit(Draft("Dinner on Sunday?", simId = SimId(2)))
        rule.waitForIdle()
        tap("Send ", part = true)
        rule.waitUntil(10_000) { phone.sent == 1 }
        assertEquals(false, phone.last!!.asGroup)
        assertEquals("Dinner on Sunday?", phone.last!!.body)
    }

    /** A photo that comes back while the SIMs are open would make one group message of it. */
    @Test fun aDraftThatComesBehindTheSimsIsSeenFirst() {
        val phone = groupChat()
        await("One SMS to each")
        tap("Send", part = true)
        await("Send with")
        phone.stored.tryEmit(Draft("", listOf(Attachment("content://invented/1", "image/jpeg", "photo.jpg"))))
        rule.waitForIdle()
        tap("Jio", part = true)
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        assertEquals(0, phone.asked)
        assertEquals("Dinner on Sunday?", box().trim())
    }

    /** A tap on the line changes this message, not the rule for every other group. */
    @Test fun theChosenWayIsForThisPageOnly() {
        val phone = Phone(graph(), full = false)
        val rules = phone.settings.settings.value
        show(Moving) { NewMessageScreen(phone, freshNav, to = listOf("+91 90000 00077", "+91 90000 00078"), body = "Dinner on Sunday?") }
        await("One SMS to each")
        tap("One SMS to each")
        await("Group MMS")
        tap("Send", part = true)
        await("Send with")
        tap("Jio", part = true)
        rule.waitUntil(10_000) { phone.sent == 1 }
        assertEquals(true, phone.last!!.asGroup)
        assertEquals(rules, phone.settings.settings.value)
    }

    @Test fun aNewMessageGoesOutOnceWhenThereIsRoomAgain() {
        val phone = Phone(graph())
        show(Moving) { NewMessageScreen(phone, freshNav, to = listOf("+91 90000 00077"), body = "Dinner on Sunday?") }
        tap("Send", part = true)
        await("Send with")
        tapTwice("Jio", part = true)
        await("Not sent: the phone is full")
        assertEquals("Dinner on Sunday?", box())
        phone.full = false
        // The SIM is chosen already.
        tapTwice("Send", part = true)
        rule.waitUntil(10_000) { opened.isNotEmpty() }
        assertEquals(1, phone.sent)
    }

    @Test fun aSentTextNeverComesBackAsADraft() {
        val phone = Phone(graph(), full = false)
        chat("t2", phone)
        await("Reach by 1")
        type("On my way")
        // Writing stops for a moment, and the draft is stored.
        shadowOf(Looper.getMainLooper()).idleFor(600, TimeUnit.MILLISECONDS)
        rule.waitUntil(10_000) { phone.draft?.body == "On my way" }
        tap("Send", part = true)
        rule.waitUntil(10_000) { phone.sent == 1 }
        // The store still has it and says so again after a change elsewhere.
        phone.stored.tryEmit(phone.draft)
        rule.waitForIdle()
        assertEquals("", box())
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        assertEquals("", box())
        assertFalse(everything().contains("Not sent"))
    }
}
