package com.dhananjaytech.messages.inbox

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationKind
import com.dhananjaytech.messages.model.ConversationRepository
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertTrue
import org.junit.Test

private const val MANY = 100_000

/** The list with 100,000 chats: only the pages near the finger are read, and only the rows on screen exist. */
class BigListTest : Stage() {
    private class Many(private val base: ConversationRepository, private val now: Long) : ConversationRepository by base {
        val read = AtomicInteger()
        fun chat(n: Int): Conversation {
            val id = ConversationId("big$n")
            // One message every ten minutes, back through almost two years.
            val message = Message(MessageId("bm$n"), id, "+91 90000 00001", "Invented message number $n with some words after it", now - n * 600_000L)
            return Conversation(id, "Person $n", ConversationKind.PERSON, emptyList(), emptyList(), null, CategoryId.PERSONAL, last = message)
        }

        override fun paged(filter: ConversationFilter): Flow<PagingData<Conversation>> = Pager(PagingConfig(pageSize = 50, enablePlaceholders = false)) {
            object : PagingSource<Int, Conversation>() {
                override fun getRefreshKey(state: PagingState<Int, Conversation>) = null
                override suspend fun load(params: LoadParams<Int>): LoadResult<Int, Conversation> {
                    val from = params.key ?: 0
                    val to = minOf(from + params.loadSize, MANY)
                    read.addAndGet(to - from)
                    return LoadResult.Page((from until to).map(::chat), null, to.takeIf { it < MANY })
                }
            }
        }.flow

        override fun top(filter: ConversationFilter, limit: Int): Flow<List<Conversation>> = flowOf(if (filter.pinned == true) emptyList() else List(minOf(limit, MANY), ::chat))
        override fun count(filter: ConversationFilter): Flow<Int> = flowOf(MANY)
        override fun marks(filter: ConversationFilter) = super<ConversationRepository>.marks(filter)
    }

    private fun big(): Pair<AppGraph, Many> {
        val base = graph()
        val many = Many(base.conversations, base.clock.now())
        return object : AppGraph by base { override val conversations: ConversationRepository = many } to many
    }

    private fun rows() = rule.onAllNodes(hasContentDescription("Person ", substring = true) and SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNodes().size

    @Test fun returningToAnEvictedTabRestoresAnIndexPastTheFirstPage() {
        val (graph, _) = big()
        home(graph, waitFor = "Person 0,")
        fun tab(name: String) {
            rule.onNode(hasContentDescription(name, substring = true) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).performScrollTo().performClick()
            rule.waitForIdle()
        }
        tab("Personal")
        await("Person 0,", true)
        val list = rule.onAllNodes(hasScrollToIndexAction()).let { all -> all[all.fetchSemanticsNodes().indexOfFirst { SemanticsProperties.VerticalScrollAxisRange in it.config }] }
        list.performScrollToIndex(125)
        await("Person 125,", true)
        list.performScrollToIndex(170)
        await("Person 170,", true)
        tab("Travel")
        tab("Services")
        tab("Bills")
        tab("Personal")
        await("Person 170,", true)
    }

    @Test fun aLongListStaysLight() {
        val (graph, many) = big()
        home(graph, waitFor = "Person 0,")
        assertTrue("${many.read.get()} chats read at the start", many.read.get() <= 300)
        val list = rule.onAllNodes(hasScrollToIndexAction()).let { all -> all[all.fetchSemanticsNodes().indexOfFirst { node -> node.config.contains(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange) }] }
        // The first day keeps its band when the list changes, for example when picking starts.
        rule.onAllNodesWithText("Select")[0].performClick()
        await("Select all, Today")
        say("Stop selecting").performClick()
        await("Messages")
        val start = System.nanoTime()
        repeat(40) { list.performTouchInput { swipeUp(durationMillis = 120) }; rule.waitForIdle() }
        val each = (System.nanoTime() - start) / 40 / 1_000_000
        println("100,000 chats: 40 flings, $each ms each on this computer, ${many.read.get()} chats read, ${rows()} rows alive")
        assertTrue("${rows()} rows alive", rows() in 5..40)
        assertTrue("${many.read.get()} chats read", many.read.get() in 301..20_000)
    }
}
