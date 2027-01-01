package com.dhananjaytech.messages.chat

import android.os.Looper
import androidx.compose.runtime.snapshots.Snapshot
import com.dhananjaytech.messages.chat.common.addToDraft
import com.dhananjaytech.messages.chat.fresh.NewMessageModel
import com.dhananjaytech.messages.chat.talk.ChatModel
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.ComposerRepository
import com.dhananjaytech.messages.model.ContactRepository
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.Participant
import com.dhananjaytech.messages.model.SendCost
import com.dhananjaytech.messages.model.SendRequest
import com.dhananjaytech.messages.model.settings.SendSettings
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** A text is stored before it is sent, it never comes back after that, and the signature is telephony's. Every name is invented. */
class SendSafelyTest : Stage() {
    private val chat = ConversationId("t2")

    /** What is on the disk, and each step on the way there. */
    private class Disk(private val fake: FakeAppGraph) : AppGraph by fake {
        val steps = ArrayList<String>()
        val requests = ArrayList<SendRequest>()
        val counted = ArrayList<String>()
        val news = MutableSharedFlow<Draft?>(replay = 1, extraBufferCapacity = 16).apply { tryEmit(null) }
        var kept: Draft? = null
        var reading = CompletableDeferred(Unit)
        var writing = CompletableDeferred(Unit)
        var sending = CompletableDeferred(Unit)
        var full = false
        /** Only these texts are refused. */
        var refused = emptySet<String>()

        fun put(draft: Draft?) { kept = draft; news.tryEmit(draft) }

        override val composer = object : ComposerRepository by fake.composer {
            override fun draft(conversationId: ConversationId): Flow<Draft?> = flow { reading.await(); emitAll(news) }
            override fun cost(body: String, attachments: Int, recipients: Int, conversationId: ConversationId?): SendCost {
                counted += body
                return fake.composer.cost(body, attachments, recipients, conversationId)
            }
            override suspend fun saveDraft(conversationId: ConversationId, draft: Draft?) {
                writing.await()
                steps += "draft ${draft?.body}"
                put(draft)
            }
            override suspend fun send(request: SendRequest): MessageId {
                val draft = kept
                sending.await()
                if (full || request.body in refused) throw IOException("the phone is full")
                steps += "sent ${request.body}"
                requests += request
                if (request.fromDraft && draft != null && kept == draft) put(null)
                return MessageId("s${requests.size}")
            }
        }
    }

    private fun settle(ms: Long = 0) {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
    }

    private fun ChatModel.write(text: String) { composer.set(text); settle() }
    private fun ChatModel.send(disk: Disk) = send(disk.sims.sims.value.first())
    private fun open(disk: Disk) = ChatModel(disk, chat).also { settle() }

    // ---------- on the disk first ----------

    @Test fun aTextSentRightAfterTheLastLetterIsStoredFirst() {
        val disk = Disk(graph())
        val model = open(disk)
        disk.writing = CompletableDeferred()
        model.write("On my way")
        model.send(disk)
        assertEquals("the tap does not wait for the disk", "", model.composer.text)
        assertEquals(emptyList<String>(), disk.steps)
        disk.writing.complete(Unit)
        settle(1_000)
        assertEquals(listOf("draft On my way", "sent On my way"), disk.steps)
        assertNull(disk.kept)
        assertEquals("", model.composer.text)
    }

    @Test fun aSentTextDoesNotComeBackWhenTheStoreIsLate() {
        val disk = Disk(graph())
        val model = open(disk)
        model.write("First")
        model.send(disk)
        settle()
        disk.writing = CompletableDeferred()
        disk.sending = CompletableDeferred()
        model.write("Second")
        model.send(disk)
        // The news that the first draft is gone comes only now, and then the second one is stored.
        disk.news.tryEmit(null)
        settle()
        disk.writing.complete(Unit)
        settle()
        assertEquals("", model.composer.text)
        disk.sending.complete(Unit)
        settle(1_000)
        assertEquals("", model.composer.text)
        assertEquals(listOf("First", "Second"), disk.requests.map { it.body })
        assertNull(disk.kept)
    }

