package com.dhananjaytech.messages.intel

import java.time.LocalTime

/** Reminder hints and quick replies for messages from people. */
internal class ChatReader {
    // "by 1", "at 5": an hour with no "am" or "pm" and no other unit after it.
    private val bareHour = Rx("""(?:^|(?<=[\s(]))(by|at|before|around|till|@) ?(1[0-2]|0?[1-9])(?=$|[\s,.!?)])(?!\.\d|,\d| ?(?:am|pm|st|nd|rd|th|%|rs|rupees|people|persons|days?|weeks?|months?|years?|min|mins|minutes|hours?|hrs|km|places?|times?|kg|lakhs?|crore|of|per|jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec|baje|o'clock)\b)""")
    private val past = Rx("""\b(?:reached at|came at|left at|yesterday|ago|was at|had|slept|woke|went|happened|started at|ended|finished|kal raat)\b""")
    private val lead = setOf(Tag.CHAT_ARRIVE, Tag.CHAT_REMIND)

    fun reminder(m: Message): ReminderHint? {
        if (past.containsMatchIn(m.f)) return null
        val now = m.time.received
        class Moment(val start: Int, val end: Int, val minute: Int, val exact: Boolean)
        val clock = m.time.times.firstOrNull()?.let { t ->
            val lowText = m.low.substring(t.start, t.end)
            val half = lowText.any { it == 'm' }
            val minute = if (!half && t.exact && t.minute in 60..719) m.time.guessHalf(m.time.partOfDay(t.minute / 60, "", t.start, t.end), t.start) * 60 + t.minute % 60 else t.minute
            Moment(t.start, t.end, minute, true)
        } ?: bareHour.find(m.f)?.let { b ->
            val hour = m.time.guessHalf(m.time.partOfDay(b.groupValues[2].toInt(), "", b.range.first, b.range.last + 1).let { if (it == 12) 12 else it }, b.range.first)
            Moment(b.range.first, b.range.last + 1, (hour % 24) * 60, true)
        }
        val date = m.time.dates.firstOrNull { !it.date.isBefore(now.toLocalDate()) }
        val arrive = m.has(Tag.CHAT_ARRIVE)
        if (clock == null) {
            if (date == null || m.has(Tag.CHAT_QUESTION) || m.low.contains('?') || lead.none { m.has(it) } || date.date == now.toLocalDate()) return null
            val start = extend(m, date.start)
            return hint(m, m.time.millis(date.date.atTime(LocalTime.of(9, 0))), start, date.end)
        }
        if (lead.none { m.has(it) } && date == null && m.count(Tag.CHAT_TIME) == 0 && !m.has(Tag.NOON, Tag.OCLOCK)) return null
        val day = date?.date ?: now.toLocalDate()
        var at = day.atTime(clock.minute / 60, clock.minute % 60)
        if (date == null && !at.isAfter(now)) at = at.plusDays(1)
        if (!at.isAfter(now)) return null
        val early = if (arrive) at.minusMinutes(45) else at
        val finalAt = if (early.isAfter(now)) early else at
        var start = extend(m, clock.start)
        var end = clock.end
        if (date != null) {
            if (date.end <= clock.start && clock.start - date.end <= 6) start = minOf(start, date.start)
            if (date.start >= clock.end && date.start - clock.end <= 4) end = date.end
        }
        return hint(m, m.time.millis(finalAt), start, end)
    }

    /** Takes "by", "at" and a verb just before the time into the marked range. */
    private fun extend(m: Message, at: Int): Int {
        var start = at
        m.tagBefore(Tag.CHAT_TIME, start, 1)?.let { start = it.start }
        (m.tagBefore(Tag.CHAT_ARRIVE, start, 1) ?: m.tagBefore(Tag.CHAT_REMIND, start, 1))?.let { start = it.start }
        return start
    }

    private fun hint(m: Message, at: Long, start: Int, end: Int): ReminderHint {
        val range = m.f.original(start, end)
        return ReminderHint(at, range.first, range.last + 1)
    }

