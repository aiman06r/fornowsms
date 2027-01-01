package com.dhananjaytech.messages.data.index

import com.dhananjaytech.messages.data.OutboxMessage
import com.dhananjaytech.messages.data.OutboxReader
import com.dhananjaytech.messages.data.db.MessageRow
import com.dhananjaytech.messages.data.db.Source
import com.dhananjaytech.messages.data.partsText
import com.dhananjaytech.messages.data.provider.StoreUnavailable
import com.dhananjaytech.messages.data.provider.TelephonyStore
import com.dhananjaytech.messages.model.CategoryId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Shows messages that are held, scheduled or on their way next to those in Android's store. */
class OutboxIndex(private val indexer: Indexer, private val store: TelephonyStore, private val outbox: OutboxReader) {
    private val messages = indexer.db.messages()

    /** [ids] null = all, at the start of the app. */
    suspend fun sync(ids: List<Long>? = null) {
        val theirs = outbox.read(ids).associateBy { it.id }
        indexer.change {
            val ours = (if (ids == null) messages.outboxRows() else ids.mapNotNull { messages.byOutbox(it) }).associateBy { it.outbox!! }
            indexer.remove(ours.values.filter { it.source == Source.OUTBOX && it.outbox !in theirs }.map { it.row })
            for ((id, m) in theirs) {
                val old = ours[id] ?: messages.byOutbox(id)
                when {
                    old == null -> indexer.addOwn(row(m))
                    // Already in Android's store, which now has the say.
                    old.source != Source.OUTBOX -> Unit
                    else -> indexer.updateOwn(old, old.copy(body = m.body, at = m.at, sendAt = m.sendAt, state = m.state.name, error = m.error?.name, sim = m.sim, parts = partsText(m.parts)))
                }
            }
        }
    }

    /** The outbox message got its place in Android's store. It keeps its row and its id, so nothing jumps on the screen. */
    suspend fun stored(outboxId: Long, source: Int, providerId: Long): Boolean = withContext(Dispatchers.IO) {
        val raw = try { store.read(source, listOf(providerId)).firstOrNull() } catch (_: StoreUnavailable) { null } ?: return@withContext false
        indexer.change {
            val own = messages.byOutbox(outboxId)?.takeIf { it.source == Source.OUTBOX } ?: return@change false
            // The observer may have been faster and added it as a new message.
            messages.byProvider(source, providerId)?.let { indexer.remove(listOf(it.row)) }
            messages.update(
                listOf(
                    own.copy(
                        source = source, providerId = providerId, threadId = raw.threadId, at = raw.at, sentAt = raw.sentAt, sendAt = null, state = raw.state.name, error = null, sim = raw.sim,
                        address = raw.address.ifBlank { own.address }, parts = partsText(raw.parts) ?: own.parts, fingerprint = Fingerprint.of(true, raw.address.ifBlank { own.address }, raw.at, raw.body.ifEmpty { raw.subject.orEmpty() }),
                    ),
                ),
            )
            if (raw.at != own.at || raw.sim != own.sim) indexer.recount(listOf(own.conversation))
            true
        }
    }

    private fun row(m: OutboxMessage) = MessageRow(
        source = Source.OUTBOX, providerId = m.id, outbox = m.id, threadId = 0, address = m.address, body = m.body, at = m.at, outgoing = true, state = m.state.name,
        error = m.error?.name, sendAt = m.sendAt, sim = m.sim, read = true, parts = partsText(m.parts), fingerprint = Fingerprint.of(true, m.address, m.at, m.body),
        chat = Senders.chatOf(m.conversationId.value), conversation = m.conversationId.value, category = CategoryId.PERSONAL.value, engine = indexer.engineVersion,
        hasLink = "http" in m.body,
    )
}