    @Test fun wordsTypedWhileATextIsOnItsWayWaitForIt() {
        val disk = Disk(graph())
        val model = open(disk)
        disk.sending = CompletableDeferred()
        model.write("On my way")
        model.send(disk)
        model.write("Shall I bring")
        settle(1_000)
        assertEquals("the only copy of the text", "On my way", disk.kept?.body)
        disk.sending.complete(Unit)
        settle(1_000)
        assertEquals("Shall I bring", disk.kept?.body)
        assertEquals("Shall I bring", model.composer.text)
        assertEquals(1, disk.requests.size)
    }

    @Test fun aTextThatComesBackAfterThePageClosedIsStoredWithTheNewWords() {
        val disk = Disk(graph())
        val model = open(disk)
        disk.sending = CompletableDeferred()
        disk.full = true
        model.write("On my way")
        model.send(disk)
        model.write("Shall I bring")
        settle(1_000)
        model.close()
        disk.sending.complete(Unit)
        settle(1_000)
        assertEquals("On my way\nShall I bring", disk.kept?.body)
    }

    /** The draft of the second text lies over the first one on the disk. */
    private fun twoTexts(close: Boolean, vararg refused: String): Pair<Disk, ChatModel> {
        val disk = Disk(graph())
        val model = open(disk)
        disk.sending = CompletableDeferred()
        disk.refused = refused.toSet()
        for (text in listOf("Meet at eight", "Bring dinner")) { model.write(text); model.send(disk) }
        if (close) model.close()
        disk.sending.complete(Unit)
        settle(1_000)
        return disk to model
    }

    @Test fun twoTextsThatComeBackAfterThePageClosedAreBothStored() {
        val (disk, _) = twoTexts(close = true, "Meet at eight", "Bring dinner")
        assertEquals(setOf("Meet at eight", "Bring dinner"), disk.kept?.body?.lines()?.toSet())
    }

    @Test fun theFirstOfTwoTextsComesBackAndIsStoredOnce() {
        for (close in listOf(true, false)) {
            val (disk, model) = twoTexts(close, "Meet at eight")
            assertEquals("Meet at eight", disk.kept?.body)
            assertEquals("Meet at eight", model.composer.text)
            assertEquals(listOf("Bring dinner"), disk.requests.map { it.body })
        }
    }

    @Test fun aTextSentBeforeTheOldDraftIsReadLeavesThatDraftOnTheDisk() {
        val disk = Disk(graph())
        disk.put(Draft("Half a sen"))
        disk.reading = CompletableDeferred()
        val model = open(disk)
        model.write("Yes")
        model.send(disk)
        disk.reading.complete(Unit)
        settle(1_000)
        assertEquals("Yes", disk.requests.single().body)
        assertEquals("Half a sen", model.composer.text)
        assertEquals("Half a sen", disk.kept?.body)
    }

    @Test fun aTextThatWasNotSentIsGoneWhenTheUserDeletesIt() {
        val disk = Disk(graph())
        val model = open(disk)
        disk.full = true
        model.write("On my way")
        model.send(disk)
        settle()
        assertEquals("On my way", model.composer.text)
        assertEquals("On my way", disk.kept?.body)
        model.write("")
        settle(1_000)
        assertNull(disk.kept)
    }

    @Test fun undoBringsBackWordsThatWereStoredWithoutTheirLastSpace() {
        val disk = Disk(graph())
        val model = open(disk)
        val sim = disk.sims.sims.value.first().id
        model.composer.pickedSim = sim
        model.write("On my way")
        settle(1_000)
        model.write("On my way ")
        model.send(disk)
        settle(1_000)
        disk.put(Draft("On my way", simId = sim))
        settle()
        assertEquals("On my way", model.composer.text)
    }

    /** Forwarding to a chat that is open further down puts the words under its stored draft. */
    @Test fun wordsThatAreAddedToTheStoredDraftAreShownOnce() {
        val disk = Disk(graph())
        val model = open(disk)
        model.write("Look at this")
        settle(1_000)
        disk.put(Draft("Look at this\nThe hall is booked"))
        settle(2_000)
        assertEquals("Look at this\nThe hall is booked", model.composer.text)
        assertEquals("Look at this\nThe hall is booked", disk.kept?.body)
    }

