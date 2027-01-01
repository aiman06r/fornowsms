package com.dhananjaytech.messages.intel

/**
 * The message body in a form the rules can read, with a way back to the original positions.
 * [text] keeps upper and lower case, [low] is lower case; both have the same length.
 */
internal class Folded private constructor(
    val text: String,
    val low: String,
    /** The place in the message of each letter, or null when [text] is the message itself. */
    private val origin: IntArray?,
    private val originalLength: Int,
    /** Position in [text] of a letter that was disguised or split by an invisible character, or -1. */
    val hiddenAt: Int,
) {
    val length: Int get() = text.length
    /** The letters of [text] and of [low] for the patterns: see [RxTables]. */
    val letters: CharArray? by lazy(LazyThreadSafetyMode.NONE) { RxTables.default?.letters(text) }
    val lowLetters: CharArray? by lazy(LazyThreadSafetyMode.NONE) { if (low === text) letters else RxTables.default?.letters(low) }
    private var marks: LongArray? = null

    /** False when no pattern with [mark] fits in this text or in a part of it. */
    fun can(mark: Int): Boolean = ((marks ?: (letters?.let { RxTables.default!!.read(text, it) } ?: EVERYTHING).also { marks = it })[mark shr 6] shr mark) and 1L != 0L

    fun original(start: Int, end: Int): IntRange {
        if (length == 0 || start >= end) return IntRange.EMPTY
        val first = start.coerceIn(0, length - 1).let { if (origin == null) it else origin[it] }
        val last = if (end >= length) originalLength else if (origin == null) end else origin[end]
        return first until maxOf(last, first + 1)
    }

    companion object {
        /** Longer messages are read up to this point. A text message has at most about 1,600 characters. */
        const val LIMIT = 4000
        private val EVERYTHING = longArrayOf(1L)

        fun of(raw: String): Folded {
            // Never between the two halves of one character.
            val size = if (raw.length <= LIMIT) raw.length else if (Character.isSurrogatePair(raw[LIMIT - 1], raw[LIMIT])) LIMIT - 1 else LIMIT
            var i = 0
            // Most messages hold only plain letters and single spaces: they stay as they are.
            while (i < size && (raw[i] in '!'..'~' || (raw[i] == ' ' || raw[i] == '\n') && i > 0 && raw[i - 1] != ' ' && raw[i - 1] != '\n')) i++
            if (i == size) return raw.substring(0, size).let { Folded(it, lower(it), null, size, -1) }
            val out = StringBuilder(size + 16).append(raw, 0, i)
            val map = IntArray(size * 2 + 2)
            for (k in 0 until i) map[k] = k
            var hidden = -1
            var pendingInvisible = false
            var foreign = false
            fun put(c: Char, at: Int) {
                map[out.length] = at
                out.append(c)
                if (c > '\u0250' && c < '\u0600') foreign = true
            }
            while (i < size) {
                val c = raw[i]
                when {
                    c in '!'..'~' -> {
                        if (pendingInvisible) {
                            if (isLatin(c)) hidden = out.length
                            pendingInvisible = false
                        }
                        put(c, i)
                    }
                    c in '\u0900'..'\u0DFF' -> {
                        pendingInvisible = false
                        foldOther(c) { put(it, i) }
                    }
                    isInvisible(c) -> {
                        if (out.isNotEmpty() && isLatin(out.last())) pendingInvisible = true
                    }
                    c == '\n' || c == '\r' -> {
                        pendingInvisible = false
                        if (out.isNotEmpty() && out.last() == ' ') out.setCharAt(out.length - 1, '\n')
                        else if (out.isNotEmpty() && out.last() != '\n') put('\n', i)
                    }
                    c.isWhitespace() || c == '\u00A0' || c == '\u202F' -> {
                        pendingInvisible = false
                        if (out.isNotEmpty() && out.last() != ' ' && out.last() != '\n') put(' ', i)
                    }
                    c == '\uD835' && i + 1 < size && styled(raw[i + 1]) != null -> {
                        put(styled(raw[i + 1])!!, i)
                        i++
                    }
                    c < '\u0080' -> {
                        pendingInvisible = false
                        put(c, i)
                    }
                    else -> {
                        pendingInvisible = false
                        foldOther(c) { put(it, i) }
                    }
                }
                i++
            }
            val disguised = if (foreign) foldLookalikes(out) else -1
            val text = out.toString()
            return Folded(text, lower(text), map, size, if (hidden >= 0) hidden else disguised)
        }

        /** Letter by letter, so that the length stays. */
        private fun lower(text: String): String {
            val out = text.toCharArray()
            var same = true
            for (i in out.indices) { val c = small(out[i]); if (c != out[i]) { out[i] = c; same = false } }
            return if (same) text else out.concatToString()
        }
        private fun small(c: Char): Char = if (c < '\u0080') { if (c in 'A'..'Z') c + 32 else c } else if (c in '\u0900'..'\u0DFF') c else c.lowercaseChar()

        /** Same folding without positions, for the word lists. */
        fun plain(phrase: String): String = of(phrase).low

        private fun isLatin(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'

        private fun isInvisible(c: Char) = when (c) {
            '\u200B', '\u200C', '\u200D', '\u200E', '\u200F', '\u2060', '\uFEFF', '\u00AD', '\u180E', '\uFE0E', '\uFE0F', '\u034F' -> true
            else -> c in '\u202A'..'\u202E' || c in '\u2066'..'\u2069'
        }

        /** Mathematical bold, italic and similar letters are a surrogate pair that starts with D835. */
        private fun styled(low: Char): Char? {
            val cp = 0x10000 + ((0xD835 - 0xD800) shl 10) + (low.code - 0xDC00)
            return when (cp) {
                in 0x1D400..0x1D6A3 -> ((cp - 0x1D400) % 52).let { if (it < 26) 'A' + it else 'a' + (it - 26) }
                in 0x1D7CE..0x1D7FF -> '0' + (cp - 0x1D7CE) % 10
                else -> null
            }
        }

        private inline fun foldOther(c: Char, put: (Char) -> Unit) {
            when (c) {
                '\u2018', '\u2019', '\u201B', '\u02BC', '`' -> put('\'')
                '\u201C', '\u201D' -> put('"')
                '\u2010', '\u2011', '\u2012', '\u2013', '\u2014', '\u2015', '\u2212' -> put('-')
                '\u2044', '\u2215' -> put('/')
                '\u20A8' -> { put('R'); put('s') }
                // Letters with a dot below exist in two spellings; the dot is dropped from both.
                // "कमाएँ" and "कमाएं" are the same word.
                '\u0901' -> put('\u0902')
                '\u093C', '\u09BC', '\u0A3C', '\u0ABC' -> Unit
                '\u0958' -> put('\u0915'); '\u0959' -> put('\u0916'); '\u095A' -> put('\u0917'); '\u095B' -> put('\u091C')
                '\u095C' -> put('\u0921'); '\u095D' -> put('\u0922'); '\u095E' -> put('\u092B'); '\u095F' -> put('\u092F')
                '\u09DC' -> put('\u09A1'); '\u09DD' -> put('\u09A2'); '\u09DF' -> put('\u09AF')
                '\u0A33' -> put('\u0A32'); '\u0A36' -> put('\u0A38'); '\u0A59' -> put('\u0A16'); '\u0A5A' -> put('\u0A17')
                '\u0A5B' -> put('\u0A1C'); '\u0A5E' -> put('\u0A2B')
                // Malayalam final letters, also two spellings.
                '\u0D7A' -> { put('\u0D23'); put('\u0D4D') }
                '\u0D7B' -> { put('\u0D28'); put('\u0D4D') }
                '\u0D7C' -> { put('\u0D30'); put('\u0D4D') }
                '\u0D7D' -> { put('\u0D32'); put('\u0D4D') }
                '\u0D7E' -> { put('\u0D33'); put('\u0D4D') }
                '\u0D7F' -> { put('\u0D15'); put('\u0D4D') }
                else -> when {
                    c in '\uFF01'..'\uFF5E' -> put((c.code - 0xFEE0).toChar())
                    c.isDigit() -> put('0' + (c.digitToIntOrNull() ?: 0))
                    else -> put(c)
                }
            }
        }

        private const val LOOKALIKES = "аaеeоoрpсcуyхxіiѕsјjһhАAВBЕEКKМMНHОOРPСCТTХXΑAΒBΕEΗHΙIΚKΜMΝNΟOΡPΤTΥYΧXοoɡgⅼlԁdԛqԝw"

        /** Replaces Cyrillic and Greek letters that sit inside a Latin word. Returns the position of the first one. */
        private fun foldLookalikes(s: StringBuilder): Int {
            var found = -1
            var i = 0
            while (i < s.length) {
                if (!s[i].isLetter()) { i++; continue }
                var end = i
                var latin = false
                var other = false
                while (end < s.length && (s[end].isLetter() || s[end] in '0'..'9')) {
                    val c = s[end]
                    if (c in 'a'..'z' || c in 'A'..'Z') latin = true else if (c > '\u0250' && c < '\u2180' && c < '\u0600') other = true
                    end++
                }
                if (latin && other) for (k in i until end) {
                    val at = LOOKALIKES.indexOf(s[k])
                    if (s[k] > '\u0250' && at >= 0 && at % 2 == 0) {
                        s.setCharAt(k, LOOKALIKES[at + 1])
                        if (found < 0) found = k
                    }
                }
                i = maxOf(end, i + 1)
            }
            return found
        }
    }
}
