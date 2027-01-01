package com.dhananjaytech.messages.data.index

import android.database.SQLException
import android.os.Process
import android.util.LruCache
import androidx.room.withTransaction
import com.dhananjaytech.messages.data.db.FlagRow
import com.dhananjaytech.messages.data.db.MoneyRow
import com.dhananjaytech.messages.data.db.ContactRow
import com.dhananjaytech.messages.data.db.ConversationRow
import com.dhananjaytech.messages.data.db.MarkRow
import com.dhananjaytech.messages.data.db.MessageRow
import com.dhananjaytech.messages.data.db.MessageText
import com.dhananjaytech.messages.data.db.MetaRow
import com.dhananjaytech.messages.data.db.MessagesDb
import com.dhananjaytech.messages.data.db.ReadingOf
import com.dhananjaytech.messages.data.db.SimKey
import com.dhananjaytech.messages.data.db.SortInput
import com.dhananjaytech.messages.data.db.Source
import com.dhananjaytech.messages.data.db.SpamLogRow
import com.dhananjaytech.messages.data.db.ThreadRow
import com.dhananjaytech.messages.data.insightOf
import com.dhananjaytech.messages.data.insightText
import com.dhananjaytech.messages.data.partsOf
import com.dhananjaytech.messages.data.partsText
import com.dhananjaytech.messages.data.provider.RawMessage
import com.dhananjaytech.messages.data.provider.TelephonyStore
import com.dhananjaytech.messages.data.repo.CategoryStore
import com.dhananjaytech.messages.data.repo.RealSettings
import com.dhananjaytech.messages.data.search.SearchText
import com.dhananjaytech.messages.data.stringsOf
import com.dhananjaytech.messages.data.stringsText
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.ModelReading
import com.dhananjaytech.messages.intel.SmsInput
import com.dhananjaytech.messages.intel.SmsInsight
import com.dhananjaytech.messages.intel.SmsIntel
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.SortRule
import com.dhananjaytech.messages.model.settings.SpamStrictness
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.abs
import java.io.IOException

/** What the rows of a message follow from besides the message itself. The same objects = the same answer. */
internal class View(val sorter: Sorter, val fixes: MoneyBook.Fixes, val contacts: Map<String, ContactRow>)

/** All rows of one message, still without their number. */
internal class Rows(val view: View, val people: List<String>, val message: MessageRow, val entry: MoneyRow?, val words: MessageText)

/** A message of Android's store that the engine has read. [rows] = made on the way, outside the lock; null = the index makes them. */
class Ready internal constructor(val raw: RawMessage, val insight: SmsInsight?, /** The sender was a contact for the engine. */ internal val saved: Boolean, internal val rows: Rows?, internal val said: Said? = null)

/** A row of the index that the engine has read again. [next] = the row as it should be, made from [seen]. */
class Again internal constructor(
    val seen: MessageRow, val insight: SmsInsight?, /** See [Ready]. */ internal val saved: Boolean, internal val view: View, internal val people: List<String>?, internal val next: MessageRow?,
    /** What the model said just now. */ internal val said: Said? = null,
)

/**
 * The only place that writes messages and conversations into the index. One lock and one transaction for each change,
 * so a reader never sees a message without its conversation, and a stopped process never leaves half a change.
 */
