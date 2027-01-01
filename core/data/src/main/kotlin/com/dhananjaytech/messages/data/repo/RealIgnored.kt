package com.dhananjaytech.messages.data.repo

import com.dhananjaytech.messages.data.correctionOf
import com.dhananjaytech.messages.data.correctionText
import com.dhananjaytech.messages.data.db.CorrectionRow
import com.dhananjaytech.messages.data.db.MessageRow
import com.dhananjaytech.messages.data.db.ReminderRow
import com.dhananjaytech.messages.data.index.Indexer
import com.dhananjaytech.messages.data.index.MoneyBook
import com.dhananjaytech.messages.data.index.Senders
import com.dhananjaytech.messages.data.index.held
import com.dhananjaytech.messages.data.index.ownMessages
import com.dhananjaytech.messages.data.index.owners
import com.dhananjaytech.messages.data.index.partsOf
import com.dhananjaytech.messages.data.detailOf
import com.dhananjaytech.messages.data.insightOf
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.Ignored
import com.dhananjaytech.messages.model.IgnoredRepository
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.Repeat
import com.dhananjaytech.messages.model.UndoKind
import com.dhananjaytech.messages.model.isMoney
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

/**
 * "Ignore" is kept with the message, as a [Correction]: so it lives through a new engine, another row of the same message and
 * a backup. The reminder keeps its row as removed, so a later message about the same thing finds it and brings nothing back.
 */
