package com.dhananjaytech.messages.intel

import com.dhananjaytech.messages.intel.Detail.Trip.Mode

internal class TripReader {
    class Found(val detail: Detail.Trip, val confidence: Float)

    private val trainNumber = Rx("""(?:train|trn|tr|ट्रेन|गाडी|गाड़ी)[a-z ]{0,12}[ .:#-]{0,3}(\d{5})(?!\d)[ /,(-]{0,3}([a-z][a-z .]{3,30})?""")
    private val looseTrain = Rx("""(?<![\d.,])([012]\d{4})(?![\d.,]\d|\d)[ /-]{0,2}([a-z][a-z .]{3,30})?""")
    private val flightNumber = Rx("""(?<![a-z0-9])(6e|ai|ix|qp|sg|uk|i5|g8|9i|s5|nh|jl|qf|jq|va|nz|ek|ey|qr|sq|lh|ba|ul|tg|ak|fz|g9|wy|9w|ua|aa|dl|af|kl|mh|tk|sv|gf|cx|vs|ac|qf)[ -]?(\d{2,4})(?![a-z0-9])""")
    private val pnr = Rx("""(?:pnr|booking ref(?:erence)?|booking id|bkg id|tkt no|ticket no|ticket id|booking no|trip id|crn|पीएनआर|પીએનઆર|பிஎன்ஆர்|పిఎన్ఆర్|পিএনআর|ಪಿಎನ್ಆರ್|പിഎൻആർ|ਪੀਐਨਆਰ)(?: no| number| is)?[ .:#-]{0,4}([a-z0-9]{2,4}-?[a-z0-9]{3,12})(?![a-z0-9])""")
    private val berth = Rx("""(?<![a-z0-9])([sbacdegm][0-9]{0,2}|h[ab]?[0-9]|he[0-9]|2s[0-9]?|ea?[0-9])[ ,/-]{1,3}(\d{1,3})(?![\d:.%]|[ ]?(?:am|pm|hrs))(?:[ ,/-]{1,2}(?:lb|ub|mb|sl|su|ws|ms|as|lower|upper|middle|cnf))?""")
    /** "Coach B2 Berth 34", "Coach B2 Seats 34, 35": the word stands between the coach and its numbers. */
    private val berthWord = Rx("""(?<![a-z0-9])([sbacdegm][0-9]{1,2}|h[ab]?[0-9]|he[0-9]|2s[0-9]|ea?[0-9])[ ,/-]{1,3}(?:berths?|seats?)(?: no| nos| number)?[ .:#-]{1,3}(?=\d)""")
    private val seat = Rx("""seats?(?: no| nos| number|\(s\))?s?[ .:#-]{0,3}((?:[a-z]{0,2}\d{1,3}[a-z]{0,2})(?:[ ,&/]{1,3}(?:and )?(?:[a-z]{0,2}\d{1,3}[a-z]{0,2})(?![\d:.]|[ ]?(?:am|pm|hrs)))*)""")
    private val vehicle = Rx("""(?<![a-z0-9])([a-z]{2}[ -]?\d{1,2}[ -]?[a-z]{1,3}[ -]?\d{4})(?!\d)""")
    private val fromTo = Rx("""(?:from|frm|between|से)?[ :]*(?<![\p{L}\p{N}])(\p{Lu}[\p{L}.]*(?: \p{Lu}[\p{L}.]*){0,2})(?: ?\([A-Za-z]{3,4}\))? ?(?: to | nach | and |-|→|->|–|>| - )\s?(\p{Lu}[\p{L}.]*(?: \p{Lu}[\p{L}.]*){0,2})(?: ?\([A-Za-z]{3,4}\))?""")
    private val fromOnly = Rx("""\bfrom[ :]+([A-Z][A-Za-z.]*(?: [A-Z][A-Za-z.]*){0,2})""", ignoreCase = true)
    private val toOnly = Rx("""\bto[ :]+([A-Z][A-Za-z.]*(?: [A-Z][A-Za-z.]*){0,2})""")
    private val driver = Rx("""([A-Z][a-z]+(?: [A-Z][a-z]+)?) (?:is arriving|is on the way|will be|is your driver|\()|(?:driver|captain)(?: is| name)?[ :]+([A-Z][a-z]+(?: [A-Z][a-z]+)?)""")
    private val waitNumber = Rx("""(?:gnwl|rlwl|pqwl|tqwl|wl|waitlist|waiting list)[ /#:-]{0,3}(\d{1,3})""")
    private val word = Rx("""[\p{L}.]+""")
    private val codePair = Rx("""\([A-Z]{3} ?(?:-|–|to|→) ?[A-Z]{3}\)""")
    private val pickup = Rx("""(?: at| near) ([A-Z][A-Za-z0-9 ]{2,30}?)(?=[.,!\n]| on | with | in | for |$)""")
    private val drop = Rx(""" to ([A-Z][A-Za-z0-9 ]{1,30}?)(?=[.,!\n]| at | on | with | in | for |$)""")

