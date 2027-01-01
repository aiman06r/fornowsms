package com.dhananjaytech.messages.fake

import androidx.paging.LoadState
import androidx.paging.LoadStates
import androidx.paging.PagingData
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ComposerRepository
import com.dhananjaytech.messages.model.ChatName
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationKind
import com.dhananjaytech.messages.model.ConversationRepository
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.Folder
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MessageRepository
import com.dhananjaytech.messages.model.Participant
import com.dhananjaytech.messages.model.RuleCondition
import com.dhananjaytech.messages.model.RuleSource
import com.dhananjaytech.messages.model.SendCost
import com.dhananjaytech.messages.model.SendRequest
import com.dhananjaytech.messages.model.SimFilter
import com.dhananjaytech.messages.model.SortRule
import com.dhananjaytech.messages.model.TimePassedException
import com.dhananjaytech.messages.model.UndoKind
import com.dhananjaytech.messages.model.defaultCategory
import com.dhananjaytech.messages.model.signed
import com.dhananjaytech.messages.model.unsigned
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch


private val LOADED = LoadStates(LoadState.NotLoading(true), LoadState.NotLoading(true), LoadState.NotLoading(true))

/** A whole list as one page that says "all is loaded", so a screen knows the first row is really the first. */
internal fun <T : Any> onePage(list: List<T>): PagingData<T> = PagingData.from(list, LOADED)

internal class FakeConversations(private val graph: FakeAppGraph) : ConversationRepository {
    private val db get() = graph.db

    override fun lockChoices(first: Set<ConversationId>): Flow<PagingData<ChatName>> = db.map { d ->
        val locked = d.conversations.filter { it.id in first }.map { d.view(it) }.sortedByDescending { it.last?.at ?: 0 }
        (locked + d.list(ConversationFilter()).filter { it.id !in first }).map { ChatName(it.id, it.title, it.kind == ConversationKind.GROUP) }
    }.distinctUntilChanged().map { onePage(it) }

    override fun paged(filter: ConversationFilter): Flow<PagingData<Conversation>> =
        db.map { it.list(filter) }.distinctUntilChanged().map { onePage(it) }

    override fun top(filter: ConversationFilter, limit: Int): Flow<List<Conversation>> =
        db.map { it.list(filter).take(limit) }.distinctUntilChanged()

    override fun count(filter: ConversationFilter): Flow<Int> = db.map { it.list(filter).size }.distinctUntilChanged()

    override fun conversation(id: ConversationId): Flow<Conversation?> =
        db.map { d -> d.conversations.firstOrNull { it.id == id }?.let { d.view(it).copy(readThrough = d.messages.size.toLong()) } }.distinctUntilChanged()

    override fun siblings(id: ConversationId): Flow<List<Conversation>> = db.map { d ->
        val key = d.conversations.firstOrNull { it.id == id }?.groupKey
        if (key == null) emptyList() else d.conversations.filter { it.groupKey == key && it.id != id }.map { d.view(it) }
    }.distinctUntilChanged()

    override suspend fun apply(ids: Set<ConversationId>, action: ConversationAction) = apply(ids, action, SimFilter.All)

