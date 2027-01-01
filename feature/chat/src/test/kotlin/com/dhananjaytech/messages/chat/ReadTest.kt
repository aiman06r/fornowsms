package com.dhananjaytech.messages.chat

import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.paging.PagingData
import com.dhananjaytech.messages.chat.detail.DetailModel
import com.dhananjaytech.messages.chat.talk.ChatModel
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationRepository
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MessageRepository
import com.dhananjaytech.messages.model.MmsWaiting
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.SimId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** A message is read when the user has seen it: not before, and not never. Every word is invented. */
class ReadTest : Stage() {
    private val asha = person("t9", "Asha")
    private fun said(n: Int, waiting: MmsWaiting? = null) =
        Message(MessageId("m$n"), asha.id, "+91 90000 00042", "Invented words number $n, and some more after them", at(25, 20, 0) - n * 60_000L, simId = SimId(1), read = false, waiting = waiting)

    /** The chat as the store has it, newest first. */
    private inner class Store(private val fake: FakeAppGraph, first: List<Message>) : AppGraph by fake {
        val all = MutableStateFlow(first)
        /** So many of the next writes are refused by Android, without an error. */
        var refuses = 0
        /** "All that was there when the chat opened." */
        var wholeChat = 0

        fun isRead(n: Int) = all.value.first { it.id.value == "m$n" }.read
        private fun write(which: (Message) -> Boolean) {
            if (refuses > 0) refuses-- else all.update { list -> list.map { if (which(it)) it.copy(read = true) else it } }
        }

        override val conversations = object : ConversationRepository by fake.conversations {
            override fun conversation(id: ConversationId): Flow<Conversation?> =
                all.map { list -> asha.copy(last = list.first(), unreadCount = list.count { !it.read }, readThrough = list.size.toLong()) }
            override fun siblings(id: ConversationId): Flow<List<Conversation>> = flowOf(emptyList())
            override suspend fun markRead(id: ConversationId, through: Conversation?) {
                wholeChat++
                write { it.waiting == null }
            }
        }
        override val messages = object : MessageRepository by fake.messages {
            override fun paged(conversationId: ConversationId, binned: Boolean): Flow<PagingData<Message>> = all.map { PagingData.from(it, idle) }
            override fun message(id: MessageId): Flow<Message?> = all.map { list -> list.firstOrNull { it.id == id } }
            override suspend fun indexOf(conversationId: ConversationId, id: MessageId): Int? = all.value.indexOfFirst { it.id == id }.takeIf { it >= 0 }
            override suspend fun apply(ids: Set<MessageId>, action: MessageAction) { if (action == MessageAction.MARK_READ) write { it.id in ids } }
        }
    }

    private fun store(vararg messages: Message) = Store(graph(), messages.toList())
    private fun long() = Store(graph(), List(60) { said(it) })
    private fun settle() = shadowOf(Looper.getMainLooper()).idleFor(50, TimeUnit.MILLISECONDS)

    /** Lets the main thread work before each look: `waitUntil` alone only moves the clock. */
    private fun becomes(what: () -> Boolean) = rule.waitUntil(5_000) { rule.waitForIdle(); what() }

    // ---------- opened at a search result ----------

    @Test fun aSearchResultReadsOnlyWhatIsSeen() {
        val store = long()
        chat("t9", store, focus = "m40")
        await("number 40,")
        becomes { store.isRead(40) }
        assertEquals("nothing below it was seen", emptyList<Int>(), (0..20).filter(store::isRead))
        assertEquals(0, store.wholeChat)
        // The rest is read when the user comes to it.
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        becomes { store.isRead(0) }
        assertFalse("jumped over", store.isRead(20))
    }

    /** The app shows no notification for a chat from the first "true" on. */
    @Test fun theChatSaysWhenItsNewestMessageIsThere() {
        val store = long()
        val told = mutableListOf<Boolean>()
        var open by mutableStateOf(true)
        show { if (open) ChatScreen(store, asha.id, nav, focusMessage = MessageId("m40"), onNewestShown = { told += it }) }
        becomes { store.isRead(40) }
        rule.waitForIdle()
        assertEquals(emptyList<Boolean>(), told)
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        becomes { told.isNotEmpty() }
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(30)
        rule.waitForIdle()
        assertEquals("who scrolls up again still follows the chat", listOf(true), told)
        open = false
        rule.waitForIdle()
        assertEquals(listOf(true, false), told)
    }

    @Test fun aSearchResultAtTheEndOpensTheChatLikeAnyOther() {
        val store = long()
        chat("t9", store, focus = "m0")
        becomes { store.all.value.all { it.read } }
        assertEquals(1, store.wholeChat)
    }

    @Test fun theChatItselfReadsAll() {
        val store = long()
        chat("t9", store)
        becomes { store.all.value.all { it.read } }
        assertEquals(1, store.wholeChat)
    }

    // ---------- Android refuses ----------

    @Test fun whatAndroidRefusedIsAskedAgainAtTheNextLook() {
        val store = store(said(0), said(1)).apply { refuses = 1 }
        val model = ChatModel(store, asha.id)
        model.readVisible(store.all.value, false); settle()
        assertFalse(store.isRead(0))
        model.readVisible(store.all.value, false); settle()
        assertTrue(store.isRead(0) && store.isRead(1))
    }

