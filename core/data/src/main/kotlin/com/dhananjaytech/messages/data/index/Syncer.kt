package com.dhananjaytech.messages.data.index

import android.content.Context
import android.database.ContentObserver
import android.database.SQLException
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.provider.ContactsContract
import android.util.Log
import com.dhananjaytech.messages.data.db.Gap
import com.dhananjaytech.messages.data.db.LightRow
import com.dhananjaytech.messages.data.db.MessageRow
import com.dhananjaytech.messages.data.db.MetaRow
import com.dhananjaytech.messages.data.db.Numbers
import com.dhananjaytech.messages.data.db.Source
import com.dhananjaytech.messages.data.db.UnreadableRow
import com.dhananjaytech.messages.data.provider.Head
import com.dhananjaytech.messages.data.provider.RawMessage
import com.dhananjaytech.messages.data.partsText
import com.dhananjaytech.messages.data.provider.StoreUnavailable
import com.dhananjaytech.messages.data.provider.TelephonyStore
import com.dhananjaytech.messages.model.IndexPhase
import com.dhananjaytech.messages.model.IndexState
import com.dhananjaytech.messages.data.search.SearchText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Keeps the index equal to Android's store.
 *
 * There is one method for everything: compare the list of ids, times and marks of both sides, and repair the difference.
 * On an empty index the difference is "everything", so that is also the first import. It needs no saved position:
 * after the process dies, the next comparison finds what is still missing.
 */
