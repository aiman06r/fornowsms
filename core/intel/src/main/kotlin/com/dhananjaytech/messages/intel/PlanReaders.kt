package com.dhananjaytech.messages.intel

import com.dhananjaytech.messages.intel.Detail.Parcel.Stage

/** Seat numbers after a seat word in any script: "सीट: H7, H8", "இருக்கை 18". */
internal object Seats {
    private val list = Rx("""^(?:[^\d\n.,!\u0964A-Za-z]{0,14}|[^\d\n.,!\u0964A-Za-z]{0,8}[.] ?)((?:[A-Za-z]{0,6}-?\d{1,3}[A-Za-z]?)(?:(?:, ?| ?& ?| and | )(?:[A-Za-z]{0,6}-?\d{1,3}[A-Za-z]?)(?![\d:%]|\.\d|[ ]?(?:am|pm|AM|PM)))*)(?![\d:])""")
    private val token = Rx("""[A-Za-z]{0,6}-?\d{1,3}[A-Za-z]?""")

    fun after(m: Message, at: Int): List<String> =
        list.find(m.f, m.text.substring(at, minOf(m.text.length, at + 90)))?.let { s -> token.findAll(s.groupValues[1]).map { it.value.uppercase() }.distinct().take(12).toList() } ?: emptyList()
}

internal class EventReader {
    class Found(val detail: Detail.Event, val confidence: Float)