    fun read(m: Message): Found? {
        val mode = mode(m) ?: return null
        val isRail = mode == Mode.TRAIN
        val route = if (mode == Mode.CAB) cabRoute(m) else route(m, mode).let { if (it.first == null || it.second == null) indicRoute(m) ?: it else it }
        val reference = pnr.findAll(m.f).map { it.groups[1]!! }.firstOrNull { g -> g.value.any { it.isDigit() } || m.text.substring(g.range.first, g.range.last + 1).let { t -> t.length == 6 && t == t.uppercase() } }
            ?.let { m.text.substring(it.range.first, it.range.last + 1).uppercase() } ?: Near.reference(m, Tag.REF_WORD)?.let { Near.text(m, it) }
        var number: String? = null
        var name: String? = null
        when (mode) {
            Mode.TRAIN -> (trainNumber.find(m.f) ?: looseTrain.find(m.f))?.let { t ->
                number = t.groupValues[1]
                name = m.data.trains[number!!] ?: t.groups[2]?.let { g -> trainName(m.text.substring(g.range.first, g.range.last + 1)) }
            }
            Mode.FLIGHT -> {
                flightNumber.find(m.f)?.let { number = it.groupValues[1].uppercase() + " " + it.groupValues[2] }
                name = AIRLINES[number?.substringBefore(' ')] ?: m.sender.brand?.takeIf { it.sector == "air" }?.name ?: Near.ownLabel(m)
            }
            Mode.CAB, Mode.BUS -> {
                number = vehicle.find(m.f)?.let { v -> m.text.substring(v.range.first, v.range.last + 1).uppercase() }
                name = if (mode == Mode.CAB) driver.findInText(m.f)?.let { d -> d.groupValues.drop(1).firstOrNull { it.isNotEmpty() && it !in NOT_DRIVER } } ?: m.sender.brand?.name else m.sender.brand?.takeIf { it.sector == "bus" && it.name != "redBus" && it.name != "AbhiBus" }?.name
            }
            else -> name = m.sender.brand?.name ?: Near.ownLabel(m)
        }

        val dates = m.time.dates
        val day = dates.firstOrNull { !it.relative } ?: dates.firstOrNull()
        val departHit = m.hits.all(Tag.TRIP_DEPART)
        val arriveHit = m.hits.all(Tag.TRIP_ARRIVE)
        val times = m.time.times
        val departTime = departHit.firstNotNullOfOrNull { h -> times.firstOrNull { it.start - h.end in 0..34 && arriveHit.none { a -> a.start >= h.end && a.end <= it.start } } }
            ?: times.firstOrNull { t -> arriveHit.none { t.start - it.end in 0..12 } }
        val arriveTime = arriveHit.firstNotNullOfOrNull { h -> times.firstOrNull { it.start - h.end in 0..24 && it !== departTime } }
        val departs = if (day != null || departTime != null) m.time.moment(day, departTime) else null
        var arrives = arriveTime?.let { m.time.moment(day, it) }
        if (departs != null && arrives != null && arrives < departs) arrives += 86_400_000L

        val seats = seats(m, mode)
        val status = status(m, mode)
        var score = 0
        if (reference != null) score += 2
        if (number != null) score += 2
        if (route.first != null && route.second != null) score += 2
        if (departs != null) score += 1
        if (seats.isNotEmpty()) score += 1
        if (status != null) score += 1
        if (m.sender.sectorIs("rail", "air", "bus", "cab", "metro", "travel")) score += 2
        if (m.has(Tag.TRIP_PNR) || mode == Mode.FLIGHT && m.low.contains("boarding")) score += 1
        if (isRail && m.has(Tag.TRIP_TRAIN) || mode == Mode.FLIGHT && m.count(Tag.TRIP_FLIGHT) > 1) score += 1
        if (mode == Mode.CAB && m.has(Tag.OTP_RIDE, Tag.TRIP_ARRIVED, Tag.TRIP_ARRIVE)) score += 2
        if (score < 3 || number == null && reference == null && departs == null && route.second == null && status == null) return null
        return Found(
            Detail.Trip(mode, number, name, route.first, route.second, departs, arrives, seats, reference, status, dayOnly = day != null && departTime == null),
            if (score >= 6) 0.96f else if (score >= 4) 0.88f else 0.7f,
        )
    }

