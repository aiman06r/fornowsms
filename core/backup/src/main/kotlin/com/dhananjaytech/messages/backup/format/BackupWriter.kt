package com.dhananjaytech.messages.backup.format

import com.dhananjaytech.messages.backup.BackupException
import com.dhananjaytech.messages.backup.appdata.MessageMarks
import com.dhananjaytech.messages.backup.store.MessageRef
import com.dhananjaytech.messages.backup.store.MessageStore
import com.dhananjaytech.messages.backup.store.MmsRecord
import com.dhananjaytech.messages.backup.store.SmsRecord
import com.dhananjaytech.messages.backup.store.StoredMms
import com.dhananjaytech.messages.backup.store.StoredSms
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Writes one backup. Holds at most a few hundred messages in memory. Closes [out]. */
internal class BackupWriter(
    out: OutputStream,
    private val info: BackupInfo,
    private val marks: suspend (List<MessageRef>) -> Map<MessageRef, MessageMarks>,
    private val onProgress: (done: Int) -> Unit = {},
) {
    private val zip = ZipOutputStream(out)
    private val hash = ContentHash()
    private var sms = 0
    private var mms = 0
    private var pictures = 0
    private var pictureBytes = 0L
    private var cut = 0
    private var missing = 0
    private var firstDate: Long? = null
    private var lastDate: Long? = null

    suspend fun write(app: Map<String, String>, store: MessageStore): Manifest = zip.use {
        entry(INFO) { it.writeJson(BackupInfo.serializer(), info) }
        app.forEach { (name, json) -> entry(appEntry(name)) { it.write(json.jsonBytes()) } }
        writeSms(store)
        store.readMms { writeMms(it, store) }
        val manifest = Manifest(FORMAT, FORMAT_VERSION, info.createdAt, sms, mms, pictures, pictureBytes, firstDate, lastDate, hash.entries, hash.result(), cut, missing)
        entry(MANIFEST) { it.writeJson(Manifest.serializer(), manifest) }
        manifest
    }

    private suspend fun writeSms(store: MessageStore) {
        var open: EntryOutputStream? = null
        store.readSms { group ->
            currentCoroutineContext().ensureActive()
            val found = marks(group.map(StoredSms::ref))
            group.forEach { stored ->
                if (sms % SMS_IN_ONE_ENTRY == 0) {
                    open?.let { finish(smsEntry(sms / SMS_IN_ONE_ENTRY), it) }
                    open = start(smsEntry(sms / SMS_IN_ONE_ENTRY + 1))
                }
                val record = stored.sms.copy(marks = found[stored.ref] ?: MessageMarks())
                open!!.write((backupJson.encodeToString(SmsRecord.serializer(), record) + "\n").jsonBytes())
                sms++
                seen(record.date)
            }
            onProgress(sms + mms)
        }
        open?.let { finish(smsEntry((sms - 1) / SMS_IN_ONE_ENTRY + 1), it) }
    }

    private suspend fun writeMms(stored: StoredMms, store: MessageStore) {
        currentCoroutineContext().ensureActive()
        mms++
        val streams = mutableListOf<InputStream>()
        val looks = mutableListOf<Look>()
        try {
            val parts = stored.mms.parts.mapIndexed { index, part ->
                val wanted = part.text == null && (info.pictures || !part.contentType.isMedia())
                // Read once before: the message stands in the file before its pictures and must say whether they are whole.
                val first = if (wanted) orMissing { store.openPart(stored.partIds[index])?.use { look(it) } } else null
                val stream = when {
                    first == null || first.size == 0L -> null
                    first.isWhole -> store.openPart(stored.partIds[index]) ?: throw IOException(CHANGED)
                    else -> store.openPartOrNull(stored.partIds[index])
                }
                if (wanted && stream == null && part.isFile) missing++
                if (first == null || stream == null) part.copy(file = null) else part.copy(file = streams.size.toString(), cut = !first.isWhole).also { streams += stream; looks += first }
            }
            val record = stored.mms.copy(parts = parts, marks = marks(listOf(stored.ref))[stored.ref] ?: MessageMarks())
            entry(mmsEntry(mms, "message.json")) { it.writeJson(MmsRecord.serializer(), record) }
            // Pictures are compressed already. Trying it again was the slowest part of a backup.
            zip.setLevel(Deflater.NO_COMPRESSION)
            streams.forEachIndexed { index, stream ->
                val size = entry(mmsEntry(mms, index.toString())) { copyPart(stream, it, looks[index]) }
                pictures++
                if (!looks[index].isWhole) cut++
                pictureBytes += size
            }
            seen(record.date)
        } finally {
            zip.setLevel(Deflater.DEFAULT_COMPRESSION)
            streams.forEach { runCatching { it.close() } }
        }
        onProgress(sms + mms)
    }

    /** What the first reading of a picture found. */
    private class Look(val isWhole: Boolean, val size: Long, val sum: Long)

    private suspend fun look(from: InputStream): Look {
        val buffer = ByteArray(32 * 1024)
        val sum = CRC32()
        var size = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = try { from.read(buffer) } catch (_: IOException) { return Look(false, size, sum.value) }
            if (read < 0) return Look(true, size, sum.value)
            sum.update(buffer, 0, read)
            size += read
        }
    }

    /** One picture that cannot be opened must not stop every backup, but the file says that it lacks one. */
    private inline fun <T> orMissing(open: () -> T?): T? = try {
        open()
    } catch (e: BackupException) {
        throw e
    } catch (_: IOException) {
        null
    }

    /**
     * One damaged picture on the phone must not stop every backup: it is saved as far as it can be read, and the file says
     * so. A picture that was whole a moment ago is another case: when the same bytes do not come again, this backup ends.
     */
    private suspend fun copyPart(from: InputStream, to: OutputStream, first: Look) {
        val buffer = ByteArray(32 * 1024)
        val sum = CRC32()
        var size = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = try { from.read(buffer) } catch (e: IOException) { if (first.isWhole) throw e else -1 }
            if (read < 0) break
            to.write(buffer, 0, read)
            sum.update(buffer, 0, read)
            size += read
        }
        if (first.isWhole && (size != first.size || sum.value != first.sum)) throw IOException(CHANGED)
    }

    private fun seen(date: Long) {
        firstDate = minOf(firstDate ?: date, date)
        lastDate = maxOf(lastDate ?: date, date)
    }

    private fun start(name: String): EntryOutputStream {
        // A fixed time keeps two backups of the same data equal.
        zip.putNextEntry(ZipEntry(name).apply { time = info.createdAt })
        return EntryOutputStream(zip)
    }

    private fun finish(name: String, entry: EntryOutputStream): Long {
        zip.closeEntry()
        hash.add(name, entry.size, entry.sha256())
        return entry.size
    }

    private inline fun entry(name: String, write: (OutputStream) -> Unit): Long {
        val entry = start(name)
        write(entry)
        return finish(name, entry)
    }

    private fun <T> OutputStream.writeJson(serializer: kotlinx.serialization.KSerializer<T>, value: T) =
        write(backupJson.encodeToString(serializer, value).jsonBytes())

    private companion object { const val CHANGED = "A picture changed while it was saved" }
}

internal fun String.isMedia() = !startsWith("text/") && this != "application/smil"
