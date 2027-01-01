package com.dhananjaytech.messages.data.repo

import androidx.paging.InvalidatingPagingSourceFactory
import androidx.paging.Pager
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.dhananjaytech.messages.data.MessageIds
import com.dhananjaytech.messages.data.db.MessageRow
import com.dhananjaytech.messages.data.db.RecentSearchRow
import com.dhananjaytech.messages.data.index.ContactBook
import com.dhananjaytech.messages.data.index.Indexer
import com.dhananjaytech.messages.data.index.Senders
import com.dhananjaytech.messages.data.search.SearchText
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.ContactRepository
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.Participant
import com.dhananjaytech.messages.model.SearchHit
import com.dhananjaytech.messages.model.SearchQuery
import com.dhananjaytech.messages.model.SearchRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class)
class RealSearch(private val indexer: Indexer, private val mapper: Mapper, private val clock: AppClock, private val cover: Cover) : SearchRepository {
    private val dao = indexer.db.messages()
    private val user = indexer.db.user()

    private suspend fun many(text: String) = Queries.hits(text)?.let { dao.number(it) } == Queries.MANY

    override fun search(query: SearchQuery): Flow<PagingData<SearchHit>> = if (query.isEmpty) flowOf(noPages()) else cover.chats.flatMapLatest { locked -> flow<PagingData<SearchHit>> {
        val many = many(query.text)
        if (Queries.search(query, count = false, locked) == null) return@flow emit(noPages())
        val pages = InvalidatingPagingSourceFactory { Mapped(Hits({ indexer.changes }) { size, from -> dao.rows(Queries.search(query, count = false, locked, from, size, many)!!) }) { hits(it, query.text) } }
        coroutineScope {
            // Its first value says that it watches the tables, so no change is missed.
            val watches = CompletableDeferred<Unit>()
            launch { indexer.db.invalidationTracker.createFlow("message", "contact", "chat_state").collect { if (!watches.complete(Unit)) pages.invalidate() } }
            watches.await()
            emitAll(Pager(Queries.LIST, pagingSourceFactory = pages).flow)
        }
    } }.flowOn(Dispatchers.Default)

    /** One query for the names of all chats on a page. */
    private suspend fun hits(rows: List<MessageRow>, text: String): List<SearchHit> {
        val chats = rows.map { it.conversation }.distinct().chunked(500).flatMap { indexer.db.conversations().summaries(it) }
        // As `summary` does: the side outside the bin counts first.
        val titles = chats.sortedByDescending { it.binned }.associate { it.id to mapper.title(it) }
        return rows.map { row -> mapper.message(row).let { SearchHit(it, titles[row.conversation] ?: it.insight?.sender?.name ?: row.address, SearchText.matches(row.body, text)) } }
    }

    override fun count(query: SearchQuery): Flow<Int> = if (query.isEmpty) flowOf(0) else cover.chats.flatMapLatest { locked -> flow<Int> {
        val sql = Queries.search(query, count = true, locked) ?: return@flow emit(0)
        emitAll(dao.watchCount(sql))
    } }.distinctUntilChanged().flowOn(Dispatchers.Default)

    override suspend fun all(query: SearchQuery): Map<MessageId, ConversationId> = withContext(Dispatchers.Default) {
        val sql = if (query.isEmpty) null else Queries.search(query, count = false, cover.chats.first(), columns = "conversation, fingerprint, source, providerId, outbox")
        sql?.let { dao.places(it) }.orEmpty().associateTo(LinkedHashMap()) { MessageIds.of(it.source, it.providerId, it.outbox) to ConversationId(it.conversation) }
    }

    override suspend fun hit(query: SearchQuery, place: Int): SearchHit? = withContext(Dispatchers.Default) {
        if (query.isEmpty || place < 0) return@withContext null
        val sql = Queries.search(query, count = false, cover.chats.first(), place, many = many(query.text)) ?: return@withContext null
        hits(dao.rows(sql), query.text).firstOrNull()
    }

