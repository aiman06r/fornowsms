package com.dhananjaytech.messages.intel

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters

internal class DateToken(val start: Int, val end: Int, val date: LocalDate, val relative: Boolean)
internal class TimeToken(val start: Int, val end: Int, val minute: Int, val exact: Boolean)

/** Finds dates and times in one message. Words come from calendar.txt, so all ten languages work the same way. */
internal class When(private val f: Folded, private val hits: Hits, input: SmsInput) {
    private val zone: ZoneId = runCatching { ZoneId.of(input.zone) }.getOrDefault(ZoneOffset.UTC)
    val received: LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(input.receivedAt.coerceIn(0, MAX_TIME)), zone)
    private val today: LocalDate = received.toLocalDate()
    private val monthFirst = input.region == "US" || input.region == "PH"
    private val s = f.low

    val dates: List<DateToken> by lazy(LazyThreadSafetyMode.NONE) { findDates() }
    val times: List<TimeToken> by lazy(LazyThreadSafetyMode.NONE) { findTimes() }

    fun millis(t: LocalDateTime): Long = t.atZone(zone).toInstant().toEpochMilli()

    /** The last minute of the day: used for deadlines that give only a date. */
    fun endOf(date: LocalDate): Long = millis(date.atTime(23, 59))
    /** A day without a time: 09:00 on that day. */
    fun dayOf(date: LocalDate): Long = millis(date.atTime(9, 0))
    fun startOf(date: LocalDate): Long = millis(date.atStartOfDay())

    /** The date nearest after position [at], then nearest before it. */
    fun dateNear(at: Int, reach: Int = 60): DateToken? =
        dates.filter { it.start >= at && it.start - at <= reach }.minByOrNull { it.start } ?: dates.filter { it.end <= at && at - it.end <= reach }.maxByOrNull { it.end }

    /** The time that belongs to a date: just after it, or just before it, with no other date between. */
    fun timeFor(date: DateToken, reach: Int = 40): TimeToken? {
        val after = times.filter { it.start >= date.end - 1 && it.start - date.end <= reach && dates.none { d -> d !== date && d.start >= date.end && d.end <= it.start } }.minByOrNull { it.start }
        if (after != null) return after
        return times.filter { it.end <= date.start && date.start - it.end <= 24 && dates.none { d -> d !== date && d.start >= it.end && d.end <= date.start } }.maxByOrNull { it.end }
    }

    fun moment(date: DateToken?, time: TimeToken?): Long? = when {
        date != null && time != null -> millis(date.date.atTime(time.minute / 60, time.minute % 60))
        date != null -> startOf(date.date)
        time != null -> millis(today.atTime(time.minute / 60, time.minute % 60).let { if (it.isBefore(received.minusHours(2))) it.plusDays(1) else it })
        else -> null
    }

    private fun findDates(): List<DateToken> {
        val out = ArrayList<DateToken>(4)
        if (s.any { it in '0'..'9' }) {
            numeric.findAll(f).forEach { m ->
                val (a, _, b, c) = m.destructured
                val date = fromNumbers(a, b, c) ?: return@forEach
                out += DateToken(m.range.first, m.range.last + 1, date, false)
            }
            cjk.findAll(f).forEach { m -> withYear(m.groupValues[2].toInt(), m.groupValues[1].toInt())?.let { out += DateToken(m.range.first, m.range.last + 1, it, false) } }
            hits.all(Tag.MONTH).forEach { hit -> fromMonth(hit)?.let { d -> if (out.none { it.start < d.end && d.start < it.end }) out += d } }
            short.findAll(f).forEach { m ->
                val before = s.substring(maxOf(0, m.range.first - 14), m.range.first)
                if (!DATE_LEAD.containsMatchIn(before) || out.any { it.start <= m.range.last && m.range.first < it.end }) return@forEach
                val (a, b) = m.destructured
                val (day, month) = if (monthFirst) b.toInt() to a.toInt() else a.toInt() to b.toInt()
                val date = withYear(day, month) ?: return@forEach
                out += DateToken(m.range.first, m.range.last + 1, date, false)
            }
        }
        for (hit in hits.all(Tag.RELATIVE)) out += DateToken(hit.start, hit.end, today.plusDays(hit.value.toLong()), true)
        for (hit in hits.all(Tag.WEEKDAY)) {
            // "Fri, 25 Dec" is one date: the written date wins.
            if (out.any { !it.relative && it.start - hit.end in 0..5 || !it.relative && hit.start - it.end in 0..4 }) continue
            if (hit.end - hit.start == 3 && s[hit.start] in 'a'..'z' && !weekdayContext(hit)) continue
            val next = s.substring(maxOf(0, hit.start - 6), hit.start).endsWith("next ")
            var date = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.of(hit.value)))
            if (date == today && next) date = date.plusDays(7)
            out += DateToken(hit.start, hit.end, date, true)
        }
        out.sortBy { it.start }
        return out
    }

    /** "sat", "sun" and "mon" are also ordinary words. */
    private fun weekdayContext(hit: Hit): Boolean {
        val before = s.substring(maxOf(0, hit.start - 6), hit.start)
        return before.isBlank() || before.endsWith("on ") || before.endsWith("by ") || before.endsWith("this ") || before.endsWith("next ") || before.endsWith(", ") || before.endsWith("till ") || (hit.end < s.length && (s[hit.end] == ',' || s.startsWith(" at ", hit.end) || s.getOrNull(hit.end + 1)?.isDigit() == true))
    }

    private fun fromNumbers(a: String, b: String, c: String): LocalDate? {
        val x = a.toInt()
        val y = b.toInt()
        val z = c.toInt()
        val candidates = if (a.length == 4) listOf(Triple(x, y, z)) else {
            if (a.length > 2 || c.length == 3) return null
            val year = if (c.length == 2) 2000 + z else z
            if (monthFirst) listOf(Triple(year, x, y), Triple(year, y, x)) else listOf(Triple(year, y, x), Triple(year, x, y))
        }
        for ((year, month, day) in candidates) {
            if (year !in today.year - 3..today.year + 30) continue
            date(year, month, day)?.let { return it }
        }
        return null
    }

    private fun fromMonth(hit: Hit): DateToken? {
        var i = hit.start
        var gap = 0
        while (i > 0 && gap < 3 && s[i - 1] in " -/.,'") { i--; gap++ }
        if (i >= 2 && (s.startsWith("st", i - 2) || s.startsWith("nd", i - 2) || s.startsWith("rd", i - 2) || s.startsWith("th", i - 2)) && i >= 3 && s[i - 3] in '0'..'9') i -= 2
        else if (i >= 3 && s.startsWith("of", i - 2) && s[i - 3] == ' ') {
            i -= 3
            if (i >= 2 && s[i - 1] in 'a'..'z') i -= 2
        }
        while (i > 0 && s[i - 1] == ' ') i--
        var start = i
        while (start > 0 && s[start - 1] in '0'..'9' && i - start < 3) start--
        if (i - start in 1..2 && (start == 0 || (s[start - 1] != ':' && s[start - 1] != '.'))) {
            val day = s.substring(start, i).toInt()
            val (year, end) = yearAfter(hit.end)
            val date = (if (year != null) date(year, hit.value, day) else withYear(day, hit.value)) ?: return null
            return DateToken(start, end, date, false)
        }
        // "Dec 25, 2026"
        var j = hit.end
        while (j < s.length && j - hit.end < 2 && s[j] in " -./") j++
        val from = j
        while (j < s.length && s[j] in '0'..'9' && j - from < 5) j++
        if (j - from !in 1..2 || (j < s.length && s[j] == ':')) return null
        val day = s.substring(from, j).toInt()
        if (j + 1 < s.length && s[j] in 'a'..'z' && s.substring(j, j + 2) in ORDINALS) j += 2
        val (year, end) = yearAfter(j, fourDigits = true)
        val date = (if (year != null) date(year, hit.value, day) else withYear(day, hit.value)) ?: return null
        return DateToken(hit.start, end, date, false)
    }

    private fun yearAfter(at: Int, fourDigits: Boolean = false): Pair<Int?, Int> {
        var j = at
        while (j < s.length && j - at < 3 && s[j] in " -/.,'") j++
        val from = j
        while (j < s.length && s[j] in '0'..'9' && j - from < 5) j++
        val size = j - from
        val next = s.getOrNull(j)
        if (size == 4) {
            val year = s.substring(from, j).toInt()
            if (year in today.year - 3..today.year + 30) return year to j
        }
        // "25 Dec 10:30" and "25 Dec 10 am" hold a time, "25-Dec-26" holds a year.
        if (size == 2 && !fourDigits && next != ':' && !(next == '.' && s.getOrNull(j + 1)?.isDigit() == true)) {
            val year = 2000 + s.substring(from, j).toInt()
            val joined = from - at <= 1 && (from == at || s[at] != ' ' || s.getOrNull(at - 4) == ' ')
            val meridian = s.startsWith(" am", j) || s.startsWith(" pm", j) || s.startsWith("am", j) || s.startsWith("pm", j)
            if (joined && !meridian && year in today.year - 2..today.year + 12) return year to j
        }
        return null to at
    }

    private fun date(year: Int, month: Int, day: Int): LocalDate? =
        if (month in 1..12 && day in 1..31) runCatching { LocalDate.of(year, month, day) }.getOrNull() else null

    /** No year in the text: the date nearest to now, but at most about three months back. */
    private fun withYear(day: Int, month: Int): LocalDate? {
        val options = (-1..1).mapNotNull { date(today.year + it, month, day) }
        return options.firstOrNull { !it.isBefore(today.minusDays(100)) } ?: options.lastOrNull()
    }

    private fun findTimes(): List<TimeToken> {
        val out = ArrayList<TimeToken>(4)
        if (s.none { it in '0'..'9' } && !hits.has(Tag.NOON)) return out
        for (m in clock.findAll(f)) {
            val hour = m.groupValues[1].toInt()
            val minute = m.groupValues[2].toInt()
            val half = m.groupValues[3]
            if (m.value.contains('.') && half.isEmpty()) continue
            // "2026-12-25:10:20:30": a colon in front is fine only after a date.
            if (m.range.first > 1 && s[m.range.first - 1] == ':' && s[m.range.first - 2] in '0'..'9' && dates.none { it.end == m.range.first - 1 }) continue
            val h = hour24(hour, half) ?: continue
            out += TimeToken(m.range.first, m.range.last + 1, partOfDay(h, half, m.range.first, m.range.last + 1) * 60 + minute, true)
        }
        for (m in hourOnly.findAll(f)) {
            if (out.any { it.start <= m.range.last && m.range.first < it.end }) continue
            val h = hour24(m.groupValues[1].toInt(), m.groupValues[2]) ?: continue
            out += TimeToken(m.range.first, m.range.last + 1, h * 60, true)
        }
        for (m in military.findAll(f)) {
            if (out.any { it.start <= m.range.last && m.range.first < it.end }) continue
            out += TimeToken(m.range.first, m.range.last + 1, m.groupValues[1].toInt() * 60 + m.groupValues[2].toInt(), true)
        }
        for (hit in hits.all(Tag.OCLOCK)) {
            var i = hit.start
            while (i > 0 && s[i - 1] == ' ') i--
            var from = i
            while (from > 0 && s[from - 1] in '0'..'9' && i - from < 3) from--
            if (i - from !in 1..2 || (from > 0 && s[from - 1] == ':') || out.any { it.start < hit.end && from < it.end }) continue
            val hour = s.substring(from, i).toInt()
            if (hour !in 1..24) continue
            val h = partOfDay(hour % 24, "", from, hit.end)
            out += TimeToken(from, hit.end, guessHalf(h, from) * 60, false)
        }
        for (hit in hits.all(Tag.NOON)) if (out.none { it.start < hit.end + 1 && hit.start - 4 < it.end }) out += TimeToken(hit.start, hit.end, hit.value * 60, true)
        out.sortBy { it.start }
        return out
    }

    private fun hour24(hour: Int, half: String): Int? = when {
        half.startsWith("p") -> if (hour in 1..11) hour + 12 else if (hour in 12..23) hour else null
        half.startsWith("a") -> if (hour == 12) 0 else if (hour in 0..11) hour else null
        hour in 0..23 -> hour
        else -> null
    }

    /** "शाम 5 बजे", "5:30 in the evening". */
    fun partOfDay(hour: Int, half: String, start: Int, end: Int): Int {
        if (half.startsWith("a") || half.startsWith("p") || hour !in 1..11) return hour
        val part = hits.all(Tag.DAYPART).firstOrNull { it.end <= start && start - it.end <= 12 || it.start >= end && it.start - end <= 16 } ?: return hour
        return when (part.value) {
            1 -> hour
            2 -> if (hour in 1..5) hour + 12 else hour
            3 -> if (hour in 3..11) hour + 12 else hour
            else -> if (hour in 6..11) hour + 12 else hour
        }
    }

    /** An hour without am or pm: 1 to 6 is the afternoon, the rest depends on the time now. */
    fun guessHalf(hour: Int, at: Int): Int {
        if (hour !in 1..11) return hour
        if (hits.all(Tag.DAYPART).any { it.value == 1 && kotlin.math.abs(it.start - at) <= 20 }) return hour
        if (hour <= 6) return hour + 12
        val otherDay = dates.any { it.date != today && kotlin.math.abs(it.start - at) <= 30 }
        return if (!otherDay && hour <= received.hour) hour + 12 else hour
    }

    private companion object {
        const val MAX_TIME = 7_258_118_400_000L // year 2200
        val numeric = Rx("""(?<![\d./-])(\d{1,4})([-/.])(\d{1,2})\2(\d{2,4})(?!\d|[-/.]\d)""")
        val short = Rx("""(?<![\d./-])(\d{1,2})[/-](\d{1,2})(?![\d/-]|\.\d)""")
        val cjk = Rx("""(?<!\d)(\d{1,2})[月월] ?(\d{1,2})[日일]""")
        val clock = Rx("""(?<![\d.])([01]?\d|2[0-3])[:.h]([0-5]\d)(?!\d)(?::[0-5]\d(?!\d))?\s?(am|pm|a\.m|p\.m|hrs|hours)?(?![a-z])""")
        val hourOnly = Rx("""(?<![\d.:,/-])(1[0-2]|0?[1-9])\s?(am|pm|a\.m|p\.m)(?![a-z])""")
        val military = Rx("""(?<![\d.:,/-])([01]\d|2[0-3])([0-5]\d)\s?(?:hrs|hours)(?![a-z])""")
        val DATE_LEAD = Rx("""(?:on|by|due|date|dt|dated|till|before|until|for|le|am|em|el|tgl|från|से पहले|तक|दि)[ .:-]{0,3}$""")
        val ORDINALS = setOf("st", "nd", "rd", "th")
    }
}