    override suspend fun apply(ids: Set<ConversationId>, action: ConversationAction, sim: SimFilter) {
        val now = graph.clock.now()
        val binOn = graph.settings.settings.value.bin.on
        fun FakeDb.chats(change: (Conversation) -> Conversation) = copy(conversations = conversations.map { if (it.id in ids) change(it) else it })
        fun FakeDb.texts(live: Boolean, change: (Message) -> Message?) =
            copy(messages = messages.mapNotNull { if (it.conversationId in ids && (it.binnedAt == null) == live && sim.matches(it)) change(it) else it })
        val next: (FakeDb) -> FakeDb = { d ->
            when (action) {
                ConversationAction.MARK_READ -> d.texts(true) { it.copy(read = true) }
                ConversationAction.MARK_UNREAD -> {
                    val newest = ids.mapNotNull { id -> d.messages.filter { it.conversationId == id && !it.outgoing && it.binnedAt == null && sim.matches(it) }.maxByOrNull { it.at }?.id }
                    d.copy(messages = d.messages.map { if (it.id in newest) it.copy(read = false) else it })
                }
                ConversationAction.PIN -> d.chats { it.copy(pinned = true) }
                ConversationAction.UNPIN -> d.chats { it.copy(pinned = false) }
                ConversationAction.MUTE -> d.chats { it.copy(muted = true) }
                ConversationAction.UNMUTE -> d.chats { it.copy(muted = false) }
                ConversationAction.ARCHIVE -> d.chats { it.copy(folder = Folder.ARCHIVE) }
                ConversationAction.UNARCHIVE -> d.chats { it.copy(folder = Folder.INBOX) }
                ConversationAction.DELETE -> d.texts(true) { if (binOn) it.copy(binnedAt = now, read = true) else null }
                ConversationAction.RESTORE -> d.texts(false) { it.copy(binnedAt = null) }
                ConversationAction.DELETE_FOREVER -> d.texts(false) { null }
                ConversationAction.SPAM, ConversationAction.BLOCK -> d.copy(
                    beforeSpam = d.beforeSpam + d.conversations.filter { it.id in ids && it.category != CategoryId.SPAM }.map { it.id to it.category },
                ).chats { it.copy(category = CategoryId.SPAM, blocked = it.blocked || action == ConversationAction.BLOCK) }
                ConversationAction.NOT_SPAM, ConversationAction.UNBLOCK -> d.chats { c ->
                    val back = d.beforeSpam[c.id] ?: d.view(c).last?.insight?.defaultCategory()?.takeIf { it != CategoryId.SPAM } ?: CategoryId.PERSONAL
                    c.copy(category = if (c.category == CategoryId.SPAM) back else c.category, blocked = false)
                }
            }
        }
        if (action == ConversationAction.DELETE_FOREVER) db.update(next) else graph.change(action.undoKind(), ids.size, next)
    }

    private fun ConversationAction.undoKind() = when (this) {
        ConversationAction.ARCHIVE, ConversationAction.UNARCHIVE -> UndoKind.ARCHIVE
        ConversationAction.DELETE, ConversationAction.RESTORE -> UndoKind.DELETE
        ConversationAction.SPAM, ConversationAction.NOT_SPAM -> UndoKind.SPAM
        ConversationAction.BLOCK, ConversationAction.UNBLOCK -> UndoKind.BLOCK
        ConversationAction.MARK_READ, ConversationAction.MARK_UNREAD -> UndoKind.MARK_READ
        ConversationAction.PIN, ConversationAction.UNPIN -> UndoKind.PIN
        ConversationAction.MUTE, ConversationAction.UNMUTE -> UndoKind.MUTE
        else -> UndoKind.OTHER
    }

    override suspend fun move(ids: Set<ConversationId>, to: CategoryId, always: Boolean) = graph.change(UndoKind.MOVE, ids.size) { d ->
        val moved = d.conversations.filter { it.id in ids }
        val newRules = if (!always) emptyList() else moved.map { c ->
            val tab = if (c.kind != ConversationKind.COMPANY) null else RuleCondition.InTab(d.view(c).last?.tab() ?: c.category)
            SortRule("rule-${c.id.value}", to, listOfNotNull(RuleCondition.SenderIs(c.groupKey ?: c.senderIds.first()), tab), source = RuleSource.CORRECTION)
        }
        d.copy(
            conversations = d.conversations.map { if (it.id in ids) it.copy(category = to) else it },
            rules = d.rules.filter { old -> newRules.none { it.id == old.id } } + newRules,
        )
    }

    /** The dummy companies have one message in each chat. */
    override suspend fun moveMessage(id: MessageId, to: CategoryId) { db.value.messages.firstOrNull { it.id == id }?.let { move(setOf(it.conversationId), to, always = false) } }

    override suspend fun markRead(id: ConversationId, through: Conversation?) = db.update { d ->
        d.copy(messages = d.messages.mapIndexed { index, message ->
            if ((through == null || index < requireNotNull(through.readThrough)) && message.conversationId == id && message.binnedAt == null && !message.read) message.copy(read = true) else message
        })
    }

    override fun ids(filter: ConversationFilter): Flow<Set<ConversationId>> = db.map { d -> d.list(filter).mapTo(HashSet()) { it.id } }.distinctUntilChanged()