    override val recent: Flow<List<String>> = user.recentSearches().distinctUntilChanged()
    override suspend fun remember(text: String) { if (text.isNotBlank()) user.put(RecentSearchRow(text.trim(), clock.now())) }
    override suspend fun clearRecent() = user.clearRecent()
}

/**
 * The pages of a search. Room's own source counts all hits before the first page, and with one letter these are half of
 * all messages. [changes] grows with every change of the index: a page that is read after one does not fit to the pages before it.
 */
private class Hits(private val changes: () -> Long, private val read: suspend (size: Int, from: Int) -> List<MessageRow>) : PagingSource<Int, MessageRow>() {
    @Volatile private var seen = 0L

    /** [Mapped] says it. */
    override fun getRefreshKey(state: PagingState<Int, MessageRow>): Int? = null

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, MessageRow> {
        val key = params.key ?: 0
        val before = params is LoadParams.Prepend
        // Before the first loaded row there can be less than a page.
        val from = if (before) maxOf(0, key - params.loadSize) else key
        val size = if (before) key - from else params.loadSize
        if (params is LoadParams.Refresh) seen = changes()
        val rows = read(size, from)
        if (params !is LoadParams.Refresh && changes() != seen) { invalidate(); return LoadResult.Invalid() }
        // So many hits went away that this place is behind the end.
        if (rows.isEmpty() && params is LoadParams.Refresh && from > 0) return load(LoadParams.Refresh(0, params.loadSize, params.placeholdersEnabled))
        return LoadResult.Page(rows, from.takeIf { it > 0 }, (from + rows.size).takeIf { rows.size == size })
    }
}

/** Turns the rows of a page into something else all at once, not one after the other. */
internal class Mapped<A : Any, B : Any>(private val source: PagingSource<Int, A>, private val make: suspend (List<A>) -> List<B>) : PagingSource<Int, B>() {
    init { source.registerInvalidatedCallback(::invalidate); registerInvalidatedCallback(source::invalidate) }

    override val jumpingSupported get() = source.jumpingSupported

    /** The same place as Room's own sources take. */
    override fun getRefreshKey(state: PagingState<Int, B>): Int? = state.anchorPosition?.let { maxOf(0, it - state.config.initialLoadSize / 2) }

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, B> = when (val page = source.load(params)) {
        is LoadResult.Page -> LoadResult.Page(make(page.data), page.prevKey, page.nextKey, page.itemsBefore, page.itemsAfter)
        is LoadResult.Error -> LoadResult.Error(page.throwable)
        is LoadResult.Invalid -> LoadResult.Invalid()
    }
}

class RealContacts(private val indexer: Indexer, private val contacts: ContactBook, private val clock: AppClock) : ContactRepository {
    override suspend fun search(text: String, limit: Int): List<Participant> = withContext(Dispatchers.Default) {
        val words = SearchText.normalise(text)
        if (words.isEmpty()) return@withContext emptyList()
        // Only a number is searched as one: the 2 in "Ravi 2" is in nearly every number.
        val digits = if (text.all { it.isDigit() || it in "+-(). " }) Queries.digits(text) else ""
        indexer.db.user().searchContacts(words, digits, limit).map { Participant(it.number, it.name, it.photoUri, isSavedContact = true) }
    }

    override fun numberKey(address: String): String = indexer.senders.chat(address)

    override suspend fun named(address: String): Participant = withContext(Dispatchers.Default) {
        contacts.all()
        contacts.participant(address)
    }

    /** People the user wrote to most in the last half year. */
    override fun frequent(limit: Int): Flow<List<Participant>> = indexer.db.conversations().frequent(clock.now() - 183 * 86_400_000L, limit).map { rows ->
        contacts.all()
        rows.map { row -> contacts.participant(row.address).let { p -> contacts.known(row.chat)?.let { p.copy(address = it.number) } ?: p } }
    }.distinctUntilChanged().flowOn(Dispatchers.Default)
}
