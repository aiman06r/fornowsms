package com.dhananjaytech.messages.backup.exchange

import com.dhananjaytech.messages.backup.badFile
import com.dhananjaytech.messages.backup.format.Limits
import com.dhananjaytech.messages.backup.format.MessageFeed
import com.dhananjaytech.messages.backup.format.MessageVisitor
import com.dhananjaytech.messages.backup.format.isMedia
import com.dhananjaytech.messages.backup.format.replaceHalfCharacters
import com.dhananjaytech.messages.backup.store.Box
import com.dhananjaytech.messages.backup.store.MessageStore
import com.dhananjaytech.messages.backup.store.SmsRecord
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.InputStream
import java.io.OutputStream
import java.io.Reader
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val COLUMNS = listOf("date", "direction", "address", "text", "kind", "read", "timestamp")
private const val BOM = "\uFEFF"

/** A table for a spreadsheet. Pictures are only named. Not encrypted. Closes the stream. */
internal class CsvExport(private val store: MessageStore, private val zone: ZoneId, private val onProgress: (Int) -> Unit = {}) {
    suspend fun write(target: OutputStream): Int = target.bufferedWriter().use { out ->
        var done = 0
        // Without this mark Excel shows Hindi and other scripts as nonsense.
        out.write(BOM + COLUMNS.joinToString(",") + "\r\n")
        fun row(at: Long, box: Int, address: String, text: String, kind: String, read: Boolean) = out.write(
            listOf(
                DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(Instant.ofEpochMilli(at / 1000 * 1000).atZone(zone)),
                when (box) { Box.INBOX -> "received"; Box.SENT -> "sent"; else -> "failed" },
                address, text, kind, if (read) "yes" else "no", at.toString(),
            ).joinToString(",", postfix = "\r\n") { csvField(it) },
        )
        store.readSms { group ->
            currentCoroutineContext().ensureActive()
            group.forEach { (_, sms) -> row(sms.date, sms.type, sms.address, sms.body, "sms", sms.read) }
            done += group.size
            onProgress(done)
        }
        store.readMms { (_, mms) ->
            val text = mms.parts.mapNotNull { part -> part.text.takeIf { part.contentType == "text/plain" } ?: part.contentType.takeIf { it.isMedia() }?.let { "[$it]" } }
            row(mms.date, mms.box, mms.recipients.joinToString(" "), text.joinToString("\n"), "mms", mms.read)
            onProgress(++done)
        }
        done
    }
}

/**
 * A spreadsheet runs a cell that starts with one of these as a formula, and the text of an SMS comes from strangers.
 * The apostrophe makes it plain text. A text that already starts with one gets a second, so the import is exact.
 */
private const val DANGEROUS = "=+-@\t\r\n\uFF1D\uFF0B\uFF0D\uFF20'"

internal fun csvField(value: String): String {
    val text = value.replaceHalfCharacters { "\uFFFD" } // a text file cannot carry half an emoji
    val safe = if (text.isNotEmpty() && text[0] in DANGEROUS) "'$text" else text
    return if (safe.any { it in ",\"\r\n'" }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
}

private fun unguard(value: String) = if (value.length > 1 && value[0] == '\'' && value[1] in DANGEROUS) value.drop(1) else value

/** Reads our own CSV export. MMS rows have no pictures, so they are skipped. */
internal class CsvImport(private val open: () -> InputStream) : MessageFeed {
    override suspend fun read(visitor: MessageVisitor) = open().bufferedReader().use { reader ->
        val header = readRow(reader)?.map { it.removePrefix(BOM).trim() } ?: badFile("The CSV file is empty")
        if (!header.containsAll(listOf("address", "text", "timestamp", "direction"))) badFile("Not a CSV export of this app")
        var rows = 0
        while (true) {
            val row = readRow(reader) ?: break
            if (++rows % 200 == 0) currentCoroutineContext().ensureActive()
            if (row.size == 1 && row[0].isBlank()) continue
            if (row.size != header.size) badFile("A CSV row has the wrong number of columns")
            val cell = header.zip(row.map(::unguard)).toMap()
            val date = cell.getValue("timestamp").toLongOrNull()
            val type = when (cell["direction"]) { "received" -> Box.INBOX; "sent" -> Box.SENT; "failed" -> Box.FAILED; else -> null }
            if (date == null || type == null || cell["kind"] == "mms") visitor.onSkipped()
            else visitor.onSms(SmsRecord(cell.getValue("address"), cell.getValue("text"), date, type, read = cell["read"] != "no"))
        }
    }

    private fun readRow(reader: Reader): List<String>? {
        val row = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        var length = 0
        var c = reader.read()
        if (c < 0) return null
        while (true) {
            if (quoted) {
                if (c < 0) badFile("The CSV file ends too early")
                if (c == '"'.code) {
                    c = reader.read()
                    if (c != '"'.code) { quoted = false; continue }
                }
                field.append(c.toChar())
            } else when (c) {
                '"'.code -> quoted = true
                ','.code -> { row += field.toString(); field.clear() }
                '\r'.code -> Unit
                '\n'.code -> { row += field.toString(); return row }
                // Every row of an export ends with a line break. Without it the last number may be cut off.
                -1 -> badFile("The CSV file ends too early")
                else -> field.append(c.toChar())
            }
            if (++length > Limits.LINE || row.size > 100) badFile("A CSV row is too long")
            c = reader.read()
        }
    }
}
