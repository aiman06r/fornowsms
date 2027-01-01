package com.dhananjaytech.messages.intel

import java.util.BitSet

/** Writes the tree of a pattern as the program that [RxTables] reads and [RxRun] runs. */
internal class RxWriter {
    /** All sets of characters that the programs ask for. The first one is the word of a word edge. */
    val sets = ArrayList<BitSet>()
    private val numbers = HashMap<BitSet, Int>()

    init { number(RxSyntax.word()) }

    private fun number(set: BitSet): Int = numbers.getOrPut(set) { sets += set; sets.size - 1 }
    /** The number of a set plus one. 0: nothing is known. */
    private fun first(n: Node): Int = RxAtoms.first(n).let { (set, open) -> if (open) 0 else number(set) + 1 }
    private var groups = 0

    fun write(tree: Node): List<Int> {
        val out = ArrayList<Int>()
        groups = 0
        step(tree, null, out)
        return listOf(groups, first(tree), before(tree)?.let { number(it) + 1 } ?: 0, width(tree).first, if (atStart(tree)) 1 else 0) + out
    }

    private fun flag(b: Boolean) = if (b) 1 else 0

    /** The characters that can stand before a match, when the pattern begins with a word edge or a look back at one character. */
    private fun before(n: Node): BitSet? = when (n) {
        is Node.Group -> before(n.part)
        is Node.Either -> n.ways.map(::before).let { all -> if (all.any { it == null }) null else BitSet().apply { all.forEach { or(it!!) } } }
        is Node.Look -> if (n.ahead || n.part !is Node.One) null else (if (n.not) RxSyntax.not(n.part.chars).apply { set(RxAtoms.EDGE) } else n.part.chars.clone() as BitSet).apply {
            // The second half of a character outside the first plane: only the step itself can tell.
            set(0xD800, 0xE000)
        }
        is Node.Row -> {
            var out: BitSet? = null
            for ((i, p) in n.parts.withIndex()) {
                val here = if (p == Node.Edge) { val (set, open) = RxAtoms.first(Node.Row(n.parts.drop(i + 1))); if (!open && RxAtoms.within(set, RxSyntax.word())) RxSyntax.not(RxSyntax.word()).apply { set(RxAtoms.EDGE) } else null } else before(p)
                if (here != null) out = if (out == null) here else (out.clone() as BitSet).apply { and(here) }
                if (width(p).second > 0) break
            }
            out
        }
        else -> null
    }

    /** [then]: what the text after this part begins with, or null when that is not known. */
    private fun step(n: Node, then: BitSet?, out: ArrayList<Int>) {
        when (n) {
            is Node.One -> if (n.chars.cardinality() == 1 && !n.astral) { out += RxTables.TEXT; out += 1; out += n.chars.nextSetBit(0) } else { out += RxTables.ONE; out += number(n.chars) + 1 }
            is Node.Row -> {
                // Plain characters in a row are one step.
                val parts = ArrayList<Any>()
                for (p in n.parts) {
                    val c = (p as? Node.One)?.takeIf { it.chars.cardinality() == 1 && !it.astral }?.chars?.nextSetBit(0)?.toChar()
                    if (c == null) parts += p else if (parts.lastOrNull() is String) parts[parts.size - 1] = parts.last() as String + c else parts += c.toString()
                }
                out += RxTables.ROW; out += parts.size
                var after = then
                for (p in parts.reversed()) {
                    if (p is String) { out += RxTables.TEXT; out += p.length; p.forEach { out += it.code }; after = RxSyntax.single(p[0]); continue }
                    step(p as Node, after, out)
                    val (set, open) = RxAtoms.first(p)
                    after = if (!open) set else if (width(p).second == 0) after else after?.let { (it.clone() as BitSet).apply { or(set) } }
                }
            }
            is Node.Either -> { out += RxTables.EITHER; out += n.ways.size; for (w in n.ways) { out += first(w); step(w, then, out) } }
            is Node.Repeat -> {
                val part = n.part
                val most = if (n.max == RxSyntax.MANY) 0xFFFF else n.max
                if (part is Node.One) { out += RxTables.MANY; out += number(part.chars) + 1; out += n.min; out += most; out += flag(n.lazy); out += if (then == null) 0 else number(then) + 1 }
                else {
                    require(width(part).first > 0) { "a repeated part that can be empty" }
                    if (n.min == 0 && n.max == 1) { out += RxTables.MAYBE; out += flag(n.lazy); out += first(part); step(part, then, out) } else { out += RxTables.LOOP; out += n.min; out += most; out += flag(n.lazy); step(part, null, out) }
                }
            }
            is Node.Group -> { groups = maxOf(groups, n.number); out += RxTables.GROUP; out += n.number; step(n.part, then, out) }
            is Node.Again -> { out += RxTables.AGAIN; out += n.group }
            is Node.Look -> {
                val part = n.part
                if (part is Node.One) { out += RxTables.BESIDE; out += flag(n.ahead); out += flag(n.not); out += number(part.chars) + 1 }
                else if (n.ahead) { out += RxTables.AHEAD; out += flag(n.not); step(part, null, out) }
                else { val (least, most) = width(part); require(most < 1000) { "a look back without a limit" }; out += RxTables.BEHIND; out += flag(n.not); out += least; out += most; step(part, null, out) }
            }
            Node.Start -> out += RxTables.START
            Node.End -> out += RxTables.END
            Node.Edge -> out += RxTables.EDGE
        }
    }

    /** The least and the most characters that a part takes. */
    private fun width(n: Node): Pair<Int, Int> = when (n) {
        is Node.One -> 1 to 1
        is Node.Group -> width(n.part)
        is Node.Row -> n.parts.map(::width).let { all -> all.sumOf { it.first } to all.fold(0) { sum, w -> minOf(MUCH, sum + w.second) } }
        is Node.Either -> n.ways.map(::width).let { all -> all.minOf { it.first } to all.maxOf { it.second } }
        is Node.Repeat -> width(n.part).let { (a, b) -> a * n.min to minOf(MUCH.toLong(), b.toLong() * n.max).toInt() }
        is Node.Again -> 0 to MUCH
        else -> 0 to 0
    }

    private fun atStart(n: Node): Boolean = when (n) {
        Node.Start -> true
        is Node.Group -> atStart(n.part)
        is Node.Row -> n.parts.isNotEmpty() && atStart(n.parts[0])
        is Node.Either -> n.ways.all(::atStart)
        else -> false
    }

    private companion object { const val MUCH = 100_000 }
}
