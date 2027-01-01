package com.dhananjaytech.messages.intel

import com.dhananjaytech.messages.intel.Detail.Parcel.Stage
import com.dhananjaytech.messages.intel.Detail.Trip.Mode

/** Details for wording that no reader knows: only what the words say, never a guess. */
internal object Loose {
    private val trainNumber = Rx("""(?<![\d.,₹x*])[012]\d{4}(?![\d.,]\d|\d)""")
    private val longNumber = Rx("""(?<![\d₹])\d{8,14}(?!\d)""")

    fun trip(m: Message): Detail.Trip? {
        if (!m.has(Tag.MEAN_VEHICLE, Tag.MEAN_STATION) && !trainNumber.containsMatchIn(m.f)) return null
        val rail = trainNumber.find(m.f)?.value
        val mode = m.hits.all(Tag.MEAN_VEHICLE).firstNotNullOfOrNull { h -> ClueReader.mode(m.low.substring(h.start, h.end)) } ?: Mode.TRAIN
        val status = if (m.has(Tag.TRIP_CANCELLED)) "Cancelled" else if (m.has(Tag.TRIP_DELAYED)) "Delayed" else null
        val number = rail.takeIf { mode == Mode.TRAIN }
        return Detail.Trip(mode, number, number?.let { m.data.trains[it] }, null, null, m.time.moment(m.time.dates.firstOrNull(), m.time.times.firstOrNull()), null, emptyList(), null, status, dayOnly = m.time.dates.isNotEmpty() && m.time.times.isEmpty())
    }

    fun visit(m: Message): Detail.Event {
        val day = m.time.dates.firstOrNull { !it.relative } ?: m.time.dates.firstOrNull()
        val clock = day?.let { m.time.timeFor(it) } ?: m.time.times.firstOrNull()
        val at = if (day == null && clock == null) null else if (clock == null) m.time.dayOf(day!!.date) else m.time.moment(day, clock)
        val seats = m.hits.all(Tag.SEAT_WORD).firstNotNullOfOrNull { h -> Seats.after(m, h.end).ifEmpty { null } } ?: emptyList()
        return Detail.Event(null, m.sender.brand?.name, at, seats, Readers.events.bookingReference(m), dayOnly = clock == null, dayGuessed = day == null && clock != null, type = EventType.of(m, seats.isNotEmpty()))
    }

    fun parcel(m: Message): Detail.Parcel {
        val stage = when {
            m.has(Tag.MEAN_FETCH) || m.has(Tag.ORDER_RETURNED) && !m.has(Tag.MEAN_DOOR) -> Stage.RETURNED
            m.has(Tag.MEAN_DOOR) || m.has(Tag.ORDER_DELAYED) -> Stage.DELAYED
            m.has(Tag.ORDER_DELIVERED) -> Stage.DELIVERED
            m.has(Tag.ORDER_OUT) || m.time.dates.any { it.relative && it.date == m.time.received.toLocalDate() } -> Stage.OUT_FOR_DELIVERY
            m.has(Tag.ORDER_PLACED) -> Stage.ORDERED
            else -> Stage.SHIPPED
        }
        val today = m.time.received.toLocalDate()
        val by = if (stage == Stage.DELIVERED || stage == Stage.RETURNED) null else m.time.dates.firstOrNull { !it.date.isBefore(today) }
        val found = longNumber.find(m.f)?.takeIf { it.value.length != 10 }
        val number = found?.value
        val courier = found != null && Near.isCourierNumber(m, found.range.first) ?: (m.sender.sectorIs("courier") || m.has(Tag.ORDER_TRACK))
        return Detail.Parcel(null, m.sender.brand?.name, number.takeIf { courier }, stage, by?.let { m.time.endOf(it.date) }, null, dayOnly = by != null, orderId = number.takeIf { !courier })
    }
}
