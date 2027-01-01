package com.dhananjaytech.messages.chat

import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import com.dhananjaytech.messages.chat.common.addToDraft
import com.dhananjaytech.messages.chat.common.draftStep
import com.dhananjaytech.messages.chat.detail.DetailModel
import com.dhananjaytech.messages.chat.fresh.NewMessageModel
import com.dhananjaytech.messages.chat.fresh.Unfinished
import com.dhananjaytech.messages.chat.talk.ChatModel
import com.dhananjaytech.messages.chat.write.Choice
import com.dhananjaytech.messages.chat.write.DraftChoices
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Attachment
import com.dhananjaytech.messages.model.ComposerRepository
import com.dhananjaytech.messages.model.ContactRepository
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationKind
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MessagePart
import com.dhananjaytech.messages.model.MessageRepository
import com.dhananjaytech.messages.model.Participant
import com.dhananjaytech.messages.model.SendRequest
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** A message that is not sent yet: a notification, the lock and the end of the app take nothing from it, and what was sent never comes back. Every name and number is invented. */
class UnfinishedTest : Stage() {
    private val asha = "+91 90000 00042"
    private val photo = Attachment("content://pictures/1", "image/jpeg", "Beach.jpg", 1_200)
    private val hour = 60 * 60_000L
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val store get() = Unfinished(context)
    private val choices get() = DraftChoices(context)
    private val pages = ViewModelStore()

    /** Each test has its own folder for files, and Android's helper for file addresses remembers the first one. */
    @Before fun forgetFolders() {
        FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.get(null).let { it as MutableMap<*, *> }.clear()
    }

    @After fun closePages() {
        pages.clear()
        Unfinished.open.clear()
    }

    private fun FakeAppGraph.page(id: String, to: List<String> = emptyList(), body: String = "", files: List<Attachment> = emptyList(), under: Set<LockScope> = emptySet(), again: Boolean = false) =
        NewMessageModel(this, to, body, files, store, id, choices, under, again).also { pages.put(id, it) }

    /** What the lock and a notification do to a page. */
    private fun pagesGo() = pages.clear()

    /** Android ends the app: no page hears of it. */
    private fun appEnds() = Unfinished.open.clear()