    private fun mode(m: Message): Mode? {
        val flight = flightNumber.containsMatchIn(m.f) && (m.has(Tag.TRIP_FLIGHT) || m.sender.sectorIs("air", "travel") || codePair.isInText(m.f) || m.low.contains("boarding"))
        return when {
            m.sender.sectorIs("rail") && !flight -> Mode.TRAIN
            m.sender.sectorIs("cab") -> Mode.CAB
            m.sender.sectorIs("metro") -> Mode.METRO
            m.sender.sectorIs("bus") -> Mode.BUS
            flight || m.sender.sectorIs("air") -> Mode.FLIGHT
            m.has(Tag.TRIP_TRAIN) && (trainNumber.containsMatchIn(m.f) || m.has(Tag.TRIP_PNR)) -> Mode.TRAIN
            m.has(Tag.TRIP_FLIGHT) && m.has(Tag.TRIP_PNR, Tag.TRIP_DEPART) && m.low.contains("flight") -> Mode.FLIGHT
            m.has(Tag.TRIP_CAB) && (vehicle.containsMatchIn(m.f) || m.has(Tag.OTP_RIDE, Tag.TRIP_ARRIVED)) -> Mode.CAB
            m.has(Tag.TRIP_SHIP) && m.has(Tag.TRIP_TICKET) && m.time.dates.isNotEmpty() -> Mode.SHIP
            m.has(Tag.TRIP_METRO) && m.has(Tag.TRIP_TICKET) -> Mode.METRO
            m.has(Tag.TRIP_BUS) && m.has(Tag.TRIP_PNR, Tag.TRIP_DEPART, Tag.TRIP_CONFIRMED, Tag.TRIP_ARRIVE) -> Mode.BUS
            m.has(Tag.TRIP_METRO) && m.has(Tag.TRIP_CONFIRMED, Tag.TRIP_DEPART) -> Mode.METRO
            m.has(Tag.TRIP_SHIP) && m.has(Tag.TRIP_PNR, Tag.TRIP_DEPART, Tag.TRIP_CONFIRMED) -> Mode.SHIP
            m.has(Tag.TRIP_TRAIN) && m.has(Tag.TRIP_DEPART, Tag.TRIP_ARRIVE, Tag.TRIP_DELAYED, Tag.TRIP_CONFIRMED) -> Mode.TRAIN
            m.has(Tag.TRIP_FLIGHT) && Regexes.flightWord.containsMatchIn(m.f) && m.has(Tag.TRIP_DELAYED, Tag.TRIP_CONFIRMED, Tag.TRIP_CANCELLED) -> Mode.FLIGHT
            m.has(Tag.TRIP_PNR) && looseTrain.containsMatchIn(m.f) && berth.containsMatchIn(m.f) -> Mode.TRAIN
            m.has(Tag.TRIP_TICKET) && m.has(Tag.ROUTE_FROM) && m.has(Tag.TRIP_CONFIRMED, Tag.REF_WORD) && m.time.dates.isNotEmpty() -> if (m.has(Tag.TRIP_TRAIN)) Mode.TRAIN else Mode.BUS
            else -> null
        }
    }

    private object Regexes { val flightWord = Rx("""flight|फ्लाइट|उड़ान|ફ્લાઇટ|விமான|ఫ్లైట్|বিমান|ফ্লাইট|ವಿಮಾನ|വിമാന|ഫ്ലൈറ്റ്|ਫਲਾਈਟ|ਉਡਾਣ""") }

    private fun route(m: Message, mode: Mode): Pair<String?, String?> {
        val kind = if (mode == Mode.FLIGHT) "air" else "rail"
        var best: Pair<String, String>? = null
        var bestScore = 0
        var at = 0
        while (at < m.text.length) {
            val r = fromTo.findInText(m.f, at) ?: break
            val a = place(m, r.groupValues[1], kind, last = true)
            val b = place(m, r.groupValues[2], kind, last = false)
            if (a != null && b != null && a.first != b.first) {
                val score = 1 + (if (a.second) 2 else 0) + (if (b.second) 2 else 0) + (if (r.value.trimStart().lowercase().startsWith("fr")) 2 else 0) + (if (r.value.contains(" to ")) 1 else 0)
                if (score > bestScore) { best = a.first to b.first; bestScore = score }
            }
            at = r.groups[1]!!.range.last + 2
        }
        if (best != null && bestScore >= 2) return best
        val from = fromOnly.findInText(m.f)?.let { place(m, it.groupValues[1], kind, last = false)?.first }
        val to = toOnly.findInText(m.f)?.let { place(m, it.groupValues[1], kind, last = false)?.first }
        return if (best != null && from == null) best else from to to
    }

