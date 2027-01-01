package com.dhananjaytech.messages.intel

import com.dhananjaytech.messages.intel.Detail.Parcel.Stage
import com.dhananjaytech.messages.intel.Detail.Transaction.Status

/**
 * What of the [read] things really comes. The judge weighs what the readers saw, but only what is left here gets a day, and
 * so a reminder: no bill that nobody asks for, no visit that is cancelled or over, no ticket that is only for sale.
 */
internal class PlanProof(private val m: Message, val read: Readings) {
    private val verdict by lazy(LazyThreadSafetyMode.NONE) { BillProof.read(m) }
    val isOffer get() = verdict == BillProof.Verdict.OFFER
    /** "Rs 1,249 paid from your card. Card bill due date 8 January": the sum is gone already. */
    private val isSpent = read.payment != null && m.sender.sectorIs("bank", "card", "wallet") && read.payment.detail.let { !it.incoming && it.status == Status.DONE && it.amount == read.bill?.detail?.amount } && spent.containsMatchIn(m.f)
    private val moved = movedTo.findAll(m.f).firstOrNull { definite(sentence(it.range.first)) }
    /** The visit is cancelled, and not only moved to another day. */
    private val cancellation = cancelled.findAll(m.f).firstOrNull(::callsOff)
    private val isGone = moved == null && cancellation != null && stillOn.findAll(m.f).none { it.range.first !in sentence(cancellation.range.first).first until cancellation.range.first }
    /** The sentence with a visit that is still to come. */
    private val fixed by lazy(LazyThreadSafetyMode.NONE) {
        fixedVisits.findAll(m.f).firstOrNull { v -> !isOver.containsMatchIn(m.f, v.value) && !result.containsMatchIn(m.f, v.value) && dayIn(v.range) != null }?.range
    }

    val bill: Detail.Bill? = read.bill?.detail?.let(::bill)
    val trip: Detail.Trip? = read.trip?.detail?.let(::trip)
    val event: Detail.Event? = read.event?.detail?.let { if (isGone) it.copy(cancelled = true) else later(it).takeUnless(::isNoEvent)?.let(::next) }
    val parcel: Detail.Parcel? = read.parcel?.detail?.let(::parcel)
    val left = Readings(read.otp, read.payment, read.bill?.takeIf { bill != null }?.let { BillReader.Found(bill!!, it.confidence) }, read.trip?.takeIf { trip != null }?.let { TripReader.Found(trip!!, it.confidence) }, read.event?.takeIf { event != null }?.let { EventReader.Found(event!!, it.confidence) }, read.parcel?.takeIf { parcel != null }?.let { ParcelReader.Found(parcel!!, it.confidence) }, read.clue, read.offerScore)

    /** [found], or null when nobody asks for it. */
    fun bill(found: Detail.Bill): Detail.Bill? = if (isSpent) null else BillProof.corrected(m, found).takeIf { if (it.paid) !BillProof.cameBack(m) && !BillProof.isOnlyIf(m) else verdict == BillProof.Verdict.ASKED || verdict == BillProof.Verdict.OPEN }

    /** What [kind] of the judge is instead, or null when it can be right. */
    fun instead(kind: MessageKind): MessageKind? = when (kind) {
        MessageKind.BILL -> if (isSpent || read.payment?.shown?.status == Status.DONE && refused) MessageKind.TRANSACTION else if (!refused) null else if (isOffer) MessageKind.OFFER else MessageKind.SERVICE
        MessageKind.TRAVEL -> MessageKind.OFFER.takeIf { isOffer && trip == null && !m.has(Tag.TRIP_PNR) }
        MessageKind.APPOINTMENT -> MessageKind.OFFER.takeIf { isOffer && read.event != null && event == null && !isGone }
        MessageKind.ORDER -> MessageKind.OFFER.takeIf { read.parcel != null && parcel == null && endsWithIt.containsMatchIn(m.f) }
        MessageKind.SERVICE -> MessageKind.BILL.takeIf { bill != null && BillProof.asks(m, bill) || BillProof.renews(m) }
        MessageKind.OFFER -> MessageKind.BILL.takeIf { BillProof.renews(m) || bill != null && BillProof.claims(m) }
        else -> null
    }
    private val refused get() = (verdict == BillProof.Verdict.OFFER || verdict == BillProof.Verdict.NOTICE) && !BillProof.isPaid(m)

