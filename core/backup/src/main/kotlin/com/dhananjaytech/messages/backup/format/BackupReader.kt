package com.dhananjaytech.messages.backup.format

import com.dhananjaytech.messages.backup.BackupException
import com.dhananjaytech.messages.backup.BackupProblem
import com.dhananjaytech.messages.backup.badFile
import com.dhananjaytech.messages.backup.store.MmsPart
import com.dhananjaytech.messages.backup.store.MmsRecord
import com.dhananjaytech.messages.backup.store.PartSource
import com.dhananjaytech.messages.backup.store.SmsRecord
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.KSerializer
import java.io.EOFException
import java.io.InputStream
import java.util.zip.ZipException
import java.util.zip.ZipInputStream

/** Gets the content of a backup or of an imported file, in the order of the file. */
internal interface MessageVisitor {
    suspend fun onApp(name: String, json: String) = Unit
    suspend fun onSms(sms: SmsRecord) = Unit
    suspend fun onMms(mms: MmsRecord, parts: PartSource) = Unit
    /** A row that this app does not restore, such as a draft. */
    suspend fun onSkipped() = Unit
}

/** Also keeps the parts of the app, so that one reading of a large file is enough. */
internal class CollectingVisitor(private val names: Set<String>, private val parts: MutableMap<String, String>, private val next: MessageVisitor) : MessageVisitor by next {
    override suspend fun onApp(name: String, json: String) {
        if (name in names) parts[name] = json
        next.onApp(name, json)
    }
}

/** Something that can be read from the start as often as needed. */
internal fun interface MessageFeed { suspend fun read(visitor: MessageVisitor) }

/**
 * Reads a backup from start to end and checks it. Entry names are never used as paths, so a name such as
 * "../../databases/x" can do no harm; it is refused all the same. Closes [input].
 */
internal class BackupReader(input: InputStream, onBytes: (total: Long) -> Unit = {}) {
    private val raw = RawInputStream(input, onBytes)
    /** Known as soon as [read] has started. */
    lateinit var info: BackupInfo
        private set
    private val zip = ZipInputStream(raw)
    private val hash = ContentHash()
    private var unpacked = 0L
    private var peeked: String? = null

    suspend fun read(visitor: MessageVisitor): Manifest = try {
        zip.use { readAll(visitor) }
    } catch (e: ZipException) {
        badFile("Not a zip file, or damaged", e)
    } catch (e: EOFException) {
        badFile("The file ends too early", e)
    } catch (e: IllegalArgumentException) { // includes SerializationException, and entry names that are not UTF-8
        badFile("The content cannot be read", e)
    }

    private fun readInfo(): BackupInfo {
        if (nextName() != INFO) badFile("Not a backup of this app")
        val info = readJson(INFO, BackupInfo.serializer(), Limits.SMALL_JSON)
        if (info.format != FORMAT) badFile("Not a backup of this app")
        if (info.version < 1) badFile("There is no such version")
        if (info.version > FORMAT_VERSION) throw BackupException(BackupProblem.NEWER_FILE)
        return info
    }

    private suspend fun readAll(visitor: MessageVisitor): Manifest {
        info = readInfo()

        val appNames = mutableSetOf<String>()
        var appRoom = Limits.SMALL_JSON // for all of them together: they are in memory at the same time
        while (nextName()?.startsWith("app/") == true) {
            val file = take()
            val name = APP_NAME.matchEntire(file)?.groupValues?.get(1) ?: badFile("Entry name")
            if (!appNames.add(name)) badFile("An entry is there twice")
            val json = readEntry(file, appRoom.toLong()) { it.readLimited(appRoom) }
            appRoom -= json.size
            visitor.onApp(name, String(json))
        }

        var sms = 0
        var smsFiles = 0
        while (nextName()?.startsWith("sms/") == true) {
            val file = take()
            if (file != smsEntry(++smsFiles)) badFile("Entry name")
            readEntry(file, Long.MAX_VALUE) { stream ->
                val lines = LineReader(stream)
                while (true) {
                    val line = lines.next() ?: break
                    if (++sms % 200 == 0) currentCoroutineContext().ensureActive()
                    visitor.onSms(backupJson.decodeFromString(SmsRecord.serializer(), line))
                }
            }
        }

        var mms = 0
        val counts = PartCounts()
        while (nextName()?.startsWith("mms/") == true) {
            currentCoroutineContext().ensureActive()
            val file = take()
            if (file != mmsEntry(++mms, "message.json")) badFile("Entry name")
            val record = readBody(file, MmsRecord.serializer(), Limits.LINE)
            if (record.parts.size > Limits.MMS_PARTS) badFile("Too many parts")
            val parts = ZipParts(mms, record.parts, counts)
            visitor.onMms(record, parts)
            while (parts.next() != null) Unit
        }

        if (nextName() != MANIFEST) badFile("The end of the file is missing")
        val entries = hash.entries
        val sha256 = hash.result()
        val manifest = readJson(MANIFEST, Manifest.serializer(), Limits.SMALL_JSON)
        if (nextName() != null) badFile("There is something after the end")
        val rest = ByteArray(16 * 1024)
        while (raw.read(rest) >= 0) Unit
        if (!raw.endsLikeZip()) badFile("The end of the file is missing")
        if (manifest.sha256 != sha256 || manifest.entries != entries || manifest.sms != sms || manifest.mms != mms ||
            manifest.pictures != counts.files || manifest.pictureBytes != counts.bytes
        ) badFile("The checksum does not match")
        return manifest
    }

    private class PartCounts(var files: Int = 0, var bytes: Long = 0)

    private inner class ZipParts(private val mms: Int, parts: List<MmsPart>, private val counts: PartCounts) : PartSource {
        private val left = parts.iterator()
        private var files = 0
        private var open: Pair<String, EntryInputStream>? = null

        override suspend fun next(): Pair<MmsPart, InputStream?>? {
            open?.let { (name, stream) -> counts.bytes += close(name, stream) }
            open = null
            if (!left.hasNext()) return null
            val part = left.next()
            if (part.file == null) return part to null
            val name = mmsEntry(mms, (files++).toString())
            if (nextName() != name) badFile("A picture is missing")
            take()
            counts.files++
            val stream = EntryInputStream(zip, Limits.PART, ::count)
            open = name to stream
            return part to stream
        }
    }

    /** The next entry stays the next one until [take]. */
    private fun nextName(): String? {
        if (peeked == null) peeked = zip.nextEntry?.name
        return peeked
    }

    private fun take(): String = peeked!!.also { peeked = null }

    private fun <T> readJson(name: String, serializer: KSerializer<T>, limit: Int): T { take(); return readBody(name, serializer, limit) }

    private fun <T> readBody(name: String, serializer: KSerializer<T>, limit: Int): T =
        readEntry(name, limit.toLong()) { backupJson.decodeFromString(serializer, String(it.readLimited(limit))) }

    private inline fun <T> readEntry(name: String, limit: Long, read: (InputStream) -> T): T {
        val stream = EntryInputStream(zip, limit, ::count)
        return read(stream).also { close(name, stream) }
    }

    private fun close(name: String, stream: EntryInputStream): Long {
        val sha256 = stream.finish()
        hash.add(name, stream.size, sha256)
        return stream.size
    }

    private fun count(bytes: Int) {
        unpacked += bytes
        if (unpacked > Limits.RATIO_FROM && unpacked / Limits.RATIO > raw.count) badFile("The file unpacks to far too much")
    }

    private companion object { val APP_NAME = Regex("app/([a-z]{1,40})\\.json") }
}
