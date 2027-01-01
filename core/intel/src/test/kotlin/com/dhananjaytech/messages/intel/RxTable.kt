package com.dhananjaytech.messages.intel

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.net.URLClassLoader
import java.util.BitSet

/**
 * Makes rules.bin: one table that finds in a single walk over a text which patterns can fit at all. Run it after each
 * change to a pattern (docs/build/INTEL.md has the command). A pattern that the file does not know works too, only slower.
 */
internal object RxTable {
    private const val USUAL = RxTables.USUAL
    /** Letters that came with Unicode 16. Java 25 knows them and Java 21 does not: they count as unknown, so that every Java makes the same file. */
    private const val NEW = "\u0897\u1C89\u1C8A\uA7CB\uA7CC\uA7CD\uA7DA\uA7DB\uA7DC"
    /** A character that no Unicode has. */
    private const val UNKNOWN = 0x0378

    @JvmStatic fun main(args: Array<String>) {
        val t = System.nanoTime()
        val file = File(args[0])
        file.writeBytes(pack(patterns(), true))
        println("${file.name}: ${file.length() / 1024} KB, ${(System.nanoTime() - t) / 1_000_000_000} s")
    }

    private val home = File(RuleIntel::class.java.protectionDomain.codeSource.location.toURI())
    private val path = RuleIntel::class.java.name.substringBeforeLast('.')

    /** The engine once more, with other classes and, if given, with another rules.bin. */
    fun apart(rules: ByteArray? = null): ClassLoader = object : URLClassLoader(arrayOf(home.toURI().toURL()), RuleIntel::class.java.classLoader) {
        override fun loadClass(name: String, resolve: Boolean): Class<*> = if (name.startsWith("$path.")) findLoadedClass(name) ?: findClass(name) else super.loadClass(name, resolve)
        override fun getResourceAsStream(name: String): InputStream? = if (rules != null && name.endsWith("rules.bin")) ByteArrayInputStream(rules) else super.getResourceAsStream(name)
    }

    /** All patterns of the engine. A class makes its patterns once, so all classes are loaded again, apart from the ones in use. */
    fun patterns(): List<Rx> {
        val apart = apart()
        val rx = apart.loadClass(Rx::class.java.name)
        fun field(name: String) = rx.getDeclaredField(name).apply { isAccessible = true }
        val made = ArrayList<Any>()
        field("made").set(null, made)
        File(home, path.replace('.', '/')).list()!!.sorted().filter { it.endsWith(".class") }.forEach { Class.forName(path + "." + it.removeSuffix(".class"), true, apart) }
        // The patterns that belong to an engine and not to a class.
        apart.loadClass(RuleIntel::class.java.name).getDeclaredConstructor().newInstance()
        val (raw, ignoreCase, fold) = listOf(field("raw"), field("ignoreCase"), field("fold"))
        return made.map { Rx(raw.get(it) as String, ignoreCase.getBoolean(it), fold.getBoolean(it)) }.distinctBy { listOf(it.pattern, it.ignoreCase, it.key) }.sortedBy { it.key }
    }

    fun show(b: BitSet): String = if (b.cardinality() > 40) "<" + b.cardinality() + ">" else b.stream().toArray().joinToString("") { if (it == RxAtoms.EDGE) "|" else it.toChar().toString() }
    fun tree(rx: Rx): Node = RxSyntax(rx.pattern, rx.ignoreCase).parse()

