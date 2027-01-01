package com.dhananjaytech.messages.intel

/**
 * A one-time code in the message, and what it is for. [sure]: its place in the sentence leaves no doubt. [clear] is false
 * when another number fits as well: the message is about a code, but no code may be shown.
 */
internal class OtpFound(val code: String, val start: Int, val end: Int, val score: Int, val use: Use, val sure: Boolean = false, val clear: Boolean = true) { enum class Use { SIGN_IN, DELIVERY, RIDE, VISIT } }

internal class OtpReader {
    // 482916, 482 916, 48-29-16, G-482916. Never part of a longer number, an amount or a masked account.
    private val digits = Rx("""(?<![A-Za-z0-9*@_])(?<![\d][.,/:-])(?:[A-Z]{1,3}-)?(\d{4,8}|\d{3}[ -]\d{3,4}|\d{2}[ -]\d{2}[ -]\d{2}|\d{4}[ -]\d{4}|\d(?: \d){3,7})(?![A-Za-z0-9@_*]|[.,/:-]\d| \d{3,4}(?!\d))""")
    private val letters = Rx("""(?<![A-Za-z0-9*@_./-])(?=[A-Z0-9]{0,7}\d)(?=[A-Z0-9]{0,7}[A-Z])[A-Z0-9]{4,8}(?![A-Za-z0-9@_*/])""")
    val badLead = Rx(
        """(?:order|ref|refno|reference|txn|trxn|transaction|ending|ending with|ending in|ends with|a/c|ac|acct|account|card|x|number|id|call|dial|train|trn|flight|pnr|awb|bill|consumer|policy|sms|pin code|pincode|version|ticket|invoice|booking|vehicle|car|cab|challan|application|registration|complaint|helpline|toll free|tollfree|on|coach|seat|screen|gate|flat|room|sector|plot|year|above|last|least|upto|over|to|from|before|after|tracking|shipment|ऑर्डर|रेफ|खाते|खाता|कार्ड)(?: no| number| id| code)?[ .:#-]{0,3}$"""
    )
    /** "अर्डर KT8812": the word "order" in other scripts, folded like the text. */
    val orderLead = Rx("""(?:ऑर्डर|ओर्डर|ઓર્ડર|অর্ডার|ਆਰਡਰ|ஆர்டர்|ఆర్డర్|ಆರ್ಡರ್|ഓർഡർ|ଅର୍ଡର|टिकट|तिकीट|ટિકિટ|টিকিট|ਟਿਕਟ|டிக்கெட்|టికెట్|ಟಿಕೆಟ್|ടിക്കറ്റ്|पॉलिसी|file|connection|case|policy|folio|plate|plate ends|ends)[ .:#-]{0,3}$""", fold = true)
    private val join = Rx("""^[\s:=-]*(?:is|are|:|-|=|hai|ahe|है|आहे|છે|ਹੈ|हा|no|no\.|number|code|for|to)?[\s:=-]*$""")

