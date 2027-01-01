package com.dhananjaytech.messages.chat.text

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val days = listOf(
    "dd-MM-yyyy", "dd/MM/yyyy", "dd.MM.yyyy", "yyyy-MM-dd", "dd-MMM-yyyy", "dd MMM yyyy", "d MMM yyyy", "d MMMM yyyy", "dd-MM-yy", "dd/MM/yy", "dd-MMM-yy", "dd MMM yy", "ddMMMyy",
    "d MMMM", "dd-MMM", "dd MMM", "d MMM", "MMMM d", "MMM d", "ddMMM",
).map { DateTimeFormatter.ofPattern(it, Locale.ENGLISH) }

private val clocks = listOf("hh:mm a", "h:mm a", "hh:mma", "h:mma", "HH:mm", "H:mm", "HHmm 'hrs'", "h a", "ha").map { DateTimeFormatter.ofPattern(it, Locale.ENGLISH) }

/** Where an SMS says this day: "28-12-2026", "28 Dec", or "today" on the day it [came]. */
internal fun String.placeOfDay(at: ZonedDateTime, came: ZonedDateTime): IntRange? = placeOfAny(days.map(at::format)) ?: when (at.toLocalDate().toEpochDay() - came.toLocalDate().toEpochDay()) {
    0L -> placeOfAny(listOf("today", "tonight"))
    1L -> placeOfAny(listOf("tomorrow"))
    else -> null
}

/** Where an SMS says this time: "07:15", "7:15 AM", "7 PM". */
internal fun String.placeOfClock(at: ZonedDateTime): IntRange? = placeOfAny(clocks.filterIndexed { i, _ -> i < 7 || at.minute == 0 }.map(at::format))

/** Where an SMS says all of these, such as the seats F11 and F12, when they stand close together. */
internal fun String.placeOfAll(words: List<String>): IntRange? {
    val places = words.map { placeOfAny(listOf(it, it.replace(" ", "/"), it.replace(" ", "-"), it.replace(" ", ""))) ?: return null }
    val whole = (places.minOfOrNull { it.first } ?: return null)..places.maxOf { it.last }
    return whole.takeIf { it.last - it.first < words.sumOf(String::length) + 4 * words.size }
}

/** The first of [forms] that stands there as a whole word. */
private fun String.placeOfAny(forms: List<String>): IntRange? {
    for (form in forms) {
        var from = indexOf(form, ignoreCase = true)
        while (from >= 0) {
            val end = from + form.length
            if ((from == 0 || !this[from - 1].isLetterOrDigit()) && (end == length || !this[end].isLetterOrDigit())) return from until end
            from = indexOf(form, from + 1, ignoreCase = true)
        }
    }
    return null
}
