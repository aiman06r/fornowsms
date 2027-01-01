package com.dhananjaytech.messages.backup

import com.dhananjaytech.messages.backup.local.BackupFolder
import com.dhananjaytech.messages.model.BackupTarget
import com.dhananjaytech.messages.model.settings.BackupSettings
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Files that the user picked in Android's file picker. */
internal interface Documents {
    fun openIn(uri: String): InputStream
    fun openOut(uri: String): OutputStream
    fun folder(uri: String): BackupFolder
    /** The name of the folder that needs no question ([FIRST_FOLDER]). Null before Android 10. */
    val firstFolder: String?
    /** Keeps the permission after a restart of the phone. */
    fun keepGrant(uri: String)
    /** Removes a file that could not be written to the end. */
    fun deleteUnfinished(uri: String)
    fun canOpen(uri: String): Boolean
    fun name(uri: String): String?
    /** Null when Android does not tell the size and the time of the last change. */
    fun stamp(uri: String): FileStamp?
}

/** Stands for [Documents.firstFolder] where else the address of a picked folder is. */
internal const val FIRST_FOLDER = "first-folder"

/** While it is the same, a file that was checked needs no second check. */
@Serializable
internal data class FileStamp(val size: Long, val changedAt: Long)

internal enum class Network { NONE, PAID, FREE }

/** CANCELLED = by the user, so there is nothing to report. */
internal enum class Outcome { DONE, TRY_LATER, FAILED, CANCELLED }

/** Work that goes on when the user leaves the app. */
internal interface BackupJobs {
    /** Returns when the work is finished, failed or stopped. */
    suspend fun backUpNow(target: BackupTarget, settings: BackupSettings)
    suspend fun restore()
    /** [after] = the backup that has just ended and now gets its next night: tomorrow when [soon], else as the settings say. */
    suspend fun schedule(settings: BackupSettings, signedIn: Boolean, after: BackupTarget? = null, soon: Boolean = false)
    fun cancelRunning()
}

/**
 * Leaves either the old or the new content, also when the phone dies while writing or the disk is full.
 * [before] runs when the new content is on the disk. If it throws, the old content stays.
 */
internal inline fun File.replaceWith(bytes: ByteArray, before: () -> Unit = {}) {
    parentFile?.mkdirs()
    val next = File("$path.new")
    try {
        FileOutputStream(next).use { it.write(bytes); it.fd.sync() }
        before()
        if (!next.renameTo(this)) throw IOException("$name could not be saved")
    } catch (e: Throwable) {
        next.delete()
        throw e
    }
}

/** A small JSON file. One that cannot be read counts as not there. */
internal class StateFile<T>(private val file: File, private val serializer: KSerializer<T>) {
    @Synchronized
    fun read(): T? = try {
        if (file.exists()) JSON.decodeFromString(serializer, file.readText()) else null
    } catch (_: SerializationException) {
        null
    } catch (_: IOException) {
        null
    }

    @Synchronized
    fun write(value: T) = file.replaceWith(JSON.encodeToString(serializer, value).toByteArray())

    /** Reads and writes in one step, so that nothing deleted in between comes back. Null = there is nothing to change. */
    @Synchronized
    fun update(change: (T) -> T): T? = read()?.let(change)?.also(::write)

    @Synchronized
    fun delete() { file.delete() }

    private companion object { val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = true } }
}
