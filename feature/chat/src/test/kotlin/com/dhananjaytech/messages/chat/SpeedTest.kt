@file:OptIn(InternalComposeTracingApi::class)

package com.dhananjaytech.messages.chat

import android.view.View
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.paging.InvalidatingPagingSourceFactory
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ContactRepository
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationRepository
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MessageRepository
import com.dhananjaytech.messages.model.MoneyEntry
import com.dhananjaytech.messages.model.MoneyFacts
import com.dhananjaytech.messages.model.MoneyRepository
import com.dhananjaytech.messages.model.Participant
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.ReminderRepository
import com.dhananjaytech.messages.model.SearchHit
import com.dhananjaytech.messages.model.SearchQuery
import com.dhananjaytech.messages.model.SearchRepository
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private const val MANY = 5_000

/** A chat of 5,000 messages: what is asked of the store and what is composed, for each thing a finger does. Frame times need a phone. */
class SpeedTest : Stage() {
    private val composed = ArrayList<String>()
    private val asked = AtomicInteger()
    private val pages = AtomicInteger()
    private lateinit var view: View

    @Before fun listen() = Composer.setTracer(
        object : CompositionTracer {
            override fun isTraceInProgress() = true
            override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) { if ("messages.chat." in info) composed += info }
            override fun traceEventEnd() = Unit
        },
    )

    @After fun quiet() = Composer.setTracer(null)

    /** One question to the store each time somebody begins to listen. */
    private fun <T> Flow<T>.counted(): Flow<T> = flow { asked.incrementAndGet(); collect { emit(it) } }

    /** Reads by place, as Room does, and can jump. */
    private inner class Rows<T : Any>(private val all: List<T>, private val first: Int) : PagingSource<Int, T>() {
        override val jumpingSupported get() = true
        override fun getRefreshKey(state: PagingState<Int, T>) = state.anchorPosition?.let { maxOf(0, it - first / 2) }
        override suspend fun load(params: LoadParams<Int>): LoadResult<Int, T> {
            pages.incrementAndGet()
            val key = params.key ?: 0
            val from = when (params) {
                is LoadParams.Prepend -> maxOf(0, key - params.loadSize)
                is LoadParams.Append -> key
                is LoadParams.Refresh -> if (key >= all.size) maxOf(0, all.size - params.loadSize) else key
            }
            val to = if (params is LoadParams.Prepend) key else minOf(from + params.loadSize, all.size)
            return LoadResult.Page(all.subList(from, to), from.takeIf { it > 0 }, to.takeIf { it < all.size }, from, all.size - to)
        }
    }

    private inner class Big(val fake: FakeAppGraph, val chat: Conversation, first: List<Message>) : AppGraph by fake {
        val all = MutableStateFlow(first)
        private val sources = InvalidatingPagingSourceFactory { Rows(all.value, 100) }
        private val bills = first.filter { it.insight?.detail is Detail.Bill }.associate { it.id to Reminder(ReminderId("r-${it.id.value}"), ReminderKind.BILL, "Sample Card", at(28, 0, 0), sourceMessageId = it.id) }
        val payments = first.filter { it.insight?.kind == MessageKind.TRANSACTION || it.insight?.kind == MessageKind.BILL }.mapTo(HashSet()) { it.id }

        fun add(message: Message) {
            all.value = listOf(message) + all.value
            sources.invalidate()
        }

        override val conversations = object : ConversationRepository by fake.conversations {
            override fun conversation(id: ConversationId): Flow<Conversation?> = all.map { chat.copy(last = it.first()) }
            override fun siblings(id: ConversationId): Flow<List<Conversation>> = flowOf(emptyList())
        }
        override val messages = object : MessageRepository by fake.messages {
            override fun paged(conversationId: ConversationId, binned: Boolean): Flow<PagingData<Message>> =
                Pager(PagingConfig(50, 50, true, 100, jumpThreshold = 300), pagingSourceFactory = sources).flow
            override fun message(id: MessageId): Flow<Message?> = flowOf(all.value.firstOrNull { it.id == id })
            override suspend fun indexOf(conversationId: ConversationId, id: MessageId): Int? = all.value.indexOfFirst { it.id == id }.takeIf { it >= 0 }
            override suspend fun apply(ids: Set<MessageId>, action: MessageAction) = Unit
        }
        override val reminders = object : ReminderRepository by fake.reminders {
            override fun forMessage(id: MessageId): Flow<Reminder?> = flowOf(bills[id]).counted()
            override fun forMessages(ids: Set<MessageId>): Flow<Map<MessageId, Reminder>> = if (ids.isEmpty()) flowOf(emptyMap()) else flowOf(bills.filterKeys(ids::contains)).counted()
        }
        override val money = object : MoneyRepository by fake.money {
            override fun entry(messageId: MessageId): Flow<MoneyEntry?> = flowOf(null).counted()
            override fun correction(messageId: MessageId): Flow<Correction?> = flowOf(null).counted()
            override fun spendCategory(messageId: MessageId): Flow<String?> = flowOf(null).counted()
            override fun forMessages(ids: Set<MessageId>): Flow<Map<MessageId, MoneyFacts>> = if (ids.isEmpty()) flowOf(emptyMap()) else flowOf(emptyMap<MessageId, MoneyFacts>()).counted()
        }
        override val search = object : SearchRepository by fake.search {
            private fun hits(query: SearchQuery) = all.value.filter { it.body.contains(query.text, ignoreCase = true) && !(query.withoutPayments && it.id in payments) }.map { SearchHit(it, chat.title) }
            override fun search(query: SearchQuery): Flow<PagingData<SearchHit>> = Pager(PagingConfig(40, 40, false, 80)) { Rows(hits(query), 80) }.flow
            override fun count(query: SearchQuery): Flow<Int> = flowOf(hits(query).size).counted()
            override suspend fun hit(query: SearchQuery, place: Int): SearchHit? { asked.incrementAndGet(); return hits(query).getOrNull(place) }
        }
    }

    private val bank = company("i1", "Sample Bank", "JD-SAMPLE-S", CategoryId.MONEY)
    private val friend = person("t9", "Asha")

    /** One message every 40 minutes: a payment, a bill, a parcel, an old code, and words. */
    private fun fromBank(n: Int): Message {
        val time = at(25, 9, 0) - n * 2_400_000L
        val message = when (n % 5) {
            0 -> companyMessage("b$n", bank, "Rs ${n + 100} paid to Shop $n from A/c XX2468.", Detail.Transaction(rupees(n + 100), false, "Shop $n", "2468", null, null, time, "groceries", null), MessageKind.TRANSACTION)
            1 -> companyMessage("b$n", bank, "Card bill of Rs ${n + 100} is due on 28 Dec. More: sample-bank.example/help", Detail.Bill("Sample Card", rupees(n + 100), null, at(28, 0, 0), "1470", "credit_card_bill"), MessageKind.BILL)
            2 -> companyMessage("b$n", bank, "Your parcel $n is on the way.", Detail.Parcel("Parcel $n", null, null, Detail.Parcel.Stage.SHIPPED, null, null), MessageKind.ORDER)
            3 -> companyMessage("b$n", bank, "${100_000 + n} is the code for Login.", Detail.Otp("${100_000 + n}", "Login", null, time + 600_000), MessageKind.OTP)
            else -> companyMessage("b$n", bank, "News number $n of the bank. Pay by app.", null)
        }
        return message.copy(at = time, read = true)
    }

    private fun fromFriend(n: Int) = Message(
        MessageId("f$n"), friend.id, friend.senderIds.first(), "Invented words number $n, and some more after them", at(25, 9, 0) - n * 900_000L, outgoing = n % 3 == 0, read = true,
        state = if (n % 3 == 0) com.dhananjaytech.messages.model.DeliveryState.DELIVERED else com.dhananjaytech.messages.model.DeliveryState.NONE,
    )

    private val log = StringBuilder()

    private class Counts(val composed: Int, val bubbles: Int, val asked: Int, val pages: Int)

    /** Runs [work] and says how much of the chat was composed, how many questions the store got and how many pages it read. */
    private fun measure(name: String, work: () -> Unit): Counts {
        rule.waitForIdle()
        composed.clear(); asked.set(0); pages.set(0)
        work()
        rule.waitForIdle()
        val names = composed.map { it.substringBefore(" (").substringAfter("messages.chat.") }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
        val bubbles = names.filter { it.key.endsWith(".MessageItem") || it.key.endsWith(".CompanyItem") }.sumOf { it.value }
        val now = Counts(composed.size, bubbles, asked.get(), pages.get())
        log.appendLine("$name: composed ${now.composed}, messages ${now.bubbles}, asked ${now.asked}, pages ${now.pages}")
        log.appendLine("    " + names.take(14).joinToString { "${it.key} ${it.value}" })
        return now
    }

    private fun write(name: String) = File("build/outputs/roborazzi/speed_$name.txt").run { parentFile?.mkdirs(); writeText(log.toString()) }

    private fun open(big: Big, wait: String, spec: DesignSpec = Moving) {
        show(spec) {
            view = LocalView.current
            ChatScreen(big, big.chat.id, nav)
        }
        await(wait)
    }

    private fun list() = rule.onAllNodes(hasScrollToIndexAction()).let { all -> all[all.fetchSemanticsNodes().indexOfFirst { SemanticsProperties.VerticalScrollAxisRange in it.config }] }

    /** The keyboard comes up in twelve frames. */
    private fun keyboard(up: Boolean) {
        val steps = 1..12
        for (i in if (up) steps else steps.reversed()) {
            val high = if (up) 50 * i else 50 * (i - 1)
            rule.runOnUiThread { ViewCompat.dispatchApplyWindowInsets(view, WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, high)).build()) }
            rule.waitForIdle()
        }
    }

    private fun boxTop() = rule.onAllNodes(hasSetTextAction()).onLast().fetchSemanticsNode().boundsInRoot.top

    private fun letters(words: String) = words.forEach { rule.onAllNodes(hasSetTextAction()).onLast().performTextInput(it.toString()); rule.waitForIdle() }

    @Test fun aChatWithAFriend() {
        val big = Big(graph(), friend, List(MANY, ::fromFriend))
        measure("open") { open(big, "number 0,") }
        measure("20 flings") { repeat(20) { list().performTouchInput { swipeDown(durationMillis = 120) }; rule.waitForIdle() } }
        measure("at rest") { rule.mainClock.advanceTimeBy(3_000) }
        measure("back to the newest") { tap("Go to the newest message") }
        measure("the list settles") { rule.mainClock.advanceTimeBy(2_000) }
        val top = boxTop()
        measure("keyboard opens, 12 frames") { keyboard(true) }
        assertTrue("the keyboard moved nothing: $top, ${boxTop()}", boxTop() < top - 300)
        measure("keyboard closes, 12 frames") { keyboard(false) }
        measure("keyboard opens again") { keyboard(true) }
        measure("keyboard closes again") { keyboard(false) }
        measure("first letter") { letters("H") }
        val letters = measure("20 more letters") { letters("ello, are you there?") }
        assertTrue("${letters.composed} for 20 letters", letters.composed <= 20)
        measure("a new message") { big.add(fromFriend(-1).copy(body = "One more from Asha")); await("One more from Asha") }
        write("friend")
    }

    @Test fun aChatWithABank() {
        val big = Big(graph(), bank, List(MANY, ::fromBank))
        val open = measure("open") { open(big, "Shop 0") }
        assertTrue("${open.asked} questions to open a chat", open.asked <= 6)
        val flings = measure("20 flings") { repeat(20) { list().performTouchInput { swipeDown(durationMillis = 120) }; rule.waitForIdle() } }
        // Two questions for each page of the chat, not four for each message.
        assertTrue("${flings.asked} questions for ${flings.bubbles} messages", flings.asked <= 120)
        assertEquals("at rest nothing is composed", 0, measure("at rest") { rule.mainClock.advanceTimeBy(3_000) }.composed)
        measure("a new message") { big.add(fromBank(-1).copy(body = "One more from the bank")); rule.waitForIdle() }
        write("bank")
    }

    /** From a notification or the search of all chats. The rows on the way are not loaded, and they are taller than their empty places. */
    @Test fun anOldMessageIsOnTheScreenWhenTheChatOpensAtIt() {
        val big = Big(graph(), bank, List(MANY, ::fromBank))
        show(Light) { ChatScreen(big, bank.id, nav, focusMessage = MessageId("b2504")) }
        await("News number 2504 ")
        rule.mainClock.advanceTimeBy(3_000)
        await("News number 2504 ")
    }

    /** 20 people and the groups are one card, but only the rows on the screen are made. */
    @Test fun aNewMessageMakesOnlyThePeopleOnTheScreen() {
        val fake = graph()
        val people = List(20) { Participant("+91 90000 001%02d".format(it), "Person number $it") }
        val many = object : AppGraph by fake {
            override val contacts = object : ContactRepository by fake.contacts { override fun frequent(limit: Int): Flow<List<Participant>> = flowOf(people) }
        }
        measure("a new message opens") { show(Moving) { NewMessageScreen(many, freshNav) }; await("Person number 0") }
        val rows = Regex("""PersonRow (\d+)""").find(log)?.groupValues?.get(1)?.toInt() ?: 0
        write("new")
        assertTrue("$rows of 20 people were made", rows in 5..14)
        list().performScrollToNode(hasText("Book Club", substring = true))
    }

    @Test fun aSearchWhileMoneyIsLocked() {
        val fake = graph(Proto.copy(lock = LockSettings(chats = setOf(bank.id)).with(LockScope.MONEY, true)))
        fake.lock.lockNow()
        val big = Big(fake, bank, List(MANY, ::fromBank))
        open(big, "News number 4 ", Light)
        tap("More")
        await("Search in this chat")
        tap("Search in this chat")
        // In every bill, every payment and all the news.
        val find = measure("search, Money locked") { type("pa"); await("1 of 2000") }
        assertTrue("${find.pages} pages read", find.pages <= 2)
        // One step back from the first is the last of all, far from what is loaded.
        measure("to the last hit") {
            tap("Newer match")
            await("2000 of 2000")
            await("News number ${MANY - 1} ")
        }
        measure("to the first hit") { tap("Older match"); await("1 of 2000"); await("Your parcel 2 is") }
        fake.lock.unlock(LockScope.MONEY)
        await("1 of 3000")
        fake.lock.lockNow()
        await("1 of 2000")
        write("search")
    }
}
