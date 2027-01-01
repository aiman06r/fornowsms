package com.dhananjaytech.messages.chat

import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performFirstLinkClick
import androidx.lifecycle.ViewModelStore
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.dhananjaytech.messages.chat.talk.Arrivals
import com.dhananjaytech.messages.chat.talk.ChatModel
import com.dhananjaytech.messages.chat.talk.rememberFirstChoice
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.fake.FakeClock
import com.dhananjaytech.messages.fake.FakeData
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.Why
import com.dhananjaytech.messages.intel.WhyCode
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ComposerRepository
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MessageRepository
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.SendRequest
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** What the second review found in the chat. Every name and number is invented. */
class SecondReviewTest : Stage() {
    private val friend = person("t9", "Asha")
    private fun words(id: String, body: String, minute: Int = 0) = Message(MessageId(id), friend.id, friend.senderIds.first(), body, at(25, 9, minute), read = true)

    // 3

    @Test fun aReminderOfOnesOwnIsSeenUnderItsMessage() {
        val fake = graph()
        val plain = words("p1", "Bring the blue folder")
        runBlocking { fake.reminders.save(Reminder(ReminderId(""), ReminderKind.OWN, "Bring the blue folder", FakeData.NOW + 7_200_000, allDay = false, sourceMessageId = plain.id)) }
        chat("t9", OneChat(fake, friend, listOf(plain)))
        await("Bring the blue folder")
        await("Reminder")
    }

    // 4

    /** Keeps the draft as telephony does. [removes] = false: a full phone, where the draft of a sent message stays and is only marked. */
    private class Store(private val fake: FakeAppGraph, val removes: Boolean = true, val gate: CompletableDeferred<Unit> = CompletableDeferred(Unit)) : AppGraph by fake {
        val kept = MutableStateFlow<Draft?>(null)
        private var sent: Draft? = null
        override val composer = object : ComposerRepository by fake.composer {
            override fun draft(conversationId: ConversationId): Flow<Draft?> = flow { gate.await(); emitAll(kept) }.map { it.takeUnless { d -> d != null && d.body == sent?.body } }
            override suspend fun saveDraft(conversationId: ConversationId, draft: Draft?) { kept.value = draft }
            override suspend fun send(request: SendRequest): MessageId {
                sent = Draft(request.body, simId = request.simId)
                if (removes) kept.value = null
                return MessageId("s1")
            }
            override suspend fun cancel(id: MessageId) {
                val back = sent ?: return
                sent = null
                // What was typed since stays, under the message that comes back.
                val typed = kept.value?.body.orEmpty()
                val body = if (typed == back.body) typed else listOf(back.body, typed).filter { it.isNotBlank() }.joinToString("\n")
                kept.value = Draft(body, simId = back.simId)
            }
        }
    }

    private fun settle(ms: Long = 0) {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
    }

    private fun ChatModel.write(text: String) {
        composer.set(text)
        settle()
        saveDraft()
        settle()
    }

    private fun undo(store: Store, then: String?): String {
        val model = ChatModel(store, ConversationId("t2"))
        settle()
        // The user chose a SIM, so the words come back exactly as they were stored.
        model.composer.pickedSim = store.sims.sims.value.first().id
        model.write("On my way")
        model.send(store.sims.sims.value.first())
        settle()
        assertEquals("", model.composer.text)
        if (then != null) model.write(then)
        model.cancel(MessageId("s1"))
        settle(1_000)
        return model.composer.text
    }

    @Test fun undoBringsTheWordsBack() = assertEquals("On my way", undo(Store(graph()), null))
    @Test fun undoBringsTheWordsBackWhenTheirDraftCouldNotBeRemoved() = assertEquals("On my way", undo(Store(graph(), removes = false), null))
    @Test fun undoKeepsWhatWasTypedSinceOnce() = assertEquals("On my way\nSee you", undo(Store(graph()), "See you"))

    @Test fun wordsTypedBeforeTheDraftIsReadAreKeptWhenTheChatCloses() {
        val store = Store(graph(), gate = CompletableDeferred())
        store.kept.value = Draft("Old words")
        val screen = ViewModelStore()
        val model = ChatModel(store, ConversationId("t2"))
        screen.put("chat", model)
        settle()
        model.composer.set("New words")
        settle()
        screen.clear()
        settle()
        store.gate.complete(Unit)
        settle(1_000)
        assertEquals("Old words\nNew words", store.kept.value?.body)
    }

