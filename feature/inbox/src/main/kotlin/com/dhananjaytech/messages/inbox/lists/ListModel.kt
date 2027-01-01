package com.dhananjaytech.messages.inbox.lists

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.map
import com.dhananjaytech.messages.design.phone.SafeWrites
import com.dhananjaytech.messages.inbox.row.Makers
import com.dhananjaytech.messages.inbox.row.RowUi
import com.dhananjaytech.messages.inbox.select.Selection
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Folder
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.SearchQuery
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus

internal enum class ListKind { ARCHIVE, STARRED, BIN }

/** The state of the three lists behind Home. */
internal class ListModel(private val graph: AppGraph, val kind: ListKind, private val work: CoroutineContext = Dispatchers.Default) : ViewModel() {
    val settings = graph.settings.settings
    val clock = graph.clock
    val selection = Selection<ConversationId>()
    val writes = SafeWrites(viewModelScope)
    private val filter = ConversationFilter(if (kind == ListKind.BIN) Folder.BIN else Folder.ARCHIVE)

    var revealed by mutableStateOf<Set<ConversationId>>(emptySet())
        private set
    var copied by mutableStateOf<String?>(null)

    // The bin shows the words of the message, so the user knows what comes back.
    private val makers = Makers(graph, viewModelScope, work) { it.copy(headings = false, facts = it.facts && kind == ListKind.ARCHIVE) }
    val maker = makers.maker
    fun speak(words: com.dhananjaytech.messages.inbox.text.Words, today: java.time.LocalDate) = makers.speak(words, today)
    suspend fun check() = makers.check()

    val rows: Flow<PagingData<RowUi>> = (
        if (kind == ListKind.STARRED) combine(graph.messages.starred().cachedIn(viewModelScope), maker.filterNotNull(), makers.changes) { data, m, _ ->
            data.map { message ->
                val chat = makers.chat(message.conversationId)
                // A chat that has just been deleted leaves a message without a name for a moment.
                (chat?.copy(last = message, unreadCount = 0, pinned = false, draft = null) ?: orphan(message)).let(m::row)
            }
        } else combine(graph.conversations.paged(filter).cachedIn(viewModelScope), maker.filterNotNull()) { data, m -> data.map { m.row(it) } }
        ).cachedIn(viewModelScope + work)

    val count: StateFlow<Int?> = (if (kind == ListKind.STARRED) graph.search.count(SearchQuery(starredOnly = true)) else graph.conversations.count(filter))
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private fun orphan(m: Message) = com.dhananjaytech.messages.model.Conversation(
        m.conversationId, m.address, com.dhananjaytech.messages.model.ConversationKind.PERSON, emptyList(), listOf(m.address), null, com.dhananjaytech.messages.model.CategoryId.PERSONAL, last = m,
    )

    fun reveal(id: ConversationId) { revealed = if (id in revealed) revealed - id else revealed + id }
    val all = graph.conversations.ids(filter)
    fun act(ids: Set<ConversationId>, action: ConversationAction) {
        if (ids.isNotEmpty()) writes.write {
            val here = ids intersect all.first()
            if (here.isNotEmpty()) graph.conversations.apply(here, action)
        }
    }
    fun act(id: MessageId, action: MessageAction) = writes.write { graph.messages.apply(setOf(id), action) }
    fun empty() = writes.write { graph.messages.emptyBin() }

    /** What lies in the bin from one chat. */
    fun binned(id: ConversationId): Flow<PagingData<Message>> = graph.messages.paged(id, binned = true)
}
