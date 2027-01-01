package com.dhananjaytech.messages.intel

import java.util.concurrent.atomic.AtomicLongArray

/**
 * Runs a pattern on a text, step by step, as java.util.regex does: greedy, first way first, with a way back. The steps are
 * made before (RxTable in the tests) and stand in rules.bin. So nothing is compiled on the phone, no call leaves Kotlin,
 * and the phone reads a message exactly as the tests do. [Spelled] says what `\\b`, `\\w`, `\\d` and `\\s` mean.
 */
internal class RxRun(val s: String, private val letters: CharArray?, private val program: RxProgram, private val table: RxTables, val full: Boolean = false) {
    val to = s.length
    /** Start and end of each group, or -1. */
    val groups = IntArray(program.groups * 2 + 2) { -1 }
    val counts = IntArray(program.loops)
    var end = 0
    var lookTo = 0

    /** The number of characters that the character at [i] takes when it is in [set], or 0. */
    fun step(set: Int, i: Int): Int {
        if (i >= to) return 0
        val c = s[i]
        if (c.code and 0xFC00 == 0xD800 && i + 1 < to && Character.isLowSurrogate(s[i + 1])) return if (table.has(set, table.letterOfPair(c, s[i + 1]))) 2 else 0
        return if (table.has(set, if (letters != null) letters[i].code else table.letter(c))) 1 else 0
    }
    /** The same for the character that ends before [i]. */
    fun stepBack(set: Int, i: Int): Int {
        if (i <= 0) return 0
        if (i > 1 && Character.isSurrogatePair(s[i - 2], s[i - 1])) return if (table.has(set, table.letterOfPair(s[i - 2], s[i - 1]))) 2 else 0
        return if (table.has(set, letter(i - 1))) 1 else 0
    }
    fun isIn(set: Int, i: Int) = table.has(set, letter(i))
    private fun letter(i: Int) = if (letters != null) letters[i].code else table.letter(s[i])
    /** Whether something that begins with [set] can begin at [i], which can also be the end of the text. -1: with anything. */
    fun begins(set: Int, i: Int) = set < 0 || table.has(set, letterAt(i))
    fun letterAt(i: Int) = if (i < to) letter(i) else table.edge
    fun has(set: Int, letter: Int) = set < 0 || table.has(set, letter)
    /** Which of [ways] can begin at [i]. */
    fun next(ways: IntArray, from: Int, i: Int): Int {
        val letter = letterAt(i)
        var k = from
        while (k < ways.size && ways[k] >= 0 && !table.has(ways[k], letter)) k++
        return k
    }

    fun at(i: Int): Boolean {
        if (!program.start.go(this, i)) return false
        groups[0] = i; groups[1] = end
        return true
    }

    /** A step tries to go on from [i] and says whether everything after it fits too. */
    abstract class Step { abstract fun go(r: RxRun, i: Int): Boolean }

    object Done : Step() { override fun go(r: RxRun, i: Int): Boolean { if (r.full && i != r.to) return false; r.end = i; return true } }

    class One(private val set: Int, private val next: Step) : Step() {
        override fun go(r: RxRun, i: Int): Boolean { val n = r.step(set, i); return n > 0 && next.go(r, i + n) }
    }

    class Word(private val word: String, private val next: Step) : Step() {
        override fun go(r: RxRun, i: Int): Boolean = r.s.startsWith(word, i) && next.go(r, i + word.length)
    }

    /** [first]: the characters that each way can begin with, or -1 when it can also take none. */
    class Either(private val ways: Array<Step>, private val first: IntArray) : Step() {
        /** For many ways: the ones that can begin with a letter, as bits under the number of the letter. It fills itself. */
        private val known = if (ways.size in 5..RxTables.WAYS) AtomicLongArray(LongArray(32) { -1L }) else null
        override fun go(r: RxRun, i: Int): Boolean {
            if (known != null) {
                val letter = r.letterAt(i)
                var open = known.get(letter and 31)
                if ((open ushr RxTables.WAYS).toInt() != letter) {
                    open = letter.toLong() shl RxTables.WAYS
                    for (k in ways.indices) if (r.has(first[k], letter)) open = open or (1L shl k)
                    known.set(letter and 31, open)
                }
                open = open and (1L shl RxTables.WAYS) - 1
                while (open != 0L) { if (ways[open.countTrailingZeroBits()].go(r, i)) return true; open = open and open - 1 }
                return false
            }
            var k = r.next(first, 0, i)
            while (k < ways.size) { if (ways[k].go(r, i)) return true; k = r.next(first, k + 1, i) }
            return false
        }
    }

