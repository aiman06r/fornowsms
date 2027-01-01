package com.dhananjaytech.messages.intel

import java.util.BitSet

/** Pieces of text of which at least one stands in every text that a pattern fits: "\b(?:from|since)\b" needs one of the two words. */
internal object RxAtoms {
    /** The place before the first and after the last character counts as one more character. */
    const val EDGE = RxSyntax.CHARS
    private val LINE_END = BitSet().apply { for (c in "\n\u000B\u000C\r\u0085\u2028\u2029") set(c.code); set(EDGE) }
    private val WORD = RxSyntax.word()
    private val NO_WORD = (WORD.clone() as BitSet).apply { flip(0, EDGE + 1) }
    private const val MOST = 400

    /** A row of characters. [before] and [after] limit the characters that touch it; [edge]: a word edge at its start or end that is not decided yet. */
    private class Piece(val sets: List<BitSet>, val before: BitSet? = null, val after: BitSet? = null, val edgeBefore: Boolean = false, val edgeAfter: Boolean = false)
    private class Info(val exact: List<Piece>?, val needs: List<Piece>? = null, val head: List<Piece> = NOTHING, val tail: List<Piece> = NOTHING)
    private val NOTHING = listOf(Piece(emptyList()))
    private val GAP = Info(null)

    /** The pieces for a search in the whole text and for a search in a part of it, where the ends of the part are no limits. Null: every text can fit. */
    fun of(tree: Node): Pair<List<List<BitSet>>?, List<List<BitSet>>?> {
        val groups = HashMap<Int, List<Piece>?>()
        val info = info(tree, groups)
        val best = better(info.needs, info.exact) ?: return null to null
        return windows(best, true) to windows(best, false)
    }

    private fun and(a: BitSet?, b: BitSet?): BitSet? = if (a == null) b else if (b == null) a else (a.clone() as BitSet).apply { and(b) }
    fun within(a: BitSet, b: BitSet) = (a.clone() as BitSet).apply { andNot(b) }.isEmpty

    private fun join(a: Piece, b: Piece): Piece {
        var before = a.before
        var after = b.after
        val sets = ArrayList(a.sets)
        if (a.sets.isEmpty()) before = and(a.before, b.before)
        else if (b.before != null) sets[sets.size - 1] = and(sets.last(), b.before)!!
        if (b.sets.isEmpty()) after = and(a.after, b.after)
        else { sets += b.sets[0].let { if (a.sets.isEmpty() && a.after == null) it else and(it, a.after)!! }; sets += b.sets.drop(1) }
        var edgeBefore = a.edgeBefore || a.sets.isEmpty() && b.edgeBefore
        var edgeAfter = b.edgeAfter || b.sets.isEmpty() && a.edgeAfter
        if (sets.isNotEmpty()) {
            if (edgeBefore && within(sets.first(), WORD)) before = and(before, NO_WORD)
            if (edgeAfter && within(sets.last(), WORD)) after = and(after, NO_WORD)
            edgeBefore = false; edgeAfter = false
        }
        return Piece(sets, before, after, edgeBefore, edgeAfter)
    }

    private fun join(a: List<Piece>, b: List<Piece>) = a.flatMap { x -> b.map { y -> join(x, y) } }

    private fun info(n: Node, groups: MutableMap<Int, List<Piece>?>): Info = when (n) {
        is Node.One -> if (n.astral) GAP else Info(listOf(Piece(listOf(n.chars))))
        is Node.Group -> info(n.part, groups).also { groups[n.number] = it.exact }
        is Node.Again -> groups[n.group]?.let { Info(it) } ?: GAP
        Node.Edge -> Info(listOf(Piece(emptyList(), edgeBefore = true, edgeAfter = true)))
        Node.Start -> Info(listOf(Piece(emptyList(), before = BitSet().apply { set(EDGE) })))
        Node.End -> Info(listOf(Piece(emptyList(), after = LINE_END)))
        is Node.Look -> Info(listOf(look(n)))
        is Node.Row -> row(n.parts.map { info(it, groups) })
        is Node.Either -> {
            val ways = n.ways.map { info(it, groups) }
            if (ways.all { it.exact != null } && ways.sumOf { it.exact!!.size } <= MOST) Info(ways.flatMap { it.exact!! })
            else {
                val needs = ways.map { better(it.needs, it.exact) }
                Info(null, if (needs.any { it == null }) null else needs.flatMap { it!! }, small(ways.map { it.exact ?: it.head }), small(ways.map { it.exact ?: it.tail }))
            }
        }
        is Node.Repeat -> {
            val part = info(n.part, groups)
            val exact = part.exact
            when {
                n.min == 0 && n.max == 1 && exact != null && exact.size <= 60 -> Info(NOTHING + exact)
                n.min == 0 -> GAP
                exact != null -> {
                    var all: List<Piece> = exact
                    var times = 1
                    while (times < minOf(n.min, 8) && all.size * exact.size <= MOST) { all = join(all, exact); times++ }
                    if (times == n.max) Info(all) else Info(null, all, all, all)
                }
                else -> Info(null, part.needs, part.head, part.tail)
            }
        }
    }

