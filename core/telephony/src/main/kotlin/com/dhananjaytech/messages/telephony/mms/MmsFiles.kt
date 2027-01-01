package com.dhananjaytech.messages.telephony.mms

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.dhananjaytech.messages.telephony.R
import com.dhananjaytech.messages.telephony.db.TelephonyDb
import com.dhananjaytech.messages.telephony.db.rows
import java.io.File
import java.io.IOException

/** Its own class, so that it does not clash with a file provider of another module. */
class TelephonyFiles : FileProvider(R.xml.telephony_files)

/** Our own file cannot be written: the phone is full. */
class NoRoomException(cause: Throwable?) : IOException("the phone is full", cause)

/** Picture messages on their way in or out. Android's phone process reads and writes them through [uri]. */
class MmsFiles(private val context: Context) {
    private val folder get() = File(context.filesDir, "mms").apply { mkdirs() }

    fun file(name: String) = File(folder, name)

    fun uri(file: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.telephony.files", file)

    /** On the disk completely, or not there at all: [NoRoomException]. */
    fun write(name: String, bytes: ByteArray): File {
        val target = file(name)
        val part = file("$name.part")
        try { part.outputStream().use { it.write(bytes); it.fd.sync() } } catch (e: IOException) { throw NoRoomException(e) }
        if (!part.renameTo(target)) throw NoRoomException(null)
        return target
    }

    fun pictures(message: String): List<File> = folder.listFiles { file -> file.name.startsWith("$message-") }?.sortedBy { it.name }.orEmpty()

    fun deleteAll(message: String) { folder.listFiles { file -> file.name.startsWith(message) }?.forEach { it.delete() } }

    /** The time after which [clean] may take the files of this message starts again. */
    fun renew(message: String, now: Long) = pictures(message).forEach { it.setLastModified(now) }

    /** [inUse] = message files that are still needed. Others stay for some time. [shown] = addresses of files in drafts: those stay. */
    fun clean(inUse: Set<String>, now: Long, shown: Set<String> = emptySet()) {
        val names = inUse.map { it.substringBefore('.') }
        val incoming by lazy {
            runCatching { TelephonyDb.of(context).readableDatabase.rows("SELECT id FROM incoming WHERE kind='MMS' AND step<>'DONE'") { "in-${it.getLong(0)}.pdu" }.toSet() }.getOrNull()
        }
        folder.listFiles()?.filter { file -> now - file.lastModified() > KEEP && names.none { file.name.startsWith(it) } && uri(file).toString() !in shown }?.forEach {
            if (!it.name.startsWith("in-") || incoming?.contains(it.name) == false) it.delete()
        }
    }

    private companion object { const val KEEP = 30L * 86_400_000 }
}
