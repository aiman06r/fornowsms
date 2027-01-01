package com.dhananjaytech.messages.data.repo

import com.dhananjaytech.messages.data.Ref
import com.dhananjaytech.messages.data.db.BlockRow
import com.dhananjaytech.messages.data.db.ChatState
import com.dhananjaytech.messages.data.db.FlagRow
import com.dhananjaytech.messages.data.db.MessageRow
import com.dhananjaytech.messages.data.db.RuleRow
import com.dhananjaytech.messages.data.db.SimKey
import com.dhananjaytech.messages.data.db.Source
import com.dhananjaytech.messages.data.index.Indexer
import com.dhananjaytech.messages.data.index.Syncer
import com.dhananjaytech.messages.data.partsText
import com.dhananjaytech.messages.data.provider.RawMessage
import com.dhananjaytech.messages.data.provider.StoreRef
import com.dhananjaytech.messages.data.provider.StoreUnavailable
import com.dhananjaytech.messages.data.provider.TelephonyStore
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.PendingUndo
import com.dhananjaytech.messages.model.UndoKind
import com.dhananjaytech.messages.model.UndoRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One undo at a time. It lives in memory: after the process dies the action simply stays done. Telephony offers its send delay here too. */
class UndoCenter(private val clock: AppClock, private val scope: CoroutineScope) : UndoRepository {
    private class Offer(val shown: PendingUndo, val rows: Set<Long>, val revert: suspend () -> Unit)
    private val current = MutableStateFlow<PendingUndo?>(null)
    private var offer: Offer? = null
    private val pressed = ArrayList<Offer>()
    private var timer: Job? = null
    private var nextId = 1L
    override val pending: StateFlow<PendingUndo?> = current

    /** [rows] = messages in the bin that this undo brings back; they are not deleted for good while it is possible. */
    @Synchronized fun offer(kind: UndoKind, count: Int, windowMs: Long = WINDOW, rows: Set<Long> = emptySet(), revert: suspend () -> Unit) {
        if (count <= 0) return
        val shown = PendingUndo(nextId++, kind, count, clock.now() + windowMs, shownByScreen = kind in ownScreens)
        offer = Offer(shown, rows, revert)
        current.value = shown
        timer?.cancel()
        timer = scope.launch { delay(windowMs); dismiss(shown.id) }
    }

    private val ownScreens = HashSet<UndoKind>()
    @Synchronized override fun showsItself(kind: UndoKind, on: Boolean) { if (on) ownScreens += kind else ownScreens -= kind }

    /** Pressed in time is pressed: it goes on to the end, also when the screen that asked for it closes. */
    override suspend fun undo(id: Long) {
        val taken = take(id, press = true) ?: return
        withContext(NonCancellable) { try { taken.revert() } finally { release(taken) } }
    }

    override fun dismiss(id: Long) { take(id) }

    /** Messages that an undo brings back now, or still can. */
    @Synchronized fun held(): Set<Long> = pressed.flatMapTo(HashSet()) { it.rows } + offer?.rows.orEmpty()

    /** Waits until nothing can be taken back any more, and nothing is on its way back. */
    suspend fun over() { while (synchronized(this) { offer != null || pressed.isNotEmpty() }) delay(200) }

    /** The user deletes these for good, which is newer than the offer. An undo that was already pressed goes on. */
    @Synchronized fun withdraw(rows: Set<Long>) { offer?.takeIf { it.rows.any(rows::contains) }?.let { take(it.shown.id) } }

    @Synchronized private fun take(id: Long, press: Boolean = false): Offer? {
        val taken = offer?.takeIf { it.shown.id == id } ?: return null
        offer = null
        current.value = null
        if (press) pressed += taken
        return taken
    }

    @Synchronized private fun release(done: Offer) { pressed -= done }

    companion object { const val WINDOW = 7_000L }
}

/** The kind of mark an action changes. Its undo touches nothing else. */
enum class Mark { READ, BIN, MOVED, NONE }

/** What the user chose for some chats, and the rules and block list. */
class Choices(val states: Map<String, ChatState>, val rules: Map<String, RuleRow>, val blocks: Map<String, BlockRow>)

/** How things were before an action. [sim] = the action was only for the messages of this one. [newest] = the last row then. */
class Snapshot(val chats: Set<String>, val flags: List<FlagRow>, val mark: Mark, val choices: Choices, val sim: Int = SimKey.ANY, val newest: Long = Long.MAX_VALUE)

