package com.dhananjaytech.messages.ai

/** A hash table that the build has filled. A free place has the value -1. */
internal class Table(private val keys: IntArray, private val values: IntArray) {
    private val shift = 32 - keys.size.countTrailingZeroBits()

    /** The value of [key], or -1. */
    operator fun get(key: Int): Int {
        var at = (key * -1640531527) ushr shift
        while (values[at] >= 0) {
            if (keys[at] == key) return values[at]
            at = (at + 1) and (keys.size - 1)
        }
        return -1
    }
}

/** A message as the model reads it. One object is used again for every message of a thread. */
internal class Encoded {
    /** `<bos>`, the pieces of the sender and of the body. After [size] pieces only 0. */
    val ids = IntArray(LONGEST)
    /** Where a piece stands in the body, in UTF-16 units. -1 for `<bos>` and the sender. */
    val starts = IntArray(LONGEST)
    val ends = IntArray(LONGEST)
    var size = 0
        private set
    /** The message has more pieces than the model can read. */
    var cut = false
        internal set

    /** The model is made for three lengths: the smallest one that holds the message. */
    val length: Int get() = if (size <= 64) 64 else if (size <= 128) 128 else LONGEST

    internal val room get() = size < LONGEST

    internal fun clear() {
        ids.fill(0)
        size = 0
        cut = false
    }

    internal fun add(id: Int, start: Int, end: Int) {
        if (!room) { cut = true; return }
        ids[size] = id
        starts[size] = start
        ends[size++] = end
    }

    // The symbols of the chunk that is worked on, and the rank of each with its right neighbour.
    internal var symbols = IntArray(64)
    internal var from = IntArray(64)
    internal var to = IntArray(64)
    internal var ranks = IntArray(64)

    internal fun ensure(count: Int) {
        if (symbols.size >= count) return
        val size = maxOf(count, 2 * symbols.size)
        symbols = symbols.copyOf(size)
        from = from.copyOf(size)
        to = to.copyOf(size)
        ranks = ranks.copyOf(size)
    }

    companion object { const val LONGEST = 256 }
}

/**
 * Cuts a text into the pieces of the model's table: part 2 of `ml/v10/CONTRACT.md`, the same ids and places as the
 * reference in Python. Safe to use from several threads, each with its own [Encoded].
 */