    // ---- Journeys, visits and parcels

    /** For [Loose.trip] too. */
    fun trip(found: Detail.Trip): Detail.Trip? = (if (found.number != null && aDay.containsMatchIn(found.number)) found.copy(number = null) else found).takeUnless(::isNoTrip)
    /** Nothing that a ticket has, and words of a sale. */
    private fun isNoTrip(t: Detail.Trip): Boolean {
        if (t.reference != null || t.seats.isNotEmpty()) return false
        // "How was your journey on 24 December?"
        if (t.mode != Detail.Trip.Mode.CAB && isOver.containsMatchIn(m.f) && (t.departsAt ?: 0) < m.input.receivedAt) return true
        // "Your flight is confirmed. Book your meal now": only the extra is for sale.
        if (t.departsAt != null && booked.findAll(m.f).any { !perhaps.containsMatchIn(m.f, m.before(it.range.first, 60)) }) return false
        return t.number == null && (t.from == null || t.to == null || !own.containsMatchIn(m.f)) && (isOffer || forSale.containsMatchIn(m.f))
    }

    /** One sentence says that something is over: a result, a question how it was. */
    private val isBehind get() = isOver.containsMatchIn(m.f) || result.containsMatchIn(m.f)
    private fun dayIn(range: IntRange) = m.time.dates.firstOrNull { it.start in range && !it.date.isBefore(m.time.received.toLocalDate()) }
    /** "Thank you for your visit on 24 December. Your next appointment is on 5 January": the day of the second one. */
    private fun next(e: Detail.Event): Detail.Event {
        val range = fixed?.takeIf { isBehind } ?: return e
        val day = dayIn(range)!!
        val time = m.time.times.firstOrNull { it.start in range }
        return e.copy(at = if (time == null) m.time.dayOf(day.date) else m.time.moment(day, time), dayOnly = time == null, dayGuessed = false)
    }
    private fun isNoEvent(e: Detail.Event): Boolean {
        if (turnedDown.containsMatchIn(m.f) && !stillOn.containsMatchIn(m.f)) return true
        // "Your reports are ready. Your appointment is confirmed for 5 January": the one sentence says nothing about the other.
        if (isBehind && fixed == null) return true
        if (e.reference != null || e.seats.isNotEmpty()) return false
        if (toBook.containsMatchIn(m.f) && !isBooked.containsMatchIn(m.f) && fixed == null) return true
        val own = own.containsMatchIn(m.f) || m.low.any(::isIndic)
        return !own && (isOffer || forSale.containsMatchIn(m.f) || invites.containsMatchIn(m.f) || m.sender.info.suffix == SenderSuffix.GOVERNMENT)
    }
    /** A change must be stated, not proposed, conditional or about something else. */
    private fun definite(range: IntRange): Boolean {
        val words = m.low.substring(range)
        return m.low.getOrNull(range.last + 1) != '?' && !uncertain.containsMatchIn(m.f, words) && !otherSubject.containsMatchIn(m.f, words)
    }

