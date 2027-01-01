package com.dhananjaytech.messages.intel

import java.nio.ByteBuffer
import java.util.zip.CRC32

/**
 * A pattern of the rules. Before it runs on a message, [RxTables] says whether it can fit at all: one walk over the text
 * answers that for all patterns together. The searches in a whole message take the [Folded] text, the ones in a piece of it
 * take the piece too. [RxRun] does the search. A pattern that rules.bin does not know runs as a regular expression: the
 * result is the same, only slower.
 */
internal class Rx(private val raw: String, val ignoreCase: Boolean = false, private val fold: Boolean = false) {
    val key: Long get() = (raw.hashCode().toLong() shl 32) or (raw.length.toLong() shl 2) or (if (fold) 2L else 0L) or (if (ignoreCase) 1L else 0L)
    val pattern: String get() = Spelled.short(if (fold) Folded.of(raw).low else raw)
    private val table = RxTables.default
    private val place = table?.placeOf(key) ?: -1
    private val whole = if (place < 0) 0 else table!!.whole(place)
    private val part = if (place < 0) 0 else table!!.part(place)
    private val program by lazy(LazyThreadSafetyMode.PUBLICATION) { if (place < 0) null else table!!.program(place) }
    internal val regex by lazy(LazyThreadSafetyMode.PUBLICATION) { Spelled.out(pattern).let { if (ignoreCase) Regex(it, RegexOption.IGNORE_CASE) else Regex(it) } }

    init { made?.add(this) }

    // In the lower case text of a message.
    fun containsMatchIn(f: Folded) = f.can(whole) && isIn(f.low, f.lowLetters)
    fun find(f: Folded): MatchResult? = if (f.can(whole)) search(f.low, f.lowLetters, 0) else null
    fun findAll(f: Folded): Sequence<MatchResult> = if (f.can(whole)) generateSequence({ search(f.low, f.lowLetters, 0) }, MatchResult::next) else emptySequence()
    // In the text with its capital letters.
    fun isInText(f: Folded) = f.can(whole) && isIn(f.text, f.letters)
    fun findInText(f: Folded, from: Int = 0): MatchResult? = if (f.can(whole)) search(f.text, f.letters, from) else null
    fun findAllInText(f: Folded): Sequence<MatchResult> = if (f.can(whole)) generateSequence({ search(f.text, f.letters, 0) }, MatchResult::next) else emptySequence()
    // In a piece of one of both.
    fun containsMatchIn(f: Folded, piece: String) = f.can(part) && isIn(piece, null)
    fun find(f: Folded, piece: String): MatchResult? = if (f.can(part)) search(piece, null, 0) else null
    fun findAll(f: Folded, piece: String): Sequence<MatchResult> = if (f.can(part)) findAll(piece) else emptySequence()
    /** Whether a search in the whole text runs. */
    fun open(f: Folded) = f.can(whole)
    /** Whether a search in a piece of it runs. */
    fun openIn(f: Folded) = f.can(part)

    // In any other text.
    fun containsMatchIn(s: String) = isIn(s, null)
    fun find(s: String, from: Int = 0) = search(s, null, from)
    fun findAll(s: String): Sequence<MatchResult> = generateSequence({ find(s) }, MatchResult::next)
    fun matches(s: String): Boolean { val p = program ?: return regex.matches(s); return RxRun(s, null, p, table!!, full = true).at(0) }
    fun matchAt(s: String, at: Int): MatchResult? { val p = program ?: return regex.matchAt(s, at); return RxRun(s, null, p, table!!).let { if (it.at(at)) RxFound(this, s, null, it.groups) else null } }
    fun matchesAt(s: String, at: Int): Boolean { val p = program ?: return regex.matchesAt(s, at); return RxRun(s, null, p, table!!).at(at) }
    private fun isIn(s: String, letters: CharArray?): Boolean { val p = program ?: return regex.containsMatchIn(s); return p.search(s, letters, 0, table!!) != null }
    internal fun search(s: String, letters: CharArray?, from: Int): MatchResult? { val p = program ?: return regex.find(s, from); return p.search(s, letters, from, table!!)?.let { RxFound(this, s, letters, it.groups) } }
    /** [by] is plain text. */
    fun replace(s: String, by: String): String {
        var m = find(s) ?: return s
        val out = StringBuilder(s.length)
        var done = 0
        while (true) { out.append(s, done, m.range.first).append(by); done = m.range.last + 1; m = m.next() ?: break }
        return out.append(s, done, s.length).toString()
    }

