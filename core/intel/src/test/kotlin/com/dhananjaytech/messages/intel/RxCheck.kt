package com.dhananjaytech.messages.intel

import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.LongAdder
import kotlin.random.Random

/** Holds the marks and the matcher against java.util.regex: where a pattern fits its mark must stand, and every group must be the same. */
internal object RxCheck {
    @JvmStatic fun main(args: Array<String>) {
        val texts = File(args[0]).readLines().map { it.split('\t', limit = 5)[4].replace("\\n", "\n") }.distinct()
        check(texts, args.getOrElse(1) { "0" }.toInt()).forEach { (p, t) -> println(p.take(300) + "\n    " + t.take(300)) }
    }

    fun check(texts: List<String>, waste: Int = 0): Map<String, String> {
        val patterns = RxTable.patterns().map { it to it.regex }
        val bad = ConcurrentHashMap<String, String>()
        val nothing = patterns.associate { it.first.key to LongAdder() }
        val fits = LongAdder(); val runs = LongAdder()
        fun show(m: MatchResult?) = m?.let { it.range.toString() + it.groups.map { g -> g?.range } + it.groupValues }
        texts.parallelStream().forEach { t ->
            val f = Folded.of(t)
            // The three ways to search: in the lower case text, in the text with capitals, in any other text (without marks).
            for ((rx, real) in patterns) for ((way, text) in listOf(f.low, f.text, t).withIndex()) {
                if (halved(rx, text)) continue
                val hits = real.findAll(text).toList()
                val open = way == 2 || rx.open(f)
                if (hits.isNotEmpty()) fits.increment()
                if (open) runs.increment()
                if (hits.isEmpty() && open && way == 0) nothing.getValue(rx.key).increment()
                if (hits.isNotEmpty() && !open) bad.putIfAbsent(rx.pattern, "no mark: " + hits[0].value + "  IN  " + text)
                val mine = when (way) { 0 -> rx.findAll(f); 1 -> rx.findAllInText(f); else -> rx.findAll(text) }.toList()
                if (hits.map(::show) != mine.map(::show)) bad.putIfAbsent(rx.pattern, "real " + hits.map(::show) + " mine " + mine.map(::show) + "  IN  " + text)
                if (hits.isNotEmpty() != rx.containsMatchIn(text) || real.matches(text) != rx.matches(text)) bad.putIfAbsent(rx.pattern, "matches  IN  " + text)
            }
            // Pieces of the text, cut anywhere: a cut makes new edges, so a piece has its own mark.
            val random = Random(t.hashCode())
            val pieces = List(12) { k -> (if (k % 2 == 0) f.low else f.text).let { s -> val from = random.nextInt(s.length + 1); s.substring(from, random.nextInt(from, s.length + 1)) } }
            for ((rx, real) in patterns) if (!rx.openIn(f)) for (piece in pieces) if (!halved(rx, piece) && real.containsMatchIn(piece)) bad.putIfAbsent(rx.pattern, "no mark for the piece " + piece + "  IN  " + t)
        }
        println("${texts.size} texts, ${patterns.size} patterns: they fit ${fits.sum()} times, the marks let ${runs.sum()} through, ${bad.size} patterns are wrong")
        patterns.map { it.first to nothing.getValue(it.first.key).sum() }.sortedByDescending { it.second }.take(waste).forEach { (rx, n) -> println("%5.1f%% opened for nothing  %s".format(100.0 * n / texts.size, rx.pattern.take(150))) }
        return bad
    }

    /** A look back in java.util.regex sees only the second half of a letter such as U+1D400 and takes it for no letter. Ours sees the letter (RxTest). */
    private fun halved(rx: Rx, text: String) = "(?<" in rx.pattern && text.any(Char::isSurrogate) && text.codePoints().anyMatch { it > 0xFFFF && Character.isLetter(it) }
}