    private val hinglishTitle = Rx(""" (?:ki|ke|ka|chi|che) tickets?.*""", ignoreCase = true)
    private val peopleBefore = Rx("""(\d{1,2})[^\d,.]{0,24}$""")
    private val peopleAfter = Rx("""(?:for|of|party of) (\d{1,2})(?! ?(?:dec|jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|am|pm|:))""")
    /** The whole word before the short form, and nothing of the same word after it: "डॉक्टरांची" holds no name. */
    private val doctor = Rx(Folded.of("""(?<![\p{L}\p{M}])(?:(?:Dr|DR|dr|Doctor)\.? ?|(?:डॉक्टर|डाक्टर|डॉ|डा|ડૉક્ટર|ડોક્ટર|ડૉ|ডাক্তার|ডক্টর|ডাঃ|ডাঃ|ডঃ|ডা|ಡಾಕ್ಟರ್|ಡಾ|ഡോക്ടർ|ഡോ|ਡਾਕਟਰ|ਡਾ|டாக்டர்|డాక్టర్|డా)(?![\p{L}\p{M}])[.:]? ?)([A-Zऀ-ൿ][A-Za-zऀ-ൿ]+(?: [A-Z][A-Za-z]+)?)""").text)
    /** Words after "doctor" that are no name. */
    private val notDoctor = Rx("""^(?:your|from|to|appointment|appt|visit|consult[a-z]*|available|on call|की|के|का|से|को|ने|ची|चे|चा|शी|यांची|ની|ના|નો|ને|સાથે|এর|র|সঙ্গে|সাথে|ಅವರ|ಭೇಟಿ|ਦੀ|ਦੇ|ਦਾ|ਨਾਲ|ਨੂੰ|உடன்|சந்திப்பு)$|^(?:अप|भेट|मुला|એપ|મુલા|অ্যা|সাক্ষা|ಅಪಾ|അപ്പ|അപ്പോ|ਅਪਾ|ਮੁਲਾ|அப்|அப்பா|అపా)""", fold = true)
    private val bookingId = Rx("""(?:booking id|booking no|booking ref|booking reference|bkg id|ticket no|ticket id|reservation id|appointment id|token no|service request|sr no|request id|request no|ref no|order id|id)[ .:#-]{0,3}(?:is )?((?=[a-z]{0,8}\d)[a-z0-9-]{4,20})""")
    fun bookingReference(m: Message) = bookingId.find(m.f)?.groups?.get(1)?.let { m.text.substring(it.range.first, it.range.last + 1).uppercase() }
    private val film = Rx("""(?:[Cc]onfirmed(?: for)?|[Tt]ickets? (?:for|to)|[Mm]ovie|[Ff]ilm|[Ww]atch|[Ee]njoy|[Ss]how|[Bb]ooked(?: for)?|for)[ :-]{1,3}"?([A-Z0-9][^,\n|;"]{1,40}?)"?(?=,| on | at |\n|\||;|"|\.(?: |$)| \d{1,2} (?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)| (?:Mon|Tue|Wed|Thu|Fri|Sat|Sun)(?:day|sday|nesday|rsday|urday)?\b)""")
    private val quoted = Rx(""""([^"\n]{2,40})"""")
    private val screen = Rx("""\b(?:screen|audi|hall)\s?-?\s?\d{1,2}\b""")
    private val place = Rx("""(?:\bat|\bvenue:?|\bplace:?|@)\s([A-Z][^,\n;|]{2,40}?)(?=,|\.(?: |$)|\n|;|\||$| on | for | from | at | is | has | with | by | has been |\s\d{1,2}[:/ ])""")
    private val tableFor = Rx("""table (?:for|of) (\d{1,2})""")

    fun read(m: Message): Found? {
        val filmHits = m.count(Tag.EVENT_FILM)
        val seats = m.hits.all(Tag.SEAT_WORD).firstNotNullOfOrNull { h -> Seats.after(m, h.end).ifEmpty { null } } ?: emptyList()
        // "Nova Cinema: seats D1 D2, show today 7:15 PM".
        val isFilm = filmHits > 0 && seats.isNotEmpty() || m.sender.sectorIs("film") || filmHits >= 2 || (filmHits == 1 && m.has(Tag.EVENT_BOOKED) && m.has(Tag.SEAT_WORD))
        val doctorName = doctor.findInText(m.f)?.groupValues?.get(1)?.takeIf { !notDoctor.containsMatchIn(it.lowercase()) }
        val appointment = m.hits.all(Tag.EVENT_DOCTOR).any { h -> APPOINTMENT.any { m.low.startsWith(it, h.start) } }
        val isDoctor = appointment || m.has(Tag.EVENT_DOCTOR) && (doctorName != null || m.sender.sectorIs("health"))
        val isTable = tableFor.containsMatchIn(m.f) || m.has(Tag.EVENT_TABLE) && (m.sender.sectorIs("food") || m.low.contains("reservation") || m.low.contains("table") || m.has(Tag.EVENT_BOOKED))
        val isService = m.has(Tag.EVENT_SERVICE)
        val isShow = m.has(Tag.EVENT_CONCERT) && m.has(Tag.EVENT_BOOKED, Tag.SEAT_WORD, Tag.REF_WORD)
        if (!isFilm && !isDoctor && !isTable && !isService && !isShow) return null
        val dates = m.time.dates
        val times = m.time.times
        if (dates.isEmpty() && times.isEmpty()) return null
        val day = dates.firstOrNull { !it.relative } ?: dates.firstOrNull()
        val time = day?.let { m.time.timeFor(it) } ?: times.firstOrNull()
        val at = if (time == null) day?.let { m.time.dayOf(it.date) } else m.time.moment(day, time)
        val reference = bookingReference(m) ?: Near.reference(m, Tag.REF_WORD)?.let { Near.text(m, it) }
        val local = m.low.any(::isIndic)
        val body = Near.beforeDate(m)
        val parts = body?.split(',', '!', '|')?.map(String::trim)?.filter { it.length > 1 } ?: emptyList()
        val where = place.findInText(m.f)?.groupValues?.get(1)?.let { Names.clean(it) }?.takeIf { w -> dates.none { d -> !d.relative && m.text.substring(d.start, d.end).startsWith(w) } }
        val screenName = screen.find(m.f)?.let { m.text.substring(it.range.first, it.range.last + 1) }
        val table = if (isTable) tableTitle(m) else null
        val title = when {
            isDoctor && doctorName != null -> "Dr $doctorName"
            isFilm && parts.size > 1 && (local || m.sender.sectorIs("film")) && film.findInText(m.f) == null -> hinglishTitle.replace(parts[0], "")
            isFilm -> (quoted.findInText(m.f)?.groupValues?.get(1) ?: film.findAllInText(m.f).map { it.groupValues[1].trim() }.firstOrNull { it.first().isUpperCase() && !it.lowercase().startsWith("your") && it.lowercase() !in listOf("your", "booking") })?.let { Names.title(it) }
            isTable -> table?.first ?: "Table booking"
            isDoctor -> if (m.low.contains("vaccin")) "Vaccination" else if (m.low.contains("sample") || m.low.contains("lab test") || m.low.contains("blood test")) "Lab test" else "Appointment"
            isService -> if (local) body?.trimEnd(' ', ',', '-')?.takeIf { it.length in 4..48 } ?: serviceTitle(m) else serviceTitle(m)
            else -> quoted.findInText(m.f)?.groupValues?.get(1) ?: body?.removeSuffix(" on")?.trim()?.takeIf { it.length in 4..60 }
        }
        val spot = when {
            isFilm -> listOfNotNull(where?.takeIf { it != title && !it.lowercase().startsWith("screen") }, screenName).joinToString(", ").ifEmpty { null } ?: parts.drop(1).joinToString(" ").ifEmpty { null }
            isTable -> where ?: table?.second
            isDoctor -> where ?: m.sender.brand?.name ?: Near.label(m)?.let { Names.clean(Near.text(m, it)) }
            else -> where?.takeIf { it != title }
        }
        var score = 0
        if (isFilm || isDoctor || isTable || isShow) score += 2 else score += 1
        if (m.has(Tag.EVENT_BOOKED)) score += 1
        if (day != null) score += 1
        if (time != null) score += 1
        if (seats.isNotEmpty()) score += 1
        if (title != null) score += 1
        if (reference != null) score += 1
        if (m.sender.sectorIs("film", "health", "service", "auto")) score += 1
        if (m.input.sender.isNotEmpty() && m.count(Tag.OFFER_STRONG) > 0 && reference == null) score -= 2
        if (score < 4) return null
        return Found(Detail.Event(title, spot, at, seats, reference, dayOnly = time == null, dayGuessed = day == null && time != null, type = EventType.of(m, isFilm)), if (score >= 6) 0.95f else if (score == 5) 0.88f else 0.72f)
    }

    /** "Table for 4" with the restaurant, or the same words in the language of the message. */
    private fun tableTitle(m: Message): Pair<String, String?>? {
        if (m.low.none(::isIndic)) return peopleAfter.find(m.f)?.let { "Table for ${it.groupValues[1]}" to null }
        val hit = m.hits.first(Tag.EVENT_TABLE) ?: return null
        val people = peopleBefore.find(m.f, m.low.substring(0, hit.start))?.groups?.get(1)?.range ?: return null
        var end = hit.end
        while (end < m.text.length && isIndic(m.text[end])) end++
        val from = Near.label(m)?.last?.plus(2) ?: 0
        val place = if (people.first > from) m.text.substring(from, people.first).trim(' ', ',', '-').takeIf { it.length in 2..48 } else null
        return m.text.substring(people.first, end) to place
    }

    private fun serviceTitle(m: Message): String {
        for ((word, title) in SERVICE_TITLES) if (m.low.contains(word)) return title
        return "Service visit"
    }

    private companion object {
        val APPOINTMENT = listOf("appointment", "appt", "consult", "check", "vaccin", "sample", "lab", "blood", "अप", "भेट", "એપ", "சந்", "அப்", "అపా", "অ্যাপ", "ಅಪಾ", "അപ്പ", "ਅਪਾ", "ਮੁਲਾ", "cita", "dent", "follow", "termin", "rdv", "rendez", "randevu", "janji", "eye", "रक्त", "खून", "नमुना", "તપાસ", "રક્ત", "લોહી", "இரத்த", "ரத்த", "రక్త", "রক্ত", "নমুনা", "ರಕ್ತ", "രക്ത", "ਖੂਨ")
        val SERVICE_TITLES = listOf("ac service" to "AC service", "ro service" to "RO service", "test drive" to "Test drive", "pest control" to "Pest control", "installation" to "Installation", "salon" to "Salon visit", "cleaning" to "Cleaning", "inspection" to "Inspection", "servicing" to "Vehicle service", "site visit" to "Site visit", "service booking" to "Vehicle service", "driving test" to "Driving test", "vehicle service" to "Vehicle service", "car service" to "Car service", "bike service" to "Bike service")
    }
}

internal class ParcelReader {
    class Found(val detail: Detail.Parcel, val confidence: Float) { val number get() = detail.trackingId ?: detail.orderId }

