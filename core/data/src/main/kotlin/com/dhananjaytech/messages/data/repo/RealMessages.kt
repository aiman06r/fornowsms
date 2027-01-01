package com.dhananjaytech.messages.data.repo

import androidx.paging.Pager
import androidx.paging.PagingData
import androidx.paging.map
import com.dhananjaytech.messages.data.MessageIds
import com.dhananjaytech.messages.data.Ref
import com.dhananjaytech.messages.data.db.DraftRow
import com.dhananjaytech.messages.data.db.FlagRow
import com.dhananjaytech.messages.data.db.MessageRow
import com.dhananjaytech.messages.data.db.RefRow
import com.dhananjaytech.messages.data.db.Source
import com.dhananjaytech.messages.data.filesOf
import com.dhananjaytech.messages.data.filesText
import com.dhananjaytech.messages.data.index.Indexer
import com.dhananjaytech.messages.data.index.Senders
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MessageRepository
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.UndoKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class)
class RealMessages(private val indexer: Indexer, private val mapper: Mapper, private val marks: Marks, private val conversations: RealConversations, private val downloads: Downloads, private val cover: Cover) : MessageRepository {
    private val dao = indexer.db.messages()

    override fun paged(conversationId: ConversationId, binned: Boolean): Flow<PagingData<Message>> =
        cover.chats.map { conversationId.value in it }.distinctUntilChanged().flatMapLatest { locked ->
            if (locked) flowOf(noPages<Message>()) else Pager(Queries.CHAT) { dao.ofConversation(conversationId.value, binned) }.flow.map { page -> page.map { mapper.message(it) } }
        }.flowOn(Dispatchers.Default)

    /** Compared after the mapping: names and the state of a download are not in the row. */
    override fun message(id: MessageId): Flow<Message?> = combine(row(id) ?: flowOf(null), cover.chats) { row, _ -> row?.let { mapper.message(it) } }.distinctUntilChanged().flowOn(Dispatchers.Default)

    private fun row(id: MessageId): Flow<MessageRow?>? {
        val ref = MessageIds.parse(id) ?: return null
        return if (ref.source == Source.OUTBOX) dao.watchOutbox(ref.id) else dao.watchProvider(ref.source, ref.id)
    }

    suspend fun rowNow(id: MessageId): MessageRow? = MessageIds.parse(id)?.let { if (it.source == Source.OUTBOX) dao.byOutbox(it.id) else dao.byProvider(it.source, it.id) }

    /** The visible messages of a chat at once. */
    suspend fun refs(ids: Collection<MessageId>): List<RefRow> = ids.mapNotNull(MessageIds::parse).groupBy({ it.source }, { it.id })
        .flatMap { (source, list) -> list.chunked(500).flatMap { if (source == Source.OUTBOX) dao.refsOfOutbox(it) else dao.refs(source, it) } }

    override fun starred(): Flow<PagingData<Message>> = cover.chats.flatMapLatest { locked -> Pager(Queries.LIST) { dao.starred(Cover.text(locked)) }.flow }.map { page -> page.map { mapper.message(it) } }.flowOn(Dispatchers.Default)

    override suspend fun indexOf(conversationId: ConversationId, id: MessageId): Int? {
        val row = rowNow(id)?.takeIf { it.conversation == conversationId.value } ?: return null
        return dao.countNewer(row.conversation, row.binned, row.at, row.row)
    }

    override suspend fun apply(ids: Set<MessageId>, action: MessageAction) = withContext(Dispatchers.Default) {
        val rows = marks.rowsOf(ids.mapNotNull(MessageIds::parse)).let { withCopies(it) }.chunked(500).flatMap { dao.flags(it) }
        if (rows.isEmpty()) return@withContext
        when (action) {
            MessageAction.STAR, MessageAction.UNSTAR -> indexer.change { rows.map { it.row }.chunked(500).forEach { dao.setStarred(it, action == MessageAction.STAR) } }
            MessageAction.MARK_READ -> { marks.setRead(rows, true); Unit }
            MessageAction.DELETE -> { conversations.delete(rows, ids.size, UndoKind.DELETE); Unit }
            MessageAction.RESTORE -> conversations.restore(rows.filter(FlagRow::binned), ids.size)
            MessageAction.DELETE_FOREVER -> marks.eraseNow(rows)
        }
    }

    /** One text to a group, sent as single SMS, is one bubble but several rows in Android's store. */
    private suspend fun withCopies(rows: List<Long>): List<Long> {
        val sent = rows.chunked(500).flatMap { dao.byRows(it) }.filter { it.outgoing && it.source == Source.SMS && Senders.isGroup(it.chat) }
        return if (sent.isEmpty()) rows else (rows + sent.flatMap { m -> indexer.sameSending(m).map { it.row } }).distinct()
    }

    /** In milliseconds. Shorter in a test. */
    @Volatile internal var lookAgain = 60_000L

    /** The ten minutes go on while somebody waits for the answer, so an old message that stays "sending" does not hold it up. */
    override fun isSending(): Flow<Boolean> = flow { while (true) { emit(indexer.clock.now()); delay(lookAgain) } }
        .flatMapLatest { now -> dao.isSending(now - 10 * 60_000L) }.distinctUntilChanged()

    override suspend fun download(id: MessageId) { rowNow(id)?.let { downloads.start(it) } }

    override suspend fun emptyBin() { marks.eraseNow(dao.allBinned()) }
}

/** Unsent text of each chat. Telephony's composer uses it. */
class Drafts(private val indexer: Indexer, private val clock: AppClock) {
    private val user = indexer.db.user()

    fun draft(id: ConversationId): Flow<Draft?> = user.watchDraft(id.value).map { row -> row?.let { Draft(it.body, filesOf(it.attachments), it.sim?.let(::SimId)) } }.distinctUntilChanged()

    /** Addresses of the files in all drafts. */
    suspend fun files(): Set<String> = user.allDrafts().flatMapTo(HashSet()) { row -> filesOf(row.attachments).map { it.uri } }

    suspend fun save(id: ConversationId, draft: Draft?) = indexer.change {
        if (draft == null || (draft.body.isBlank() && draft.attachments.isEmpty())) user.removeDraft(id.value)
        else user.put(DraftRow(id.value, draft.body, filesText(draft.attachments), draft.simId?.value, clock.now()))
        indexer.choose(listOf(id.value))
    }
}