    fun replies(m: Message): List<String> {
        val language = language(m)
        val question = m.has(Tag.CHAT_QUESTION) || '?' in m.low
        val openQuestion = question && OPEN.any { w -> m.low.contains(w) }
        val short = m.length <= 24
        val intent = when {
            m.has(Tag.CHAT_WISH) -> "wish"
            m.has(Tag.CHAT_WHERE) -> "where"
            m.has(Tag.CHAT_HOWAREYOU) -> "howareyou"
            m.has(Tag.CHAT_FREE) -> "free"
            m.has(Tag.CHAT_BRING) -> "bring"
            m.has(Tag.CHAT_MONEYASK) -> "moneyask"
            m.has(Tag.CHAT_FILE) && !m.has(Tag.CHAT_CALL) -> "file"
            m.has(Tag.CHAT_CALL) -> "call"
            m.has(Tag.CHAT_NIGHT) -> "night"
            m.has(Tag.CHAT_MORNING) -> "morning"
            m.has(Tag.CHAT_CONGRATS) -> "congrats"
            m.has(Tag.CHAT_SORRY) && !question -> "sorry"
            m.has(Tag.CHAT_THANKS) && !question -> "thanks"
            m.has(Tag.CHAT_LOVE) -> "love"
            question -> if (openQuestion) "open" else "question"
            m.has(Tag.CHAT_ARRIVE) && (m.time.times.isNotEmpty() || m.time.dates.isNotEmpty() || bareHour.containsMatchIn(m.f) || short) -> "arrive"
            m.has(Tag.CHAT_GREET) && short -> "greet"
            m.has(Tag.CHAT_OK) && short -> "ok"
            else -> "default"
        }
        val all = m.data.replies
        return all["$intent:$language"] ?: all["default:$language"] ?: all["$intent:en"] ?: all.getValue("default:en")
    }

    fun language(m: Message): String {
        var best = 0
        val counts = IntArray(10)
        for (c in m.text) if (isIndic(c)) {
            val block = (c.code - 0x0900) / 0x80
            if (block in 0..8) counts[block]++
        }
        for (i in 0..8) if (counts[i] > counts[best]) best = i
        if (counts[best] >= 2) return when (best) {
            0 -> if (MARATHI.any { m.low.contains(it) }) "mr" else "hi"
            1 -> "bn"; 2 -> "pa"; 3 -> "gu"; 5 -> "ta"; 6 -> "te"; 7 -> "kn"; 8 -> "ml"
            else -> "en"
        }
        val marathi = m.count(Tag.CHAT_MARATHILATIN)
        val hindi = m.count(Tag.CHAT_HINGLISH)
        return if (marathi >= 2 && marathi > hindi || marathi >= 1 && hindi <= 1 && MARATHI_LATIN.containsMatchIn(m.f)) "mx" else if (hindi >= 2) "hx" else "en"
    }

    private companion object {
        val OPEN = listOf("what", "when", "where", "why", "how", "who", "which", "kab", "kahan", "kaise", "kyu", "kaun", "kitn", "kadhi", "kuthe", "kiti", "kasa", "कब", "कहाँ", "कहां", "कैसे", "क्यों", "कौन", "कितन", "केव्हा", "कधी", "कुठे", "कसे", "कशी", "किती", "काय", "શું", "ક્યારે", "ક્યાં", "કેમ", "என்ன", "எப்போது", "எங்கே", "எப்படி", "ఏమి", "ఎప్పుడు", "ఎక్కడ", "ఎలా", "কখন", "কোথায", "কেমন", "কেন", "কী", "ಏನು", "ಯಾವಾಗ", "ಎಲ್ಲಿ", "ಹೇಗೆ", "എന്ത", "എപ്പോ", "എവിടെ", "എങ്ങനെ", "ਕਦੋਂ", "ਕਿੱਥੇ", "ਕਿਵੇਂ", "ਕਿਉਂ")
        val MARATHI = listOf("आहे", "नाही", "काय", "तुम्ह", "आम्ह", "कधी", "कुठे", "आणि", "येत", "झाल", "माझ", "तुझ", "केव्हा", "कसा", "कशी", "उद्या", "वाजता", "पोहोच", "घेऊन", "करतो", "तू ")
        val MARATHI_LATIN = Rx("""\b(?:aahe|ahe|ahes|kadhi|kuthe|udya|yeto|yete|zala|yeshil|sangu|kay|mala|tula)\b""")
    }
}

internal val Message.length: Int get() = f.length