    @Test fun wordsTypedBeforeTheDraftIsReadAreStoredWithoutAnotherLetter() {
        val store = Store(graph(), gate = CompletableDeferred())
        val model = ChatModel(store, ConversationId("t2"))
        settle()
        model.composer.set("New words")
        settle()
        store.gate.complete(Unit)
        settle(1_000)
        assertEquals("New words", store.kept.value?.body)
    }

    // 6

    @Test fun aLinkOfATrustedSenderIsNoScam() {
        val chat = stranger().copy(why = listOf(Why(WhyCode.ALLOWED)))
        chat("s9", OneChat(graph(), chat, listOf(trap(chat))))
        await("Your bank account closes")
        assertFalse("Likely a scam" in everything())
        rule.onAllNodes(named("Your bank account closes", true), useUnmergedTree = true).onFirst().performFirstLinkClick()
        rule.waitForIdle()
        assertEquals(emptyList<String>(), opened)
    }

    // 12: the search waits for a chat that could not be read, and goes on after "Try again".

    @Test fun aSearchGoesOnAfterTryAgain() {
        val all = List(400) { words("p$it", if (it == 350) "The blue folder" else "Words number $it").copy(at = at(25, 9, 0) - it * 60_000L) }
        var broken = true
        val one = OneChat(graph(), friend, all)
        val graph = object : AppGraph by one {
            override val messages = object : MessageRepository by one.messages {
                override fun paged(conversationId: ConversationId, binned: Boolean): Flow<PagingData<Message>> = Pager(PagingConfig(50, 50, true, 100, jumpThreshold = 300)) {
                    object : PagingSource<Int, Message>() {
                        override val jumpingSupported get() = true
                        override fun getRefreshKey(state: PagingState<Int, Message>) = state.anchorPosition?.let { maxOf(0, it - 50) }
                        override suspend fun load(params: LoadParams<Int>): LoadResult<Int, Message> {
                            if (broken) return LoadResult.Error(IOException("not read"))
                            val from = if (params is LoadParams.Prepend) maxOf(0, params.key!! - params.loadSize) else params.key ?: 0
                            val to = if (params is LoadParams.Prepend) params.key!! else minOf(all.size, from + params.loadSize)
                            return LoadResult.Page(all.subList(from, to), from.takeIf { it > 0 }, to.takeIf { it < all.size }, from, all.size - to)
                        }
                    }
                }.flow
            }
        }
        chat("t9", graph)
        await("Try again")
        tap("More")
        await("Search in this chat")
        tap("Search in this chat")
        type("blue folder")
        await("1 of 1")
        broken = false
        tap("Try again")
        await("The blue folder")
        rule.mainClock.advanceTimeBy(3_000)
        await("The blue folder")
    }

    // 14

    @Test fun onlyWhatCameIsNew() {
        val (first, second, third) = listOf(words("a", "One", 1), words("b", "Two", 2), words("c", "Three", 3))
        val arrivals = Arrivals()
        assertFalse(arrivals.see(second))
        assertTrue(arrivals.see(third))
        assertFalse("the newest was deleted", arrivals.see(second))
        assertFalse("and came back", arrivals.see(third))
        assertFalse(arrivals.see(second))
        assertFalse(arrivals.see(first))
        assertTrue("a new one after that", arrivals.see(words("d", "Four", 2)))
    }

    @Test fun aCodeThatRanOutWhileTheAppWasAwayIsNeverBright() {
        val bank = company("i1", "Sample Bank", "JD-SAMPLE-S", CategoryId.OTP)
        val clock = FakeClock()
        var list by mutableStateOf(emptyList<Message>())
        val shown = ArrayList<MessageId?>()
        show { shown += rememberFirstChoice(list, true, clock).code }
        val sent = FakeData.NOW + 15 * 60_000
        clock.time = FakeData.NOW + 30 * 60_000
        list = listOf(companyMessage("c1", bank, "161803 is the code for Login.", Detail.Otp("161803", "Login", null, sent + 10 * 60_000), MessageKind.OTP).copy(at = sent))
        rule.waitForIdle()
        assertTrue(shown.size > 1)
        assertEquals(emptyList<MessageId>(), shown.filterNotNull())
    }
}
