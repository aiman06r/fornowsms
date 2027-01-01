package com.dhananjaytech.messages.backup.format

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * The backup file, version 1. A normal zip, read from start to end:
 *
 *   info.json                      what this is (first, so a wrong file is found at once)
 *   app/<name>.json                settings, tabs, rules, chats, reminders...
 *   sms/000001.jsonl ...           5,000 messages each, one JSON object per line
 *   mms/000001/message.json        one MMS
 *   mms/000001/0 1 2 ...           the bytes of its pictures, in the order of its parts
 *   manifest.json                  counts, dates and the checksum of everything before it (last)
 *
 * A file without a manifest was cut off. With a password, the whole zip is inside a locked file (LockedFile.kt).
 */

internal val backupJson = Json { ignoreUnknownKeys = true; encodeDefaults = false }

internal const val FORMAT = "sms-backup"
internal const val FORMAT_VERSION = 1
internal const val INFO = "info.json"
internal const val MANIFEST = "manifest.json"
internal const val SMS_IN_ONE_ENTRY = 5_000

internal fun smsEntry(number: Int) = "sms/%06d.jsonl".format(java.util.Locale.ROOT, number)
internal fun mmsEntry(number: Int, file: String) = "mms/%06d/%s".format(java.util.Locale.ROOT, number, file)
internal fun appEntry(name: String) = "app/$name.json"

@Serializable
data class BackupInfo(
    val format: String,
    val version: Int,
    val createdAt: Long,
    /** Phone model, so the user can tell two backups apart. */
    val device: String = "",
    val app: String = "",
    val pictures: Boolean = true,
)

@Serializable
data class Manifest(
    val format: String,
    val version: Int,
    val createdAt: Long,
    val sms: Int,
    val mms: Int,
    val pictures: Int,
    val pictureBytes: Long,
    val firstDate: Long?,
    val lastDate: Long?,
    val entries: Int,
    /** SHA-256 over the name, the size and the SHA-256 of every entry before this one, in order. */
    val sha256: String,
    /** How many of [pictures] are only the start of a picture, see `MmsPart.cut`. */
    val cut: Int = 0,
    /** Pictures and files that the phone has and that could not be opened, so they are not in the backup. */
    val missing: Int = 0,
) {
    val messages: Int get() = sms + mms
    val wholePictures: Int get() = pictures - cut
    /** Everything that was to be saved is in it. */
    val isWhole: Boolean get() = cut == 0 && missing == 0
}

/** Hard limits, so a prepared file cannot fill the memory or run for ever. All are far above real backups. */
internal object Limits {
    const val SMALL_JSON = 16 * 1024 * 1024
    const val LINE = 4 * 1024 * 1024
    const val PART = 512L * 1024 * 1024
    const val MMS_PARTS = 1_000
    /** Deflate can shrink 1,000 times. Real messages shrink about 10 times. */
    const val RATIO = 200
    const val RATIO_FROM = 256L * 1024 * 1024
}
