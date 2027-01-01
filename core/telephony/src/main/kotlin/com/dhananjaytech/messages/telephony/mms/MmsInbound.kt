package com.dhananjaytech.messages.telephony.mms

import android.app.Activity
import com.dhananjaytech.messages.model.MmsWaiting
import com.dhananjaytech.messages.telephony.Arrival
import com.dhananjaytech.messages.telephony.Store
import com.dhananjaytech.messages.telephony.StoredRef
import com.dhananjaytech.messages.telephony.receive.ArrivalNotifier
import com.dhananjaytech.messages.telephony.receive.Entry
import com.dhananjaytech.messages.telephony.receive.Inbound
import com.dhananjaytech.messages.telephony.receive.IncomingKind
import com.dhananjaytech.messages.telephony.receive.IncomingSms
import com.dhananjaytech.messages.telephony.receive.Journal
import com.dhananjaytech.messages.telephony.receive.ReceivedTime
import com.dhananjaytech.messages.telephony.receive.Recovery
import com.dhananjaytech.messages.telephony.receive.SmsIntentReader
import com.dhananjaytech.messages.telephony.receive.Step
import com.dhananjaytech.messages.telephony.send.MmsReport
import com.dhananjaytech.messages.telephony.send.Radio
import com.dhananjaytech.messages.telephony.store.MmsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * The way of a picture message: announcement, a waiting row in Android's store, download, full message, answer to the
 * message centre. The user is told at the announcement, so a slow or failed download never hides a message.
 */
