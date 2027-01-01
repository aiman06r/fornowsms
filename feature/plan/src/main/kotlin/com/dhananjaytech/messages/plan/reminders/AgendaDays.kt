package com.dhananjaytech.messages.plan.reminders

import androidx.compose.runtime.Immutable
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.Repeat
import com.dhananjaytech.messages.model.settings.PlanOptions
import com.dhananjaytech.messages.plan.text.totals
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** One day of the agenda. */
@Immutable
data class AgendaDay(val date: LocalDate, val items: List<Reminder>)

/**
 * Groups open reminders by day, soonest first. Whatever is late stands first under [today], because it still has to be
 * done. Reminders without a date come back as the second value.
 */
fun agenda(open: List<Reminder>, today: LocalDate, zone: ZoneId): Pair<List<AgendaDay>, List<Reminder>> {
    val (dated, undated) = open.partition { it.at != null }
    val days = dated.sortedWith(soonest)
        .groupBy { maxOf(it.day(zone)!!, today) }
        .toSortedMap().map { (date, items) -> AgendaDay(date, items) }
    return days to undated
}

/** One line of the agenda: a card, or a day that the user asked for with nothing on it. */
@Immutable
class AgendaRow(
    /** Null = a reminder without a date. */
    val day: AgendaDay?,
    val reminder: Reminder?,
    /** The first line of its day. */
    val first: Boolean,
    /** Where the last line of its day is among [Agenda.rows]. */
    val last: Int,
) {
    val key: String get() = reminder?.id?.value ?: "day-${day?.date?.toEpochDay()}"
}

/** The whole agenda, laid out once away from the main thread: the page only picks the rows it draws. */
@Immutable
class Agenda(val today: LocalDate, val days: List<AgendaDay>, val undated: List<Reminder>) {
    private val starts = HashMap<LocalDate, Int>()

    /** Every card has a row of its own, so the list builds only what is on the screen, also when hundreds are late today. */
    val rows: List<AgendaRow> = buildList {
        days.forEach { day ->
            starts[day.date] = size
            val last = size + (day.items.size - 1).coerceAtLeast(0)
            if (day.items.isEmpty()) add(AgendaRow(day, null, true, last))
            day.items.forEachIndexed { i, reminder -> add(AgendaRow(day, reminder, i == 0, last)) }
        }
        undated.forEachIndexed { i, reminder -> add(AgendaRow(null, reminder, i == 0, size)) }
    }

    val isEmpty: Boolean get() = rows.isEmpty()

    /** Where [date] begins in [rows], or -1. */
    fun start(date: LocalDate): Int = starts[date] ?: -1

    fun find(id: ReminderId): Reminder? = rows.firstOrNull { it.reminder?.id == id }?.reminder

    /** Finished cards keep their place until their farewell is over. */
    fun keeping(parting: Collection<Reminder>, zone: ZoneId): Agenda {
        if (parting.isEmpty()) return this
        val ids = parting.mapTo(HashSet()) { it.id }
        fun List<Reminder>.others() = if (any { it.id in ids }) filter { it.id !in ids } else this
        val (dated, loose) = parting.partition { it.at != null }
        val back = dated.groupBy { maxOf(it.day(zone)!!, today) }
        val all = days.associateTo(HashMap()) { it.date to it.items.others() }
        back.forEach { (date, items) -> all[date] = (all[date].orEmpty() + items).sortedWith(soonest) }
        return Agenda(today, all.filterValues { it.isNotEmpty() }.toSortedMap().map { (date, items) -> AgendaDay(date, items) }, undated.others() + loose)
    }

    /** The day the user asked for stands in the list, even with nothing on it. */
    fun showing(date: LocalDate?): Agenda =
        if (date == null || date in starts) this else Agenda(today, (days + AgendaDay(date, emptyList())).sortedBy { it.date }, undated)
}

private val soonest = compareBy<Reminder> { it.at }.thenBy { it.id.value }

fun Reminder.day(zone: ZoneId): LocalDate? = at?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }

/** Trips and parcels can be switched off in Developer Options. */
fun List<Reminder>.shown(options: PlanOptions): List<Reminder> = filter {
    when (it.kind) {
        ReminderKind.TRAIN, ReminderKind.FLIGHT, ReminderKind.BUS -> options.showTrips
        ReminderKind.PARCEL -> options.showParcels
        else -> true
    }
}

/**
 * What still has to be paid. The next round of a repeating bill, made when the last one was paid, counts from a week
 * before it is due; a message with the new bill makes it count at once. So the sum drops when the user pays.
 */
fun billsToPay(open: List<Reminder>, done: List<Reminder>, now: Long): List<Reminder> {
    fun Reminder.round() = Triple(kind, title, repeat)
    val rounds = done.filter { it.repeat != Repeat.NONE }.mapTo(HashSet()) { it.round() }
    return open.filter { bill ->
        val at = bill.at
        val nextRound = bill.sourceMessageId == null && bill.repeat != Repeat.NONE && bill.round() in rounds
        bill.amount != null && (!nextRound || at == null || at - now <= 7 * 86_400_000L)
    }
}

/** One sum per currency. */
fun List<Reminder>.sums(): List<Money> = mapNotNull { it.amount }.totals()

/** A trip that has left and not yet arrived. */
fun Reminder.underWay(now: Long): Boolean {
    val trip = detail as? Detail.Trip ?: return false
    val from = trip.departsAt ?: return false
    val to = trip.arrivesAt ?: return false
    return now in from until to
}

/** When the screen has something new to say: the next minute of a running trip, a departure, or midnight. */
fun nextChange(open: List<Reminder>, now: Long, zone: ZoneId): Long {
    val midnight = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    if (open.any { it.underWay(now) }) return minOf(midnight, now - now % 60_000 + 60_000)
    val departure = open.mapNotNull { (it.detail as? Detail.Trip)?.departsAt }.filter { it > now }.minOrNull()
    return minOf(midnight, departure ?: midnight)
}

/**
 * Where every slot of the date strip stands, in pixels from the strip's start. Days are equally wide; the first day of
 * each later month has its month's name before it. Known by arithmetic, so a throw can aim at days not yet drawn.
 */
@Immutable
class StripMap(val first: LocalDate, val days: Int, val day: Float, val gap: Float, val month: Float) {
    val pitch: Float get() = day + gap
    val last: LocalDate get() = first.plusDays(days - 1L)

    fun date(index: Int): LocalDate = first.plusDays(index.toLong())
    fun index(date: LocalDate): Int = (date.toEpochDay() - first.toEpochDay()).toInt().coerceIn(0, days - 1)
    fun startsMonth(index: Int): Boolean = index > 0 && date(index).dayOfMonth == 1

    /** Months that begin after the first slot and up to [index]. */
    private fun months(index: Int): Int {
        val from = YearMonth.from(first)
        val to = YearMonth.from(date(index))
        return (to.year - from.year) * 12 + to.monthValue - from.monthValue
    }

    /** Left edge of the whole slot, with the month name when it has one. */
    fun slot(index: Int): Float = index * pitch + (months(index) - if (startsMonth(index)) 1 else 0) * month

    /** Left edge of the day itself. */
    fun dayStart(index: Int): Float = index * pitch + months(index) * month

    /** The slot whose start is nearest to [position]. */
    fun nearest(position: Float): Int {
        var guess = (position / pitch).toInt().coerceIn(0, days - 1)
        while (guess > 0 && slot(guess) > position) guess--
        while (guess < days - 1 && slot(guess + 1) <= position) guess++
        if (guess < days - 1 && slot(guess + 1) - position < position - slot(guess)) guess++
        return guess
    }

    /** Where a throw with [velocity] px/s from [position] comes to rest: 0.18 s further, at most seven days, on a slot. */
    fun landing(position: Float, velocity: Float): Float =
        slot(nearest(position + (velocity * 0.18f).coerceIn(-7 * pitch, 7 * pitch)))
}