    fun read(m: Message): OtpFound? {
        machine(m)?.let { return it }
        if (!digits.open(m.f) && !letters.open(m.f)) return null
        val strong = m.hits.all(Tag.OTP_WORD).filterNot { isWarning(m, it) }
        val weak = m.hits.all(Tag.OTP_CODE).filterNot { isWarning(m, it) || it.isOther(m) || m.hits.all(Tag.CODE_NOT).any { n -> n.start < it.end && it.start < n.end } }
        val evidence = (if (m.has(Tag.OTP_WARN)) 1 else 0) + (if (m.has(Tag.OTP_VALID)) 1 else 0) +
            (if (m.has(Tag.PURPOSE_LOGIN, Tag.PURPOSE_VERIFY, Tag.PURPOSE_SIGNUP, Tag.PURPOSE_RESET, Tag.PURPOSE_KYC)) 1 else 0)
        var best: OtpFound? = null
        var second = 0
        val free = ArrayList<String>(2)
        fun consider(start: Int, end: Int, code: String, isPlain: Boolean) {
            if (isTaken(m, start, end) || isTime(m, end)) return
            var score = 0
            val lead = m.before(start, 24)
            for (w in strong) score = maxOf(score, near(m, w, start, end, 8))
            for (w in weak) score = maxOf(score, near(m, w, start, end, 5))
            for (w in m.hits.all(Tag.OTP_DELIVERY)) score = maxOf(score, near(m, w, start, end, 7))
            for (w in m.hits.all(Tag.OTP_RIDE)) score = maxOf(score, near(m, w, start, end, 6))
            if (ENTER_LEADS.any(lead::endsWith)) score = maxOf(score, 5)
            if (score > 0) score += evidence
            val other = CodePlace.isOther(m, start, end) && strong.none { start - it.end in 0..14 } && !afterCode(m, end)
            val place = if (other) null else CodePlace.read(m, start, end)
            if (!other) free += code
            if (place != null) score = maxOf(score, place.score)
            if (score == 0 || place?.sure != true && m.hits.all(Tag.HELPLINE).any { it.start == start && it.end == end }) return
            val bare = code.length
            if (isPlain) score += if (bare == 6) 2 else if (bare == 4) 1 else 0
            if (!isPlain) score -= 2
            if (bare == 4 && code.toIntOrNull()?.let { it in 1990..2099 } == true) score -= 3
            if (place?.sure != true && (badLead.containsMatchIn(m.f, lead) || orderLead.containsMatchIn(m.f, lead)) && strong.none { start - it.end in 0..14 } && !afterCode(m, end) || other) score -= 7
            // "5000 credited": a round number is rather an amount.
            if (code.endsWith("000") && place?.sure != true && strong.isEmpty()) score -= 4
            if (m.after(end, 12).trimStart().let { a -> UNITS.any { a.startsWith(it) } }) score -= 6
            val old = best
            if (old == null || score > old.score) {
                if (old != null && old.code != code) second = maxOf(second, old.score)
                best = OtpFound(code, start, end, score, OtpFound.Use.SIGN_IN, place?.sure == true && isPlain)
            } else if (old.code != code) second = maxOf(second, score)
        }
        for (d in digits.findAllInText(m.f)) consider(d.range.first, d.range.last + 1, d.groupValues[1].filter { it.isDigit() }, true)
        if ((best == null || best!!.score < NEEDED) && (strong.isNotEmpty() || m.has(Tag.CODE_BEFORE, Tag.CODE_AFTER, Tag.CODE_DOES, Tag.OTP_CODE))) for (d in letters.findAllInText(m.f)) {
            // "7PM" and "25DEC" are not codes.
            if (strong.any { d.range.first - it.end in 0..20 || it.start - d.range.last in 0..12 } || !COUPON.matches(d.value) && !m.has(Tag.OFFER_STRONG)) consider(d.range.first, d.range.last + 1, d.value, false)
        }
        val found = best ?: return null
        if (found.score < NEEDED) return null
        return OtpFound(found.code, found.start, found.end, found.score, use(m, found), found.sure, clear = (second < NEEDED || second < found.score - 1) && (found.sure || found.score >= 12 || free.none { it != found.code && it.length == found.code.length }))
    }

    /** Two forms that apps read by machine: "<#> ... 11 letters" of Android and "@site #482913" of browsers. */
    private fun machine(m: Message): OtpFound? {
        WEB.findInText(m.f)?.groups?.get(1)?.let { return OtpFound(it.value, it.range.first, it.range.last + 1, SURE, OtpFound.Use.SIGN_IN, sure = true) }
        if (!m.low.startsWith("<#>") && !m.low.startsWith("[#]")) return null
        val found = digits.findAllInText(m.f).filterNot { d -> CodePlace.isOther(m, d.range.first, d.range.last + 1) || m.amounts.any { it.start <= d.range.last && d.range.first < it.end } || isTime(m, d.range.last + 1) }.distinctBy { it.value }.toList()
        val one = found.singleOrNull() ?: return null
        return OtpFound(one.groupValues[1].filter { it.isDigit() }, one.range.first, one.range.last + 1, SURE, OtpFound.Use.SIGN_IN, sure = true)
    }

