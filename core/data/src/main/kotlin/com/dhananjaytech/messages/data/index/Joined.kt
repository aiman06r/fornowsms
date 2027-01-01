package com.dhananjaytech.messages.data.index

import com.dhananjaytech.messages.data.search.SearchText
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Detail.Parcel.Stage
import com.dhananjaytech.messages.intel.Money
import java.time.Instant
import java.time.ZoneId

/**
 * Several messages about one thing: the booking has the places and the times, the chart only coach and seat. What the
 * [newer] one says wins, and what it leaves out comes from the [older] one.
 */
internal fun joined(newer: Detail, older: Detail, zone: ZoneId): Detail = when {
    newer is Detail.Trip && older is Detail.Trip -> trip(newer, older, zone)
    newer is Detail.Bill && older is Detail.Bill -> bill(newer, older, zone)
    newer is Detail.Event && older is Detail.Event -> event(newer, older, zone)
    newer is Detail.Parcel && older is Detail.Parcel -> parcel(newer, older, zone)
    else -> newer
}

/** The newer moment. But "27 December" does not replace "27 December, 7:15". The flag says that only the day is known. */
private fun moment(new: Long?, newDay: Boolean, old: Long?, oldDay: Boolean, zone: ZoneId): Pair<Long?, Boolean> = when {
    new == null -> old to oldDay
    newDay && old != null && !oldDay && day(new, zone) == day(old, zone) -> old to false
    else -> new to newDay
}

/** "6E 202" and "6E-202" are one flight. */
private fun plain(number: String) = number.filter(Char::isLetterOrDigit).uppercase()

private fun trip(new: Detail.Trip, old: Detail.Trip, zone: ZoneId): Detail.Trip {
    // Another train for the same way: the seat of one must not stand on the ticket of the other.
    if (new.number != null && old.number != null && plain(new.number!!) != plain(old.number!!)) return new
    val (departs, dayOnly) = moment(new.departsAt, new.dayOnly, old.departsAt, old.dayOnly, zone)
    return Detail.Trip(
        new.mode, new.number ?: old.number, new.name ?: old.name, new.from ?: old.from, new.to ?: old.to, departs,
        new.arrivesAt ?: old.arrivesAt.takeIf { departs == old.departsAt }, new.seats.ifEmpty { old.seats }, new.reference ?: old.reference, new.status ?: old.status, dayOnly,
    )
}

private fun bill(new: Detail.Bill, old: Detail.Bill, zone: ZoneId): Detail.Bill {
    val (due, dayOnly) = moment(new.dueAt, new.dueDayOnly, old.dueAt, old.dueDayOnly, zone)
    return Detail.Bill(new.biller ?: old.biller, new.amount ?: old.amount, new.minimumDue ?: old.minimumDue, due, new.accountEnding ?: old.accountEnding, new.spendCategory, new.paid, dayOnly)
}

private fun event(new: Detail.Event, old: Detail.Event, zone: ZoneId): Detail.Event {
    // "Confirmed at 5:30 PM" names no day, so the engine guessed one. A day that a message names wins, with that time.
    val (at, dayOnly) = when {
        new.at == null || old.at == null || new.dayGuessed == old.dayGuessed -> moment(new.at, new.dayOnly, old.at, old.dayOnly, zone)
        new.dayGuessed -> timeOnDay(new.at!!, old.at!!, zone) to false
        new.dayOnly -> timeOnDay(old.at!!, new.at!!, zone) to false
        else -> new.at to false
    }
    val guessed = if (new.at == null) old.dayGuessed else new.dayGuessed && (old.at == null || old.dayGuessed)
    // "Other" only means that this message does not say it.
    val type = new.type?.takeIf { it != Detail.Event.Type.OTHER } ?: old.type ?: new.type
    return Detail.Event(new.title ?: old.title, new.place ?: old.place, at, new.seats.ifEmpty { old.seats }, new.reference ?: old.reference, dayOnly, guessed, type)
}