    fun pack(patterns: List<Rx>, talk: Boolean = false): ByteArray {
        // The marks: one for each different need. Mark 0 stands on every text.
        val marks = LinkedHashMap<List<List<BitSet>>, Int>()
        fun mark(needs: List<List<BitSet>>?) = if (needs == null) 0 else marks.getOrPut(needs) { marks.size + 1 }
        val rows = patterns.map { rx -> RxAtoms.of(tree(rx)).let { (whole, part) -> if (talk && whole == null) println("no help: ${rx.pattern}"); Triple(rx, mark(whole), mark(part)) } }
        val atoms = LinkedHashMap<List<BitSet>, MutableList<Int>>()
        for ((needs, id) in marks) for (row in needs) atoms.getOrPut(row) { ArrayList(1) } += id

        // Characters that every piece and every program treats alike are one letter of the table.
        val writer = RxWriter()
        val programs = rows.map { (rx) -> try { writer.write(tree(rx)) } catch (e: IllegalArgumentException) { if (talk) println("no program (${e.message}): ${rx.pattern}"); null } }
        val sets = (writer.sets + atoms.keys.flatten()).distinct()
        val number = sets.withIndex().associate { (i, s) -> s to i }
        val byChar = Array(RxSyntax.ALL) { BitSet() }
        for ((i, s) in sets.withIndex()) { var c = s.nextSetBit(0); while (c >= 0) { byChar[c].set(i); c = s.nextSetBit(c + 1) } }
        for (c in NEW) byChar[c.code] = byChar[UNKNOWN]
        val letters = LinkedHashMap<BitSet, Int>()
        val letterOf = IntArray(byChar.size) { letters.getOrPut(byChar[it]) { letters.size } }
        val fits = letters.keys.toList()

        val pages = LinkedHashMap<List<Int>, Int>()
        val pageOf = (0 until 512).map { p -> pages.getOrPut(letterOf.slice(p * 128 until p * 128 + 128)) { pages.size } }
        val bytes = ByteArrayOutputStream()
        val out = DataOutputStream(bytes)
        out.write(ByteArray(RxTables.HEAD))
        out.writeInt(rows.size); out.writeInt(marks.size + 1); out.writeInt(pages.size); out.writeInt(fits.size); out.writeInt(letterOf[RxAtoms.EDGE])
        for (k in 0 until RxTables.KINDS) out.writeInt(letterOf[RxSyntax.PAIRS + k])
        for (n in 1..10) for (d in 0..9) out.writeInt(letterOf[if (n == 1) '0'.code + d else RxSyntax.RUNS + (n - 2) * 10 + d])
        check(rows.map { it.first.key }.toSet().size == rows.size) { "Two patterns have the same key" }
        check(fits.size < 1023) { "Too many letters for RxRun.Either: ${fits.size}" }
        rows.forEach { out.writeLong(it.first.key) }
        out.shorts(rows.map { it.second }); out.shorts(rows.map { it.third })
        out.shorts(pageOf); out.shorts(pages.keys.flatten())
        out.writeInt(writer.sets.size)
        for (set in writer.sets.indices) for (w in 0 until (fits.size + 63) / 64) out.writeLong((0 until 64).fold(0L) { sum, k -> if (w * 64 + k < fits.size && fits[w * 64 + k][set]) sum or (1L shl k) else sum })
        var at = 0
        for (p in programs) out.writeInt(if (p == null) -1 else at.also { at += p.size })
        out.writeInt(at)
        for (p in programs) if (p != null) out.shorts(p)
        if (talk) println("${programs.count { it != null }} programs of $at steps, ${writer.sets.size} sets")
        if (talk) println("${rows.size} patterns, ${marks.size} marks, ${atoms.size} pieces, ${fits.size} letters, ${pages.size} pages")
        val (loose, words) = atoms.entries.partition { RxAtoms.loose(it.key) }
        for (part in listOf(words, loose)) walk(part.map { (row, _) -> IntArray(row.size) { number.getValue(row[it]) } }, part.map { it.value }, fits, out, talk)
        return bytes.toByteArray().also { ByteBuffer.wrap(it).putInt(RxTables.FORMAT).putInt(it.size).putInt(RxTables.sum(it)) }
    }

    private fun DataOutputStream.shorts(all: Iterable<Int>) = all.forEach { check(it in 0..0xFFFF) { "$it is too large" }; writeShort(it) }