    /** One character, many times. [then]: what the step after it can begin with, or -1. */
    class Many(private val set: Int, private val min: Int, private val max: Int, private val lazy: Boolean, private val then: Int, private val next: Step) : Step() {
        override fun go(r: RxRun, i: Int): Boolean {
            var at = i
            var n = 0
            val goal = if (lazy) min else max
            while (n < goal) { val w = r.step(set, at); if (w == 0) break; at += w; n++ }
            if (n < min) return false
            if (lazy) {
                while (true) {
                    if (r.begins(then, at) && next.go(r, at)) return true
                    if (n >= max) return false
                    val w = r.step(set, at); if (w == 0) return false
                    at += w; n++
                }
            }
            while (true) {
                if (r.begins(then, at) && next.go(r, at)) return true
                if (n == min) return false
                at -= if (at - 2 >= i && Character.isLowSurrogate(r.s[at - 1]) && Character.isHighSurrogate(r.s[at - 2])) 2 else 1
                n--
            }
        }
    }

    /** A longer part, many times. The part always takes at least one character. */
    class Loop(private val slot: Int, private val min: Int, private val max: Int, private val lazy: Boolean, private val next: Step) : Step() {
        lateinit var part: Step
        fun begin(r: RxRun, i: Int): Boolean { val old = r.counts[slot]; r.counts[slot] = 0; val ok = go(r, i); r.counts[slot] = old; return ok }
        override fun go(r: RxRun, i: Int): Boolean {
            val n = r.counts[slot]
            if (n < min) return again(r, i, n)
            if (lazy) return next.go(r, i) || n < max && again(r, i, n)
            return n < max && again(r, i, n) || next.go(r, i)
        }
        private fun again(r: RxRun, i: Int, n: Int): Boolean { r.counts[slot] = n + 1; if (part.go(r, i)) return true; r.counts[slot] = n; return false }
    }
    class Begin(private val loop: Loop) : Step() { override fun go(r: RxRun, i: Int) = loop.begin(r, i) }

    class Open(private val group: Int, private val next: Step) : Step() {
        override fun go(r: RxRun, i: Int): Boolean { val old = r.counts[group]; r.counts[group] = i; val ok = next.go(r, i); r.counts[group] = old; return ok }
    }
    class Close(private val group: Int, private val number: Int, private val next: Step) : Step() {
        override fun go(r: RxRun, i: Int): Boolean {
            val g = number * 2
            val a = r.groups[g]; val b = r.groups[g + 1]
            r.groups[g] = r.counts[group]; r.groups[g + 1] = i
            if (next.go(r, i)) return true
            r.groups[g] = a; r.groups[g + 1] = b
            return false
        }
    }
    class Again(private val number: Int, private val next: Step) : Step() {
        override fun go(r: RxRun, i: Int): Boolean {
            val a = r.groups[number * 2]; val b = r.groups[number * 2 + 1]
            return a >= 0 && i + b - a <= r.to && r.s.regionMatches(i, r.s, a, b - a) && next.go(r, i + b - a)
        }
    }