class Indexer(
    val db: MessagesDb,
    private val store: TelephonyStore,
    private val intel: SmsIntel,
    val senders: Senders,
    val contacts: ContactBook,
    val money: MoneyBook,
    val reminders: ReminderBook,
    private val categories: CategoryStore,
    private val settings: RealSettings,
    val clock: AppClock,
    private val region: () -> String,
    val clockGuard: ClockGuard,
    val model: ModelNumber,
) {
    private val lock = Mutex()
    val times = ImportTimes()
    private val messages = db.messages()
    private val conversations = db.conversations()
    private val user = db.user()
    @Volatile private var sorter: Sorter? = null
    @Volatile private var threads: Map<Long, List<String>>? = null
    /** Threads that Android's list did not have when it was asked for them. */
    @Volatile private var noThreads: Set<Long> = emptySet()
    val engineVersion: Int by lazy { intel.analyze(SmsInput("", "", 0)).engineVersion }

    /** The engine that all messages were read by. One that says the same as the engine before leaves the rows as they are. */
    @Volatile var readBy = 0

    /** Where messages of a conversation went in this change, the last place at the end, so that the choices for single chats can follow. */
    private val renamed = HashMap<String, LinkedHashSet<String>>()
    private val chats = ChatRows(db, senders, contacts, categories, { sorter() }, renamed)

    /** How many changes are over. A reader that saw this number before it read has everything they wrote. */
    @Volatile var changes = 0L; private set

    suspend fun <T> change(block: suspend () -> T): T {
        val moves: Map<String, Set<String>>
        val ask: Boolean
        val read: Boolean
        val result = lock.withLock {
            val value = try { db.withTransaction { renamed.clear(); block().also { lockMoved() } } } catch (e: Throwable) { forget(); throw e }
            changes++
            ask = modelBehind
            modelBehind = false
            read = stale
            stale = false
            moves = HashMap(renamed)
            value
        }
        if (ask) forModel()
        if (read) readMarked()
        followRenames(moves)
        return result
    }

    /** Nothing of a change that failed is on the disk, so nothing that was learned in it may stay in memory. */
    private fun forget() { sorter = null; threads = null; unsettled = false; categories.forget(); contacts.forget(); money.forget(); money.lost(); reminders.lost() }

    fun forgetRules() { sorter = null }

    /** A sorter was made with another strictness, for example with the default one while the settings could not be read. */
    suspend fun sortsUnlike(now: SpamStrictness): Boolean = lock.withLock { sorter.let { it != null && it.strictness != now } }

    /** The user's current choices as they are once [rule] is saved. For the live preview. */
    suspend fun sorterWith(rule: SortRule): Sorter = categories.sorter(settings.settings.value.spam.strictness, categories.rulesWith(rule), rule.target.value) { senders.chat(it) }

    /** For lists: may be one change behind for a moment; the list is read again after the change. */
    suspend fun sorterForReading(): Sorter = sorter ?: lock.withLock { sorter() }

    suspend fun sorter(): Sorter = sorter ?: categories.sorter(settings.settings.value.spam.strictness) { senders.chat(it) }.also { sorter = it }

    // ---- Reading

    /**
     * Runs the engine and makes the rows. The slow part of an import, so it is outside the lock, and on all cores while
     * the index writes the batch before. [quietly] = nobody waits for it: two cores, and everything else goes first. [said] = what the model read, for one message.
     * [arrived] = new messages, and [loadThreads] did not run just before.
     */
    suspend fun analyse(list: List<RawMessage>, quietly: Boolean = false, said: Said? = null, arrived: Boolean = false, history: Boolean = false, unplaced: (RawMessage, List<String>?) -> Unit = { _, _ -> }): List<Ready> {
        if (list.isEmpty()) return emptyList()
        // An incoming picture can have an old thread number and a new set of recipients, even with the same sender.
        val pictures = list.filter { it.source == Source.MMS && !it.outgoing && (it.waiting == null || it.body.isNotEmpty() || it.parts.isNotEmpty()) }
        val fresh = if (pictures.isEmpty()) emptyMap() else loadThreads(pictures.map { it.threadId })
        val people = peopleOf(list.mapTo(HashSet()) { it.threadId to it.address }, arrived && pictures.isEmpty())
        val view = view()
        val unresolved = pictures.filterNot { raw ->
            // Android has the message, and no chat for it any more: then only its sender counts, as for a text.
            val members = fresh[raw.threadId] ?: return@filterNot history && fresh.isNotEmpty() && people(raw.threadId).isNullOrEmpty()
            if (history && members.size == 1 && raw.recipients.isEmpty() && raw.address.isNotBlank()) return@filterNot true
            // Without From nobody knows more than Android's chat says.
            if (history && raw.address.isBlank() && members.size == 1) return@filterNot true
            // Old imports sometimes have only From. Keep an existing group when Android lists it with no numbers.
            // Never supply those cached recipients to a live notification or its Reply button.
            if (history && members.isEmpty() && raw.recipients.isEmpty()) {
                val known = people(raw.threadId).orEmpty()
                return@filterNot known.size > 1 && !isStranger(known, raw.address)
            }
            val keys = members.map { senders.chat(it) }.toSet()
            val sender = senders.chat(raw.address)
            val to = raw.recipients.map { senders.chat(it) }.toSet() - sender
            // At most one address (this phone) is absent from the thread. An old one can be in the chat of its sender alone, or name
            // two numbers of this phone: it is shown where Android has it, because nobody is in that chat who did not get it.
            sender in keys && (to.isEmpty() || (keys - sender).all { it in to } && (history || (to - keys).size <= 1))
        }.toSet()
        for (raw in unresolved) unplaced(raw, fresh[raw.threadId])
        return onCores(if (unresolved.isEmpty()) list else list.filterNot { it in unresolved }, quietly) { raw ->
            val saved = isSaved(raw.address, view.contacts)
            val insight = if (raw.outgoing) null else read(raw.address, raw.body, raw.at, saved, said?.text)
            Ready(raw, insight, saved, people(raw.threadId)?.let { rows(raw, insight, it, view, said) }, said)
        }
    }

    /** Waits for the index only when a rule or a correction has just changed. */
    private suspend fun view(): View {
        val contacts = contacts.all()
        val now = sorter
        val fixes = money.known
        return if (now != null && fixes != null) View(now, fixes, contacts) else lock.withLock { View(sorter(), money.fixes(), contacts) }
    }

    /** Null when only the index can tell: a text to a company goes where the last message of this company is. */
    private fun rows(raw: RawMessage, insight: SmsInsight?, people: List<String>, view: View, said: Said?): Rows? {
        val address = raw.address.ifBlank { people.firstOrNull().orEmpty() }
        val plain = rowOf(raw, address, Fingerprint.of(raw.outgoing, address, raw.at, raw.body.ifEmpty { raw.subject.orEmpty() }), said)
        val chat = senders.chat(address, people)
        val row = derive(plain, insight, chat, view.sorter, view.fixes, ofCompany = if (raw.outgoing && !Senders.isOneChat(chat)) return null else null)
        return Rows(view, people, row, money.entryOf(row, insight, view.fixes), text(row))
    }

    /**
     * What the rules say, joined with [reading], the model's own answer when there is one. [ahead] = for the notification
     * of a new message; its index takes the reading of the rules over.
     */
    private fun read(address: String, body: String, at: Long, saved: Boolean, reading: String?, ahead: Boolean = false, zone: String = clock.zone): SmsInsight? = runCatching {
        val input = SmsInput(address, body, at, saved, region(), zone)
        val rules = if (!ahead) handedOver.remove(input) ?: intel.analyze(input)
        else (if (reading == null) null else handedOver.get(input)) ?: intel.analyze(input).also { handedOver.put(input, it) }
        val model = readingOf(reading, body)
        (if (model == null) rules else intel.join(input, rules, model)).withKeys()
    }.getOrNull() // A message that breaks the engine is still shown, just without details.

    private fun isSaved(address: String, contacts: Map<String, ContactRow>) = senders.chat(address) in contacts

    /** What the rules said in [preview] and the index has not taken yet, by everything the engine looks at. Each serves one index. */
    private val handedOver = LruCache<SmsInput, SmsInsight>(32)

    /** The engine writes "Food" and "EMI/Loan"; tabs, icons and corrections use "food" and "emi/loan". */
    private fun SmsInsight.withKeys(): SmsInsight = when (val d = detail) {
        is Detail.Transaction -> copy(detail = d.copy(spendCategory = d.spendCategory.lowercase()))
        is Detail.Bill -> copy(detail = d.copy(spendCategory = d.spendCategory.lowercase()), topic = topic?.lowercase())
        else -> if (topic == null) this else copy(topic = topic?.lowercase())
    }

    /** Shared by all batches that are read at the same time, so that together they never take every core. */
    private val workers = Dispatchers.Default.limitedParallelism(CORES)
    private val quietWorkers = Dispatchers.Default.limitedParallelism(minOf(2, CORES))

    private suspend fun <A, B> onCores(list: List<A>, quietly: Boolean, work: (A) -> B): List<B> = withContext(if (quietly) quietWorkers else workers) {
        fun run(part: List<A>) = if (quietly) behindAll { part.map(work) } else part.map(work)
        // Parts are small, so that a core that is slower or busy does not keep the others waiting.
        if (list.size < 40) run(list) else list.chunked(maxOf(20, list.size / (CORES * 4))).map { part -> async { run(part) } }.awaitAll().flatten()
    }

    /** The screen and everything else the phone does goes first. */
    internal fun <T> behindAll(work: () -> T): T {
        val before = Process.getThreadPriority(0)
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        try { return work() } finally { Process.setThreadPriority(before) }
    }

    /** Call inside [change]. */
    private suspend fun recipients(threadId: Long): List<String> {
        val known = threads
        // For one message of a new process one row is enough.
        (if (known != null) known[threadId] else user.thread(threadId)?.let { stringsOf(it.recipients) })?.let { return it }
        // Some threads are gone from Android's list: it is not asked again for each of their messages.
        if (threadId in noThreads) return emptyList()
        val fresh = runCatching { store.threads() }.getOrNull().orEmpty()
        if (fresh.isNotEmpty()) keep(fresh)
        if (threadId !in fresh) noThreads += threadId
        return fresh[threadId].orEmpty()
    }

    /** Who wrote in a group without being one of its people, also after Android was asked again. */
    @Volatile private var strangers: Set<Pair<Long, String>> = emptySet()

    /** A new store of Android gives the number of an old thread to other people. What one of them writes must not go to the old group. */
    private fun isStranger(people: List<String>?, address: String): Boolean {
        if (people == null || people.size < 2 || address.isBlank()) return false
        val key = senders.chat(address)
        return people.none { senders.chat(it) == key }
    }

    /**
     * The people of these threads, by id. [from] = threads and who wrote in them. Asks Android for new ones, before the index is
     * locked, and for each group in which a message has [arrived]: its number may belong to one of its people alone now.
     */
    private suspend fun peopleOf(from: Set<Pair<Long, String>>, arrived: Boolean = false): (Long) -> List<String>? {
        val ids = from.mapTo(HashSet()) { it.first }
        // For a few messages of a new process their own rows are enough.
        val known = threads ?: if (ids.size > FEW) emptyMap() else ids.mapNotNull { id -> user.thread(id)?.let { id to stringsOf(it.recipients) } }.toMap()
        val strange = from.filter { it !in strangers && isStranger(known[it.first], it.second) }
        strangers = strangers + strange
        val new = ids.filterTo(HashSet()) { id -> known[id].let { it == null || arrived && it.size > 1 } } + strange.map { it.first }
        if (new.isEmpty()) return known::get
        loadThreads(new)
        val now = threads ?: known
        return { id -> now[id] ?: known[id] ?: if (id in new) emptyList() else null }
    }

    /** Reads the people of all threads. [asked] = the ones somebody waits for. */
    suspend fun loadThreads(asked: Collection<Long> = emptyList()): Map<Long, List<String>> {
        val fresh = runCatching { store.threads() }.getOrNull().orEmpty()
        if (fresh.isNotEmpty() && threads != fresh) change { keep(fresh) }
        noThreads = noThreads + asked.filter { it !in fresh }
        return fresh
    }

    private suspend fun keep(fresh: Map<Long, List<String>>) {
        val known = threads ?: user.threads().associateTo(HashMap()) { it.threadId to stringsOf(it.recipients) }
        // A list without numbers says nothing about a group that is known.
        val new = fresh.filter { (id, people) -> known[id] != people && (people.isNotEmpty() || id !in known) }
        new.entries.chunked(500).forEach { part -> user.putThreads(part.map { (id, people) -> ThreadRow(id, stringsText(people), senders.chat("", people)) }) }
        threads = known + new
        // Also on first resolution: an earlier read may have had no thread entry at all.
        if (new.isNotEmpty() && messages.total() > 0) new.keys.chunked(500).forEach { if (messages.markStaleOfThreads(it) > 0) stale = true }
    }

    // ---- Writing messages

    /**
     * Adds messages that Android has and we do not. A message we know under an old id (the store was rebuilt or restored)
     * keeps its star, bin and other marks. Returns the rows that are new. Call inside [change].
     *
     * [more] = a long read goes on after this. Which parcels and bills belong together is then worked out later, for all
     * batches at once: the reader must call [settle] at the end.
     *
     * [absent] = rows that Android does not show now. One that is here under a new id leaves this set.
     */
    suspend fun add(list: List<Ready>, more: Boolean = false, absent: MutableSet<Long> = HashSet()): List<MessageRow> {
        // Two ways lead here, the observer and the comparison.
        val there = list.groupBy({ it.raw.source }, { it.raw.id }).flatMapTo(HashSet()) { (source, ids) -> ids.chunked(500).flatMap { messages.there(source, it) }.map { source to it } }
        val todo = list.filter { there.add(it.raw.source to it.raw.id) }
        if (todo.isEmpty()) return emptyList()
        val view = View(sorter(), money.fixes(), contacts.all())
        val parked = messages.parked().groupByTo(HashMap()) { it.fingerprint }
        val touched = HashSet<String>()
        val sendings = HashSet<List<Any>>()
        val companies = HashMap<String, String>()
        var made = times.of("sort") { todo.map { it to (ready(it, view) ?: make(it, view, todo, companies)) } }
        if (user.hasMarks()) made = marked(made)
        val fresh = ArrayList<Pair<Ready, Rows>>(made.size)
        for ((ready, rows) in made) {
            val raw = ready.raw
            var row = rows.message
            if (row.outgoing && row.source == Source.SMS && Senders.isGroup(row.chat)) {
                // One text to a group as single SMS: Android has a row for each person, the chat shows one bubble.
                val first = sendings.add(listOf(row.chat, row.at, row.body, row.sim)) && messages.sameSending(row.chat, row.at, row.body, row.sim).none { it.providerId != row.providerId }
                if (!first) row = row.copy(conversation = COPY + row.chat)
            }
            val alone by lazy { made.count { it.second.message.fingerprint == row.fingerprint } == 1 }
            fun find(list: List<MessageRow>) = list.filter { comesBack(it.source, it.sim, row, alone) && it.body == row.body && (!it.binned || sameContent(it.seal, row)) }.minByOrNull { it.sim != row.sim }
            val old = parked[row.fingerprint]?.let { list -> find(list)?.also(list::remove) }
                ?: if (absent.isEmpty()) null else find(messages.byFingerprint(row.fingerprint).filter { it.row in absent })?.also { absent.remove(it.row) }
            if (old == null) { fresh += ready to (if (row === rows.message) rows else Rows(rows.view, rows.people, row, rows.entry, rows.words)); continue }
            val sim = if (raw.sim == SimKey.UNKNOWN) old.sim else raw.sim
            messages.update(listOf(old.copy(
                source = raw.source, providerId = raw.id, threadId = raw.threadId, at = raw.at, sentAt = raw.sentAt, read = raw.read, state = raw.state.name, sim = sim, parts = row.parts, waiting = row.waiting,
                engine = if (sim == old.sim && row.chat == old.chat) old.engine else AGAIN,
            )))
            touched += old.conversation
        }
        var number = messages.newestRow()
        val added = fresh.map { (_, rows) -> rows.message.copy(row = ++number) }
        times.of("rows") { messages.insert(added) }
        times.of("search words") { messages.insertText(added.mapIndexed { i, row -> fresh[i].second.words.copy(row = row.row) }) }
        times.of("money and reminders") {
            added.mapIndexedNotNull { i, row -> fresh[i].second.entry?.copy(row = row.row)?.also(money::touch) }.let { if (it.isNotEmpty()) db.money().put(it) }
            added.forEachIndexed { i, row -> money.account(row, fresh[i].second.entry, fresh[i].first.insight); reminders.store(row, fresh[i].first.insight, fresh[i].second.entry) }
            money.close()
            if (!more) settled() else if (!unsettled) { user.put(MetaRow(BEHIND, "1")); unsettled = true }
        }
        times.of("archive") { wake(added) }
        times.of("chat list") { chats.grow(added); chats.count(touched) }
        if (added.isNotEmpty()) modelBehind = true
        return added
    }

    /** Reads the rest of these chats now, when old messages are still being read. For what the user does with a whole chat. False = more may come: see [unfinished]. */
    @Volatile var wholeChats: suspend (Collection<String>) -> Boolean = { true }

    val unfinished = Unfinished(user)
    /** Called when all messages are here and something is [unfinished]. */
    @Volatile var finishChats: suspend () -> Unit = {}

    /** Called after a change that marked rows to be read again. */
    @Volatile var readMarked: () -> Unit = {}
    private var stale = false

    /** Called after a change that left messages for the AI model. */
    @Volatile var forModel: () -> Unit = {}
    private var modelBehind = false

    /** Messages that the model left out may need it now. Call inside [change]. */
    suspend fun askModelAgain() { model.lookAgain(); modelBehind = true }

    /** The rows that the reader made, unless something changed in between. */
    private suspend fun ready(ready: Ready, now: View): Rows? {
        val rows = ready.rows ?: return null
        return if (rows.view.sorter !== now.sorter || rows.view.fixes !== now.fixes || rows.people != recipients(ready.raw.threadId)) null else rows.checked(ready, now)
    }

    /** Somebody became a contact, or is none any more, after the engine asked: it reads this message again. */
    private fun Rows.checked(ready: Ready, now: View): Rows {
        if (ready.raw.outgoing || ready.saved == isSaved(ready.raw.address, now.contacts)) return this
        stale = true
        return Rows(now, people, message.copy(engine = AGAIN), entry, words)
    }

    /** [companies] = where a text to a company goes, by chat. */
    private suspend fun make(ready: Ready, view: View, batch: List<Ready>, companies: HashMap<String, String>): Rows {
        val raw = ready.raw
        val people = recipients(raw.threadId)
        rows(raw, ready.insight, people, view, ready.said)?.let { return it.checked(ready, view) }
        val chat = senders.chat(raw.address.ifBlank { people.firstOrNull().orEmpty() }, people)
        val category = companies.getOrPut(chat) {
            messages.newestCategory(chat) ?: batch.mapNotNull { it.rows?.message }.filter { it.chat == chat }.maxByOrNull { it.at }?.category ?: CategoryId.PERSONAL.value
        }
        val address = raw.address.ifBlank { people.firstOrNull().orEmpty() }
        val row = derive(rowOf(raw, address, Fingerprint.of(raw.outgoing, address, raw.at, raw.body.ifEmpty { raw.subject.orEmpty() }), ready.said), ready.insight, chat, view.sorter, view.fixes, category)
        return Rows(view, people, row, money.entryOf(row, ready.insight, view.fixes), text(row)).checked(ready, view)
    }

    /** These messages were away, and their marks waited for them. */
    private suspend fun marked(made: List<Pair<Ready, Rows>>): List<Pair<Ready, Rows>> {
        val marks = made.map { it.second.message.fingerprint }.distinct().chunked(500).flatMap { user.marks(it) }.groupByTo(HashMap()) { it.fingerprint }
        if (marks.isEmpty()) return made
        val used = ArrayList<MarkRow>()
        return made.map { (ready, rows) ->
            val new = rows.message
            val own = marks[new.fingerprint] ?: return@map ready to rows
            val alone = made.count { it.second.message.fingerprint == new.fingerprint } == 1
            val mark = own.filter { comesBack(it.source, it.sim, new, alone) }.minByOrNull { it.sim != new.sim } ?: return@map ready to rows
            own -= mark
            used += mark
            val binned = mark.binned && sameContent(mark.seal, new)
            val row = new.copy(
                starred = mark.starred, binned = binned, binnedAt = mark.binnedAt.takeIf { binned }, seal = mark.seal, kept = mark.kept, moved = mark.moved,
                // It may have been away for long: never delete it right after it came back.
                purgeAt = mark.purgeAt?.takeIf { binned }?.coerceAtLeast(clock.now() + DAY),
            )
            // Only a message that the user moved goes to another place than before.
            val placed = if (mark.moved == null || row.outgoing) row else rows.view.sorter.place(row.sortInput()).let { row.copy(category = it.category, ruleWhy = it.why, conversation = Senders.conversation(row.chat, it.category)) }
            ready to Rows(rows.view, rows.people, placed, rows.entry, rows.words)
        }.also { user.removeMarks(used) }
    }

    /**
     * [new] has the sender, time and words of a message that went away from [source] and [sim]. The same words can come on
     * two SIMs at once; only a backup tool that writes them back without a SIM leaves this open. [alone] = no second one like it.
     */
    private fun comesBack(source: Int, sim: Int, new: MessageRow, alone: Boolean) =
        (source == Source.MMS) == (new.source == Source.MMS) && (sim == new.sim || alone && (sim == SimKey.UNKNOWN || new.sim == SimKey.UNKNOWN))

    /** A deletion goes only with what is surely the same, because the bin is emptied in Android's store too: of a picture message every byte. */
    private fun sameContent(seal: String?, new: MessageRow): Boolean {
        if (new.source != Source.MMS) return true
        if (seal == null || TelephonyStore.UNREAD in seal || seal.isEmpty() && new.body.isBlank() && new.subject.isNullOrBlank()) return false
        return seal == store.seal(partsOf(new.parts))
    }

    /** Out of the bin. Call inside [change]. */
    suspend fun unbin(rows: List<FlagRow>) {
        rows.map { it.row }.chunked(500).forEach { messages.unbin(it) }
        reminders.back(rows.map { it.at })
        settleFacts()
    }

    /** Before picture messages go into the bin. Call inside [change]. */
    suspend fun seal(rows: List<Long>) { for (part in rows.chunked(500)) for (m in messages.byRows(part)) messages.setSeal(m.row, store.seal(partsOf(m.parts))) }

    /** True from the first batch of a long read until its reminders are worked out. */
    private var unsettled = false

    /** Which messages belong to which bill and parcel, after some batches of a long read. */
    suspend fun settle() { if (unsettled) change { settled() } }

    /** Call at the end of a change that wrote other facts: bills, parcels and payments that belong together. */
    suspend fun settleFacts() { money.settle(); reminders.settle() }
    suspend fun settleAllFacts() { money.settleAll(); reminders.settleAll() }

    private suspend fun settled() { settleFacts(); if (unsettled) { user.removeMeta(BEHIND); unsettled = false } }

    /** A long read was cut off: works out again what may have stayed behind. */
    suspend fun catchUp() {
        if (user.meta(BEHIND) == null) return
        change { chats.count(messages.allConversations()); settleAllFacts(); user.removeMeta(BEHIND) }
        unsettled = false
    }

    /** The reminders of a message are only from the last months, so a long read need not wait with them until its end. */
    fun oldestReminder() = reminders.oldest()

    /** Picture messages arrived in the rows of their announcements: same ids and marks, new content. Call inside [change]. */
    suspend fun fill(list: List<Ready>): List<MessageRow> {
        val rows = list.mapNotNull { ready ->
            val raw = ready.raw
            val old = messages.byProvider(raw.source, raw.id) ?: return@mapNotNull null
            // It may have been binned or replaced while Android's store was being read.
            if (old.binned || old.at != raw.at || old.outgoing != raw.outgoing) return@mapNotNull null
            val address = raw.address.ifBlank { old.address }
            old.copy(
                threadId = raw.threadId, address = address, body = raw.body, subject = raw.subject, sentAt = raw.sentAt, sim = raw.sim, parts = partsText(raw.parts), waiting = raw.waiting, refused = false,
                model = 0, modelReading = null,
                fingerprint = Fingerprint.of(raw.outgoing, address, raw.at, raw.body.ifEmpty { raw.subject.orEmpty() }),
            ) to ready
        }
        messages.update(rows.map { it.first })
        val view = View(sorter(), money.fixes(), contacts.all())
        replace(rows.map { (row, ready) -> Again(row, ready.insight, if (ready.raw.address.isBlank()) isSaved(row.address, view.contacts) else ready.saved, view, null, null) }, all = true)
        settleFacts()
        askModelAgain()
        return rows.map { it.first.row }.chunked(500).flatMap { messages.byRows(it) }
    }

    /**
     * Rows that the engine read again. Only what is different is written: after an update of the engine nearly every
     * message says the same as before, and to write ten thousand rows makes a phone warm. [all] = the chats must be
     * worked out also when no row changed: a contact came or went, or the content is new. [words] = write the search words in
     * any case. Returns how many rows changed. Of a message that the model has read now, and that says the same as before,
     * only the reading is written.
     * Call inside [change], and then [settleFacts].
     */
    suspend fun replace(list: List<Again>, all: Boolean = false, words: Boolean = all, zones: Map<Long, String> = emptyMap()): Int {
        val view = View(sorter(), money.fixes(), contacts.all())
        val here = list.map { it.seen.row }.chunked(500).flatMap { messages.byRows(it) }.associateBy { it.row }
        val entries = here.keys.chunked(500).flatMap { db.money().stored(it) }.associateBy { it.row }
        val touched = HashSet<String>()
        val updated = ArrayList<MessageRow>()
        val readings = ArrayList<ReadingOf>()
        val texts = ArrayList<MessageRow>()
        val money = ArrayList<MoneyRow>()
        val noMoney = ArrayList<Long>()
        val told = ArrayList<Triple<MessageRow, SmsInsight?, MoneyRow?>>()
        for (one in list) {
            // The user may have changed a mark while the engine was reading.
            val stored = here[one.seen.row] ?: continue
            // It has other words or another reading now, or must be read again: what the engine found is about the message as it was.
            if (stored.body != one.seen.body || stored.address != one.seen.address || stored.modelReading != one.seen.modelReading || (stored.engine == AGAIN && one.seen.engine != AGAIN)) continue
            // Somebody became a contact, or is none any more, while the engine was reading: it reads this message once more.
            if (!stored.outgoing && one.saved != isSaved(stored.address, view.contacts)) { if (stored.engine != AGAIN) { updated += stored.copy(engine = AGAIN); stale = true }; continue }
            val old = stored.with(one.said)
            val people = recipients(old.threadId)
            val next = one.next?.takeIf { one.view.sorter === view.sorter && one.view.fixes === view.fixes && one.people == people && stored == one.seen } ?: again(old, one.insight, people, view)
            val row = settled(old, next)
            if (row != old.copy(engine = row.engine)) {
                updated += row
                if (row.conversation != old.conversation) rename(old.conversation, row.conversation)
                touched += old.conversation
                touched += row.conversation
            } else if (all) { touched += old.conversation; updated += row }
            else if (one.said != null) { readings += ReadingOf(row.row, row.model, row.modelReading); continue }
            if (words || text(row) != text(old)) texts += row
            val entry = this.money.entryOf(row, one.insight, view.fixes)
            val was = entries[row.row]
            if (entry != was?.copy(same = null)) {
                this.money.touch(was)
                this.money.touch(entry)
                if (entry != null) money += entry else noMoney += row.row
            }
            this.money.account(row, entry, one.insight)
            told += Triple(row, one.insight, entry)
        }
        if (updated.isNotEmpty()) messages.update(updated)
        for ((row, insight, entry) in told) reminders.store(row, insight, entry, again = true, zone = zones[row.fingerprint])
        if (readings.isNotEmpty()) messages.setReadings(readings)
        writeText(texts)
        if (money.isNotEmpty()) db.money().put(money)
        noMoney.chunked(500).forEach { db.money().remove(it) }
        this.money.close()
        chats.count(touched)
        return updated.size
    }

    private suspend fun again(old: MessageRow, insight: SmsInsight?, people: List<String>, view: View): MessageRow {
        val chat = if (old.source == Source.OUTBOX) old.chat else senders.chat(old.address, people)
        return derive(old, insight, chat, view.sorter, view.fixes, if (old.outgoing && !Senders.isOneChat(chat)) messages.newestCategory(chat) else null)
    }

    /**
     * The category of a person's messages is the one of the chat, see [ChatRows]. When everything else is as it was, the
     * place is right too, so the row has not changed.
     */
    private fun settled(old: MessageRow, new: MessageRow): MessageRow {
        val row = if (old.conversation.startsWith(COPY)) new.copy(conversation = old.conversation) else new
        if (!Senders.isOneChat(row.chat)) return row
        val same = row.copy(category = old.category, ruleWhy = old.ruleWhy)
        return if (same.copy(engine = old.engine) == old) same else row
    }

    /** An older engine gave a bank a "wallet". Call inside [change], after all messages were read again. */
    suspend fun dropWrongWallets() {
        for (id in db.money().emptyWallets()) {
            val address = messages.addressOf(id.removeSuffix(MoneyBook.WALLET)) ?: continue
            if (senders.info(address).sector != "wallet") db.money().removeAccount(id)
        }
    }

    /** Call inside [change], before the messages and the list of chats are made again. */
    suspend fun keepLoud() = chats.keepLoud()

    /** The chats of "spend-emi/loan" were counted as chats of a tab "loan". Call inside [change]. */
    suspend fun placeSlashes() { conversations.withSlash().ifEmpty { return }.let { user.placeSlashes(); chats.count(it) } }

    /** Adds a message this app is still sending. Call inside [change]. */
    suspend fun addOwn(row: MessageRow) {
        val own = row.copy(row = messages.newestRow() + 1)
        messages.insert(listOf(own))
        messages.insertText(listOf(text(own)))
        chats.grow(listOf(own))
    }

    /** Changes a message this app is still sending. Call inside [change]. */
    suspend fun updateOwn(old: MessageRow, row: MessageRow) {
        if (row == old) return
        messages.update(listOf(row))
        if (text(row) != text(old)) {
            messages.deleteText(listOf(row.row))
            messages.insertText(listOf(text(row)))
        }
        if (row.at != old.at || row.sim != old.sim) chats.count(listOf(row.conversation), placed = true)
    }

    /** Works these chats out from their messages. Call inside [change]. */
    suspend fun summarise(ids: Collection<String>) = chats.count(ids)
    /** The same when messages went, came back from the bin or have another time, but none has another category than before. */
    suspend fun recount(ids: Collection<String>) = chats.count(ids, placed = true)
    /** Pin, mute, archive or draft of these chats changed. Call inside [change]. */
    suspend fun choose(ids: Collection<String>) = chats.choose(ids)
    /** Call inside [change]. */
    suspend fun setRead(rows: List<Long>, read: Boolean) = chats.read(rows, read)

    /** The search words of these rows, again. Call inside [change]. */
    suspend fun writeText(rows: List<MessageRow>) {
        rows.map { it.row }.chunked(500).forEach { messages.deleteText(it) }
        if (rows.isNotEmpty()) messages.insertText(rows.map(::text))
    }

    /** A rebuild empties the search index, and the outbox is not read again like Android's messages. */
    suspend fun writeTextOfOutbox() = writeText(messages.outboxRows())

    /** [said] = what the model read just now, by row. The others are joined with the reading that they have. */
    suspend fun analyseRows(rows: List<MessageRow>, quietly: Boolean = false, said: Map<Long, Said> = emptyMap(), zones: Map<Long, String> = emptyMap()): List<Again> {
        val known = peopleOf(rows.mapTo(HashSet()) { it.threadId to it.address })
        val view = view()
        return onCores(rows, quietly) { row ->
            val now = said[row.row]
            val saved = isSaved(row.address, view.contacts)
            val insight = if (row.outgoing) null else read(row.address, row.body, row.at, saved, now?.text ?: row.modelReading, zone = zones[row.fingerprint] ?: clock.zone)
            val people = known(row.threadId)
            val chat = if (row.source == Source.OUTBOX) row.chat else senders.chat(row.address, people.orEmpty())
            val next = if (people == null || (row.outgoing && !Senders.isOneChat(chat))) null else derive(row.with(now), insight, chat, view.sorter, view.fixes, null)
            Again(row, insight, saved, view, people, next, now)
        }
    }

    /** Removes rows. Their marks wait for the message to return, unless the user deleted it [forGood]. Call inside [change]. */
    suspend fun remove(rows: Collection<Long>, forGood: Boolean = false) {
        val touched = HashSet<String>()
        val shown = ArrayList<MessageRow>()
        for (part in rows.chunked(500)) {
            if (!forGood) messages.saveMarks(part)
            val chats = messages.conversationsOfRows(part)
            touched += chats
            if (chats.any(Senders::isGroup)) messages.byRows(part).filterTo(shown) { it.outgoing && it.source == Source.SMS && Senders.isGroup(it.conversation) }
            messages.deleteText(part)
            db.money().stored(part).forEach(money::touch)
            messages.deleteRows(part)
        }
        // Of one text to a group as single SMS the shown row went: another one is shown now.
        for (gone in shown) sameSending(gone).let { left ->
            if (left.all { it.conversation.startsWith(COPY) }) left.firstOrNull()?.let { messages.setPlace(it.row, gone.category, gone.conversation, gone.ruleWhy) }
        }
        money.settle()
        recount(touched)
    }

    /**
     * The rows of the text that went to several people as single SMS, the nearest in time first. Android may have given one of
     * them another time since then, so a hidden row belongs to the shown one that is nearest. [row] need not be here any more.
     */
    suspend fun sameSending(row: MessageRow): List<MessageRow> {
        fun hidden(m: MessageRow) = m.conversation.startsWith(COPY)
        val all = messages.sendings(row.chat, row.body, row.sim)
        val shown = (all + row).filterNot(::hidden).map { it.at }
        fun home(m: MessageRow) = shown.minByOrNull { abs(it - m.at) }
        return all.filter { home(it) == home(row) }.sortedBy { abs(it.at - row.at) }
    }

    /** Money and reminders of these rows, again. For corrections. Call inside [change]. */
    suspend fun facts(rows: List<MessageRow>) {
        val was = HashMap<Long, MoneyRow>()
        val recount = ArrayList<MessageRow>()
        rows.map { it.row }.chunked(500).forEach { part ->
            db.money().stored(part).forEach { money.touch(it); was[it.row] = it }
        }
        val entries = ArrayList<MoneyRow>()
        val none = ArrayList<Long>()
        for (row in rows) {
            val insight = insightOf(row.insight)
            val entry = money.entryOf(row, insight)
            if (entry == null) none += row.row else entries += entry.also(money::touch)
            // A learned rule can remove or restore entries on other accounts without a direct correction.
            // Another amount can leave a card open that this payment had paid.
            val old = was[row.row]
            if (old?.amount != entry?.amount || old?.incoming != entry?.incoming || money.fixes().of(row.fingerprint)?.notMoney == true) recount += row
            money.account(row, entry, insight)
            reminders.store(row, insight, entry, again = true)
        }
        none.chunked(500).forEach { db.money().remove(it) }
        if (entries.isNotEmpty()) db.money().put(entries)
        money.close()
        settleFacts()
        // Also when a backup supplies the correction after its message has already set the balance.
        money.recount(recount)
    }

    /** The model was late: joins its answer with a message that is here already. */
    suspend fun heard(source: Int, id: Long, said: Said) {
        val row = messages.byProvider(source, id)?.takeIf { !it.outgoing && it.model != said.model } ?: return
        val again = analyseRows(listOf(row), said = mapOf(row.row to said))
        change {
            replace(again)
            settleFacts()
            if (row.category != CategoryId.SPAM.value) logSpam(messages.byRows(listOf(row.row)))
        }
    }

    private fun MessageRow.with(said: Said?) = if (said == null) this else copy(model = said.model, modelReading = said.text)

    private fun rowOf(raw: RawMessage, address: String, fingerprint: Long, said: Said? = null) = MessageRow(
        source = raw.source, providerId = raw.id, threadId = raw.threadId, address = address, body = raw.body, subject = raw.subject,
        at = raw.at, sentAt = raw.sentAt, outgoing = raw.outgoing, state = raw.state.name, sim = raw.sim, read = raw.read,
        parts = partsText(raw.parts), waiting = raw.waiting, fingerprint = fingerprint, chat = "", conversation = "", category = "",
        model = said?.model ?: 0, modelReading = said?.text,
    )

    /** What [preview] found out. [insight] is not in [message], because nobody stores this row. [blocked] = the user blocked the sender. */
    class Preview(val chat: ConversationRow, val message: MessageRow, val insight: SmsInsight?, val blocked: Boolean)

    /**
     * The rows that [add] will make for an SMS that has just come in, so that its notification need not wait for them.
     * It writes nothing and waits for no other change, also not for a long first read. Null = this message is not the
     * newest of its chat, so only the index can say what the chat looks like.
     */
    suspend fun preview(raw: RawMessage, said: ModelReading? = null): Preview? {
        contacts.all()
        // Not kept: only a change may do that, or old rules could come back after the user changed them.
        val sorter = sorter ?: categories.sorter(settings.settings.value.spam.strictness) { senders.chat(it) }
        val chat = senders.chat(raw.address, listOf(raw.address))
        // The corrections are not kept either.
        val fixes = money.known ?: money.read()
        val insight = withContext(Dispatchers.Default) { read(raw.address, raw.body, raw.at, contacts.known(chat) != null, said?.let(::readingText), ahead = true) }
        val row = derive(rowOf(raw, raw.address, 0), insight, chat, sorter, fixes, null, store = false)
        val id = row.conversation
        val any = conversations.summary(id)
        val before = any?.takeIf { !it.binned }
        if (before != null && before.lastAt > raw.at) return null
        val state = user.state(id)
        val oneChat = Senders.isOneChat(chat)
        val movedTo = if (oneChat) state?.movedTo?.takeIf { categories.exists(it) } else null
        val place = Place(row.category, row.ruleWhy)
        val known = oneChat && movedTo == null && chats.isKnown(chat, place, any?.wrote == true)
        val last = when {
            movedTo != null -> row.copy(category = movedTo)
            known && row.category != CategoryId.PERSONAL.value -> row.copy(category = CategoryId.PERSONAL.value, ruleWhy = ChatRows.KNOWN_PERSON)
            else -> row
        }
        val people = listOf(raw.address)
        val back = state?.archivedAt?.let { !state.muted && raw.at > it } == true
        // Without the draft: nobody asks for it here, and it is a query.
        val shown = ConversationRow(
            id = id, sim = SimKey.ANY, binned = false, chat = chat, kind = ChatRows.kindOf(chat), category = last.category, lastRow = null, lastAt = raw.at, lastBinnedAt = null,
            unread = (before?.unread ?: 0) + 1, total = (before?.total ?: 0) + 1, brand = if (oneChat) null else senders.info(raw.address).name,
            senderIds = stringsText((people + stringsOf(before?.senderIds)).distinct()), participants = stringsText(people),
            archived = state?.archivedAt != null && !back, pinned = state?.pinned == true, muted = state?.muted ?: (any == null && chats.startsMuted(id, listOf(row.fallback))), hasDraft = false,
        )
        return Preview(shown, last, insight, sorter.isBlocked(chat, raw.address))
    }

    /** Fills every column that follows from the text, the sender and the user's rules. [ofCompany] = the category of a text to a company. [store] = false leaves out the text of the insight. */
    private fun derive(row: MessageRow, insight: SmsInsight?, chat: String, sorter: Sorter, fixes: MoneyBook.Fixes, ofCompany: String?, store: Boolean = true): MessageRow {
        val detail = insight?.detail
        val amount = when (detail) {
            is Detail.Transaction -> detail.amount
            is Detail.Bill -> detail.amount
            is Detail.Otp -> detail.amount
            else -> null
        }
        val read = row.copy(
            chat = chat, brandName = insight?.sender?.brand, kind = insight?.kind?.name, fallback = insight?.let { Sorter.fallback(it).value } ?: CategoryId.PERSONAL.value,
            confidence = insight?.confidence ?: 0f, insight = if (store) insight?.let(::insightText) else null, engine = engineVersion,
            amount = amount?.minor, currency = amount?.currency,
            hasCode = detail is Detail.Otp || (detail as? Detail.Parcel)?.deliveryCode != null, codeExpiresAt = (detail as? Detail.Otp)?.expiresAt,
            hasLink = insight?.links?.isNotEmpty() ?: ("http" in row.body), detail = detail?.let(::detailName), offerExpiresAt = (detail as? Detail.Offer)?.expiresAt,
        )
        val spend = money.spendOf(read, insight, fixes)
        val place = if (row.outgoing) Place(ofCompany ?: CategoryId.PERSONAL.value, null) else sorter.place(read.copy(spend = spend).sortInput())
        return read.copy(spend = spend, category = place.category, ruleWhy = place.why, conversation = Senders.conversation(chat, place.category))
    }

    private fun text(row: MessageRow) = MessageText(row.row, SearchText.normalise(if (row.subject == null) row.body else row.subject + " " + row.body), SearchText.normalise(row.address + " " + row.brandName.orEmpty()))

    /** A new message brings an archived chat back to the inbox, unless it is muted. */
    private suspend fun wake(rows: List<MessageRow>) {
        val newest = HashMap<String, Long>()
        for (row in rows) if (!row.outgoing && !row.binned) newest.merge(row.conversation, row.at, ::maxOf)
        for (part in newest.keys.chunked(500)) for (state in user.states(part)) {
            val archivedAt = state.archivedAt ?: continue
            if (!state.muted && newest.getValue(state.conversation) > archivedAt) user.put(state.copy(archivedAt = null))
        }
    }

    // ---- Sorting

    /** Applies the rules again to these messages. Returns how many moved. Call inside [change]. */
    suspend fun sortAgain(inputs: List<SortInput>): Int = Resort().also { it.sort(inputs) }.end()

    /** Many messages in parts, and their chats once at the end. */
    private inner class Resort {
        private val touched = HashSet<String>()
        private val changed = HashSet<String>()
        private var moved = 0

        suspend fun sort(inputs: List<SortInput>) {
            val sorter = sorter()
            val to = HashMap<Triple<String, String, String?>, MutableList<Long>>()
            for (m in inputs) {
                if (m.outgoing) continue
                val place = sorter.place(m)
                val conversation = Senders.conversation(m.chat, place.category)
                touched += m.conversation
                if (place.category == m.category && conversation == m.conversation && place.why == m.ruleWhy) continue
                to.getOrPut(Triple(place.category, conversation, place.why)) { ArrayList() } += m.row
                changed += m.conversation
                changed += conversation
                if (conversation != m.conversation) rename(m.conversation, conversation)
                moved++
            }
            for ((place, rows) in to) rows.chunked(500).forEach { messages.setPlaces(it, place.first, place.second, place.third) }
        }

        suspend fun end(): Int {
            chats.count(changed)
            recount(touched - changed)
            return moved
        }
    }

    /** With their groups: a blocked person is blocked there too. */
    suspend fun sortChats(chats: Collection<String>): Int =
        Resort().also { all -> (chats + chats.chunked(400).flatMap { messages.groupsOf(it) }).distinct().chunked(500).forEach { all.sort(messages.sortInputs(it)) } }.end()

    /** Every message, in pages, so that 100,000 of them never sit in memory together. */
    suspend fun sortAll() {
        val all = Resort()
        var after = 0L
        while (true) {
            val page = messages.sortInputs(after, 2_000)
            if (page.isEmpty()) break
            all.sort(page)
            after = page.last().row
        }
        all.end()
    }

    /** Messages whose place depends on how strict the spam filter is. */
    suspend fun sortDoubtful() { sortAgain(messages.sortInputsOfBadKinds()) }

    private fun rename(old: String, new: String) { if (old.isNotEmpty() && new.isNotEmpty() && old != new) renamed.getOrPut(old) { LinkedHashSet() }.run { remove(new); add(new) } }

    suspend fun logSpam(rows: List<MessageRow>) = rows.filter { it.category == CategoryId.SPAM.value }.forEach { user.put(SpamLogRow(it.conversation, clock.now())) }

    /**
     * What was in a locked chat stays locked, wherever it goes. The lock is stored before the change itself: nobody can
     * see the new chat without it, also not after the process ended in between. A lock too many does no harm.
     */
    private suspend fun lockMoved() {
        if (renamed.isEmpty()) return
        val locked = settings.loaded().lock.chats.mapTo(HashSet()) { it.value }
        val more = LinkedHashSet<String>()
        val next = ArrayDeque(renamed.keys.filter { it in locked })
        while (next.isNotEmpty()) for (to in renamed[next.removeFirst()].orEmpty()) if (to !in locked && more.add(to)) next += to
        if (more.isEmpty()) return
        // Not stored = the change does not happen, as with a database that has no room; who tries that again tries this again.
        try { settings.save { s -> s.copy(lock = s.lock.copy(chats = s.lock.chats + more.map(::ConversationId))) } } catch (e: IOException) { throw SQLException("the lock is not stored", e) }
    }

    /** A chat that is gone: its own settings go to the chats that took its messages, and nothing is left to lock under the old id. */
    private suspend fun followRenames(moves: Map<String, Set<String>>) {
        if (moves.isEmpty()) return
        val now = settings.settings.value
        val gone = moves.filterKeys { old -> (ConversationId(old) in now.chats || ConversationId(old) in now.lock.chats) && conversations.summary(old) == null }
        if (gone.isEmpty()) return
        settings.follow { s ->
            val chats = LinkedHashMap(s.chats)
            for ((old, new) in gone) chats.remove(ConversationId(old))?.let { own -> new.forEach { chats.putIfAbsent(ConversationId(it), own) } }
            s.copy(chats = chats, lock = s.lock.copy(chats = s.lock.chats.filterTo(HashSet()) { it.value !in gone }))
        }
    }

    companion object {
        /** In the meta table while reminders may be behind their messages. */
        private const val BEHIND = "behind"
        /** Marks rows that are not shown on their own. */
        const val COPY = "~"
        private const val DAY = 86_400_000L
        /** In the column `engine`: must be read again. */
        const val AGAIN = -1
        /** For so few messages a new process looks their threads up one by one. */
        private const val FEW = 20
        /** One core stays for the screen and one for the index itself. */
        private val CORES = (Runtime.getRuntime().availableProcessors() - 2).coerceIn(1, 6)
    }
}

internal fun MessageRow.sortInput() = SortInput(row, address, body, outgoing, chat, conversation, category, sim, kind, fallback, confidence, spend, ruleWhy, moved)

/** Names survive code shrinking because they are written out here. */
internal fun detailName(d: Detail): String = when (d) {
    is Detail.Otp -> "Otp"
    is Detail.Transaction -> "Transaction"
    is Detail.Bill -> "Bill"
    is Detail.Trip -> "Trip"
    is Detail.Event -> "Event"
    is Detail.Parcel -> "Parcel"
    is Detail.Offer -> "Offer"
    is Detail.Balance -> "Balance"
}

/** FNV-1a, 64 bits. Not for security: it only finds the same message again. */
object Fingerprint {
    fun of(outgoing: Boolean, address: String, at: Long, body: String): Long {
        var hash = -0x340d631b7bdddcdbL
        fun add(text: String) { for (c in text) { hash = (hash xor c.code.toLong()) * 0x100000001b3L } ; hash = (hash xor 0xFFFFL) * 0x100000001b3L }
        add(if (outgoing) "o" else "i"); add(address); add(at.toString()); add(body)
        return hash
    }
}