    /** "पुणे से मुंबई 26 दिसंबर": the word for "from" stands after the first place. */
    private fun indicRoute(m: Message): Pair<String?, String?>? {
        val hit = m.hits.all(Tag.ROUTE_FROM).firstOrNull { h -> isIndic(m.low[h.start]) } ?: return null
        var from = hit.start - 1
        while (from > 0 && m.text[from - 1] !in ":!.\u0964\n,(") from--
        var end = listOfNotNull(m.time.dates.firstOrNull { it.start >= hit.end }?.start, m.time.times.firstOrNull { it.start >= hit.end }?.start, m.hits.all(Tag.DAYPART).firstOrNull { it.start >= hit.end }?.start).minOrNull() ?: m.text.length
        val stop = m.text.indexOfAny(charArrayOf('.', ',', '!', '\u0964', '\n', '('), hit.end)
        if (stop in 0 until end) end = stop
        fun tidy(s: String) = s.trim(' ', '-', ':', ',').takeIf { it.length in 2..32 && it.count { c -> c == ' ' } <= 3 }
        val a = tidy(m.text.substring(maxOf(0, from), hit.start)) ?: return null
        val b = tidy(m.text.substring(hit.end, maxOf(hit.end, end))) ?: return null
        return a to b
    }

    /** Where the cab picks up, and where it goes if the message says so. */
    private fun cabRoute(m: Message): Pair<String?, String?> {
        val to = drop.findInText(m.f)?.groupValues?.get(1)?.takeIf { it.lowercase().substringBefore(' ') !in NOT_PLACES }
        val at = pickup.findInText(m.f)?.groupValues?.get(1)?.takeIf { it.lowercase().substringBefore(' ') !in NOT_PLACES }
        if (at != null || to != null) return at to to
        val minute = m.hits.first(Tag.UNIT_MINUTE) ?: return null to null
        val space = m.text.indexOf(' ', minute.end)
        val arrive = (m.hits.all(Tag.TRIP_ARRIVED) + m.hits.all(Tag.TRIP_ARRIVE)).filter { it.start > space }.minOfOrNull { it.start } ?: return null to null
        if (space < 0 || arrive - space !in 4..40) return null to null
        val words = m.text.substring(space, arrive).trim().split(' ').dropWhile { it.lowercase() in PARTICLES }
        return words.joinToString(" ").ifEmpty { null } to null
    }

    /** Station codes become names; words that are not places are cut away. */
    private fun place(m: Message, raw: String, kind: String, last: Boolean): Pair<String, Boolean>? {
        var words = word.findAll(raw).map { it.value.trim('.') }.filter { it.isNotEmpty() }.toList()
        val bad = words.map { it.lowercase() in NOT_PLACES }
        val cut = if (last) bad.lastIndexOf(true) else bad.indexOf(true)
        if (cut >= 0) words = if (last) words.drop(cut + 1) else words.take(cut)
        if (words.isEmpty()) return null
        val name = words.joinToString(" ")
        val code = if (words.size == 1 && name == name.uppercase()) m.data.places["$kind:$name"] ?: m.data.places["air:$name"] ?: m.data.places["rail:$name"] else null
        if (code != null) return code to true
        if (name.length < 3) return null
        return Names.title(name) to false
    }

    private fun trainName(raw: String): String? {
        val words = raw.trim().split(' ').takeWhile { it.lowercase().trim('.') !in STOP_TRAIN && it.isNotEmpty() }
        val name = words.joinToString(" ").trim(' ', '.')
        return if (name.length >= 4 && name[0].isUpperCase()) Names.title(name) else null
    }