private fun timeOnDay(time: Long, day: Long, zone: ZoneId): Long =
    Instant.ofEpochMilli(time).atZone(zone).with(Instant.ofEpochMilli(day).atZone(zone).toLocalDate()).toInstant().toEpochMilli()

private fun parcel(new: Detail.Parcel, old: Detail.Parcel, zone: ZoneId): Detail.Parcel {
    val (expected, dayOnly) = moment(new.expectedAt, new.dayOnly, old.expectedAt, old.dayOnly, zone)
    // "How was your delivery?" does not put a delivered parcel on the way again.
    val stage = if (old.stage.ended && !new.stage.ended) old.stage else new.stage
    return Detail.Parcel(new.item ?: old.item, new.courier ?: old.courier, new.trackingId ?: old.trackingId, stage, expected, new.deliveryCode ?: old.deliveryCode, dayOnly, new.orderId ?: old.orderId, new.amount ?: old.amount)
}

internal val Stage.ended: Boolean get() = this == Stage.DELIVERED || this == Stage.RETURNED
internal val Detail?.cancelled: Boolean get() = this is Detail.Trip && status.orEmpty().contains("cancel", ignoreCase = true)

/**
 * Whether the message that calls something [off] means this [visit]: the same number, or the same day and nothing that speaks against
 * it. [others] = the other visits that the sender has on that day. When the message fits one of them as well, none is
 * called off: one card too many is better than a visit that is gone.
 */
internal fun isCalledOff(off: Detail.Event, visit: Detail.Event, zone: ZoneId, others: () -> List<Detail.Event>): Boolean {
    // A moved visit with its number has the reminder of the old day already: see [factId]. A number that the visit does not have can be the one of another visit.
    if (off.reference != null) return off.cancelled && visit.reference != null && same(off.reference, visit.reference)
    val (one, other) = (off.at ?: return false) to (visit.at ?: return false)
    if (off.dayGuessed || day(one, zone) != day(other, zone) || !off.fits(visit)) return false
    val others = others()
    if (others.isEmpty()) return true
    // Two bookings at the same minute: nobody knows which one.
    if (!off.dayOnly && !visit.dayOnly) return others.none { !it.dayOnly && off.fits(it) }
    return sameName(off, visit) && others.none { sameName(off, it) && off.fits(it) }
}

/** Two times or two doctors are two visits. */
private fun Detail.Event.fits(other: Detail.Event): Boolean {
    if (!dayOnly && !other.dayOnly && at != other.at) return false
    val (one, two) = listOf(this, other).map { event -> event.title?.let(SearchText::normalise)?.takeIf { it.startsWith("dr ") } ?: return true }
    // "Dr Rao" is "Dr Rao Kumar", but "Dr Dev" is not "Dr Devika".
    return "$one ".startsWith("$two ") || "$two ".startsWith("$one ")
}
private fun sameName(one: Detail.Event, other: Detail.Event) = one.title != null && other.title != null && SearchText.normalise(one.title!!) == SearchText.normalise(other.title!!)

/** What this message calls off: its own visit, or the old time of a visit that is moved. */
internal val Detail.Event.calledOff: Detail.Event? get() = if (cancelled) this else movedFrom?.let { copy(at = it, dayOnly = movedFromDayOnly) }

/** What a card shows of the facts. Null = the facts do not say it. */
internal class Face(val title: String?, val at: Long?, val allDay: Boolean, val note: String?, val amount: Money? = null, val minimumDue: Money? = null)

internal fun faceOf(d: Detail?, zone: ZoneId): Face? = when (d) {
    is Detail.Bill -> Face(d.biller, d.dueAt, d.dueDayOnly || d.dueAt?.let { isMidnight(it, zone) } ?: true, d.accountEnding, d.amount, d.minimumDue)
    is Detail.Trip -> Face(listOfNotNull(d.from, d.to).joinToString(" → ").ifEmpty { d.name ?: d.number }, d.departsAt, d.departsAt == null || d.dayOnly, line(listOfNotNull(d.number) + d.seats))
    is Detail.Event -> Face(d.title ?: d.place, d.at, d.dayOnly || d.at?.let { isMidnight(it, zone) } ?: true, line(listOfNotNull(d.place.takeIf { d.title != null && it != d.title }) + d.seats))
    is Detail.Parcel -> Face(d.item, d.expectedAt, d.expectedAt == null || d.dayOnly, d.courier)
    else -> null
}

