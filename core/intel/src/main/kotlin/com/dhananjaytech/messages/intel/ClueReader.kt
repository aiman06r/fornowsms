package com.dhananjaytech.messages.intel

import com.dhananjaytech.messages.intel.Detail.Parcel.Stage
import com.dhananjaytech.messages.intel.Detail.Trip.Mode

/**
 * The second look, for short or unusual wording that the main readers do not know. It needs two different clues that
 * fit together, such as "a device sign-in" and "keep it secret" around a code. One clue alone stays below 0.6, so the
 * model votes and the app says "Not sure".
 */
internal class ClueReader(private val otpReader: OtpReader) {
    class Found(val kind: MessageKind, val confidence: Float, val detail: Detail?, val code: WhyCode, val evidence: String?)

    private val code = Rx("""(?<![\p{L}\d.,/:₹$€£+*-])(\d{4,8}|\d{3} \d{3})(?![\p{L}\d%]|[.,/:-]\d| \d{3})""")
    private val letterCode = Rx("""(?<![A-Za-z0-9])(?=[A-Z0-9]{0,7}\d)(?=[A-Z0-9]{0,7}[A-Z])[A-Z0-9]{5,8}(?![A-Za-z0-9])""")
    private val seat = Rx("""(?:seats?|berth) ([A-Z]{0,2}\d{1,3}[A-Z]?)""")

    /** A number to tell the rider, when no word such as "code" stands near it. */
    fun handover(m: Message): Found? = if (m.has(Tag.CLUE_HANDOVER)) oneTimeCode(m) else null

    fun read(m: Message): Found? = oneTimeCode(m) ?: trip(m) ?: visit(m) ?: parcel(m) ?: notice(m)

    private fun freeCodes(m: Message): List<MatchResult> = (code.findAllInText(m.f) + letterCode.findAllInText(m.f)).filter { c ->
        val (a, b) = c.range.first to c.range.last + 1
        !otpReader.isTaken(m, a, b) && !CodePlace.isOther(m, a, b) && !otpReader.orderLead.containsMatchIn(m.f, m.before(a, 24)) && !REPORT.containsMatchIn(m.f, m.before(a, 24)) &&
            (!otpReader.badLead.containsMatchIn(m.f, m.before(a, 24)) || m.hits.all(Tag.CLUE_SIGNIN).any { it.end in a - 2..a })
    }.toList()

    private fun oneTimeCode(m: Message): Found? {
        if (!m.has(Tag.CLUE_HANDOVER, Tag.CLUE_SIGNIN, Tag.CLUE_SECRET, Tag.OTP_WARN)) return null
        val all = freeCodes(m)
        val found = all.firstOrNull() ?: return null
        val plain = found.value.filter { it != ' ' }
        val seen = found.value
        if (m.has(Tag.CLUE_HANDOVER)) {
            return Found(MessageKind.ORDER, if (m.has(Tag.CLUE_TELL, Tag.CLUE_GOODS)) 0.8f else 0.65f, Detail.Parcel(null, null, null, Stage.OUT_FOR_DELIVERY, null, plain), WhyCode.DELIVERY_CODE, seen)
        }
        val signIn = m.has(Tag.CLUE_SIGNIN)
        val secret = m.has(Tag.CLUE_SECRET, Tag.OTP_WARN)
        val limited = m.has(Tag.OTP_VALID, Tag.UNIT_MINUTE, Tag.UNIT_SECOND)
        val sure = listOf(signIn, secret, limited).count { it }
        val detail = Detail.Otp(plain, if (signIn && m.has(Tag.PURPOSE_LOGIN)) "Login" else null, m.amounts.firstOrNull()?.money, null).takeIf { all.distinctBy { it.value }.size == 1 }
        return Found(MessageKind.OTP, when (sure) { 3 -> 0.9f; 2 -> 0.82f; else -> 0.56f }, detail, WhyCode.OTP_CODE, seen)
    }

