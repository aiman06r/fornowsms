package com.dhananjaytech.messages.data.index

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.SQLException
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import com.dhananjaytech.messages.data.db.MessageRow
import com.dhananjaytech.messages.data.db.MetaRow
import com.dhananjaytech.messages.intel.ModelInput
import com.dhananjaytech.messages.intel.ModelReader
import com.dhananjaytech.messages.model.IndexPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/** When old messages may be read by the model. */
interface ModelTimes {
    /** The app is on the screen. */
    fun inFront(): Boolean
    /** The battery is not low, nobody saves power, the phone is not warm, and there is memory. */
    fun power(): Boolean

    class OfPhone(private val context: Context) : ModelTimes {
        override fun inFront() = ActivityManager.RunningAppProcessInfo().also(ActivityManager::getMyMemoryState).importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE

        private var asked = 0L
        private var answer = false

        /** Asked before every few messages, so it looks only each ten seconds. */
        @Synchronized override fun power(): Boolean {
            val now = millis()
            if (asked == 0L || now - asked > 10_000) { asked = now; answer = look() }
            return answer
        }

        private fun look(): Boolean {
            val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val power = context.getSystemService(PowerManager::class.java)
            val memory = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(it) }
            if (memory.lowMemory) return false
            // Warm: "moderate" for Android 10 and later; before that 40 °C of the battery.
            if (if (Build.VERSION.SDK_INT >= 29) (power?.currentThermalStatus ?: 0) >= PowerManager.THERMAL_STATUS_MODERATE else (battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) >= 400) return false
            if ((battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0) return true
            val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            return power?.isPowerSaveMode != true && (level < 0 || level * 100 > LOW * scale)
        }

        private companion object { const val LOW = 20 }
    }
}

private fun millis() = System.nanoTime() / 1_000_000

/**
 * The AI model reads every stored message once, after the rules have read them all: the newest 500, then those where the
 * rules are not sure, then the rest, each part newest first. One thread behind everything else. The user never waits:
 * a touch stops it within [FEW] messages, and it goes on when the hand is away. `ModelWorker` does the rest while the
 * phone charges or lies still. What is read stands in the row, so after a kill it goes on where it was.
 *
 * Not read: what the user wrote, and what a saved contact wrote as a person, because the rules decide that alone.
 */