internal class Pieces(
    private val count: Int,
    /** Character to piece. */
    private val single: Table,
    /** The pieces `<0x00>` to `<0xFF>`. */
    private val bytes: IntArray,
    /** Two neighbours (`left * count + right`) to the rank of their merge rule. */
    private val ranks: Table,
    /** Rank to the piece that the two become. */
    private val results: IntArray,
) {
    /** The pieces of a chunk that was read before. Never changed after it is made, so threads can share it without a lock. */
    private class Known(val text: String, val ids: IntArray, val starts: ByteArray, val ends: ByteArray)

    private val known = arrayOfNulls<Known>(KNOWN)

    fun encode(sender: String, body: String, out: Encoded) {
        out.clear()
        out.add(BOS, -1, -1)
        // A line feed always ends a chunk, so sender and body never share one.
        walk(sender + "\n", false, out)
        walk(body, true, out)
    }

    /**
     * A chunk is: any number of spaces, then one run of digits, or one run of letters and marks, or one other character.
     * A run of letters also ends between a small and a capital ASCII letter ("toZEPTO"). A longer chunk is cut into parts of 64.
     */
    private fun walk(text: String, places: Boolean, out: Encoded) {
        var start = 0
        while (start < text.length) {
            if (!out.room) { out.cut = true; return }
            var at = start
            var hash = 0
            while (at < text.length && isSpace(text[at])) { hash = 31 * hash + 1; at++ }
            var digits = false
            if (at < text.length) {
                var c = text.codePointAt(at)
                val kind = classOf(c)
                digits = kind == DIGIT
                do {
                    hash = 31 * hash + c
                    at += if (c >= 0x10000) 2 else 1
                    if (kind == OTHER || at >= text.length) break
                    val before = c
                    c = text.codePointAt(at)
                } while (classOf(c) == kind && !(before in SMALL && c in CAPITAL))
            }
            // Nobody writes a word of this size. Cut into parts it costs little, whatever arrives.
            while (at - start > LONGEST_CHUNK && text.codePointCount(start, minOf(at, start + 2 * LONGEST_CHUNK + 1)) > LONGEST_CHUNK) {
                if (!out.room) { out.cut = true; return }
                val part = text.offsetByCodePoints(start, LONGEST_CHUNK)
                chunk(text, start, part, 0, false, places, out)
                start = part
                digits = true // The rest is no word of its own.
            }
            chunk(text, start, at, hash, !digits, places, out)
            start = at
        }
    }

    /** [keep]: worth to be remembered. A number seldom comes again, and must not push a word out. */
    private fun chunk(text: String, start: Int, end: Int, hash: Int, keep: Boolean, places: Boolean, out: Encoded) {
        val length = end - start
        val place = (hash xor (hash ushr 11)) and (KNOWN - 1)
        known[place]?.let { k ->
            if (k.text.length == length && text.startsWith(k.text, start)) {
                for (i in k.ids.indices) if (places) out.add(k.ids[i], start + k.starts[i], start + k.ends[i]) else out.add(k.ids[i], -1, -1)
                return
            }
        }
        val size = merge(text, start, end, out)
        for (i in 0 until size) if (places) out.add(out.symbols[i], start + out.from[i], start + out.to[i]) else out.add(out.symbols[i], -1, -1)
        if (keep && length <= LONGEST_KNOWN) known[place] =
            Known(text.substring(start, end), out.symbols.copyOf(size), ByteArray(size) { out.from[it].toByte() }, ByteArray(size) { out.to[it].toByte() })
    }

    /** One symbol for each character, then again and again the neighbours with the lowest rank become one. Returns how many are left. */
    private fun merge(text: String, start: Int, end: Int, out: Encoded): Int {
        out.ensure(4 * (end - start))
        val ids = out.symbols
        val from = out.from
        val to = out.to
        val rank = out.ranks
        var size = 0
        var at = start
        while (at < end) {
            val c = if (text[at] == ' ') SPACE else text.codePointAt(at)
            val next = at + if (c >= 0x10000) 2 else 1
            val id = single[c]
            if (id >= 0) { ids[size] = id; from[size] = at - start; to[size++] = next - start } else {
                // Half a surrogate pair has no UTF-8 form and counts as "?".
                val utf8 = if (c in 0xD800..0xDFFF) QUESTION else String(Character.toChars(c)).toByteArray()
                for (byte in utf8) { ids[size] = bytes[byte.toInt() and 0xFF]; from[size] = at - start; to[size++] = next - start }
            }
            at = next
        }
        for (i in 0 until size - 1) rank[i] = rankOf(ids[i], ids[i + 1])
        while (size > 1) {
            var best = 0
            for (i in 1 until size - 1) if (rank[i] < rank[best]) best = i
            if (rank[best] == NO_RULE) break
            ids[best] = results[rank[best]]
            to[best] = to[best + 1]
            val rest = size - best - 2
            System.arraycopy(ids, best + 2, ids, best + 1, rest)
            System.arraycopy(from, best + 2, from, best + 1, rest)
            System.arraycopy(to, best + 2, to, best + 1, rest)
            System.arraycopy(rank, best + 2, rank, best + 1, rest)
            size--
            if (best > 0) rank[best - 1] = rankOf(ids[best - 1], ids[best])
            if (best < size - 1) rank[best] = rankOf(ids[best], ids[best + 1])
        }
        return size
    }

    private fun rankOf(left: Int, right: Int): Int = ranks[left * count + right].let { if (it < 0) NO_RULE else it }

    private companion object {
        const val BOS = 2
        const val SPACE = 0x2581 // "▁"
        const val NO_RULE = Int.MAX_VALUE
        /** Places for chunks that were read before: a power of two. Most words of a phone's messages come again. */
        const val KNOWN = 2048
        const val LONGEST_KNOWN = 24
        /** In characters, not in UTF-16 units. */
        const val LONGEST_CHUNK = 64
        val SMALL = 'a'.code..'z'.code
        val CAPITAL = 'A'.code..'Z'.code
        val QUESTION = byteArrayOf(0x3F)

        const val DIGIT: Byte = 1
        const val LETTER: Byte = 2
        const val OTHER: Byte = 3

        fun isSpace(c: Char) = c == ' ' || c.code == SPACE

        /** Latin and the Indian scripts, looked up once. */
        val CLASSES = ByteArray(0xE00) { lookUp(it) }

        fun classOf(c: Int): Byte = if (c < CLASSES.size) CLASSES[c] else lookUp(c)

        /** A space inside a run has no class of its own here: it ends the run, as every other character does. */
        fun lookUp(c: Int): Byte = when (Character.getType(c).toByte()) {
            Character.DECIMAL_DIGIT_NUMBER -> DIGIT
            Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER, Character.MODIFIER_LETTER, Character.OTHER_LETTER,
            Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.COMBINING_SPACING_MARK -> LETTER
            else -> OTHER
        }
    }
}