    /** "Your appointment with Dr Rao on 29 Dec is cancelled", "We have cancelled your booking": the visit itself, and it has happened. */
    private fun callsOff(change: MatchResult): Boolean {
        val range = sentence(change.range.first)
        val after = m.low.substring(change.range.last + 1, range.last + 1).trim()
        // "റദ്ദാക്കിയിട്ടില്ല" (is not cancelled) begins like "റദ്ദാക്കി".
        if (m.low.getOrNull(change.range.last + 1)?.let { it.isLetter() || it.category == CharCategory.NON_SPACING_MARK || it.category == CharCategory.COMBINING_SPACING_MARK } == true) return false
        if (m.low.getOrNull(range.last + 1) == '?' || depends.containsMatchIn(after)) return false
        // "Dear Ravi, we regret to inform you that", "As the doctor is not available,": the rest says what happened.
        val before = m.low.substring(range.first, change.range.first).replace(preface, "").replace(because, "").trim()
        if (uncertain.containsMatchIn(before)) return false
        if (byClinic.containsMatchIn(before) || before.isEmpty() && after.startsWith(":")) {
            val noun = subject.find(after) ?: return false
            return isThisVisit(after.substring(0, noun.range.first)) && !aboutIt.containsMatchIn(after.substring(noun.range.last + 1))
        }
        val verb = helpers.find(before)?.range?.first ?: before.length
        // "A slot cancelled by the patient is non-refundable."
        if (verb == before.length && rule.containsMatchIn(after)) return false
        val said = before.substring(0, verb)
        // "Your visit is booked, the old slot is cancelled": the clause next to the verb counts.
        var clause = said.length
        while (clause > 0) {
            clause = said.lastIndexOf(", ", clause - 1)
            val words = said.substring(if (clause < 0) 0 else clause + 2)
            val noun = subject.find(words)
            // "Your visit is confirmed, but your cab booking has been cancelled."
            if (noun != null) return !(clause > 0 && stillOn.containsMatchIn(said.substring(0, clause))) && !otherSubject.containsMatchIn(words) && isThisVisit(words.substring(0, noun.range.first)) && words.substring(noun.range.last + 1).let { !aboutIt.containsMatchIn(it) && !another.containsMatchIn(it) }
        }
        return false
    }
    /** [lead] = the words before "appointment". */
    private fun isThisVisit(lead: String) = !otherVisit.containsMatchIn(lead) && !otherSubject.containsMatchIn(lead)

    /** [e] on the day and at the time that a moved visit has now. */
    private fun later(e: Detail.Event): Detail.Event {
        val move = moved ?: return e
        val from = move.groups.let { it[1] ?: it[2] ?: it[3] ?: it[4] }?.range?.last ?: return e
        val clause = sentence(from)
        // "Moved to 6 PM on 29 Dec from 4 PM on 28 Dec" names the old visit last.
        val back = m.low.indexOf(" from ", from).takeIf { it in clause }
        val end = back ?: clause.last
        fun isNew(start: Int) = start in from..end && !oldSide.containsMatchIn(m.f, m.before(start, 12))
        val day = m.time.dates.firstOrNull { isNew(it.start) }
        // "To 6 January from 4 PM to 6 PM" gives a duration, not an old time.
        val duration = back?.let { m.time.times.firstOrNull { t -> t.start == back + 6 && lasts.containsMatchIn(m.after(t.end, 10)) } }
        val time = m.time.times.firstOrNull { isNew(it.start) } ?: duration
        if (day == null && time == null) return e
        val date = day ?: m.time.dates.firstOrNull { !it.relative } ?: m.time.dates.firstOrNull()

        val cancelledAt = cancellation?.range?.first?.takeIf { it < clause.first }
        val start = cancelledAt?.let { sentence(it).first } ?: clause.first
        val previous = if (back != null && duration == null) back..clause.last else start until from
        val oldDay = m.time.dates.singleOrNull { it.start in previous && !it.relative && !deadline.containsMatchIn(m.before(it.start, 12)) }
        val oldTime = m.time.times.singleOrNull { it.start in previous }?.takeIf { it.exact && !deadline.containsMatchIn(m.before(it.start, 12)) }
        // Only "from 4 PM to 6 PM on 28 Dec" clearly shares the new day.
        val sameDay = oldTime != null && time != null && oldTime.minute != time.minute && m.before(oldTime.start, 5) == "from " && time.start < (day?.start ?: 0)
        val old = oldDay ?: day?.takeIf { sameDay && !it.relative }
        val movedFrom = when {
            old == null -> null
            oldTime != null -> m.time.moment(old, oldTime)
            day != null && day.date != old.date -> m.time.dayOf(old.date)
            else -> null
        }
        return e.copy(movedFrom = movedFrom, movedFromDayOnly = movedFrom == null || oldTime == null,
            at = if (time == null) m.time.dayOf(day!!.date) else m.time.moment(date, time), dayOnly = time == null, dayGuessed = date == null)
    }

    /** "Dr. Kavera", "Ref. AP123" */
    private fun isShortened(dot: Int): Boolean {
        val word = m.low.substring(maxOf(0, dot - 5), dot).takeLastWhile(Char::isLetter)
        return word in TITLES || word in NUMBERS && m.low.substring(dot + 1).trimStart().takeWhile { it != ' ' }.any(Char::isDigit)
    }
    /** A dot in "Dr. Kavera" or "6 p.m. on 6 January" does not end the sentence. */
    private fun sentence(at: Int): IntRange {
        fun ends(i: Int) = m.low[i] in "!?\n।;" || m.low[i] == '.' && (i + 1 == m.low.length || m.low[i + 1] == ' ') && !m.low.startsWith(".m", i - 2) && !isShortened(i)
        var start = at
        while (start > 0 && !ends(start - 1)) start--
        var end = at
        while (end < m.low.length && !ends(end)) end++
        return start until end
    }

