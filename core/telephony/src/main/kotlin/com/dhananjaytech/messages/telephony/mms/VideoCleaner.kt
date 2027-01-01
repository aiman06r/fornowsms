package com.dhananjaytech.messages.telephony.mms

/**
 * Takes the place out of a video or a sound file (MP4, 3GP, MOV, M4A). Every byte keeps its position: the file names
 * places inside itself by their distance from the start. Written from the public specifications: ISO/IEC 14496-12,
 * 3GPP TS 26.244 and Apple's QuickTime File Format.
 */
internal object VideoCleaner {
    private class Box(val type: Int, val start: Int, val body: Int, val end: Int)

    /** Overwrites the place in [bytes]. Anything that is no such file, or that is not in order, stays as it is. */
    fun clean(bytes: ByteArray) {
        // Nothing is written before the whole file was understood.
        runCatching { Search(bytes).edits() }.getOrNull()?.forEach { it() }
    }

    private class Search(private val bytes: ByteArray) {
        private val edits = ArrayList<() -> Unit>()

        fun edits(): List<() -> Unit> {
            val top = boxes(0, bytes.size)
            require(top.first().type in FIRST)
            top.forEach { if (it.type == MOOV) inside(it) else if (it.type == META) meta(it) }
            return edits
        }

        private fun inside(parent: Box) {
            for (box in boxes(parent.body, parent.end)) when (box.type) {
                TRAK, UDTA -> inside(box)
                META -> meta(box)
                XYZ, LOCI -> if (parent.type == UDTA) edits += {
                    FREE.toByteArray(kotlin.text.Charsets.ISO_8859_1).copyInto(bytes, box.start + 4)
                    bytes.fill(0, box.body, box.end)
                }
            }
        }

        /** Apple's list of names ("keys") and values ("ilst"). An entry stays, because its number points to its name; only the value goes. */
        private fun meta(box: Box) {
            if (box.end == box.body) return
            // Apple writes no version in front, the ISO standard does.
            val children = boxes(if (box.end - box.body >= 8 && int(box.body + 4) == HDLR) box.body else box.body + 4, box.end)
            val names = children.firstOrNull { it.type == KEYS }?.let(::names).orEmpty()
            for (entry in children.filter { it.type == ILST }.flatMap { boxes(it.body, it.end) }) {
                if (entry.type != XYZ && names.getOrNull(entry.type - 1)?.startsWith(PLACE) != true) continue
                for (data in boxes(entry.body, entry.end).filter { it.type == DATA }) {
                    val value = data.body + 8 // after the kind and the language
                    require(value <= data.end)
                    val blank: Byte = if (int(data.body) == TEXT) ' '.code.toByte() else 0
                    edits += { bytes.fill(blank, value, data.end) }
                }
            }
        }

        private fun names(keys: Box): List<String> {
            var at = keys.body + 8
            return List(int(keys.body + 4).also { require(it in 0..(keys.end - keys.body) / 8) }) {
                val size = int(at)
                require(size >= 8 && size <= keys.end - at)
                String(bytes, at + 8, size - 8, kotlin.text.Charsets.UTF_8).also { at += size }
            }
        }

        /** All boxes from [from] to [to], without a gap. */
        private fun boxes(from: Int, to: Int): List<Box> {
            require(from <= to)
            val found = ArrayList<Box>()
            var at = from
            while (at < to) {
                // Some writers end a list with zeros.
                if ((at until to).all { bytes[it] == 0.toByte() }) break
                require(to - at >= 8)
                val short = int(at).toLong() and 0xFFFFFFFFL
                val head = if (short == 1L) 16 else 8
                val size = when (short) {
                    // Up to the end of the file.
                    0L -> { require(to == bytes.size); (to - at).toLong() }
                    1L -> { require(to - at >= 16); (int(at + 8).toLong() shl 32) or (int(at + 12).toLong() and 0xFFFFFFFFL) }
                    else -> short
                }
                require(size >= head && size <= to - at)
                found += Box(int(at + 4), at, at + head, at + size.toInt())
                at += size.toInt()
            }
            return found
        }

        private fun int(at: Int): Int = (0 until 4).fold(0) { sum, i -> (sum shl 8) or (bytes[at + i].toInt() and 0xFF) }
    }

    private fun type(name: String) = name.fold(0) { sum, char -> (sum shl 8) or char.code }

    private const val FREE = "free"
    private const val PLACE = "com.apple.quicktime.location."
    /** The kind of a value that is a text in UTF-8. */
    private const val TEXT = 1
    private val MOOV = type("moov")
    private val TRAK = type("trak")
    private val UDTA = type("udta")
    private val META = type("meta")
    private val HDLR = type("hdlr")
    private val KEYS = type("keys")
    private val ILST = type("ilst")
    private val DATA = type("data")
    private val XYZ = type("\u00A9xyz")
    private val LOCI = type("loci")
    /** What such a file begins with. */
    private val FIRST = listOf("ftyp", "moov", "mdat", "wide", FREE, "skip").map(::type)
}
