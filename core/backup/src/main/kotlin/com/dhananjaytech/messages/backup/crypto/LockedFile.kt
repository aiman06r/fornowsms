package com.dhananjaytech.messages.backup.crypto

import com.dhananjaytech.messages.backup.BackupException
import com.dhananjaytech.messages.backup.BackupProblem
import com.dhananjaytech.messages.backup.badFile
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.MessageDigest
import javax.crypto.Cipher

/*
 * A locked backup: magic (8 bytes), header length (4 bytes), header (JSON), then chunks of AES-256-GCM.
 * The nonce of a chunk is 7 random bytes, its number (4 bytes) and 1 for the last chunk (1 byte), the "STREAM" way
 * that age and Tink also use. So a chunk that is changed, moved, missing or added is found, and so is a file that
 * was cut off. The header is part of the check of every chunk.
 */

private val MAGIC = "SMSBKUP1".toByteArray()
private const val CHUNK = 64 * 1024
private const val MAX_HEADER = 16 * 1024
private const val PREFIX_BYTES = 7

private val headerJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

@Serializable
internal data class LockedHeader(
    val version: Int = 1,
    val cipher: String = "AES-256-GCM",
    val kdf: String = "PBKDF2-HMAC-SHA256",
    val recipe: PasswordRecipe,
    val byPassword: WrappedKey,
    val byRecovery: WrappedKey? = null,
    val chunk: Int = CHUNK,
    val prefix: String = randomBytes(PREFIX_BYTES).base64(),
)

private class ChunkCipher(private val key: ByteArray, header: ByteArray, prefix: ByteArray) {
    private val extra = MessageDigest.getInstance("SHA-256").digest(header)
    private val nonce = ByteBuffer.allocate(NONCE_BYTES).put(prefix)
    private var number = 0

    fun run(mode: Int, data: ByteArray, length: Int, last: Boolean): ByteArray {
        if (number == Int.MAX_VALUE) badFile("Too many chunks")
        nonce.putInt(PREFIX_BYTES, number++).put(NONCE_BYTES - 1, if (last) 1 else 0)
        return gcm(mode, key, nonce.array().copyOf(), extra).doFinal(data, 0, length)
    }
}

/** Closing writes the last chunk and closes [out]. A file that was not closed cannot be opened, which is the aim. */
internal class LockingOutputStream(private val out: OutputStream, lock: BackupLock) : OutputStream() {
    /** Opens this one file again for the check after writing. */
    val fileKey: ByteArray = randomBytes(KEY_BYTES)
    private val cipher: ChunkCipher
    private val buffer = ByteArray(CHUNK)
    private var filled = 0
    private var closed = false

    init {
        val header = LockedHeader(
            recipe = lock.recipe,
            byPassword = WrappedKey.wrap(fileKey, lock.passwordKey.fromBase64(), "password"),
            byRecovery = lock.recoveryKey?.let { WrappedKey.wrap(fileKey, it.fromBase64(), "recovery") },
        )
        val bytes = headerJson.encodeToString(LockedHeader.serializer(), header).toByteArray()
        DataOutputStream(out).apply { write(MAGIC); writeInt(bytes.size); write(bytes); flush() }
        cipher = ChunkCipher(fileKey, bytes, header.prefix.fromBase64())
    }

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    override fun write(b: ByteArray, off: Int, len: Int) {
        var from = off
        var left = len
        while (left > 0) {
            // A full buffer waits until more data comes, because only then it is not the last chunk.
            if (filled == CHUNK) writeChunk(last = false)
            val take = minOf(left, CHUNK - filled)
            System.arraycopy(b, from, buffer, filled, take)
            filled += take; from += take; left -= take
        }
    }

    private fun writeChunk(last: Boolean) {
        out.write(cipher.run(Cipher.ENCRYPT_MODE, buffer, filled, last))
        filled = 0
    }

    override fun flush() = out.flush()

    override fun close() {
        if (closed) return
        closed = true
        out.use { writeChunk(last = true); it.flush() }
    }
}

private class UnlockingInputStream(private val input: InputStream, private val cipher: ChunkCipher, chunk: Int) : InputStream() {
    private val sealed = ByteArray(chunk + TAG_BYTES)
    private var plain = ByteArray(0)
    private var at = 0
    private var ahead = input.read()
    private var done = false

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        while (at == plain.size) { if (done) return -1; nextChunk() }
        val take = minOf(len, plain.size - at)
        System.arraycopy(plain, at, b, off, take)
        at += take
        return take
    }

    private fun nextChunk() {
        if (ahead < 0) badFile("The file ends too early")
        sealed[0] = ahead.toByte()
        val size = 1 + readFully(input, sealed, 1)
        ahead = if (size == sealed.size) input.read() else -1
        done = ahead < 0
        plain = try {
            cipher.run(Cipher.DECRYPT_MODE, sealed, size, last = done)
        } catch (e: GeneralSecurityException) {
            badFile("The file was changed or cut off", e)
        }
        at = 0
    }

    override fun close() = input.close()
}

private fun readFully(input: InputStream, into: ByteArray, from: Int): Int {
    var count = 0
    while (from + count < into.size) {
        val read = input.read(into, from + count, into.size - from - count)
        if (read < 0) break
        count += read
    }
    return count
}

/** The readable bytes of a backup. [fileKey] is null for a file without a password. */
class OpenedBackup internal constructor(val input: InputStream, val fileKey: ByteArray?)

object LockedFile {
    fun isLocked(firstBytes: ByteArray): Boolean = firstBytes.size >= MAGIC.size && firstBytes.copyOf(MAGIC.size).contentEquals(MAGIC)

    /** Opens a file with or without a password. [input] must be buffered and at its start. */
    fun open(input: InputStream, unlock: Unlock?): OpenedBackup {
        require(input.markSupported())
        input.mark(MAGIC.size)
        val start = ByteArray(MAGIC.size)
        val size = readFully(input, start, 0)
        input.reset()
        if (size < MAGIC.size || !isLocked(start)) return OpenedBackup(input, null)
        if (unlock == null) throw BackupException(BackupProblem.PASSWORD_NEEDED)

        val data = DataInputStream(input)
        val bytes = try {
            data.skipBytes(MAGIC.size)
            val length = data.readInt()
            if (length !in 1..MAX_HEADER) badFile("Header size")
            ByteArray(length).also(data::readFully)
        } catch (e: EOFException) {
            badFile("The file ends in the header", e)
        }
        return try {
            val header = headerJson.decodeFromString(LockedHeader.serializer(), String(bytes))
            if (header.version != 1 || header.cipher != "AES-256-GCM" || header.kdf != "PBKDF2-HMAC-SHA256") throw BackupException(BackupProblem.NEWER_FILE)
            if (header.chunk !in 1024..(1024 * 1024)) badFile("Chunk size")
            val key = when (unlock) {
                is Unlock.Password -> header.byPassword.open(header.recipe.key(unlock.text), "password")
                is Unlock.Recovery -> (header.byRecovery ?: throw BackupException(BackupProblem.WRONG_PASSWORD, "No recovery key in this file")).open(unlock.key.key(), "recovery")
                is Unlock.FileKey -> unlock.key
            }
            val prefix = header.prefix.fromBase64()
            if (prefix.size != PREFIX_BYTES) badFile("Nonce size")
            OpenedBackup(UnlockingInputStream(input, ChunkCipher(key, bytes, prefix), header.chunk), key)
        } catch (e: IllegalArgumentException) { // bad JSON or base64
            badFile("Header", e)
        }
    }
}
