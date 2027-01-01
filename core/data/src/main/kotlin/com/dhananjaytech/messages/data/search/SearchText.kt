package com.dhananjaytech.messages.data.search

import java.text.Normalizer

/**
 * Turns text into plain words for the full-text index, in the same way when a message is stored and when the user types.
 *
 * SQLite's own word splitter breaks Indian words at vowel signs, and differs between Android versions. So we split here
 * and give SQLite's "simple" tokenizer only letters, marks and digits with spaces between them:
 *  - compatibility forms are resolved (styled letters, composed and split vowel signs), accents on Latin letters go away;
 *  - joiners are dropped, so both ways to type one conjunct are equal;
 *  - digits of every script become 0-9, and a comma between digits is dropped: 1,25,000 = 125000;
 *  - a letter next to a digit starts a new word: Rs500 is found by 500.
 */
object SearchText {
    /** Raise it when the same text gives other words: the words of all messages are then written again. */
    const val VERSION = 1

    class Word(val text: String, val start: Int, val end: Int, /** Joined to the word before, as "500" in "Rs500". */ val glued: Boolean)

    fun normalise(text: String): String = words(text).joinToString(" ") { it.text }

    fun words(text: String): List<Word> {
        val out = ArrayList<Word>(text.length / 5 + 1)
        val word = StringBuilder()
        var start = 0
        var end = 0
        var kind = NONE
        var lastEnd = -1
        fun close() {
            if (word.isEmpty()) return
            out += Word(word.toString(), start, end, glued = start == lastEnd)
            lastEnd = end
            word.setLength(0)
            kind = NONE
        }
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val next = i + Character.charCount(cp)
            if (cp < 0x80) {
                val c = cp.toChar()
                val k = when (c) { in 'a'..'z', in 'A'..'Z' -> LETTER; in '0'..'9' -> DIGIT; else -> NONE }
                when {
                    k != NONE -> {
                        if (kind != NONE && kind != k) close()
                        if (word.isEmpty()) start = i
                        word.append(if (c in 'A'..'Z') c + 32 else c)
                        kind = k; end = next
                    }
                    c == ',' && kind == DIGIT && next < text.length && Character.isDigit(text[next]) -> Unit
                    else -> close()
                }
                i = next
                continue
            }
            if (!isJoiner(cp)) for (n in fold(cp)) {
                if (n in '\u0300'..'\u036F') continue
                val digit = Character.digit(n, 10)
                val k = when {
                    digit >= 0 -> DIGIT
                    n.isLetter() || n.isSurrogate() || isMark(n) -> LETTER
                    else -> NONE
                }
                if (k == NONE) { close(); continue }
                // A vowel sign never starts a word on its own side of a digit.
                if (kind != NONE && kind != k) close()
                if (word.isEmpty()) start = i
                if (digit >= 0) word.append('0' + digit) else word.append(n.lowercaseChar())
                kind = k; end = next
            }
            i = next
        }
        close()
        return out
    }

    /**
     * An FTS query: every word must be there, each one as a prefix. Words that were glued in the typed text ("AB12")
     * must also stand together. Null when nothing can be searched. Only letters and digits get in, so no FTS syntax can.
     */
    fun matchQuery(text: String): String? {
        val terms = ArrayList<StringBuilder>()
        for (w in words(text)) if (w.glued && terms.isNotEmpty()) terms.last().append(' ').append(w.text) else terms += StringBuilder(w.text)
        if (terms.isEmpty()) return null
        return terms.joinToString(" ") { "\"$it*\"" }
    }

    /** Places in [body] to highlight for the typed [query]. */
    fun matches(body: String, query: String): List<IntRange> {
        val typed = words(query).map { it.text }
        if (typed.isEmpty()) return emptyList()
        val found = ArrayList<IntRange>()
        for (w in words(body)) {
            val hit = typed.filter { w.text.startsWith(it) }.maxByOrNull { it.length } ?: continue
            // Letter counts can differ from the original (commas, split vowels), so a partial hit marks to the end of the word then.
            val exact = w.end - w.start == w.text.length
            found += w.start until if (exact) w.start + hit.length else w.end
        }
        return found
    }

    private fun fold(cp: Int): String {
        val s = String(Character.toChars(cp))
        return if (Normalizer.isNormalized(s, Normalizer.Form.NFKD)) s else Normalizer.normalize(s, Normalizer.Form.NFKD)
    }

    private fun isJoiner(cp: Int) = cp == 0x200C || cp == 0x200D || cp == 0x2060 || cp == 0xFEFF || cp == 0x00AD || cp in 0xFE00..0xFE0F

    private fun isMark(c: Char) = when (Character.getType(c).toByte()) {
        Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> true
        else -> false
    }

    private const val NONE = 0
    private const val LETTER = 1
    private const val DIGIT = 2
}
