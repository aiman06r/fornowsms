package com.dhananjaytech.messages.backup.exchange

import com.dhananjaytech.messages.backup.badFile
import com.dhananjaytech.messages.backup.format.BackupReader
import com.dhananjaytech.messages.backup.format.INFO
import com.dhananjaytech.messages.backup.format.Limits
import com.dhananjaytech.messages.backup.format.MessageFeed
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipException
import java.util.zip.ZipInputStream

/** Finds out what a picked file is by its content, never by its name: XML, zipped XML, our CSV or our own backup. */
internal fun importFeed(scratch: File, open: () -> InputStream): MessageFeed {
    val start = open().use { input -> ByteArray(4).also { var n = 0; while (n < 4) { val r = input.read(it, n, 4 - n); if (r < 0) break; n += r } } }
    if (start[0] == 'P'.code.toByte() && start[1] == 'K'.code.toByte()) {
        val first = try {
            ZipInputStream(open().buffered()).use { it.nextEntry?.name }
        } catch (e: ZipException) { // also a zip with a password, which Java cannot open
            badFile("The zip file cannot be opened", e)
        } catch (e: IllegalArgumentException) {
            badFile("The zip file cannot be opened", e)
        }
        return when {
            first == INFO -> MessageFeed { BackupReader(open().buffered()).read(it) }
            first?.endsWith(".xml", ignoreCase = true) == true -> XmlImport(scratch) { FirstEntry(open().buffered()) }
            else -> badFile("There are no messages in this zip file")
        }
    }
    val text = String(start, Charsets.ISO_8859_1).removePrefix("ï»¿")
    return if (text.startsWith("<")) XmlImport(scratch) { open().buffered() } else CsvImport(open)
}

private class FirstEntry(input: InputStream) : FilterInputStream(null) {
    private var packed = 0L
    private var unpacked = 0L

    init {
        val counted = object : FilterInputStream(input) {
            override fun read(): Int = super.read().also { if (it >= 0) packed++ }
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) packed += it }
        }
        `in` = ZipInputStream(counted).also { it.nextEntry ?: throw IOException("Empty zip file") }
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int = try {
        super.read(b, off, len).also { if (it > 0) count(it) }
    } catch (e: ZipException) {
        badFile("The zip file is damaged", e)
    }

    override fun read(): Int = super.read().also { if (it >= 0) count(1) }

    private fun count(bytes: Int) {
        unpacked += bytes
        if (unpacked > Limits.RATIO_FROM && unpacked / Limits.RATIO > packed) badFile("The file unpacks to far too much")
    }
}
