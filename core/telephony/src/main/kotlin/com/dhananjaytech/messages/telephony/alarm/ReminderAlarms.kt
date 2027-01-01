package com.dhananjaytech.messages.telephony.alarm

import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderRepository
import com.dhananjaytech.messages.model.alertTimes
import com.dhananjaytech.messages.telephony.db.TelephonyDb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Shows each alert of a reminder once. The time of the last check is on disk, so an alert that was due while the phone
 * was off comes late instead of never.
 */
class ReminderAlarms(
    private val source: ReminderRepository?,
    private val alarm: ReminderAlarm,
    private val db: TelephonyDb,
    private val show: suspend (Reminder) -> Unit,
    /** The open reminders: a notification for any other one goes away. */
    private val keep: suspend (Set<ReminderId>) -> Unit,
    private val now: () -> Long,
    private val zone: () -> ZoneId,
) {
    private val lock = Mutex()
    /** See [pauseAfter]. */
    private var failures = 0
    /** The last check of this process: when it cannot be noted on disk, the same alert still comes only once. */
    private var lastCheck = 0L
    /** The next alert, also when the check itself fails later. */
    private var next: Long? = null
    /** Null = not read from the disk yet. */
    private var rang: List<Rang>? = null

    /** An alert that was shown at [at]. [wall] = the date and time that the clock on the wall had then; null for one that does not follow that clock. */
    private class Rang(val id: String, val at: Long, val wall: Long?)

    /** When a reminder rings. [wall] = alerts at "9:00", wherever the phone is. [fixed] = "3 hours before" and a snooze: the same moment everywhere. */
    private class Times(val all: List<Long>, val wall: Set<Long>, val fixed: Set<Long>)

    private fun times(reminder: Reminder, here: ZoneId): Times {
        val all = reminder.alertTimes(here)
        val (after, at) = reminder.alerts.partition { it.minutesBefore != null && !reminder.allDay }
        // An automatic alert that was moved to some hours before the start is not at its time of the day any more.
        val wall = at.flatMapTo(HashSet()) { reminder.copy(alerts = listOf(it.copy(automatic = false)), snoozedUntil = null).alertTimes(here) }
        return Times(all, wall, all.filterNotTo(HashSet()) { it in wall } + reminder.copy(alerts = after).alertTimes(here))
    }

    /** [failuresBefore] = what the alarm says about earlier processes. */
    suspend fun tick(failuresBefore: Int = 0): Unit = lock.withLock {
        failures = maxOf(failures, failuresBefore)
        try {
            check()
            failures = 0
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            alarm.set(minOf(now() + pauseAfter(failures), next?.takeIf { it > now() } ?: Long.MAX_VALUE), ++failures)
        }
    }

    private suspend fun check() {
        val open = withTimeoutOrNull(READ_LIMIT) { source?.reminders(ReminderFilter.UPCOMING)?.first() }?.filter { !it.done }
        // The index does not answer. Without an alarm no reminder would come any more.
        if (open == null) return alarm.set(now() + LATER)
        val now = now()
        val checked = maxOf(db.note(CHECKED)?.toLongOrNull() ?: now, lastCheck).coerceIn(now - MAX_LATE, now)
        // In the phone's present time zone: "9:00" stays 9:00 on a journey.
        val here = zone()
        val times = open.associateWith { times(it, here) }
        val before = db.note(ZONE)?.let { runCatching { ZoneId.of(it) }.getOrNull() }?.takeIf { it != here }
        // An alert that rang "tomorrow", before the user set the clock back, rings again at its time.
        val known = (rang ?: read(db.note(RANG))).filter { it.at in now - KEEP..now + CLOCK_STEP }
        // A small step back of the clock brings the same alert a second time, and a journey to the west "9:00".
        fun hasRung(id: String, at: Long, times: Times) = known.filter { it.id == id }.let { own ->
            own.any { it.at == at } || at !in times.fixed && own.any { it.wall == wall(at, here) }
        }
        // After a journey to the east "9:00" can be over before it came.
        fun isDue(at: Long, times: Times) = at <= now && at > now - MAX_LATE &&
            (at > checked || before != null && at in times.wall && inZone(wall(at, here), before) > checked)
        val waiting = times.mapValues { (reminder, times) -> times.all.filterNot { hasRung(nameOf(reminder), it, times) } }
        next = waiting.values.flatten().filter { it > now }.minOrNull()
        val done = known.toMutableList()
        var failed: Exception? = null
        // One that cannot be shown does not hold up the others, and those do not ring again with it.
        for ((reminder, all) in waiting) all.filter { isDue(it, times.getValue(reminder)) }.ifEmpty { null }?.let { due ->
            try {
                show(reminder)
                due.mapTo(done) { Rang(nameOf(reminder), it, if (it in times.getValue(reminder).wall) wall(it, here) else null) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed = e
            }
        }
        rang = done
        if (done != known) db.setNote(RANG, done.joinToString("\n") { "${it.at} ${it.wall ?: "-"} ${it.id}" })
        failed?.let { throw it }
        lastCheck = now
        db.setNote(CHECKED, now.toString())
        db.setNote(ZONE, here.id)
        keep(open.map { it.id }.toSet())
        next?.let { alarm.set(it) } ?: alarm.cancel()
    }

    private fun nameOf(reminder: Reminder) = reminder.id.value.replace('\n', ' ')
    private fun read(note: String?) = note?.lines().orEmpty().mapNotNull { line ->
        val (at, wall, id) = line.split(' ', limit = 3).takeIf { it.size == 3 } ?: return@mapNotNull null
        Rang(id, at.toLongOrNull() ?: return@mapNotNull null, wall.toLongOrNull())
    }
    private fun wall(at: Long, zone: ZoneId) = Instant.ofEpochMilli(at).atZone(zone).toLocalDateTime().toInstant(ZoneOffset.UTC).toEpochMilli()
    private fun inZone(wall: Long, zone: ZoneId) = Instant.ofEpochMilli(wall).atZone(ZoneOffset.UTC).toLocalDateTime().atZone(zone).toInstant().toEpochMilli()

    private companion object {
        const val CHECKED = "reminders-checked"
        const val ZONE = "reminders-zone"
        const val RANG = "reminders-rang"
        const val MAX_LATE = 86_400_000L
        /** [MAX_LATE] and the largest difference between two time zones. */
        const val KEEP = 2 * MAX_LATE + 3 * 3_600_000L
        const val CLOCK_STEP = 60_000L
        const val READ_LIMIT = 5_000L
        const val LATER = 900_000L
    }
}
