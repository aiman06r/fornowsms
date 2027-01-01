package com.dhananjaytech.messages.data.repo

import android.util.LruCache
import com.dhananjaytech.messages.data.MessageIds
import com.dhananjaytech.messages.data.db.ConversationRow
import com.dhananjaytech.messages.data.db.ConversationWithLast
import com.dhananjaytech.messages.data.db.MessageRow
import com.dhananjaytech.messages.data.db.SimKey
import com.dhananjaytech.messages.data.db.UserDao
import com.dhananjaytech.messages.data.index.ContactBook
import com.dhananjaytech.messages.data.index.Indexer
import com.dhananjaytech.messages.data.index.Senders
import com.dhananjaytech.messages.data.insightOf
import com.dhananjaytech.messages.data.partsOf
import com.dhananjaytech.messages.data.stringsOf
import com.dhananjaytech.messages.data.waitingOf
import com.dhananjaytech.messages.data.whyOf
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.SmsInsight
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationKind
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.Folder
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MmsWaiting
import com.dhananjaytech.messages.model.Participant
import com.dhananjaytech.messages.model.SendError
import com.dhananjaytech.messages.model.SimId

/** Turns index rows into the app's classes. */
class Mapper(private val contacts: ContactBook, private val indexer: Indexer, private val user: UserDao, private val downloads: Downloads, private val cover: Cover) {

    /** [covered] = the chat is locked: only what the inbox row needs is left. [insight] = for a row that is not stored. */
    suspend fun message(row: MessageRow, covered: Boolean = cover.hides(row.conversation), insight: SmsInsight? = null): Message {
        if (covered) return Message(
            id = MessageIds.of(row), conversationId = ConversationId(row.conversation), address = if (Senders.isGroup(row.chat)) "" else row.address, body = "", at = row.at, outgoing = row.outgoing,
            state = enumOr(row.state, DeliveryState.NONE), sendAt = row.sendAt, error = row.error?.let { enumOr(it, SendError.OTHER) },
            simId = row.sim.takeIf { it != SimKey.UNKNOWN }?.let(::SimId), read = row.read, starred = row.starred, binnedAt = row.binnedAt,
        )
        contacts.all()
        // A new engine that says the same about a message leaves its row as it is (`Syncer.readStale`), so the number comes from both.
        return Message(
            id = MessageIds.of(row), conversationId = ConversationId(row.conversation), address = row.address, body = row.body, at = row.at, outgoing = row.outgoing,
            senderName = if (!row.outgoing && Senders.isGroup(row.chat)) contacts.participant(row.address).name else null,
            state = enumOr(row.state, DeliveryState.NONE), sendAt = row.sendAt, error = row.error?.let { enumOr(it, SendError.OTHER) },
            simId = row.sim.takeIf { it != SimKey.UNKNOWN }?.let(::SimId), read = row.read, starred = row.starred, parts = partsOf(row.parts), subject = row.subject,
            insight = (insight ?: insight(row))?.spentOn(row.spend)?.copy(engineVersion = maxOf(row.engine, indexer.readBy)), binnedAt = row.binnedAt, waiting = waiting(row),
        )
    }

    /** With the spending category as the user corrected it, so a row, Search and the message show the same as Money. */
    private fun SmsInsight.spentOn(spend: String?): SmsInsight = if (spend == null) this else when (val d = detail) {
        is Detail.Transaction -> if (d.spendCategory == spend) this else copy(detail = d.copy(spendCategory = spend))
        is Detail.Bill -> if (d.spendCategory == spend) this else copy(detail = d.copy(spendCategory = spend))
        else -> if (topic == spend) this else copy(topic = spend)
    }

    private fun insight(row: MessageRow): SmsInsight? = row.insight?.let { text -> decoded.get(text) ?: insightOf(text)?.also { decoded.put(text, it) } }

    /** The same rows are shown again after each change of the index, and to decode them is most of that work. */
    private val decoded = LruCache<String, SmsInsight>(400)

    /** Telephony knows how far a download is; Android's store only that there is something to fetch. */
    private fun waiting(row: MessageRow): MmsWaiting? = waitingOf(row.waiting)?.let {
        val now = downloads.now[row.providerId] ?: return MmsWaiting(it.size, it.expires, failed = row.refused)
        now.copy(sizeBytes = now.sizeBytes ?: it.size, expiresAt = if (now.local) null else now.expiresAt ?: it.expires)
    }

    /** [blocked] = null: asks the rules, and waits for a change of the index that is going on. */
    suspend fun conversation(item: ConversationWithLast, covered: Boolean = cover.hides(item.row.id), blocked: Boolean? = null): Conversation {
        contacts.all()
        val row = item.row
        val last = item.last?.let { message(it, covered) }
        val people = stringsOf(row.participants).map(contacts::participant)
        return Conversation(
            id = ConversationId(row.id), title = title(row.chat, row.brand, people), kind = enumOr(row.kind, ConversationKind.COMPANY),
            participants = people, senderIds = stringsOf(row.senderIds), groupKey = row.chat.takeIf { row.kind == ConversationKind.COMPANY.name },
            category = CategoryId(row.category), folder = if (row.binned) Folder.BIN else if (row.archived) Folder.ARCHIVE else Folder.INBOX,
            last = last, unreadCount = row.unread, pinned = row.pinned, muted = row.muted, blocked = blocked ?: blocked(row),
            draft = if (row.hasDraft && !row.binned && !covered) user.draft(row.id)?.body else null, canReply = Senders.canReply(row.chat),
            // A reason quotes the message.
            why = if (covered) emptyList() else whyOf(item.last?.ruleWhy).ifEmpty { last?.insight?.why.orEmpty() }, binnedAt = row.lastBinnedAt,
        )
    }

    /** A chat the user opened to write in, before its first message. */
    suspend fun emptyConversation(id: ConversationId): Conversation? {
        val recipients = stringsOf(user.state(id.value)?.recipients).ifEmpty { return null }
        contacts.all()
        val people = recipients.map(contacts::participant)
        val chat = Senders.chatOf(id.value)
        return Conversation(
            id, title(chat, null, people), if (Senders.isGroup(chat)) ConversationKind.GROUP else ConversationKind.PERSON,
            people, recipients, null, CategoryId.PERSONAL, last = null, draft = if (cover.hides(id.value)) null else user.draft(id.value)?.body,
        )
    }

    /** The name of a chat, without its messages. */
    suspend fun title(row: ConversationRow): String = title(row.chat, row.brand, row.participants)
    suspend fun title(chat: String, brand: String?, participants: String): String {
        contacts.all()
        return title(chat, brand, stringsOf(participants).map(contacts::participant))
    }

    /** [company] = the brand or the clean sender ID; it never comes from the text of a message. */
    private fun title(chat: String, company: String?, people: List<Participant>) = if (Senders.isOneChat(chat)) people.joinToString(", ") { it.name ?: it.address } else company ?: people.firstOrNull()?.let { it.name ?: it.address }.orEmpty()

    private suspend fun blocked(row: ConversationRow) = indexer.sorterForReading().isBlocked(row.chat, stringsOf(row.senderIds).firstOrNull().orEmpty())
}

internal inline fun <reified T : Enum<T>> enumOr(name: String?, other: T): T = enumValues<T>().firstOrNull { it.name == name } ?: other