class ModelRead(
    private val indexer: Indexer, private val syncer: Syncer, private val number: ModelNumber, private val reader: ModelReader, private val scope: CoroutineScope,
    private val times: ModelTimes,
    /** Gives the rest to WorkManager. */
    private val plan: () -> Unit,
    /** Between two changes while the app is open, so that no list is drawn again and again. */
    private val pause: Long = PAUSE,
) {
    private val messages = indexer.db.messages()
    private val user = indexer.db.user()
    private val one = Mutex()
    private val signals = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var busyUntil = 0L
    @Volatile private var lastWrite = 0L
    /** The model does not run on this phone: nobody asks again in this process. */
    @Volatile private var broken = false

    /** The chat in front of the user keeps its look; its messages come when it is closed. Null = none. */
    @Volatile var chatOnScreen: String? = null
        set(value) { field = value; if (value == null) look() }

    /** Each touch. */
    fun userActs() { busyUntil = millis() + HAND }

    /** The app came to the front, or there may be new messages without a reading. */
    fun look() { signals.trySend(Unit) }

    fun start() {
        indexer.forModel = ::look
        scope.launch { syncer.state.collect { if (it.phase == IndexPhase.IDLE) look() } }
        scope.launch {
            for (signal in signals) {
                if (broken || !ready()) continue
                val rest = withContext(Dispatchers.Default) { read(checkOnly = !times.inFront()) { times.inFront() } }
                if (rest == Rest.SOON) launch { delay(ARRIVES); look() }
                if (rest == Rest.SOME) plan()
            }
        }
    }

    enum class Rest { /** Everything is read. */ NONE, /** Only messages of the last seconds are left; telephony asks the model for them. */ SOON, SOME }

    /** For WorkManager, at most [limit] milliseconds. False = there is more. */
    suspend fun inBackground(limit: Long): Boolean {
        if (broken || number.now() == 0) return true
        val until = millis() + limit
        var free = true
        // It does not wait for better times: WorkManager comes again.
        val rest = withContext(Dispatchers.Default) { if (ready()) read { free = free && times.power() && millis() < until; free } else Rest.SOME }
        (reader as? AutoCloseable)?.let { withContext(Dispatchers.IO) { it.close() } }
        return rest != Rest.SOME
    }

    /** The rules come first: after the first read, and after an update of the rules. */
    private fun ready() = syncer.state.value.let { it.phase == IndexPhase.IDLE && it.complete } && indexer.readBy == indexer.engineVersion

    private data class Cursor(val at: Long = Long.MAX_VALUE, val row: Long = Long.MAX_VALUE)

    /** Keep only a page of candidates. After the newest eligible messages, visit the tail twice, unsure first.
     * A stopped run needs no saved cursor: the model number on each written row is its durable checkpoint. */
    private inner class Left(val number: Int, val top: Long, val from: Long) {
        private val now = indexer.clock.now()
        private var cursor = Cursor()
        private var tail: Cursor? = null
        private var recent = NEWEST
        private var sure: Boolean? = null
        private var done = false
        var later = false
            private set

        suspend fun next(): List<Long> {
            while (!done) {
                val limit = if (recent > 0) minOf(GROUP, recent) else GROUP
                val page = if (top - from <= GROUP) messages.newForModel(from, top, number).also { done = true }
                else messages.unreadByModel(from, top, number, cursor.at, cursor.row, sure, SURE, limit)
                val rows = page.mapNotNull {
                    if (it.at > now - ARRIVES && it.at <= now) { later = true; null } else it.row
                }
                page.lastOrNull()?.let { cursor = Cursor(it.at, it.row) }
                if (page.size < limit) {
                    if (sure == false) {
                        cursor = checkNotNull(tail)
                        sure = true
                    } else done = true
                } else if (recent > 0) {
                    recent -= rows.size
                    if (recent == 0) { tail = cursor; sure = false }
                }
                if (rows.isNotEmpty()) return rows
            }
            return emptyList()
        }
    }

    private suspend fun left(): Left? {
        val now = number.now()
        if (now == 0) return null
        val from = user.meta(ModelNumber.READ)?.split(' ')?.takeIf { it[0] == "$now" }?.getOrNull(1)?.toLongOrNull() ?: 0
        val top = messages.newestRow()
        return if (top <= from) null else Left(now, top, from)
    }

    /** Reads until nothing is left or [goOn] says no. */
    private suspend fun read(checkOnly: Boolean = false, goOn: () -> Boolean): Rest {
        if (!one.tryLock()) return Rest.SOME
        try {
            val asked = number.asked
            val left = left() ?: return Rest.NONE
            var lowest = Long.MAX_VALUE
            while (true) {
                val part = left.next()
                if (part.isEmpty()) break
                if (checkOnly) return Rest.SOME
                val order = part.withIndex().associate { it.value to it.index }
                val rows = messages.byRows(part).filter { it.model != left.number && !it.outgoing && it.body.isNotBlank() }.sortedBy { order[it.row] }
                val (open, closed) = rows.partition { it.conversation != chatOnScreen }
                closed.forEach { lowest = minOf(lowest, it.row) }
                val said = HashMap<Long, Said>()
                var whole = true
                for (few in open.chunked(FEW)) {
                    if (!free(goOn)) { whole = false; break }
                    val answers = indexer.behindAll { reader.readAll(few.map { ModelInput(it.address, it.body) }) }
                    if (answers.all { it == null }) { broken = true; whole = false; break }
                    for ((row, answer) in few.zip(answers)) if (answer == null) lowest = minOf(lowest, row.row) else said[row.row] = Said(left.number, readingText(answer))
                }
                // Also when it must stop: what is read is not read again.
                if (said.isNotEmpty()) write(open.filter { it.row in said }, said, goOn)
                if (broken) return Rest.NONE
                if (!whole) return Rest.SOME
            }
            // Telephony may have been faster or slower than ten seconds: the next look finds what has no reading.
            if (lowest == Long.MAX_VALUE && !left.later) {
                // A picture message that got its words while this ran was not in the list.
                val all = indexer.change { (asked == number.asked).also { if (it) user.put(MetaRow(ModelNumber.READ, "${left.number} ${left.top}")) } }
                return if (all) Rest.NONE else Rest.SOME
            }
            return if (left.later) Rest.SOON else Rest.SOME
        } catch (e: SQLException) {
            // A full disk ends neither the app nor the work; WorkManager comes again.
            Log.w("ModelRead", "not written: ${e.javaClass.simpleName}")
            return Rest.SOME
        } finally { one.unlock() }
    }

    private suspend fun write(rows: List<MessageRow>, said: Map<Long, Said>, goOn: () -> Boolean) {
        val again = indexer.analyseRows(rows, quietly = true, said)
        while (times.inFront() && goOn()) { val wait = maxOf(lastWrite + pause, busyUntil) - millis(); if (wait <= 0) break; delay(minOf(wait, SLICE)) }
        indexer.change { indexer.replace(again); indexer.settleFacts() }
        lastWrite = millis()
    }

    /** Waits while the user's hand is on the screen, the phone is warm or the rules read. False = stop. */
    private suspend fun free(goOn: () -> Boolean): Boolean {
        while (true) {
            if (!goOn()) return false
            val hand = busyUntil - millis()
            if (hand <= 0 && ready() && times.power()) return true
            delay(if (hand > 0) minOf(hand, SLICE) else SLICE)
        }
    }

    companion object {
        /** So many are read before it looks at the user again; the model cannot be stopped inside. */
        const val FEW = 10
        const val GROUP = 100
        const val NEWEST = 500
        /** So long after the last touch a list may still move. */
        const val HAND = 3_000L
        const val PAUSE = 2_000L
        private const val SLICE = 1_000L
        /** For so long the message belongs to telephony, which asks the model at once. */
        const val ARRIVES = 10_000L
        private const val SURE = 0.6f
    }
}