    @Test fun aRefusedOpeningIsAskedAgainToo() {
        val store = store(said(0), said(1)).apply { refuses = 1 }
        val model = ChatModel(store, asha.id)
        val opening = asha.copy(last = store.all.value.first(), unreadCount = 2, readThrough = 2)
        model.readOpening(opening, store.all.value, moneyClosed = false, atNewest = true); settle()
        assertFalse(store.isRead(0))
        model.readOpening(opening, store.all.value, moneyClosed = false, atNewest = true); settle()
        assertTrue(store.isRead(0) && store.isRead(1))
        assertEquals(2, store.wholeChat)
    }

    /** The page of one message, as [DetailModel] sees it. */
    private fun page(store: Store, use: (DetailModel) -> Unit) {
        val scope = CoroutineScope(Dispatchers.Main.immediate)
        val model = DetailModel(store, MessageId("m0"))
        scope.launch { model.state.collect { } }
        settle()
        use(model)
        scope.cancel()
    }

    @Test fun thePageOfAMessageAsksAgainToo() {
        val store = store(said(0)).apply { refuses = 1 }
        page(store) { model ->
            model.read(); settle()
            assertFalse(store.isRead(0))
            model.read(); settle()
            assertTrue(store.isRead(0))
        }
    }

    /** "Correct the details" of a visit that had only a day. */
    @Test fun aDayGetsTheTimeThatTheUserChooses() {
        val graph = FakeAppGraph()
        val visit = runBlocking { graph.reminders.reminders(ReminderFilter.ALL).first() }.first { it.kind == ReminderKind.DOCTOR && it.sourceMessageId != null }
        val event = (visit.detail ?: runBlocking { graph.messages.message(visit.sourceMessageId!!).first()!!.insight!!.detail }) as Detail.Event
        runBlocking { graph.reminders.save(visit.copy(title = "Mother", allDay = true, detail = event.copy(dayOnly = true))) }
        val model = DetailModel(graph, visit.sourceMessageId!!)
        val scope = CoroutineScope(Dispatchers.Main.immediate)
        scope.launch { model.state.collect { } }
        settle()
        model.facts(event.copy(at = event.at!! + 3_600_000, dayOnly = false)); settle()
        val now = runBlocking { graph.reminders.reminder(visit.id).first()!! }
        assertEquals(event.at!! + 3_600_000 to false, now.at to now.allDay)
        assertEquals("the user's own title stays", "Mother", now.title)
        model.facts(event.copy(at = event.at!! + 3_600_000, dayOnly = false, title = "Dr Asha")); settle()
        assertEquals("Dr Asha", runBlocking { graph.reminders.reminder(visit.id).first()!!.title })
        scope.cancel()
    }

    /** The steps begin at 9 AM. When that is the time of the visit, nothing has to be changed. */
    @Test fun nineCanBeTheTimeToo() {
        val graph = FakeAppGraph()
        val visit = runBlocking { graph.reminders.reminders(ReminderFilter.ALL).first() }.first { it.kind == ReminderKind.DOCTOR && it.sourceMessageId != null }
        val event = (visit.detail ?: runBlocking { graph.messages.message(visit.sourceMessageId!!).first()!!.insight!!.detail }) as Detail.Event
        val nine = java.time.Instant.ofEpochMilli(event.at!!).atZone(java.time.ZoneId.of(graph.clock.zone)).toLocalDate().atTime(9, 0).atZone(java.time.ZoneId.of(graph.clock.zone)).toInstant().toEpochMilli()
        runBlocking { graph.reminders.save(visit.copy(at = nine, allDay = true, detail = event.copy(at = nine, dayOnly = true))) }
        detail(visit.sourceMessageId!!.value, graph)
        await("Correct the details"); tap("Correct the details")
        await("Save"); tap("Time", part = true); tap("Save")
        rule.waitUntil(10_000) { !runBlocking { graph.reminders.reminder(visit.id).first()!!.allDay } }
        assertEquals(nine, runBlocking { graph.reminders.reminder(visit.id).first()!!.at })
    }

    // ---------- a picture message that waits for its download ----------

    private val waits = MmsWaiting(240_000, at(28, 9, 0))
    private fun Store.pictureComes() { all.update { list -> list.map { it.copy(waiting = null) } } }

    @Test fun aWaitingPictureIsReadWhenItHasCome() {
        val store = store(said(0, waits), said(1))
        chat("t9", store)
        await("Picture message")
        becomes { store.isRead(1) }
        assertFalse(store.isRead(0))
        store.pictureComes()
        becomes { store.isRead(0) }
    }

    @Test fun aWaitingPictureThatIsSeenLaterIsReadWhenItHasCome() {
        val store = store(said(0, waits))
        val model = ChatModel(store, asha.id)
        model.readVisible(store.all.value, false); settle()
        assertFalse(store.isRead(0))
        store.pictureComes()
        model.readVisible(store.all.value, false); settle()
        assertTrue(store.isRead(0))
    }

    @Test fun thePageOfAWaitingPictureDoesTheSame() {
        val store = store(said(0, waits))
        detail("m0", store)
        assertFalse(store.isRead(0))
        store.pictureComes()
        becomes { store.isRead(0) }
    }
}
