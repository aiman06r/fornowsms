package com.dhananjaytech.messages.data.index

import androidx.sqlite.db.SimpleSQLiteQuery
import com.dhananjaytech.messages.data.db.ChatState
import com.dhananjaytech.messages.data.db.ChoicesOf
import com.dhananjaytech.messages.data.db.ConversationRow
import com.dhananjaytech.messages.data.db.DraftRow
import com.dhananjaytech.messages.data.db.GroupCount
import com.dhananjaytech.messages.data.db.MessageRow
import com.dhananjaytech.messages.data.db.MessagesDb
import com.dhananjaytech.messages.data.db.MetaRow
import com.dhananjaytech.messages.data.db.SimKey
import com.dhananjaytech.messages.data.db.SortInput
import com.dhananjaytech.messages.data.db.UnreadOf
import com.dhananjaytech.messages.data.repo.CategoryStore
import com.dhananjaytech.messages.data.repo.Queries
import com.dhananjaytech.messages.data.stringsOf
import com.dhananjaytech.messages.data.stringsText
import com.dhananjaytech.messages.data.whyText
import com.dhananjaytech.messages.intel.Why
import com.dhananjaytech.messages.intel.WhyCode
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationKind

/**
 * Keeps the inbox rows equal to the messages. [count] works a chat out from all its messages. [grow], [read] and [choose]
 * write only what a new message, "read" or a choice of the user changes; in doubt they [count]. All of them give the same
 * rows, and a row that stays the same is not written. Call them inside [Indexer.change].
 */
internal class ChatRows(db: MessagesDb, private val senders: Senders, private val contacts: ContactBook, private val categories: CategoryStore, private val sorter: suspend () -> Sorter, private val renamed: Map<String, Set<String>>) {
    private val messages = db.messages()
    private val conversations = db.conversations()
    private val user = db.user()

    /** Where [count] and [grow] put messages of people. Written for many chats together. */
    private class Places {
        /** Category to chats: each of their messages. */
        val chats = HashMap<String, MutableList<String>>()
        /** Category to messages. */
        val rows = HashMap<String, MutableList<Long>>()
        /** Not what the engine says, but from somebody the user knows. */
        val known = ArrayList<Long>()
    }

    private suspend fun write(places: Places) {
        for ((category, ids) in places.chats) messages.setCategoryOfChats(ids, category)
        for ((category, rows) in places.rows) rows.chunked(500).forEach { messages.setCategory(it, category) }
        places.known.chunked(500).forEach { messages.setReason(it, CategoryId.PERSONAL.value, KNOWN_PERSON) }
    }

    /** [placed] = no message is new or has moved, so each one has the category of its chat already. */
    suspend fun count(ids: Collection<String>, placed: Boolean = false) {
        // In a new process nobody may have asked for them yet, and without them no person is known.
        contacts.all()
        var todo: Collection<String> = ids.filterTo(LinkedHashSet()) { it.isNotEmpty() && !it.startsWith(Indexer.COPY) }
        while (todo.isNotEmpty()) todo = todo.chunked(PART).flatMap { count(it, placed) }.distinct()
    }

