package com.dhananjaytech.messages.inbox.search

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.filter
import androidx.paging.map
import com.dhananjaytech.messages.design.icon.icon
import com.dhananjaytech.messages.design.phone.SafeWrites
import com.dhananjaytech.messages.inbox.common.PlaceCounts
import com.dhananjaytech.messages.inbox.common.placeCounts
import com.dhananjaytech.messages.inbox.effectiveSim
import com.dhananjaytech.messages.inbox.home.TabUi
import com.dhananjaytech.messages.inbox.row.Makers
import com.dhananjaytech.messages.inbox.row.Picture
import com.dhananjaytech.messages.inbox.row.RowUi
import com.dhananjaytech.messages.inbox.row.isMoney
import com.dhananjaytech.messages.inbox.row.locks
import com.dhananjaytech.messages.inbox.row.locksNow
import com.dhananjaytech.messages.inbox.select.Selection
import com.dhananjaytech.messages.inbox.text.Words
import com.dhananjaytech.messages.inbox.text.zoneId
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationKind
import com.dhananjaytech.messages.model.Folder
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.SearchHit
import com.dhananjaytech.messages.model.SearchQuery
import com.dhananjaytech.messages.model.SimFilter
import com.dhananjaytech.messages.model.hasCode
import java.time.LocalDate
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/** One message found. [matches] are places in [text]. */
@Immutable
internal data class HitUi(
    val id: MessageId, val chat: ConversationId, val title: String, val picture: Picture, val text: String, val matches: List<IntRange>, val time: String,
    val sim: com.dhananjaytech.messages.design.component.SimStyle?, val starred: Boolean, val spoken: String,
    /** A payment or a bill: not found while Money is locked. */ val money: Boolean = false, /** [text] without amounts, when the user locks Money. */ val quiet: String? = null, val simName: Boolean = false,
    val hasCode: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
internal class SearchModel(private val graph: AppGraph, val inChat: ConversationId?, private val work: CoroutineContext = Dispatchers.Default) : ViewModel() {
    val settings = graph.settings.settings
    val sims = graph.sims.sims
    val writes = SafeWrites(viewModelScope)
    private val zone = MutableStateFlow(graph.clock.zoneId())
    private val locks = graph.locks()
    private val makers = Makers(graph, viewModelScope, work) { it.copy(headings = false) }
    fun speak(words: Words, today: LocalDate) { zone.value = words.zone; makers.speak(words, today) }
    suspend fun check() = makers.check()

    /** The field writes here at once, and each letter is searched at once. The search for the letters before it stops. */
    var text by mutableStateOf("")
        private set
    private val typed = MutableStateFlow("")
    /** The SIM of Home: the search finds what Home shows. [change] forgets it when the user picks another one. */
    private var given = if (inChat == null) settings.value.effectiveSim(sims.value.map { it.id }) else SimFilter.All
    val filters = MutableStateFlow(Filters(sim = given))

    fun type(value: String) { text = value; typed.value = value }
    fun change(edit: (Filters) -> Filters) { val new = edit(filters.value); if (new.sim != filters.value.sim) given = SimFilter.All; filters.value = new }

    private fun <T> Flow<T>.keep(first: T): StateFlow<T> = stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), first)

    val query: StateFlow<SearchQuery> = combine(typed, filters, locks, zone) { words, f, l, z ->
        // Payments that a lock hides are not asked for, or every page of them is read before the first result.
        (if (l.money) f.copy(amount = null) else f).query(words, z, inChat, given).copy(withoutPayments = l.money)
    }.distinctUntilChanged().keep(filters.value.query("", zone.value, inChat, given))

    /** The question whose results the list went to the top for. The same question again, after a visit to a chat, keeps its place. */
    var top: SearchQuery? = null

    /** One question with its results. It lives here and not on the page, so the results and the place in them are still there after a visit to a chat. */
    class Answer(val query: SearchQuery, val hits: Flow<PagingData<HitUi>>, val count: StateFlow<Int?>)

    /** A new question ends everything that still works on the one before it. */
    val answer: StateFlow<Answer> = query.transformLatest { q ->
        coroutineScope {
            emit(Answer(q, hits(q, this), count(q).stateIn(this, SharingStarted.WhileSubscribed(5_000), null)))
            awaitCancellation()
        }
    }.stateIn(viewModelScope, SharingStarted.Lazily, Answer(query.value, flowOf(PagingData.empty()), MutableStateFlow(null)))

    private fun hits(query: SearchQuery, scope: CoroutineScope): Flow<PagingData<HitUi>> {
        if (query.isEmpty) return flowOf(PagingData.empty())
        return combine(graph.search.search(query).cachedIn(scope), makers.maker.filterNotNull(), locks, makers.changes) { data, m, l, _ ->
            // Even the fact that a word was found says something about a locked message.
            data.filter { !l.hides(it.message.conversationId, it.message.isMoney) }.map { hit ->
                val chat = makers.chat(hit.message.conversationId)
                hit(hit, m.row((chat ?: hit.orphan()).copy(last = hit.message, unreadCount = 0, pinned = false, draft = null)), m, query.text)
            }
        }.cachedIn(scope + work)
    }

    /** Null while a new question is being answered, and while Money is locked: then nobody knows how many messages it hides. */
    private fun count(q: SearchQuery): Flow<Int?> = locks.flatMapLatest { l ->
        if (q.isEmpty || l.money) return@flatMapLatest flowOf(null)
        // The store leaves out the locked chats itself.
        graph.search.count(q)
    }

    private fun hit(hit: SearchHit, row: RowUi, m: com.dhananjaytech.messages.inbox.row.RowMaker, query: String): HitUi {
        val message = hit.message
        val safe = (if (m.prefs.hideCodes && message.hasCode) m.covered(message) else message).run { body.ifBlank { subject.orEmpty() } }
        val shown = if (m.prefs.hideAmounts || m.prefs.hideCodes) m.plain(safe, message.insight?.detail) else safe
        // The store's offsets belong to the body. A subject or covered text has its own offsets.
        val marks = if (shown == message.body) hit.matches else query.split(' ').filter { it.isNotBlank() }.flatMap { word ->
            Regex(Regex.escape(word), RegexOption.IGNORE_CASE).findAll(shown).map { it.range }
        }
        val (text, matches) = excerpt(shown, marks)
        return HitUi(
            hit.message.id, hit.message.conversationId, row.title, row.picture, text, matches, row.time, row.sim, hit.message.starred,
            listOf(row.title, text, m.words.spokenTime(hit.message.at, m.today)).joinToString(", "),
            hit.message.isMoney, if (m.prefs.moneyLock) excerpt(m.plain(safe, message.insight?.detail, hideAmounts = true), emptyList()).first else null, row.simName, hit.message.hasCode,
        )
    }

    private fun SearchHit.orphan() = Conversation(
        message.conversationId, conversationTitle, ConversationKind.PERSON, emptyList(), listOf(message.address), null, CategoryId.PERSONAL, last = message,
    )

    val recent = graph.search.recent.keep(emptyList())

    /** Real senders of this phone, so a tap always finds something. */
    val ideas: StateFlow<List<String>> = filters.map { it.sim }.distinctUntilChanged().flatMapLatest { graph.conversations.top(ConversationFilter(sim = it), 24) }.map { list -> list.map { it.title }.filter { t -> t.any(Char::isLetter) }.distinct().take(4) }.distinctUntilChanged().keep(emptyList())

    val places: StateFlow<PlaceCounts> = graph.placeCounts().keep(PlaceCounts())

    val tabs: StateFlow<List<TabUi>> = makers.maker.filterNotNull().map { m -> m.categories.filter { it.id != CategoryId.ALL }.map { TabUi(it.id, m.words.name(it), it.icon, androidx.compose.ui.graphics.Color(it.colour)) } }
        .distinctUntilChanged().keep(emptyList())

    private val asked = MutableStateFlow("")
    fun ask(name: String) { asked.value = name }

    /** A name that is typed is looked for in all chats, also in the archive. */
    private fun known(newest: Boolean) = if (newest) graph.conversations.top(ConversationFilter(), 100) else
        combine(graph.conversations.top(ConversationFilter(), Int.MAX_VALUE), graph.conversations.top(ConversationFilter(Folder.ARCHIVE), Int.MAX_VALUE)) { a, b -> (a + b).distinctBy { it.id } }

    /** People and companies for the Person filter, newest first. */
    data class Person(val row: RowUi, val groupKey: String?)

    val people: StateFlow<List<Person>> = combine(asked.map { it.isBlank() }.distinctUntilChanged().flatMapLatest(::known), asked, makers.maker.filterNotNull()) { list, name, m ->
        val wanted = name.trim()
        list.asSequence().filter { c -> wanted.isEmpty() || c.title.contains(wanted, ignoreCase = true) || c.participants.any { it.address.contains(wanted, ignoreCase = true) } }
            .distinctBy { it.groupKey ?: it.id }.take(60).map { Person(m.row(it), it.groupKey) }.toList()
    }.flowOn(work).keep(emptyList())

    /** A word is worth keeping once it led somewhere. */
    fun keep() { text.trim().takeIf { it.length > 1 && inChat == null }?.let { word -> writes.write(tell = false) { graph.search.remember(word) } } }
    // ---------- picked results ----------

    var selection by mutableStateOf(Selection<MessageId>())
        private set
    var everything by mutableStateOf<Set<MessageId>>(emptySet())
        private set
    private var pickedUnder = graph.locksNow()

    // A tap or an outstanding "All" can arrive before the lock collector runs.
    private fun checkLocks() {
        val now = graph.locksNow()
        if (now == pickedUnder) return
        pickedUnder = now
        selection = Selection()
        everything = emptySet()
    }

    init {
        viewModelScope.launch { locks.collect { checkLocks() } }
    }

    /** A lock can change while the store reads the whole query. */
    private suspend fun results(asked: SearchQuery): Map<MessageId, ConversationId>? {
        val picking = selection
        checkLocks()
        if (picking !== selection || pickedUnder.app || asked.withoutPayments != pickedUnder.money || asked != query.value) return null
        val all = graph.search.all(asked)
        checkLocks()
        return all.takeIf { picking === selection && asked == query.value }
    }

    /** Each new page set can replace a result without changing the count. */
    suspend fun refresh(asked: SearchQuery) {
        val all = results(asked)?.keys ?: return
        if (!selection.on) return
        selection.keep(all)
        // While Money is locked the header offers "All results" until the user asks for all.
        if (!pickedUnder.money || everything.isNotEmpty()) everything = all
    }

    /** "All" while it is still being looked up. */
    private var allJob: Job? = null

    fun pick(hit: HitUi) {
        checkLocks()
        // What the finger does now is newer than an "All" that has not come yet.
        allJob?.cancel()
        if (pickedUnder.app || pickedUnder.hides(hit.chat, hit.money)) return
        if (selection.on) selection.toggle(hit.id) else {
            everything = emptySet()
            selection.start(hit.id)
        }
    }

    /** All results of the question that is on the screen now, also those that are not loaded yet. */
    fun pickAll() {
        val asked = query.value
        allJob?.cancel()
        allJob = viewModelScope.launch {
            val all = results(asked)?.keys ?: return@launch
            if (!selection.on) return@launch
            everything = all
            selection.set(all)
        }
    }

    /** Even an unloaded hit may have gone or moved to a different chat since the last refresh. */
    private suspend fun current(ids: Set<MessageId>): Map<MessageId, ConversationId> {
        if (ids.isEmpty()) return emptyMap()
        val all = results(query.value) ?: return emptyMap()
        return buildMap { for (id in ids) all[id]?.let { put(id, it) } }
    }

    suspend fun pickedChats(): Set<ConversationId> = current(selection.ids).values.toSet()

    private fun take(apply: suspend (Map<MessageId, ConversationId>) -> Unit) {
        checkLocks()
        val ids = selection.ids
        selection.stop()
        everything = emptySet()
        writes.write {
            val picked = current(ids)
            if (picked.isNotEmpty()) apply(picked)
        }
    }

    fun act(action: MessageAction) = take { graph.messages.apply(it.keys, action) }

    /** A sheet can confirm only the chats it named. A direct tap uses their current ids. */
    fun act(action: ConversationAction, shown: Set<ConversationId>? = null) = take {
        val chats = it.values.toSet()
        if (shown == null || chats == shown) graph.conversations.apply(chats, action)
    }

    fun move(ids: Set<ConversationId>, to: CategoryId, always: Boolean) = take {
        if (it.values.toSet() == ids) { graph.conversations.move(ids, to, always); check() }
    }

    suspend fun chatsOf(ids: Set<ConversationId>): List<Conversation> = ids.mapNotNull { graph.conversations.conversation(it).first() }
    fun row(chat: Conversation): RowUi? = makers.maker.value?.row(chat)

    fun clearRecent() = writes.write { graph.search.clearRecent() }
}
