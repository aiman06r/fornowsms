package com.dhananjaytech.messages.backup.exchange

import com.dhananjaytech.messages.backup.badFile
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream

/**
 * A small XML reader for message files. A normal parser does not fit, for two reasons: these files write an emoji as
 * two half characters (`&#55357;&#56832;`), which XML forbids, and a picture is one attribute of many megabytes that
 * must not be in memory.
 *
 * It knows the five standard entities and nothing else. A DOCTYPE is refused, so a file can neither define entities
 * that grow without end nor name files to read.
 */
internal class XmlScanner(input: InputStream) {
    enum class Tag { START, END }

    private val reader = InputStreamReader(input, Charsets.UTF_8)
    private val buffer = CharArray(16 * 1024)
    private var at = 0
    private var size = 0
    private var inTag = false
    private var emptyTag = false
    private val open = ArrayDeque<String>()

    var name = ""
        private set

    /** Characters handed out since [startRow]: what one message can hold in memory at most. */
    private var kept = 0
    fun startRow() { kept = 0 }

    /** Null at the end of the file. Attributes that were not read are skipped. */
    fun nextTag(): Tag? {
        if (inTag) while (nextAttribute() != null) skipValue()
        if (emptyTag) { emptyTag = false; return close(name) }
        while (true) {
            var c = next()
            while (c != '<'.code) {
                if (c < 0) { if (open.isNotEmpty()) badFile("The XML file ends too early"); return null }
                c = next()
            }
            when (peek()) {
                '?'.code -> skipPast("?>")
                '!'.code -> { next(); skipMarkup() }
                '/'.code -> {
                    next()
                    val closing = readName()
                    skipSpace()
                    if (next() != '>'.code) badFile("Broken end tag")
                    return close(closing)
                }
                else -> {
                    name = readName()
                    if (open.size >= MAX_DEPTH) badFile("XML is nested too deep")
                    open.addLast(name)
                    inTag = true
                    return Tag.START
                }
            }
        }
    }

    private fun close(closing: String): Tag {
        if (open.removeLastOrNull() != closing) badFile("Tags do not match")
        name = closing
        return Tag.END
    }

    /** The next attribute of the open tag. Then call exactly one of [value], [decodeBase64] or [skipValue]. */
    fun nextAttribute(): String? {
        if (!inTag) return null
        skipSpace()
        when (peek()) {
            '>'.code -> { next(); inTag = false; return null }
            '/'.code -> { next(); if (next() != '>'.code) badFile("Broken tag"); inTag = false; emptyTag = true; return null }
        }
        val attribute = readName()
        skipSpace()
        if (next() != '='.code) badFile("Broken attribute")
        skipSpace()
        quote = next()
        if (quote != '"'.code && quote != '\''.code) badFile("Broken attribute")
        return attribute
    }

    private var quote = 0

    fun value(): String {
        val text = StringBuilder()
        while (true) {
            val c = next()
            when {
                c == quote -> { kept += text.length + VALUE_COST; return text.toString() }
                c < 0 -> badFile("The XML file ends too early")
                c == '&'.code -> readEntity(text)
                else -> text.append(c.toChar())
            }
            if (kept + text.length > MAX_ROW) badFile("A message is too long")
        }
    }

    fun skipValue() {
        while (true) { val c = next(); if (c == quote) return; if (c < 0) badFile("The XML file ends too early") }
    }

    /** Writes the bytes to [out] while reading. Returns how many. */
    fun decodeBase64(out: OutputStream, limit: Long): Long {
        var bits = 0
        var count = 0
        var written = 0L
        while (true) {
            val c = next()
            if (c == quote) return written
            if (c < 0) badFile("The XML file ends too early")
            val value = when (c.toChar()) {
                in 'A'..'Z' -> c - 'A'.code
                in 'a'..'z' -> c - 'a'.code + 26
                in '0'..'9' -> c - '0'.code + 52
                '+', '-' -> 62
                '/', '_' -> 63
                '=', '\n', '\r', ' ', '\t' -> continue
                '&' -> { readEntity(StringBuilder()); continue } // a line break written as &#10;
                else -> badFile("Broken picture data")
            }
            bits = (bits shl 6) or value
            count += 6
            if (count >= 8) {
                count -= 8
                out.write((bits shr count) and 0xFF)
                bits = bits and ((1 shl count) - 1)
                if (++written > limit) badFile("A picture is too large")
            }
        }
    }

    private fun readEntity(text: StringBuilder) {
        val entity = StringBuilder()
        while (true) {
            val c = next()
            if (c == ';'.code) break
            if (c < 0 || entity.length >= 10) badFile("Unknown entity")
            entity.append(c.toChar())
        }
        when (val it = entity.toString()) {
            "lt" -> text.append('<')
            "gt" -> text.append('>')
            "amp" -> text.append('&')
            "quot" -> text.append('"')
            "apos" -> text.append('\'')
            else -> {
                val code = when {
                    it.startsWith("#x") || it.startsWith("#X") -> it.drop(2).toIntOrNull(16)
                    it.startsWith("#") -> it.drop(1).toIntOrNull()
                    else -> null
                }
                if (code == null || code !in 0..0x10FFFF) badFile("Unknown entity")
                if (code == 0) text.append(BAD_CHARACTER) else text.appendCodePoint(code)
            }
        }
    }

    private fun skipMarkup() {
        if (peek() == '-'.code) { next(); if (next() != '-'.code) badFile("Broken comment"); skipPast("-->"); return }
        if (peek() == '['.code) { skipPast("]]>"); return }
        badFile("DOCTYPE is not allowed")
    }

    private fun skipPast(end: String) {
        var last = ""
        while (last != end) {
            val c = next()
            if (c < 0) badFile("The XML file ends too early")
            last = (last + c.toChar()).takeLast(end.length)
        }
    }

    private fun readName(): String {
        val text = StringBuilder()
        while (peek().let { it > ' '.code && it.toChar() !in "=/><\"'&" }) {
            text.append(next().toChar())
            if (text.length > 100) badFile("A name is too long")
        }
        if (text.isEmpty()) badFile("Not an XML file")
        return text.toString()
    }

    private fun skipSpace() { while (peek().let { it in 0..' '.code }) next() }

    private fun peek(): Int {
        if (at == size) { size = reader.read(buffer); at = 0; if (size <= 0) { size = 0; return -1 } }
        return buffer[at].code
    }

    private fun next(): Int = peek().also { if (it >= 0) at++ }

    private companion object {
        const val MAX_DEPTH = 16
        const val MAX_ROW = 4 * 1024 * 1024
        /** Even an empty value needs memory. */
        const val VALUE_COST = 100
        const val BAD_CHARACTER = '\uFFFD'
    }
}