    /** Returns the chats that took over the pin, archive or draft of one that is empty now: they are worked out after it. */
    private suspend fun count(ids: List<String>, placed: Boolean): List<String> {
        val groups = messages.groups(ids).groupBy { it.id }
        val since = groups.filterValues { all -> all.any { it.binned } }.keys.let { if (it.isEmpty()) emptyMap() else messages.binnedSince(it.toList()).associate { one -> (one.conversation to one.sim) to one.since } }
        val old = conversations.rows(ids).groupBy { it.id }
        val states = user.states(ids).associateByTo(HashMap()) { it.conversation }
        val drafts = user.drafts(ids).associateBy { it.conversation }
        val again = ArrayList<String>()
        val here = ids.filter { id ->
            if (id in groups) return@filter true
            val heir = heir(id, states[id], drafts[id])
            if (heir != null) again += heir.id
            // A draft that found no other place keeps its chat.
            id in drafts && heir?.draftToo != true
        }
        for (id in here) if (id !in old && id !in states) {
            val from = mutedFrom(id) ?: continue
            if (user.state(id) != null) continue
            val state = ChatState(id, Senders.chatOf(id), muted = true)
            user.put(state)
            user.put(MetaRow("mutedFrom:$id", from))
            states[id] = state
        }
        val wrote = messages.senders(here).groupBy({ it.conversation }, { it.address })
        val moved = here.associateWith { id -> states[id]?.movedTo?.takeIf { categories.exists(it) } }
        val newest = newestIncoming(here.filter { id -> Senders.isOneChat(id) && moved[id] == null && groups[id].orEmpty().any { !it.binned && it.heardAt != null } }).associateBy { it.conversation }
        val places = Places()
        val out = ArrayList<ConversationRow>()
        for (id in here) {
            val state = states[id]
            val draft = drafts[id]
            val chat = Senders.chatOf(id)
            val own = groups[id].orEmpty()
            val from = wrote[id].orEmpty().take(MOST)
            // A draft can outlive the last message of its chat: then the row before, or the id, still says who it is.
            val people = (if (Senders.isGroup(chat)) groupPeople(chat, state) else listOfNotNull(from.firstOrNull() ?: messages.newestAddress(id) ?: stringsOf(state?.recipients).firstOrNull()))
                .ifEmpty { stringsOf(old[id]?.firstOrNull()?.participants) }.ifEmpty { Senders.filedAs(id) }
            val sent = own.any { it.sent > 0 }
            val category = if (!Senders.isOneChat(chat)) Senders.tabOf(id) else {
                val last = newest[id]
                val found = moved[id] ?: if (last == null) CategoryId.PERSONAL.value else {
                    val place = sorter().place(last)
                    if (!isKnown(chat, place, sent)) place.category else {
                        if (place.category != CategoryId.PERSONAL.value && last.ruleWhy != KNOWN_PERSON) places.known += last.row
                        CategoryId.PERSONAL.value
                    }
                }
                if (own.isNotEmpty() && !(placed && old[id]?.firstOrNull()?.category == found)) places.chats.getOrPut(found) { ArrayList() } += id
                found
            }
            val base = ConversationRow(
                id = id, sim = SimKey.ANY, binned = false, chat = chat, kind = kindOf(chat), category = category, lastRow = null, lastAt = draft?.at ?: 0, lastBinnedAt = null, unread = 0, total = 0,
                brand = brandOf(chat, people), senderIds = stringsText(from.ifEmpty { people }), participants = stringsText(people), archived = state?.archivedAt != null, pinned = state?.pinned == true,
                muted = state?.muted == true, hasDraft = draft != null,
                heardAt = own.mapNotNull { it.heardAt }.maxOrNull(), wrote = sent, firstAt = own.minOfOrNull { it.firstAt } ?: 0,
            )
            for ((binned, sims) in own.groupBy { it.binned }) {
                val last = sims.maxWith(compareBy(GroupCount::lastAt, GroupCount::lastRow))
                val side = base.copy(binned = binned, lastBinnedAt = if (binned) sims.mapNotNull { since[id to it.sim] }.minOrNull() else null)
                out += side.copy(lastRow = last.lastRow, lastAt = last.lastAt, unread = if (binned) 0 else sims.sumOf { it.unread }, total = sims.sumOf { it.total })
                for (one in sims) out += side.copy(sim = one.sim, lastRow = one.lastRow, lastAt = one.lastAt, lastBinnedAt = if (binned) since[id to one.sim] else null, unread = if (binned) 0 else one.unread, total = one.total)
            }
            if (draft != null && own.none { !it.binned }) out += base
        }
        write(places)
        write(old.values.flatten(), out)
        return again
    }

    /** A new chat in Health or Food is as quiet as the chat its messages would be in without this tab. [from] = the tabs of its messages. */
    suspend fun startsMuted(id: String, from: List<String>? = null) = mutedFrom(id, from) != null