    private fun seats(m: Message, mode: Mode): List<String> {
        if (mode == Mode.CAB || mode == Mode.METRO) return emptyList()
        if (mode == Mode.TRAIN) {
            fun isDay(from: Int, to: Int) = m.time.dates.any { !it.relative && it.start < to && from < it.end }
            val plain = berth.findAll(m.f).filter { b -> b.groups[2]!!.range.let { !isDay(b.range.first, b.range.last) && !isOther(m, it.first, it.last + 1) && berthEnd(m.low, it.first, false) > 0 && !(b.groupValues[1] in TRAVEL_CLASSES && isDayMonth(m.low, it.first)) } }
                .flatMap { b -> berths(m, b.groups[2]!!.range.first, ",/&").map { it.first to b.groupValues[1].uppercase() + " " + it.second } }
            val worded = berthWord.findAll(m.f).flatMap { b -> berths(m, b.range.last + 1).map { it.first to b.groupValues[1].uppercase() + " " + it.second } }
            val found = (plain + worded).sortedBy { it.first }.map { it.second }.distinct().take(10).toList()
            if (found.isNotEmpty()) return found
        }
        m.hits.all(Tag.SEAT_WORD).firstOrNull { isIndic(m.low[it.start]) }?.let { h -> return Seats.after(m, h.end) }
        val s = seat.find(m.f) ?: return emptyList()
        val start = s.groups[1]!!.range.first
        if (mode == Mode.TRAIN && m.low[start].isDigit()) return berths(m, start).map { it.second }.distinct()
        return Regexes2.seatToken.findAll(s.groupValues[1]).filter { mode != Mode.TRAIN || !isOther(m, start + it.range.first, start + it.range.last + 1) }.map { it.value.uppercase() }.distinct().take(10).toList()
    }

    /** A date, a time or a sum of money stands here. */
    private fun isOther(m: Message, from: Int, to: Int) = m.time.dates.any { !it.relative && it.start < to && from < it.end } || m.time.times.any { it.start < to && from < it.end } || m.amounts.any { it.start < to && from < it.end }

    /** The numbers of a list from [start] on, with their places. The first one that is no berth ends the list; one of [joints] stands between two. */
    private fun berths(m: Message, start: Int, joints: String = " ,/&"): List<Pair<Int, String>> {
        val low = m.low
        val found = ArrayList<Pair<Int, String>>()
        var at = start
        while (found.size < 10) {
            val end = berthEnd(low, at, found.isEmpty())
            if (end < 0 || isOther(m, at, end) || found.isNotEmpty() && (low.substring(at, end) in TRAVEL_CLASSES || low[at - 1] != '/' && isDayMonth(low, at))) break
            found += at to low.substring(at, end).uppercase()
            at = end
            while (at < low.length && at < end + 3 && low[at] in " ,&/") at++
            val and = low.startsWith("and ", at)
            if (!and && low.substring(end, at).none { it in joints }) break
            if (and) at += 4
        }
        return found
    }

    /** The end of a berth at [at], such as "34" or "34lb", or -1: a time or a share, and, except for the [first] number, a class or a count of people ("2 adults", "3-tier"). */
    private fun berthEnd(low: String, at: Int, first: Boolean): Int {
        var end = at
        while (end < low.length && low[end] in '0'..'9') end++
        if (end - at !in 1..3) return -1
        val side = low.substring(end).takeWhile { it in 'a'..'z' }
        if (side.length > 1 && side !in BERTH_SIDES) return -1
        end += side.length
        val next = low.getOrNull(end) ?: return end
        if (next.isDigit() || next == '%' || next in ":." && low.getOrNull(end + 1)?.isDigit() == true) return -1
        val word = low.substring(if (next == ' ' || next == '-') end + 1 else end).takeWhile { it in 'a'..'z' || it == '.' }
        val other = word.trimEnd('.') in CLOCK || UNITS.any(word::startsWith) || !first && low.substring(at, end).toIntOrNull()?.let { it <= 10 } == true && (word == "ac" || COUNTED.any(word::startsWith))
        return if (other) -1 else end
    }

    /** "28/12", "28-12": a day and a month. Two berths such as 35/36 are none. */
    private fun isDayMonth(low: String, at: Int): Boolean {
        val day = low.substring(at).takeWhile { it in '0'..'9' }
        if (day.length > 2 || low.getOrNull(at + day.length) !in setOf('/', '-')) return false
        val month = low.substring(at + day.length + 1).takeWhile { it in '0'..'9' }
        return month.length in 1..2 && day.toInt() in 1..31 && month.toInt() in 1..12
    }

    private object Regexes2 { val seatToken = Rx("""[a-z]{0,2}\d{1,3}[a-z]{0,2}""") }

