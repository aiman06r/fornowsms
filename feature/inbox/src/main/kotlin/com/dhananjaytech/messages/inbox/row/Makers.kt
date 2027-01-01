package com.dhananjaytech.messages.inbox.row

import com.dhananjaytech.messages.inbox.rowPrefs
import com.dhananjaytech.messages.inbox.text.Words
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.SimFilter
import java.time.LocalDate
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** The newest [RowMaker]: it changes with the language, the day, the settings, the SIMs and the categories. */
internal class Makers(
    private val graph: AppGraph, scope: CoroutineScope, private val work: CoroutineContext, sim: Flow<SimFilter> = flowOf(SimFilter.All), change: (RowPrefs) -> RowPrefs = { it },
) {
    private data class Key(val speech: Pair<Words, LocalDate>, val prefs: RowPrefs, val categories: List<Category>, val minute: Long)

    private val speech = MutableStateFlow<Pair<Words, LocalDate>?>(null)

    /** Called with the language, the clock format and the day. The same values again change nothing. */
    fun speak(words: Words, today: LocalDate) { speech.value = words to today }

    /** Counts minutes only while rows say "5 min"; otherwise it says 0 once and sleeps. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val minute: Flow<Long> = graph.settings.settings.map { it.screens.inbox.relativeTime }.distinctUntilChanged().transformLatest { on ->
        if (!on) emit(0) else while (true) {
            val now = graph.clock.now()
            emit(now / MINUTE)
            delay(MINUTE - now % MINUTE)
        }
    }

    // On one SIM's own list the mark would say the same on every row.
    private val prefs = combine(graph.settings.settings, graph.sims.sims, sim) { s, inPhone, chosen -> change(s.rowPrefs(if (chosen == SimFilter.All) inPhone else emptyList())) }

    val maker: StateFlow<RowMaker?> = combine(speech.filterNotNull(), prefs, graph.categories.categories, minute, ::Key)
        .distinctUntilChanged().map { RowMaker(it.speech.first, it.speech.second, it.prefs, it.categories, graph.clock.now()) }.flowOn(work).stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    private val chats = java.util.concurrent.ConcurrentHashMap<ConversationId, Conversation>()

    /** The chat of a single message, kept for the next message of the same sender. */
    suspend fun chat(id: ConversationId): Conversation? = chats[id] ?: graph.conversations.conversation(id).first()?.also { chats[id] = it }

    private val news = MutableStateFlow(0)

    /** Changes when a chat that [chat] keeps has another name, picture or tab. Rows made with it are written again then. */
    val changes: StateFlow<Int> = news

    /** Reads the kept chats again: a contact can be saved or a sender moved while a page is away. */
    suspend fun check() = withContext(work) {
        var changed = false
        for ((id, before) in chats) {
            val now = graph.conversations.conversation(id).first() ?: continue
            if (now.face() != before.face()) { chats[id] = now; changed = true }
        }
        if (changed) news.update { it + 1 }
    }

    /** What a row shows of the chat itself, whatever its messages are. */
    private fun Conversation.face() = copy(last = null, unreadCount = 0, pinned = false, draft = null)

    private companion object {
        const val MINUTE = 60_000L
    }
}
