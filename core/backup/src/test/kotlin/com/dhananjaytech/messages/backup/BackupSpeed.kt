package com.dhananjaytech.messages.backup

import com.dhananjaytech.messages.backup.appdata.MessageMarks
import com.dhananjaytech.messages.backup.crypto.BackupLock
import com.dhananjaytech.messages.backup.crypto.LockedFile
import com.dhananjaytech.messages.backup.crypto.LockingOutputStream
import com.dhananjaytech.messages.backup.crypto.Unlock
import com.dhananjaytech.messages.backup.drive.DriveAccess
import com.dhananjaytech.messages.backup.drive.DriveClient
import com.dhananjaytech.messages.backup.drive.UploadJob
import com.dhananjaytech.messages.backup.format.BackupInfo
import com.dhananjaytech.messages.backup.format.BackupReader
import com.dhananjaytech.messages.backup.format.BackupWriter
import com.dhananjaytech.messages.backup.format.FORMAT
import com.dhananjaytech.messages.backup.format.FORMAT_VERSION
import com.dhananjaytech.messages.backup.format.MessageVisitor
import com.dhananjaytech.messages.backup.format.hex
import com.dhananjaytech.messages.backup.store.MessageRef
import com.dhananjaytech.messages.backup.store.MessageStore
import com.dhananjaytech.messages.backup.store.MmsRecord
import com.dhananjaytech.messages.backup.store.PartSource
import com.dhananjaytech.messages.backup.store.SmsRecord
import com.dhananjaytech.messages.backup.store.StoreCounts
import com.dhananjaytech.messages.backup.store.StoredMms
import com.dhananjaytech.messages.backup.store.StoredSms
import kotlinx.coroutines.runBlocking
import org.junit.Ignore
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.Deflater

/** Not a test: how long each stage of a large backup takes. Remove @Ignore to measure; the numbers are in docs/build/BACKUP.md. */
@Ignore("Takes half a minute and 2 GB of disk")
class BackupSpeed {
    @get:Rule val temp = TemporaryFolder()
    private lateinit var pictureFile: File

    private inner class LargePhone : MessageStore {
        override fun counts() = StoreCounts(COUNT, PICTURES)
        override suspend fun readSms(onGroup: suspend (List<StoredSms>) -> Unit) = (0 until COUNT step 500).forEach { from ->
            onGroup((from until from + 500).map { StoredSms(MessageRef(MessageRef.Kind.SMS, it + 1L), sms(it, INDIAN[it % 10] + " " + "text $it ".repeat(10))) })
        }
        override suspend fun readMms(onEach: suspend (StoredMms) -> Unit) = repeat(PICTURES) { onEach(StoredMms(MessageRef(MessageRef.Kind.MMS, it + 1L), mms(it), listOf(1L, 2L))) }
        override fun sms(id: Long): SmsRecord? = null
        override fun mms(id: Long): MmsRecord? = null
        override fun copyNumber(ref: MessageRef) = 0
        override fun openPart(partId: Long): InputStream = pictureFile.inputStream()
        override fun canWrite() = false
        override suspend fun insertSms(messages: List<SmsRecord>): List<Long?> = error("read only")
        override suspend fun insertMms(mms: MmsRecord, parts: PartSource): Long? = error("read only")
        override fun lacksPictures(mmsId: Long) = false
        override suspend fun addPictures(mmsId: Long, parts: PartSource) = false
        override fun removeHalfWrittenMms() = Unit
    }

    private fun time(what: String, megabytes: Long = 2048, work: () -> Unit): Double {
        val start = System.nanoTime()
        work()
        val seconds = (System.nanoTime() - start) / 1e9
        println("SPEED %-34s %6.1f s  %6.0f MB/s".format(what, seconds, megabytes / seconds))
        return seconds
    }

    @Test fun `each stage of a backup with 2 GB of pictures`() = runBlocking<Unit> {
        pictureFile = temp.newFile("picture").apply { writeBytes(java.util.Random(1).let { r -> ByteArray(PICTURE).also(r::nextBytes) }) }
        val phone = LargePhone()
        val info = BackupInfo(FORMAT, FORMAT_VERSION, 1_766_600_000_000L, "Test phone")
        suspend fun write(out: OutputStream) = BackupWriter(out, info, { emptyMap<MessageRef, MessageMarks>() }).write(emptyMap(), phone)
        fun nowhere() = OutputStream.nullOutputStream()

        val block = pictureFile.readBytes()
        val deflated = ByteArray(PICTURE * 2)
        fun primitive(what: String, run: () -> Unit) = time(what, 512) { repeat(1024) { run() } }
        for (level in listOf(Deflater.BEST_SPEED, Deflater.NO_COMPRESSION)) Deflater(level, true).run {
            primitive("only deflate, level $level (512 MB)") { reset(); setInput(block); finish(); while (!finished()) deflate(deflated) }
        }
        primitive("only SHA-256 (512 MB)") { MessageDigest.getInstance("SHA-256").digest(block) }
        primitive("only CRC-32 (512 MB)") { CRC32().update(block) }

        time("1 read SMS and pictures") { runBlocking {
            phone.readSms { }
            val buffer = ByteArray(32 * 1024)
            phone.readMms { phone.openPart(2).use { while (it.read(buffer) >= 0) Unit } }
        } }
        time("1-2 read, pack") { runBlocking { write(nowhere()) } }
        val lock = BackupLock.create("long password", null)
        time("1-3 read, pack, encrypt") { runBlocking { write(LockingOutputStream(nowhere(), lock)) } }
        val file = File(temp.root, "locked")
        lateinit var key: ByteArray
        time("1-4 read, pack, encrypt, write") { runBlocking {
            val out = java.io.FileOutputStream(file)
            val locking = LockingOutputStream(object : java.io.FilterOutputStream(out) {
                override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
                override fun close() { out.fd.sync(); out.close() }
            }.buffered(64 * 1024), lock)
            key = locking.fileKey
            write(locking)
        } }
        time("5 check") { runBlocking { BackupReader(LockedFile.open(file.inputStream().buffered(64 * 1024), Unlock.FileKey(key)).input).read(object : MessageVisitor {}) } }
        time("6 SHA-256 of the file") {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { val buffer = ByteArray(64 * 1024); while (true) { val n = it.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) } }
        }
        println("SPEED file ${file.length() / 1024 / 1024} MB")
        file.delete()

        val part = File(temp.root, "part").apply { outputStream().use { out -> repeat(128) { out.write(block) } } }
        val job = UploadJob("a", "application/zip", part.length(), MessageDigest.getInstance("SHA-256").digest(part.readBytes()).hex())
        FakeDrive().use { drive ->
            val access = object : DriveAccess { override suspend fun token() = "token-1"; override suspend fun forget(token: String) = Unit }
            time("7 upload to this computer (64 MB)", 64) { runBlocking { DriveClient(access, drive.url).upload(part, job, {}, {}) } }
        }
    }

    private companion object {
        const val COUNT = 100_000
        const val PICTURE = 512 * 1024
        const val PICTURES = 4096
    }
}