    private fun status(m: Message, mode: Mode): String? = when {
        m.has(Tag.TRIP_CANCELLED) && !m.low.contains("free cancellation") && !m.low.contains("cancellation policy") -> "Cancelled"
        m.has(Tag.TRIP_DELAYED) -> if (RESCHEDULED.any(m.low::contains)) "Rescheduled" else "Delayed"
        mode == Mode.CAB && m.has(Tag.TRIP_ARRIVED, Tag.TRIP_ARRIVE) && m.has(Tag.UNIT_MINUTE) -> "Arriving"
        m.has(Tag.TRIP_WAITLIST) -> waitNumber.find(m.f)?.let { "Waitlist ${it.groupValues[1]}" } ?: "Waitlist"
        m.has(Tag.TRIP_RAC) -> "RAC"
        m.has(Tag.TRIP_CONFIRMED) -> "Confirmed"
        m.has(Tag.TRIP_ARRIVED) -> "Arriving"
        m.has(Tag.TRIP_TICKET) && m.time.dates.isNotEmpty() && m.has(Tag.REF_WORD, Tag.TRIP_PNR) -> "Confirmed"
        else -> null
    }

    private companion object {
        val AIRLINES = mapOf("6E" to "IndiGo", "AI" to "Air India", "IX" to "Air India Express", "QP" to "Akasa Air", "SG" to "SpiceJet", "UK" to "Vistara", "EK" to "Emirates", "EY" to "Etihad", "QR" to "Qatar Airways", "SQ" to "Singapore Airlines", "LH" to "Lufthansa", "BA" to "British Airways", "S5" to "Star Air", "9I" to "Alliance Air", "FZ" to "flydubai", "G9" to "Air Arabia", "TG" to "Thai Airways", "UL" to "SriLankan Airlines")
        val TRAVEL_CLASSES = setOf("1a", "2a", "3a", "3e", "2s")
        val BERTH_SIDES = setOf("lb", "ub", "mb", "sl", "su", "ws", "ms", "as")
        val CLOCK = setOf("am", "pm", "a.m", "p.m")
        val UNITS = listOf("hr", "hour", "min", "km", "night", "day")
        /** What a small number counts when it is no berth: "3-tier", "2 children". */
        val COUNTED = listOf("tier", "class", "pax", "adult", "passenger", "child", "kid", "infant", "senior", "person", "people", "member", "guest", "ticket")
        val PARTICLES = setOf("mein", "me", "में", "મા", "માં", "ਵਿੱਚ", "madhye", "मध्ये", "ல்", "லో", "కు")
        val RESCHEDULED = listOf("reschedul", "now depart", "time changed", "departure changed", "previously", "earlier ", "समय बदल", "वेळ बदल", "સમય બદલ", "நேரம் மாற்ற", "సమయం మార", "সময় পরিবর্তন", "ಸಮಯ ಬದಲ", "സമയം മാറ്റ", "ਸਮਾਂ ਬਦਲ", "変更")
        val NOT_DRIVER = setOf("Your", "Driver", "Captain", "Cab", "Ride", "Dear", "Uber", "Ola", "Details", "The")
        val NOT_PLACES = setOf(
            "train", "flight", "bus", "from", "frm", "dep", "arr", "pnr", "your", "dear", "doj", "journey", "ticket", "trn", "date", "class", "sl", "cc", "ac", "cnf", "boarding", "gate", "seat", "route",
            "customer", "passenger", "is", "confirmed", "booking", "for", "on", "at", "express", "indigo", "airindia", "akasa", "spicejet", "travel", "trip", "check", "web", "chart", "berth", "coach", "am", "pm", "hrs",
            "scheduled", "departure", "arrival", "terminal", "details", "pay", "go", "visit", "sms", "call", "metro", "volvo", "sleeper", "jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec", "mon", "tue", "wed", "thu", "fri", "sat", "sun", "irctc", "ferry", "e-ticket", "status", "coupe", "rs", "fare", "hi", "hello", "service", "sch", "std", "sta", "eta", "etd", "no", "id", "quota", "gnwl", "wl", "rac", "you", "the", "we", "enjoy", "happy",
        )
        val STOP_TRAIN = setOf("on", "from", "dep", "departs", "departure", "doj", "is", "has", "to", "at", "dt", "date", "pnr", "running", "will", "class", "sl", "cc", "ac", "by", "delayed", "arr", "scheduled", "for", "cancelled", "frm", "dated", "coach")
    }
}