    private fun trip(m: Message): Found? {
        val vehicle = m.hits.first(Tag.CLUE_VEHICLE) ?: return null
        val spot = m.hits.all(Tag.CLUE_PLATFORM).firstOrNull { it.start >= vehicle.end || it.end <= vehicle.start }
        val moved = m.has(Tag.TRIP_DELAYED, Tag.TRIP_CANCELLED, Tag.TRIP_PNR)
        if (spot == null && !moved || m.amounts.isNotEmpty() && !moved) return null
        val word = m.low.substring(vehicle.start, vehicle.end)
        val mode = mode(word) ?: Mode.TRAIN
        val status = if (m.has(Tag.TRIP_CANCELLED)) "Cancelled" else if (m.has(Tag.TRIP_DELAYED)) "Delayed" else null
        val seats = seat.findAllInText(m.f).map { it.groupValues[1] }.toList()
        return Found(MessageKind.TRAVEL, if (spot != null && moved) 0.82f else 0.72f, Detail.Trip(mode, null, null, null, null, null, null, seats, null, status), WhyCode.TICKET, evidence(m, spot ?: vehicle))
    }

    private fun visit(m: Message): Found? {
        val care = m.hits.first(Tag.CLUE_CARE) ?: return null
        if (m.has(Tag.CLUE_PUBLISH) || m.hits.all(Tag.SERVICE_SCHOOL).any { it.start >= care.end || it.end <= care.start } || m.amounts.isNotEmpty()) return null
        val day = m.time.dates.firstOrNull()
        val clock = day?.let { m.time.timeFor(it) } ?: m.time.times.firstOrNull()
        val sure = (if (day != null) 1 else 0) + (if (clock != null || m.has(Tag.DAYPART)) 1 else 0) + (if (m.has(Tag.EVENT_BOOKED)) 1 else 0)
        if (sure == 0) return null
        val at = if (day == null && clock == null) null else if (clock == null) m.time.dayOf(day!!.date) else m.time.moment(day, clock)
        val seats = seat.findAllInText(m.f).map { it.groupValues[1] }.toList()
        val detail = Detail.Event(null, null, at, seats, null, dayOnly = clock == null, dayGuessed = day == null && clock != null, type = EventType.of(m, seats.isNotEmpty()))
        return Found(MessageKind.APPOINTMENT, if (sure >= 2) 0.75f else 0.62f, detail, WhyCode.APPOINTMENT, evidence(m, care))
    }

    private fun parcel(m: Message): Found? {
        val goods = m.hits.first(Tag.CLUE_GOODS) ?: return null
        val move = m.hits.all(Tag.CLUE_GOODSMOVE).any { it.start >= goods.end || it.end <= goods.start }
        val several = m.count(Tag.CLUE_GOODS) > 1
        if (!move && !several) return null
        return Found(MessageKind.ORDER, if (move && several) 0.72f else 0.62f, Detail.Parcel(null, null, null, if (m.has(Tag.ORDER_OUT)) Stage.OUT_FOR_DELIVERY else if (m.has(Tag.ORDER_PLACED)) Stage.ORDERED else Stage.SHIPPED, null, null), WhyCode.PARCEL, evidence(m, goods))
    }

    private fun notice(m: Message): Found? {
        val word = m.hits.first(Tag.CLUE_PUBLISH) ?: return null
        val school = m.has(Tag.SERVICE_SCHOOL)
        return Found(MessageKind.SERVICE, if (school) 0.8f else 0.64f, null, if (school) WhyCode.SCHOOL else WhyCode.SERVICE_WORDS, evidence(m, word))
    }

    private fun evidence(m: Message, h: Hit) = m.text.substring(h.start, h.end)

    companion object {
        fun mode(word: String): Mode? = MODES.firstOrNull { (words, _) -> words.any(word::contains) }?.second

        /** "Report such calls on 1930". */
        private val REPORT = Rx("""(?:report|complain|complaint|reply|message|write|text)[a-z ]{0,12}(?:on|at|to)? ?$""")
        private val MODES = listOf(
            listOf("ferry", "boat", "cruise") to Mode.SHIP, listOf("your ride", "cab", "taxi") to Mode.CAB, listOf("metro", "tram") to Mode.METRO,
            listOf("flight", "aircraft", "vuelo", "विमान", "उडान", "फ्लाइट", "વિમાન", "ફ્લાઇટ", "விமான", "విమాన", "বিমান", "ফ্লাইট", "ವಿಮಾನ", "വിമാന", "ਜਹਾਜ", "ਫਲਾਈਟ") to Mode.FLIGHT,
            listOf("bus", "shuttle", "बस", "બસ", "பேருந்து", "బస్సు", "বাস", "ಬಸ್", "ബസ്", "ਬੱਸ") to Mode.BUS,
        )
    }
}
