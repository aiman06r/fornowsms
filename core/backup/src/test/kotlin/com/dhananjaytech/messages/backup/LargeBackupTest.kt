package com.dhananjaytech.messages.backup

import com.dhananjaytech.messages.backup.appdata.MessageMarks
import com.dhananjaytech.messages.backup.crypto.BackupLock
import com.dhananjaytech.messages.backup.crypto.LockedFile
import com.dhananjaytech.messages.backup.crypto.LockingOutputStream
import com.dhananjaytech.messages.backup.crypto.Unlock
import com.dhananjaytech.messages.backup.exchange.XmlExport
import com.dhananjaytech.messages.backup.exchange.XmlImport
import com.dhananjaytech.messages.backup.format.BackupInfo
import com.dhananjaytech.messages.backup.format.BackupReader
import com.dhananjaytech.messages.backup.format.BackupWriter
import com.dhananjaytech.messages.backup.format.FORMAT
import com.dhananjaytech.messages.backup.format.FORMAT_VERSION
import com.dhananjaytech.messages.backup.format.MessageFeed
import com.dhananjaytech.messages.backup.restore.Restorer
import com.dhananjaytech.messages.backup.store.MessageRef
import com.dhananjaytech.messages.backup.store.MessageStore
import com.dhananjaytech.messages.backup.store.MmsRecord
import com.dhananjaytech.messages.backup.store.PartSource
import com.dhananjaytech.messages.backup.store.SmsRecord
import com.dhananjaytech.messages.backup.store.StoreCounts
import com.dhananjaytech.messages.backup.store.StoredMms
import com.dhananjaytech.messages.backup.store.StoredSms
import com.dhananjaytech.messages.model.BackupTarget
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.BackupSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.InputStream
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 100,000 SMS and three videos of 40 MB. All of it in memory would be more than 250 MB; the limit here is 40 MB. */
class LargeBackupTest {
    @get:Rule val temp = TemporaryFolder()

    private val memory = Memory()

