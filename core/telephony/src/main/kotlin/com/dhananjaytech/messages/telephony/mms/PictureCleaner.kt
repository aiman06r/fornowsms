package com.dhananjaytech.messages.telephony.mms

import java.io.ByteArrayOutputStream

/**
 * Takes the place, the camera and the comments out of a drawing (PNG) or a moving picture (GIF) without changing the
 * picture. Written from the public specifications: W3C PNG and CompuServe GIF89a.
 */
internal object PictureCleaner {
    private val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val PRIVATE = setOf("eXIf", "tEXt", "zTXt", "iTXt", "tIME")
    /** The two that say how often a moving picture repeats. */
    private val LOOPS = setOf("NETSCAPE2.0", "ANIMEXTS1.0")

    /** Null = it is not really a [mime], or it is damaged. */
    fun clean(bytes: ByteArray, mime: String): ByteArray? = runCatching { if (mime == "image/png") png(bytes) else gif(bytes) }.getOrNull()

    private fun png(bytes: ByteArray): ByteArray? {
        if (bytes.size < PNG.size || !PNG.indices.all { bytes[it] == PNG[it] }) return null
        val out = ByteArrayOutputStream(bytes.size)
        out.write(PNG)
        var at = PNG.size
        while (true) {
            val length = (0 until 4).fold(0L) { sum, i -> (sum shl 8) or (bytes[at + i].toLong() and 0xFF) }
            val size = length + 12 // length, name, data, check sum
            require(size <= bytes.size - at)
            val name = String(bytes, at + 4, 4, kotlin.text.Charsets.ISO_8859_1)
            if (name !in PRIVATE) out.write(bytes, at, size.toInt())
            at += size.toInt()
            // Whatever comes after the end is no picture.
            if (name == "IEND") return out.toByteArray()
        }
    }

    private fun gif(bytes: ByteArray): ByteArray? {
        if (String(bytes, 0, 6, kotlin.text.Charsets.ISO_8859_1) !in setOf("GIF87a", "GIF89a")) return null
        fun value(at: Int) = bytes[at].toInt() and 0xFF
        fun colours(flags: Int) = if (flags and 0x80 != 0) 3 * (2 shl (flags and 7)) else 0
        /** The end of a row of blocks, each with its length in front. */
        fun blocks(from: Int): Int { var at = from; while (value(at) != 0) at += value(at) + 1; return at + 1 }

        val out = ByteArrayOutputStream(bytes.size)
        var at = 13 + colours(value(10))
        out.write(bytes, 0, at)
        while (true) {
            val end = when (value(at)) {
                0x2C -> blocks(at + 10 + colours(value(at + 9)) + 1)
                0x21 -> blocks(at + 2)
                0x3B -> { out.write(0x3B); return out.toByteArray() }
                else -> return null
            }
            val isPrivate = value(at) == 0x21 && when (value(at + 1)) {
                0xFE -> true
                0xFF -> String(bytes, at + 3, value(at + 2), kotlin.text.Charsets.ISO_8859_1) !in LOOPS
                else -> false
            }
            if (!isPrivate) out.write(bytes, at, end - at)
            at = end
        }
    }
}
