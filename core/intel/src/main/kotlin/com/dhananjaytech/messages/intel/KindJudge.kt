package com.dhananjaytech.messages.intel

import com.dhananjaytech.messages.intel.OtpFound.Use
import java.util.concurrent.atomic.AtomicReferenceArray
import kotlin.math.exp

/** What the readers found, before a kind is chosen. */
internal class Readings(
    val otp: OtpFound?, val payment: TransactionReader.Found?, val bill: BillReader.Found?, val trip: TripReader.Found?, val event: EventReader.Found?,
    val parcel: ParcelReader.Found?, val clue: ClueReader.Found?, val offerScore: Int,
)

/**
 * Chooses the kind of a company message. Each sign in the message (a meaning from the word lists, an amount, a masked
 * account, what a reader found) carries a weight for each kind; the weights are in src/main/lists/weights.txt and come from our own
 * invented messages (FitWeights in the tests). Words of every language share the same signs, so a language needs no
 * weights of its own.
 */
internal class KindJudge(private val weights: Array<FloatArray>) {
    enum class Sign {
        ALWAYS, AMOUNT, AMOUNTS, ACCOUNT, RAIL_NUMBER, FLIGHT_NUMBER, LONG_NUMBER, PLATE, LOOSE_CODE, DATE, TODAY, LATER, CLOCK, LINK, PERCENT, PHONE, SHORT, LONG,
        NO_ENDING, GOVERNMENT, FROM_BANK, FROM_BILLER, FROM_SHIPPER, FROM_TRAVEL, FROM_CARE, FROM_TELECOM,
        READ_PAYMENT, READ_BILL, READ_TRIP, READ_EVENT, READ_PARCEL, SURE_PAYMENT, SURE_BILL, SURE_TRIP, SURE_EVENT, SURE_PARCEL,
        CODE_SIGNIN, CODE_DELIVERY, CODE_RIDE, CODE_VISIT, CODE_STRONG, CLUE_OTP, CLUE_ORDER, CLUE_TRAVEL, CLUE_EVENT, CLUE_SERVICE, OFFER_SOME, OFFER_CLEAR,
        SIDE_IN, SIDE_OUT, SINCE, OVER, CONDITION, ORDER_ID, CODE_ID,
    }

    /** [firm] is the share that is left when the strongest single sign is taken away: one word must not decide alone. */
    class View(val kind: MessageKind, val share: Float, private val shares: FloatArray, val firm: Float) {
        operator fun get(kind: MessageKind): Float = KINDS.indexOf(kind).let { if (it < 0) 0f else shares[it] }

        fun unsure(): View = View(kind, share, shares, 0f)
        /** The words of the message say that it is [other]. */
        fun to(other: MessageKind): View = View(other, share, shares, firm)

        /** The same view when [kind] cannot be right: the second best kind, with its own small share. [not] cannot be right either. */
        fun next(not: MessageKind = kind): View = shares.indices.filter { KINDS[it] != kind && KINDS[it] != not }.maxBy { shares[it] }.let { View(KINDS[it], shares[it], shares, 0f) }
    }

    fun judge(m: Message, r: Readings): View = judge(expand(signs(m, r)))

    fun judge(active: IntArray): View {
        val sums = FloatArray(KINDS.size)
        for (i in active) for (k in sums.indices) sums[k] += weights[i][k]
        val top = sums.max()
        var total = 0f
        for (k in sums.indices) { sums[k] = exp(sums[k] - top); total += sums[k] }
        for (k in sums.indices) sums[k] /= total
        val best = sums.indices.maxBy { sums[it] }
        var most = 0f
        for (i in active) {
            val without = without(i, best)
            var others = 0f
            for (k in sums.indices) if (k != best) others += sums[k] * without[k]
            most = maxOf(most, others)
        }
        return View(KINDS[best], sums[best], sums, minOf(sums[best], sums[best] / (sums[best] + most)))
    }

