package com.dhananjaytech.messages.backup

import com.dhananjaytech.messages.backup.appdata.MessageMarks
import com.dhananjaytech.messages.backup.format.BackupReader
import com.dhananjaytech.messages.backup.format.FORMAT
import com.dhananjaytech.messages.backup.format.Limits
import com.dhananjaytech.messages.backup.format.MessageVisitor
import com.dhananjaytech.messages.backup.local.BackupFiles
import com.dhananjaytech.messages.backup.local.DocumentsFolder
import com.dhananjaytech.messages.backup.store.MessageRef
import com.dhananjaytech.messages.backup.store.MmsPart
import com.dhananjaytech.messages.model.CategoryId
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackupFormatTest {
    @get:Rule val temp = TemporaryFolder()

    private fun phone() = FakePhone().apply {
        INDIAN.forEachIndexed { i, text -> store.add(sms(i, text)) }
        val starred = store.add(sms(50, "Star me", type = 2))
        data.marks[MessageRef(MessageRef.Kind.SMS, starred)] = MessageMarks(starred = true, category = CategoryId("own-school"))
        store.add(mms(1), picture(100_000))
        store.add(mms(2, withPicture = false), ByteArray(0))
    }

    private fun entries(zip: ByteArray): List<Pair<String, ByteArray>> = ZipInputStream(zip.inputStream()).use { input ->
        generateSequence { input.nextEntry }.map { it.name to input.readBytes() }.toList()
    }

    private fun zip(entries: List<Pair<String, ByteArray>>) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip -> entries.forEach { (name, bytes) -> zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry() } }
    }.toByteArray()

    @Test fun `messages, emoji, Indian scripts, pictures and marks come back the same`() = runBlocking {
        val phone = phone()
        val (read, manifest) = readAll(phone.write())
        assertEquals(phone.store.sms.values.map { it.body }, read.sms.map { it.body })
        assertEquals(phone.store.sms.values.toList(), read.sms.map { it.copy(marks = MessageMarks()) })
        assertEquals(MessageMarks(starred = true, category = CategoryId("own-school")), read.sms.last().marks)
        assertEquals(phone.store.mms.values.map { it.parts.map { p -> p.copy(file = null) } }, read.mms.map { it.first.parts.map { p -> p.copy(file = null) } })
        assertContentEquals(picture(100_000), read.mms[0].second.single())
        assertEquals(listOf(11, 2, 1), listOf(manifest.sms, manifest.mms, manifest.pictures))
        assertEquals(100_000, manifest.pictureBytes)
    }

    /** Backups made under an older name of the app must open, so nothing here may follow the name. */
    @Test fun `files, folder and format do not have the name of the app`() {
        assertEquals("sms-backup-20261225-030000-4f9c2a.zip", BackupFiles.name(1_798_167_600_000, "4f9c2a", locked = false))
        assertEquals("sms-backup-20261225-030000-4f9c2a.smsbackup", BackupFiles.name(1_798_167_600_000, "4f9c2a", locked = true))
        assertTrue(DocumentsFolder.NAME.endsWith("/Messages")) // "Documents" comes from Android
        assertEquals("sms-backup", FORMAT)
    }

    @Test fun `an empty phone gives a valid backup`() = runBlocking { assertEquals(0, readAll(FakePhone().write()).second.messages) }

    @Test fun `an unreadable contact card makes the backup incomplete`() = runBlocking {
        val phone = FakePhone()
        val message = mms(1)
        val card = MmsPart("text/x-vcard", name = "contact.vcf")
        phone.store.add(message.copy(parts = message.parts.dropLast(1) + card), "BEGIN:VCARD\nEND:VCARD".toByteArray())
        assertTrue(readAll(phone.write()).second.isWhole)
        phone.store.onOpenPart = { throw java.io.IOException("unreadable card") }
        val manifest = readAll(phone.write()).second
        assertEquals(1, manifest.missing)
        assertTrue(!manifest.isWhole)
    }

    @Test fun `only requested media counts as missing when parts have no files`() = runBlocking {
        val phone = FakePhone()
        val message = mms(1)
        phone.store.add(message.copy(parts = message.parts + MmsPart("text/plain") + MmsPart("application/smil")), byteArrayOf())
        phone.store.pictures.clear()
        assertEquals(1, readAll(phone.write()).second.missing)
        assertTrue(readAll(phone.write(pictures = false)).second.isWhole)
    }

    @Test fun `pictures can be left out, the text stays`() = runBlocking {
        val (read, manifest) = readAll(phone().write(pictures = false))
        assertEquals(0, manifest.pictures)
        assertEquals("Photo 1", read.mms[0].first.parts[0].text)
        assertNull(read.mms[0].first.parts[1].file)
    }

    @Test fun `a file that was cut off anywhere is refused`() = runBlocking {
        val file = phone().write()
        for (cut in (0 until file.size step 1009) + (file.size - 30 until file.size)) {
            assertEquals(BackupProblem.BAD_FILE, problemOf { readAll(file.copyOf(cut)) }, "cut at $cut of ${file.size}")
        }
    }

    @Test fun `a changed byte is found or changes nothing that we read`() = runBlocking {
        val file = phone().write()
        val before = readAll(file).first
        var found = 0
        for (at in file.indices step 211) {
            val changed = file.copyOf().also { it[at] = (it[at].toInt() xor 4).toByte() }
            var after: Collected? = null
            val problem = problemOf { after = readAll(changed).first }
            if (problem != null) found++ else { assertEquals(before.sms, after!!.sms, "byte $at"); assertEquals(before.app, after.app) }
        }
        assertTrue(found > 100, "found $found")
    }

    @Test fun `content that was exchanged by hand does not match the checksum`() = runBlocking {
        val changed = entries(phone().write()).map { (name, bytes) -> name to if (name.startsWith("sms/")) String(bytes).replace("Star me", "Send me money").toByteArray() else bytes }
        assertEquals(BackupProblem.BAD_FILE, problemOf { readAll(zip(changed)) })
    }

    @Test fun `entry names that point outside are refused`() = runBlocking {
        val good = entries(phone().write())
        for (bad in listOf("../../databases/messages.db", "/data/data/x", "app/../../x.json", "sms/../../x.jsonl", "app/x/y.json", "C:\\x", "extra.txt")) {
            for (at in listOf(1, good.size - 1, good.size)) {
                val with = good.toMutableList().apply { add(at, bad to "[]".toByteArray()) }
                assertEquals(BackupProblem.BAD_FILE, problemOf { readAll(zip(with)) }, "$bad at $at")
            }
        }
    }

    @Test fun `missing, moved and wrong entries are refused`() = runBlocking {
        val good = entries(phone().write())
        good.indices.forEach { gone -> assertEquals(BackupProblem.BAD_FILE, problemOf { readAll(zip(good.filterIndexed { i, _ -> i != gone })) }, good[gone].first) }
        assertEquals(BackupProblem.BAD_FILE, problemOf { readAll(zip(listOf("photo.jpg" to ByteArray(10)))) })
        assertEquals(BackupProblem.BAD_FILE, problemOf { readAll("Hello, this is no zip file".toByteArray()) })
        assertEquals(BackupProblem.BAD_FILE, problemOf { readAll(ByteArray(0)) })
    }

    @Test fun `a file of a newer app says so`() = runBlocking {
        val newer = entries(phone().write()).map { (name, bytes) -> name to if (name == "info.json") String(bytes).replace("\"version\":1", "\"version\":2").toByteArray() else bytes }
        assertEquals(BackupProblem.NEWER_FILE, problemOf { readAll(zip(newer)) })
    }

    @Test fun `a version that never was is a bad file`() = runBlocking {
        for (version in listOf(0, -1)) {
            val bad = entries(phone().write()).map { (name, bytes) -> name to if (name == "info.json") String(bytes).replace("\"version\":1", "\"version\":$version").toByteArray() else bytes }
            assertEquals(BackupProblem.BAD_FILE, problemOf { readAll(zip(bad)) })
            // The checksum would refuse this one all the same, but only at its end.
            val seen = Collected()
            assertEquals(BackupProblem.BAD_FILE, problemOf { BackupReader(zip(bad).inputStream()).read(seen) })
            assertEquals(0, seen.app.size)
        }
    }

    /** 1 GB of zeros in about 1 MB. */
    @Test fun `zip bombs stop early`() = runBlocking {
        val good = entries(FakePhone().write())
        val record = """{"date":1,"box":1,"parts":[{"contentType":"image/jpeg","file":"0"},{"contentType":"image/jpeg","file":"1"},{"contentType":"image/jpeg","file":"2"}]}"""
        fun bomb(name: String, vararg before: Pair<String, ByteArray>, size: Long): File = temp.newFile().also { file ->
            ZipOutputStream(file.outputStream()).use { zip ->
                (good.filter { it.first != "manifest.json" } + before).forEach { (n, b) -> zip.putNextEntry(ZipEntry(n)); zip.write(b); zip.closeEntry() }
                zip.putNextEntry(ZipEntry(name))
                zip.zeros(size)
                zip.closeEntry()
            }
            assertTrue(file.length() < 3_000_000)
        }
        val gigabyte = 1024L * 1024 * 1024
        assertEquals(BackupProblem.BAD_FILE, problemOf { BackupReader(bomb("mms/000001/0", "mms/000001/message.json" to record.toByteArray(), size = gigabyte).inputStream()).read(object : MessageVisitor {}) })
        assertEquals(BackupProblem.BAD_FILE, problemOf { BackupReader(bomb("sms/000001.jsonl", size = gigabyte).inputStream()).read(object : MessageVisitor {}) })
        assertEquals(BackupProblem.BAD_FILE, problemOf { BackupReader(bomb("app/x.json", size = Limits.SMALL_JSON + 1L).inputStream()).read(object : MessageVisitor {}) })
    }

    private fun OutputStream.zeros(size: Long) { val block = ByteArray(1024 * 1024); repeat((size / block.size).toInt()) { write(block) }; write(block, 0, (size % block.size).toInt()) }

    @Test fun `half an emoji comes back exactly`() = runBlocking {
        val texts = listOf("a\uD83Db", "\uDE00 start", "end \uD83D", "\uDE00\uD83D", "whole \uD83D\uDE00", "\\\uD83D\"")
        val phone = FakePhone().apply { texts.forEachIndexed { i, text -> store.add(sms(i, text)) }; store.add(mms(1, "x\uD83D"), picture(10)) }
        val read = readAll(phone.write()).first
        assertEquals(texts, read.sms.map { it.body })
        assertEquals("x\uD83D", read.mms.single().first.parts[0].text)
    }

    @Test fun `many large app parts together are refused`() = runBlocking {
        val info = entries(FakePhone().write()).first()
        val parts = ('a'..'t').map { "app/part$it.json" to ByteArray(1024 * 1024) { ' '.code.toByte() } }
        val seen = Collected()
        assertEquals(BackupProblem.BAD_FILE, problemOf { BackupReader(zip(listOf(info) + parts).inputStream()).read(seen) })
        assertTrue(seen.app.size <= 16, "${seen.app.size}")
    }
}