    private val tracking = Rx("""(?:awb|tracking|track(?:ing)? (?:id|no)|consignment|shipment|docket|article)(?: no| number| id)?[ .:#-]{0,3}(?:is )?((?=[a-z]{0,8}\d)[a-z0-9]{6,24})(?![a-z0-9])""")
    private val orderId = Rx("""(?:order|ord)(?: no| id| number)?[ .:#-]{0,3}((?=[a-z-]{0,8}\d)[a-z0-9-]{4,24})""")
    private val itemWith = Rx("""(?:order|package|parcel|shipment|item)(?: with| of| containing| for|:)\s(?:your )?([A-Z][^,.\n;:]{2,40}?)(?= (?:has|is|will|from|was|arrives|arriving|worth|by|on|via|with|out|and)\b|[,.;:\n]|$)""")
    private val itemBefore = Rx("""(?:Your|your|:) ([A-Z][A-Za-z0-9' -]{2,34}?) (?:has been|is|was|will be) (?:shipped|dispatched|out for|delivered|arriving|on its way|returned)""")
    private val quoted = Rx(""""([^"\n]{2,40})"""")
    private val postal = Rx("""(?<![A-Z0-9])[A-Z]{2}\d{7,9}[A-Z]{2}(?![A-Z0-9])""")
    private val bracket = Rx("""^[^(\n.,]{0,3}\(([^()\n]{2,60})\)""")
    private val itemLead = Rx("""^(?:.*[:.!] ?)?(?:.*\b(?:return for|exchange for|refund for|ordering|order for|your)\b )?""", ignoreCase = true)
    private val minutesAway = Rx("""(?:in|within) (\d{1,2}) ?min""")

    fun read(m: Message, code: OtpFound?): Found? {
        val stage = stage(m) ?: (if (code != null) Stage.OUT_FOR_DELIVERY else null) ?: return null
        var score = 0
        if (m.has(Tag.ORDER_WORD)) score += 2
        if (m.sender.sectorIs("shop", "courier", "food", "grocery", "health", "tech")) score += 2
        if (m.has(Tag.ORDER_OUT, Tag.ORDER_TRACK)) score += 1
        val trackingId = tracking.find(m.f)?.groups?.get(1)?.let { m.text.substring(it.range.first, it.range.last + 1).uppercase() }
        val orderAt = Near.reference(m, Tag.ORDER_WORD)
        val number = orderAt?.let { Near.text(m, it) }
        val ofCourier = orderAt != null && Near.isCourierNumber(m, orderAt.first) == true
        val code2 = trackingId ?: postal.findInText(m.f)?.value
        if (code2 != null) score += 1
        if (postal.isInText(m.f)) score += 1
        if (orderAt != null || orderId.containsMatchIn(m.f)) score += 1
        if (code != null) score += 2
        if (stage == Stage.DELIVERED || stage == Stage.SHIPPED) score += 1
        if (score < 3) return null
        val courier = m.hits.all(Tag.BRAND_NAME).firstOrNull { m.data.brands[it.value].sector == "courier" }?.let { m.data.brands[it.value].name }
            ?: m.sender.brand?.takeIf { it.sector in SHIPPERS }?.name ?: Near.ownLabel(m)
        val expected = if (stage == Stage.DELIVERED || stage == Stage.RETURNED) null else expected(m, stage)
        return Found(Detail.Parcel(item(m, orderAt), courier, code2 ?: number.takeIf { ofCourier }, stage, expected?.at, code?.code, expected?.dayOnly == true, orderId = number?.takeUnless { ofCourier || it.equals(code2, true) }), if (score >= 5) 0.95f else if (score == 4) 0.88f else 0.75f)
    }

    private fun stage(m: Message): Stage? {
        val delivered = m.hits.all(Tag.ORDER_DELIVERED).any { d -> m.hits.all(Tag.ORDER_NOTYET).none { it.start <= d.start && d.end <= it.end + 3 } }
        return when {
            m.has(Tag.ORDER_RETURNED) -> Stage.RETURNED
            m.has(Tag.ORDER_DELAYED) -> Stage.DELAYED
            delivered && !m.low.contains("out for delivery") && !m.has(Tag.OTP_DELIVERY) -> Stage.DELIVERED
            m.has(Tag.ORDER_OUT) && !m.low.contains("has been delivered") -> Stage.OUT_FOR_DELIVERY
            delivered -> Stage.DELIVERED
            m.has(Tag.ORDER_SHIPPED) && !(m.has(Tag.ORDER_PLACED) && !m.low.contains("shipped") && !m.low.contains("dispatched") && !m.low.contains("on its way") && !m.low.contains("on the way")) -> Stage.SHIPPED
            m.has(Tag.ORDER_PLACED) -> Stage.ORDERED
            m.has(Tag.ORDER_NOTYET) && m.has(Tag.ORDER_WORD) && m.time.dates.isNotEmpty() -> Stage.SHIPPED
            else -> null
        }
    }

    private class Expected(val at: Long, val dayOnly: Boolean)

    private fun expected(m: Message, stage: Stage): Expected? {
        minutesAway.find(m.f)?.let { return Expected(m.input.receivedAt + it.groupValues[1].toLong() * 60_000, false) }
        val dates = m.time.dates
        val today = m.time.received.toLocalDate()
        if (stage == Stage.DELAYED) return dates.lastOrNull { !it.date.isBefore(today) }?.let { Expected(m.time.endOf(it.date), true) }
        val date = dates.filter { !it.date.isBefore(today) }.let { future ->
            future.firstOrNull { d -> m.before(d.start, 14).let { it.contains("by ") || it.contains("on ") || it.contains("expected") || it.contains("arriv") || it.contains("deliver") } } ?: future.firstOrNull()
        }
        val time = m.time.times.lastOrNull { it.exact || m.before(it.start, 5).contains("by") }
        return when {
            date != null && time != null -> m.time.moment(date, time)?.let { Expected(it, false) }
            date != null -> Expected(m.time.endOf(date.date), true)
            time != null && stage == Stage.OUT_FOR_DELIVERY -> m.time.moment(null, time)?.let { Expected(it, false) }
            else -> null
        }
    }

    private fun item(m: Message, order: IntRange?): String? {
        // "Order OD771920 (Shoes)", "package (Headphones)" and "Kurta (Order MYN55102)".
        val spots = listOfNotNull(order?.last?.plus(1)) + m.hits.all(Tag.ORDER_WORD).map { it.end }
        for (at in spots) bracket.find(m.f, m.text.substring(at, minOf(m.text.length, at + 70)))?.groupValues?.get(1)?.let { b ->
            if (b != b.uppercase() || b.any(::isIndic)) if (b.lowercase().substringBefore(' ') !in NOT_ITEMS && b.count { it.isLetter() } > 2) return b
        }
        for (h in m.hits.all(Tag.ORDER_WORD)) if (h.start > 3 && m.text[h.start - 1] == '(') {
            val lead = m.text.substring(maxOf(0, h.start - 60), h.start - 1).trim()
            val name = itemLead.replace(lead, "").trim()
            if (name.length in 2..40) return name
        }
        val raw = quoted.findInText(m.f)?.groupValues?.get(1) ?: itemWith.findInText(m.f)?.groupValues?.get(1) ?: itemBefore.findInText(m.f)?.groupValues?.get(1) ?: return null
        val name = raw.trim()
        val first = name.substringBefore(' ').lowercase()
        if (first in NOT_ITEMS || m.data.brands.any { it.name.equals(name, true) } || name.any { it.isDigit() } && name.none { it == ' ' }) return null
        val brand = m.sender.brand?.name
        return if (brand != null && first == brand.lowercase() && !name.contains(' ')) null else name
    }

    private companion object {
        val SHIPPERS = setOf("courier", "shop", "food", "grocery", "health")
        val NOT_ITEMS = setOf("order", "package", "parcel", "shipment", "item", "delivery", "id", "no", "rs", "dear", "awb", "consignment", "refund", "return", "today", "tomorrow", "inr", "otp", "courier", "house", "delayed", "prepaid", "cod", "awb:", "order:") }
}

internal class OfferReader {
    private val coupon = Rx("""(?:use code|use coupon|coupon code|promo code|promocode|voucher code|coupon|apply code|with code|using code|code|apply|use)[ :-]{1,3}["'*]?([A-Z][A-Z0-9]{2,14}|[A-Z0-9]{4,15})["'*]?(?![a-z0-9])""")
    private val percent = Rx("""(?:flat |upto |up to |get |extra |min |minimum )?\d{1,2}(?:-\d{1,2})?% ?(?:off|discount|cashback|cash back)(?: (?:up to|upto) (?:rs\.?|₹|inr) ?[\d,]+)?""")
    private val flat = Rx("""(?:flat |get |extra |save )?(?:rs\.?|₹|inr) ?[\d,]+(?:/-)? ?(?:off|cashback|discount)""")
    private val combo = Rx("""buy (?:\d|one|two) (?:and )?get (?:\d|one|two)(?: free)?|free delivery|bogo""")