/** Changes of marks on messages, in Android's store and in the index, with their way back. */
class Marks(private val indexer: Indexer, private val store: TelephonyStore, private val syncer: Syncer, private val undo: UndoCenter, private val clock: AppClock) {
    private val messages = indexer.db.messages()
    private val user = indexer.db.user()
    private val outOfBin = MutableSharedFlow<List<Ref>>()
    /** Out of the bin again, by the user or because they cannot be erased. */
    val restored = outOfBin.asSharedFlow()

    private val intoBin = MutableSharedFlow<List<Ref>>()
    val binned = intoBin.asSharedFlow()

    /** Call after the change is stored. */
    suspend fun tellBinned(rows: List<FlagRow>) { if (rows.isNotEmpty()) intoBin.emit(rows.map { Ref(it.source, it.providerId) }) }

    /** Call after the change is stored. */
    suspend fun tellRestored(refs: List<Ref>) { if (refs.isNotEmpty()) outOfBin.emit(refs) }

    suspend fun before(chats: Set<String>, flags: List<FlagRow>, mark: Mark, sim: Int = SimKey.ANY) = Snapshot(chats, flags, mark, choices(chats), sim, if (chats.isEmpty()) Long.MAX_VALUE else messages.newestRow())

    private suspend fun choices(chats: Set<String>) = if (chats.isEmpty()) Choices(emptyMap(), emptyMap(), emptyMap()) else Choices(
        chats.chunked(500).flatMap { user.statesOfChats(it) }.associateBy { it.conversation }, user.rules().associateBy { it.id }, user.blocks().associateBy { it.id },
    )

    /** Offers the way back from [was] to now. Call right after the action. */
    suspend fun offer(kind: UndoKind, count: Int, was: Snapshot) {
        val done = choices(was.chats)
        undo.offer(kind, count, rows = if (was.mark == Mark.BIN) was.flags.mapTo(HashSet()) { it.row } else emptySet()) { restore(was, done) }
    }

    /** Takes back what the action changed. What the user or a new message changed after it stays. */
    private suspend fun restore(was: Snapshot, done: Choices): Unit = reads.withLock {
        val flags = was.flags
        // What Android did not take stays as it is here too.
        val read = if (was.mark != Mark.READ && was.mark != Mark.BIN) emptyList() else flags.groupBy { it.read }.flatMap { (read, rows) -> writeRead(rows, read) }
        indexer.change {
            // The rest of these chats, when a part was missing, is not deleted or read either.
            if (was.mark == Mark.BIN || was.mark == Mark.READ) flags.mapTo(HashSet()) { it.conversation }.let { ids -> indexer.unfinished.drop { it.delete == (was.mark == Mark.BIN) && it.id in ids && it.sim == was.sim } }
            val now = choices(was.chats)
            back(was.choices.rules, done.rules, now.rules, { user.put(it) }, { user.removeRule(it) })
            back(was.choices.blocks, done.blocks, now.blocks, { user.put(it) }, { user.removeBlock(it) })
            for (id in was.choices.states.keys + done.states.keys) {
                val old = was.choices.states[id]
                val new = done.states[id]
                val here = now.states[id]
                when {
                    old == new -> Unit
                    old == null -> user.removeState(id)
                    new == null || here == null -> user.put(old)
                    else -> user.put(
                        here.copy(
                            pinned = if (old.pinned != new.pinned) old.pinned else here.pinned, muted = if (old.muted != new.muted) old.muted else here.muted,
                            archivedAt = if (old.archivedAt != new.archivedAt) old.archivedAt else here.archivedAt, movedTo = if (old.movedTo != new.movedTo) old.movedTo else here.movedTo,
                        ),
                    )
                }
                if (old?.archivedAt != null && new?.archivedAt == null) stayAwake(id, was.newest)
            }
            when (was.mark) {
                Mark.READ -> readAgain(read)
                Mark.BIN -> {
                    readAgain(read)
                    indexer.unbin(flags.filter { !it.binned })
                    for ((times, rows) in flags.filter { it.binned }.groupBy { it.binnedAt!! to it.purgeAt!! }) rows.map { it.row }.chunked(500).forEach { messages.bin(it, times.first, times.second) }
                }
                Mark.MOVED -> {
                    was.chats.chunked(500).forEach { messages.clearMovedOfChats(it) }
                    for ((to, rows) in flags.filter { it.moved != null }.groupBy { it.moved }) rows.map { it.row }.chunked(500).forEach { messages.setMoved(it, to) }
                    indexer.forgetRules()
                    indexer.sortChats(was.chats)
                }
                Mark.NONE -> Unit
            }
            refresh(was.chats, flags, moved = was.mark == Mark.MOVED)
        }
        if (was.mark == Mark.BIN) {
            tellRestored(flags.filter { !it.binned }.map { Ref(it.source, it.providerId) })
            tellBinned(flags.filter { it.binned })
        }
    }