    /** True when some number could be a code: it is no amount, date, link, order number or the like. */
    fun hasFreeNumber(m: Message): Boolean = (digits.findAllInText(m.f) + letters.findAllInText(m.f)).any { !isTaken(m, it.range.first, it.range.last + 1) && !CodePlace.isOther(m, it.range.first, it.range.last + 1) }

    /** The number belongs to an amount ("5000 credited" too), a link, a date, a time or a free phone number. */
    fun isTaken(m: Message, start: Int, end: Int): Boolean =
        m.amounts.any { it.start < end && start < it.end } || m.links.any { it.start < end && start < it.end } || m.time.dates.any { !it.relative && it.start < end && start < it.end } ||
            m.time.times.any { it.exact && it.start < end && start < it.end } || TOLL_FREE.findAll(m.f).any { it.range.first < end && start <= it.range.last } || MOVED.containsMatchIn(m.f, m.after(end, 24))

    /** "Valid for 1800 seconds". */
    private fun isTime(m: Message, end: Int) = TIME.containsMatchIn(m.f, m.after(end, 12))

    private fun use(m: Message, found: OtpFound): OtpFound.Use {
        val order = m.has(Tag.ORDER_WORD, Tag.ORDER_OUT)
        val signIn = m.has(Tag.PURPOSE_LOGIN, Tag.PURPOSE_SIGNUP, Tag.PURPOSE_RESET, Tag.PURPOSE_KYC) || m.has(Tag.PURPOSE_VERIFY) && !order || found.sure && !m.has(Tag.CLUE_HANDOVER, Tag.OTP_DELIVERY, Tag.OTP_RIDE)
        // "Do not share with the delivery agent" is a warning, not a delivery code.
        val delivery = m.hits.all(Tag.OTP_DELIVERY).filterNot { signIn || warned(m, it, found) }
        if (m.has(Tag.EVENT_SERVICE) && !order && !signIn && (m.low.contains("happy code") || m.time.dates.isNotEmpty() && m.has(Tag.EVENT_BOOKED))) return OtpFound.Use.VISIT
        if (!signIn && (m.has(Tag.TRIP_CAB) && (m.has(Tag.OTP_RIDE) || PLATE.containsMatchIn(m.f)) || found.code.length == 4 && RIDE.containsMatchIn(m.f))) return OtpFound.Use.RIDE
        if (delivery.isNotEmpty() && (order || delivery.any { DELIVERY_WORDS.any(m.low.substring(it.start, it.end)::contains) })) return OtpFound.Use.DELIVERY
        if (!signIn && m.has(Tag.CLUE_HANDOVER)) return OtpFound.Use.DELIVERY
        if (m.sender.sectorIs("courier") && order && !signIn) return OtpFound.Use.DELIVERY
        if (m.has(Tag.ORDER_OUT) && order && found.code.length <= 6 && !signIn) return OtpFound.Use.DELIVERY
        return OtpFound.Use.SIGN_IN
    }

    private fun warned(m: Message, h: Hit, code: OtpFound): Boolean {
        val from = sentenceStart(m, h.start)
        val to = sentenceEnd(m, h.end)
        return code.start !in from until to && (m.hits.all(Tag.NEG) + m.hits.all(Tag.OTP_WARN)).any { it.start < to && from < it.end }
    }

    private fun sentenceStart(m: Message, at: Int): Int = m.low.lastIndexOfAny(STOPS, at - 1) + 1
    private fun sentenceEnd(m: Message, at: Int): Int = m.low.indexOfAny(STOPS, at).let { if (it < 0) m.low.length else it }