    fun read(m: Message): Detail.Offer {
        val code = coupon.findAll(m.text.replaceFirstChar { it }).firstOrNull()?.groupValues?.get(1) ?: couponAnyCase(m)
        val title = percent.find(m.f) ?: flat.find(m.f) ?: combo.find(m.f)
        val until = m.hits.all(Tag.OFFER_UNTIL)
        val dates = m.time.dates
        val today = m.time.received.toLocalDate()
        val end = until.firstNotNullOfOrNull { h -> dates.firstOrNull { it.start - h.end in -6..24 } ?: dates.firstOrNull { h.start - it.end in 0..6 } }
            ?: dates.filter { !it.date.isBefore(today) && !it.relative }.maxByOrNull { it.date }
            ?: dates.filter { !it.date.isBefore(today) && (until.isNotEmpty() || m.has(Tag.OTP_VALID) || m.low.contains("only") || m.time.timeFor(it)?.exact == true) }.maxByOrNull { it.date }
        // "till 11:59 PM today" gives the minute; a date alone lasts until its end.
        val clock = end?.let { m.time.timeFor(it) }?.takeIf { it.exact && until.any { h -> kotlin.math.abs(h.start - it.end) <= 40 || kotlin.math.abs(it.start - h.end) <= 40 } || it.minute == 23 * 60 + 59 }
        return Detail.Offer(title?.let { m.text.substring(it.range.first, it.range.last + 1).trim().replaceFirstChar { c -> c.uppercaseChar() } } ?: offerClause(m) ?: firstSentence(m), code, end?.let { if (clock != null) m.time.moment(it, clock) else m.time.endOf(it.date) }, dayOnly = end != null && clock == null)
    }

