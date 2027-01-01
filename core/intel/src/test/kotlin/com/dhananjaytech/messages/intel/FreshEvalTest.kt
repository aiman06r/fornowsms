package com.dhananjaytech.messages.intel

import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.roundToLong
import kotlin.test.Test
import kotlin.test.assertEquals

/** Scores the message sets that were written in new wording. The first score of each set is in docs/build/INTEL.md. Sets B and H (fresh_b.txt, fresh_h.txt) are not read here, so that no rule follows them. */
class FreshEvalTest {
    private val now = LocalDateTime.of(2026, 12, 25, 9, 32).atZone(ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()
    private val intel = RuleIntel()

    @Test fun report() {
        val alarms = listOf("fresh_a", "fresh_c", "fresh_d", "fresh_e", "fresh_f", "fresh_g", "fresh_p", "codes_bills_seen", "codes_dev", "codes_dev2", "codes_dev3", "codes_check").sumOf(::score)
        assertEquals(0, alarms, "real messages called spam or scam")
    }

    private fun score(set: String): Int {
        val file = javaClass.getResourceAsStream("/intel/$set.txt") ?: return 0
        val kinds = sortedMapOf<String, IntArray>()
        val langs = linkedMapOf<String, IntArray>()
        val fields = sortedMapOf<String, IntArray>()
        val reliability = Reliability()
        val mistakes = StringBuilder()
        var alarms = 0
        var lang = ""
        fun MutableMap<String, IntArray>.add(key: String, ok: Boolean) = getOrPut(key) { IntArray(2) }.let { it[1]++; if (ok) it[0]++ }
        file.bufferedReader().forEachLine { line ->
            if (line.startsWith("## ")) lang = line.drop(3)
            if (line.isBlank() || line.startsWith("#")) return@forEachLine
            val (kind, sender, checks, body) = line.split('~', limit = 4)
            val got = intel.read(SmsInput(sender, body.replace("\\n", "\n"), now, false, "IN"))
            val ok = got.kind.name == kind
            kinds.add(kind, ok); langs.add(lang, ok); reliability.add(got.confidence, ok)
            if (kind != "SPAM" && kind != "SCAM" && (got.kind == MessageKind.SPAM || got.kind == MessageKind.SCAM)) alarms++
            if (!ok) mistakes.append("[$lang] want $kind got ${got.kind} ${"%.2f".format(got.confidence)} ${got.why.map { it.code }} | $body\n")
            for (check in checks.split(';').filter { '=' in it }) {
                val (key, want) = check.split('=')
                val found = field(key, got.detail)
                val same = if (key == "amount") found == (want.toDouble() * 100).roundToLong().toString() else if (want == "-") found == null else found == want
                fields.add(key, same)
                if (!same) mistakes.append("[$lang] $key want $want got $found | $body\n")
            }
        }
        fun table(name: String, of: Map<String, IntArray>) = of.entries.joinToString("\n", "\n$name\n", "\n") { "  %-12s %d/%d".format(it.key, it.value[0], it.value[1]) }
        val head = "Right: ${kinds.values.sumOf { it[0] }} of ${kinds.values.sumOf { it[1] }}. Real messages called spam or scam: $alarms. Right when sure: %.1f%%\n".format(reliability.sureShare() * 100)
        File("build/reports").mkdirs()
        File("build/reports/intel-$set.txt").writeText(head + table("Kind", kinds) + table("Language", langs) + table("Exact facts", fields) + "\n$reliability\nMistakes\n$mistakes")
        return alarms
    }

    private fun field(key: String, d: Detail?): String? = when (key) {
        "code" -> when (d) { is Detail.Otp -> d.code; is Detail.Parcel -> d.deliveryCode; else -> null }
        "amount" -> when (d) { is Detail.Transaction -> d.amount.minor; is Detail.Bill -> d.amount?.minor; is Detail.Otp -> d.amount?.minor; else -> null }?.toString()
        "in" -> (d as? Detail.Transaction)?.incoming?.toString()
        else -> error("unknown check $key")
    }
}