    override suspend fun markAllRead(filter: ConversationFilter) = apply(db.value.list(filter).map { it.id }.toSet(), ConversationAction.MARK_READ, filter.sim)

    override suspend fun findOrCreate(recipients: List<String>): ConversationId {
        val wanted = recipients.map { it.filter(Char::isLetterOrDigit) }.toSet()
        db.value.conversations.firstOrNull { c -> c.kind != ConversationKind.COMPANY && c.participants.map { it.address.filter(Char::isLetterOrDigit) }.toSet() == wanted }
            ?.let { return it.id }
        val known = db.value.conversations.flatMap { it.participants }
        val people = recipients.map { r -> known.firstOrNull { it.address == r } ?: Participant(r) }
        val id = ConversationId("new-" + wanted.sorted().joinToString("-"))
        db.update {
            it.copy(conversations = it.conversations + Conversation(
                id = id, title = people.joinToString { p -> p.name ?: p.address },
                kind = if (people.size > 1) ConversationKind.GROUP else ConversationKind.PERSON,
                participants = people, senderIds = recipients, groupKey = null, category = CategoryId.PERSONAL, last = null,
            ))
        }
        return id
    }
}

internal class FakeMessages(private val graph: FakeAppGraph) : MessageRepository {
    private val db get() = graph.db

    private fun FakeDb.of(conversationId: ConversationId, binned: Boolean) =
        messages.filter { it.conversationId == conversationId && (it.binnedAt != null) == binned }.sortedByDescending { it.at }

    override fun paged(conversationId: ConversationId, binned: Boolean): Flow<PagingData<Message>> =
        db.map { it.of(conversationId, binned) }.distinctUntilChanged().map { onePage(it) }

    override fun message(id: MessageId): Flow<Message?> = db.map { d -> d.messages.firstOrNull { it.id == id } }.distinctUntilChanged()

    override fun starred(): Flow<PagingData<Message>> =
        db.map { d -> d.messages.filter { it.starred && it.binnedAt == null }.sortedByDescending { it.at } }.distinctUntilChanged().map { onePage(it) }

    override suspend fun indexOf(conversationId: ConversationId, id: MessageId): Int? =
        db.value.of(conversationId, false).indexOfFirst { it.id == id }.takeIf { it >= 0 }

    override suspend fun apply(ids: Set<MessageId>, action: MessageAction) {
        val now = graph.clock.now()
        val binOn = graph.settings.settings.value.bin.on
        val next: (FakeDb) -> FakeDb = { d ->
            d.copy(messages = d.messages.mapNotNull { m ->
                if (m.id !in ids) m else when (action) {
                    MessageAction.STAR -> m.copy(starred = true)
                    MessageAction.UNSTAR -> m.copy(starred = false)
                    MessageAction.MARK_READ -> m.copy(read = true)
                    MessageAction.DELETE -> if (binOn) m.copy(binnedAt = now, read = true) else null
                    MessageAction.RESTORE -> m.copy(binnedAt = null)
                    MessageAction.DELETE_FOREVER -> null
                }
            })
        }
        when (action) {
            MessageAction.DELETE, MessageAction.RESTORE -> graph.change(UndoKind.DELETE, ids.size, next)
            else -> db.update(next)
        }
    }

    override fun isSending(): Flow<Boolean> = db.map { d -> d.messages.any { it.state == DeliveryState.HELD || it.state == DeliveryState.SENDING } }.distinctUntilChanged()

    override suspend fun emptyBin() = db.update { d -> d.copy(messages = d.messages.filter { it.binnedAt == null }) }
}

internal class FakeComposer(private val graph: FakeAppGraph) : ComposerRepository {
    private val db get() = graph.db
    private var nextId = 1

    override fun draft(conversationId: ConversationId): Flow<Draft?> = db.map { it.drafts[conversationId] }.distinctUntilChanged()

    override suspend fun saveDraft(conversationId: ConversationId, draft: Draft?) = db.update {
        val empty = draft == null || (draft.body.isBlank() && draft.attachments.isEmpty())
        it.copy(drafts = if (empty) it.drafts - conversationId else it.drafts + (conversationId to draft!!))
    }

    private val signature get() = graph.settings.settings.value.sending.signature

