package com.dhananjaytech.messages.data

import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.RuleIntel
import com.dhananjaytech.messages.intel.SmsInput
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlin.test.assertEquals

/**
 * What the app reminds of, with the real engine and the real database: exam/reminders.txt of :core:intel, and its unseen part.
 * The table of every run is in build/reports/reminders-exam.txt. A miss that the file does not name fails the test.
 */
class ReminderExamTest : DataTest() {
    @Test fun exam() = check("reminders", 364)
    /** Wordings that were written after the first repairs. */
    @Test fun more() = check("reminders-more", 91)
    /** Written before the first repair, and looked at after the last one. */
    @Test fun unseen() = check("reminders-unseen", 103)

    /** [of] = the same offer from its own header, when this one has another ending. */
    private class Row(val text: List<String>, val section: String, val line: Int, val of: Row? = null) {
        fun from(sender: String) = Row(text.take(4) + sender + text.drop(5), section, line, this)
        val reminder get() = text[0]; val topic get() = text[1]; val sum get() = text[2]; val merchant get() = text[3]; val sender get() = text[4]; val body get() = text[5]
        val known get() = text.getOrNull(6).orEmpty()
        val may get() = reminder.startsWith("~")
        val must get() = !may && reminder != "-"
        val kind get() = reminder.removePrefix("~").substringBefore(' ')
        val day get() = reminder.substringAfter(' ', "-")
    }

    private class Made(val kind: String, val at: Long?, val allDay: Boolean, val amount: Long?, val title: String)

    private fun minor(sum: String) = sum.takeUnless { it == "-" }?.toBigDecimal()?.movePointRight(2)?.longValueExact()

    private fun check(name: String, count: Int) = test(400) {
        var section = ""
        val rows = File("../intel/src/test/resources/exam/$name.txt").readLines().mapIndexedNotNull { i, line ->
            if (line.startsWith("## ")) section = line.drop(3)
            if (line.isBlank() || line.startsWith('#')) null else Row(line.split('|'), section, i + 1)
        }
        assertEquals(count, rows.map { it.body }.distinct().size)
        // Two messages of one sender can be about one thing, so each sender is once in a phone.
        val engine = RuleIntel()
        val phones = ArrayList<LinkedHashMap<String, Row>>()
        // Offers also come with a service ending, and older ones with none at all.
        val others = rows.filter { it.sender.endsWith("-P") }.flatMap { row -> listOf("-S", "").map { row.from(row.sender.removeSuffix("-P") + it) } }
        for (row in rows + others) {
            val key = engine.analyze(SmsInput(row.sender, row.body, NOW)).sender.groupKey
            (phones.firstOrNull { key !in it } ?: LinkedHashMap<String, Row>().also { phones += it })[key] = row
        }
        val misses = HashMap<Row, String>()
        val lines = ArrayList<String>()
        for (one in phones) {
            close()
            dbName = "test-${UUID.randomUUID()}.db"
            FakeTelephony.install().also { phone = it }
            start(engine)
            val ids = one.values.associateBy { phone.sms(it.sender, it.body, NOW) }
            data.syncer.sync()
            val made = rows("SELECT m.providerId, r.kind, r.at, r.allDay, r.amount, r.title FROM reminder r JOIN message m ON m.fingerprint = r.sourceFingerprint WHERE r.done = 0 AND r.deleted = 0").groupBy({ it.substringBefore('|').toLong() }) {
                val (_, kind, at, allDay, amount, title) = it.split('|', limit = 6)
                Made(kind, at.toLongOrNull(), allDay == "1", amount.toLongOrNull(), title)
            }
            val tabs = rows("SELECT providerId, category, kind FROM message").associate { r -> r.split('|').let { it[0].toLong() to (it[1] to it[2]) } }
            for ((id, row) in ids) {
                val (tab, kind) = tabs.getValue(id)
                row.of?.let { offer ->
                    val one = made[id]?.firstOrNull() ?: continue
                    misses[offer] = misses[offer].orEmpty() + if (row.sender.endsWith("-S")) "S" else "O"
                    lines += "$name:${row.line}|${misses[offer]}|$kind $tab [${one.kind} ${one.at?.let(Instant::ofEpochMilli)} ${one.amount} ${one.title}]|want none|${row.sender}|${row.body}"
                    continue
                }
                val (miss, got) = judge(row, made[id].orEmpty(), tab, engine)
                if (miss.isEmpty()) continue
                misses[row] = misses[row].orEmpty() + miss
                lines += "$name:${row.line}|$miss|$kind $tab $got|want ${row.text.take(4)}|${row.sender}|${row.body}"
            }
        }
        report(name, rows, misses, lines)
        val new = rows.filter { row -> misses[row].orEmpty().any { it !in row.known } }.map { it.line }
        assertEquals(emptyList(), new, "$name: new misses, see build/reports/$name-exam.txt")
    }