    /** Makes every message when it is asked for, and keeps none. */
    private inner class EndlessPhone(private val filled: Boolean) : MessageStore {
        var written = 0
        var videoBytes = 0L
        override fun counts() = if (filled) StoreCounts(COUNT, 3) else StoreCounts(0, 0)
        override suspend fun readSms(onGroup: suspend (List<StoredSms>) -> Unit) {
            if (filled) (0 until COUNT step 500).forEach { from ->
                if (from % 10_000 == 0) memory.look()
                onGroup((from until from + 500).map { StoredSms(MessageRef(MessageRef.Kind.SMS, it + 1L), sms(it, INDIAN[it % 10] + " " + "text $it ".repeat(20))) })
            }
        }
        override suspend fun readMms(onEach: suspend (StoredMms) -> Unit) {
            if (filled) repeat(3) { onEach(StoredMms(MessageRef(MessageRef.Kind.MMS, it + 1L), mms(it), listOf(1L, 2L))) }
        }
        override fun sms(id: Long): SmsRecord? = null
        override fun mms(id: Long): MmsRecord? = null
        override fun copyNumber(ref: MessageRef) = 0
        override fun openPart(partId: Long): InputStream = Noise(VIDEO)
        override fun canWrite() = true
        override suspend fun insertSms(messages: List<SmsRecord>): List<Long?> {
            if (written % 10_000 == 0) memory.look()
            return messages.map { (++written).toLong() }
        }
        override suspend fun insertMms(mms: MmsRecord, parts: PartSource): Long {
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val (_, bytes) = parts.next() ?: break
                if (bytes != null) while (true) { val read = bytes.read(buffer); if (read < 0) break; videoBytes += read }
                memory.look()
            }
            return (++written).toLong()
        }
        override fun removeHalfWrittenMms() = Unit
        override fun lacksPictures(mmsId: Long) = false
        override suspend fun addPictures(mmsId: Long, parts: PartSource) = false
    }

    /** Bytes that cannot be compressed. */
    private class Noise(private val size: Long) : InputStream() {
        private val random = java.util.Random(1)
        private var at = 0L
        override fun read(): Int = if (at++ >= size) -1 else random.nextInt(256)
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (at >= size) return -1
            val block = ByteArray(minOf(len.toLong(), size - at).toInt()).also(random::nextBytes)
            block.copyInto(b, off)
            at += block.size
            return block.size
        }
    }

    private class Memory {
        private val start = used()
        var most = 0L
            private set
        fun look() { most = maxOf(most, used() - start) }
        private fun used(): Long { System.gc(); return Runtime.getRuntime().run { totalMemory() - freeMemory() } }
    }

    @Test fun `100,000 messages with a password need little memory`() = runBlocking {
        val file = File(temp.root, "large")
        val old = EndlessPhone(filled = true)
        val locking = LockingOutputStream(file.outputStream().buffered(), BackupLock.create("long password", null))
        val info = BackupInfo(FORMAT, FORMAT_VERSION, 1, "Test phone")
        val manifest = BackupWriter(locking, info, { emptyMap<MessageRef, MessageMarks>() }).write(emptyMap(), old)
        assertEquals(COUNT + 3, manifest.messages)

        val feed = MessageFeed { BackupReader(LockedFile.open(file.inputStream().buffered(), Unlock.FileKey(locking.fileKey)).input).read(it) }
        val phone = EndlessPhone(filled = false)
        val (result, _) = Restorer(phone, {}).restore(feed) {}
        assertEquals(COUNT + 3, result.added)
        assertEquals(3 * VIDEO, phone.videoBytes)
        report("backup and restore", file)
    }

    @Test fun `100,000 messages are backed up, tested and kept with little memory`() = runBlocking {
        val folder = temp.newFolder("picked")
        val phone = FakePhone(AppSettings(backup = BackupSettings(localFolder = folder.path)))
        val none = object : BackupJobs {
            override suspend fun backUpNow(target: BackupTarget, settings: BackupSettings) = Unit
            override suspend fun restore() = Unit
            override suspend fun schedule(settings: BackupSettings, signedIn: Boolean, after: BackupTarget?, soon: Boolean) = Unit
            override fun cancelRunning() = Unit
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = BackupEngine(
            store = EndlessPhone(filled = true), content = phone.content, settings = phone.settings, documents = DiskDocuments(), sealer = TestSealer, jobs = none, scope = scope,
            files = temp.newFolder("private"), scratch = temp.newFolder("scratch"), google = null,
            network = { Network.FREE }, freeBytes = { Long.MAX_VALUE }, device = "Test phone", appVersion = "1",
        )
        engine.setPassword("long password", "long password")
        assertEquals(Outcome.DONE, engine.runBackup(BackupTarget.LOCAL_FILE))
        var shown = 0
        val watch = scope.launch(Dispatchers.Unconfined) { engine.testing.collect { percent -> if (percent != null && percent >= shown) { memory.look(); shown = percent + 10 } } }
        val check = engine.testBackup()!!
        watch.cancel()
        assertEquals(listOf(null, COUNT + 3, 3), listOf(check.error, check.messages, check.pictures))
        assertTrue(shown > 80)
        val file = folder.listFiles()!!.single()
        assertEquals(mapOf(BackupTarget.LOCAL_FILE to 1) to file.length(), engine.state.value.run { keptFiles to usedBytes })
        report("backup and test", file)
        scope.cancel()
    }

    @Test fun `100,000 messages as XML need little memory`() = runBlocking {
        val file = File(temp.root, "large.xml")
        assertEquals(COUNT + 3, XmlExport(EndlessPhone(filled = true), pictures = true).write(file.outputStream()))
        val phone = EndlessPhone(filled = false)
        val (result, _) = Restorer(phone, {}).restore(XmlImport(File(temp.root, "parts")) { file.inputStream() }) {}
        assertEquals(COUNT + 3, result.added)
        assertEquals(3 * VIDEO, phone.videoBytes)
        report("XML", file)
    }

    private fun report(what: String, file: File) {
        println("$what: file ${file.length() / MB} MB, most memory in use ${memory.most / MB} MB")
        assertTrue(memory.most < 40 * MB, "${memory.most / MB} MB")
    }

    private companion object {
        const val COUNT = 100_000
        const val MB = 1024L * 1024
        const val VIDEO = 40 * MB
    }
}