    private fun near(m: Message, w: Hit, start: Int, end: Int, base: Int): Int {
        if (w.start < end && start < w.end) return 0
        val gap = if (start >= w.end) start - w.end else w.start - end
        if (gap > 90) return base / 3
        val between = if (start >= w.end) m.low.substring(w.end, start) else m.low.substring(end, w.start)
        val direct = if (gap <= 12 && join.containsMatchIn(between)) 3 else if (start < w.start && gap <= 24 && between.trimStart().let { it.startsWith("is ") || it.startsWith("-") || it.startsWith("आपका") || it.startsWith("हा ") }) 3 else 0
        return base - gap / 20 + direct
    }

    private fun afterCode(m: Message, end: Int) = m.after(end, 30).let { it.contains(" is your") || it.contains("is the otp") || it.contains("is otp") || it.contains("is the code") }

    /** "Never share your OTP" and "we never ask for OTP" do not announce a code. */
    private fun isWarning(m: Message, w: Hit): Boolean {
        if (isIndic(m.low[w.start]) || m.has(Tag.CHAT_HINGLISH)) {
            val from = sentenceStart(m, w.start)
            val to = sentenceEnd(m, w.end)
            if ((m.hits.all(Tag.NEG) + m.hits.all(Tag.OTP_WARN)).any { it.start < to && from < it.end } && !CODE.containsMatchIn(m.f, m.low.substring(from, to))) return true
        }
        val lead = m.before(w.start, 40).substringAfterLast('.').substringAfterLast('\n')
        return (lead.contains("share") || lead.contains("disclose") || lead.contains("ask ") || lead.contains("asks ") || lead.contains("reveal")) && m.after(w.end, 12).none { it.isDigit() }
    }

    /** "promo code", "pin code", "qr code" and similar. */
    private fun Hit.isOther(m: Message): Boolean {
        val lead = m.before(start, 12)
        return OTHER_CODES.any { lead.trimEnd().endsWith(it) } || m.after(end, 4).startsWith(" of")
    }

    fun expiry(m: Message, code: OtpFound): Long? {
        fun number(hit: Hit): Int? {
            var i = hit.start
            while (i > 0 && (m.low[i - 1] == ' ' || m.low[i - 1] == '-')) i--
            var from = i
            while (from > 0 && m.low[from - 1] in '0'..'9' && i - from < 4) from--
            if (from < code.end && code.start < i) return null
            if (from < i) return m.low.substring(from, i).toIntOrNull()?.takeIf { it in 1..999 }
            return NUMBER_WORDS[m.low.substring(maxOf(0, i - 8), i).substringAfterLast(' ')]
        }
        val spans = listOf(Tag.UNIT_MINUTE to 60_000L, Tag.UNIT_SECOND to 1_000L, Tag.UNIT_HOUR to 3_600_000L)
        for ((tag, unit) in spans) for (hit in m.hits.all(tag)) number(hit)?.let { return m.input.receivedAt + it * unit }
        val valid = m.hits.all(Tag.OTP_VALID) + m.hits.all(Tag.OFFER_UNTIL)
        val clock = m.time.times.firstOrNull { t -> t.exact && valid.any { t.start - it.end in 0..24 } } ?: return null
        return m.time.moment(m.time.dates.firstOrNull { kotlin.math.abs(it.start - clock.end) < 24 || kotlin.math.abs(clock.start - it.end) < 24 }, clock)
    }

    /** What is to be paid with the code. A balance, a limit or an offer beside it is not. */
    fun amount(m: Message): Amount? = m.labels.first(Label.EVENT) ?: m.labels.first(Label.TOTAL_DUE)