    private val FakeAppGraph.chat get() = runBlocking { conversations.findOrCreate(listOf(asha)) }
    private fun FakeAppGraph.stored(): Draft? = now(composer.draft(chat))
    private fun FakeAppGraph.sent(body: String) = now(conversations.top(ConversationFilter(), 200)).count { it.last?.let { last -> last.outgoing && last.body == body } == true }
    /** Files are read on another thread. */
    private fun until(what: String, holds: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!holds()) {
            check(System.currentTimeMillis() < end) { "not in time: $what" }
            shadowOf(Looper.getMainLooper()).idleFor(20, TimeUnit.MILLISECONDS)
            Thread.sleep(5)
        }
    }
    private fun NewMessageModel.isEmpty() = !composer.hasContent && chosen.isEmpty() && query.text.isEmpty()

    // ---------- New message ----------

    @Test fun aPageThatIsMadeAgainHasEverything() {
        val graph = graph()
        val choice = Choice(graph.clock.now() + hour, asGroup = false)
        graph.page("a", listOf(asha), "Meet at six", listOf(photo)).apply {
            query.setTextAndPlaceCursorAtEnd("Ro")
            composer.pickedSim = SimId(2)
            composer.choice = choice
            keep()
        }
        appEnds()
        // Android gives the page its first text again, and the file only once.
        val again = graph.page("a", listOf(asha), "Meet at six", again = true)
        assertEquals(listOf(asha), again.chosen.map { it.address })
        assertEquals("Ro", again.query.text.toString())
        assertEquals(Draft("Meet at six", listOf(photo), SimId(2)), again.composer.draft())
        assertEquals(choice, again.composer.choice)
    }

    @Test fun aMessageThatLostItsPageWaitsForTheNextNewMessage() {
        val graph = graph()
        val choice = Choice(graph.clock.now() + hour, asGroup = false)
        graph.page("a", listOf(asha), "Meet at six", listOf(photo)).composer.apply { pickedSim = SimId(2); this.choice = choice }
        pagesGo()
        assertNull("nobody moved it into the chat", graph.stored())
        // A page that is asked for with its own words or people does not take it.
        assertEquals("Hello", graph.page("b", listOf(asha), "Hello").composer.text)
        val next = graph.page("c")
        assertEquals(listOf(asha), next.chosen.map { it.address })
        assertEquals(Draft("Meet at six", listOf(photo), SimId(2)), next.composer.draft())
        assertEquals(choice, next.composer.choice)
        assertTrue("only one page has it", graph.page("d").isEmpty())
    }

    @Test fun whatIsSentOrThrownAwayDoesNotComeBack() {
        val graph = graph()
        graph.page("sent", listOf(asha), "Meet at six").send(graph.sims.sims.value.first()) { }
        graph.page("discarded", body = "Never mind").discard()
        pagesGo()
        appEnds()
        assertNull(graph.stored())
        assertTrue(graph.page("next").isEmpty())
        assertTrue("Android still has the first words of the page", graph.page("sent", listOf(asha), "Meet at six", again = true).isEmpty())
    }

    /** The app ends when the outbox has the message and the page's own copy is still on the disk. */
    @Test fun aMessageThatTheOutboxHasNeverComesBack() {
        val graph = graph()
        val page = graph.page("a", listOf(asha), "Meet at six")
        val copy = checkNotNull(store.of("a"))
        page.send(graph.sims.sims.value.first()) { }
        assertEquals(1, graph.sent("Meet at six"))
        pagesGo()
        appEnds()
        store.keep(copy)
        assertTrue("on its own page", graph.page("a", listOf(asha), "Meet at six", again = true).isEmpty())
        pagesGo()
        store.keep(copy)
        assertTrue("on the next page", graph.page("b").isEmpty())
        assertNull(store.of("a"))
        assertNull(graph.stored())
    }

    @Test fun aMessageThatWasNotSentKeepsItsWords() {
        val graph = graph()
        val page = graph.page("a", listOf(asha), "Meet at six")
        page.composer.sendAt = graph.clock.now() + hour
        graph.clock.time += 2 * hour
        page.send(graph.sims.sims.value.first()) { }
        pagesGo()
        assertEquals("Meet at six", graph.page("b").composer.text)
    }

    @Test fun backMovesEverythingIntoTheChatOnce() {
        val graph = graph()
        val choice = Choice(graph.clock.now() + hour, asGroup = null)
        graph.page("a", listOf(asha), "Meet at six", listOf(photo)).apply { composer.pickedSim = SimId(2); composer.choice = choice }.leave { }
        pagesGo()
        assertTrue(graph.page("next").isEmpty())
        until("it is a draft") { graph.stored() != null }
        val chat = ChatModel(graph, graph.chat, choices).also { pages.put("chat", it) }
        assertEquals(Draft("Meet at six", listOf(photo), SimId(2)), chat.composer.draft())
        assertEquals("it still goes out later", choice, chat.composer.choice)
    }

    /** The number stays. Whose it is can change while the message waits. */
    @Test fun aMessageThatWaitedShowsWhoHasTheNumberNow() {
        val fake = graph()
        var name = "Asha Invented"
        val graph = object : AppGraph by fake {
            override val contacts = object : ContactRepository by fake.contacts {
                override suspend fun named(address: String) = Participant(address, name, isSavedContact = true)
            }
        }
        fun page(id: String, to: List<String> = emptyList(), body: String = "") = NewMessageModel(graph, to, body, emptyList(), store, id, choices).also { pages.put(id, it) }
        assertEquals("Asha Invented", page("a", listOf(asha), "Meet at six").chosen.single().name)
        pagesGo()
        name = "Rohan Invented"
        assertEquals(Participant(asha, "Rohan Invented", isSavedContact = true), page("b").chosen.single())
    }

    /** An outbox that cannot be read has not said "not sent". */
    @Test fun aMessageWaitsUntilTheOutboxSaysWhetherItWasSent() {
        val fake = graph()
        var broken = false
        var sent = false
        val graph = object : AppGraph by fake {
            override val composer = object : ComposerRepository by fake.composer {
                override suspend fun wasSent(session: String) = if (broken) throw IOException("no answer") else sent
            }
        }
        fun page(id: String, body: String = "", again: Boolean = false) = NewMessageModel(graph, emptyList(), body, emptyList(), store, id, choices, again = again).also { pages.put(id, it) }
        page("a", "Meet at six")
        pagesGo()
        broken = true
        val next = page("b")
        assertTrue("another message can be written meanwhile", next.isEmpty() && !next.busy)
        pagesGo()
        val same = page("a", again = true)
        until("it asked again") { same.problem != null }
        assertTrue("nothing to change or to send", same.isEmpty() && same.busy && same.waits)
        assertNotNull(store.of("a"))
        broken = false
        until("the answer") { !same.waits }
        assertEquals("Meet at six", same.composer.text)
        broken = true
        pagesGo()
        val third = page("a", again = true)
        broken = false
        sent = true
        until("the answer") { !third.busy }
        assertTrue("it was sent", third.isEmpty())
        assertNull(store.of("a"))
    }

    // ---------- a text from a locked place ----------

    private val locked get() = Proto.copy(lock = LockSettings().with(LockScope.CHOSEN_CHATS, true))

    @Test fun aTextFromALockedChatWaitsForItsLock() {
        val graph = graph(locked)
        graph.page("a", body = "Delivery code 4821", under = setOf(LockScope.CHOSEN_CHATS))
        pagesGo()
        graph.lock.lockNow()
        assertTrue(graph.page("b").isEmpty())
        graph.lock.unlock()
        val next = graph.page("c")
        assertEquals("Delivery code 4821", next.composer.text)
        assertEquals("it still belongs to that lock", setOf(LockScope.CHOSEN_CHATS), next.under)
    }

    @Test fun thePageWithATextFromALockedChatAsksForTheLock() {
        val graph = graph(locked)
        show { NewMessageScreen(graph, freshNav, body = "Delivery code 4821", page = "a", under = setOf(LockScope.CHOSEN_CHATS)) }
        await("4821")
        rule.runOnIdle { graph.lock.lockNow() }
        await("Unlock")
        assertFalse("4821" in everything())
        rule.runOnIdle { graph.lock.unlock() }
        await("4821")
    }

    /** The chat of this person is not locked, so the code may not become its draft. */
    @Test fun backDoesNotMoveATextFromALockedChatIntoAnOpenOne() {
        val graph = graph(locked)
        show { NewMessageScreen(graph, freshNav, to = listOf(asha), body = "Delivery code 4821", page = "a", under = setOf(LockScope.CHOSEN_CHATS)) }
        await("4821")
        tap("Back")
        await("Discard this message?")
        assertNull(graph.stored())
        tap("Keep writing")
        awaitGone("Discard this message?")
        await("4821")
        tap("Back")
        tap("Discard")
        rule.waitUntil("the page is left", 6_000) { opened == listOf("back") }
        assertNull(graph.stored())
        assertTrue(graph.page("b").isEmpty())
    }

    @Test fun aTextFromALockedChatStaysHereWhenAGroupIsChosen() {
        val graph = graph(locked)
        val group = now(graph.conversations.top(ConversationFilter(), 200)).first { it.kind == ConversationKind.GROUP }
        val before = now(graph.composer.draft(group.id))
        val page = graph.page("a", body = "Delivery code 4821", under = setOf(LockScope.CHOSEN_CHATS))
        page.openGroup(group) { opened += "group" }
        assertEquals(before, now(graph.composer.draft(group.id)))
        assertEquals(group.participants.map { it.address }, page.chosen.map { it.address })
        assertEquals("Delivery code 4821", page.composer.text)
        assertTrue(opened.isEmpty())
    }

    // ---------- files that come late ----------

    @Test fun aPictureOnItsWayIsAMessage() {
        val graph = graph()
        val first = graph.page("a", listOf(asha))
        first.awaitFiles()
        pagesGo()
        assertTrue(graph.page("b").isEmpty())
        first.attach(listOf(photo))
        val next = graph.page("c")
        assertEquals(listOf(asha), next.chosen.map { it.address })
        assertEquals(listOf(photo), next.composer.files.toList())
    }

    @Test fun aPictureOnItsWayFollowsIntoTheChat() {
        val graph = graph()
        val page = graph.page("a", listOf(asha))
        page.awaitFiles()
        page.leave { }
        pagesGo()
        assertNull(graph.stored())
        page.attach(listOf(photo))
        assertEquals(Draft("", listOf(photo)), graph.stored())
    }

    /** Without them the picture would go out at once, with the SIM of the rules. */
    @Test fun aPictureOnItsWayBringsItsSimAndTimeIntoTheChat() {
        val graph = graph()
        val choice = Choice(graph.clock.now() + hour, asGroup = null)
        val page = graph.page("a", listOf(asha))
        page.awaitFiles()
        page.composer.apply { pickedSim = SimId(2); this.choice = choice }
        page.leave { }
        pagesGo()
        // The empty chat was open meanwhile.
        ChatModel(graph, graph.chat, choices).also { pages.put("chat", it) }
        pagesGo()
        page.attach(listOf(photo))
        val chat = ChatModel(graph, graph.chat, choices).also { pages.put("chat", it) }
        assertEquals(Draft("", listOf(photo), SimId(2)), chat.composer.draft())
        assertEquals(choice, chat.composer.choice)
    }

    /** The user sent the words before the picture was there. It waits in the chat, and nothing sends it by itself. */
    @Test fun aPictureThatComesAfterTheWordsWereSentIsADraftOfTheChat() {
        val graph = graph()
        val page = graph.page("a", listOf(asha), "Look")
        page.awaitFiles()
        page.send(graph.sims.sims.value.first()) { }
        page.attach(listOf(photo))
        assertEquals(1, graph.sent("Look"))
        assertEquals(Draft("", listOf(photo)), graph.stored())
    }

    @Test fun aPictureThatComesWhileTheOutboxIsAskedIsNotLost() {
        val fake = graph()
        val slow = CompletableDeferred<Unit>()
        val graph = object : AppGraph by fake {
            override val composer = object : ComposerRepository by fake.composer {
                override suspend fun wasSent(session: String): Boolean { slow.await(); return false }
            }
        }
        val first = fake.page("a", listOf(asha), "Look")
        first.awaitFiles()
        pagesGo()
        val next = NewMessageModel(graph, emptyList(), "", emptyList(), store, "b", choices).also { pages.put("b", it) }
        first.attach(listOf(photo))
        slow.complete(Unit)
        until("the message") { !next.busy }
        assertEquals(Draft("Look", listOf(photo)), next.composer.draft())
        pagesGo()
        assertEquals("also on the disk", Draft("Look", listOf(photo)), store.of("b")?.draft)
    }

    /** The lock closes the page while the message goes out, and then a picture comes. */
    @Test fun aPictureThatComesWhileAClosedPageSendsIsNotLost() {
        val fake = graph()
        val slow = CompletableDeferred<Unit>()
        val graph = object : AppGraph by fake {
            override val composer = object : ComposerRepository by fake.composer {
                override suspend fun send(request: SendRequest): MessageId { slow.await(); throw IOException("no answer") }
            }
        }
        val page = NewMessageModel(graph, listOf(asha), "Look", emptyList(), store, "a", choices).also { pages.put("a", it) }
        page.awaitFiles()
        page.send(graph.sims.sims.value.first()) { }
        pagesGo()
        page.attach(listOf(photo))
        slow.complete(Unit)
        until("it is back") { store.of("a")?.draft == Draft("Look", listOf(photo)) }
    }

    // ---------- files of other apps ----------

    /** Another app's picture that can be read until its page is gone. */
    private fun shared(uri: String = "content://gallery/7"): Attachment {
        shadowOf(context.contentResolver).registerInputStream(Uri.parse(uri), "a picture".byteInputStream())
        return Attachment(uri, "image/jpeg", "Hill.jpg")
    }
    /** A picture whose app does not answer before the [gate] opens. */
    private fun slowly(gate: CountDownLatch, uri: String = "content://gallery/7"): Attachment = shared(uri).also {
        shadowOf(context.contentResolver).registerInputStream(Uri.parse(it.uri), object : ByteArrayInputStream("a picture".toByteArray()) {
            override fun read(part: ByteArray, from: Int, count: Int): Int { gate.await(); return super.read(part, from, count) }
        })
    }
    private val copies get() = File(context.filesDir, "chat-files").listFiles().orEmpty().filter { it.name.startsWith("shared-") }

    @Test fun aSharedPictureIsKeptUntilItIsSent() {
        val graph = graph()
        val page = graph.page("a", listOf(asha), files = listOf(shared()))
        until("the copy") { page.composer.files.single().uri.contains(".chat.files/") }
        assertEquals("a picture", copies.single().readText())
        assertEquals("Hill.jpg" to 9L, page.composer.files.single().run { name to sizeBytes })
        pagesGo()
        appEnds()
        val next = graph.page("b")
        assertEquals(page.composer.files.toList(), next.composer.files.toList())
        next.send(graph.sims.sims.value.first()) { }
        assertEquals(emptyList<File>(), copies)
    }

    @Test fun aSharedPictureGoesWithTheMessageIntoTheChat() {
        val graph = graph()
        graph.page("a", listOf(asha), files = listOf(shared())).leave { }
        // The clock of the test is faster than the disk: the draft can have the old address first.
        until("it is a draft with our copy") { copied(graph.stored()) }
        assertEquals(1, copies.size)
        val chat = ChatModel(graph, graph.chat, choices).also { pages.put("chat", it) }
        chat.send(graph.sims.sims.value.first())
        until("it is sent") { copies.isEmpty() }
    }

    /** The other app does not answer. Back does not wait for it, and our copy takes the place of the picture when it is there. */
    @Test fun aSharedPictureThatIsSlowDoesNotHoldBack() {
        val graph = graph()
        val gate = CountDownLatch(1)
        val choice = Choice(graph.clock.now() + hour, asGroup = null)
        var away = false
        val picture = slowly(gate)
        val page = graph.page("a", listOf(asha), "Look", listOf(picture))
        page.composer.apply { pickedSim = SimId(2); this.choice = choice }
        page.leave { away = true }
        until("the page is left") { away }
        pagesGo()
        assertEquals("nobody sends the words without it", Draft("Look", listOf(picture), SimId(2)), graph.stored())
        gate.countDown()
        until("the picture") { graph.stored()?.attachments?.singleOrNull()?.uri?.contains(".chat.files/") == true }
        assertEquals("Look" to SimId(2), graph.stored()?.run { body to simId })
        assertEquals(choice, choices.of(graph.chat))
        assertEquals("a picture", copies.single().readText())
    }

    private val copied = { it: Draft? -> it?.attachments?.singleOrNull()?.uri?.contains(".chat.files/") == true }

    /** Shares a picture that takes its time, and leaves the page with Back. */
    private fun FakeAppGraph.backWith(picture: Attachment, body: String = "") {
        var away = false
        val page = page("a", listOf(asha), body, listOf(picture))
        page.composer.pickedSim = SimId(2)
        page.leave { away = true }
        until("the page is left") { away }
        pagesGo()
    }

    /** Android ends the app before the copy is there: only what is stored counts. */
    @Test fun aSharedPictureIsInTheChatBeforeItIsCopied() {
        val graph = graph()
        val gate = CountDownLatch(1)
        val picture = slowly(gate)
        graph.backWith(picture)
        assertEquals(Draft("", listOf(picture), SimId(2)), graph.stored())
        appEnds()
        assertTrue("it is in one place", graph.page("b").isEmpty())
        gate.countDown()
    }

    @Test fun anOpenChatGetsTheCopyInThePlaceOfThePicture() {
        val graph = graph()
        val gate = CountDownLatch(1)
        graph.backWith(slowly(gate), "Look")
        val chat = ChatModel(graph, graph.chat, choices).also { pages.put("chat", it) }
        until("the draft") { chat.composer.files.size == 1 }
        chat.composer.set("Look at this")
        gate.countDown()
        until("the copy") { copied(chat.composer.draft()) }
        until("the copy is stored") { copied(graph.stored()) }
        assertEquals("Look at this", chat.composer.text)
        assertEquals(chat.composer.draft(), graph.stored())
        assertEquals(1, copies.size)
    }

    /** The copy is ready while the chat sends the picture. */
    @Test fun aPictureThatIsSentBeforeItsCopyDoesNotComeBack() {
        val fake = graph()
        val slow = CompletableDeferred<Unit>()
        val graph = object : AppGraph by fake {
            override val composer = object : ComposerRepository by fake.composer {
                override suspend fun send(request: SendRequest): MessageId { slow.await(); return fake.composer.send(request) }
            }
        }
        val gate = CountDownLatch(1)
        fake.backWith(slowly(gate), "Look")
        val chat = ChatModel(graph, fake.chat, choices).also { pages.put("chat", it) }
        until("the draft") { chat.composer.files.size == 1 }
        chat.send(fake.sims.sims.value.first())
        pages.clear()
        gate.countDown()
        until("the copy") { copies.singleOrNull()?.length() == 9L }
        shadowOf(Looper.getMainLooper()).idleFor(5, TimeUnit.SECONDS)
        assertFalse("the draft of a text on its way does not change", copied(fake.stored()))
        slow.complete(Unit)
        until("nothing is left over") { copies.isEmpty() }
        assertEquals(1, fake.sent("Look"))
        assertNull(fake.stored())
    }

    /** Send, Back and the chat again, while the picture is still on its way to the outbox: the new page has nothing of it. */
    @Test fun aPictureOnItsWayIsNotInTheChatThatOpensAgain() {
        val fake = graph()
        val slow = CompletableDeferred<Unit>()
        val graph = object : AppGraph by fake {
            override val composer = object : ComposerRepository by fake.composer {
                override suspend fun send(request: SendRequest): MessageId { slow.await(); return fake.composer.send(request) }
            }
        }
        val gate = CountDownLatch(1)
        fake.backWith(slowly(gate), "Look")
        val chat = ChatModel(graph, fake.chat, choices).also { pages.put("chat", it) }
        until("the draft") { chat.composer.files.size == 1 }
        chat.send(fake.sims.sims.value.first())
        pages.clear()
        val again = ChatModel(graph, fake.chat, choices).also { pages.put("again", it) }
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
        again.composer.set("And this")
        slow.complete(Unit)
        until("it is sent") { fake.sent("Look") == 1 }
        until("the copy has begun") { copies.size == 1 }
        gate.countDown()
        until("the copy came and went") { copies.isEmpty() }
        shadowOf(Looper.getMainLooper()).idleFor(5, TimeUnit.SECONDS)
        assertEquals("And this", again.composer.text)
        assertTrue(again.composer.files.isEmpty())
        assertEquals(Draft("And this"), fake.stored()?.copy(simId = null))
    }

    /** As above, but the letters that were typed last are stored only after Back, and before the picture is sent. */
    @Test fun aPictureOnItsWayStaysAwayWhenItsLettersAreStoredFirst() {
        val fake = graph()
        var disk: CompletableDeferred<Unit>? = null
        val slow = CompletableDeferred<Unit>()
        val graph = object : AppGraph by fake {
            override val composer = object : ComposerRepository by fake.composer {
                override suspend fun saveDraft(conversationId: ConversationId, draft: Draft?) { disk?.await(); fake.composer.saveDraft(conversationId, draft) }
                override suspend fun send(request: SendRequest): MessageId { slow.await(); return fake.composer.send(request) }
            }
        }
        val gate = CountDownLatch(1)
        fake.backWith(slowly(gate), "Look")
        val chat = ChatModel(graph, fake.chat, choices).also { pages.put("chat", it) }
        until("the draft") { chat.composer.files.size == 1 }
        val letters = CompletableDeferred<Unit>()
        disk = letters
        chat.composer.set("Look at this")
        chat.send(fake.sims.sims.value.first())
        pages.clear()
        letters.complete(Unit)
        until("the letters are stored") { fake.stored()?.body == "Look at this" }
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
        val again = ChatModel(graph, fake.chat, choices).also { pages.put("again", it) }
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
        assertTrue("it waits for the send", again.composer.files.isEmpty())
        slow.complete(Unit)
        until("it is sent") { fake.sent("Look at this") == 1 }
        gate.countDown()
        until("the copy came and went") { copies.isEmpty() }
        shadowOf(Looper.getMainLooper()).idleFor(5, TimeUnit.SECONDS)
        assertFalse(again.composer.hasContent)
        assertNull(fake.stored())
    }

    /** A second message is written while the first is on its way. It cannot be sent, and its page is closed by then. */
    @Test fun aSecondMessageThatFailsAfterBackIsInTheDraft() {
        val fake = graph()
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        val graph = object : AppGraph by fake {
            override val composer = object : ComposerRepository by fake.composer {
                override suspend fun send(request: SendRequest): MessageId {
                    if (request.body == "And this") { second.await(); throw IOException("no answer") }
                    first.await(); return fake.composer.send(request)
                }
            }
        }
        val chat = ChatModel(graph, fake.chat, choices).also { pages.put("chat", it) }
        shadowOf(Looper.getMainLooper()).idle()
        chat.composer.set("Look")
        chat.send(fake.sims.sims.value.first())
        pages.clear()
        val again = ChatModel(graph, fake.chat, choices).also { pages.put("again", it) }
        shadowOf(Looper.getMainLooper()).idle()
        again.composer.set("And this")
        again.send(fake.sims.sims.value.first())
        pages.clear()
        first.complete(Unit)
        until("the first is sent") { fake.sent("Look") == 1 }
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
        second.complete(Unit)
        until("the second is stored") { fake.stored()?.body == "And this" }
    }

    /** The first message is taken back while the page of the second one is closed and still sends. */
    @Test fun aMessageThatWasTakenBackStaysWhenTheNextOneFails() {
        val fake = graph()
        runBlocking { fake.settings.update { it.copy(sending = it.sending.copy(delaySeconds = 60)) } }
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        var taken: MessageId? = null
        val graph = object : AppGraph by fake {
            override val composer = object : ComposerRepository by fake.composer {
                override suspend fun send(request: SendRequest): MessageId {
                    if (request.body == "And this") { second.await(); throw IOException("no answer") }
                    first.await(); return fake.composer.send(request).also { taken = it }
                }
            }
        }
        val chat = ChatModel(graph, fake.chat, choices).also { pages.put("chat", it) }
        shadowOf(Looper.getMainLooper()).idle()
        chat.composer.set("Look")
        chat.send(fake.sims.sims.value.first())
        pages.clear()
        val again = ChatModel(graph, fake.chat, choices).also { pages.put("again", it) }
        shadowOf(Looper.getMainLooper()).idle()
        val picture = shared()
        again.composer.set("And this")
        again.composer.files += picture
        again.send(fake.sims.sims.value.first())
        pages.clear()
        first.complete(Unit)
        until("the first is in the outbox") { taken != null }
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
        runBlocking { fake.composer.cancel(taken!!) }
        assertEquals("Look", fake.stored()?.body)
        second.complete(Unit)
        until("both are stored") { fake.stored()?.body == "Look\nAnd this" }
        assertEquals(listOf(picture), fake.stored()?.attachments)
    }

    /** The words were stored once while they were written, then sent. Both saves wait for the first message, and the page closes. */
    @Test fun anOlderSaveDoesNotTakeAMessageThatFails() {
        val fake = graph()
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        var slow = false
        var tried = false
        val graph = object : AppGraph by fake {
            override val composer = object : ComposerRepository by fake.composer {
                override fun draft(conversationId: ConversationId) = if (!slow) fake.composer.draft(conversationId) else flow { delay(100); emitAll(fake.composer.draft(conversationId)) }
                override suspend fun send(request: SendRequest): MessageId {
                    if (request.body == "Bring dinner") { tried = true; second.await(); throw IOException("no answer") }
                    first.await(); return fake.composer.send(request)
                }
            }
        }
        val chat = ChatModel(graph, fake.chat, choices).also { pages.put("chat", it) }
        shadowOf(Looper.getMainLooper()).idle()
        chat.composer.set("Look")
        chat.send(fake.sims.sims.value.first())
        chat.composer.set("Bring")
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
        chat.composer.set("Bring dinner")
        val picture = shared()
        chat.composer.files += picture
        chat.send(fake.sims.sims.value.first())
        pages.clear()
        slow = true
        first.complete(Unit)
        until("the second is on its way") { tried }
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
        second.complete(Unit)
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
        assertEquals("Bring dinner", fake.stored()?.body)
        assertEquals(listOf(picture), fake.stored()?.attachments)
    }

    /** "Look" comes back over the words that fail then. Everything is in the draft, and nothing twice. */
    @Test fun wordsThatFailUnderAnUndoAreInTheDraftOnce() {
        val fake = graph()
        val gate = CompletableDeferred<Unit>()
        val graph = object : AppGraph by fake {
            override val composer = object : ComposerRepository by fake.composer {
                override suspend fun send(request: SendRequest): MessageId { gate.await(); throw IOException("no answer") }
            }
        }
        val chat = ChatModel(graph, fake.chat, choices).also { pages.put("chat", it) }
        shadowOf(Looper.getMainLooper()).idle()
        chat.composer.set("Ticket")
        chat.send(fake.sims.sims.value.first())
        chat.composer.set("Bring")
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
        chat.composer.set("Bring dinner")
        pages.clear()
        // What the outbox does with an Undo of an earlier message.
        runBlocking { fake.composer.saveDraft(fake.chat, Draft("Look\nTicket")) }
        gate.complete(Unit)
        until("all of it") { fake.stored()?.body == "Look\nTicket\nBring dinner" }
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
        assertEquals("Look\nTicket\nBring dinner", fake.stored()?.body)
    }

    /** The chat opens while the copy has read the draft and not yet written it. */
    @Test fun aChatThatOpensInTheMiddleOfTheChangeHasTheCopy() {
        val fake = graph()
        val asked = CompletableDeferred<Unit>()
        val disk = CompletableDeferred<Unit>()
        var slow = false
        val graph = object : AppGraph by fake {
            override val composer = object : ComposerRepository by fake.composer {
                override fun draft(conversationId: ConversationId) = if (!slow) fake.composer.draft(conversationId) else flow { slow = false; asked.complete(Unit); disk.await(); emitAll(fake.composer.draft(conversationId)) }
            }
        }
        val gate = CountDownLatch(1)
        var away = false
        NewMessageModel(graph, listOf(asha), "Look", listOf(slowly(gate)), store, "a", choices).also { pages.put("a", it) }.leave { away = true }
        until("the page is left") { away }
        pagesGo()
        slow = true
        gate.countDown()
        until("the copy looks at the draft") { asked.isCompleted }
        val chat = ChatModel(graph, fake.chat, choices).also { pages.put("chat", it) }
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
        assertTrue("the page waits for the change", chat.composer.files.isEmpty())
        disk.complete(Unit)
        until("the draft") { copied(chat.composer.draft()) }
        chat.send(fake.sims.sims.value.first())
        until("it is sent") { fake.sent("Look") == 1 }
        shadowOf(Looper.getMainLooper()).idleFor(5, TimeUnit.SECONDS)
        assertNull(fake.stored())
    }

    /** The copy waits for another change of the draft. Meanwhile the user opens the chat and sends the picture. */
    @Test fun aCopyThatWaitedDoesNotBringASentPictureBack() {
        val fake = graph()
        val slow = CompletableDeferred<Unit>()
        val graph = object : AppGraph by fake {
            override val composer = object : ComposerRepository by fake.composer {
                override suspend fun send(request: SendRequest): MessageId { slow.await(); return fake.composer.send(request) }
            }
        }
        val gate = CountDownLatch(1)
        fake.backWith(slowly(gate), "Look")
        lateinit var chat: ChatModel
        assertTrue(draftStep.tryLock())
        try {
            gate.countDown()
            until("the copy") { copies.singleOrNull()?.length() == 9L }
            // The page hears of it from another thread, and then waits.
            repeat(40) { shadowOf(Looper.getMainLooper()).idleFor(20, TimeUnit.MILLISECONDS); Thread.sleep(5) }
            chat = ChatModel(graph, fake.chat, choices).also { pages.put("chat", it) }
        } finally {
            draftStep.unlock()
        }
        until("the draft") { chat.composer.files.size == 1 }
        chat.send(fake.sims.sims.value.first())
        shadowOf(Looper.getMainLooper()).idleFor(5, TimeUnit.SECONDS)
        slow.complete(Unit)
        until("nothing is left over") { copies.isEmpty() }
        assertEquals(1, fake.sent("Look"))
        assertNull(fake.stored())
    }

    /** The chat closes and its last letters are still being stored when the copy is ready. */
    @Test fun aCopyWaitsForTheLastLettersOfAChatThatCloses() {
        val fake = graph()
        var slow: CompletableDeferred<Unit>? = null
        val graph = object : AppGraph by fake {
            override val composer = object : ComposerRepository by fake.composer {
                override suspend fun saveDraft(conversationId: ConversationId, draft: Draft?) { slow?.await(); fake.composer.saveDraft(conversationId, draft) }
            }
        }
        val gate = CountDownLatch(1)
        fake.backWith(slowly(gate), "Look")
        val chat = ChatModel(graph, fake.chat, choices).also { pages.put("chat", it) }
        until("the draft") { chat.composer.files.size == 1 }
        val last = CompletableDeferred<Unit>()
        slow = last
        chat.composer.set("Look at this")
        pages.clear()
        gate.countDown()
        until("the copy") { copies.singleOrNull()?.length() == 9L }
        shadowOf(Looper.getMainLooper()).idleFor(5, TimeUnit.SECONDS)
        last.complete(Unit)
        until("both are stored") { copied(fake.stored()) && fake.stored()?.body == "Look at this" }
        assertEquals(1, copies.size)
    }

    /** Both copies are ready while the draft of the closed chat is still being stored. */
    @Test fun twoSharedPicturesBothGetTheirCopy() {
        val fake = graph()
        var slow: CompletableDeferred<Unit>? = null
        val graph = object : AppGraph by fake {
            override val composer = object : ComposerRepository by fake.composer {
                override suspend fun saveDraft(conversationId: ConversationId, draft: Draft?) { slow?.await(); fake.composer.saveDraft(conversationId, draft) }
            }
        }
        val gate = CountDownLatch(1)
        var away = false
        NewMessageModel(graph, listOf(asha), "Look", listOf(slowly(gate), slowly(gate, "content://gallery/8")), store, "a", choices).also { pages.put("a", it) }.leave { away = true }
        until("the page is left") { away }
        pagesGo()
        val disk = CompletableDeferred<Unit>()
        slow = disk
        gate.countDown()
        until("the copies") { copies.count { it.length() == 9L } == 2 }
        shadowOf(Looper.getMainLooper()).idleFor(5, TimeUnit.SECONDS)
        disk.complete(Unit)
        until("both are in the draft") { fake.stored()?.attachments.orEmpty().count { ".chat.files/" in it.uri } == 2 }
        assertEquals(2, copies.size)
    }

    @Test fun aPictureThatIsRemovedInTheChatDoesNotComeBack() {
        val graph = graph()
        val gate = CountDownLatch(1)
        graph.backWith(slowly(gate), "Look")
        val chat = ChatModel(graph, graph.chat, choices).also { pages.put("chat", it) }
        until("the draft") { chat.composer.files.size == 1 }
        chat.composer.files.clear()
        chat.saveDraft()
        gate.countDown()
        until("the copy") { copies.isNotEmpty() }
        until("nothing is left over") { copies.isEmpty() }
        assertEquals(Draft("Look", simId = SimId(2)), graph.stored())
        assertTrue(chat.composer.files.isEmpty())
    }

    /** The other app has taken its picture back. It says so when the [gate] is open. */
    private fun gone(gate: CountDownLatch = CountDownLatch(0)) = Attachment("content://gallery/8", "image/jpeg", "Lake.jpg").also { shadowOf(context.contentResolver).registerInputStreamSupplier(Uri.parse(it.uri)) { gate.await(); throw IOException("no answer") } }

    @Test fun theUserLearnsThatASharedPictureCannotBeCopied() {
        val graph = graph()
        // The note stays for three seconds only, so the page stands first.
        val gate = CountDownLatch(1)
        val picture = gone(gate)
        show { NewMessageScreen(graph, freshNav, body = "Look", attachments = listOf(picture), page = "a") }
        gate.countDown()
        await("This file could not be added")
        await("Lake.jpg")
        await("Try again")
        shadowOf(context.contentResolver).registerInputStreamSupplier(Uri.parse(picture.uri)) { "a picture".byteInputStream() }
        tap("Try again")
        until("the copy") { store.of("a")?.draft?.attachments?.single()?.uri?.contains(".chat.files/") == true }
        awaitGone("Try again")
        assertEquals("a picture", copies.single().readText())
    }

    @Test fun aPictureThatCannotBeCopiedCanBeRemoved() {
        val graph = graph()
        show { NewMessageScreen(graph, freshNav, body = "Look", attachments = listOf(gone()), page = "a") }
        await("Try again")
        tap("Remove Lake.jpg")
        awaitGone("Lake.jpg")
        until("it is stored") { store.of("a")?.draft == Draft("Look") }
    }

    /** The app ended before the picture was copied. The next page copies it, or says that it cannot. */
    @Test fun aPictureWithoutACopyIsCopiedByTheNextPage() {
        val graph = graph()
        val gate = CountDownLatch(1)
        val picture = slowly(gate)
        graph.page("a", body = "Look", files = listOf(picture)).keep()
        appEnds()
        shadowOf(context.contentResolver).registerInputStream(Uri.parse(picture.uri), "a picture".byteInputStream())
        val next = graph.page("a", again = true)
        until("the copy") { next.composer.files.single().uri.contains(".chat.files/") }
        gate.countDown()
    }

    @Test fun aSharedPictureIsDeletedWithItsMessage() {
        val graph = graph()
        val page = graph.page("a", files = listOf(shared()))
        until("the copy") { copies.size == 1 && page.composer.files.single().uri.contains(".chat.files/") }
        page.discard()
        assertEquals(emptyList<File>(), copies)
    }

    /** The user has seen the picture. That the app has its own copy now changes nothing for the user. */
    @Test fun aCopyThatIsReadyWhileTheSimIsChosenDoesNotStopSend() {
        val graph = graph()
        val gate = CountDownLatch(1)
        show { NewMessageScreen(graph, freshNav, to = listOf(asha), body = "Look", attachments = listOf(slowly(gate)), page = "a") }
        await("Look")
        tap("Send")
        await("Send with")
        gate.countDown()
        until("the copy") { store.of("a")?.draft?.attachments?.single()?.uri?.contains(".chat.files/") == true }
        tap("Jio", part = true)
        rule.waitUntil("it is sent", 6_000) { graph.sent("Look") == 1 }
    }

    /** The page goes while the picture is still being copied. */
    @Test fun aCopyThatIsLateFindsItsMessage() {
        val graph = graph()
        val page = graph.page("a", listOf(asha), files = listOf(shared()))
        pagesGo()
        until("the copy") { store.of("a")?.draft?.attachments?.single()?.uri?.contains(".chat.files/") == true }
        assertEquals(1, copies.size)
        assertEquals("Hill.jpg", graph.page("b").composer.files.single().name)
    }

    @Test fun aLatePictureJoinsItsMessageWhereverThatIsNow() {
        val graph = graph()
        val first = graph.page("a", listOf(asha), "Meet at six")
        pagesGo()
        first.attach(listOf(photo))
        val second = graph.page("b")
        assertEquals(Draft("Meet at six", listOf(photo)), second.composer.draft())
        // The caption was changed on the new page: only the file comes, not the old words.
        second.composer.set("Meet at seven")
        first.attach(listOf(photo.copy(uri = "content://pictures/2")))
        assertEquals("Meet at seven", second.composer.text)
        assertEquals(2, second.composer.files.size)
        second.send(graph.sims.sims.value.first()) { }
        first.attach(listOf(photo))
        pagesGo()
        assertTrue("a message that is sent does not begin again", graph.page("c").isEmpty())
    }

    /** The picker of a closed page comes back while another page, open or closed as well, sends the same message. */
    @Test fun aLatePictureIsNotLostWhileItsMessageIsSent() { for (closed in listOf(false, true)) latePicture(closed) }

    private fun latePicture(closed: Boolean) {
        val fake = graph()
        val slow = CompletableDeferred<Unit>()
        val graph = object : AppGraph by fake {
            override val composer = object : ComposerRepository by fake.composer {
                override suspend fun send(request: SendRequest): MessageId { slow.await(); return fake.composer.send(request) }
            }
        }
        val first = NewMessageModel(graph, listOf(asha), "Look", emptyList(), store, "a", choices).also { pages.put("a", it) }
        first.awaitFiles()
        pagesGo()
        val second = NewMessageModel(graph, emptyList(), "", emptyList(), store, "b", choices).also { pages.put("b", it) }
        assertEquals("Look", second.composer.text)
        second.send(graph.sims.sims.value.first()) { }
        if (closed) pagesGo()
        first.attach(listOf(photo))
        slow.complete(Unit)
        until("it waits in the chat") { fake.stored()?.attachments == listOf(photo) }
        assertEquals(1, fake.sent("Look"))
        assertEquals("", fake.stored()?.body)
        closePages()
    }

    /** The time was chosen before anything was written, and the message went to its chat with the picture still to come. */
    @Test fun aLatePictureBringsItsTimeToAnOpenChat() { for (opening in listOf(false, true)) pictureWithATime(opening) }

    /** [opening]: the chat still reads its draft when the picture comes. */
    private fun pictureWithATime(opening: Boolean) {
        val graph = graph()
        val read = CompletableDeferred<Unit>()
        val slow = object : AppGraph by graph {
            override val composer = object : ComposerRepository by graph.composer {
                override fun draft(id: ConversationId) = flow { read.await(); emitAll(graph.composer.draft(id)) }
            }
        }
        val time = Choice(graph.clock.now() + hour, asGroup = null)
        val page = graph.page("a", listOf(asha))
        page.awaitFiles()
        page.composer.choice = time
        page.leave { }
        if (!opening) read.complete(Unit)
        val chat = ChatModel(slow, graph.chat, choices).also { pages.put("chat", it) }
        page.attach(listOf(photo))
        read.complete(Unit)
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
        assertEquals(listOf(photo), chat.composer.files.toList())
        assertEquals(time, chat.composer.choice)
        assertEquals(time, choices.of(graph.chat))
        closePages()
        choices.keep(graph.chat, null)
    }

    /** The chat is open again with a new caption, and closes before the picture is stored. */
    @Test fun aLatePictureStaysWhenTheChatClosesAtOnce() {
        val fake = graph()
        val slow = CompletableDeferred<Unit>()
        val graph = object : AppGraph by fake {
            override val composer = object : ComposerRepository by fake.composer {
                override suspend fun saveDraft(id: ConversationId, draft: Draft?) {
                    if (draft?.attachments.orEmpty().isNotEmpty()) slow.await()
                    fake.composer.saveDraft(id, draft)
                }
            }
        }
        val first = ChatModel(graph, fake.chat).also { pages.put("chat", it) }
        first.composer.set("Meet at six")
        pagesGo()
        val second = ChatModel(graph, fake.chat).also { pages.put("chat", it) }
        second.composer.set("Meet at seven")
        first.attach(listOf(photo))
        pagesGo()
        slow.complete(Unit)
        shadowOf(Looper.getMainLooper()).idleFor(2, TimeUnit.SECONDS)
        assertEquals(listOf(photo), fake.stored()?.attachments)
        assertTrue(fake.stored()?.body.orEmpty().contains("Meet at seven"))
    }

    /** Two pictures were picked. The first one is on its way when the page closes, and then the second one comes. */
    @Test fun aLatePictureLeavesWhatIsOnItsWayAlone() {
        val fake = graph()
        val slow = CompletableDeferred<Unit>()
        val graph = object : AppGraph by fake {
            override val composer = object : ComposerRepository by fake.composer {
                // As telephony does it: only the draft that was sent goes.
                override suspend fun send(request: SendRequest): MessageId {
                    slow.await()
                    return fake.composer.send(request.copy(fromDraft = fake.stored()?.attachments == request.attachments))
                }
            }
        }
        val second = photo.copy(uri = "content://pictures/2")
        val page = ChatModel(graph, fake.chat).also { pages.put("chat", it) }
        page.composer.set("Look")
        page.attach(listOf(photo))
        page.send(fake.sims.sims.value.first())
        pagesGo()
        page.attach(listOf(second))
        slow.complete(Unit)
        until("it waits in the chat") { second in fake.stored()?.attachments.orEmpty() }
        assertEquals(1, fake.sent("Look"))
        assertEquals(Draft("", listOf(second)), fake.stored()?.copy(simId = null))
    }

    @Test fun aLatePictureForAClosedChatJoinsItsDraft() {
        val graph = graph()
        val first = ChatModel(graph, graph.chat).also { pages.put("chat", it) }
        first.composer.set("Meet at six")
        pagesGo()
        val second = ChatModel(graph, graph.chat).also { pages.put("chat", it) }
        // Not stored yet when the picture comes.
        second.composer.set("Meet at six o'clock")
        first.attach(listOf(photo))
        assertEquals(Draft("Meet at six o'clock", listOf(photo)), second.composer.draft())
        pagesGo()
        assertEquals(Draft("Meet at six o'clock", listOf(photo)), graph.stored())
    }

    // ---------- the draft of a chat ----------

    @Test fun retryReturnsTheSameRestoredTextAfterTheBoxWasCleared() {
        val fake = graph()
        val chat = fake.chat
        val graph = object : AppGraph by fake {
            override val composer = object : ComposerRepository by fake.composer {
                override suspend fun retry(id: MessageId) {
                    if (id.value == "restored") saveDraft(chat, Draft("On my way"))
                }
            }
        }
        val page = ChatModel(graph, chat, choices).also { pages.put("chat", it) }
        repeat(2) {
            page.retry(MessageId("restored"))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("On my way", page.composer.text)
            page.saveDraft()
            page.composer.clear()
            page.saveDraft()
            shadowOf(Looper.getMainLooper()).idle()
            assertNull(fake.stored())
        }
        page.composer.set("Other text")
        page.saveDraft()
        page.composer.clear()
        page.retry(MessageId("ordinary"))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(page.composer.text.isEmpty())
    }

    @Test fun wordsTypedDuringARetryAreNotDoubled() {
        val fake = graph()
        val chat = fake.chat
        val slow = CompletableDeferred<Unit>()
        var typing = {}
        val graph = object : AppGraph by fake {
            override val composer = object : ComposerRepository by fake.composer {
                override suspend fun saveDraft(id: ConversationId, draft: Draft?) {
                    if (draft?.body != "On my way") slow.await()
                    fake.composer.saveDraft(id, draft)
                }
                override suspend fun retry(id: MessageId) = typing()
            }
        }
        val page = ChatModel(graph, chat, choices).also { pages.put("chat", it) }
        page.composer.set("On my way")
        page.saveDraft()
        shadowOf(Looper.getMainLooper()).idle()
        typing = { page.composer.set("On my way home"); page.saveDraft() }
        page.retry(MessageId("ordinary"))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("On my way home", page.composer.text)
        slow.complete(Unit)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("On my way home", fake.stored()?.body)
    }

    private fun scheduledPicture(n: Int): Message {
        val uri = "content://${context.packageName}.telephony.files/mms/M$n-photo.jpg"
        shadowOf(context.contentResolver).registerInputStreamSupplier(Uri.parse(uri)) { "picture $n".byteInputStream() }
        return Message(MessageId("out:$n"), ConversationId("source"), asha, "Photo $n", n.toLong(), outgoing = true,
            state = DeliveryState.SCHEDULED, parts = listOf(MessagePart("out:$n:0", "image/jpeg", uri, "Photo $n.jpg")))
    }

    @Test fun forwardingScheduledPicturesKeepsCopiesAfterTheOriginalsAreSent() {
        val graph = graph()
        val page = ChatModel(graph, ConversationId("source"), choices).also { pages.put("chat", it) }
        val messages = listOf(scheduledPicture(1), scheduledPicture(2))
        var opened = false
        page.forward(messages, emptyList(), graph.chat) { opened = true }
        until("forwarded") { opened || page.problem != null }
        assertTrue(opened)
        for (message in messages) shadowOf(context.contentResolver).registerInputStreamSupplier(Uri.parse(message.parts.single().uri)) { throw IOException("sent") }
        val draft = graph.stored()!!
        assertEquals("Photo 1\nPhoto 2", draft.body)
        assertEquals(listOf("Photo 1.jpg", "Photo 2.jpg"), draft.attachments.map { it.name })
        assertTrue(draft.attachments.all { ".chat.files/" in it.uri })
        assertEquals(listOf("picture 1", "picture 2"), copies.map { it.readText() }.sorted())
    }

    @Test fun forwardingScheduledPictureFromDetailsKeepsACopy() {
        val fake = graph()
        val photo = scheduledPicture(1)
        val graph = object : AppGraph by fake {
            override val messages = object : MessageRepository by fake.messages {
                override fun message(id: MessageId) = flowOf(photo)
            }
        }
        val page = DetailModel(graph, photo.id, choices.shared).also { pages.put("detail", it) }
        page.state.launchIn(page.viewModelScope)
        until("message") { page.state.value?.value != null }
        var opened = false
        page.forward(emptyList(), fake.chat) { opened = true }
        until("forwarded") { opened || page.problem != null }
        assertTrue(opened)
        assertTrue(".chat.files/" in fake.stored()!!.attachments.single().uri)
        assertEquals("picture 1", copies.single().readText())
    }

    @Test fun forwardingAnUnreadablePictureLeavesTheOldDraftAndNoPartialCopy() {
        val graph = graph()
        val page = ChatModel(graph, ConversationId("source"), choices).also { pages.put("chat", it) }
        val messages = listOf(scheduledPicture(1), scheduledPicture(2))
        shadowOf(context.contentResolver).registerInputStreamSupplier(Uri.parse(messages.last().parts.single().uri)) { throw IOException("gone") }
        val target = graph.chat
        runBlocking { graph.composer.saveDraft(target, Draft("Earlier")) }
        var opened = false
        page.forward(messages, emptyList(), target) { opened = true }
        until("the file failed") { opened || page.problem != null }
        assertEquals(R.string.chat_file_problem, page.problem)
        assertFalse(opened)
        assertEquals(Draft("Earlier"), graph.stored())
        assertTrue(copies.isEmpty())
    }

    @Test fun theDraftOfAChatKeepsItsTime() {
        val graph = graph()
        val later = graph.clock.now() + hour
        ChatModel(graph, graph.chat, choices).also { pages.put("chat", it) }.composer.apply { set("Happy birthday!"); sendAt = later }
        pagesGo()
        val again = ChatModel(graph, graph.chat, choices).also { pages.put("chat", it) }
        assertEquals("Happy birthday!", again.composer.text)
        assertEquals(later, again.composer.sendAt)
        // Sent: the next text of this chat has no time.
        again.send(graph.sims.sims.value.first())
        assertNull(choices.of(graph.chat))
        again.composer.set("See you")
        pagesGo()
        assertNull(ChatModel(graph, graph.chat, choices).also { pages.put("chat", it) }.composer.sendAt)
    }

    /** The chat is open already when the words with another SIM come to it. */
    @Test fun anOpenChatTakesTheSimOfTheNewWords() {
        val graph = graph()
        runBlocking { graph.composer.saveDraft(graph.chat, Draft("Meet at six", simId = SimId(1))) }
        val chat = ChatModel(graph, graph.chat).also { pages.put("chat", it) }
        assertEquals(SimId(1), chat.composer.pickedSim)
        runBlocking { graph.addToDraft(graph.chat, Draft("Bring the keys", simId = SimId(2))) }
        assertEquals("Meet at six\nBring the keys", chat.composer.text)
        assertEquals(SimId(2), chat.composer.pickedSim)
        pagesGo()
        assertEquals(SimId(2), graph.stored()?.simId)
    }

    @Test fun theTimeOfADraftIsOnThePageOfItsChat() {
        val graph = graph()
        choices.keep(ConversationId("t2"), Choice(graph.clock.now() + hour, null))
        runBlocking { graph.composer.saveDraft(ConversationId("t2"), Draft("Happy birthday!")) }
        val owner = object : ViewModelStoreOwner { override val viewModelStore = pages }
        show { CompositionLocalProvider(LocalViewModelStoreOwner provides owner) { ChatScreen(graph, ConversationId("t2"), nav) } }
        await("Send now instead")
        assertNotNull(rule.onAllNodes(named("Schedule") and tappable).fetchSemanticsNodes().firstOrNull())
    }
}