    companion object {
        /** Only for RxTable, which collects all patterns. */
        var made: ArrayList<Rx>? = null
    }
}

/**
 * What a pattern means, the same on every machine. The regular expressions of Android and of Java know other letters for
 * `\\w` and `\\b`, so [out] writes ours in full for them. `\\d` is 0 to 9: [Folded] has made the digits of all scripts so.
 */
internal object Spelled {
    /**
     * The characters of a word: Latin letters, also with accents ("apr" is no word in "après"), and digits. The letters of
     * other scripts are none: "500रुपये" holds the number 500, and "OTPहै" the word OTP.
     */
    const val WORD = "a-zA-Z0-9_\u00C0-\u00D6\u00D8-\u00F6\u00F8-\u024F\u0300-\u036F\u1E00-\u1EFF"
    private const val SPACE = " \\t\\n\\x0B\\f\\r"
    /** A repeated group goes on for this long at most: each round needs a piece of the stack, and "1,1,1,…" can fill a message. */
    private const val MOST = 50

    fun short(pattern: String) = walk(pattern) { i, inSet -> if (inSet || pattern[i] != ')') null else when (pattern.getOrNull(i + 1)) { '*' -> "){0,$MOST}"; '+' -> "){1,$MOST}"; else -> null } }

    fun out(pattern: String) = walk(pattern) { i, inSet ->
        fun set(chars: String) = if (inSet) chars else "[$chars]"
        if (pattern[i] != '\\') null else when (pattern[i + 1]) {
            'b' -> "(?:(?<=[$WORD])(?![$WORD])|(?<![$WORD])(?=[$WORD]))"
            'w' -> set(WORD); 'd' -> set("0-9"); 's' -> set(SPACE)
            'W' -> "[^$WORD]"; 'D' -> "[^0-9]"; 'S' -> "[^$SPACE]"
            else -> null
        }
    }

    /** [new] gives other text for the two characters at a place, or null. An escape is always read as a whole. */
    private fun walk(pattern: String, new: (Int, Boolean) -> String?): String {
        val out = StringBuilder(pattern.length)
        var inSet = false
        var i = 0
        while (i < pattern.length) {
            val c = pattern[i]
            val by = new(i, inSet)
            if (by != null) out.append(by) else { out.append(c); if (c == '\\') out.append(pattern[i + 1]) }
            if (by != null || c == '\\') { i += 2; continue }
            if (c == '[') inSet = true else if (c == ']') inSet = false
            i++
        }
        return out.toString()
    }
}

/**
 * rules.bin (RxTable in the tests writes it). It holds a program for each pattern, and the pieces of text of which a pattern
 * needs at least one, put together into two automata (words, and digits or any letters): one walk over a text finds all pieces in it, and each piece gives a mark.
 */
internal class RxTables(file: ByteBuffer) {
    private val words: Int
    /** The letter for the place before and after a text. */
    val edge: Int
    private val pair: IntArray
    private val digit: IntArray
    private val keys: LongArray
    private val wholeOf: CharArray
    private val partOf: CharArray
    private val pageOf: CharArray
    private val letterOf: CharArray
    private val setWords: Int
    private val sets: LongArray
    private val programAt: IntArray
    private val programs: CharArray
    private val plain: Walk
    private val loose: Walk

    init {
        val patterns = file.getInt()
        words = (file.getInt() + 63) / 64
        val pages = file.getInt()
        val letters = file.getInt()
        edge = file.getInt()
        pair = ints(file, KINDS)
        digit = ints(file, 100)
        keys = longs(file, patterns)
        wholeOf = chars(file, patterns); partOf = chars(file, patterns)
        pageOf = chars(file, 512); letterOf = chars(file, pages * 128)
        setWords = (letters + 63) / 64
        sets = longs(file, file.getInt() * setWords)
        programAt = ints(file, patterns)
        programs = chars(file, file.getInt())
        plain = Walk(file, letters, words)
        loose = Walk(file, letters, words)
    }

    fun placeOf(key: Long): Int = keys.binarySearch(key)
    /** The mark that a search in a whole text needs. Mark 0 always stands: nothing is known about the pattern. */
    fun whole(place: Int): Int = wholeOf[place].code
    fun part(place: Int): Int = partOf[place].code

