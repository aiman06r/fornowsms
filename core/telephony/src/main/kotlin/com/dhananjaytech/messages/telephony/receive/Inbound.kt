package com.dhananjaytech.messages.telephony.receive

import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.ModelReading
import com.dhananjaytech.messages.telephony.Arrival
import com.dhananjaytech.messages.telephony.Store
import com.dhananjaytech.messages.telephony.StoredRef
import com.dhananjaytech.messages.telephony.store.SmsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/** Shows received messages. Every call replaces what the same message showed before. */
interface ArrivalNotifier {
    /** Neither Android nor the journal could keep the message. */
    fun lost() = Unit

    /** Not sorted (yet): sender and text only. False = the user wants nothing from this sender, or no notifications, so nothing is shown. */
    suspend fun plain(entry: Entry): Boolean
    /**
     * [improves] = [plain] was shown for this message, so it makes no second sound. False = nothing is on the screen, and
     * that is right. An error = Android did not show it.
     */
    suspend fun sorted(entry: Entry, arrival: Arrival, improves: Boolean): Boolean
    /** Still not sorted some seconds after [plain]. If that made no sound because nobody could say who the sender is, it does now. */
    suspend fun overdue(entry: Entry) = Unit
    /** What is on the screen for this message, also from before a kill: true = sorted, false = [plain], null = nothing. */
    suspend fun find(entry: Entry): Boolean? = null
    /** A picture message that is downloaded only when the user asks. */
    suspend fun waiting(entry: Entry)
    /** Only the downloaded content proved this was a repeat. Remove its waiting notice. */
    suspend fun repeated(entry: Entry) = Unit
    /**
     * The AI model answered after [sorted] had shown [before]. Changes what is on the screen only when the category, the
     * layout, the scam warning or "Hide codes" on the lock screen is another one, and without a sound. [again] = what the index says about another message.
     */
    suspend fun corrected(entry: Entry, before: Arrival, after: Arrival, again: suspend (StoredRef) -> Arrival?) = Unit
}

/** One alarm that starts the app again when it was killed in the middle of the work. */
interface RecoveryAlarm {
    /** [failures] = how often in a row our disk refused; the alarm carries it over a kill. */
    fun arm(delayMs: Long, failures: Int = 0)
    fun disarm()
}

/** Leaves the alarm on while something is unfinished. The pause grows with the number of attempts. */
class Recovery(
    private val journal: Journal,
    private val alarm: RecoveryAlarm,
    /** Messages from before the first unlock that the journal has not got yet. */
    private val isWaiting: () -> Boolean = { false },
) {
    private var failures = 0

    /** [failuresBefore] = what the alarm says about earlier processes. */
    fun settle(failuresBefore: Int = 0): Unit = synchronized(LOCK) {
        val before = deliveries.get()
        try { schedule(failuresBefore) } finally {
            // An append racing this scan must keep its wake, even if we just disarmed it.
            if (before != deliveries.get()) alarm.arm(FIRST)
        }
    }

    private fun schedule(failuresBefore: Int) {
        failures = maxOf(failures, failuresBefore)
        val open = runCatching { journal.recovery() }.getOrNull() ?: return refused()
        val pause = open.minOfOrNull { it.second }
        // On a full disk the attempts cannot be counted, so their pause would never grow.
        if (pause != null && !journal.isWritable(open.first().first)) return refused()
        if (isWaiting()) return refused(atMost = pause)
        failures = 0
        if (pause == null) alarm.disarm() else alarm.arm(pause)
    }

    /** [note] for a message that the disk refused before. */
    fun keep(add: () -> Journal.Added): Journal.Added? = note(alarm, add)

    private fun refused(atMost: Long? = null) = alarm.arm(minOf(REFUSED[failures.coerceAtMost(REFUSED.lastIndex)], atMost ?: Long.MAX_VALUE), ++failures)

    companion object {
        const val FIRST = 10_000L
        /** The disk is full or broken: that takes longer. */
        private val REFUSED = longArrayOf(FIRST, 60_000, 600_000, 3_600_000)
        /** One for the process, because the receivers work before the rest of the app exists. */
        private val LOCK = Any()
        private val deliveries = java.util.concurrent.atomic.AtomicLong()

        /**
         * Append immediately, even during a recovery scan. An alarm refusal cannot undo the write.
         */
        fun note(alarm: RecoveryAlarm, add: () -> Journal.Added): Journal.Added? = runCatching(add).getOrNull()?.also {
            deliveries.incrementAndGet()
            runCatching { alarm.arm(FIRST) }
        }
    }
}

