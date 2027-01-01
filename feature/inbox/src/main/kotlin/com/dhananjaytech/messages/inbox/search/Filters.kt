package com.dhananjaytech.messages.inbox.search

import androidx.compose.runtime.Immutable
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.SearchQuery
import com.dhananjaytech.messages.model.SimFilter
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Whole rupees. Null = open at that end. */
@Immutable
internal data class AmountRange(val from: Long?, val to: Long?)

/** Both days belong to the range. */
@Immutable
internal data class DayRange(val from: LocalDate, val to: LocalDate)

/** The chips in their usual order. */
internal enum class Filter { PERSON, AMOUNT, DATE, SIM, CATEGORY, LINKS, CODES, STARRED }

@Immutable
internal data class PersonFilter(val id: ConversationId, val title: String, val groupKey: String?)

@Immutable
internal data class Filters(
    val person: PersonFilter? = null,
    val amount: AmountRange? = null,
    val days: DayRange? = null,
    val sim: SimFilter = SimFilter.All,
    val category: CategoryId? = null,
    val links: Boolean = false,
    val codes: Boolean = false,
    val starred: Boolean = false,
) {
    val any get() = this != Filters()

    fun has(filter: Filter) = when (filter) {
        Filter.PERSON -> person != null
        Filter.AMOUNT -> amount != null
        Filter.DATE -> days != null
        Filter.SIM -> sim != SimFilter.All
        Filter.CATEGORY -> category != null
        Filter.LINKS -> links
        Filter.CODES -> codes
        Filter.STARRED -> starred
    }

    /** [given] = the SIM that came along from Home. The user did not ask for it here. */
    fun query(text: String, zone: ZoneId, inChat: ConversationId?, given: SimFilter = SimFilter.All): SearchQuery {
        val query = SearchQuery(
            text = text.trim(), category = category, sim = sim, conversationId = inChat ?: person?.takeIf { it.groupKey == null }?.id,
            groupKey = person?.groupKey.takeIf { inChat == null },
            from = days?.from?.atStartOfDay(zone)?.toInstant()?.toEpochMilli(), until = days?.to?.plusDays(1)?.atStartOfDay(zone)?.toInstant()?.toEpochMilli(),
            minAmount = amount?.from?.let { Money(it * 100) }, maxAmount = amount?.to?.let { Money(it * 100) }, hasCode = codes, hasLink = links, starredOnly = starred,
        )
        // A person or a SIM alone is a question too: "everything from here".
        return if (query.isEmpty && (person != null || sim != SimFilter.All && sim != given)) query.copy(from = 0) else query
    }
}

internal val amountChoices = listOf(AmountRange(null, 100), AmountRange(100, 500), AmountRange(500, 2_000), AmountRange(2_000, 10_000), AmountRange(10_000, null))

/** Last 7 days, last 30 days, then this month and the eleven before it. */
internal fun dayChoices(today: LocalDate): Pair<List<DayRange>, List<YearMonth>> {
    val month = YearMonth.from(today)
    return listOf(DayRange(today, today), DayRange(today.minusDays(6), today), DayRange(today.minusDays(29), today)) to (0L..11L).map { month.minusMonths(it) }
}

internal fun YearMonth.range() = DayRange(atDay(1), atEndOfMonth())

/** A piece of a long message around the first match, on one line. The ranges move with it. */
internal fun excerpt(body: String, matches: List<IntRange>, before: Int = 26, length: Int = 220): Pair<String, List<IntRange>> {
    val first = matches.minOfOrNull { it.first }?.coerceIn(0, body.length) ?: 0
    var start = 0
    if (first > before + 10) {
        // Begin at a word.
        start = first - before
        while (start < first && !body[start - 1].isWhitespace()) start++
    }
    val end = minOf(body.length, start + length)
    val place = IntArray(body.length + 1)
    val text = StringBuilder(if (start > 0) "… " else "")
    for (i in start until end) {
        place[i] = text.length
        val c = body[i]
        if (!c.isWhitespace()) text.append(c) else if (text.isNotEmpty() && text.last() != ' ') text.append(' ')
    }
    place[end] = text.length
    val moved = matches.mapNotNull { m ->
        val a = m.first.coerceAtLeast(start)
        val b = (m.last + 1).coerceAtMost(end)
        if (a >= b) null else (place[a] until place[b]).takeIf { !it.isEmpty() }
    }
    return text.toString().trimEnd() to moved
}