    private suspend fun mutedFrom(id: String, from: List<String>? = null): String? {
        if (Senders.isOneChat(id) || Senders.tabOf(id) !in categories.topics()) return null
        return (from ?: messages.fallbacksOf(id)).firstNotNullOfOrNull {
            Senders.conversation(Senders.chatOf(id), it).takeIf { before -> user.state(before)?.muted == true }
        }
    }

    /** Before the list of chats is made again: one that the user hears beside a muted one is not new. */
    suspend fun keepLoud() {
        for (id in conversations.idsIn(categories.topics())) if (user.state(id) == null && startsMuted(id)) user.put(ChatState(id, Senders.chatOf(id)))
    }

    /** Everything moved to another category: pin, mute, archive and draft go with it. Null = nothing to take over. */
    private class Heir(val id: String, val draftToo: Boolean)

    private suspend fun heir(id: String, state: ChatState?, draft: DraftRow?): Heir? {
        val next = renamed[id]?.lastOrNull() ?: return null
        val there = if (state == null) null else user.state(next)
        val takesState = state != null && (there == null || there == ChatState(next, Senders.chatOf(next), muted = true) && user.meta("mutedFrom:$next") == id)
        val takesDraft = draft != null && user.draft(next) == null
        if (takesState) {
            user.put(state.copy(conversation = next, chat = Senders.chatOf(next)))
            user.removeState(id)
            user.removeMeta("mutedFrom:$next")
            user.removeMeta("mutedFrom:$id")
        }
        if (takesDraft) { user.put(draft!!.copy(conversation = next)); user.removeDraft(id) }
        return if (takesState || takesDraft) Heir(next, takesDraft) else null
    }

    private suspend fun newestIncoming(ids: List<String>): List<SortInput> = if (ids.isEmpty()) emptyList() else messages.sortInputs(
        SimpleSQLiteQuery(
            "WITH c(id) AS (VALUES ${ids.joinToString(",") { "(?)" }}) SELECT ${Queries.SORT_COLUMNS} FROM message WHERE `row` IN (SELECT (SELECT n.`row` FROM message n WHERE n.conversation = c.id AND n.binned = 0 AND n.outgoing = 0 ORDER BY n.at DESC, n.`row` DESC LIMIT 1) FROM c)",
            ids.toTypedArray(),
        ),
    )

    private suspend fun write(old: List<ConversationRow>, new: List<ConversationRow>) {
        val before = old.associateByTo(HashMap()) { Triple(it.id, it.sim, it.binned) }
        val (known, fresh) = new.map { it to before.remove(Triple(it.id, it.sim, it.binned)) }.partition { it.second != null }
        if (before.isNotEmpty()) conversations.remove(before.values.toList())
        known.filter { it.first != it.second }.map { it.first }.let { if (it.isNotEmpty()) conversations.update(it) }
        if (fresh.isNotEmpty()) conversations.insert(fresh.map { it.first })
    }

    /** Messages that have just been stored, with their row numbers. */
    suspend fun grow(rows: List<MessageRow>) {
        contacts.all()
        val new = rows.filter { it.conversation.isNotEmpty() && !it.conversation.startsWith(Indexer.COPY) }.groupBy { it.conversation }
        val unsure = ArrayList<String>()
        for (ids in new.keys.chunked(PART)) {
            val old = conversations.rows(ids).groupBy { it.id }
            val states = user.states(ids).associateBy { it.conversation }
            val places = Places()
            val out = ArrayList<ConversationRow>()
            for (id in ids) {
                val grown = old[id]?.let { grown(it, states[id], new.getValue(id), places) }
                if (grown == null) unsure += id else out += grown
            }
            write(places)
            write(out.mapTo(HashSet()) { it.id }.flatMap { old.getValue(it) }, out)
        }
        count(unsure)
    }

