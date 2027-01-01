package com.dhananjaytech.messages.telephony.send

import android.database.SQLException
import android.database.sqlite.SQLiteCantOpenDatabaseException
import android.database.sqlite.SQLiteDiskIOException
import android.database.sqlite.SQLiteFullException
import com.dhananjaytech.messages.model.Attachment
import com.dhananjaytech.messages.model.ComposerRepository
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MessagePart
import com.dhananjaytech.messages.model.SendCost
import com.dhananjaytech.messages.model.SendRequest
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.TimePassedException
import com.dhananjaytech.messages.model.TooLargeToSendException
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.signed
import com.dhananjaytech.messages.model.unsigned
import com.dhananjaytech.messages.telephony.Destinations
import com.dhananjaytech.messages.telephony.Store
import com.dhananjaytech.messages.telephony.StoredRef
import com.dhananjaytech.messages.telephony.TelephonyPorts
import com.dhananjaytech.messages.telephony.mms.TooLargeException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/** Writing and sending for the screens. The outbox does the work. */
class Composer(
    private val ports: TelephonyPorts,
    private val outbox: Outbox,
    private val drafts: Drafts,
    private val settings: StateFlow<AppSettings>,
    private val groups: GroupChats,
    private val destinations: Destinations,
    private val scope: CoroutineScope,
    private val now: () -> Long,
) : ComposerRepository {
    private val lock = Mutex()
    private var last: Sent? = null

    private class Sent(val request: SendRequest, val at: Long, val id: MessageId)

    /** The first thing that an opened chat asks for: no draft of a sent message, and [cost] knows the group before the first letter. */
    override fun draft(conversationId: ConversationId): Flow<Draft?> = ports.draft(conversationId).onStart {
        withTimeoutOrNull(OPEN_LIMIT) { drafts.finish() }
        withTimeoutOrNull(OPEN_LIMIT) {
            runCatching { ports.conversations.conversation(conversationId).first() }.getOrNull()
                ?.let { chat -> groups.isGroupMms(chat.participants.map { it.address }, conversationId) }
        }
    }.map { draft -> draft?.takeUnless { drafts.isSent(conversationId, it) } }

    override suspend fun saveDraft(conversationId: ConversationId, draft: Draft?) = drafts.save(conversationId, draft)

    /** Ends what a kill left open between a message and its draft. For the start of the app. */
    suspend fun finishDrafts() = drafts.finish()

    override fun cost(body: String, attachments: Int, recipients: Int, conversationId: ConversationId?): SendCost =
        settings.value.sending.let {
            Cost.of(body.signed(it.signature), attachments, recipients, it.groupAsMms, groups.isKnown(conversationId))
        }

    /** Throws [IOException] when the phone is so full that the message cannot be kept: nothing was sent, and its draft is still there. */
    override suspend fun send(request: SendRequest): MessageId = try {
        detached { lock.withLock { submit(request) } }
    } catch (e: TooLargeException) {
        throw TooLargeToSendException(e)
    } catch (e: SQLException) {
        // On a completely full disk a database cannot even be opened; that has other names than "full".
        throw if (e is SQLiteFullException || e is SQLiteDiskIOException || e is SQLiteCantOpenDatabaseException) IOException("the phone is full", e) else e
    }

    private suspend fun submit(request: SendRequest): MessageId {
        // A double tap on "send".
        last?.takeIf { it.request == request && now() - it.at in 0 until DOUBLE_TAP }?.let { return it.id }
        if (request.sendAt?.let { it <= now() } == true) throw TimePassedException()
        val all = ports.settings.first().sending
        val chat = requireNotNull(ports.conversations.conversation(request.conversationId).first()) { "no such chat" }
        val people = chat.participants.map { it.address }
        val asMms = groups.asMms(request.attachments.size, people, request.conversationId, request.asGroup ?: all.groupAsMms)
        // Everybody would see the others, and the screen said something else. The text goes back; the next look says "group".
        check(!(request.asGroup == false && asMms)) { "this group talks by group MMS" }
        val to = destinations.of(people, request.conversationId, request.simId.value, request.to) { chat }
        val holdMs = if (request.sendAt == null) all.delaySeconds * 1_000L else 0
        val item = outbox.submit(
            Outgoing(
                recipients = to, body = if (request.unsigned) request.body else request.body.signed(all.signature), sub = request.simId.value, conversationId = request.conversationId,
                attachments = request.attachments, asMms = asMms,
                report = all.deliveryReports, holdMs = holdMs, sendAt = request.sendAt, draft = if (request.fromDraft) draftOf(request) else null, session = request.session,
            ),
        )
        // From here on it is sent. Nothing below may say that it was not.
        val id = ports.messageId(StoredRef(Store.OUTBOX, item.id))
        last = Sent(request, now(), id)
        // Some of the delay may be over: the index was told first. "Undo" does not stand there longer than it works.
        val left = if (item.phase == Phase.HELD) item.sendAt!! - now() else 0
        if (left >= SHORTEST_UNDO) runCatching { ports.offerSendUndo(left) { cancel(id) } }
        drafts.finish()
        return id
    }

    override suspend fun wasSent(session: String): Boolean = withContext(Dispatchers.IO) { outbox.hadSession(session) }

    /** The draft that goes with this message. It cannot be read: then it has the same words. */
    private suspend fun draftOf(request: SendRequest): Draft? =
        runCatching { ports.draft(request.conversationId).first() }.getOrElse { Draft(request.body, request.attachments, request.simId) }

    override suspend fun cancel(id: MessageId) = detached {
        val item = place(id)?.takeIf { it.store == Store.OUTBOX }?.let { outbox.item(it.id) } ?: return@detached
        val signature = (withTimeoutOrNull(SETTINGS_LIMIT) { ports.settings.first() } ?: settings.value).sending.signature
        val back = item.conversationId?.let { Drafts.write(it, Draft(item.body.unsigned(signature), outbox.pictures(item), SimId(item.sub))) }
        if (outbox.cancel(item.id, back) == null) return@detached
        last = null
        drafts.finish()
    }

    /** What belongs to one message is done to the end, also when the page that asked for it closes. */
    private suspend fun <T> detached(block: suspend () -> T): T = scope.async { block() }.await()

    /** The index may be behind. "Undo" must not wait for it: the message would go out. */
    private suspend fun place(id: MessageId): StoredRef? = ports.ref(id) ?: outbox.waitingOrRefused().firstOrNull { ports.messageId(it.ref) == id }?.ref

    // A page calls these two on the main thread, and they read the outbox from the disk.
    override suspend fun reschedule(id: MessageId, sendAt: Long): Unit = withContext(Dispatchers.IO) {
        if (sendAt <= now()) return@withContext
        val ref = place(id)?.takeIf { it.store == Store.OUTBOX } ?: return@withContext
        outbox.reschedule(ref.id, sendAt)
    }

    override suspend fun retry(id: MessageId): Unit = withContext(Dispatchers.IO) {
        val ref = place(id) ?: return@withContext
        if (!outbox.retry(ref) && !outbox.adopt(ref)) putBack(id, ref)
    }

    /**
     * Not sent, and we cannot send it by ourselves: a picture message from a backup or another app, or a text whose SIM nobody
     * knows. It goes into the box of its chat. The user sees what is there, chooses the SIM and sends.
     */
    private suspend fun putBack(id: MessageId, ref: StoredRef) {
        val old = ports.messages.message(id).first()?.takeIf { it.outgoing && it.state == DeliveryState.FAILED && it.binnedAt == null } ?: return
        if (ref.store == Store.OUTBOX || outbox.item(ref) != null || !outbox.isStillFailed(ref)) return
        val files = old.parts.filter { !it.mime.startsWith("text/plain") && !it.mime.contains("smil") }.map { Attachment(it.uri, it.mime, it.name, it.sizeBytes) }
        if (old.body.isNotBlank() || files.isNotEmpty()) drafts.putBack(old.conversationId, Draft(old.body.unsigned(settings.value.sending.signature), files))
    }

    override fun scheduled(): Flow<List<Message>> =
        combine(outbox.unsent, closed()) { all, closed ->
            all.filter { it.phase == Phase.SCHEDULED }.mapNotNull(::message).map { if (closed(it.conversationId)) it.copy(body = "", parts = emptyList()) else it }
        }.distinctUntilChanged()

    /** Answers whether a chat is locked now. Its messages then go to a screen without their words, like those from the index. */
    private fun closed(): Flow<(ConversationId) -> Boolean> {
        val open = ports.lock?.unlocked(LockScope.CHOSEN_CHATS) ?: flowOf(false)
        val chats = ports.settings.map<AppSettings, Set<ConversationId>?> { all -> if (all.lock.locks(LockScope.CHOSEN_CHATS)) all.lock.chats else emptySet() }
            // The settings cannot be read: nobody knows, so each one counts as locked.
            .catch { emit(null) }
        return combine(chats, open) { locked, isOpen -> { chat: ConversationId -> !isOpen && (locked == null || chat in locked) } }
    }

    /** A message that is not in Android's store yet, for the index. Null = it belongs to no chat (an answer to a call). */
    fun message(item: OutboxItem): Message? = Message(
        id = ports.messageId(StoredRef(Store.OUTBOX, item.id)),
        conversationId = item.conversationId ?: return null,
        address = item.recipients.first(), body = item.body, at = item.createdAt, outgoing = true, state = item.state,
        sendAt = item.sendAt.takeIf { item.state == DeliveryState.HELD || item.state == DeliveryState.SCHEDULED }, error = item.error, simId = SimId(item.sub),
        parts = outbox.pictures(item).mapIndexed { i, picture -> MessagePart("out:${item.id}:$i", picture.mime, picture.uri, picture.name, picture.sizeBytes) },
    )

    companion object {
        private const val DOUBLE_TAP = 1_000L
        /** The bar with "Undo" stays at least so long. */
        private const val SHORTEST_UNDO = 1_000L
        private const val OPEN_LIMIT = 500L
        private const val SETTINGS_LIMIT = 1_000L
    }
}