    private fun small(all: List<List<Piece>>) = all.flatten().let { if (it.size > MOST) NOTHING else it }

    private fun row(parts: List<Info>): Info {
        var now = NOTHING
        var best: List<Piece>? = null
        var head: List<Piece>? = null
        for (p in parts) {
            val exact = p.exact
            if (exact != null && now.size * exact.size <= MOST) { now = join(now, exact); continue }
            val start = exact ?: p.head
            val upTo = if (now.size * start.size <= MOST) join(now, start) else now
            best = better(best, upTo); best = better(best, p.needs); best = better(best, exact)
            head = head ?: upTo
            now = exact ?: p.tail
        }
        return if (head == null) Info(now) else Info(null, better(best, now), head, now)
    }

    /** What a look ahead or back says about the one character next to it. */
    private fun look(n: Node.Look): Piece {
        val limit: BitSet? = if (n.not) {
            val out = BitSet()
            info(n.part, HashMap()).exact?.forEach { p -> if (p.sets.size == 1 && p.before == null && p.after == null && !p.edgeBefore && !p.edgeAfter) out.or(p.sets[0]) }
            // The part can also be a set with characters outside the first plane: then the first plane is enough here.
            if (n.part is Node.One) out.or(n.part.chars)
            out.clear(EDGE + 1, EDGE + 5)
            if (out.isEmpty) null else out.apply { flip(0, EDGE + 1) }
        } else if (n.ahead) first(n.part).takeIf { !it.second }?.first else (n.part as? Node.One)?.takeIf { !it.astral }?.chars
        return if (n.ahead) Piece(emptyList(), after = limit) else Piece(emptyList(), before = limit)
    }

    /** The characters that [n] can begin with, and whether it can also take none. */
    fun first(n: Node): Pair<BitSet, Boolean> = when (n) {
        is Node.One -> (n.chars.clone() as BitSet).apply { if (n.astral) { set(0xD800, 0xE000); clear(EDGE + 1, EDGE + 5) } } to false
        is Node.Group -> first(n.part)
        is Node.Either -> n.ways.map(::first).let { all -> BitSet().apply { all.forEach { or(it.first) } } to all.any { it.second } }
        is Node.Repeat -> first(n.part).let { it.first to (it.second || n.min == 0) }
        is Node.Row -> {
            val out = BitSet()
            var open = true
            for (p in n.parts) if (open) first(p).let { out.or(it.first); open = it.second }
            out to open
        }
        Node.End -> LINE_END to false
        is Node.Again -> BitSet().apply { set(0, EDGE + 1) } to true
        else -> BitSet() to true
    }

    // How often a character stands in a text message, roughly. Only the choice between two pieces depends on it, never the result.
    private val COMMON = FloatArray(RxSyntax.ALL) { c ->
        when {
            c >= RxSyntax.RUNS -> floatArrayOf(0.003f, 0.0015f, 0.0012f, 0.0006f, 0.0005f, 0.0003f, 0.0003f, 0.0002f, 0.0004f)[(c - RxSyntax.RUNS) / 10]
            c == ' '.code -> 0.15f
            c in 'a'.code..'z'.code -> 0.65f * "zqxjkvbpygfwmucldrhsnioate".indexOf(c.toChar()).let { (it + 1) / 351f }
            c in '0'.code..'9'.code -> 0.005f
            c in 'A'.code..'Z'.code -> 0.004f
            c in 0x0900..0x0D7F -> 0.004f
            c < 128 -> 0.004f
            c == EDGE -> 0.02f
            else -> 0.00001f
        }
    }
    private val chance = java.util.IdentityHashMap<BitSet, Float>()
    private fun chance(b: BitSet): Float = chance.getOrPut(b) { var sum = 0f; var i = b.nextSetBit(0); while (i >= 0) { sum += COMMON[i]; i = b.nextSetBit(i + 1) }; minOf(1f, sum) }