    /** The rows of one chat with [new] in it. Null = only all its messages can tell. */
    private suspend fun grown(old: List<ConversationRow>, state: ChatState?, new: List<MessageRow>, places: Places): List<ConversationRow>? {
        val any = old.firstOrNull { it.sim == SimKey.ANY && !it.binned }?.takeIf { it.total > 0 } ?: return null
        if (new.any { it.binned }) return null
        val chat = any.chat
        val one = Senders.isOneChat(chat)
        val wrote = any.wrote || new.any { it.outgoing }
        // Now the user knows this person, and an older message can count otherwise.
        if (one && wrote != any.wrote) return null
        val heard = new.filter { !it.outgoing }.sortedWith(compareBy({ it.at }, { it.row }))
        val from = whoWrote(if (any.heardAt == null) emptyList() else stringsOf(any.senderIds), any, heard) ?: return null
        val before = stringsOf(any.participants)
        val people = when {
            Senders.isGroup(chat) -> before.ifEmpty { return null }
            from.isNotEmpty() -> from.take(1)
            else -> before.takeIf { p -> p.isNotEmpty() && new.all { it.address == p.first() } } ?: return null
        }
        val last = heard.lastOrNull()
        val leads = last != null && (any.heardAt == null || last.at >= any.heardAt)
        // The newest one lies in the bin, so another one decides about the category.
        if (one && last != null && !leads && old.any { it.binned }) return null
        val movedTo = state?.movedTo?.takeIf { one && categories.exists(it) }
        val category = when {
            movedTo != null -> movedTo
            !one || !leads -> any.category
            else -> {
                val place = Place(last!!.category, last.ruleWhy)
                if (!isKnown(chat, place, wrote)) place.category else {
                    if (place.category != CategoryId.PERSONAL.value) places.known += last.row
                    CategoryId.PERSONAL.value
                }
            }
        }
        if (one && category != any.category) places.chats.getOrPut(category) { ArrayList() } += any.id
        else if (one) new.filter { it.category != category }.mapTo(places.rows.getOrPut(category) { ArrayList() }) { it.row }

        val senderIds = stringsText(from.ifEmpty { people })
        val participants = stringsText(people)
        val brand = brandOf(chat, people)
        val heardAt = listOfNotNull(any.heardAt, last?.at).maxOrNull()
        val firstAt = minOf(any.firstAt, new.minOf { it.at })
        fun ConversationRow.faced() = copy(
            category = category, brand = brand, senderIds = senderIds, participants = participants, archived = state?.archivedAt != null, pinned = state?.pinned == true, muted = state?.muted == true,
            heardAt = heardAt, wrote = wrote, firstAt = firstAt,
        )
        fun ConversationRow.with(more: List<MessageRow>): ConversationRow {
            val top = more.maxWith(compareBy({ it.at }, { it.row }))
            val newer = lastRow == null || top.at > lastAt || (top.at == lastAt && top.row > lastRow)
            return copy(total = total + more.size, unread = unread + more.count { !it.read }, lastAt = if (newer) top.at else lastAt, lastRow = if (newer) top.row else lastRow)
        }
        val bySim = new.groupByTo(HashMap()) { it.sim }
        val rows = old.mapTo(ArrayList()) { row ->
            val more = if (row.binned) null else if (row.sim == SimKey.ANY) new else bySim.remove(row.sim)
            (if (more == null) row else row.with(more)).faced()
        }
        for ((sim, more) in bySim) rows += any.copy(sim = sim, lastRow = null, lastAt = 0, unread = 0, total = 0).with(more).faced()
        return rows
    }

