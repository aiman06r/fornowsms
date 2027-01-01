package com.dhananjaytech.messages.data.index

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import com.dhananjaytech.messages.data.db.MessagesDb
import com.dhananjaytech.messages.data.db.MetaRow
import com.dhananjaytech.messages.model.AppClock
import kotlin.math.abs

/** Time since the phone started. Unlike the clock, nobody can set it. */
class Uptime(val boot: Int, val ms: Long) {
    companion object { fun of(context: Context) = Uptime(Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0), SystemClock.elapsedRealtime()) }
}

/**
 * Notices when the clock was set. The ends of the bin then move by the same amount, so that only time that really went by
 * empties it, and automatic deleting waits a day. In doubt (the phone was off for days) messages stay longer.
 */
class ClockGuard(private val db: MessagesDb, private val clock: AppClock, private val uptime: () -> Uptime) {
    /** Call inside `Indexer.change`, before the clock decides about the bin. */
    suspend fun check() {
        val now = clock.now()
        val up = uptime()
        val last = read()
        var quiet = last?.get(3) ?: 0
        if (last != null) {
            val wall = now - last[0]
            val jump = when {
                last[1] == up.boot.toLong() -> wall - (up.ms - last[2])
                wall < 0 -> wall
                // How long the phone was off is not known. Three days are taken as normal.
                else -> (wall - up.ms).takeIf { it > 3 * DAY } ?: 0
            }
            if (abs(jump) > HOUR) {
                db.messages().shiftPurge(jump, notBefore = if (jump < 0) now + DAY else 0)
                quiet = now + DAY
            } else if (quiet > now + DAY) quiet = now + DAY
        }
        db.user().put(MetaRow(KEY, "$now,${up.boot},${up.ms},$quiet"))
    }

    /** Before this time nothing is deleted automatically. */
    suspend fun quietUntil(): Long = read()?.get(3) ?: 0

    private suspend fun read() = db.user().meta(KEY)?.split(',')?.mapNotNull(String::toLongOrNull)?.takeIf { it.size == 4 }

    private companion object { const val KEY = "clock"; const val HOUR = 3_600_000L; const val DAY = 24 * HOUR }
}
