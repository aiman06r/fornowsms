package com.dhananjaytech.messages.intel

import java.util.BitSet

/** The part of the pattern language that the rules use, as a tree. Anything else is refused, and the pattern then runs without help. */
internal sealed interface Node {
    /** One character. The bits after [RxSyntax.PAIRS] stand for the kinds of characters outside the first plane, which are two chars long. */
    class One(val chars: BitSet) : Node { val astral = chars.nextSetBit(RxSyntax.PAIRS) >= 0 }
    class Row(val parts: List<Node>) : Node
    class Either(val ways: List<Node>) : Node
    class Repeat(val part: Node, val min: Int, val max: Int, val lazy: Boolean) : Node
    class Group(val number: Int, val part: Node) : Node
    class Look(val ahead: Boolean, val not: Boolean, val part: Node) : Node
    class Again(val group: Int) : Node
    data object Edge : Node
    data object Start : Node
    data object End : Node
}

internal class RxSyntax(private val s: String, private val ignoreCase: Boolean) {
    private var i = 0
    var groups = 0
        private set

    fun parse(): Node { val n = either(); require(i == s.length) { "Rest: ${s.substring(i)}" }; return n }

    private fun either(): Node {
        val ways = arrayListOf(row())
        while (i < s.length && s[i] == '|') { i++; ways += row() }
        return ways.singleOrNull() ?: Node.Either(ways)
    }

    private fun row(): Node {
        val parts = ArrayList<Node>()
        while (i < s.length && s[i] != '|' && s[i] != ')') parts += repeated(one())
        return parts.singleOrNull() ?: Node.Row(parts)
    }

    private fun repeated(n: Node): Node {
        if (i >= s.length) return n
        val (min, max) = when (s[i]) {
            '?' -> 0 to 1
            '*' -> 0 to MANY
            '+' -> 1 to MANY
            '{' -> {
                val end = s.indexOf('}', i)
                val cells = s.substring(i + 1, end).split(',')
                i = end
                cells[0].toInt() to (if (cells.size == 1) cells[0].toInt() else cells[1].ifEmpty { null }?.toInt() ?: MANY)
            }
            else -> return n
        }
        i++
        val lazy = i < s.length && s[i] == '?'
        if (lazy) i++
        require(i >= s.length || s[i] !in "+*?{") { "Two repeats" }
        return Node.Repeat(n, min, max, lazy)
    }

    private fun one(): Node {
        val c = s[i++]
        return when (c) {
            '(' -> group()
            '[' -> Node.One(set())
            '.' -> Node.One(not(BitSet().apply { for (x in "\n\r\u0085\u2028\u2029") set(x.code) }))
            '^' -> Node.Start
            '$' -> Node.End
            '\\' -> escape()
            else -> { require(!Character.isSurrogate(c)); Node.One(cases(single(c))) }
        }
    }

    private fun group(): Node {
        fun close(n: Node): Node { require(s[i] == ')'); i++; return n }
        if (s[i] != '?') { val number = ++groups; return close(Node.Group(number, either())) }
        for ((mark, make) in LOOKS) if (s.startsWith(mark, i)) { i += mark.length; return close(make(either())) }
        error("Unknown group: ${s.substring(i).take(6)}")
    }

    private fun escape(): Node {
        val c = s[i]
        if (c == 'b') { i++; return Node.Edge }
        if (c in '1'..'9') { i++; return Node.Again(c - '0') }
        val chars = shorthand()
        return Node.One(if (chars.cardinality() == 1) cases(chars) else chars)
    }

    /** What stands after a backslash, also inside a set. */
    private fun shorthand(): BitSet {
        val c = s[i++]
        return when (c) {
            'd' -> span('0', '9')
            'w' -> word()
            's' -> space()
            'D' -> not(span('0', '9'))
            'W' -> not(word())
            'S' -> not(space())
            'n' -> single('\n')
            'r' -> single('\r')
            't' -> single('\t')
            'u' -> { i += 4; single(s.substring(i - 4, i).toInt(16).toChar()) }
            'p' -> {
                val end = s.indexOf('}', i)
                val kinds = when (val name = s.substring(i + 1, end)) { "L" -> 0..1; "Lu" -> 0..0; "N" -> 2..2; "M" -> 4..4; else -> error("Unknown class $name") }
                i = end + 1
                BitSet().apply { for (x in 0 until CHARS) if (RxTables.kind(Character.getType(x)) in kinds) set(x); for (k in kinds) set(PAIRS + k) }
            }
            else -> { require(!c.isLetterOrDigit()) { "Unknown escape $c" }; single(c) }
        }
    }

    private fun set(): BitSet {
        val negative = s[i] == '^'
        if (negative) i++
        val out = BitSet()
        while (s[i] != ']') {
            require(s[i] != '[' && !s.startsWith("&&", i)) { "Set in a set" }
            if (s[i] == '\\') {
                i++
                val chars = shorthand()
                require(s[i] != '-' || s[i + 1] == ']' || chars.cardinality() != 1) { "Span from an escape" }
                out.or(if (chars.cardinality() == 1) cases(chars) else chars)
                continue
            }
            val from = s[i++]
            require(!Character.isSurrogate(from))
            if (s[i] == '-' && s[i + 1] != ']') { require(s[i + 1] != '\\'); out.or(cases(span(from, s[i + 1]))); i += 2 } else out.or(cases(single(from)))
        }
        i++
        return if (negative) not(out) else out
    }

    private fun cases(chars: BitSet): BitSet {
        if (!ignoreCase) return chars
        val out = chars.clone() as BitSet
        for (x in 0 until CHARS) { val u = Character.toUpperCase(x); if (chars[u] || chars[Character.toLowerCase(u)] || chars[Character.toLowerCase(x)]) out.set(x) }
        return out
    }

    companion object {
        const val MANY = Int.MAX_VALUE
        const val CHARS = 0x10000
        const val PAIRS = CHARS + 1
        /** A digit that is the second, third ... tenth or later one in a row. Only the marks tell them apart. */
        const val RUNS = PAIRS + RxTables.KINDS
        const val ALL = RUNS + 90
        private val LOOKS = listOf<Pair<String, (Node) -> Node>>("?:" to { it }, "?=" to { Node.Look(true, false, it) }, "?!" to { Node.Look(true, true, it) }, "?<=" to { Node.Look(false, false, it) }, "?<!" to { Node.Look(false, true, it) })
        fun single(c: Char) = BitSet().apply { set(c.code) }
        fun span(a: Char, b: Char) = BitSet().apply { set(a.code, b.code + 1) }
        fun word() = BitSet().apply { var i = 0; while (i < Spelled.WORD.length) { val from = Spelled.WORD[i]; if (Spelled.WORD.getOrNull(i + 1) == '-') { or(span(from, Spelled.WORD[i + 2])); i += 3 } else { set(from.code); i++ } } }
        private fun space() = BitSet().apply { for (x in " \t\n\u000B\u000C\r") set(x.code) }
        fun not(b: BitSet) = (b.clone() as BitSet).apply { flip(0, CHARS); flip(PAIRS, PAIRS + RxTables.KINDS) }
    }
}