    fun purpose(m: Message): String? {
        val amount = amount(m)
        val shop = amount?.let { a ->
            m.hits.all(Tag.SHOP).firstOrNull { it.start >= a.end && m.data.shops[it.value].name != null }?.let { m.data.shops[it.value].name }
                ?: AT.findInText(m.f, a.end)?.takeIf { it.range.first - a.end < 40 }?.let { Names.readAt(m.text, it.range.last + 1) }
        }
        return when {
            m.has(Tag.PURPOSE_BENEFICIARY) -> "Add payee"
            shop != null -> shop
            m.has(Tag.PURPOSE_RESET) -> if (m.low.contains("upi pin")) "UPI PIN reset" else "Password reset"
            amount != null && m.has(Tag.INSTR_NEFT, Tag.INSTR_IMPS, Tag.INSTR_RTGS) -> (if (m.has(Tag.INSTR_NEFT)) "NEFT" else if (m.has(Tag.INSTR_IMPS)) "IMPS" else "RTGS") + " transfer"
            amount != null || (m.has(Tag.PURPOSE_PAY) && !m.has(Tag.PURPOSE_LOGIN)) -> "Payment"
            m.has(Tag.PURPOSE_KYC) -> if (AADHAAR.any(m.low::contains)) "Aadhaar" else "KYC"
            m.has(Tag.PURPOSE_UPI) -> "UPI"
            m.has(Tag.PURPOSE_LOGIN) -> "Login"
            m.has(Tag.PURPOSE_SIGNUP) -> "Sign up"
            m.has(Tag.PURPOSE_VERIFY) -> "Verification"
            else -> null
        }
    }

    private companion object {
        const val NEEDED = 6
        const val SURE = 16
        val WEB = Rx("""(?:^|\n| )@[a-z0-9.-]+\.[a-z]{2,} #([A-Za-z0-9]{4,10})(?= ?@|\s*$)""")
        /** "GLOW25", "FEAST": a word that somebody chose. */
        val COUPON = Rx("""[A-Z]{3,}\d{1,3}""")
        val STOPS = charArrayOf('.', '!', '\n', '\u0964', '?')
        val CODE = Rx("""\d{4}|\d{3}[ -]\d{3}""")
        val ENTER_LEADS = listOf("use ", "enter ", "type ", "key in ", "type in ", "punch in ")
        val TOLL_FREE = Rx("""(?<!\d)1[89]00[ -]?\d{2,3}[ -]?\d{3,4}(?:[ -]?\d{2,4})?(?!\d)""")
        val PLATE = Rx("""(?<![a-z0-9])[a-z]{2}[ -]?\d{1,2}[ -]?[a-z]{1,3}[ -]?\d{4}(?!\d)""")
        val RIDE = Rx("""\b(?:your (?:driver|captain|ride|cab|auto|taxi)|(?:driver|captain|cab|taxi) (?:is|has|name|no))\b""")
        val AADHAAR = listOf("aadh", "आधार", "આધાર", "ஆதார்", "ఆధార్", "আধার", "ಆಧಾರ್", "ആധാര്", "ਆਧਾਰ")
        val AT = Rx("""\s(?:at|to|on|towards|with|@)\s(?=[A-Z])""")
        val UNITS = listOf("day", "min", "hour", "hrs", "gb", "mb", "km", "%", "point", "sms", "people", "seats", "times", "/-", "rs")
        val TIME = Rx("""^[ -]?(?:sec(?:s|onds?)?|min(?:s|utes?)?|h(?:ou)?rs?)\b""")
        /** "5000 credited" is an amount without its currency. */
        val MOVED = Rx("""^ ?(?:is |was |has been )?(?:credited|debited|received|paid|spent)\b""")
        val OTHER_CODES = listOf("promo", "coupon", "offer", "voucher", "pin", "qr", "ifsc", "referral", "invite", "discount", "zip", "area", "country", "bar", "dress", "station", "sharing", "postal", "using", "service", "error")
        val DELIVERY_WORDS = listOf("deliver", "courier", "rider", "door", "happy", "डिलि", "डिली", "ડિલિ", "டெலி", "డెలి", "ডেলি", "ಡೆಲಿ", "ഡെലി", "ਡਿਲੀ")
        val NUMBER_WORDS = mapOf("one" to 1, "two" to 2, "three" to 3, "five" to 5, "ten" to 10, "fifteen" to 15, "twenty" to 20, "thirty" to 30)
    }
}
