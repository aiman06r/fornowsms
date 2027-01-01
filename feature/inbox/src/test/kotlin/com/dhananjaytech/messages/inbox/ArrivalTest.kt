package com.dhananjaytech.messages.inbox

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.paging.PagingData
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.fake.FakeData
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.CategoryRepository
import com.dhananjaytech.messages.model.ChatMark
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationRepository
import com.dhananjaytech.messages.model.HomeContent
import com.dhananjaytech.messages.model.HomeRepository
import com.dhananjaytech.messages.model.SearchQuery
import com.dhananjaytech.messages.model.SearchRepository
import com.dhananjaytech.messages.model.SimFilter
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What Home does when one SMS arrives: how much of the page is composed again, and which questions the database gets. */
@OptIn(InternalComposeTracingApi::class)
class ArrivalTest : Stage() {
    /** Functions of this module that ran, not those that Compose skipped. */
    private val ran = ConcurrentLinkedQueue<String>()

    private fun count() {
        ran.clear()
        Composer.setTracer(object : CompositionTracer {
            override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) { ran += info }
            override fun traceEventEnd() = Unit
            override fun isTraceInProgress() = true
        })
    }

    @After fun stopCounting() { Composer.setTracer(null) }

    private fun runs(name: String) = ran.count { it.substringBefore(' ').substringAfterLast('.') == name }

    /** Each open flow is one query when the tables change, because Room reads all of them again. */
    private class Asked(base: AppGraph, val chats: OwnChats) : AppGraph by base {
        val open = ConcurrentHashMap<String, AtomicInteger>()
        private fun <T> Flow<T>.asked(name: String): Flow<T> = onStart { open.getOrPut(name, ::AtomicInteger).incrementAndGet() }.onCompletion { open.getValue(name).decrementAndGet() }
        private fun ConversationFilter.name() = (category?.value ?: "-") + " " + folder.name.lowercase() + (pinned?.let { " pinned=$it" } ?: "")

        override val conversations: ConversationRepository = object : ConversationRepository by chats {
            override fun paged(filter: ConversationFilter): Flow<PagingData<Conversation>> = chats.paged(filter).asked("paged " + filter.name())
            override fun top(filter: ConversationFilter, limit: Int): Flow<List<Conversation>> = chats.top(filter, limit).asked("top " + filter.name() + " of $limit")
            override fun marks(filter: ConversationFilter): Flow<List<ChatMark>> = chats.marks(filter).asked("marks " + filter.name())
            override fun count(filter: ConversationFilter): Flow<Int> = chats.count(filter).asked("count " + filter.name())
        }
        override val home: HomeRepository = object : HomeRepository {
            // The database reads the sections again after each message and gives equal ones.
            override fun content(sim: SimFilter): Flow<List<HomeContent>> = combine(base.home.content(sim), chats.all) { c, _ -> c.toList() }.asked("home")
        }
        override val categories: CategoryRepository = object : CategoryRepository by base.categories {
            override fun unreadCounts(sim: SimFilter): Flow<Map<CategoryId, Int>> =
                chats.all.map { list -> list.groupBy { it.category }.mapValues { (_, l) -> l.sumOf { it.unreadCount } } + (CategoryId.ALL to list.sumOf { it.unreadCount }) }.asked("unread")
        }
        override val search: SearchRepository = object : SearchRepository by base.search {
            override fun count(query: SearchQuery): Flow<Int> = base.search.count(query).asked("search count")
        }
        fun now(): Map<String, Int> = open.mapValues { it.value.get() }.filterValues { it > 0 }.toSortedMap()
    }

    private fun asked(): Asked = graph().let { Asked(it, OwnChats(it.conversations)) }

    private fun settle() = repeat(8) { Thread.sleep(25); rule.waitForIdle() }

    @Test fun oneMessage() {
        val graph = asked()
        home(graph, Moving)
        rule.mainClock.advanceTimeBy(2_000)
        settle()
        assertEquals(mapOf("count all inbox" to 1, "home" to 1, "paged all inbox" to 1, "unread" to 1), graph.now())
        count()
        graph.chats.receive("t5", "See you at 5", FakeData.NOW)
        await("See you at 5", substring = true)
        settle()
        // The new row, and the one that is no longer the first of its card. Cards and ticket stay as they are.
        assertTrue("${runs("ListRow")} rows", runs("ListRow") <= 2)
        assertTrue("${runs("InboxPage")} pages", runs("InboxPage") <= 1)
        listOf("Ticket", "CardStrip", "StripCard").forEach { assertEquals(it, 0, runs(it)) }
        println("ARRIVAL all ${ran.size}, " + listOf("Home", "HomeBody", "InboxPage", "ListRow", "ChatRow").joinToString { "$it ${runs(it)}" })
    }

    /** The same, but nothing on the page is new: the message went to a chat in the archive, or a table changed for another reason. */
    @Test fun nothingNew() {
        val graph = asked()
        home(graph, Moving)
        rule.mainClock.advanceTimeBy(2_000)
        settle()
        count()
        graph.chats.all.value = graph.chats.all.value.map { it.copy() }.let { it + it.last().copy(id = ConversationId("z"), last = it.last().last!!.copy(at = 1)) }
        settle()
        listOf("ListRow", "ChatRow", "Ticket", "CardStrip").forEach { assertEquals(it, 0, runs(it)) }
    }

    @Test fun tabsThatWereOpened() {
        val graph = asked()
        home(graph)
        listOf("Personal", "Bills", "All").forEach { name ->
            rule.onNode(hasContentDescription(name, substring = true) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected) and !hasContentDescription("All tabs")).performScrollTo().performClick()
            settle()
        }
        val twice = graph.now().filterValues { it > 1 }
        assertTrue("asked more than once: $twice", twice.isEmpty())
        assertEquals(10, graph.now().size)
    }

    @Test fun leavingManyTabsKeepsAtMostThreePagingSubscriptions() {
        val graph = asked()
        home(graph)
        for (name in listOf("Personal", "Bills", "Travel", "Services", "All")) {
            rule.onNode(hasContentDescription(name, substring = true) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected) and !hasContentDescription("All tabs")).performScrollTo().performClick()
            settle()
        }
        val pages = graph.now().filterKeys { it.startsWith("paged ") }
        assertEquals(1, pages["paged all inbox"])
        assertTrue("still subscribed: $pages", pages.values.sum() <= 3)
    }

    /** A normal start: the messages were sorted long ago. */
    @Test fun aLaterStart() {
        memory().edit().putBoolean("sorted", true).commit()
        val graph = asked()
        rule.mainClock.autoAdvance = false
        rule.setContent { AppTheme(Moving) { InboxScreen(graph, nav, contentPadding = bars) } }
        var frames = 0
        // The data comes in real time, so a busy machine gets some for each frame.
        fun frame(real: Long) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle(); Thread.sleep(real); frames++ }
        while (rule.onAllNodesWithText("Rohan Kulkarni", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()) { frame(30); assertTrue("no rows", frames < 300) }
        val first = look("start_first")
        repeat(120) { frame(1) }
        val last = look("start_later")
        assertTrue("the first frame with rows is not the finished page", first.sameAs(last))
    }

    private fun look(name: String): Bitmap { shoot(name, wait = false); return BitmapFactory.decodeFile(File("build/outputs/roborazzi/$name.png").path) }

    @Test fun picking() {
        val graph = asked()
        home(graph)
        rule.onAllNodesWithText("Select")[0].performClick()
        await("Select all, Today")
        settle()
        assertTrue("whole chats are read: ${graph.now()}", graph.now().keys.none { it.startsWith("top") } && graph.now()["marks all inbox"] == 1)
        count()
        say("Select all, Today").performClick()
        settle()
        assertEquals("only the marks of the rows change", 0, runs("ListRow"))
    }
}