    object LookDone : Step() { override fun go(r: RxRun, i: Int): Boolean = r.lookTo < 0 || i == r.lookTo }
    class Ahead(private val not: Boolean, private val part: Step, private val next: Step) : Step() {
        override fun go(r: RxRun, i: Int): Boolean { val old = r.lookTo; r.lookTo = -1; val fits = part.go(r, i); r.lookTo = old; return fits != not && next.go(r, i) }
    }
    class Behind(private val not: Boolean, private val least: Int, private val most: Int, private val part: Step, private val next: Step) : Step() {
        override fun go(r: RxRun, i: Int): Boolean {
            val old = r.lookTo
            r.lookTo = i
            var fits = false
            var at = i - least
            while (!fits && at >= maxOf(0, i - most)) fits = part.go(r, at--)
            r.lookTo = old
            return fits != not && next.go(r, i)
        }
    }
    /** The two look steps for one character, without a step inside. */
    class Beside(private val ahead: Boolean, private val not: Boolean, private val set: Int, private val next: Step) : Step() {
        override fun go(r: RxRun, i: Int): Boolean = (if (ahead) r.step(set, i) else r.stepBack(set, i)) > 0 != not && next.go(r, i)
    }

    class Start(private val next: Step) : Step() { override fun go(r: RxRun, i: Int) = i == 0 && next.go(r, i) }
    class End(private val next: Step) : Step() {
        override fun go(r: RxRun, i: Int): Boolean = (i == r.to || last(r, i)) && next.go(r, i)
        private fun last(r: RxRun, i: Int): Boolean = when (r.s[i]) {
            '\n' -> i == r.to - 1 && (i == 0 || r.s[i - 1] != '\r')
            '\r' -> i == r.to - 1 || i == r.to - 2 && r.s[i + 1] == '\n'
            '\u0085', '\u2028', '\u2029' -> i == r.to - 1
            else -> false
        }
    }
    class Edge(private val next: Step) : Step() {
        override fun go(r: RxRun, i: Int): Boolean = (i > 0 && r.isIn(RxTables.WORD, i - 1)) != (i < r.to && r.isIn(RxTables.WORD, i)) && next.go(r, i)
    }
}

/** The steps of one pattern. [first] and [before] are the characters that it can begin with and that can stand before it, or null. */
internal class RxProgram(val start: RxRun.Step, val groups: Int, val loops: Int, private val first: LongArray?, private val before: LongArray?, private val least: Int, private val onlyAtStart: Boolean) {
    /** The first place at or after [from] where the pattern fits. [letters] are the ones of [s], when somebody has them. */
    fun search(s: String, letters: CharArray?, from: Int, table: RxTables): RxRun? {
        val last = if (onlyAtStart) minOf(0, s.length - least) else s.length - least
        if (from > last) return null
        var run: RxRun? = null
        var left = if (before == null) 0 else if (from == 0) table.edge else if (letters != null) letters[from - 1].code else table.letter(s[from - 1])
        for (i in from..last) {
            val here = if (i == s.length) table.edge else if (letters != null) letters[i].code else table.letter(s[i])
            if ((first == null || has(first, here)) && (before == null || has(before, left))) {
                val r = run ?: RxRun(s, letters, this, table).also { run = it }
                if (r.at(i)) return r
            }
            left = here
        }
        return null
    }
    private fun has(set: LongArray, letter: Int) = (set[letter shr 6] shr letter) and 1L != 0L
}

/** Where a pattern fits, in the form that Kotlin's own Regex gives. The texts are cut out only when somebody asks. */
internal class RxFound(private val rx: Rx, private val s: String, private val letters: CharArray?, private val at: IntArray) : MatchResult {
    override val range: IntRange get() = at[0] until at[1]
    override val value: String get() = s.substring(at[0], at[1])
    override val groupValues: List<String> get() = object : AbstractList<String>() {
        override val size get() = at.size / 2
        override fun get(index: Int): String = if (at[index * 2] < 0) "" else s.substring(at[index * 2], at[index * 2 + 1])
    }
    override val groups: MatchGroupCollection get() = object : MatchGroupCollection, AbstractCollection<MatchGroup?>() {
        override val size get() = at.size / 2
        override fun iterator() = (0 until size).map(::get).iterator()
        override fun get(index: Int): MatchGroup? = if (at[index * 2] < 0) null else MatchGroup(s.substring(at[index * 2], at[index * 2 + 1]), at[index * 2] until at[index * 2 + 1])
    }
    override fun next(): MatchResult? { val from = at[1] + (if (at[0] == at[1]) 1 else 0); return if (from <= s.length) rx.search(s, letters, from) else null }
}