class Syncer(
    private val context: Context, private val indexer: Indexer, private val store: TelephonyStore, private val scope: CoroutineScope, private val uptime: () -> Uptime,
    /** Runs before anything is read, each time. */
    private val ready: suspend () -> Unit,
) {
    private val messages = indexer.db.messages()
    private val user = indexer.db.user()
    private val one = Mutex()
    private val phase = MutableStateFlow(IndexState(IndexPhase.IDLE))
    val state: StateFlow<IndexState> = phase

    /** Messages this app changed while a comparison was running. Its picture of them is old, so it must leave them alone. */
    private val changedByUs = ConcurrentHashMap.newKeySet<Long>()
    private val losses = Losses { uptime().ms }
    /** Rows that Android does not show, and that stay until this is sure. */
    private val held = ConcurrentHashMap.newKeySet<Long>()
    private val signals = Channel<Unit>(Channel.CONFLATED)
    private val waiting = ConcurrentHashMap.newKeySet<Pair<Int, Long>>()
    private val compareSignals = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var compareAt = Long.MAX_VALUE

    /** The numbers of the two sides are not enough: a change may have been missed. The next look compares everything. */
    @Volatile private var unsure = false

    /** Some messages that Android has are not here yet, and a comparison brings them, or one that did not end was to. */
    @Volatile private var partial = false

    /** A full disk must end no loop and no worker, also when the database cannot even be opened: what is not written stays to be done. False = it did not work. */
    internal suspend fun safely(work: suspend () -> Boolean): Boolean = try { work() } catch (e: SQLException) {
        Log.w("MessagesIndex", "not written: ${e.javaClass.simpleName}")
        unsure = true
        false
    }

    fun ownChange(source: Int, providerId: Long) { changedByUs += key(source, providerId); explainedAt = millis() }

    // ---- Listening

    private var started = false
    private val watched = HashSet<Uri>()
    private val handler by lazy { Handler(HandlerThread("sms-observer").apply { start() }.looper) }
    private val sms by lazy {
        object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                uri?.let(::parse)?.let(waiting::add)
                signals.trySend(Unit)
            }
        }
    }
    private val people by lazy {
        object : ContentObserver(handler) {
            private var job: Job? = null
            override fun onChange(selfChange: Boolean) { job?.cancel(); job = scope.launch { delay(1_000); refreshContacts() } }
        }
    }

    /** Without the permission some phones refuse an observer. That must not stop the app: [accessChanged] tries again. */
    @Synchronized private fun watch() {
        fun watch(uri: Uri, observer: ContentObserver) {
            if (uri !in watched && runCatching { context.contentResolver.registerContentObserver(uri, true, observer) }.isSuccess) watched += uri
        }
        for (uri in listOf(TelephonyStore.MMS_SMS, TelephonyStore.SMS, TelephonyStore.MMS)) watch(uri, sms)
        watch(ContactsContract.Contacts.CONTENT_URI, people)
    }

    /** The role or a permission came or went. */
    fun accessChanged() { if (synchronized(this) { started }) watch(); unsure = true; poke() }

    fun start() {
        watch()
        synchronized(this) { if (started) return; started = true }
        // Named messages go in at once, also while the first import is still running.
        scope.launch {
            for (signal in signals) {
                delay(120)
                val now = waiting.toList().also { waiting.removeAll(it.toSet()) }
                safely { now.groupBy({ it.first }, { it.second }).forEach { (source, ids) -> syncIds(source, ids) }; true }
                // Android tells one change three times and names the message only once; our own changes come back too.
                val explained = now.isNotEmpty() || (!asked && millis() - explainedAt < ECHO)
                if (now.isNotEmpty()) explainedAt = millis()
                asked = false
                compareAt = minOf(compareAt, millis() + if (explained && !unsure) LATER else SOON)
                compareSignals.trySend(Unit)
            }
        }
        scope.launch {
            safely { refreshContacts(onlyIfChanged = true); phase.value = phase.value.copy(complete = user.meta(IMPORTED) != null); true }
            sync(onlyIfChanged = true)
            for (signal in compareSignals) {
                while (millis() < compareAt) delay(250)
                compareAt = Long.MAX_VALUE
                sync(onlyIfChanged = true)
            }
        }
    }

    private fun parse(uri: Uri): Pair<Int, Long>? {
        val id = uri.lastPathSegment?.toLongOrNull() ?: return null
        return when (uri.authority) { "sms" -> Source.SMS to id; "mms" -> if (uri.pathSegments.size <= 2) Source.MMS to id else null; else -> null }
    }

    private fun millis() = System.nanoTime() / 1_000_000
    /** When a signal without a name was last explained: by one with a name, or by a change of our own. */
    @Volatile private var explainedAt = Long.MIN_VALUE / 2
    @Volatile private var asked = false

    /** Asks for a comparison soon. */
    fun poke() { asked = true; signals.trySend(Unit) }

    suspend fun refreshContacts(onlyIfChanged: Boolean = false) {
        var chats = emptySet<String>()
        safely {
            val found = withContext(Dispatchers.IO) { indexer.contacts.load(onlyIfChanged) } ?: return@safely true
            // In one change, or a process that ends in between would never read these messages again.
            chats = indexer.change { indexer.contacts.store(found).also { chats -> chats.chunked(500).forEach { messages.markStale(it) } } }
            true
        }
        if (chats.isNotEmpty()) readMarked().join()
    }

    /** A comparison that runs now may be past the marked messages, so this waits for its end. It does not end with the caller: the next signal cancels that one. */
    private fun readMarked() = scope.launch { lookAgain(one.withLock { safely { readStale(IndexPhase.IDLE); true } }) }

    // ---- Comparing

    /** A few messages by id, at once: also during a long first import. [said] = what the model read, for one new message. */
    suspend fun syncIds(source: Int, ids: List<Long>, said: Said? = null, arrival: Boolean = false): List<MessageRow> = withContext(Dispatchers.IO) {
        ready()
        try {
            val ours = ids.chunked(500).flatMap { messages.light(source, it) }
            val difference = settle(compare(source, ours, store.heads(source, ids), refresh = !arrival || source == Source.MMS))
            // Many at once, or in doubt: the full comparison decides.
            val stay = if (held.isNotEmpty() || difference.missing.size > Losses.FEW) difference.missing.mapTo(HashSet()) { it.row } else emptySet()
            repair(difference, park = false, stay)
            val filled = fill(difference)
            if (difference.threads.isNotEmpty()) readMarked()
            val added = analyse(read(source, difference.new), said = said, history = !arrival)
            filled + indexer.change { indexer.add(added, absent = held).also { indexer.logSpam(it) } }
        } catch (_: StoreUnavailable) { unsure = true; emptyList() }
    }

    init { indexer.wholeChats = ::readWhole; indexer.readMarked = { readMarked() } }

    private suspend fun allHere() = !partial && (phase.value.complete || user.meta(IMPORTED) != null)

    /**
     * While old messages are still being read, a chat on the screen has only its newest ones. Who deletes it means all of
     * them, so the rest of just these chats is read first. It costs nothing when everything is here. False = nobody can
     * say that this was all: Android did not answer, or it did not tell all threads of these people.
     */
    private suspend fun readWhole(conversations: Collection<String>): Boolean = withContext(Dispatchers.IO) {
        if (allHere()) return@withContext true
        try {
            val threads = conversations.map(Senders::chatOf).distinct().chunked(500).flatMap { user.threadsOf(it) }
            for (source in SOURCES) {
                val heads = store.heads(source, threads = threads)
                val there = heads.map { it.id }.chunked(500).flatMapTo(HashSet()) { messages.there(source, it) }
                for (part in heads.filter { it.id !in there }.chunked(LARGEST)) {
                    val read = indexer.analyse(read(source, part))
                    indexer.change { indexer.add(read, absent = held) }
                }
            }
        } catch (_: StoreUnavailable) { }
        allHere()
    }

    /**
     * Full comparison. Returns false when Android's store, or a part of it, cannot be read; what we have of it then
     * stays as it is. [again] = try the messages that could not be read once more. [onlyIfChanged] = first ask only for
     * numbers, and stop when they say that both sides are equal; once a day everything is compared.
     */
    suspend fun sync(again: Boolean = false, onlyIfChanged: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        oneLook {
            if (onlyIfChanged && !unsure && sameNumbers()) afterStart()
            else attempt { if (again) user.clearUnreadable(); changedByUs.clear(); compareAll() }.also { if (!it) unsure = true }
        }
    }

    /** One look at Android's store, with everything that is read before and after it, and the time of the next one. */
    private suspend fun oneLook(work: suspend () -> Boolean): Boolean {
        val worked = safely { ready(); one.withLock { work() } }
        if (!worked && store.access.canRead()) phase.value = phase.value.copy(failed = true)
        lookAgain(worked && !unsure)
        return worked
    }

    /** The last time everything was compared, and by how much the numbers of the two sides differed after it (a message that cannot be read). */
    private data class Compared(val boot: Int, val ms: Long, val gap: List<Gap>, val pictures: Map<Long, Picture>) {
        fun text() = (listOf("$boot $ms") + gap.map { (listOf(it.total, it.newest) + it.unread).joinToString(" ") }).joinToString("|") +
            pictures.entries.joinToString("") { (id, p) -> "#$id ${p.thread} ${p.members} ${p.next} ${p.tries}" }
        companion object {
            fun of(text: String): Compared? {
                val lines = text.split('#')
                val pictures = lines.drop(1).associate { line ->
                    val values = line.split(' ').mapNotNull(String::toLongOrNull)
                    if (values.size != 5) return null
                    val (id, thread, members, next, tries) = values
                    id to Picture(thread, members.toInt(), next, tries.toInt())
                }
                val parts = lines.first().split('|').map { part -> part.split(' ').mapNotNull { it.toLongOrNull() } }
                if (parts.size != 1 + SOURCES.size || parts.any { it.size < 2 }) return null
                return Compared(parts[0][0].toInt(), parts[0][1], parts.drop(1).map { Gap(it[0].toInt(), it[1], it.drop(2).toSet()) }, pictures)
            }
        }
    }
    private var compared: Compared? = null
    /** False until this process has looked at Android's store for the first time. */
    private var looked = false

    /** By how much Android's numbers differ from ours. */
    private suspend fun gapTo(theirs: List<Numbers>): List<Gap> {
        val ours = SOURCES.map { messages.numbers(it) }
        counts.value = theirs.sumOf { it.total } to ours.sumOf { it.total }
        return theirs.zip(ours) { a, b -> a - b }
    }

    private val counts = MutableStateFlow<Pair<Int, Int>?>(null)
    /** How many messages Android has, and how many of them are here. Null = not counted yet. */
    val counted: StateFlow<Pair<Int, Int>?> = counts

    /** True when count, highest id and the unread messages differ no more than after the last full comparison. */
    private suspend fun sameNumbers(): Boolean {
        // Also from the process before: each SMS can start a new one, and to compare everything then only makes the phone warm.
        val last = compared ?: user.meta(COMPARED)?.let(Compared::of) ?: return false
        val now = uptime()
        if (now.boot != last.boot || now.ms - last.ms !in 0..DAY || losses.nextIn() != null || !store.access.canRead()) return false
        val theirs = try { SOURCES.map { store.numbers(it) } } catch (_: StoreUnavailable) { return false }
        if (gapTo(theirs) != last.gap) return false
        if (compared == null) for ((id, picture) in last.pictures) pictures.putIfAbsent(id, picture)
        compared = last
        if (pictures.isNotEmpty()) retryPictures(last, theirs)
        return true
    }

    /** What the numbers do not tell when nobody was listening for a while: a text was delivered or failed, a picture message was downloaded, or the engine is new. */
    private suspend fun afterStart(): Boolean {
        if (looked) return true
        looked = attempt {
            for ((source, all) in messages.mayHaveChanged(indexer.clock.now() - SENT).groupBy({ it.source }, { it.providerId })) for (ids in all.chunked(500)) {
                val difference = settle(compare(source, messages.light(source, ids), store.heads(source, ids)))
                repair(difference.onlyMarks(), park = false, emptySet())
                fill(difference)
            }
            indexer.catchUp()
            readStale(IndexPhase.UPDATING)
            true
        }
        return looked
    }

    private suspend fun attempt(compare: suspend () -> Boolean): Boolean = try {
        val whole = safely { try { compare() } catch (_: StoreUnavailable) { false } }
        // Without the role there is nothing to read, and Health already says so.
        if (store.access.canRead()) phase.value = phase.value.copy(complete = user.meta(IMPORTED) != null, failed = !whole || user.unreadable().isNotEmpty())
        whole
    } finally { show(IndexPhase.IDLE) }

    private fun show(kind: IndexPhase, done: Int = 0, total: Int = 0) { phase.value = phase.value.copy(phase = kind, done = done, total = total) }

    private var look: Job? = null
    /** How often in a row it did not work. */
    private var failed = 0
    /** Between two tries when Android does not answer or the disk is full; each time twice as long. */
    internal var pause = 30_000L

    /** After a comparison that did not work, the next look is some time later. Without the right to read there is none: [accessChanged] goes on. */
    @Synchronized private fun lookAgain(worked: Boolean) {
        failed = if (worked) 0 else failed + 1
        val next = pictures.values.minOfOrNull { it.next }?.takeIf { it != Long.MAX_VALUE }
        val wait = listOfNotNull(losses.nextIn(), next?.let { it - uptime().ms }).minOrNull() ?: if (worked) return else 0
        if (!started || look?.isActive == true || !store.access.canRead()) return
        look = scope.launch { delay(if (worked) wait else maxOf(wait, minOf(pause shl minOf(failed - 1, 10), HOUR))); compareAt = 0; compareSignals.trySend(Unit) }
    }

    suspend fun rebuild() = withContext(Dispatchers.IO) {
        if (!store.access.canRead()) return@withContext
        oneLook {
            attempt {
                show(IndexPhase.REBUILDING, 0, messages.total())
                compared = null
                partial = true
                indexer.change {
                    indexer.keepLoud()
                    user.removeMeta(COMPARED)
                    user.clearUnreadable()
                    messages.clearText()
                    messages.clearRebuildable()
                    indexer.writeTextOfOutbox()
                    indexer.db.conversations().clear()
                    indexer.db.money().clearFacts()
                    messages.markAllStale()
                    indexer.summarise(messages.allConversations())
                }
                indexer.senders.forget()
                changedByUs.clear()
                // If this stops, the marks are safe in the rows we kept, and the next comparison fills in the rest.
                compareAll(IndexPhase.REBUILDING)
            }
        }
    }

    /** SMS and MMS are read apart, so that one cannot stop the other. False when one of them did not answer. */
    private suspend fun compareAll(forced: IndexPhase? = null): Boolean {
        val times = indexer.times.also { it.clear() }
        val from = System.nanoTime()
        unsure = false
        indexer.catchUp()
        // Our lists first, then Android's: a message stored in between is then "new" and not "gone".
        val here = SOURCES.map { it to messages.light(it) }
        val answers = here.mapNotNull { (source, ours) -> try { Answer(source, ours, store.heads(source)) } catch (_: StoreUnavailable) { null } }
        if (answers.isEmpty()) throw StoreUnavailable()
        val whole = answers.size == SOURCES.size
        answers.firstOrNull { it.source == Source.MMS }?.let { answer ->
            if (pictures.isNotEmpty()) pictures.keys.retainAll(answer.theirs.mapTo(HashSet()) { it.id })
        }
        val firstTime = user.meta(IMPORTED) == null
        // Nothing here was read by an older engine.
        if (here.all { (_, ours) -> ours.isEmpty() } && !upToDate()) user.put(MetaRow(READ_BY, version))
        val differences = answers.map { settle(compare(it.source, it.ours, it.theirs)) }
        val absent = losses.hold(differences.zip(answers) { d, a -> Losses.Missing(d.missing.mapTo(HashSet()) { it.row }, a.ours.size) }, whole)
        held.clear()
        held += absent
        val unread = stillUnreadable(answers)
        val new = differences.flatMap { d -> d.new.filter { unread[d.source to it.id] != it.at }.map { d.source to it } }.sortedByDescending { it.second.at }
        val kind = forced ?: if (firstTime) IndexPhase.FIRST_READ else IndexPhase.UPDATING
        phase.value = phase.value.copy(complete = !firstTime)
        if (new.isNotEmpty() && (new.size > QUIET || firstTime || forced != null)) show(kind, 0, new.size)
        val many = firstTime || new.size > QUIET
        if (new.isNotEmpty()) partial = true
        if (many) indexer.loadThreads()
        for (d in differences) { repair(d, park = new.isNotEmpty(), absent); fill(d) }

        addAll(new, kind, log = !firstTime && forced == null, arrived = !many)
        indexer.change {
            // Not found again under any id: it is really gone.
            indexer.remove(messages.parked().map { it.row })
            if (firstTime && answers.any { it.source == Source.SMS }) user.put(MetaRow(IMPORTED, "1"))
        }
        // When the other source does not answer for long, its part stays open only once.
        if (whole || !firstTime) partial = false
        readStale(forced ?: IndexPhase.UPDATING)
        looked = true
        // The rest of a chat that was deleted or read before all of it was here. Until that is done, each process compares everything.
        val rest = user.meta(Unfinished.KEY) != null
        if (rest && whole && !unsure) scope.launch { safely { indexer.finishChats(); true } }
        // Against the lists of the beginning. What came or went since then is a difference, and the next look finds it.
        // Not when a message was in the list and then nowhere: it may come back, and would look like the gap of today.
        compared = if (whole && !unsure) uptime().let { now -> Compared(now.boot, now.ms, gapTo(answers.map { it.numbers() }), pictures.toMap()) } else null
        // Not while Android hides messages: the next process must look for them again.
        compared?.takeIf { !rest && losses.nextIn() == null }?.let { user.put(MetaRow(COMPARED, it.text())) } ?: user.removeMeta(COMPARED)
        if (new.size > QUIET) Log.i("MessagesIndex", "${new.size} messages in ${(System.nanoTime() - from) / 1_000_000} ms: $times")
        return whole
    }

    /**
     * Three things at the same time: this reads Android's store, all cores read the messages, and one writes them into the
     * index. The newest come first and alone, so the first chats are on the screen at once. When Android stops answering,
     * what was read before is still written. [arrived] = see [Indexer.analyse].
     */
    private suspend fun addAll(new: List<Pair<Int, Head>>, kind: IndexPhase, log: Boolean, arrived: Boolean) {
        if (new.isEmpty()) return
        val times = indexer.times
        var done = 0
        var stopped: StoreUnavailable? = null
        suspend fun raw(part: List<Pair<Int, Head>>) = times.of("Android's store") { part.groupBy({ it.first }, { it.second }).flatMap { (source, heads) -> read(source, heads) }.sortedByDescending { it.at } }
        suspend fun write(list: List<Ready>, heads: Int) {
            done += heads
            // What is older makes no reminder, so there is nothing to wait for.
            val more = done < new.size && list.isNotEmpty() && list.last().raw.at >= indexer.oldestReminder()
            times.of("whole change") { indexer.change { indexer.add(list, more, held).also { if (log) indexer.logSpam(it) } } }
            if (phase.value.total > 0) show(kind, done, new.size)
        }
        val first = new.subList(0, minOf(new.size, FIRST_BATCH))
        write(times.of("engine") { analyse(raw(first), arrived = arrived, history = true) }, first.size)
        try {
            coroutineScope {
                val read = Channel<Pair<Int, Deferred<List<Ready>>>>(AHEAD)
                launch {
                    try {
                        for (part in new.subList(first.size, new.size).chunked(BATCH)) {
                            val raw = raw(part)
                            read.send(part.size to async { times.of("engine") { analyse(raw, arrived = arrived, history = true) } })
                        }
                    } catch (e: StoreUnavailable) { stopped = e }
                    read.close()
                }
                val list = ArrayList<Ready>()
                var heads = 0
                var size = BATCH
                for ((count, part) in read) {
                    list += part.await()
                    heads += count
                    if (heads < size) continue
                    write(list.toList(), heads)
                    list.clear(); heads = 0
                    // Small until the first screens are full (100 chats are about 500 messages). Then larger: the lists are read again after each one, so there are few of them.
                    if (done >= 2 * BATCH) size = minOf(size * 5 / 2, LARGEST)
                }
                if (heads > 0) write(list, heads)
            }
        } finally { indexer.settle() }
        stopped?.let { throw it }
    }

    private class Answer(val source: Int, val ours: List<LightRow>, val theirs: List<Head>) {
        /** As [TelephonyStore.numbers] counts them. */
        fun numbers() = Numbers(theirs.size, theirs.maxOfOrNull { it.id } ?: 0, theirs.filter { !it.read && !it.outgoing }.joinToString(",") { "${it.id}" })
    }

    /** The messages that could not be read before, by place, with their time. What Android no longer has is forgotten. */
    private suspend fun stillUnreadable(answers: List<Answer>): Map<Pair<Int, Long>, Long> {
        val rows = user.unreadable()
        if (rows.isEmpty()) return emptyMap()
        val there = answers.associate { a -> a.source to a.theirs.associate { it.id to it.at } }
        val (stay, gone) = rows.partition { row -> there[row.source]?.let { it[row.providerId] == row.at } ?: true }
        gone.forEach { user.removeUnreadable(it.source, it.providerId) }
        return stay.associate { (it.source to it.providerId) to it.at }
    }

    private suspend fun read(source: Int, heads: List<Head>): List<RawMessage> {
        val failed = HashSet<Long>()
        val read = store.read(source, heads.map { it.id }) { failed += it }
        // In Android's list a moment ago, and now without a word: it may come back just as quietly.
        if (read.size + failed.size < heads.size) unsure = true
        for (head in heads) if (head.id in failed) user.put(UnreadableRow(source, head.id, head.at, store.senderOf(source, head.id)))
        return read
    }

    /** A chat that does not name the sender can be incomplete, or wrong for good. */
    private data class Picture(val thread: Long, val members: Int, val next: Long, val tries: Int)
    private val pictures = ConcurrentHashMap<Long, Picture>()

    private suspend fun analyse(raw: List<RawMessage>, said: Said? = null, arrived: Boolean = true, history: Boolean = false) =
        indexer.analyse(raw, said = said, arrived = arrived, history = history) { message, members ->
            val now = uptime().ms
            pictures.compute(message.id) { _, old ->
                val same = old?.thread == message.threadId && old.members == members.hashCode()
                if (same && old!!.next > now) old else {
                    val tries = if (same) old!!.tries + 1 else 1
                    val next = when (tries) { 1 -> now + pause; 2 -> now + 10 * pause; else -> Long.MAX_VALUE }
                    Picture(message.threadId, members.hashCode(), next, tries)
                }
            }
        }.also { ready -> for (one in ready) if (one.raw.source == Source.MMS) pictures.remove(one.raw.id) }

    private suspend fun retryPictures(last: Compared, theirs: List<Numbers>) {
        val now = uptime().ms
        val members = try { store.threads() } catch (_: StoreUnavailable) { null }
        val ids = pictures.filterValues { it.next <= now || members != null && members[it.thread].hashCode() != it.members }.keys.toList()
        if (ids.isEmpty()) return
        val before = ids.associateWith { pictures[it] }
        syncIds(Source.MMS, ids)
        // A missing or unreadable row must not leave an overdue timer running.
        for ((id, old) in before) if (old != null && old.next <= now) pictures.remove(id, old)
        compared = last.copy(gap = gapTo(theirs), pictures = pictures.toMap())
        user.put(MetaRow(COMPARED, compared!!.text()))
    }

    private val version get() = "${indexer.engineVersion}.${SearchText.VERSION}"
    private suspend fun upToDate() = (user.meta(READ_BY) == version).also { if (it) indexer.readBy = indexer.engineVersion }

    /** Messages that must be read again, and all messages after an update of the engine. The newest come first. */
    private suspend fun readStale(kind: IndexPhase) {
        val marked = messages.marked()
        val updated = !upToDate()
        val place = if (!updated) null else user.meta(READ_UNTIL)?.split(' ')?.takeIf { it.size == 3 && it[0] == version }?.let { it[1].toLong() to it[2].toLong() } ?: (Long.MAX_VALUE to Long.MAX_VALUE)
        val zones = if (updated || marked.isNotEmpty()) indexer.reminders.zones() else emptyMap()
        val total = marked.size + if (place == null) 0 else messages.countUntil(place.first)
        var done = 0
        fun progress(more: Int) { done += more; if (total > QUIET && kind != IndexPhase.IDLE) show(kind, minOf(done, total), total) }
        for (part in marked.chunked(BATCH)) {
            val read = indexer.analyseRows(messages.byRows(part), zones = zones)
            indexer.change { indexer.replace(read, all = true, zones = zones); indexer.settleFacts() }
            progress(part.size)
        }
        val before = if (place == null) null else user.meta(READ_BY)
        // What an older engine found about accounts can be wrong: this one finds everything again. Not when it goes on after a stop.
        if (place != null && place.first == Long.MAX_VALUE && before?.substringBefore('.') != indexer.engineVersion.toString()) indexer.change { indexer.db.money().clearFacts(); indexer.money.forget() }
        if (place != null) if (before?.substringBefore('.') == indexer.engineVersion.toString()) writeWords(place, ::progress) else readAgain(place, zones, before?.substringAfter('.') != SearchText.VERSION.toString(), ::progress)
        if (marked.isNotEmpty() || place != null) indexer.change {
            if (place != null) { indexer.settleAllFacts(); user.put(MetaRow(READ_BY, version)); user.removeMeta(READ_UNTIL) }
            indexer.dropWrongWallets()
            indexer.placeSlashes()
            // Somebody is no contact any more, or the rules say another kind: the model may be needed now.
            indexer.askModelAgain()
        }
        if (place != null) indexer.readBy = indexer.engineVersion
    }

    /** Reads on after [place]. Where it is stands in the same change as what it wrote, so a stopped process goes on there. */
    private suspend fun readAgain(place: Pair<Long, Long>, zones: Map<Long, String>, words: Boolean, progress: (Int) -> Unit) {
        var (at, row) = place
        if (words) indexer.change { indexer.writeTextOfOutbox() }
        while (true) {
            // Account facts were cleared even for arrivals and marked rows read by this engine.
            val rows = messages.older(at, row, AGAIN_BATCH)
            if (rows.isEmpty()) return
            val read = indexer.analyseRows(rows, quietly = true, zones = zones)
            at = rows.last().at; row = rows.last().row
            indexer.change {
                indexer.replace(read, words = words, zones = zones)
                indexer.money.settle(replay = true)
                user.put(MetaRow(READ_UNTIL, "$version $at $row"))
            }
            progress(rows.size)
        }
    }

    /** The engine is the same, and only the search words are made in a new way. */
    private suspend fun writeWords(place: Pair<Long, Long>, progress: (Int) -> Unit) {
        var (at, row) = place
        indexer.change { indexer.writeTextOfOutbox() }
        do {
            val rows = indexer.change {
                messages.older(at, row, AGAIN_BATCH).also { rows ->
                    indexer.writeText(rows)
                    rows.lastOrNull()?.let { at = it.at; row = it.row; user.put(MetaRow(READ_UNTIL, "$version $at $row")) }
                }
            }
            progress(rows.size)
        } while (rows.isNotEmpty())
    }

    private class Difference(
        val source: Int, val new: List<Head>,
        /** Their id now belongs to another message. */
        val gone: List<LightRow>,
        /** Not in Android's answer. */
        val missing: List<LightRow>,
        val read: List<Pair<LightRow, Boolean>>, val state: List<Pair<LightRow, String>>,
        /** Sent messages with another time: the same message (Android wrote the real send time) or a new one under an old id. */
        val unsure: List<Pair<LightRow, Head>> = emptyList(), val times: List<Pair<LightRow, Head>> = emptyList(),
        /** Picture messages whose content is here now, and announcements that changed. */
        val filled: List<Head> = emptyList(), val waiting: List<Pair<LightRow, String?>> = emptyList(),
        /** Android put them into another thread, so they may belong to other people. */
        val threads: List<Pair<LightRow, Long>> = emptyList(),
    ) {
        /** Without what came or went. */
        fun onlyMarks() = Difference(source, emptyList(), emptyList(), emptyList(), read, state, times = times)
    }

    private fun compare(source: Int, ours: List<LightRow>, theirs: List<Head>, refresh: Boolean = false): Difference {
        val mine = HashMap<Long, LightRow>(ours.size * 2)
        ours.forEach { mine[it.providerId] = it }
        val new = ArrayList<Head>()
        val gone = ArrayList<LightRow>()
        val read = ArrayList<Pair<LightRow, Boolean>>()
        val state = ArrayList<Pair<LightRow, String>>()
        val unsure = ArrayList<Pair<LightRow, Head>>()
        val filled = ArrayList<Head>()
        val waiting = ArrayList<Pair<LightRow, String?>>()
        val threads = ArrayList<Pair<LightRow, Long>>()
        for (head in theirs) {
            val row = mine.remove(head.id)
            if (row == null) { new += head; continue }
            val arrived = row.waiting != null && head.waiting == null && row.at == head.at && !row.outgoing && !head.outgoing
            // Same id but another time or side: Android gave the id of a deleted message to a new one.
            if (!arrived && (row.at != head.at || row.sentAt != head.sentAt || row.outgoing != head.outgoing)) {
                if (row.outgoing && head.outgoing) unsure += row to head else { gone += row; new += head }
                continue
            }
            val reread = arrived || row.sim != head.sim || refresh || source == Source.MMS && row.threadId != head.threadId
            if (reread) filled += head else if (row.waiting != head.waiting) waiting += row to head.waiting
            if (!reread && row.threadId != head.threadId) threads += row to head.threadId
            if (!head.outgoing && row.read != head.read) read += row to head.read
            if (row.state != head.state.name) state += row to head.state.name
        }
        // Without a real id they were set aside by a run that did not end.
        val (missing, aside) = mine.values.partition { it.providerId > 0 }
        gone += aside
        return Difference(source, new, gone, missing, read, state, unsure, filled = filled, waiting = waiting, threads = threads)
    }

    private suspend fun settle(d: Difference): Difference {
        if (d.unsure.isEmpty()) return d
        val texts = store.read(d.source, d.unsure.map { it.second.id }).associateBy { it.id }
        val (same, other) = d.unsure.partition { (row, head) ->
            val old = messages.byRow(row.row)
            val now = texts[head.id]
            // "OK" to one person and "OK" to another are two messages, and so are two from different SIMs. A mark, above all the end of the bin, must not go to the wrong one.
            old?.body == now?.body && old?.sim == now?.sim && row.threadId == head.threadId && (old == null || now == null || now.address.isBlank() || indexer.senders.chat(old.address) == indexer.senders.chat(now.address))
        }
        return Difference(d.source, d.new + other.map { it.second }, d.gone + other.map { it.first }, d.missing, d.read, d.state, times = same, filled = d.filled, waiting = d.waiting, threads = d.threads)
    }

    /** Everything except new messages. [park] = a gone message may come back under a new id in this same run. [stay] = rows that are not believed to be gone. */
    private suspend fun repair(d: Difference, park: Boolean, stay: Set<Long>) {
        val lost = d.gone + d.missing.filter { it.row !in stay }
        if (lost.isEmpty() && d.read.isEmpty() && d.state.isEmpty() && d.times.isEmpty() && d.waiting.isEmpty() && d.threads.isEmpty()) return
        fun free(row: LightRow) = key(d.source, row.providerId) !in changedByUs
        indexer.change {
            val gone = lost.filter { row -> free(row) || row.providerId < 0 }
            val (kept, dropped) = gone.partition { it.keep && park }
            kept.map { it.row }.chunked(500).forEach { messages.park(it) }
            indexer.remove(dropped.map { it.row })
            val touched = HashSet<String>()
            for ((value, rows) in d.read.filter { free(it.first) }.groupBy({ it.second }, { it.first })) {
                indexer.setRead(rows.map { it.row }, value)
            }
            for ((row, state) in d.state) if (free(row)) {
                messages.setState(row.row, state, null)
                // One of several people did not get it: the one visible bubble must say so.
                if (state == "FAILED" && row.conversation.startsWith(Indexer.COPY)) messages.byRow(row.row)?.let { copy ->
                    indexer.sameSending(copy).firstOrNull { !it.conversation.startsWith(Indexer.COPY) }?.let { messages.setState(it.row, state, null) }
                }
            }
            for ((row, waiting) in d.waiting) messages.setWaiting(row.row, waiting)
            for ((row, thread) in d.threads) messages.setThread(row.row, thread)
            for ((row, head) in d.times) messages.byRow(row.row)?.let { m ->
                // The fingerprint holds the time, and finds the message again when the store is rebuilt.
                messages.setTime(row.row, head.at, head.sentAt, head.state.name, Fingerprint.of(true, m.address, head.at, m.body.ifEmpty { m.subject.orEmpty() }))
                touched += row.conversation
            }
            indexer.recount(touched)
        }
    }

    private suspend fun fill(d: Difference): List<MessageRow> {
        if (d.filled.isEmpty()) return emptyList()
        val raw = store.read(d.source, d.filled.map { it.id })
        val old = raw.map { it.id }.chunked(500).flatMap { messages.byProviders(d.source, it) }.associateBy { it.providerId }
        // A named signal may only be a read receipt. Do not discard the model's reading for unchanged text.
        val changed = raw.filter { now ->
            val row = old[now.id] ?: return@filter false
            // Never rewrite the identity against which permanent deletion checks a binned message.
            !row.binned && row.at == now.at && row.outgoing == now.outgoing && (d.source == Source.MMS || row.sim != now.sim ||
                row.threadId != now.threadId || row.body != now.body || row.address != now.address || row.subject != now.subject)
        }
        if (changed.isEmpty()) return emptyList()
        val (same, read) = analyse(changed).partition { ready ->
            val row = old.getValue(ready.raw.id)
            val raw = ready.raw
            row.threadId == raw.threadId && row.chat == ready.rows?.message?.chat && row.address == raw.address &&
                row.sim == raw.sim && row.body == raw.body && row.subject == raw.subject && row.sentAt == raw.sentAt &&
                row.waiting == raw.waiting && row.parts == partsText(raw.parts)
        }
        val verified = same.map { old.getValue(it.raw.id) }
        if (read.isEmpty()) return verified
        return verified + indexer.change { indexer.fill(read).also { indexer.logSpam(it) } }
    }

    private fun key(source: Int, id: Long) = id * 4 + source

    companion object {
        const val IMPORTED = "imported"
        private val SOURCES = listOf(Source.SMS, Source.MMS)
        /** The version of the engine and of the search words that all messages were read by. */
        private const val READ_BY = "readBy"
        /** How far a new engine has come: version, time and row of the last message. */
        private const val READ_UNTIL = "readUntil"
        private const val COMPARED = "compared"
        private const val FIRST_BATCH = 80
        /** So many messages are read together, and at first written together; later up to [LARGEST]. */
        private const val BATCH = 400
        private const val LARGEST = 2_000
        private const val AGAIN_BATCH = 1_000
        /** So many batches may wait for the index. */
        private const val AHEAD = 4
        /** Fewer new messages than this are added without a progress bar. */
        private const val QUIET = 100
        private const val SOON = 1_200L
        private const val LATER = 20_000L
        private const val HOUR = 3_600_000L
        /** The three signals of one change come within this time. */
        private const val ECHO = 500L
        private const val DAY = 86_400_000L
        /** After that time no report about a sent text comes any more. */
        private const val SENT = 3 * DAY
    }
}