    private fun chance(all: List<Piece>): Float = all.fold(0f) { sum, p -> sum + likely(runs(listOfNotNull(p.before) + p.sets + listOfNotNull(p.after))) }
    /** The last digit of a row knows how many stand before it, so the others say nothing more. A number that must end there is rare. */
    private fun likely(row: List<BitSet>): Float {
        var out = 1f
        for (k in row.indices) if (k + 1 == row.size || !isDigit(row[k]) || !isDigit(row[k + 1])) out *= if (k > 0 && isDigit(row[k - 1]) && !row[k].intersects(DIGITS)) minOf(0.3f, chance(row[k])) else chance(row[k])
        return out
    }

    private fun better(a: List<Piece>?, b: List<Piece>?): List<Piece>? {
        val x = a?.takeIf { all -> all.none { it.sets.isEmpty() } }
        val y = b?.takeIf { all -> all.none { it.sets.isEmpty() } }
        return if (x == null) y else if (y == null || chance(x) <= chance(y)) x else y
    }

    /** The shortest piece of each row that is rare enough. Long pieces would make the table large. */
    private fun windows(all: List<Piece>, whole: Boolean): List<List<BitSet>>? {
        val out = LinkedHashSet<List<BitSet>>()
        for (p in all) {
            val row = runs(listOfNotNull(p.before.takeIf { whole }) + p.sets + listOfNotNull(p.after.takeIf { whole }))
            var best = row.take(1)
            var bestChance = 2f
            search@ for (size in 1..minOf(row.size, 9)) {
                for (from in 0..row.size - size) {
                    val part = row.subList(from, from + size)
                    // "Any letter" several times in a row makes the table large.
                    if (size > WIDE_MOST && part.any(::wide)) continue
                    val c = likely(part)
                    if (c < bestChance * 0.7f) { best = part; bestChance = c }
                }
                if (bestChance < RARE) break@search
            }
            if (bestChance > 0.4f) return null
            out += best.map(::written)
        }
        return out.toList()
    }
    /** Says of each digit which one in a row it can be: the fourth "\d" of "\d{4}" is at least the fourth, and exactly that after a letter. */
    private fun runs(row: List<BitSet>): List<BitSet> {
        var digits = 0
        var exact = false
        return row.map { set ->
            if (isDigit(set)) digits++ else { digits = 0; exact = !set.intersects(DIGITS) }
            val (from, to) = if (digits == 0) 1 to 10 else if (exact) minOf(10, digits) to minOf(10, digits) else minOf(10, digits) to 10
            runSets.getOrPut(Triple(set, from, to)) {
                (set.clone() as BitSet).apply {
                    clear('0'.code, '9'.code + 1)
                    for (d in 0..9) if (set['0'.code + d]) for (n in from..to) set(if (n == 1) '0'.code + d else RxSyntax.RUNS + (n - 2) * 10 + d)
                }
            }
        }
    }
    private val DIGITS = RxSyntax.span('0', '9')
    private fun isDigit(set: BitSet) = set.nextSetBit(0) >= '0'.code && set.nextSetBit('9'.code + 1).let { it < 0 || it >= RxSyntax.RUNS }
    private val runSets = HashMap<Triple<BitSet, Int, Int>, BitSet>()
    private const val RARE = 1e-6f
    private val WIDE_MOST = Integer.getInteger("wide", 2)
    /** Any letter, not one letter in its two cases. The sets for the character beside a piece hold nearly everything. */
    private fun wide(b: BitSet) = b.cardinality() in 9..2000 && !isDigit(b)
    /** Pieces that hold a digit or any letter get an automaton of their own: together with the words they would need a state for each mixture. */
    fun loose(piece: List<BitSet>) = piece.any { wide(it) || isDigit(it) }

    private val written = java.util.IdentityHashMap<BitSet, BitSet>()
    /** The characters as they stand in the text before it is made lower case. A pattern may be used on both forms. */
    private fun written(low: BitSet): BitSet = written.getOrPut(low) { (low.clone() as BitSet).apply { for (c in 0 until EDGE) if (low[c.toChar().lowercaseChar().code]) set(c) } }
}
