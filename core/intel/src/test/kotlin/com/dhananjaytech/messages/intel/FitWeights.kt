package com.dhananjaytech.messages.intel

import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Learns weights.txt from our own invented messages (the tables in src/test/resources/intel). Run it after a change to
 * the word lists or the readers: the messages of an exam stay out of it: it never reads fresh_b.txt or fresh_h.txt.
 *
 * It starts at the weights of round 4 (start_weights.txt) and also learns from wordings that were written apart from the rules (outside.txt).
 * What counts is the score on wording families that were left out, not the score on the messages it learned from: round 5
 * reached 100% on its own practice wordings and was no better in the exam.
 *
 * Signs are left out at random while it learns. A new message always has words that no list knows, so the weights must
 * not depend on one sign, and the stated confidence must fit messages where something is missing.
 */
internal object FitWeights {
    private class Row(val kind: Int, val signs: BooleanArray, val set: String, val body: String)

    private val SETS = listOf("english_and_world", "indian_languages", "short_and_unknown", "practice", "fresh_a", "fresh_c", "fresh_d", "fresh_e", "fresh_f", "fresh_g", "fresh_p", "outside")
    /** Left out in turn. The first weights have already seen the other sets, so these say nothing. */
    private val LEFT_OUT = listOf("fresh_f", "fresh_p") + List(6) { "families $it" } + List(6) { "extra $it" }
    private const val ROUNDS = 120
    private val now = LocalDateTime.of(2026, 12, 25, 9, 32).atZone(ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()

    @JvmStatic fun main(args: Array<String>) {
        val intel = RuleIntel()
        val rows = SETS.flatMap { load(it, intel) }
        val start = WordLists.weights(javaClass.getResourceAsStream("/intel/start_weights.txt")!!.bufferedReader().readLines())
        // Each fit has its own random numbers, so they can run side by side with the same result.
        val learned = (LEFT_OUT + "").parallelStream().map { set -> set to write(fit(rows.filter { it.set != set }, start)) }.toList().toMap()
        val totals = sortedMapOf<String, DoubleArray>()
        for (set in LEFT_OUT) {
            val views = { w: Array<FloatArray> -> rows.filter { it.set == set }.map { it to KindJudge(w).judge(KindJudge.expand(it.signs)) } }
            for ((name, w) in listOf("learned without it" to WordLists.weights(learned.getValue(set).lines()), "start" to start)) for ((r, v) in views(w)) {
                val t = totals.getOrPut("${set.substringBefore(' ')}, $name") { DoubleArray(5) }
                val right = v.kind == KindJudge.KINDS[r.kind]
                val sure = v.share >= 0.88f && v.firm >= 0.4f
                t[0]++; if (right) t[1]++; if (sure) t[2]++; if (sure && right) t[3]++
                t[4] -= ln(maxOf(1e-6f, v[KindJudge.KINDS[r.kind]]).toDouble())
                if ("-v" in args && !right && name != "start") println("  ${KindJudge.KINDS[r.kind]} -> ${v.kind} %.2f | ${r.body}".format(v.share))
            }
        }
        totals.forEach { (name, t) -> println("%-32s %.0f of %.0f right; when sure %.0f of %.0f; loss %.4f".format(name, t[1], t[0], t[3], t[2], t[4] / t[0])) }
        val file = File(args[0])
        file.writeText(learned.getValue(""))
        println("${rows.size} messages, ${file.length() / 1024} KB")
    }

    private fun load(set: String, intel: RuleIntel): List<Row> {
        val file = javaClass.getResourceAsStream("/intel/$set.txt") ?: return emptyList()
        var lang = ""
        return file.bufferedReader().readLines().mapNotNull { line ->
            if (line.startsWith("## ")) lang = line.drop(3)
            if (line.isBlank() || line.startsWith("#")) return@mapNotNull null
            val (kind, sender, family, body) = line.split('~', limit = 4)
            val k = KindJudge.KINDS.indexOf(MessageKind.valueOf(kind))
            // The judge does not see messages from people, advertisers and fraud.
            if (k < 0 || sender.startsWith("*") || sender.endsWith("-P") || kind == "OFFER" && sender.startsWith("+")) return@mapNotNull null
            val fold = if (set == "outside") family.substringBefore('.') + " " + (family.substringAfter('.').hashCode() and 0x7fffffff) % 6 else set
            Row(k, intel.signs(SmsInput(sender, body, now, false, if (lang == "other") "XX" else "IN")), fold, body)
        }
    }

    private fun fit(rows: List<Row>, start: Array<FloatArray>): Array<FloatArray> {
        val random = Random(11)
        val kinds = KindJudge.KINDS.size
        val w = Array(KindJudge.SIZE) { start[it].copyOf() }
        val g = Array(KindJudge.SIZE) { FloatArray(kinds) { 1f } }
        val order = rows.toMutableList()
        val sums = FloatArray(kinds)
        // Kinds with few messages count a little more.
        val share = IntArray(kinds).also { n -> rows.forEach { n[it.kind]++ } }.map { sqrt(rows.size / kinds.toFloat() / maxOf(1, it)).coerceIn(0.7f, 1.6f) }
        repeat(ROUNDS) { round ->
            order.shuffle(random)
            val rate = 0.05f * (1f - round / ROUNDS.toFloat() * 0.8f)
            for (row in order) {
                val active = KindJudge.expand(thin(row.signs, random))
                sums.fill(0f)
                for (i in active) for (k in 0 until kinds) sums[k] += w[i][k]
                val top = sums.max()
                var total = 0f
                for (k in 0 until kinds) { sums[k] = exp(sums[k] - top); total += sums[k] }
                for (k in 0 until kinds) {
                    val error = (sums[k] / total - (if (k == row.kind) 1f else 0f)) * share[row.kind]
                    for (i in active) {
                        g[i][k] += error * error
                        w[i][k] -= rate * error / sqrt(g[i][k])
                    }
                }
            }
        }
        return w
    }

    private val TAGS = Tag.entries.size
    private fun thin(signs: BooleanArray, random: Random): BooleanArray {
        val out = signs.copyOf()
        // Readers know few phrases, so they miss new wording more often than the wide lists of meanings do.
        val readersGone = random.nextFloat() < 0.35f
        val senderGone = random.nextFloat() < 0.4f
        for (i in out.indices) {
            if (!out[i]) continue
            val tag = if (i < TAGS) Tag.entries[i] else if (i < TAGS * 2) Tag.entries[i - TAGS] else null
            val sign = if (tag == null) KindJudge.Sign.entries[i - TAGS * 2] else null
            out[i] = when {
                sign == KindJudge.Sign.ALWAYS -> true
                sign != null && (sign.name.startsWith("READ_") || sign.name.startsWith("SURE_") || sign.name.startsWith("CLUE_")) -> !readersGone && random.nextFloat() > 0.15f
                sign != null && sign.name.startsWith("FROM_") -> !senderGone
                sign != null -> random.nextFloat() > 0.04f
                tag!!.name.startsWith("MEAN_") -> random.nextFloat() > 0.22f
                else -> random.nextFloat() > 0.35f
            }
        }
        return out
    }

    private fun write(w: Array<FloatArray>): String = buildString {
        append("# Written by FitWeights from our own invented messages. Do not edit: change the lists or the messages and run it again.\n")
        append("# One sign on each line, with its weight for each kind. *2 is \"more than once\", = is a sign that is not a word, & joins two signs.\n")
        for (i in w.indices) {
            val cells = w[i].withIndex().filter { kotlin.math.abs(it.value) >= 0.02f }
            if (cells.isNotEmpty()) append(KindJudge.name(i)).append(cells.joinToString("", postfix = "\n") { " ${KindJudge.KINDS[it.index]}:" + "%.2f".format(java.util.Locale.ROOT, it.value) })
        }
    }
}