    /** A message that came after the action would have brought this chat back from the archive, see `Indexer.wake`. */
    private suspend fun stayAwake(id: String, newest: Long) {
        val state = user.state(id) ?: return
        val archivedAt = state.archivedAt ?: return
        val last = messages.newestIncoming(id)?.row?.takeIf { it > newest } ?: return
        if (!state.muted && messages.flags(listOf(last)).any { it.at > archivedAt }) user.put(state.copy(archivedAt = null))
    }

    private suspend fun readAgain(flags: List<FlagRow>) { for ((read, rows) in flags.groupBy { it.read }) rows.map { it.row }.chunked(500).forEach { messages.setRead(it, read) } }

    private suspend fun <T> back(was: Map<String, T>, done: Map<String, T>, now: Map<String, T>, put: suspend (T) -> Unit, remove: suspend (String) -> Unit) {
        for (id in was.keys + done.keys) {
            val old = was[id]
            if (old == done[id] || now[id] != done[id]) continue
            if (old == null) remove(id) else put(old)
        }
    }

    /** Android's store first: if the process stops in between, the next comparison brings the index in line. */
    suspend fun setRead(rows: List<FlagRow>, read: Boolean): Boolean {
        val changed = rows.filter { it.read != read }
        if (changed.isEmpty()) return true
        return reads.withLock { store(changed, read) }
    }

    /** One after the other: two at once could reach Android and the index in another order. Never taken inside a change. */
    private val reads = Mutex()

    private suspend fun store(changed: List<FlagRow>, read: Boolean): Boolean {
        val done = writeRead(changed, read)
        if (done.isEmpty()) return false
        indexer.change { indexer.setRead(done.map { it.row }, read) }
        return true
    }

    /** Gives the rows that Android has like this now. When some are missing, a comparison finds out why. */
    private suspend fun writeRead(rows: List<FlagRow>, read: Boolean): List<FlagRow> = withContext(Dispatchers.IO) {
        rows.forEach { syncer.ownChange(it.source, it.providerId) }
        val refs = rows.associateBy(::storeRef)
        store.setRead(refs.keys.toList(), read).map(refs::getValue).also { if (it.size < rows.size) syncer.poke() }
    }

    /** Summaries of every conversation of [chats] and of the touched messages. [moved] = messages can have another category than before. Call inside `change`. */
    suspend fun refresh(chats: Set<String>, flags: List<FlagRow> = emptyList(), moved: Boolean = true) {
        val ids = HashSet<String>()
        chats.chunked(500).forEach { ids += indexer.db.conversations().idsOf(it); ids += messages.conversationsOf(it) }
        flags.map { it.row }.chunked(500).forEach { ids += messages.conversationsOfRows(it) }
        if (moved) indexer.summarise(ids) else indexer.recount(ids)
    }