    private fun couponAnyCase(m: Message): String? {
        for (h in m.hits.all(Tag.OFFER_CODE)) {
            val rest = m.text.substring(h.end, minOf(m.text.length, h.end + 24)).trimStart(' ', ':', '-', '"', '\'', '*')
            val word = rest.takeWhile { it in 'A'..'Z' || it in '0'..'9' }
            if (word.length in 4..15 && word.any { it in 'A'..'Z' } && rest.getOrNull(word.length)?.isLetter() != true) return word
        }
        return null
    }

    /** The part of the text that holds the offer itself, in any language: "डिनर ऑर्डर पर 40% की छूट". */
    private fun offerClause(m: Message): String? {
        val hit = m.hits.all(Tag.OFFER_STRONG).firstOrNull { m.low[it.start] == '%' } ?: m.hits.first(Tag.OFFER_STRONG) ?: return null
        var from = hit.start
        while (from > 0 && !isBreak(m, from - 1) && hit.start - from < 48) from--
        while (from > 0 && from < hit.start && !isBreak(m, from - 1) && m.text[from - 1] != ' ') from++
        var end = hit.end
        while (end < m.text.length && m.text[end].isSpacedLetter()) end++
        return m.text.substring(from, end).trim().takeIf { it.length >= 4 }
    }

    private fun isBreak(m: Message, at: Int): Boolean = when (m.text[at]) {
        '!', '\n', '?', '\u0964', ':' -> true
        '.' -> !m.before(at, 3).trim().let { it.endsWith("rs") || it.endsWith("रु") || it.endsWith("no") } && m.text.getOrNull(at + 1)?.isDigit() != true
        else -> false
    }

    private fun firstSentence(m: Message): String? {
        val end = m.text.indices.firstOrNull { it >= 8 && isBreak(m, it) } ?: minOf(m.text.length, 60)
        return m.text.take(minOf(end, 60)).trim().ifEmpty { null }
    }
}