/** The times of one message in milliseconds since [begin], for one line in the log. Never a word of the message. */
class Trace(private val begin: Long = SystemClock.elapsedRealtime()) {
    private val steps = StringBuffer()

    fun step(name: String) { steps.append(name).append(' ').append(SystemClock.elapsedRealtime() - begin).append(", ") }

    fun end() {
        Log.i("SmsArrival", "ms after onReceive: ${steps}process age ${begin - Process.getStartElapsedRealtime()}")
    }

    /** As [ArrivalNotifier] answers it. Null = it failed. */
    fun shown(isOn: Boolean?) = step(when (isOn) { true -> "shown"; false -> "no notification"; null -> "notification failed" })

    /** The model's answer came after all of that. */
    fun late() { Log.i("SmsArrival", "ms after onReceive: late model finished ${SystemClock.elapsedRealtime() - begin}") }
}

/** The small AI model beside the rules, and what to do with its answer; see `TelephonyPorts`. */
class Model(
    /** Blocks, may be slow, and may throw. Null = it could not read the message. "No code" is an answer. */
    val read: (IncomingSms) -> ModelReading?,
    val preview: suspend (Entry, ModelReading) -> ((StoredRef) -> Arrival)?,
    val index: suspend (StoredRef, ModelReading) -> Arrival?,
)

/** One message that the model reads now. A call into the model cannot be stopped, so only the waiting has an end. */
private class Question(val answer: Deferred<ModelReading?>) {
    private val begin = System.nanoTime()
    /** In milliseconds. */
    val age: Long get() = (System.nanoTime() - begin) / 1_000_000

    /** Null = the model has not answered yet, or it failed. */
    suspend fun ready(): ModelReading? = if (answer.isCompleted) answer.await() else null
    suspend fun inTime(): ModelReading? = ready() ?: withTimeoutOrNull(Inbound.MODEL_WAIT - age) { answer.await() }
}

/**
 * The way of a received SMS: our journal, Android's store, sorting, notification, index. The journal remembers each step,
 * so after a crash or a kill [resume] continues at the right one: nothing is lost and nothing is stored twice.
 */