class MmsInbound(
    private val journal: Journal,
    private val store: MmsStore,
    private val files: MmsFiles,
    private val radio: Radio,
    private val notifier: ArrivalNotifier,
    private val index: suspend (StoredRef) -> Arrival?,
    private val changed: suspend (StoredRef) -> Unit,
    private val delivered: suspend (MmsReport) -> Unit,
    /** False = the picture waits for a tap: while roaming, or because the user wants it so. */
    private val mayDownload: suspend (sub: Int) -> Boolean?,
    private val ownNumber: suspend (sub: Int) -> String?,
    private val sameNumber: (String, String, Int) -> Boolean,
    private val recovery: Recovery,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val bootCount: () -> Int,
    private val isRoaming: (sub: Int) -> Boolean = { false },
    /** In the bin now. Null = nobody knows. */
    private val isBinned: suspend (StoredRef) -> Boolean? = { false },
) {
    private val lock = Mutex()
    private val showing = ConcurrentHashMap.newKeySet<Long>()
    private val waitingState = MutableStateFlow<Map<StoredRef, MmsWaiting>>(emptyMap())

    /** Picture messages whose content is not on the phone yet, for the chat. */
    val waiting: StateFlow<Map<StoredRef, MmsWaiting>> = waitingState.asStateFlow()

    /** A delivery report for a picture message that we sent. It came to the SIM [sub]. */
    suspend fun report(push: ByteArray, sub: Int) {
        val report = PduReader.read(push) as? DeliveryInd ?: return
        delivered(MmsReport(report.messageId, report.to.orEmpty(), sub, report.delivered))
    }

    suspend fun receive(added: Journal.Added) = detached { advance(added.entry.id, fresh = !added.duplicate) }

    suspend fun resume(entry: Entry) = detached { advance(entry.id, fresh = false) }

    /** Only a missing preference is reconsidered. A manual choice or an exhausted download stays put. */
    suspend fun settingsReady() {
        // Wait until an in-flight permission timeout has written its decision.
        val ids = lock.withLock { journal.awaitingSettings() }
        for (id in ids) detached { advance(id, fresh = false) }
    }

    /** Our disk is full. The announcement goes into Android's store, and "Download" can start from there. */
    suspend fun receiveWithoutJournal(sms: IncomingSms, push: ByteArray, now: Long): Unit = detached {
        val began = android.os.SystemClock.elapsedRealtime()
        val note = PduReader.read(push) as? NotificationInd ?: return@detached
        val entry = Entry(Inbound.NO_ID, IncomingKind.MMS, Step.RECEIVED, sms, ReceivedTime.alone(now, sms.sentAt), push, null, false, false, 0, 0, now)
        var shown = false
        repeat(STORE_TRIES) { round ->
            if (round > 0) delay(minOf(STORE_PAUSE, began + round * STORE_PAUSE - android.os.SystemClock.elapsedRealtime()))
            val storeId = runCatching { store.findWaiting(note, sms.sub, entry.receivedAt, sms.address) ?: store.insertWaiting(note, sms.address, entry.receivedAt, sms.sub) }.getOrNull()
            if (storeId != null) {
                tell(storeId)
                runCatching { notifier.waiting(entry.storedAs(storeId)) }
                return@detached
            }
            if (round == 0) shown = runCatching { notifier.plain(entry) }.getOrDefault(false)
            // As with an SMS: our disk may take it again before Android's store does.
            val added = recovery.keep { journal.add(sms, IncomingKind.MMS, push, entry.receivedAt, shown) } ?: return@repeat
            return@detached advance(added.entry.id, fresh = false)
        }
        notifier.lost()
    }

    /** Only an announcement that still belongs to this row can get its Download button back. */
    internal suspend fun restoreWaiting(storeId: Long, show: suspend (Entry) -> Unit) = lock.withLock {
        val entry = journal.byStoreId(IncomingKind.MMS, storeId) ?: return@withLock
        if (entry.step != Step.ON_DEMAND && entry.step != Step.SETTINGS && entry.step != Step.LOCAL) return@withLock
        if (journal.isDeleted(entry.id) || store.isRead(storeId) != false) return@withLock
        val note = note(entry) ?: return@withLock
        if (isWaiting(entry, note)) show(entry)
    }

    /** A local retry can finish synchronously. Only a running network request needs a progress label. */
    suspend fun downloadFromNotification(storeId: Long): Boolean =
        download(storeId) && journal.byStoreId(IncomingKind.MMS, storeId)?.step == Step.DOWNLOADING

    /** The user deleted these. It is noted on disk, because the end of a download may come much later. */
    suspend fun deleted(refs: List<StoredRef>) = note(refs) { if (isBinned(it) != false) true else null }

    /** Taken out of the bin again: when its row goes now, the message must come back. */
    suspend fun restored(refs: List<StoredRef>) = note(refs) { if (isBinned(it) != true) false else null }

    /** [isDeleted] looks at the bin of this moment, because the news of "Delete" and "Undo" can overtake each other. Null = no change. */
    private suspend fun note(refs: List<StoredRef>, isDeleted: suspend (StoredRef) -> Boolean?) {
        val rows = refs.filter { it.store == Store.MMS }.mapTo(HashSet()) { it.id }
        if (rows.isNotEmpty()) detached {
            lock.withLock {
                for (entry in journal.open()) if (entry.kind == IncomingKind.MMS && entry.storeId in rows) isDeleted(StoredRef(Store.MMS, entry.storeId!!))?.let { journal.setDeleted(entry.id, it) }
            }
        }
    }

    /**
     * The user deleted it, and its row is gone. Without the note the row went for another reason, and the message must come back.
     * [message] = the whole one is here: the message centre may forget it.
     */
    private fun isErased(entry: Entry, note: NotificationInd, message: RetrieveConf?): Boolean {
        if (entry.storeId == null || !journal.isDeleted(entry.id) || isWaiting(entry, note, message?.from ?: entry.sms.address)) return false
        if (message != null) conclude(entry, note, message) else files.file(name(entry)).delete()
        journal.done(entry.id)
        journal.setDeleted(entry.id, false)
        return true
    }

    /** The user tapped "Download". */
    suspend fun download(storeId: Long): Boolean = detached {
        var id = Inbound.NO_ID
        val found = lock.withLock {
            val entry = journal.byStoreId(IncomingKind.MMS, storeId) ?: runCatching { adopt(storeId) }.getOrNull() ?: return@withLock false
            id = entry.id
            if (entry.step == Step.STORED || entry.step == Step.DONE) return@withLock false
            // A second tap must not take the file away from the download that is running.
            if (entry.step == Step.DOWNLOADING && !isLost(entry)) return@withLock true
            val note = note(entry) ?: return@withLock false
            // Perhaps only Android's store refused it, and the picture is here already.
            finish(entry, note, closed = entry.step == Step.LOCAL) || entry.step != Step.LOCAL && start(entry, note)
        }
        if (found) show(id)
        found
    }

    /** A waiting message that is only in Android's store: our disk was full, or another app received it. */
    private fun adopt(storeId: Long): Entry? {
        val (note, sms) = store.waiting(storeId) ?: return null
        val id = journal.add(sms, IncomingKind.MMS, PduWriter.announcement(note), sms.sentAt).entry.id
        journal.setStoreId(id, storeId)
        return journal.entry(id)
    }

    suspend fun onDownloaded(entryId: Long, attempt: Int, code: Int) = detached {
        lock.withLock {
            val entry = journal.entry(entryId)?.takeIf { it.step == Step.DOWNLOADING || it.step == Step.ON_DEMAND } ?: return@withLock
            val note = note(entry) ?: return@withLock
            if (code == Activity.RESULT_OK && finish(entry, note, closed = attempt == entry.attempts)) return@withLock
            if (attempt == entry.attempts) stumbled(entry)
        }
        show(entryId)
    }

    private suspend fun advance(id: Long, fresh: Boolean) {
        lock.withLock { step(id, fresh) }
        show(id)
    }

    private suspend fun step(id: Long, fresh: Boolean) {
        val entry = journal.entry(id) ?: return
        if (entry.step == Step.DONE) return
        val note = note(entry)
        if (note == null) {
            // A delivery report from before the first unlock. Another push cannot be here.
            entry.push?.let { report(it, entry.sms.sub) }
            return journal.done(id).let { }
        }
        if (entry.step == Step.RECEIVED || entry.step == Step.SETTINGS || entry.step == Step.ON_DEMAND) if (runCatching { isErased(entry, note, null) }.getOrDefault(false)) return
        when (entry.step) {
            Step.RECEIVED -> {
                if (entry.storeId == null && isKnown(entry, note)) return journal.done(id).let { }
                val storeId = entry.storeId ?: runCatching {
                    (if (fresh) null else store.findWaiting(note, entry.sms.sub, entry.receivedAt, entry.sms.address, isTaken = othersThan(entry))) ?: store.insertWaiting(note, entry.sms.address, entry.receivedAt, entry.sms.sub)
                }.getOrNull()
                storeId?.let { journal.setStoreId(id, it) }
                if (!entry.shown && runCatching { notifier.plain(storeId?.let(entry::storedAs) ?: entry) }.getOrDefault(false)) {
                    journal.shown(id)
                    // The download may take long, and a sound that waits for the name of the sender may not.
                    scope.launch { delay(Inbound.OVERDUE); runCatching { notifier.overdue(entry) } }
                }
                if (storeId == null) { journal.attempt(id); return }
                tell(storeId)
                val stored = journal.entry(id) ?: return
                decide(stored, note)
            }
            // The file may be complete although the result never reached us.
            Step.DOWNLOADING -> if (!finish(entry, note, closed = false) && isLost(entry)) {
                if (entry.attempts < DOWNLOAD_ATTEMPTS) decide(entry, note) else wait(entry, note)
            }
            Step.SETTINGS -> decide(entry, note)
            Step.LOCAL -> finish(entry, note, closed = true)
            // Killed before the message centre had its answer.
            Step.STORED -> files.file(name(entry)).takeIf { it.exists() }?.let { conclude(entry, note, read(entry)) }
            Step.ON_DEMAND, Step.DONE -> Unit
        }
    }

    private suspend fun decide(entry: Entry, note: NotificationInd) {
        when (withTimeoutOrNull(SETTINGS_TIME) { runCatching { mayDownload(entry.sms.sub) }.getOrNull() }) {
            true -> start(entry, note)
            false -> wait(entry, note)
            null -> {
                journal.setStep(entry.id, Step.SETTINGS)
                runCatching { notifier.waiting(entry) }
            }
        }
    }

    /** The centre may change the transaction id when it repeats a waiting announcement from the same sender. */
    private fun isKnown(entry: Entry, note: NotificationInd) = runCatching {
        journal.open().any {
            it.id != entry.id && it.kind == IncomingKind.MMS && it.storeId != null && it.sms.sub == entry.sms.sub &&
                it.sms.address == entry.sms.address && note(it)?.contentLocation == note.contentLocation
        }
    }.getOrDefault(false)

    /** Android answers a download within minutes. After a restart of the phone the answer never comes. */
    private fun isLost(entry: Entry) = entry.boot != bootCount() || now() - entry.touchedAt !in 0..PATIENCE

    private suspend fun start(entry: Entry, note: NotificationInd): Boolean {
        if (!store.isOurs()) return false
        val file = files.file(name(entry))
        file.delete()
        file.createNewFile()
        journal.downloading(entry.id)
        // Before Android gets the job: if the app is killed now, the alarm looks after it.
        recovery.settle()
        noteWaiting()
        val attempt = journal.entry(entry.id)?.attempts ?: return false
        val started = runCatching { check(store.isOurs()); radio.download(entry.sms.sub, note.contentLocation, files.uri(file), entry.id, attempt) }.isSuccess
        if (!started) journal.entry(entry.id)?.let { stumbled(it) }
        return started
    }

    /** Tries again after a pause; after some tries the message waits for the user's tap. */
    private suspend fun stumbled(entry: Entry) {
        files.file(name(entry)).delete()
        if (entry.attempts < DOWNLOAD_ATTEMPTS) journal.setStep(entry.id, Step.RECEIVED) else wait(entry, note(entry))
    }

    private suspend fun wait(entry: Entry, note: NotificationInd?) {
        val told = runCatching { notifier.waiting(entry) }.isSuccess || entry.shown
        // Nobody knows about this message yet, so it must not go to rest: the alarm comes back to it.
        if (!told) { journal.setStep(entry.id, Step.RECEIVED); journal.attempt(entry.id); return }
        journal.setStep(entry.id, Step.ON_DEMAND)
        if (note != null) entry.storeId?.let { runCatching { if (isWaiting(entry, note)) store.setStatus(it, note, STATUS_DEFERRED) } }
        // Else the message centre announces it again and again. Not while roaming: the answer costs data too.
        if (note != null && entry.attempts <= DOWNLOAD_ATTEMPTS && !isRoaming(entry.sms.sub)) runCatching { answer(entry, PduWriter.received(note.transactionId, deferred = true)) }
    }

    /**
     * False when there is no complete message in the file. [closed] = Android says that this download is finished.
     * An envelope says how many parts it has, and every one must be there, whatever Android says: after our answer the
     * message centre deletes the message. After a manual attempt keep useful fragments alongside Retry, without
     * acknowledging them. A single file does not say how long it is.
     */
    private suspend fun finish(entry: Entry, note: NotificationInd, closed: Boolean): Boolean {
        val message = read(entry) ?: return false
        if (message.status != null && message.status != OK && message.parts.isEmpty()) return false
        val isEnvelope = message.contentType.contains("multipart", ignoreCase = true)
        val partial = isEnvelope && !message.whole
        if (partial && (!closed || entry.attempts <= DOWNLOAD_ATTEMPTS || message.parts.none { !it.mime.equals(SMIL, true) && it.data.isNotEmpty() })) return false
        if (!isEnvelope && !closed) return false
        val original = entry.storeId ?: return false
        val subject = message.subject ?: note.subject
        val from = message.from ?: entry.sms.address
        var row = original
        if (runCatching { !store.isFinished(original, note, entry.sms.sub, entry.receivedAt, message, from, subject) && isErased(entry, note, message.takeIf { !partial }) }.getOrDefault(false)) return true
        // It is in the bin and can still come out of it, so the file stays with us. In the bin it would become another message, which nobody deleted.
        if (journal.isDeleted(entry.id) && isBinned(StoredRef(Store.MMS, original)) == true) {
            journal.setStep(entry.id, Step.LOCAL)
            journal.attempt(entry.id)
            return true
        }
        runCatching {
            if (!partial && store.isFinished(original, note, entry.sms.sub, entry.receivedAt, message, from, subject)) {
                check(journal.stored(entry.id, original))
            } else if (!partial && store.isRepeat(message, original, entry.sms.sub, subject)) {
                if (isWaiting(entry, note, from)) check(store.deleteWaiting(original, note) || !isWaiting(entry, note, from))
                journal.done(entry.id)
                runCatching { notifier.repeated(entry) }
            } else {
                val others = others(message, entry.sms.sub)
                val thread = store.threadId(setOf(from) + others)
                if (!isWaiting(entry, note, from)) {
                    // Android can give our old row number to a different message while the download runs.
                    row = store.findWaiting(note, entry.sms.sub, entry.receivedAt, entry.sms.address, from, isTaken = othersThan(entry))
                        ?: store.insertWaiting(note, entry.sms.address, entry.receivedAt, entry.sms.sub)
                    check(journal.setStoreId(entry.id, row, previous = original))
                }
                store.complete(row, note, message, from, others, thread, partial, subject)
                if (partial) {
                    wait(entry.storedAs(row), null)
                    tell(row)
                    return true
                }
                check(journal.stored(entry.id, row))
            }
        }.onFailure { if (partial) wait(entry.storedAs(row), null) else later(entry); return true }
        conclude(entry, note, message)
        return true
    }

    /** The rows of the other announcements that are still open. */
    private fun othersThan(entry: Entry): (Long) -> Boolean {
        val taken = journal.open().mapNotNullTo(HashSet()) { other -> other.storeId.takeIf { other.kind == IncomingKind.MMS && other.id != entry.id } }
        return taken::contains
    }

    private fun isWaiting(entry: Entry, note: NotificationInd, downloaded: String? = null) =
        store.findWaiting(note, entry.sms.sub, entry.receivedAt, entry.sms.address, downloaded, id = entry.storeId!!) != null

    private suspend fun later(entry: Entry) {
        journal.setStep(entry.id, Step.LOCAL)
        journal.attempt(entry.id)
        if (entry.attempts + 1 == Journal.STORE_ATTEMPTS) runCatching { notifier.waiting(entry) }
    }

    private fun read(entry: Entry): RetrieveConf? =
        files.file(name(entry)).takeIf { it.length() in 1..MAX_FILE }?.let { runCatching { it.readBytes() }.getOrNull() }?.let(PduReader::read) as? RetrieveConf

    /** Android's store has the message: the message centre may forget it, and so may we. */
    private fun conclude(entry: Entry, note: NotificationInd, message: RetrieveConf?) {
        runCatching { answer(entry, if (entry.attempts <= 1) PduWriter.received(note.transactionId) else PduWriter.acknowledged(message?.transactionId ?: note.transactionId)) }
        files.file(name(entry)).delete()
        if (journal.isDeleted(entry.id)) journal.setDeleted(entry.id, false)
        journal.sortFresh(entry.id)
    }

    /** Sorts and shows a stored message. Without the lock: sorting may take long, and other messages go on. */
    private suspend fun show(id: Long) {
        if (!showing.add(id)) return
        try {
            val entry = journal.entry(id)?.takeIf { it.step == Step.STORED } ?: return
            val storeId = entry.storeId ?: return
            val arrival = withTimeoutOrNull(SORT_LIMIT) { runCatching { index(StoredRef(Store.MMS, storeId)) }.getOrNull() }
            val read = runCatching { store.isRead(storeId) != false }.getOrDefault(false)
            val sorted = !read && arrival != null && runCatching { notifier.sorted(entry, arrival, improves = entry.shown) }.isSuccess
            var told = read || sorted || entry.shown
            if (!told) runCatching { notifier.plain(entry) }.onSuccess { told = true; if (it) journal.shown(id) }
            if (!read && !sorted) runCatching { notifier.overdue(entry) }
            // Not shown: again and again. Shown but not sorted: some more tries; the index also finds it by itself later.
            if (read || sorted || told && entry.attempts >= SORT_ATTEMPTS) journal.done(id) else journal.attempt(id)
        } finally {
            showing.remove(id)
        }
    }

    /**
     * Everybody in the group except the sender and us. Many SIMs do not know their own number. With one recipient it
     * is ours anyway; with more, our own number then stays in the list, because leaving out a real person is worse.
     */
    private suspend fun others(message: RetrieveConf, sub: Int): List<String> {
        val all = (message.to + message.cc).distinct()
        if (all.size <= 1) return emptyList()
        val own = ownNumber(sub)
        return all.filter { (own == null || !sameNumber(it, own, sub)) && (message.from == null || !sameNumber(it, message.from, sub)) }
    }

    private fun answer(entry: Entry, pdu: ByteArray) = if (!store.isOurs()) Unit else radio.sendMmsAnswer(entry.sms.sub, files.uri(files.write("answer-${entry.id}-${now()}.pdu", pdu)))

    private suspend fun tell(storeId: Long) { withTimeoutOrNull(3_000) { runCatching { changed(StoredRef(Store.MMS, storeId)) } } }

    private fun note(entry: Entry) = entry.push?.let(PduReader::read) as? NotificationInd

    private fun name(entry: Entry) = "in-${entry.id}.pdu"

    private suspend fun <T> detached(block: suspend () -> T): T = scope.async { block().also { recovery.settle(); noteWaiting() } }.await()

    /** Brings [waiting] up to date with the disk. */
    fun noteWaiting() {
        val open = runCatching { journal.open() }.getOrNull() ?: return
        waitingState.value = open.filter { it.kind == IncomingKind.MMS && it.storeId != null && it.step != Step.STORED }.associate { entry ->
            val note = note(entry)
            StoredRef(Store.MMS, entry.storeId!!) to MmsWaiting(
                sizeBytes = note?.sizeBytes?.takeIf { it > 0 },
                expiresAt = note?.expiry?.takeUnless { entry.step == Step.LOCAL }?.let { if (note.expiryIsRelative) entry.receivedAt + it * 1_000 else it * 1_000 },
                // Between two tries it goes on by itself, so it is still "downloading" for the user.
                downloading = entry.step == Step.DOWNLOADING || entry.step == Step.RECEIVED,
                failed = entry.step == Step.LOCAL || entry.step == Step.ON_DEMAND && entry.attempts > 0,
                local = entry.step == Step.LOCAL,
            )
        }
    }

    companion object {
        /** The announcement of a picture message. Null = the push is something else. [unknown] = the sender when it names none. */
        fun announcement(push: ByteArray, sub: Int, now: Long, unknown: String): IncomingSms? {
            val note = PduReader.read(push) as? NotificationInd ?: return null
            return IncomingSms(
                identity = identity(note, sub), address = note.from ?: unknown,
                body = "", sentAt = now, sub = sub,
            )
        }

        /** A delivery report, as the journal keeps it until the first unlock. Null = the push is something else. */
        fun heldReport(push: ByteArray, sub: Int, now: Long): IncomingSms? =
            if (PduReader.type(push) == MessageType.DELIVERY_IND) IncomingSms(SmsIntentReader.identity(listOf(push), sub), "", "", sentAt = now, sub = sub) else null

        /** An announcement that cannot be read. Null = the push is something else, such as a delivery report. */
        fun unreadable(push: ByteArray, sub: Int, now: Long, text: String, unknown: String): IncomingSms? {
            val type = PduReader.type(push)
            if (type != null && type != MessageType.NOTIFICATION_IND) return null
            return IncomingSms(SmsIntentReader.identity(listOf(push), sub), unknown, text, sentAt = now, sub = sub)
        }

        private const val OK = 128
        private const val MAX_FILE = 16L * 1024 * 1024
        private const val STORE_TRIES = 3
        private const val STORE_PAUSE = 2_000L
        private const val STATUS_DEFERRED = 131
        private const val DOWNLOAD_ATTEMPTS = 4
        private const val SORT_ATTEMPTS = 8
        private const val PATIENCE = 15 * 60_000L
        private const val SORT_LIMIT = 60_000L
        private const val SETTINGS_TIME = 2_000L
    }
}

/** Names one announcement on one SIM. */
internal fun identity(note: NotificationInd, sub: Int) = "mms:${note.contentLocation}:${note.transactionId}:$sub"