    /** By how much each kind gains on [best] when sign [i] is taken away. */
    private fun without(i: Int, best: Int): FloatArray {
        val at = i * KINDS.size + best
        return gains[at] ?: FloatArray(KINDS.size) { exp(weights[i][best] - weights[i][it]) }.also { gains[at] = it }
    }
    private val gains = AtomicReferenceArray<FloatArray>(weights.size * KINDS.size)

    /** The phrase that speaks most for [kind], for "why". */
    fun evidence(m: Message, kind: MessageKind): String? {
        val k = KINDS.indexOf(kind)
        var most = 0.1f
        var first: Hit? = null
        for (tag in LISTED) if (weights[tag.ordinal][k] > most && m.has(tag)) { most = weights[tag.ordinal][k]; first = m.hits.first(tag) }
        return first?.let { m.text.substring(it.start, it.end) }
    }

    companion object {
        val KINDS = listOf(MessageKind.OTP, MessageKind.TRANSACTION, MessageKind.BILL, MessageKind.ORDER, MessageKind.TRAVEL, MessageKind.APPOINTMENT, MessageKind.SERVICE, MessageKind.OFFER)
        private val TAGS = Tag.entries.size
        /** Lists that say something about the kind; chat words, months and shop names do not. */
        private val LISTS = Tag.entries.filterNot { it.name.startsWith("CHAT_") || it.name.startsWith("UNIT_") || it.name.startsWith("CODE_") || it.name.startsWith("TYPE_") || it in setOf(Tag.MONTH, Tag.WEEKDAY, Tag.RELATIVE, Tag.OCLOCK, Tag.NOON, Tag.BRAND_NAME, Tag.SHOP) }.toSet()

        private val LISTED = LISTS.toTypedArray()

        private val PAIRS: List<Pair<Int, Int>> = buildList {
            fun pair(a: Int, vararg b: Tag) = b.forEach { add(a to it.ordinal) }
            fun sign(s: Sign) = TAGS * 2 + s.ordinal
            val money = arrayOf(Tag.MEAN_IN, Tag.MEAN_OUT, Tag.MEAN_BACK, Tag.MEAN_ASK, Tag.MEAN_FAIL, Tag.MEAN_FUTURE, Tag.MEAN_BILL, Tag.MEAN_PAYBY, Tag.MEAN_GOODS, Tag.MEAN_NOTICE, Tag.MEAN_MOVED, Tag.MEAN_VEHICLE, Tag.MEAN_CARE, Tag.MEAN_FETCH, Tag.MEAN_STATION, Tag.MEAN_COD, Tag.MEAN_POLICY)
            pair(sign(Sign.AMOUNT), *money)
            pair(sign(Sign.ACCOUNT), *money)
            add(sign(Sign.AMOUNT) to sign(Sign.ACCOUNT)); add(sign(Sign.AMOUNT) to sign(Sign.DATE)); add(sign(Sign.DATE) to sign(Sign.CLOCK))
            pair(Tag.MEAN_MONEY.ordinal, Tag.MEAN_IN, Tag.MEAN_OUT, Tag.MEAN_BACK, Tag.MEAN_ASK, Tag.MEAN_FAIL, Tag.MEAN_FUTURE, Tag.MEAN_PAYBY)
            pair(Tag.MEAN_GOODS.ordinal, Tag.MEAN_SENT, Tag.MEAN_DOOR, Tag.MEAN_FETCH, Tag.MEAN_FAIL, Tag.MEAN_BACK, Tag.MEAN_MOVED, Tag.MEAN_MONEY)
            pair(Tag.MEAN_VEHICLE.ordinal, Tag.MEAN_STATION, Tag.MEAN_GO, Tag.MEAN_LATE, Tag.MEAN_MOVED, Tag.MEAN_HELPER, Tag.MEAN_SLOT)
            pair(Tag.MEAN_STATION.ordinal, Tag.MEAN_GO, Tag.MEAN_LATE, Tag.MEAN_SLOT, Tag.MEAN_MONEY)
            pair(Tag.MEAN_CARE.ordinal, Tag.MEAN_SLOT, Tag.MEAN_MOVED, Tag.MEAN_GOODS, Tag.MEAN_BILL)
            pair(Tag.MEAN_HELPER.ordinal, Tag.MEAN_SLOT, Tag.MEAN_MOVED, Tag.MEAN_BILL, Tag.MEAN_NOTICE)
            pair(Tag.MEAN_POLICY.ordinal, Tag.MEAN_MONEY, Tag.MEAN_IN, Tag.MEAN_OUT, Tag.MEAN_NOTICE, Tag.MEAN_BILL)
            pair(Tag.MEAN_BACK.ordinal, Tag.TXN_LATER, Tag.MEAN_STATION, Tag.MEAN_FETCH)
            pair(Tag.MEAN_BILL.ordinal, Tag.MEAN_PAYBY, Tag.MEAN_NOTICE, Tag.MEAN_OUT)
            for (s in listOf(Sign.SINCE, Sign.OVER, Sign.CONDITION)) {
                add(sign(s) to sign(Sign.AMOUNT))
                pair(sign(s), Tag.MEAN_IN, Tag.MEAN_OUT, Tag.MEAN_NOTICE, Tag.MEAN_POLICY, Tag.MEAN_PAYBY, Tag.MEAN_BILL)
            }
            add(sign(Sign.SINCE) to sign(Sign.CONDITION)); add(sign(Sign.OVER) to sign(Sign.CONDITION)); add(sign(Sign.SINCE) to sign(Sign.OVER))
            for (s in listOf(Sign.SIDE_IN, Sign.SIDE_OUT)) pair(sign(s), Tag.MEAN_NOTICE, Tag.MEAN_POLICY, Tag.MEAN_BILL, Tag.MEAN_GOODS)
            pair(sign(Sign.CODE_ID), Tag.MEAN_SENT, Tag.MEAN_GOODS, Tag.MEAN_DOOR, Tag.MEAN_FETCH, Tag.MEAN_IN, Tag.MEAN_OUT, Tag.MEAN_NOTICE, Tag.MEAN_CARE)
            for (s in listOf(Sign.AMOUNT, Sign.LATER, Sign.ACCOUNT)) add(sign(Sign.CODE_ID) to sign(s))
            pair(sign(Sign.AMOUNT), Tag.MEAN_SWAP, Tag.MEAN_SENT, Tag.MEAN_DOOR)
            pair(Tag.MEAN_SWAP.ordinal, Tag.MEAN_GOODS, Tag.MEAN_SENT, Tag.MEAN_OUT, Tag.MEAN_IN, Tag.MEAN_NOTICE)
            for (s in listOf(Sign.SIDE_IN, Sign.SIDE_OUT)) pair(sign(s), Tag.MEAN_VEHICLE, Tag.MEAN_STATION, Tag.MEAN_SENT)
            add(sign(Sign.ORDER_ID) to sign(Sign.AMOUNT)); pair(sign(Sign.ORDER_ID), Tag.MEAN_BILL, Tag.MEAN_BACK, Tag.MEAN_OUT)
            for (s in listOf(Sign.CLOCK, Sign.DATE)) pair(sign(s), Tag.MEAN_CARE, Tag.MEAN_HELPER, Tag.MEAN_SLOT, Tag.MEAN_VEHICLE, Tag.MEAN_STATION, Tag.MEAN_NOTICE, Tag.MEAN_PAYBY, Tag.MEAN_GOODS)
        }
        private val PAIR_A = IntArray(PAIRS.size) { PAIRS[it].first }
        private val PAIR_B = IntArray(PAIRS.size) { PAIRS[it].second }
        val BASE = TAGS * 2 + Sign.entries.size
        val SIZE = BASE + PAIRS.size

        fun name(i: Int): String = when {
            i < TAGS -> Tag.entries[i].name
            i < TAGS * 2 -> Tag.entries[i - TAGS].name + "*2"
            i < BASE -> "=" + Sign.entries[i - TAGS * 2].name
            else -> PAIRS[i - BASE].let { name(it.first) + "&" + name(it.second) }
        }

        /** Adds the pairs of signs that stand together. */
        fun expand(base: BooleanArray): IntArray {
            val out = IntArray(SIZE)
            var n = 0
            for (i in 0 until BASE) if (base[i]) out[n++] = i
            for (i in PAIR_A.indices) if (base[PAIR_A[i]] && base[PAIR_B[i]]) out[n++] = BASE + i
            return out.copyOf(n)
        }

        fun signs(m: Message, r: Readings): BooleanArray {
            val on = BooleanArray(BASE)
            for (tag in LISTED) {
                val n = m.count(tag)
                if (n > 0) on[tag.ordinal] = true
                if (n > 1) on[TAGS + tag.ordinal] = true
            }
            fun set(s: Sign, value: Boolean) { on[TAGS * 2 + s.ordinal] = value }
            val today = m.time.received.toLocalDate()
            set(Sign.ALWAYS, true)
            set(Sign.AMOUNT, m.amounts.isNotEmpty()); set(Sign.AMOUNTS, m.amounts.size > 1)
            set(Sign.ACCOUNT, m.has(Tag.TXN_ACCOUNT) || masked.containsMatchIn(m.f))
            set(Sign.RAIL_NUMBER, railNumber.containsMatchIn(m.f)); set(Sign.FLIGHT_NUMBER, flightNumber.containsMatchIn(m.f) || anyFlight.findAllInText(m.f).any { it.groupValues[1] !in NOT_FLIGHTS })
            set(Sign.CODE_ID, codeId.findAllInText(m.f).any { it.groupValues[1] !in NOT_CODES })
            set(Sign.LONG_NUMBER, longNumber.containsMatchIn(m.f)); set(Sign.PLATE, plate.containsMatchIn(m.f)); set(Sign.LOOSE_CODE, looseCode.containsMatchIn(m.f))
            set(Sign.DATE, m.time.dates.isNotEmpty()); set(Sign.TODAY, m.time.dates.any { it.date == today }); set(Sign.LATER, m.time.dates.any { it.date.isAfter(today) })
            set(Sign.CLOCK, m.time.times.isNotEmpty() || m.has(Tag.DAYPART))
            set(Sign.LINK, m.links.isNotEmpty()); set(Sign.PERCENT, '%' in m.low); set(Sign.PHONE, m.hasPhone)
            set(Sign.SHORT, m.length < 60); set(Sign.LONG, m.length > 160)
            set(Sign.NO_ENDING, !m.sender.isRegistered); set(Sign.GOVERNMENT, m.sender.info.suffix == SenderSuffix.GOVERNMENT || m.sender.sectorIs("gov"))
            set(Sign.FROM_BANK, m.sender.sectorIs("bank", "card", "wallet", "invest")); set(Sign.FROM_BILLER, m.sender.sectorIs("power", "gas", "water", "insurance", "loan", "card", "broadband", "dth"))
            set(Sign.FROM_SHIPPER, m.sender.sectorIs("courier", "shop", "food", "grocery")); set(Sign.FROM_TRAVEL, m.sender.sectorIs("rail", "air", "bus", "cab", "metro", "travel", "hotel"))
            set(Sign.FROM_CARE, m.sender.sectorIs("health", "auto", "service", "film")); set(Sign.FROM_TELECOM, m.sender.sectorIs("telecom", "broadband", "dth"))
            set(Sign.READ_PAYMENT, r.payment != null); set(Sign.SURE_PAYMENT, r.payment != null && r.payment.confidence >= 0.88f)
            set(Sign.READ_BILL, r.bill != null); set(Sign.SURE_BILL, r.bill != null && r.bill.confidence >= 0.88f)
            set(Sign.READ_TRIP, r.trip != null); set(Sign.SURE_TRIP, r.trip != null && r.trip.confidence >= 0.88f)
            set(Sign.READ_EVENT, r.event != null); set(Sign.SURE_EVENT, r.event != null && r.event.confidence >= 0.88f)
            set(Sign.READ_PARCEL, r.parcel != null); set(Sign.SURE_PARCEL, r.parcel != null && r.parcel.confidence >= 0.88f)
            set(Sign.CODE_SIGNIN, r.otp?.use == Use.SIGN_IN); set(Sign.CODE_DELIVERY, r.otp?.use == Use.DELIVERY); set(Sign.CODE_RIDE, r.otp?.use == Use.RIDE)
            set(Sign.CODE_VISIT, r.otp?.use == Use.VISIT); set(Sign.CODE_STRONG, r.otp != null && r.otp.score >= 9)
            set(Sign.CLUE_OTP, r.clue?.kind == MessageKind.OTP); set(Sign.CLUE_ORDER, r.clue?.kind == MessageKind.ORDER); set(Sign.CLUE_TRAVEL, r.clue?.kind == MessageKind.TRAVEL)
            set(Sign.CLUE_EVENT, r.clue?.kind == MessageKind.APPOINTMENT); set(Sign.CLUE_SERVICE, r.clue?.kind == MessageKind.SERVICE)
            set(Sign.OFFER_SOME, r.offerScore >= 2); set(Sign.OFFER_CLEAR, r.offerScore >= 4)
            set(Sign.SIDE_IN, m.side?.let { it.into && !it.outOf } == true); set(Sign.SIDE_OUT, m.side?.outOf == true)
            set(Sign.SINCE, m.time.dates.any { sinceAfter.containsMatchIn(m.f, m.after(it.end, 14)) || sinceBefore.containsMatchIn(m.f, m.before(it.start, 24)) })
            set(Sign.OVER, over.containsMatchIn(m.f)); set(Sign.CONDITION, condition.containsMatchIn(m.f))
            set(Sign.ORDER_ID, m.hits.all(Tag.ORDER_WORD).any { orderId.containsMatchIn(m.f, m.after(it.end, 28)) })
            return on
        }

        private fun folded(pattern: String) = Rx(pattern, fold = true)
        /** "From 1 February", said with an ending or a small word: a rule that starts. */
        private val sinceAfter = folded("""^ ?(?:,? ?\d{4} ?)?(?:तारीख |ता\. ?)?(?:से(?= )|पासून|देखि|થી(?= )|থেকে|হতে|(?:ৰ )?পৰা|ਤੋਂ|முதல்|(?:నుండి|నుంచి)|ರಿಂದ|ಯಿಂದ|മുതൽ|(?:ରୁ|ଠାରୁ)|سے(?= )|se\b|pasun\b|onwards|itibaren|'?d[ae]n itibaren)""")
        private val sinceBefore = folded("""(?:\b(?:from|since|w\.?e\.?f\.?|effective|starting|beginning|as of|with effect|ab|ab dem|a partir de|a partir del|à partir du|a partire dal|dal|vanaf|mulai|od|od dnia|desde el|from the)|من|اعتبارا من) $""")
        /** "More than 3 times", "above ₹10,000": a limit in a rule. */
        private val over = folded("""से (?:ज्यादा|अधिक|ऊपर|कम)|पेक्षा कमी|થી (?:ઓછું|ઓછી|ઓછા)|র কম|ের কম|ਤੋਂ ਘੱਟ|க்குக் (?:கீழ்|குறை)|క(?:ంటే|న్నా) త|ಕ್ಕಿಂತ ಕಡಿಮೆ|ൽ (?:കുറഞ്ഞ|താഴെ)|\b(?:below|less than|under|se kam|peksha kami|menos de|moins de|weniger als|kurang dari)\b|पेक्षा (?:जास्त|अधिक)|થી (?:વધુ|વધારે|ઉપર)|ের বেশি|এর বেশি|র বেশি|তকৈ বেছি|ਤੋਂ (?:ਵੱਧ|ਜ਼ਿਆਦਾ|ਉੱਪਰ)|க்கு (?:மேல்|மேற்பட்ட)|(?:కంటే ఎక్కువ|మించి|దాటి)|ಕ್ಕಿಂತ (?:ಹೆಚ್ಚು|ಮೇಲ್ಪಟ್ಟ)|ൽ കൂടുതൽ|ന് മുകളിൽ|ରୁ ଅଧିକ|سے زیادہ|\b(?:more than|above|beyond|over|exceeding|exceeds?|after the first|se (?:zyada|jyada|adhik|upar)|peksha jast|más de|plus de|mehr als|mais de|più di|meer dan|lebih dari|powyżej|fazla)\b""")
        /** "If you ...", which many languages say with an ending of the verb. */
        private val condition = folded("""ने पर|नेपर|ने से|ोने पर|ल्यास|लेल्या|यदि|अगर|जर |વા પર|જો |શો તો|লে(?= )|যদি|(?:ਨ|ਣ) (?:'ਤੇ|ਉੱਤੇ|ਤੇ)|ਜੇ |ால்(?= )|స్తే|ిస్తే|ితే|ದರೆ|ಿದರೆ|ച്ചാൽ|ിയാൽ|ുമ്പോൾ|ଲେ(?= )|اگر|نے پر|إذا|\b(?:if|when you|on every|for every|for each|per|karne par|nikalne par|bharne par|kelyas|agar|jar|si|wenn|falls|jika|jeśli|eğer|bounce hone par|hone par|rahne par)\b""")
        private val orderId = Rx("""^(?: ?(?:no|number|id|नंबर|क्रमांक|નંબર|எண்|నంబర్|নম্বর|নং|ಸಂಖ್ಯೆ|നമ്പർ|ਨੰਬਰ))?[ .:#(-]{0,4}(?=[a-z0-9-]*\d{2})[a-z0-9]+(?:-[a-z0-9]+)*""")
        /** "KT5533", "ZS7719203": the number that a shop or a courier gives to one thing. */
        private val codeId = Rx("""(?<![A-Za-z0-9/@-])([A-Z]{2,4})-?\d{4,12}(?![A-Za-z0-9%])""")
        private val NOT_CODES = setOf("XX", "XXX", "XXXX", "RS", "INR", "UPI", "UTR", "RRN", "PNR", "TXN", "REF", "IMPS", "NEFT", "RTGS", "USD", "EUR", "GBP", "AED", "WL", "AC", "OTP", "TAN", "ISD", "EXT")
        private val anyFlight = Rx("""(?<![A-Za-z0-9/])([A-Z][A-Z0-9]) \d{3,4}(?![A-Za-z0-9%.,/-]\d|[A-Za-z0-9])""")
        private val NOT_FLIGHTS = setOf("RS", "NO", "AC", "ID", "TO", "AT", "ON", "BY", "PM", "AM", "UP", "IN", "OF", "OR", "IS", "RM", "KD", "CD", "WL", "XX", "DR", "CR", "MH", "KA", "DL", "GJ", "UP", "TN", "KL", "TS", "AP", "WB", "RJ", "HR", "PB", "HP", "MP", "GA", "SR", "RO", "FD", "RD")
        private val masked = Rx("""(?<![a-z0-9])[x*]{1,8}[ -]?\d{3,4}(?!\d)|\ba/?c\b""")
        private val railNumber = Rx("""(?<![\d.,₹x*/-])(?<!rs )(?<!rs\. )[0-2]\d{4}(?![.,/-]?\d)(?! ?/-)""")
        private val flightNumber = Rx("""(?<![a-z0-9])(?:6e|ai|ix|qp|sg|uk|9i|s5|ek|ey|qr|sq|z8)[ -]?\d{2,4}(?![a-z0-9])""")
        private val longNumber = Rx("""(?<![\d₹])\d{8,14}(?!\d)""")
        private val plate = Rx("""(?<![a-z0-9])[a-z]{2}[ -]?\d{1,2}[ -]?[a-z]{1,3}[ -]?\d{4}(?!\d)""")
        private val looseCode = Rx("""(?<![\d.,₹x*/:-])\d{4,8}(?![\d%]|[.,/:-]\d)""")
    }
}