    override fun cost(body: String, attachments: Int, recipients: Int, conversationId: ConversationId?): SendCost = costOf(body.signed(signature), attachments, recipients, conversationId)

    private fun costOf(body: String, attachments: Int, recipients: Int, conversationId: ConversationId?): SendCost {
        val unicode = body.any { it.code > 127 }
        val single = if (unicode) 70 else 160
        val multi = if (unicode) 67 else 153
        val parts = if (body.length <= single) 1 else (body.length + multi - 1) / multi
        val left = if (parts == 1) single - body.length else parts * multi - body.length
        // What others wrote into a group can only have come as a group MMS.
        val answered = conversationId != null && db.value.messages.any { it.conversationId == conversationId && !it.outgoing }
        val fixed = attachments > 0 || recipients > 1 && answered
        return SendCost(parts, left, asMms = fixed || recipients > 1 && graph.settings.settings.value.sending.groupAsMms, fixedMms = fixed)
    }

    private val sessions = HashSet<String>()
    override suspend fun wasSent(session: String): Boolean = session in sessions

    override suspend fun send(request: SendRequest): MessageId {
        val chat = requireNotNull(db.value.conversations.firstOrNull { it.id == request.conversationId }) { "No such conversation" }
        val now = graph.clock.now()
        if (request.sendAt?.let { it <= now } == true) throw TimePassedException()
        val delayMs = graph.settings.settings.value.sending.delaySeconds * 1000L
        val state = when {
            request.sendAt != null -> DeliveryState.SCHEDULED
            delayMs > 0 -> DeliveryState.HELD
            else -> DeliveryState.SENDING
        }
        val id = MessageId("sent-${nextId++}")
        val message = Message(
            id = id, conversationId = chat.id, address = chat.participants.first().address, body = if (request.unsigned) request.body else request.body.signed(signature),
            at = now + nextId, outgoing = true, state = state, simId = request.simId,
            sendAt = request.sendAt ?: (now + delayMs).takeIf { state == DeliveryState.HELD },
        )
        request.session?.let(sessions::add)
        db.update { it.copy(messages = it.messages + message, drafts = if (request.fromDraft) it.drafts - chat.id else it.drafts) }
        when (state) {
            DeliveryState.HELD -> {
                graph.offerUndo(UndoKind.SEND, 1) { cancel(id) }
                graph.scope.launch {
                    delay(delayMs)
                    if (stateOf(id) == DeliveryState.HELD) deliver(id)
                }
            }
            DeliveryState.SENDING -> graph.scope.launch { deliver(id) }
            else -> Unit
        }
        return id
    }

    private fun stateOf(id: MessageId) = db.value.messages.firstOrNull { it.id == id }?.state

    private fun set(id: MessageId, state: DeliveryState) =
        db.update { d -> d.copy(messages = d.messages.map { if (it.id == id) it.copy(state = state, sendAt = null) else it }) }

    private suspend fun deliver(id: MessageId) {
        set(id, DeliveryState.SENDING)
        delay(400)
        set(id, DeliveryState.SENT)
        if (graph.settings.settings.value.sending.deliveryReports) {
            delay(800)
            set(id, DeliveryState.DELIVERED)
        }
    }

    override suspend fun cancel(id: MessageId) = db.update { d ->
        val m = d.messages.firstOrNull { it.id == id && (it.state == DeliveryState.HELD || it.state == DeliveryState.SCHEDULED) } ?: return@update d
        d.copy(messages = d.messages - m, drafts = d.drafts + (m.conversationId to Draft(m.body.unsigned(signature), simId = m.simId)))
    }

    override suspend fun reschedule(id: MessageId, sendAt: Long) = if (sendAt <= graph.clock.now()) Unit else db.update { d ->
        d.copy(messages = d.messages.map { if (it.id == id && it.state == DeliveryState.SCHEDULED) it.copy(sendAt = sendAt) else it })
    }

    override suspend fun retry(id: MessageId) {
        if (stateOf(id) == DeliveryState.FAILED) graph.scope.launch { deliver(id) }
    }

    override fun scheduled(): Flow<List<Message>> =
        db.map { d -> d.messages.filter { it.state == DeliveryState.SCHEDULED }.sortedBy { it.sendAt } }.distinctUntilChanged()
}
