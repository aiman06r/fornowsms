package com.dhananjaytech.messages.backup

import com.dhananjaytech.messages.backup.drive.DriveAccess
import com.dhananjaytech.messages.backup.drive.DriveClient
import com.dhananjaytech.messages.backup.drive.UploadJob
import com.dhananjaytech.messages.backup.format.hex
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DriveClientTest {
    @get:Rule val temp = TemporaryFolder()
    private val google = FakeDrive()
    private val access = object : DriveAccess {
        override suspend fun token() = google.goodToken
        override suspend fun forget(token: String) { google.goodToken = "token-2" }
    }
    private val client = DriveClient(access, google.url, chunk = 256 * 1024, pause = {})
    private val data = picture(1_000_000)

    @After fun stop() = google.close()

    private fun file() = File(temp.root, "backup").also { it.writeBytes(data) }
    private fun job(size: Int = data.size) = UploadJob("sms-backup-20261225-030000-4f9c2a.zip", "application/zip", size.toLong(), sha256(data))
    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).hex()

    @Test fun `sends in pieces, to the hidden folder only`() = runBlocking {
        val seen = mutableListOf<Long>()
        val file = client.upload(file(), job(), {}) { seen += it }
        assertContentEquals(data, google.files.getValue(file.id))
        assertEquals(listOf(0L, 262_144, 524_288, 786_432, 1_000_000), seen)
        assertTrue(google.lastMetadata.contains("\"parents\":[\"appDataFolder\"]"))
        assertTrue(google.requests.all { it.contains("Bearer token-1") })
    }

    @Test fun `goes on where a lost connection stopped it`() = runBlocking {
        google.dropAt = 600_000 // the server has a part of the third piece and then hangs up
        val file = client.upload(file(), job(), {}) {}
        assertContentEquals(data, google.files.getValue(file.id))
        assertTrue(google.bytesReceived < data.size + 262_144, "sent again: ${google.bytesReceived}")
    }

    @Test fun `goes on after the app was closed`() = runBlocking {
        var saved = job()
        google.failAfterPieces = 2
        assertEquals(BackupProblem.NO_NETWORK, problemOf { client.upload(file(), saved, { saved = it }) {} })
        google.failAfterPieces = Int.MAX_VALUE
        google.bytesReceived = 0
        val file = DriveClient(access, google.url, chunk = 256 * 1024, pause = {}).upload(file(), saved, {}) {}
        assertContentEquals(data, google.files.getValue(file.id))
        assertEquals(data.size - 2 * 262_144L, google.bytesReceived)
    }

    @Test fun `an old session is replaced by a new one`() = runBlocking {
        val file = client.upload(file(), job().copy(session = google.url + "/upload/session/999"), {}) {}
        assertContentEquals(data, google.files.getValue(file.id))
    }

    @Test fun `asks for a new key once when the old one ended`() = runBlocking {
        google.accepts = "token-2"
        assertEquals("tester@example.com", client.account())
        google.accepts = "none"
        assertEquals(BackupProblem.SIGN_IN_NEEDED, problemOf { client.account() })
    }

    @Test fun `says when Drive is full`() = runBlocking {
        google.refuse = "storageQuotaExceeded"
        assertEquals(BackupProblem.NO_SPACE, problemOf { client.upload(file(), job(), {}) {} })
    }

    @Test fun `a copy that is not the same is deleted and reported`() = runBlocking {
        assertEquals(BackupProblem.OTHER, problemOf { client.upload(file(), job().copy(sha256 = "00"), {}) {} })
        assertTrue(google.files.isEmpty())
    }

    @Test fun `messages are never sent to an address outside Google`() = runBlocking {
        google.sessionUrl = "http://evil.example/upload/1"
        assertEquals(BackupProblem.OTHER, problemOf { client.upload(file(), job(), {}) {} })
        assertEquals(0, google.bytesReceived)
    }

    @Test fun `lists all pages, downloads and deletes`() = runBlocking {
        repeat(3) { google.put("f$it", picture(300_000, it)) }
        val files = client.list()
        assertEquals(listOf("f0", "f1", "f2"), files.map { it.id })
        val target = File(temp.root, "download")
        client.download(files[1], target) {}
        assertContentEquals(picture(300_000, 1), target.readBytes())
        assertEquals(BackupProblem.NO_NETWORK, problemOf { client.download(files[1].copy(sha256Checksum = "00"), target) {} })
        client.delete("f1")
        client.delete("f1") // already gone is fine
        assertEquals(setOf("f0", "f2"), google.files.keys)
    }

    @Test fun `a file that disappears ends the upload`() = runBlocking {
        val file = file()
        google.onPiece = { if (it == 1) file.delete() }
        assertEquals(BackupProblem.OTHER, problemOf { client.upload(file, job(), {}) {} })
    }

    @Test fun `no network is no network`() = runBlocking {
        google.close()
        assertEquals(BackupProblem.NO_NETWORK, problemOf { client.list() })
    }
}