/** The id of the reminder these facts belong to, made from the facts alone. A parcel often has no number: see `ReminderBook.parcel`. */
internal fun factId(chat: String, at: Long, name: String, d: Detail?, zone: ZoneId): String? = when (d) {
    is Detail.Bill -> "bill:$chat:${d.accountEnding.orEmpty()}:" + (d.dueAt?.let { day(it, zone) } ?: ("m" + day(at, zone).take(7)))
    is Detail.Trip -> bookingId(d) ?: d.departsAt?.let { "trip:${d.mode}:${d.number ?: chat}:${day(it, zone)}" }
    is Detail.Event -> d.at?.let { "event:$chat:" + (d.reference ?: "${SearchText.normalise(d.title ?: d.place ?: name)}:${day(it, zone)}") }
    // A number or an item can come twice, so a parcel has its id from its first message: `ReminderBook.parcels`.
    else -> null
}

/** Null without a reference. The first journey of a booking has this id, the others have more behind it: `ReminderBook.journeys`. */
internal fun bookingId(d: Detail.Trip): String? = d.reference?.let { "trip:${d.mode}:${it.uppercase()}" }

/**
 * How surely two messages of one booking are about the same journey, 0 = they are not. The way back and the next flight have another
 * place at both ends. With one end the same it is the same journey on another train or day. Another number, and no places to compare:
 * two journeys, because one card too many is better than a journey that is gone.
 */
internal fun sameJourney(new: Detail.Trip, old: Detail.Trip?, zone: ZoneId): Int {
    if (old == null) return 1
    fun place(one: String?, other: String?) = one != null && other != null && SearchText.normalise(one) == SearchText.normalise(other)
    if (place(new.from, old.to) && place(new.to, old.from)) return 0
    val sameDay = new.departsAt != null && old.departsAt != null && day(new.departsAt!!, zone) == day(old.departsAt!!, zone)
    val numbers = listOfNotNull(new.number, old.number).map(::plain)
    if (numbers.size == 2 && numbers[0] == numbers[1]) return if (sameDay) 4 else 3
    if (new.from != null && new.to != null && old.from != null && old.to != null) {
        // "PNQ" and "Pune" can be one place: then the minute tells it.
        val sameTime = new.departsAt == old.departsAt && sameDay && !new.dayOnly && !old.dayOnly
        if (!place(new.from, old.from) && !place(new.to, old.to) && !sameTime) return 0
    } else if (numbers.size == 2) return 0
    return if (sameDay) 2 else 1
}

/**
 * Both name a parcel, and it is the same one: by the number of the courier, by that of the order, or by the item when no
 * number says that they are two. Two courier numbers of one order are two parcels. Before version 13 of the engine an
 * order number stood in [trackingId][Detail.Parcel.trackingId]; an old part can still have it there.
 */
internal fun Detail.Parcel.names(other: Detail.Parcel) =
    same(trackingId, other.trackingId) || same(trackingId, other.orderId) || same(orderId, other.trackingId) ||
        (trackingId == null || other.trackingId == null) && (same(orderId, other.orderId) || same(item, other.item) && (orderId == null || other.orderId == null))
private fun same(one: String?, other: String?) = one != null && one.equals(other, ignoreCase = true)
internal val Detail.Parcel.nameless: Boolean get() = trackingId == null && orderId == null && item == null

internal fun day(at: Long, zone: ZoneId): String = Instant.ofEpochMilli(at).atZone(zone).toLocalDate().toString()
private fun isMidnight(at: Long, zone: ZoneId) = Instant.ofEpochMilli(at).atZone(zone).toLocalTime().toSecondOfDay() == 0
private fun line(parts: List<String>) = parts.joinToString(", ").ifEmpty { null }