    fun letter(c: Char): Int = letterOf[(pageOf[c.code shr 7].code shl 7) or (c.code and 127)].code
    /** A character outside the first plane counts as one of [KINDS] letters. */
    fun letterOfPair(a: Char, b: Char): Int = pair[kind(Character.getType(Character.toCodePoint(a, b)))]
    fun has(set: Int, letter: Int): Boolean = (sets[set * setWords + (letter shr 6)] shr letter) and 1L != 0L

    fun set(number: Int): LongArray = sets.copyOfRange(number * setWords, (number + 1) * setWords)
    fun letters(s: String) = CharArray(s.length) { letter(s[it]).toChar() }

    fun program(place: Int): RxProgram? = if (programAt[place] < 0) null else Reader(programAt[place]).program()

    /** The marks of [text], as bits. [letters] are its letters. */
    fun read(text: String, letters: CharArray): LongArray {
        val out = LongArray(words)
        out[0] = 1L
        var a = plain.step(0, edge, out)
        var b = loose.step(0, edge, out)
        var run = 0
        for (i in text.indices) {
            val c = text[i]
            // A digit counts with its place in the row of digits: "\\d{8}" is then one letter.
            val letter = if (c in '0'..'9') { if (run < 10) run++; digit[run * 10 - 10 + (c - '0')] } else { run = 0; letters[i].code }
            a = plain.step(a, letter, out)
            b = loose.step(b, letter, out)
        }
        plain.step(a, edge, out)
        loose.step(b, edge, out)
        return out
    }

    /** One automaton. A step that is not in the long row is in one of the usual rows. */
    private class Walk(file: ByteBuffer, private val letters: Int, words: Int) {
        private val states = file.getInt()
        private val quiet = file.getInt()
        private val rows = file.getInt()
        private val groups = file.getInt()
        private val marks = file.getInt()
        private val usual = chars(file, letters * USUAL)
        private val base = ints(file, states)
        /** The letter in the upper half, where it leads in the lower half. */
        private val steps = ints(file, rows)
        private val groupOf = chars(file, states - quiet)
        private val groupMarks = LongArray(groups * words)

        init {
            val from = chars(file, groups + 1)
            val mark = chars(file, marks)
            for (g in 0 until groups) for (k in from[g].code until from[g + 1].code) { val m = mark[k].code; groupMarks[g * words + (m shr 6)] = groupMarks[g * words + (m shr 6)] or (1L shl m) }
        }

        fun step(state: Int, letter: Int, out: LongArray): Int {
            val b = base[state]
            val s = steps[(b ushr 3) + letter]
            // Both are read before the choice, which nobody can guess: so it costs no jump.
            val own = s and 0xFFFF
            val shared = usual[(b and 7) * letters + letter].code
            val next = if (s ushr 16 == letter) own else shared
            if (next >= quiet) say(next, out)
            return next
        }

        private fun say(state: Int, out: LongArray) {
            val at = groupOf[state - quiet].code * out.size
            for (k in out.indices) out[k] = out[k] or groupMarks[at + k]
        }
    }