    /** The words were typed here once and deleted. That does not make a forwarded message one of this page. */
    @Test fun wordsThatWereDeletedHereComeBackWhenTheyAreForwarded() {
        val disk = Disk(graph())
        val model = open(disk)
        model.write("The hall is booked")
        settle(1_000)
        model.write("")
        settle(1_000)
        assertNull(disk.kept)
        runBlocking { disk.addToDraft(chat, Draft("The hall is booked")) }
        settle(2_000)
        assertEquals("The hall is booked", model.composer.text)
        assertEquals("The hall is booked", disk.kept?.body)
    }

    // ---------- the signature ----------

    private fun signing(delay: Int = 0) = graph(Proto.copy(sending = SendSettings(signature = "Tara", delaySeconds = delay)))

    @Test fun theChatLeavesTheSignatureToTelephony() {
        val disk = Disk(signing())
        val model = open(disk)
        model.write("On my way")
        model.cost("On my way", 1)
        model.send(disk)
        settle(1_000)
        assertEquals("On my way", disk.requests.single().body)
        assertEquals(setOf("On my way"), disk.counted.toSet())
    }

    /** 1234 is a full short number, and the end of a contact's number too. */
    @Test fun aTypedNumberIsNeverSomebodyElse() {
        val graph = FakeAppGraph()
        val contact = runBlocking { graph.contacts.search("", 50) }.first { it.address.count(Char::isDigit) >= 10 }
        val end = contact.address.filter(Char::isDigit).takeLast(6)
        val model = NewMessageModel(graph, emptyList(), "Tea?", emptyList())
        fun enter(text: String) {
            model.query.edit { replace(0, length, text) }
            Snapshot.sendApplyNotifications()
            val until = System.currentTimeMillis() + 5_000
            val job = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).launch { model.found.collect {} }
            while (model.found.value?.query != text && System.currentTimeMillis() < until) settle()
            assertTrue("the contact is offered", model.found.value!!.people.any { it.address == contact.address })
            model.enter()
            job.cancel()
        }
        enter(end)
        assertEquals(listOf(end), model.chosen.map { it.address })
        enter(contact.address)
        assertEquals("the whole number is the contact", contact, model.chosen.last())
    }

    /** Only a contact of another country is found: its last ten digits are those of [local]. */
    private class Abroad(private val fake: FakeAppGraph) : AppGraph by fake {
        val foreign = Participant("+98 90000 00091", "Aarav Invented", isSavedContact = true)
        val requests = ArrayList<SendRequest>()
        override val contacts = object : ContactRepository by fake.contacts {
            override suspend fun search(text: String, limit: Int) = listOf(foreign)
        }
        override val composer = object : ComposerRepository by fake.composer {
            override suspend fun send(request: SendRequest): MessageId { requests += request; return MessageId("s1") }
        }
        /** The numbers that get the message. */
        fun reached(): List<String> = runBlocking { fake.conversations.conversation(requests.single().conversationId).first()!!.participants.map { it.address } }
    }

    private val local = "90000 00091"

    private fun NewMessageModel.typeAndEnter(text: String) {
        query.edit { replace(0, length, text) }
        val job = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).launch { found.collect {} }
        val until = System.currentTimeMillis() + 5_000
        while (found.value?.query != text && System.currentTimeMillis() < until) settle()
        enter()
        job.cancel()
    }

    @Test fun aLinkedNumberGetsTheMessageNotAContactAbroad() {
        val graph = Abroad(graph())
        val model = NewMessageModel(graph, listOf(local), "Tea?", emptyList())
        settle(1_000)
        assertEquals(listOf(Participant(local)), model.chosen.toList())
        model.send(graph.sims.sims.value.first()) {}
        settle(1_000)
        assertEquals(listOf(local), graph.reached())
    }

    @Test fun aTypedNumberGetsTheMessageNotAContactAbroad() {
        val graph = Abroad(graph())
        val model = NewMessageModel(graph, emptyList(), "Tea?", emptyList())
        model.typeAndEnter(local)
        assertEquals("the number itself is offered beside the contact", local, model.found.value?.number)
        assertEquals(listOf(Participant(local)), model.chosen.toList())
        // Both are other people, so both can be chosen.
        model.add(graph.foreign)
        assertEquals(listOf(local, graph.foreign.address), model.chosen.map { it.address })
        model.remove(graph.foreign)
        model.send(graph.sims.sims.value.first()) {}
        settle(1_000)
        assertEquals(listOf(local), graph.reached())
    }

    /** The search finds the contact abroad for these too, and it is the only one that it finds. */
    @Test fun aNumberInAnyWritingNeverStandsForTheContactAbroad() {
        val graph = Abroad(graph())
        val dots = NewMessageModel(graph, emptyList(), "Tea?", emptyList())
        dots.typeAndEnter("90000.00091")
        assertEquals(listOf(Participant("9000000091")), dots.chosen.toList())
        for (half in listOf("91", "90000+00091", "9000000091000000091")) {
            val model = NewMessageModel(graph, emptyList(), "Tea?", emptyList())
            model.typeAndEnter(half)
            assertEquals(half, emptyList<Participant>(), model.chosen.toList())
        }
    }

    @Test fun aContactLendsItsNameAndTheNumberStaysAsItWasGiven() {
        val graph = graph()
        val asha = runBlocking { graph.contacts.search("90000 00001") }.first()
        for (written in listOf("9000000001", "090000 00001", "+919000000001")) {
            val linked = NewMessageModel(graph, listOf(written), "Tea?", emptyList())
            settle(1_000)
            assertEquals(listOf(asha.copy(address = written)), linked.chosen.toList())
            linked.add(Participant("90000\t00001"))
            // The same person a second time, in another way of writing.
            linked.add(asha)
            assertEquals(1, linked.chosen.size)
        }
    }

    @Test fun aNameThatIsNobodyStopsTheSending() {
        val disk = Disk(signing())
        val model = NewMessageModel(disk, listOf("+91 90000 00077"), "Tea?", emptyList())
        model.query.edit { append("Zzyx") }
        settle()
        model.send(disk.sims.sims.value.first()) {}
        settle(1_000)
        assertEquals("nobody is left out without a word", 0, disk.requests.size)
        assertEquals(R.string.chat_no_contact, model.problem)
        model.query.edit { replace(0, length, "") }
        model.send(disk.sims.sims.value.first()) {}
        settle(1_000)
        assertEquals(1, disk.requests.size)
    }

    @Test fun aNewMessageLeavesTheSignatureToTelephony() {
        val disk = Disk(signing())
        val model = NewMessageModel(disk, listOf("+91 90000 00077", "+91 90000 00078"), "Dinner on Sunday?", emptyList())
        settle()
        model.cost("Dinner on Sunday?")
        model.send(disk.sims.sims.value.first()) {}
        settle(1_000)
        assertEquals("Dinner on Sunday?", disk.requests.single().body)
        assertEquals(setOf("Dinner on Sunday?"), disk.counted.toSet())
    }

    @Test fun theSignatureIsThereOnceAndUndoTakesItAway() {
        val graph = signing(delay = 5)
        chat("t2", graph)
        await("Reach by 1")
        type("On my way")
        tap("Send", part = true)
        rule.waitUntil(10_000) { graph.undo.pending.value != null }
        assertEquals("On my way\nTara", graph.last("t2").body)
        runBlocking { graph.undo.undo(graph.undo.pending.value!!.id) }
        settle(1_000)
        assertEquals("On my way", now(graph.composer.draft(chat))?.body)
    }

    @Test fun aForwardedMessageOfOnesOwnLosesItsSignature() {
        val disk = Disk(signing())
        val model = open(disk)
        fun message(id: String, body: String, minute: Int, outgoing: Boolean) = Message(MessageId(id), chat, "+91 90000 00042", body, at(25, 9, minute), outgoing = outgoing)
        model.forward(listOf(message("m1", "The gate code is on the door\nTara", 1, true), message("m2", "Thanks\nTara", 2, false)), emptyList(), chat) {}
        settle(1_000)
        assertEquals("The gate code is on the door\nThanks\nTara", model.composer.text)
    }
}