    private operator fun <T> List<T>.component6() = this[5]

    private fun judge(row: Row, made: List<Made>, tab: String, engine: RuleIntel): Pair<String, String> {
        val insight = engine.analyze(SmsInput(row.sender, row.body, NOW))
        val detail = insight.detail
        val topic = (detail as? Detail.Transaction)?.spendCategory ?: insight.topic ?: "-"
        val sum = when (detail) { is Detail.Transaction -> detail.amount; is Detail.Bill -> detail.amount; is Detail.Parcel -> detail.amount; is Detail.Otp -> detail.amount; else -> null }?.minor
        val merchant = when (detail) { is Detail.Transaction -> detail.counterparty; is Detail.Bill -> detail.biller; else -> null } ?: "-"
        val one = made.firstOrNull()
        val at = one?.at?.let { Instant.ofEpochMilli(it).atZone(ZoneId.of("Asia/Kolkata")).toLocalDateTime() }
        val bill = row.kind in BILLS
        val misses = buildString {
            if (one != null && row.reminder == "-") append('F')
            if (one == null && row.must) append('N')
            if (one != null && row.reminder != "-") {
                val right = when { row.day == "-" -> at == null; 'T' in row.day -> at.toString().take(16) == row.day && !one.allDay; else -> at?.toLocalDate().toString() == row.day }
                if (!right) append('D')
                if (one.kind != row.kind) append('K')
            }
            if (row.sum != "?" && (sum != minor(row.sum) || one != null && bill && one.amount != minor(row.sum))) append('A')
            if (row.topic != "?" && topic != row.topic) append('C')
            if (row.merchant != "?" && !merchant.equals(row.merchant, ignoreCase = true)) append('M')
            if (row.reminder == "-" && (tab == "bills" && row.sum == "-" && row.topic == "-" || tab == "money" && row.sender.endsWith("-P")) || row.must && bill && tab in setOf("offers", "spam", "services", "personal")) append('T')
        }
        return misses to "${one?.let { "[${it.kind} $at${if (it.allDay) "" else "!"} ${it.amount} ${it.title}]" }} $topic $sum $merchant (${detail?.javaClass?.simpleName})"
    }

    private fun report(name: String, rows: List<Row>, misses: Map<Row, String>, lines: List<String>) {
        fun count(of: List<Row>, letter: Char) = of.count { letter in misses[it].orEmpty() }
        val table = buildString {
            appendLine("%-52s %5s".format(name, "all") + WORDS.values.joinToString("") { "%10s".format(it) } + "%10s".format("all right"))
            fun line(title: String, of: List<Row>) { appendLine("%-52s %5d".format(title, of.size) + WORDS.keys.joinToString("") { "%10d".format(count(of, it)) } + "%10d".format(of.count { it !in misses })) }
            rows.groupBy { it.section }.forEach { (section, of) -> line(section, of) }
            line("All", rows)
            appendLine("No reminder wanted: ${rows.count { it.reminder == "-" }}, wanted: ${rows.count { it.must }}, either: ${rows.count { it.may }}")
        }
        File("build/reports").mkdirs()
        File("build/reports/$name-exam.txt").writeText(table + "\n" + lines.sortedBy { it.substringAfter(':').substringBefore('|').toInt() }.joinToString("\n") + "\n")
        println(table)
    }

    private companion object {
        val BILLS = setOf("BILL", "CARD", "INSURANCE")
        val WORDS = linkedMapOf('F' to "false", 'S' to "false -S", 'O' to "false old", 'N' to "missed", 'D' to "day", 'A' to "sum", 'K' to "kind", 'T' to "tab", 'C' to "topic", 'M' to "merchant")
    }
}
