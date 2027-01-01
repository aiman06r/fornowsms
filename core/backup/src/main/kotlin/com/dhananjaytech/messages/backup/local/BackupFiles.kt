package com.dhananjaytech.messages.backup.local

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Per folder or Drive account. An unknown file (for example after an upgrade) need not be complete. */
@Serializable
internal data class BackupHistory(val whole: String? = null, val partial: Set<String> = emptySet())

/**
 * `sms-backup-20261225-030000-4f9c2a.zip`. The time is UTC, so it only grows, also on a journey. The last part belongs to the phone: two phones can use one folder or one
 * Google account, and each deletes only its own old copies. A file with a password ends in `.smsbackup`,
 * because a zip program cannot open it.
 */
internal object BackupFiles {
    private val TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC)
    private val NAME = Regex("sms-backup-(\\d{8}-\\d{6})-([0-9a-f]{6})\\.(zip|smsbackup)")
    private const val UNFINISHED = ".unfinished"

    fun name(at: Long, phone: String, locked: Boolean) =
        "sms-backup-${TIME.format(Instant.ofEpochMilli(at))}-$phone.${if (locked) "smsbackup" else "zip"}"

    fun mime(locked: Boolean) = if (locked) "application/octet-stream" else "application/zip"

    fun unfinished(name: String) = name + UNFINISHED
    fun isUnfinished(name: String, phone: String) = name.endsWith(UNFINISHED) && isOurs(name.removeSuffix(UNFINISHED), phone)
    fun isOurs(name: String, phone: String) = NAME.matchEntire(name)?.groupValues?.get(2) == phone

    /** Null = not one of our names. */
    fun madeAt(name: String): Long? = NAME.matchEntire(name)?.let { runCatching { Instant.from(TIME.parse(it.groupValues[1])).toEpochMilli() }.getOrNull() }
    fun isLocked(name: String) = name.endsWith(".smsbackup")

    /**
     * What to delete so that [keep] copies stay. [just], the copy made now, always stays, also when the clock went back. It may
     * lack a picture: then the last verified complete copy stays beside them. Without one, only discard known partial copies.
     */
    fun <T> old(files: List<T>, phone: String, keep: Int, just: String, history: BackupHistory, name: (T) -> String): List<T> {
        val others = files.filter { isOurs(name(it), phone) && name(it) != just }.sortedByDescending(name)
        val old = others.drop(keep.coerceAtLeast(1) - 1)
        if (just == history.whole && just !in history.partial) return old
        if (others.none { name(it) == history.whole }) return old.filter { name(it) in history.partial }
        return old.filterNot { name(it) == history.whole }
    }
}