    /**
     * Gone for good: Android's store first, then the index. Everything happens in one change and looks at the marks again,
     * so a message that came out of the bin in the meantime, or that an undo still brings back, stays. What Android still
     * has goes on waiting in the bin, for one more day.
     *
     * Android can have another message under the same id now. So each one is read again right before, and only what is the
     * same in everything we know goes. Any doubt: it is not erased, it leaves the bin, and is read like a new one.
     *
     * [due] = only what the bin time has ended for; it first brings the ends in line with the settings.
     * Returns how many are gone; null when Android did not allow it.
     */
    suspend fun erase(rows: List<FlagRow>, due: (suspend () -> Unit)? = null): Int? {
        var others = emptyList<MessageRow>()
        var kept = emptyList<Ref>()
        val erased = indexer.change {
            due?.invoke()
            val held = undo.held()
            val wasBinned = rows.mapNotNullTo(HashSet()) { row -> row.row.takeIf { row.binned } }
            val asked = rows.map { it.row }.chunked(500).flatMap { messages.byRows(it) }.filter { it.source != Source.OUTBOX && it.row !in held && (it.binned || it.row !in wasBinned) && (due == null || it.binned && it.purgeAt.let { end -> end != null && end <= clock.now() }) }
            if (asked.isEmpty()) return@change 0
            if (!store.access.isDefaultApp()) return@change null
            val there = withContext(Dispatchers.IO) { look(asked) } ?: return@change null
            val same = there[Found.SAME].orEmpty()
            same.forEach { syncer.ownChange(it.source, it.providerId) }
            val (deleted, left) = withContext(Dispatchers.IO) {
                val deleted = store.delete(same.map { StoreRef(it.source, it.providerId, it.at) })
                deleted to if (deleted == null || deleted >= same.size) emptySet<Long>() else look(same)?.filterKeys { it != Found.GONE }?.values?.flatten()?.mapTo(HashSet()) { it.row }
            }
            if (deleted == null || left == null) return@change null
            val (stay, away) = same.partition { it.row in left }
            stay.map { it.row }.chunked(500).forEach { messages.setPurgeAt(it, clock.now() + DAY) }
            indexer.remove(away.map { it.row }, forGood = deleted >= same.size)
            // Android can also hide a message (see Losses). One that we do not see may return, and then into the bin.
            val gone = there[Found.GONE].orEmpty()
            indexer.remove(gone.map { it.row })
            val closed = there[Found.UNREADABLE].orEmpty().map { it.row }
            closed.chunked(500).forEach { messages.unbin(it) }
            kept = there[Found.UNREADABLE].orEmpty().map { Ref(it.source, it.providerId) }
            indexer.recount(closed.chunked(500).flatMapTo(HashSet()) { messages.conversationsOfRows(it) })
            others = there[Found.OTHER].orEmpty()
            indexer.remove(others.map { it.row }, forGood = true)
            away.size + gone.size
        }
        // A process that ends before this finds them at the next comparison.
        others.groupBy({ it.source }, { it.providerId }).forEach { (source, ids) -> syncer.syncIds(source, ids) }
        tellRestored(kept)
        return erased
    }

    private enum class Found { SAME, OTHER, GONE, UNREADABLE }

    /** What Android has now under the ids of these rows. Null when it does not say. */
    private fun look(rows: List<MessageRow>): Map<Found, List<MessageRow>>? = try {
        val closed = HashSet<Pair<Int, Long>>()
        val now = rows.groupBy({ it.source }, { it.providerId }).flatMap { (source, ids) -> store.read(source, ids) { closed += source to it } }.associateBy { it.source to it.id }
        rows.groupBy { row ->
            val key = row.source to row.providerId
            val raw = now[key]
            when { raw != null -> if (isSame(row, raw)) Found.SAME else Found.OTHER; key in closed -> Found.UNREADABLE; else -> Found.GONE }
        }
    } catch (_: StoreUnavailable) { null }

    /** A SIM or a sender that Android does not name says nothing against it. */
    private fun isSame(row: MessageRow, raw: RawMessage): Boolean =
        raw.at == row.at && raw.sentAt == row.sentAt && raw.outgoing == row.outgoing && raw.body == row.body && raw.subject.orEmpty() == row.subject.orEmpty() &&
            (raw.sim == row.sim || raw.sim == SimKey.UNKNOWN || row.sim == SimKey.UNKNOWN) &&
            (if (raw.address.isBlank()) raw.threadId == row.threadId else raw.address == row.address) &&
            // One that was never in the bin has no seal: the user deletes it from the chat, where these files are shown.
            (row.source != Source.MMS || if (row.binned) row.seal == store.seal(raw.parts) else row.parts == partsText(raw.parts))

    /** The user said "delete for good", so an undo that nobody pressed yet is over. */
    suspend fun eraseNow(rows: List<FlagRow>) { undo.withdraw(rows.mapTo(HashSet()) { it.row }); erase(rows) }

    suspend fun rowsOf(refs: List<Ref>): List<Long> = refs.groupBy { it.source }.flatMap { (source, own) ->
        own.map { it.id }.chunked(500).flatMap { if (source == Source.OUTBOX) messages.rowsOfOutbox(it) else messages.light(source, it).map { row -> row.row } }
    }

    private fun storeRef(row: FlagRow) = StoreRef(row.source, row.providerId, row.at)

    private companion object { const val DAY = 86_400_000L }
}