    /** Makes the steps of a program. The last part of a row stands first, because each step needs the one after it. */
    private inner class Reader(private var i: Int) {
        private var slots = 0
        private fun take() = programs[i++].code
        private fun set() = take() - 1
        private fun flag() = take() == 1

        fun program(): RxProgram {
            val groups = take()
            val first = set()
            val before = set()
            val least = take()
            val onlyAtStart = flag()
            val start = step(RxRun.Done)
            return RxProgram(start, groups, slots, if (first < 0) null else set(first), if (before < 0) null else set(before), least, onlyAtStart)
        }

        private fun step(next: RxRun.Step): RxRun.Step = when (val op = take()) {
            ONE -> RxRun.One(set(), next)
            TEXT -> { val n = take(); i += n; RxRun.Word(String(programs, i - n, n), next) }
            ROW -> { var now = next; repeat(take()) { now = step(now) }; now }
            EITHER -> { val n = take(); val first = IntArray(n); either(Array(n) { first[it] = set(); step(next) }, first) }
            MAYBE -> { val lazy = flag(); val first = set(); val part = step(next); if (lazy) RxRun.Either(arrayOf(next, part), intArrayOf(-1, first)) else RxRun.Either(arrayOf(part, next), intArrayOf(first, -1)) }
            MANY -> RxRun.Many(set(), take(), most(), flag(), set(), next)
            LOOP -> { val loop = RxRun.Loop(slots++, take(), most(), flag(), next); loop.part = step(loop); RxRun.Begin(loop) }
            GROUP -> { val slot = slots++; val number = take(); RxRun.Open(slot, step(RxRun.Close(slot, number, next))) }
            AGAIN -> RxRun.Again(take(), next)
            AHEAD -> { val not = flag(); RxRun.Ahead(not, step(RxRun.LookDone), next) }
            BEHIND -> { val not = flag(); val least = take(); val most = take(); RxRun.Behind(not, least, most, step(RxRun.LookDone), next) }
            BESIDE -> RxRun.Beside(flag(), flag(), set(), next)
            START -> RxRun.Start(next)
            END -> RxRun.End(next)
            EDGE -> RxRun.Edge(next)
            else -> error("Unknown step $op")
        }
        /** More ways than one step can hold: the last way of the first step is a step with the rest. */
        private fun either(ways: Array<RxRun.Step>, first: IntArray): RxRun.Step = if (ways.size <= WAYS) RxRun.Either(ways, first) else
            RxRun.Either(ways.copyOfRange(0, WAYS - 1) + either(ways.copyOfRange(WAYS - 1, ways.size), first.copyOfRange(WAYS - 1, ways.size)), first.copyOfRange(0, WAYS - 1) + -1)
        private fun most() = take().let { if (it == 0xFFFF) Int.MAX_VALUE else it }
    }

    companion object {
        /** Null without a file that can be used: then every pattern runs as a regular expression. */
        val default: RxTables? by lazy { try { RxTables::class.java.getResourceAsStream("/sms-intel/rules.bin")?.use { of(it.readBytes()) } } catch (e: Exception) { null } }

        /** Increase it when the same pattern gets another program or another meaning: then no older file is used. */
        const val FORMAT = 0x52580002
        /** [FORMAT], the size of the file and the checksum of all that follows. */
        const val HEAD = 12
        fun sum(file: ByteArray): Int = CRC32().apply { update(file, HEAD, file.size - HEAD) }.value.toInt()

        /** Null when [file] is damaged or old. */
        fun of(file: ByteArray): RxTables? {
            if (file.size < HEAD) return null
            val from = ByteBuffer.wrap(file)
            return if (from.getInt() == FORMAT && from.getInt() == file.size && from.getInt() == sum(file)) RxTables(from) else null
        }

        const val USUAL = 8
        /** The most ways of one step: they are bits beside the number of a letter. */
        const val WAYS = 54
        /** The first set: the characters of a word, for a word edge. */
        const val WORD = 0
        // The kinds of steps.
        const val ONE = 1; const val ROW = 3; const val EITHER = 4; const val MAYBE = 5; const val MANY = 6; const val LOOP = 7; const val GROUP = 8
        const val AGAIN = 9; const val AHEAD = 10; const val BEHIND = 11; const val BESIDE = 12; const val START = 13; const val END = 14; const val EDGE = 15
        const val TEXT = 2

        const val KINDS = 5
        /** What a character is: a capital letter, another letter, a number, something else or a mark on a letter. */
        fun kind(type: Int): Int = when (type) {
            Character.UPPERCASE_LETTER.toInt() -> 0
            Character.LOWERCASE_LETTER.toInt(), Character.TITLECASE_LETTER.toInt(), Character.MODIFIER_LETTER.toInt(), Character.OTHER_LETTER.toInt() -> 1
            Character.DECIMAL_DIGIT_NUMBER.toInt(), Character.LETTER_NUMBER.toInt(), Character.OTHER_NUMBER.toInt() -> 2
            Character.NON_SPACING_MARK.toInt(), Character.ENCLOSING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt() -> 4
            else -> 3
        }

        private fun chars(file: ByteBuffer, n: Int) = CharArray(n).also { file.asCharBuffer().get(it); file.position(file.position() + n * 2) }
        private fun ints(file: ByteBuffer, n: Int) = IntArray(n).also { file.asIntBuffer().get(it); file.position(file.position() + n * 4) }
        private fun longs(file: ByteBuffer, n: Int) = LongArray(n).also { file.asLongBuffer().get(it); file.position(file.position() + n * 8) }
    }
}