    /** Who wrote in this chat, the last one first, after [heard], which is sorted by time. Null = the list does not tell. */
    private fun whoWrote(before: List<String>, chat: ConversationRow, heard: List<MessageRow>): List<String>? {
        for (i in 1 until heard.size) if (heard[i].at == heard[i - 1].at && heard[i].address != heard[i - 1].address) return null
        val list = ArrayList(before)
        var top = chat.heardAt ?: Long.MIN_VALUE
        for (m in heard) when {
            m.at > top -> { top = m.at; if (m.address != list.firstOrNull()) { list.remove(m.address); list.add(0, m.address) } }
            m.address == list.firstOrNull() || (m.at <= chat.firstAt && m.address in list) || m.at < chat.firstAt -> Unit
            else -> return null
        }
        for (m in heard.asReversed()) if (m.at < chat.firstAt && m.address !in list) list += m.address
        return if (list.size > MOST) list.subList(0, MOST) else list
    }

    /** Messages were read, or are unread again. */
    suspend fun read(rows: List<Long>, read: Boolean) {
        val flips = HashMap<String, HashMap<Int, Int>>()
        for (part in rows.chunked(500)) {
            for (flip in messages.flips(part, read)) flips.getOrPut(flip.conversation, ::HashMap).merge(flip.sim, flip.total, Int::plus)
            messages.setRead(part, read)
        }
        for (ids in flips.keys.chunked(PART)) conversations.setUnread(
            conversations.rows(ids).filter { !it.binned }.mapNotNull { row ->
                val sims = flips.getValue(row.id)
                val by = if (row.sim == SimKey.ANY) sims.values.sum() else sims[row.sim] ?: return@mapNotNull null
                UnreadOf(row.id, row.sim, binned = false, unread = (row.unread + if (read) -by else by).coerceIn(0, row.total))
            },
        )
    }

    /** The user pinned, muted or archived these chats, or began or ended a draft. */
    suspend fun choose(ids: Collection<String>) {
        val unsure = ArrayList<String>()
        for (part in ids.filter { it.isNotEmpty() }.distinct().chunked(PART)) {
            val old = conversations.rows(part).groupBy { it.id }
            val states = user.states(part).associateBy { it.conversation }
            val drafts = user.drafts(part).mapTo(HashSet()) { it.conversation }
            val out = ArrayList<ChoicesOf>()
            for (id in part) {
                val rows = old[id].orEmpty().filter { !it.binned }
                // A draft alone makes a row, and its end takes it away.
                if (rows.isEmpty() || rows.any { it.total == 0 }) { unsure += id; continue }
                val state = states[id]
                for (row in old.getValue(id)) {
                    val now = ChoicesOf(id, row.sim, row.binned, archived = state?.archivedAt != null, pinned = state?.pinned == true, muted = state?.muted == true, hasDraft = id in drafts)
                    if (now != ChoicesOf(id, row.sim, row.binned, row.archived, row.pinned, row.muted, row.hasDraft)) out += now
                }
            }
            if (out.isNotEmpty()) conversations.setChoices(out)
        }
        count(unsure, placed = true)
    }

    private suspend fun groupPeople(chat: String, state: ChatState?): List<String> =
        state?.recipients?.let(::stringsOf) ?: user.threadOf(chat)?.let { stringsOf(it.recipients) } ?: emptyList()

    private fun brandOf(chat: String, people: List<String>) = if (Senders.isOneChat(chat)) null else people.firstOrNull()?.let { senders.info(it).name }

    /**
     * A person has one conversation, so its category follows the newest message, except for people the user knows. False
     * also when the user's own rule or block decided about the message.
     */
    fun isKnown(chat: String, place: Place, wrote: Boolean): Boolean {
        if (place.why != null && WhyCode.NOT_SURE.name !in place.why) return false
        return Senders.isGroup(chat) || wrote || contacts.known(chat) != null
    }

    companion object {
        /** So many chats go into one statement. */
        private const val PART = 400
        /** So many senders of a chat are kept. */
        private const val MOST = 30
        val KNOWN_PERSON = whyText(listOf(Why(WhyCode.KNOWN_PERSON)))

        fun kindOf(chat: String) = when { Senders.isGroup(chat) -> ConversationKind.GROUP; Senders.isPerson(chat) -> ConversationKind.PERSON; else -> ConversationKind.COMPANY }.name
    }
}