    /** For [Loose.visit] too. */
    fun visit(found: Detail.Event): Detail.Event = if (isGone) found.copy(cancelled = true) else if (isNoEvent(found)) found.copy(at = null) else next(later(found))

    private fun parcel(p: Detail.Parcel): Detail.Parcel? {
        if (p.deliveryCode != null || p.stage == Stage.DELIVERED || p.stage == Stage.RETURNED) return p
        if (endsWithIt.containsMatchIn(m.f) && !onItsWay.containsMatchIn(m.f)) return null
        if (p.expectedAt != null || p.stage == Stage.OUT_FOR_DELIVERY) return p
        // The money comes back, so the parcel does not come. Without its number nobody knows which one.
        if (m.has(Tag.TXN_REFUND) && !onItsWay.containsMatchIn(m.f)) return if (p.orderId != null || p.trackingId != null) p.copy(stage = Stage.RETURNED) else null
        return p.takeUnless { isOver.containsMatchIn(m.f) || paper.containsMatchIn(m.f) }
    }
    /** For [Loose.parcel] too. */
    fun loose(found: Detail.Parcel): Detail.Parcel? = if (read.parcel != null && parcel == null) null else parcel(found)

    private companion object {
        val spent = Rx("""\b(?:spent|debited|withdrawn|used at|paid (?:from|via|using|by|through|to|at)|sent (?:rs|inr|₹))""")
        /** "on 30 Dec 2026" has the form of a number plate. */
        val aDay = Regex("""^(?:ON|BY|AT|IN|TO) ?\d{1,2} ?(?:JAN|FEB|MAR|APR|MAY|JUN|JUL|AUG|SEP|OCT|NOV|DEC) ?\d{4}$""")
        val forSale = Rx("""\bbook (?:now|by|before|your)\b|\bbooking opens?\b|\bupgrade your\b|\breleases? on\b|\b(?:only|just) (?:rs\.?|inr|₹)|(?:rs\.?|inr|₹) ?[\d,]+ ?(?:/-)? only\b""")
        val subject = Rx("""(?:\b(?:appointment|appt|consultation|visit|booking|reservation|slot|table|check-?up|session|follow-?up|meeting|interview|test drive|show)\b|अपॉ?इंटमेंट|अपॉ?इण्टमेंट|अपॉ?यंटमेंट|मुलाकात|भेट|बुकिंग|એપો[ઇઈ]ન્ટમેન્ટ|મુલાકાત|બુકિંગ|অ্যাপয়েন্টমেন্ট|ਮੁਲਾਕਾਤ|சந்திப்பு|அப்பாயிண்ட்மென்ட்|అపాయింట్మెంట్|ಅಪಾಯಿಂಟ್ಮೆಂಟ್|അപ്പോയിന്റ്മെന്റ്)(?=[ :#,-]|$)""", fold = true)
        val cancelled = Rx("""\b(?:cancell?ed|called off)\b|\b(?:cancel|radd?) (?:ho (?:gay[ai]|gayi|gai|gyi|gya)|kar (?:diya|di)(?: (?:gaya|gayi|gai))?)(?: hai)?\b|रद्द (?:हो ग(?:या|ई|यी)|हुई|हुआ|कर (?:दी|दिया)(?: ग(?:या|ई|यी))?|करण्यात आल[ीेा]|झाल[ीेा]|केल[ीेा])(?: है| आहे)?|રદ (?:થ(?:ઈ(?: ગઈ)?|યું|યા)|કરવામાં આવ(?:ી|્યું|્યા)|કર(?:ી|્યું|્યા))(?: છે)?|বাতিল হয়েছে|ਰੱਦ ਹੋ ਗਈ ਹੈ|ரத்து செய்யப்பட்டது|రద్దు చేయబడింది|ರದ್ದಾಗಿದೆ|റദ്ദാക്കി""", fold = true)
        // Read only in a message with a cancellation, so plain expressions are fast enough.
        val preface = Regex("""^(?:.*\b(?:inform(?:ed)?|note|advised|notify|notified)\b(?: you)?(?: that)?[ ,:]*)?(?:(?:dear|hi|hello|hey)\b(?:(?!\b(?:your|the)\b)[^,:])*[,:] *)?""")
        val because = Regex("""^(?:(?:at|on|upon|per|as per) your request|as (?:you )?requested(?: by you)?)\b[, ]*|^(?:due to|because of|owing to|as|since|because)\b[^,]*?(?:, *|(?=\b(?:your|ur)\b))""")
        /** After "cancelled": it only may happen, or it did not. */
        val depends = Regex("""\b(?:if|unless|when|once|whether|in case|provided|subject to|otherwise|only|agar|yadi|nahi|nahin|kya)\b|^or\b|^ja(?:y|e|a)[a-z]*\b|^जा|\b(?:on|upon|for|in case of) (?:any |a )?(?:late|delayed)\b|अगर|यदि|नहीं|क्या|नाही|નથી|નહીં""")
        val helpers = Regex("""(?:(?:^|(?<= ))(?:is|was|has|had|have|been|to be|stands|got|now|also|successfully|hereby|today)(?: |$))+$""")
        val rule = Regex("""^(?:by|on|in|at|within|before|after|less|without)\b[^,]*\b(?:is|are|will|shall|may|attracts?|incurs?|gets?)\b""")
        val otherVisit = Regex("""\b(?:earlier|old|older|previous|prior|past|last|other|another|first|an?|to|have|cab|taxi|ambulance|bus|train|flight|parking|cylinder)\b|\bfor (?:any |a )?late\b""")
        /** "Your appointment reminder", "your appointment fee". */
        val aboutIt = Regex("""^ ?(?:requests?|reminders?|notifications?|alerts?|tickets?|orders?|offers?|fees?|payments?|bills?|invoices?)\b""")
        /** Between the visit and the verb: something else has begun. */
        val another = Regex("""\b(?:is|are|was|were|will|has|have|stays|remains|earlier|old|previous|other)\b|(?<!\b(?:at|with|in|of|for|on|by|near|from) )\b(?:the|your|our)\b""")
        val TITLES = setOf("dr", "mr", "ms", "mrs")
        val NUMBERS = setOf("no", "ref", "id")
        /** "Your table request could not be confirmed": there is no visit yet. */
        val turnedDown = Rx("""\brequests?\b[^.!?\n]{0,90}\b(?:could not be|cannot be|can't be|was not|is not) (?:confirmed|accepted)\b""")
        val byClinic = Regex("""(?:^|, |: )(?:we(?: have)?|you(?: have)?|(?:the|your) (?:clinic|doctor|hospital|restaurant)(?: has)?|dr\.? [a-z]+(?: [a-z]+)?(?: has)?)(?: successfully)?$""")
        val uncertain = Rx("""\b(?:if|unless|or|once|when|whether|in case|provided|subject to|otherwise|any|every|no(?![.:# -]*[a-z]*\d)|never|not|cannot|can|could|may (?:also |still |possibly )?be|might|should|would|must|will (?!now)|has to be|need|want|wish|book|eligible|possible|option|choose|pick|select|available|offer|please|kindly|get|ensure|check(?!-? ?up)|confirm|agar|yadi|nahi|nahin|mat|kya)\b|n't\b|अगर|यदि|नहीं|क्या|जर |नाही|જો |નથી|નહીં|যদি|ਜੇ |என்றால்|అయితే|ಆದರೆ|എങ്കിൽ""", fold = true)
        val otherSubject = Rx("""\b(?:requests?|wait[ -]?list|order|payment|bill|invoice|reminder|sms service|refund|fee|subscription)\b""")
        val stillOn = Rx("""\b(?:(?:is|has been|stands|remains) (?:now |still )?(?:confirmed|booked|scheduled|reserved)|(?:confirmed|booked) for)\b""")
        /** A journey that may be booked is not yet booked. */
        val perhaps = Rx("""\b(?:if|unless|or|once|when|in case)\b[^.!?\n]{0,60}$|\b(?:will|may|can|could|be|not|appointments|bookings|visits|reservations|tables|slots) $""")
        /** "Your visit of 26 Dec is moved to 28 Dec", "New slot: 27 Dec". */
        val movedTo = Rx("""\b(?:moved|shifted|changed|postponed|preponed|rescheduled|re-scheduled)\b[^.!?\n]{0,50}?\b(to|till)\b[^.!?\n\d]{0,14}\d|\bnew (slot|time|date|day|appointment|booking)\b[^.!?\n\d]{0,14}\d|\b(?:postponed|preponed|rescheduled|re-scheduled) (for)\b[^.!?\n\d]{0,14}\d|\b(?:is|are|will) now (?:be )?(at|on)\b[^.!?\n\d]{0,14}\d""")
        /** The day or time that was, or a last day for something else. */
        val oldSide = Rx("""\b(?:from|before|by|until|since|instead of|not) (?:the )?$""")
        val deadline = Rx("""\b(?:before|by|until|since|not) (?:the )?$""")
        val lasts = Regex("""^ ?(?:to|till|until|-|–) ?\d""")
        /** It lies behind: a question how it was, a thank you. */
        val isOver = Rx("""\bhow (?:we did|did we do)\b|\b(?:was|been) handed (?:over )?to you\b|\bhow was\b|\bhow did you like\b|\brate (?:your|us|the|it)\b|\b(?:share|give) (?:us )?(?:your )?(?:feedback|experience|review)\b|\bhope you (?:enjoyed|had|liked|loved)\b|\b(?:thanks|thank you) for (?:visiting|coming|your visit|dining)\b""")
        val result = Rx("""\breports?\b[^.!?\n]{0,24}\b(?:ready|available)\b|\bsample\b[^.!?\n]{0,12}\b(?:received|reached)\b""")
        val own = Rx("""\b(?:your|you're|aapk[aei]|apk[aei]|tum(?:hara|cha|chi|che)|booked|confirmed|scheduled|appointment|reserved|token|slot)\b""")
        /** The user's own journey, whatever else is for sale. */
        val booked = Rx("""\b(?:your|ur)\b[^.!?\n]{0,40}\b(?:flight|bus|train|trip|journey|booking|ticket|cab|ride|ferry|boat|coach)\b[^.!?\n]{0,50}\b(?:(?:is|are|has been|stands|was) (?:now |also )?(?:confirmed|booked|scheduled|delayed|on time|issued|rescheduled)|departs|leaves|boards)\b|\b(?:booking|ticket|flight|bus|train|trip) confirmed\b""")
        /** A sentence with a visit that is agreed on. */
        val fixedVisits = Rx("""\b(?:appointment|consultation|visit|booking|slot|table|check-?up|session|follow-?up)\b[^.!?\n]{0,60}(?:\bdr\.[^.!?\n]{0,50})?\b(?:confirmed|scheduled|booked|fixed|reserved|is on|is at|is due on)\b[^.!?\n]{0,50}|\b(?:confirmed|scheduled|booked|fixed|reserved|next|follow-?up|upcoming)\b[^.!?\n]{0,20}\b(?:appointment|consultation|visit|slot|table|check-?up|session)\b[^.!?\n]{0,60}(?:\bdr\.[^.!?\n]{0,50})?""")
        /** "Book a slot before 15 January": nobody has one yet. */
        val toBook = Rx("""\bbook (?:a|an|your) (?:[a-z]+ )?(?:slot|appointment|visit|table|test|consultation)\b""")
        val isBooked = Rx("""\b(?:confirmed|booked|scheduled|rescheduled|reserved|reminder)\b""")
        val invites = Rx("""\b(?:webinar|register|registrations?|camp|drive|walk-?in|awareness|seminar|open house|mela)\b""")
        val endsWithIt = Rx("""\b(?:warranty|guarantee|balance|points|coupon|voucher|membership|subscription|return window|return period|exchange window)\b[^.!?\n]{0,50}\b(?:ends?|closes|expir\w*|valid)\b""")
        val onItsWay = Rx("""\b(?:on (?:its|the) way|rest of|out for delivery|shipped|arriving|dispatched|will be delivered|will arrive|arrives)\b""")
        val paper = Rx("""\binvoice\b[^.!?\n]{0,60}\b(?:ready|available|download|attached|generated)\b|\bdownload\b[^.!?\n]{0,30}\binvoice\b""")
    }
}
