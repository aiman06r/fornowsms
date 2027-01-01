package com.dhananjaytech.messages.data.repo

import com.dhananjaytech.messages.data.Ref
import com.dhananjaytech.messages.data.correctionOf
import com.dhananjaytech.messages.data.db.AccountRow
import com.dhananjaytech.messages.data.db.ChatState
import com.dhananjaytech.messages.data.db.MessageRow
import com.dhananjaytech.messages.data.db.Source
import com.dhananjaytech.messages.data.index.Indexer
import com.dhananjaytech.messages.data.index.RestoringMarks
import com.dhananjaytech.messages.data.index.Senders
import com.dhananjaytech.messages.data.index.Syncer
import com.dhananjaytech.messages.data.index.sortInput
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.Folder
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.SavedCorrection
import com.dhananjaytech.messages.model.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * What only this index knows and a backup must carry. `:app` maps it to `AppDataStore` of `:core:backup`; the two modules
 * do not see each other. The `keep` functions only add: a choice made on this phone always wins, and twice is like once.
 */
class UserData(
    private val indexer: Indexer, private val syncer: Syncer, private val conversations: RealConversations, private val reminders: RealReminders,
    private val money: RealMoney, private val settings: SettingsRepository, private val clock: AppClock,
) {
    data class Mark(val starred: Boolean = false, val binnedAt: Long? = null, val category: CategoryId? = null, val correction: Correction? = null)
    data class Chat(
        val id: ConversationId, val participants: List<String>, val groupKey: String?, val category: CategoryId,
        val pinned: Boolean, val muted: Boolean, val archived: Boolean, val blocked: Boolean,
    )
    data class LinkedReminder(val reminder: Reminder, val source: Ref?, val paidBy: Ref?)
    data class Account(val id: String, val name: String?, val hidden: Boolean, val kind: String? = null)

    private val messages = indexer.db.messages()
    private val user = indexer.db.user()
    private val dao = indexer.db.money()

    private suspend fun rows(refs: Collection<Ref>): Map<Ref, MessageRow> = refs.groupBy({ it.source }, { it.id })
        .flatMap { (source, ids) -> ids.chunked(500).flatMap { messages.byProviders(source, it) } }.associateBy { Ref(it.source, it.providerId) }

    /** The messages of a backup were stored a moment ago: reads them now, so that nothing that belongs to them has to wait. */
    private suspend fun rowsNow(refs: Set<Ref>): Map<Ref, MessageRow> {
        val missing = refs - rows(refs).keys
        missing.groupBy({ it.source }, { it.id }).forEach { (source, ids) -> syncer.syncIds(source, ids) }
        return rows(refs)
    }

    suspend fun marks(refs: List<Ref>): Map<Ref, Mark> = withContext(Dispatchers.Default) {
        val rows = rows(refs)
        // A person's chat is moved as a whole; its messages carry that place.
        val chats = rows.values.mapTo(HashSet()) { it.conversation }.chunked(500).flatMap { user.states(it) }.associate { it.conversation to it.movedTo }
        rows.mapValues { (_, row) ->
            Mark(row.starred, row.binnedAt.takeIf { row.binned }, (row.moved ?: chats[row.conversation])?.let(::CategoryId), correctionOf(dao.correction(row.fingerprint)?.json))
        }.filterValues { it != Mark() }
    }

    suspend fun keepMarks(marks: Map<Ref, Mark>) = withContext(Dispatchers.Default + RestoringMarks()) {
        val rows = rowsNow(marks.keys)
        val keepMs = settings.settings.value.bin.keepDays * DAY
        indexer.change {
            indexer.clockGuard.check()
            val touched = HashSet<String>()
            for ((ref, mark) in marks) {
                val row = rows[ref] ?: continue
                if (mark.starred) messages.setStarred(listOf(row.row), true)
                // The full time in the bin starts now: an old backup must not delete anything right after it came back.
                if (mark.binnedAt != null && !row.binned) { if (row.source == Source.MMS) indexer.seal(listOf(row.row)); messages.bin(listOf(row.row), clock.now(), clock.now() + keepMs); touched += row.conversation }
                val to = mark.category?.value ?: continue
                if (Senders.isOneChat(row.chat)) {
                    val state = user.state(row.conversation) ?: ChatState(row.conversation, row.chat)
                    if (state.movedTo == null) { user.put(state.copy(movedTo = to)); touched += row.conversation }
                } else if (row.moved == null && !row.outgoing) {
                    messages.setMoved(listOf(row.row), to)
                    indexer.sortAgain(listOf(row.copy(moved = to).sortInput()))
                }
            }
            indexer.summarise(touched)
        }
        val fixes = marks.mapNotNull { (ref, mark) -> mark.correction?.let { fix -> rows[ref]?.fingerprint?.let { it to fix } } }.toMap()
        if (fixes.isNotEmpty()) money.keep(fixes)
    }

    suspend fun chats(include: Set<ConversationId>): List<Chat> = withContext(Dispatchers.Default) {
        val ids = LinkedHashSet<String>()
        user.chosenStates().mapTo(ids) { it.conversation }
        include.mapTo(ids) { it.value }
        ids.mapNotNull { conversations.now(ConversationId(it))?.let(::chat) }
    }

    private fun chat(c: Conversation) = Chat(c.id, c.participants.map { it.address }, c.groupKey, c.category, c.pinned, c.muted, c.folder == Folder.ARCHIVE, c.blocked)

    /** Ids are made from numbers and sender IDs, so they are mostly the same on another phone. Blocks travel in the block list. */
    suspend fun keepChats(chats: List<Chat>): Map<ConversationId, ConversationId> = withContext(Dispatchers.Default) {
        val ids = chats.associate { c ->
            val here = if (Senders.isOneChat(c.id.value) && c.participants.isNotEmpty()) indexer.senders.chat(c.participants.first(), c.participants) else c.id.value
            c.id to ConversationId(here)
        }
        indexer.change {
            for (c in chats) {
                val id = ids.getValue(c.id).value
                val old = user.state(id)
                if (!c.pinned && !c.muted && !c.archived) continue
                val state = old ?: ChatState(id, Senders.chatOf(id))
                user.put(state.copy(pinned = state.pinned || c.pinned, muted = state.muted || c.muted, archivedAt = state.archivedAt ?: clock.now().takeIf { c.archived && old == null }))
                indexer.choose(listOf(id))
            }
        }
        ids
    }

    suspend fun reminders(): List<LinkedReminder> = withContext(Dispatchers.Default) {
        val list = reminders.ofUser(settings.settings.value.lock.chats.mapTo(HashSet()) { it.value })
        val places = list.flatMap { listOfNotNull(it.second, it.third) }.distinct().chunked(500).flatMap { messages.places(it) }
            .filter { it.source != Source.OUTBOX && it.providerId > 0 }.associate { it.fingerprint to Ref(it.source, it.providerId) }
        list.map { (reminder, source, paidBy) -> LinkedReminder(reminder, source?.let(places::get), paidBy?.let(places::get)) }
    }

    suspend fun keepReminders(list: List<LinkedReminder>) = withContext(Dispatchers.Default) {
        val rows = rowsNow(list.flatMap { listOfNotNull(it.source, it.paidBy) }.toSet())
        list.forEach { reminders.keep(it.reminder, it.source?.let(rows::get), it.paidBy?.let(rows::get)) }
    }

    suspend fun corrections(): List<SavedCorrection> = money.allCorrections()
    suspend fun keepCorrections(list: List<SavedCorrection>) = withContext(Dispatchers.Default) { list.forEach { money.keep(it) } }

    suspend fun accounts(): List<Account> = dao.chosenAccounts().map { Account(it.id, it.userName, it.hidden, it.userKind) }
    suspend fun keepAccounts(list: List<Account>) = indexer.change {
        for (a in list) {
            // Without a brand it stays invisible until the first message of this account is read.
            val old = dao.account(a.id) ?: AccountRow(a.id, brand = "", kind = "OTHER", ending = null)
            dao.put(old.copy(userName = old.userName ?: a.name, hidden = old.hidden || a.hidden, userKind = old.userKind ?: a.kind))
        }
    }

    private companion object { const val DAY = 86_400_000L }
}