class Inbound(
    private val journal: Journal,
    private val store: SmsStore,
    private val notifier: ArrivalNotifier,
    private val index: suspend (StoredRef) -> Arrival?,
    private val recovery: Recovery,
    private val scope: CoroutineScope,
    /** Continues a picture message; see MmsInbound. */
    private val mms: suspend (Entry) -> Unit = {},
    /**
     * Sorts from sender and text alone, before the index has the message; the answer waits for its row in Android's
     * store. Null = only [index] can.
     */
    private val preview: suspend (Entry) -> ((StoredRef) -> Arrival)? = { null },
    /** Null = the rules decide alone, and nothing waits. */
    private val model: Model? = null,
    /** How long sorting may take before the message is shown without it. */
    private val plainAfter: () -> Long = { PLAIN_AFTER },
) {
    /** [out] ends when the sorted notification is out, or with the job. */
    private class Work(val job: Job, val out: CompletableJob)

    private val running = ConcurrentHashMap<Long, Work>()
    /** Unfinished messages that this process has shown, for the case that our disk does not take the note. */
    private val onScreen = ConcurrentHashMap.newKeySet<Long>()
    /** Not the threads of all other work: a model that hangs may only stop itself. */
    private val readers = Dispatchers.IO.limitedParallelism(4)

    /**
     * Returns when the message is finished or the receiver's time is nearly over. The work itself goes on. Until this returns,
     * Android holds back the next SMS, and this one from the apps that fill in codes. So a slow index gets only a moment
     * after the sorted notification; if the app is killed then, the alarm comes back to it.
     */
    suspend fun receive(added: Journal.Added, trace: Trace = Trace()) {
        val work = start(added.entry, trace)
        withTimeoutOrNull(RECEIVER_TIME) {
            work.out.join()
            withTimeoutOrNull(INDEX_TIME) { work.job.join() }
        }
        recovery.settle()
    }

    /**
     * Full disk or a broken journal: Android's store and the notification still get their chance. The model is not asked:
     * nobody would know that it was the model that ended the app.
     */
    suspend fun receiveWithoutJournal(sms: IncomingSms, now: Long, trace: Trace = Trace()) {
        val began = SystemClock.elapsedRealtime()
        val entry = Entry(NO_ID, IncomingKind.SMS, Step.RECEIVED, sms, ReceivedTime.alone(now, sms.sentAt), null, null, false, false, 0, 0, now)
        // Nothing else holds the message yet: no other work before the store has it.
        val stored = attempt { store.insertIncoming(sms, entry.receivedAt) }
        trace.step(if (stored != null) "stored" else "store failed")
        val ready = stored?.let(entry::storedAs) ?: entry
        var early = false
        val arrival = stored?.let { id ->
            val ref = StoredRef(Store.SMS, id)
            withTimeoutOrNull(plainAfter()) { attempt { preview(ready) }?.invoke(ref)?.takeUnless { it.needsBillCheck() }?.also { early = true } ?: attempt { index(ref) } }?.readBy(null)
        }
        val shown = arrival?.let { attempt { notifier.sorted(ready, it, improves = false) } } ?: attempt { notifier.plain(ready) }
        trace.shown(shown)
        var found = arrival.takeIf { !early }
        if (stored != null && early) found = attempt { index(StoredRef(Store.SMS, stored)) }
        // Android's store refused too. Nothing else holds the message, so the rest of the receiver's time goes into more tries.
        var saved = stored != null
        if (!saved) for (round in 1..LAST_TRIES) {
            // Time spent waiting for the first alert also counts against the receiver's deadline.
            delay(minOf(LAST_PAUSE, began + round * LAST_PAUSE - SystemClock.elapsedRealtime()))
            val row = attempt { store.findIncoming(sms, entry.receivedAt) ?: store.insertIncoming(sms, entry.receivedAt) }
            if (row == null) {
                // Our disk may take it again before Android's store does. With the journal the tries do not end with this process.
                val added = recovery.keep { journal.add(sms, at = entry.receivedAt, shown = shown == true) } ?: continue
                return receive(added, trace)
            }
            saved = true
            trace.step("stored")
            found = attempt { index(StoredRef(Store.SMS, row)) }
            // From here on it goes when the message is read.
            found?.let { attempt { notifier.sorted(entry.storedAs(row), it.readBy(null), improves = shown == true) } }
            break
        }
        if (!saved) notifier.lost()
        else if (arrival == null && found == null) attempt { notifier.overdue(ready) }
        trace.step(if (found != null) "indexed" else "index failed")
        trace.end()
    }

    /** At the start of the app, after a crash, or from the recovery alarm: finishes everything that is open. */
    suspend fun resume(failuresBefore: Int = 0) {
        val open = attempt { journal.open() }.orEmpty()
        val jobs = open.map { entry -> if (entry.kind == IncomingKind.SMS) start(entry).job else scope.launch { attempt { mms(entry) } } }
        withTimeoutOrNull(RECEIVER_TIME) { jobs.forEach { it.join() } }
        attempt { journal.purge() }
        recovery.settle(failuresBefore)
    }

    private fun start(entry: Entry, trace: Trace? = null): Work = synchronized(running) {
        running[entry.id]?.takeIf { it.job.isActive } ?: Job().let { out -> Work(scope.launch { run(entry, trace ?: Trace(), out) }, out) }.also { work ->
            running[entry.id] = work
            work.job.invokeOnCompletion { running.remove(entry.id, work); work.out.complete() }
        }
    }

    private suspend fun run(given: Entry, trace: Trace, out: CompletableJob): Unit = coroutineScope {
        val id = given.id
        // Also when the start of the app finds the message before its receiver comes to it.
        val fresh = journal.isUntouched(id)
        var entry = (if (fresh) given else journal.entry(id)) ?: return@coroutineScope
        if (entry.step == Step.DONE) return@coroutineScope
        var shown = entry.shown
        /** Shown, or the user wants nothing from this sender. */
        var told = shown
        var sorted = entry.sorted
        // Shown by an earlier attempt that was killed, or whose note our disk refused.
        if (!fresh && !sorted) (attempt { notifier.find(entry) } ?: false.takeIf { id in onScreen })?.let { isSorted ->
            shown = true
            told = true
            sorted = isSorted
            attempt { if (isSorted) journal.sorted(id) else journal.shown(id) }
        }
        suspend fun showPlain() {
            if (told) return
            val isOn = attempt { notifier.plain(entry) }
            trace.shown(isOn)
            shown = isOn ?: return
            told = true
            if (!shown) return
            onScreen += id
            attempt { journal.shown(id) }
            // In its own job: this one may be finished by then.
            scope.launch { delay(OVERDUE); attempt { notifier.overdue(entry) } }
        }
        /** Read or deleted since the message came, so nothing comes back. */
        suspend fun isSeen() = !fresh && !sorted && entry.storeId?.let { row -> attempt { store.isRead(row) ?: true } } == true
        var seen = false
        // The store or the sorting may hang: the user still sees the message after a moment. If an earlier attempt died
        // before it showed anything, sorting may be what killed it, so the message is shown first.
        val first = entry.attempts == 0
        val impatient = launch {
            delay(plainAfter())
            // Not in half: a notification that is out has rung, and the sorted one must know that.
            withContext(NonCancellable) { showPlain() }
        }

        attempt { journal.attempt(id) }
        // At the same time as the store: the message is safe in the journal, and the attempt is counted.
        val early = if (fresh && first) entry.let { async { attempt { withTimeoutOrNull(PREVIEW_LIMIT) { preview(it) } }.also { trace.step(if (it != null) "sorted" else "no preview") } } } else null
        // Only at the first try: a crash inside the model must not happen again with the same message.
        val question = if (early != null && entry.sms.body.isNotBlank()) model?.let { ask(it, entry, trace) } else null
        val storeId = entry.storeId ?: attempt { save(entry, fresh) }
        if (storeId != null) entry = entry.storedAs(storeId)
        trace.step(if (storeId != null) "stored" else "store failed")
        // Only now: the notification must know its row, or it would stay when the message is read.
        if (!first) {
            impatient.cancelAndJoin()
            seen = isSeen()
            if (!seen) showPlain()
        }
        // Without a row the index cannot have the message either: it is shown plain and all of this is tried again.
        if (storeId == null) early?.cancel()
        var soon = if (storeId != null) early?.await()?.invoke(StoredRef(Store.SMS, storeId)) else null
        var reading: ModelReading? = null
        if (soon != null) {
            if (question != null && !soon.isSureCode && !soon.isFromContact) {
                val answer = question.inTime()
                if (answer != null) soon = attempt { model!!.preview(entry, answer) }?.invoke(StoredRef(Store.SMS, storeId!!)) ?: soon
                reading = answer
            }
            if (soon.needsBillCheck()) soon = null
        }
        if (soon != null) {
            soon = soon.readBy(reading)
            impatient.cancelAndJoin()
            val isOn = attempt { notifier.sorted(entry, soon, improves = shown) }
            trace.shown(isOn)
            if (isOn == null) showPlain() else {
                told = true
                sorted = true
                onScreen += id
                attempt { journal.sorted(id) }
                out.complete()
            }
        }
        val sort = storeId != null && entry.attempts < SORT_ATTEMPTS
        val before = soon.takeIf { sorted && question != null && reading == null }
        // The notification is out, so the index may wait for the rest of the model's time: it then writes once.
        if (reading == null) reading = if (soon != null) question?.inTime() else question?.ready()
        val arrival = (if (sort) withTimeoutOrNull(SORT_LIMIT) { index(StoredRef(Store.SMS, storeId), reading) } else null)?.readBy(reading)

        // The answer came while the notification of the rules went out.
        if (before != null && reading != null && arrival != null) correct(question!!, entry, before, arrival)

        impatient.cancelAndJoin()
        seen = seen || isSeen()
        if (!seen && !sorted) {
            val isOn = arrival?.let { attempt { notifier.sorted(entry, it, improves = shown) } }
            if (arrival != null) trace.shown(isOn)
            if (isOn != null) { told = true; onScreen += id } else showPlain()
            if (arrival == null && shown) attempt { notifier.overdue(entry) }
        }
        // Not shown: the alarm tries again, for as long as it takes. Not sorted: some more tries; the index also finds
        // the message by itself later.
        if (seen || told && (arrival != null || storeId != null && !sort)) { journal.done(id); onScreen -= id }
        trace.step(if (arrival != null) "indexed" else "index failed")
        trace.end()
        // Outside of this job: Android holds the next SMS back until the receiver of this one is finished.
        if (question != null && reading == null && storeId != null) scope.launch { late(question, entry, soon ?: arrival, trace) }
    }

    private fun ask(model: Model, entry: Entry, trace: Trace) = Question(scope.async(readers) { runCatching { model.read(entry.sms) }.getOrNull().also { trace.step("model") } })

    /** A possible code stays hidden also in builds without a model. */
    private fun Arrival.readBy(reading: ModelReading?) = if (reading == null) unanswered() else this

    /** Only the index can tell if this bill belongs to an ignored reminder. */
    private fun Arrival.needsBillCheck() = (message.insight?.detail as? Detail.Bill)?.paid == false

    /** A reading that cannot be used never keeps a message out of the index. */
    private suspend fun index(ref: StoredRef, reading: ModelReading?): Arrival? =
        (if (reading != null && model != null) attempt { model.index(ref, reading) } else null) ?: attempt { index(ref) }

    private suspend fun late(question: Question, entry: Entry, before: Arrival?, trace: Trace) {
        val reading = question.answer.await() ?: return
        val after = withTimeoutOrNull(SORT_LIMIT) { attempt { model!!.index(StoredRef(Store.SMS, entry.storeId!!), reading) } }
        if (before != null && after != null) correct(question, entry, before, after)
        trace.late()
    }

    private suspend fun correct(question: Question, entry: Entry, before: Arrival, after: Arrival) {
        if (!before.isSureCode && question.age < MODEL_LATE) attempt { notifier.corrected(entry, before, after) { ref -> attempt { index(ref) } } }
    }

    private fun save(entry: Entry, fresh: Boolean): Long {
        val before = if (fresh) null else store.findIncoming(entry.sms, entry.receivedAt)
        val row = before ?: store.insertIncoming(entry.sms, entry.receivedAt)
        if (journal.stored(entry.id, row)) return row
        // Two parts of the app stored the same message in the same moment. The first one counts.
        val other = journal.entry(entry.id)?.storeId ?: return row
        runCatching { store.delete(row) }
        return other
    }

    private suspend fun <T : Any> attempt(block: suspend () -> T?): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }

    companion object {
        const val NO_ID = 0L
        /** Usual sorting takes some milliseconds. After this the message is shown without it. */
        const val PLAIN_AFTER = 1_000L
        /** The app has just started: the index opens and the reading engine loads first. */
        const val PLAIN_AFTER_START = 3_000L
        /** Android gives a receiver 10 seconds. */
        const val RECEIVER_TIME = 7_000L
        private const val INDEX_TIME = 1_000L
        const val SORT_LIMIT = 60_000L
        /** So long a notification may be quiet because nobody knows the sender. Within [RECEIVER_TIME], also after a cold start. */
        const val OVERDUE = 3_000L
        /** Then the message goes the long way, over the index. */
        const val PREVIEW_LIMIT = 10_000L
        const val SORT_ATTEMPTS = 4
        /** So long a notification waits for the model, from the moment when the rules and the model start to read. */
        const val MODEL_WAIT = 150L
        /** After this the user has seen the notification, and it stays as it is. */
        const val MODEL_LATE = 5_000L
        private const val LAST_TRIES = 3
        private const val LAST_PAUSE = 2_000L
    }
}
