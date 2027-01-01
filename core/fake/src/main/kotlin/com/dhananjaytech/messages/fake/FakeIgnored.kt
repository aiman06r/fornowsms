package com.dhananjaytech.messages.fake

import com.dhananjaytech.messages.model.Ignored
import com.dhananjaytech.messages.model.IgnoredRepository
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MoneyEntry
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.UndoKind
import com.dhananjaytech.messages.model.settings.LockScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

internal class FakeIgnored(private val graph: FakeAppGraph) : IgnoredRepository {
    /** What was taken away, to put it back. */
    data class Item(val message: MessageId, val reminder: Reminder?, val entry: MoneyEntry?)

    private val db get() = graph.db

    override fun messages(id: ReminderId): Flow<List<Message>> = db.map { d ->
        val source = d.reminders.firstOrNull { it.id == id }?.sourceMessageId
        d.messages.filter { it.id == source && it.binnedAt == null }
    }.distinctUntilChanged()

    // As the real one: a locked chat is left out.
    override val ignored: Flow<List<Ignored>> = combine(db, graph.settings.settings, graph.lock.unlocked(LockScope.CHOSEN_CHATS)) { d, settings, open ->
        d.ignored.mapNotNull { item ->
            val message = d.messages.firstOrNull { it.id == item.message }
            if (message != null && !open && settings.lock.locks(LockScope.CHOSEN_CHATS) && message.conversationId in settings.lock.chats) return@mapNotNull null
            Ignored(item.message.value, message?.insight?.sender?.name ?: message?.address ?: item.reminder?.title.orEmpty(), message?.at ?: 0, message)
        }.sortedByDescending { it.at }
    }.distinctUntilChanged()

    override fun isIgnored(id: MessageId): Flow<Boolean> = db.map { d -> d.ignored.any { it.message == id } }.distinctUntilChanged()

    override suspend fun ignore(id: MessageId) = graph.change(UndoKind.IGNORE, 1) { d ->
        val reminder = d.reminders.firstOrNull { it.byApp && it.sourceMessageId == id }
        val entry = d.entries.firstOrNull { it.messageId == id }
        d.copy(reminders = d.reminders - setOfNotNull(reminder), entries = d.entries - setOfNotNull(entry), ignored = d.ignored.filter { it.message != id } + Item(id, reminder, entry))
    }

    override suspend fun ignore(id: ReminderId) = db.value.reminders.firstOrNull { it.id == id }?.sourceMessageId?.let { ignore(it) } ?: Unit

    override suspend fun bringBack(id: MessageId) = db.update { d ->
        val item = d.ignored.firstOrNull { it.message == id } ?: return@update d
        d.copy(reminders = d.reminders + listOfNotNull(item.reminder), entries = d.entries + listOfNotNull(item.entry), ignored = d.ignored - item)
    }

    override suspend fun bringBack(item: Ignored) = bringBack(MessageId(item.id))
}
