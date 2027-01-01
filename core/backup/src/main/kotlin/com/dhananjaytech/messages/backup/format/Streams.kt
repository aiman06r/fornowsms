package com.dhananjaytech.messages.backup.format

import com.dhananjaytech.messages.backup.badFile
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

internal fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }

/** Adds up what every entry contained; see [Manifest.sha256]. */
internal class ContentHash {
    private val digest = MessageDigest.getInstance("SHA-256")
    var entries = 0
        private set

    fun add(name: String, size: Long, sha256: ByteArray) {
        digest.update("$name\n$size\n${sha256.hex()}\n".toByteArray())
        entries++
    }

    fun result(): String = (digest.clone() as MessageDigest).digest().hex()
}

/** Counts bytes and keeps the last 22, where a complete zip has its end mark. */
internal class RawInputStream(input: InputStream, private val onBytes: (total: Long) -> Unit = {}) : FilterInputStream(input) {
    var count = 0L
        private set
    private val tail = ByteArray(END_SIZE)

    override fun read(): Int = super.read().also { if (it >= 0) keep(byteArrayOf(it.toByte()), 0, 1) }

    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) keep(b, off, it) }

    override fun markSupported() = false

    private fun keep(b: ByteArray, off: Int, size: Int) {
        count += size
        onBytes(count)
        val new = minOf(size, END_SIZE)
        System.arraycopy(tail, new, tail, 0, END_SIZE - new)
        System.arraycopy(b, off + size - new, tail, END_SIZE - new, new)
    }

    /** Call at the end of the stream. */
    fun endsLikeZip() = tail[0] == 'P'.code.toByte() && tail[1] == 'K'.code.toByte() && tail[2] == 5.toByte() && tail[3] == 6.toByte()

    private companion object { const val END_SIZE = 22 }
}

/** One zip entry: hashes and counts, stops at [limit], and never closes the zip. */
internal class EntryInputStream(private val zip: InputStream, private val limit: Long, private val onBytes: (Int) -> Unit) : InputStream() {
    private val digest = MessageDigest.getInstance("SHA-256")
    var size = 0L
        private set

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val read = zip.read(b, off, len)
        if (read > 0) {
            size += read
            if (size > limit) badFile("An entry is too large")
            onBytes(read)
            digest.update(b, off, read)
        }
        return read
    }

    /** Reads what is left and gives the checksum. */
    fun finish(): ByteArray {
        val rest = ByteArray(16 * 1024)
        while (read(rest, 0, rest.size) >= 0) Unit
        return digest.digest()
    }

    override fun close() = Unit
}

internal class EntryOutputStream(private val zip: OutputStream) : OutputStream() {
    private val digest = MessageDigest.getInstance("SHA-256")
    var size = 0L
        private set

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    override fun write(b: ByteArray, off: Int, len: Int) {
        zip.write(b, off, len)
        digest.update(b, off, len)
        size += len
    }

    fun sha256(): ByteArray = digest.digest()
    override fun close() = Unit
}

/** Reads lines without trusting that they end. */
internal class LineReader(private val input: InputStream, private val limit: Int = Limits.LINE) {
    private val buffer = ByteArray(16 * 1024)
    private var at = 0
    private var end = 0

    fun next(): String? {
        val line = ByteArrayOutputStream(512)
        var any = false
        while (true) {
            if (at == end) {
                end = input.read(buffer)
                at = 0
                if (end <= 0) { end = 0; return if (any) line.toString("UTF-8") else null }
            }
            any = true
            var stop = at
            while (stop < end && buffer[stop] != '\n'.code.toByte()) stop++
            line.write(buffer, at, stop - at)
            if (line.size() > limit) badFile("A line is too long")
            at = stop
            if (stop < end) { at++; return line.toString("UTF-8") }
        }
    }
}

internal fun InputStream.readLimited(limit: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    while (true) {
        val read = read(buffer)
        if (read < 0) return out.toByteArray()
        out.write(buffer, 0, read)
        if (out.size() > limit) badFile("The file is too large")
    }
}

/** True for half of an emoji that has lost its other half. UTF-8 cannot carry it. */
internal fun CharSequence.isHalfCharacter(at: Int): Boolean {
    val c = this[at]
    return when {
        c.isHighSurrogate() -> at + 1 == length || !this[at + 1].isLowSurrogate()
        c.isLowSurrogate() -> at == 0 || !this[at - 1].isHighSurrogate()
        else -> false
    }
}

internal fun String.replaceHalfCharacters(with: (Char) -> String): String =
    if (indices.none(::isHalfCharacter)) this
    else buildString { this@replaceHalfCharacters.forEachIndexed { i, c -> if (this@replaceHalfCharacters.isHalfCharacter(i)) append(with(c)) else append(c) } }

/** JSON text as bytes. Half an emoji is written as `\ud83d`, so it comes back exactly. */
internal fun String.jsonBytes(): ByteArray = replaceHalfCharacters { "\\u%04x".format(java.util.Locale.ROOT, it.code) }.toByteArray()