    /** One automaton. A state is the set of pieces that have begun; every piece can begin at every place. */
    private fun walk(list: List<IntArray>, outs: List<List<Int>>, fits: List<BitSet>, out: DataOutputStream, talk: Boolean) {
        val starts = fits.map { fit -> list.indices.filter { fit[list[it][0]] }.map { it * 16 } }
        val lettersOf = Array((list.maxOf { it.max() }) + 1) { set -> BitSet().apply { fits.forEachIndexed { k, fit -> if (fit[set]) set(k) } } }
        var first = IntArray(0)
        val keys = ArrayList<List<Int>>()
        val marksOf = ArrayList<List<Int>>()
        val ids = HashMap<Pair<List<Int>, List<Int>>, Int>()
        fun state(open: List<Int>, found: List<Int>) = ids.getOrPut(open to found) { keys += open; marksOf += found; keys.size - 1 }
        state(emptyList(), emptyList())
        val rowOf = ArrayList<IntArray>()
        val byOpen = HashMap<List<Int>, IntArray>()
        var at = 0
        while (at < keys.size) {
            check(keys.size < 60_000) { "The table is too large" }
            val open = keys[at++]
            rowOf += byOpen.getOrPut(open) {
                // Only the letters that carry an open piece on lead elsewhere than from the first state.
                val row = if (open.isEmpty()) IntArray(fits.size) else first.clone()
                val live = BitSet()
                if (open.isEmpty()) live.set(0, fits.size) else for (o in open) live.or(lettersOf[list[o / 16][o % 16]])
                var k = live.nextSetBit(0)
                while (k >= 0) {
                    val fit = fits[k]
                    val more = ArrayList<Int>()
                    val found = BitSet()
                    fun step(o: Int) { val piece = list[o / 16]; if (o % 16 + 1 == piece.size) outs[o / 16].forEach(found::set) else more += o + 1 }
                    for (o in starts[k]) step(o)
                    for (o in open) if (fit[list[o / 16][o % 16]]) step(o)
                    more.sort()
                    row[k] = state(more, found.stream().toArray().toList())
                    k = live.nextSetBit(k + 1)
                }
                if (open.isEmpty()) first = row
                row
            }
        }
        // States that say something come last, so that the walk asks only one question at each step.
        val order = (keys.indices.filter { marksOf[it].isEmpty() } + keys.indices.filter { marksOf[it].isNotEmpty() }).toIntArray()
        val place = IntArray(order.size).also { p -> order.forEachIndexed { i, s -> p[s] = i } }
        val quiet = marksOf.count { it.isEmpty() }

        // Most steps of a state are the same as in one of a few usual rows (after a letter, after a space, after a digit).
        // Only the others are kept: all rows pushed into one long row, each at its own place, with the letter beside the
        // step. The letter tells whose step it is.
        val all = byOpen.values.toList()
        fun other(a: IntArray, b: IntArray): Int { var n = 0; for (k in a.indices) if (a[k] != b[k]) n++; return n }
        val usual = arrayListOf(rowOf[0])
        val cost = IntArray(all.size) { other(all[it], usual[0]) }
        val some = all.indices.step(maxOf(1, all.size / 400)).toList()
        repeat(USUAL - 1) {
            val candidates = some.sortedByDescending { cost[it] }.take(60)
            val best = candidates.maxBy { c -> some.sumOf { maxOf(0, cost[it] - other(all[it], all[c])) } }
            usual += all[best]
            for (i in all.indices) cost[i] = minOf(cost[i], other(all[i], all[best]))
        }
        val usualOf = java.util.IdentityHashMap<IntArray, Int>()
        for (row in all) usualOf[row] = usual.indices.minBy { other(row, usual[it]) }
        val baseOf = java.util.IdentityHashMap<IntArray, Int>()
        val letter = HashMap<Int, Int>()
        val to = HashMap<Int, Int>()
        val taken = BitSet()
        val bases = BitSet()
        val special = all.map { row -> val u = usual[usualOf.getValue(row)]; row to fits.indices.filter { row[it] != u[it] } }
        for ((row, mine) in special.sortedByDescending { it.second.size }) {
            var b: Int
            if (mine.isNotEmpty()) {
                var slot = taken.nextClearBit(mine[0])
                while (bases[slot - mine[0]] || mine.any { taken[slot - mine[0] + it] }) slot = taken.nextClearBit(slot + 1)
                b = slot - mine[0]
            } else b = bases.nextClearBit(0)
            bases.set(b)
            baseOf[row] = b
            for (k in mine) { taken.set(b + k); letter[b + k] = k; to[b + k] = place[row[k]] }
        }
        val size = maxOf(taken.length(), bases.length()) + fits.size
        val groups = LinkedHashMap<List<Int>, Int>()
        val groupOf = order.drop(quiet).map { s -> groups.getOrPut(marksOf[s]) { groups.size } }
        out.writeInt(order.size); out.writeInt(quiet); out.writeInt(size); out.writeInt(groups.size); out.writeInt(groups.keys.sumOf { it.size })
        out.shorts(usual.flatMap { row -> row.map { place[it] } })
        order.forEach { out.writeInt(baseOf.getValue(rowOf[it]) * USUAL + usualOf.getValue(rowOf[it])) }
        for (k in 0 until size) out.writeInt(((letter[k] ?: 0xFFFF) shl 16) or (to[k] ?: 0))
        out.shorts(groupOf)
        var from = 0
        out.shorts(groups.keys.map { from.also { _ -> from += it.size } } + from.let { groups.keys.sumOf { it.size } }); out.shorts(groups.keys.flatten())
        if (talk) println("${list.size} pieces, ${order.size} states, ${all.size} rows, $size steps (${special.sumOf { it.second.size }} used), ${groups.size} groups")
    }
}