class RealIgnored(
    private val indexer: Indexer, private val messages: RealMessages, private val mapper: Mapper, private val payments: RealMoney,
    private val book: MoneyBook, private val undo: UndoCenter, private val clock: AppClock, private val cover: Cover,
) : IgnoredRepository {
    private val reminders = indexer.db.reminders()
    private val money = indexer.db.money()
    private val texts = indexer.db.messages()

    private fun changes(vararg tables: String) = indexer.db.invalidationTracker.createFlow(*tables)

    private fun ReminderRow.made(): List<Long> = (partsOf(this).map { it.by } + listOfNotNull(sourceFingerprint)).distinct()

    /** The messages that are here and not in the bin, newest first. */
    private suspend fun here(fingerprints: Collection<Long>): List<MessageRow> =
        fingerprints.chunked(500).flatMap { texts.byFingerprints(it) }.filter { !it.binned }.sortedByDescending { it.at }.distinctBy { it.fingerprint }

    override fun messages(id: ReminderId): Flow<List<Message>> = combine(changes("reminder", "message"), cover.chats) { _, _ ->
        reminders.byId(id.value)?.let { row -> here(row.made()).map { mapper.message(it) } }.orEmpty()
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    // ---- What is ignored

    /** "Not a payment" on a bill says nothing about its reminder, which is still there. */
    private fun Correction.hides(detail: Detail?) = ignored || notMoney && (detail == null || detail is Detail.Transaction)

    private suspend fun removed(message: Long): List<ReminderRow> = reminders.owners(message, deleted = true)

    override fun isIgnored(id: MessageId): Flow<Boolean> = combine(changes("correction", "reminder", "message"), cover.chats) { _, locked ->
        val row = messages.rowNow(id)?.takeIf { it.conversation !in locked } ?: return@combine false
        correctionOf(money.correction(row.fingerprint)?.json)?.hides(insightOf(row.insight)?.detail) == true || removed(row.fingerprint).isNotEmpty()
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    override val ignored: Flow<List<Ignored>> = combine(changes("correction", "reminder", "message"), cover.chats, cover.money) { _, locked, closed ->
        val gone = reminders.removed()
        val fixes = money.corrections().mapNotNull { row -> correctionOf(row.json)?.takeIf { it.notMoney }?.let { row.fingerprint to it } }.toMap()
        val found = here((gone.flatMap { it.ownMessages() } + fixes.keys).distinct()).associateBy { it.fingerprint }
        val closedSenders = locked.mapTo(HashSet(), Senders::chatOf)
        suspend fun one(row: MessageRow): Ignored? {
            if (row.conversation in locked) return null
            val message = mapper.message(row)
            if (closed && message.insight?.isMoney == true) return null
            return Ignored(row.fingerprint.toString(), message.insight?.sender?.name ?: row.address, row.at, message)
        }
        val told = HashSet<Long>()
        val list = gone.mapNotNull { row ->
            val made = row.ownMessages()
            told += made
            val newest = made.mapNotNull(found::get).maxByOrNull { it.at }
            if (newest != null) one(newest)
            else if (row.senderKey in closedSenders || closed && detailOf(row.detail) is Detail.Bill) null
            else Ignored(row.id, row.title, row.sourceAt, null)
        } + fixes.filterKeys { it !in told }.mapNotNull { (message, fix) -> found[message]?.takeIf { fix.hides(insightOf(it.insight)?.detail) }?.let { one(it) } }
        // A new engine can have made two reminders of one message.
        list.distinctBy { it.id }.sortedByDescending { it.at }
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    // ---- Ignore and back

    override suspend fun ignore(id: MessageId) = withContext(Dispatchers.Default) {
        val row = messages.rowNow(id) ?: return@withContext
        if (correctionOf(money.correction(row.fingerprint)?.json)?.ignored == true) return@withContext
        val reminder = reminders.owners(row.fingerprint, deleted = false).firstOrNull()
        takeAway(reminder, row.fingerprint)
    }

    override suspend fun ignore(id: ReminderId) = withContext(Dispatchers.Default) { reminders.byId(id.value)?.let { takeAway(it, null) } ?: Unit }

    private suspend fun takeAway(reminder: ReminderRow?, message: Long?) {
        val made = reminder?.ownMessages() ?: listOfNotNull(message)
        val before = indexer.change {
            val before = made.chunked(500).flatMap { money.corrections(it) }
            book.ignore(made)
            if (reminder != null) reminders.put(reminder.held().copy(deleted = true))
            again(made)
            before
        }
        undo.offer(UndoKind.IGNORE, 1) {
            indexer.change {
                // Messages that joined this reminder while Undo was offered inherited its Ignore.
                val gone = reminders.removed().filter { it.id == reminder?.id || it.ownMessages().any(made::contains) }
                val now = (made + gone.flatMap { it.ownMessages() }).distinct()
                unmark(now, before.associateBy { it.fingerprint })
                gone.forEach { reminders.remove(it.id) }
                if (reminder != null) reminders.put(reminder)
                again(now)
            }
        }
    }

    override suspend fun bringBack(id: MessageId) = withContext(Dispatchers.Default) { messages.rowNow(id)?.let { back(it.fingerprint, removed(it.fingerprint)) } ?: Unit }

    override suspend fun bringBack(item: Ignored) = item.message?.let { bringBack(it.id) } ?: withContext(Dispatchers.Default) { reminders.byId(item.id)?.let { back(null, listOf(it)) } ?: Unit }

    private suspend fun unmark(made: List<Long>, before: Map<Long, CorrectionRow> = emptyMap()) {
        for (row in made.chunked(500).flatMap { money.corrections(it) }) {
            val was = before[row.fingerprint]
            val old = correctionOf(was?.json) ?: Correction()
            val left = (correctionOf(row.json) ?: Correction()).copy(notMoney = old.notMoney, ignored = old.ignored)
            if (left == Correction()) money.removeCorrection(row.fingerprint)
            else money.put(if (was != null && left == old) was else CorrectionRow(row.fingerprint, correctionText(left), clock.now()))
        }
    }

    private suspend fun back(message: Long?, gone: List<ReminderRow>) {
        val made = (gone.flatMap { it.ownMessages() } + listOfNotNull(message)).distinct()
        indexer.change {
            unmark(made)
            val here = made.chunked(500).flatMap { texts.byFingerprints(it) }.filter { it.at >= indexer.oldestReminder() }.mapTo(HashSet()) { it.fingerprint }
            for (row in gone) {
                val byUser = row.edited || row.doneByUser || row.snoozedUntil != null || row.repeat != Repeat.NONE.name
                // Its messages make it again, as the engine reads them now.
                val own = row.ownMessages()
                if (!byUser && own.isNotEmpty() && own.all { it in here }) reminders.remove(row.id) else reminders.put(row.copy(deleted = false))
            }
            again(made)
        }
    }

    /** Restore entries, account facts and reminders from the current corrections. */
    private suspend fun again(made: List<Long>) {
        val rows = made.chunked(500).flatMap { texts.byFingerprints(it) }
        book.forget()
        payments.refresh(rows)
    }
}
