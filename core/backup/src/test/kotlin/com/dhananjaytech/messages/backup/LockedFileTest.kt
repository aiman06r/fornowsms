package com.dhananjaytech.messages.backup

import com.dhananjaytech.messages.backup.crypto.BackupLock
import com.dhananjaytech.messages.backup.crypto.LockedFile
import com.dhananjaytech.messages.backup.crypto.LockingOutputStream
import com.dhananjaytech.messages.backup.crypto.RecoveryKey
import com.dhananjaytech.messages.backup.crypto.Unlock
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.random.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class LockedFileTest {
    private val chunk = 64 * 1024

    private fun lock(data: ByteArray, with: BackupLock = LOCK): Pair<ByteArray, ByteArray> {
        val out = ByteArrayOutputStream()
        val locking = LockingOutputStream(out, with)
        locking.use { it.write(data) }
        return out.toByteArray() to locking.fileKey
    }

    private fun open(file: ByteArray, with: Unlock?) = LockedFile.open(file.inputStream(), with).input.readBytes()

    @Test fun `every size comes back the same`() {
        for (size in listOf(0, 1, chunk - 1, chunk, chunk + 1, 3 * chunk, 3 * chunk + 5)) {
            val data = Random(size).nextBytes(size)
            val (file, key) = lock(data)
            assertContentEquals(data, open(file, Unlock.FileKey(key)), "size $size")
        }
    }

    @Test fun `password and recovery key open the file, others do not`() {
        val data = "secret कोड".toByteArray()
        val (file, _) = lock(data)
        assertContentEquals(data, open(file, Unlock.Password(PASSWORD)))
        assertContentEquals(data, open(file, Unlock.Recovery(assertNotNull(RecoveryKey.parse(RECOVERY.text.lowercase().replace("-", " ").replace('0', 'o').replace('1', 'l'))))))
        assertEquals(BackupProblem.WRONG_PASSWORD, problemOf { open(file, Unlock.Password("wrong password")) })
        assertEquals(BackupProblem.WRONG_PASSWORD, problemOf { open(file, Unlock.Recovery(RecoveryKey.create())) })
        assertEquals(BackupProblem.PASSWORD_NEEDED, problemOf { open(file, null) })
        assertNull(RecoveryKey.parse("my normal password"))
        assertFalse(String(file, Charsets.ISO_8859_1).contains("secret"))
    }

    @Test fun `the same Hindi password works however the keyboard writes it`() {
        val (file, _) = lock(byteArrayOf(1), BackupLock.create("\u0958\u0932\u092E-pass", null)) // one code point
        assertContentEquals(byteArrayOf(1), open(file, Unlock.Password("\u0915\u093C\u0932\u092E-pass"))) // two code points
    }

    @Test fun `a file that was cut off anywhere is refused`() {
        val (file, key) = lock(Random(1).nextBytes(3 * chunk))
        val body = file.size - 3 * (chunk + 16)
        // Also exactly between two chunks, where each chunk alone is still correct.
        val cuts = listOf(8, 11, 40, body, body + 1, body + chunk + 16, body + 2 * (chunk + 16), file.size - 1)
        for (cut in cuts) assertEquals(BackupProblem.BAD_FILE, problemOf { open(file.copyOf(cut), Unlock.FileKey(key)) }, "cut at $cut")
    }

    @Test fun `any changed byte is found`() {
        val (file, key) = lock(Random(2).nextBytes(chunk + 100))
        for (at in 8 until file.size step 997) {
            val changed = file.copyOf().also { it[at] = (it[at].toInt() xor 1).toByte() }
            assertNotNull(problemOf { open(changed, Unlock.FileKey(key)) }, "byte $at")
        }
    }

    @Test fun `chunks that change places or are added are found`() {
        val (file, key) = lock(Random(3).nextBytes(3 * chunk))
        val sealed = chunk + 16
        val start = file.size - 3 * sealed
        val swapped = file.copyOf().also {
            file.copyInto(it, start, start + sealed, start + 2 * sealed)
            file.copyInto(it, start + sealed, start, start + sealed)
        }
        assertEquals(BackupProblem.BAD_FILE, problemOf { open(swapped, Unlock.FileKey(key)) })
        assertEquals(BackupProblem.BAD_FILE, problemOf { open(file + file.copyOfRange(file.size - sealed, file.size), Unlock.FileKey(key)) })
        assertEquals(BackupProblem.BAD_FILE, problemOf { open(file + byteArrayOf(0), Unlock.FileKey(key)) })
    }

    @Test fun `two files with one password share no key`() {
        val data = ByteArray(1000)
        assertFalse(lock(data).first.takeLast(1000) == lock(data).first.takeLast(1000))
    }

    @Test fun `a header that asks for endless work is refused`() {
        val (file, _) = lock(ByteArray(10))
        val text = String(file, Charsets.ISO_8859_1)
        val changed = text.replace("\"iterations\":600000", "\"iterations\":999999999")
        val grown = changed.length - text.length
        val bytes = changed.toByteArray(Charsets.ISO_8859_1).also { it[11] = (it[11] + grown).toByte() }
        assertEquals(BackupProblem.BAD_FILE, problemOf { open(bytes, Unlock.Password(PASSWORD)) })
    }

    private companion object {
        const val PASSWORD = "correct horse"
        val RECOVERY = RecoveryKey.create()
        val LOCK = BackupLock.create(PASSWORD, RECOVERY)
    }
}
