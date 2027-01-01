package com.dhananjaytech.messages.intel

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.roundToLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Invented messages with the result a user expects. The tables are in src/test/resources/intel. */
class MessageTableTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = LocalDateTime.of(2026, 12, 25, 9, 32).atZone(zone).toInstant().toEpochMilli()
    private val intel = RuleIntel()

    private class Row(val kind: MessageKind, val sender: String, val saved: Boolean, val checks: List<Pair<String, String>>, val body: String, val lang: String)

    private fun rows(): List<Row> = listOf("english_and_world.txt", "indian_languages.txt", "short_and_unknown.txt").flatMap { file ->
        var lang = ""
        javaClass.getResourceAsStream("/intel/$file")!!.bufferedReader().readLines().mapNotNull { line ->
            if (line.startsWith("## ")) lang = line.drop(3)
            if (line.isBlank() || line.startsWith("#")) return@mapNotNull null
            val (kind, sender, checks, body) = line.split('~', limit = 4)
            Row(MessageKind.valueOf(kind), sender.removePrefix("*"), sender.startsWith("*"), checks.split(';').filter { '=' in it }.map { it.substringBefore('=') to it.substringAfter('=') }, body, lang)
        }
    }

    @Test fun table_has_at_least_400_messages() = assertTrue(rows().size >= 400, "only ${rows().size}")

    @Test fun every_message_reads_as_expected() {
        val wrong = rows().mapNotNull { r ->
            val got = intel.read(SmsInput(r.sender, r.body, now, r.saved, if (r.lang == "other") "XX" else "IN"))
            val problems = (if (got.kind != r.kind) listOf("kind ${got.kind} ${got.confidence} ${got.why.map { it.code }}") else r.checks.mapNotNull { (k, v) -> check(k, v, got, r)?.let { "$k is $it, not $v" } })
            if (problems.isEmpty()) null else "[${r.lang}] ${r.kind}: $problems\n    ${r.sender} | ${r.body}"
        }
        assertEquals(0, wrong.size, "\n" + wrong.joinToString("\n"))
    }

    /** Null when the value is right, else what the engine says. */
    private fun check(key: String, want: String, got: SmsInsight, r: Row): String? {
        val d = got.detail
        fun money(m: Money?) = if (m != null && m.minor == (want.toDouble() * 100).roundToLong()) null else "$m"
        fun text(s: String?) = if (s.equals(want, ignoreCase = true)) null else "$s"
        fun time(at: Long?): String? {
            val local = at?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDateTime() } ?: return "null"
            return if (if ('T' in want) local == LocalDateTime.parse(want) else local.toLocalDate() == LocalDate.parse(want)) null else "$local"
        }
        return when (key) {
            "code" -> text(when (d) { is Detail.Otp -> d.code.filter { it != ' ' }.takeIf { it == want.replace(" ", "") }?.let { want }; is Detail.Parcel -> d.deliveryCode; else -> null })
            "amount" -> money(when (d) { is Detail.Otp -> d.amount; is Detail.Transaction -> d.amount; is Detail.Bill -> d.amount; else -> null })
            "purpose" -> text((d as Detail.Otp).purpose)
            "in" -> text((d as Detail.Transaction).incoming.toString())
            "who" -> text((d as Detail.Transaction).counterparty)
            "bal" -> money((d as Detail.Transaction).balance)
            "instrument" -> text((d as Detail.Transaction).instrument)
            "status" -> text(when (d) { is Detail.Transaction -> d.status.name; is Detail.Trip -> d.status; else -> null })
            "end" -> text(when (d) { is Detail.Transaction -> d.accountEnding; is Detail.Bill -> d.accountEnding; else -> null })
            "cat" -> text(when (d) { is Detail.Transaction -> d.spendCategory; is Detail.Bill -> d.spendCategory; else -> null })
            "ref" -> text(when (d) { is Detail.Transaction -> d.reference; is Detail.Trip -> d.reference; is Detail.Event -> d.reference; else -> null })
            "min" -> money((d as Detail.Bill).minimumDue)
            "paid" -> text((d as Detail.Bill).paid.toString())
            "due" -> time((d as Detail.Bill).dueAt)
            "dayonly" -> text(when (d) { is Detail.Bill -> d.dueDayOnly; is Detail.Event -> d.dayOnly; is Detail.Parcel -> d.dayOnly; is Detail.Offer -> d.dayOnly; is Detail.Transaction -> d.dayOnly; is Detail.Trip -> d.dayOnly; else -> null }.toString())
            "mode" -> text((d as Detail.Trip).mode.name)
            "no" -> text((d as Detail.Trip).number)
            "from" -> text((d as Detail.Trip).from)
            "to" -> text((d as Detail.Trip).to)
            "dep" -> time((d as Detail.Trip).departsAt)
            "seats" -> text(when (d) { is Detail.Trip -> d.seats; is Detail.Event -> d.seats; else -> null }?.joinToString(","))
            "at" -> time((d as Detail.Event).at)
            "title" -> (d as Detail.Event).title.let { if (it != null && want in it) null else "$it" }
            "stage" -> text((d as Detail.Parcel).stage.name)
            "item" -> text((d as Detail.Parcel).item)
            "track" -> text((d as Detail.Parcel).trackingId)
            "coupon" -> text((d as Detail.Offer).coupon)
            "exp" -> time((d as Detail.Offer).expiresAt)
            "reason" -> want.split(',').filter { w -> got.scamReasons.none { it.name == w } }.let { if (it.isEmpty()) null else "${got.scamReasons}" }
            "span", "span2" -> (got.scamSpans + listOfNotNull(got.reminderHint?.let { it.spanStart until it.spanEnd })).map { r.body.substring(it.first, it.last + 1) }.let { if (want in it) null else "$it" }
            "remind" -> time(got.reminderHint?.at)
            else -> "an unknown check"
        }
    }
}
