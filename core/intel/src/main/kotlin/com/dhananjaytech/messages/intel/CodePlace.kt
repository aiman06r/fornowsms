package com.dhananjaytech.messages.intel

/**
 * Finds a code by its place in the sentence, without a word such as "OTP": the reader is told to enter the number, the
 * number stands behind its purpose ("Aadhaar check: 660142"), or it does something ("4418 lets you in"). The words are
 * in the lists [code.*] of signals.txt. Points are on the scale of [OtpReader]: 6 is a code, 12 a clear one.
 */
internal object CodePlace {
    /** [sure]: the sentence asks for this number and also says what it is for. */
    class Found(val score: Int, val sure: Boolean)

    private val NONE = Found(0, false)

    /** "Order 5512", "customer ID 90412287", "send BAL to 56161", "4 pieces": the number has another job. */
    fun isOther(m: Message, start: Int, end: Int): Boolean {
        for (h in m.hits.all(Tag.CODE_NOT)) if (h.end <= start && start - h.end <= 40 && labels(m, h.end, start)) return !aimBetween(m, h, start) && !isPurpose(m, h, start)
        val lead = m.before(start, 32)
        return SENT_TO.containsMatchIn(m.f, m.after(end, 12)) || CONTACT.containsMatchIn(m.f, lead) && !(lead.endsWith(" to ") && m.tagAfter(Tag.CODE_AFTER, end, 3) != null)
    }

    /** The rest of a word and small words such as "number" and "is" may stand between a label and its number. */
    private fun labels(m: Message, from: Int, to: Int): Boolean {
        var i = from
        while (i < to && m.low[i].isSpacedLetter()) i++
        val between = m.low.substring(i, to)
        // "... your account. Code: 852460" starts anew after the dot.
        return LINK.matches(between) && !NEW_START.containsMatchIn(between)
    }

    /** "Card verification number 482913": the words after "card" say that it is a code. */
    private fun aimBetween(m: Message, label: Hit, start: Int) = m.hits.all(Tag.CODE_AIM).any { it.start >= label.end && it.end <= start }
    /** "Password request: 827164" names the purpose; "your request 827164" is the number of the request. */
    private fun isPurpose(m: Message, label: Hit, start: Int) = m.low.startsWith("request", label.start) && m.low.startsWith(":", label.end) && aimBefore(m, label.start, 12)
    private fun aimBefore(m: Message, start: Int, reach: Int) = (m.hits.all(Tag.CODE_AIM) + m.hits.all(Tag.CODE_ONCE)).any { it.end <= start && start - it.end <= reach }

    fun read(m: Message, start: Int, end: Int): Found {
        if (NAMED.containsMatchIn(m.f, m.before(start, 32)) && !aimBefore(m, start, 32)) return NONE
        val from = sentenceStart(m, start)
        val to = sentenceEnd(m, end)
        val aims = m.hits.all(Tag.CODE_AIM)
        val aim = aims.any { it.end > from && it.start < to } || aims.any { it.end > from - 70 && it.start < to + 70 }
        val once = m.hits.all(Tag.CODE_ONCE).any { it.end > from - 40 && it.start < to + 40 }
        val secret = (m.hits.all(Tag.CODE_SECRET) + m.hits.all(Tag.OTP_WARN) + m.hits.all(Tag.CLUE_SECRET)).any { it.start < to + 90 }
        val limit = m.has(Tag.OTP_VALID, Tag.UNIT_MINUTE, Tag.UNIT_SECOND)
        val alone = from == start && end == to
        var form = 0
        var asked = false

        val before = m.low.substring(from, start)
        val after = m.low.substring(end, to)
        // "Enter 730418", "type in the number 5093".
        for (h in m.hits.all(Tag.CODE_BEFORE)) if (h.start >= from && h.end <= start && FILLER.matches(m.low.substring(h.end, start))) { form = maxOf(form, 7); asked = true }
        // "Sign in with 377210", "prove it is you using 508316".
        if (aim && WITH.containsMatchIn(m.f, before)) { form = maxOf(form, 8); asked = true }
        // "640182 भरें", "173596 ஐ உள்ளிடவும்", "यह अंक लिखें: 760431".
        for (h in m.hits.all(Tag.CODE_AFTER)) {
            if (h.start >= end && h.start < to && h.start - end <= 45 && m.low.substring(end, h.start).none { it.isDigit() || it == ',' || it == ';' }) { form = maxOf(form, if (h.start - end <= 20) 7 else 6); asked = true }
            if (h.end <= start && h.start >= from && COLON.containsMatchIn(m.f, m.low.substring(h.end, start))) { form = maxOf(form, 7); asked = true }
        }
        // "539617 দিন", "806925 ఇవ్వండి": "give" is also said about parcels and money, so it needs a purpose or six digits.
        if (aim || end - start == 6 && !m.low.startsWith("000", end - 3)) for (h in m.hits.all(Tag.CODE_GIVE)) if (h.start >= end && h.start < to && h.start - end <= 8) { form = maxOf(form, 7); asked = true }
        // "750942 से ... पक्का करें".
        if (aim && BY.containsMatchIn(m.f, after)) { form = maxOf(form, 7); asked = true }
        // "991307. Type this to add a nominee", "Your number is 5518. Tap it in".
        if (m.hits.all(Tag.CODE_IT).any { it.start >= to && it.start - to <= 4 || it.start >= from && it.end <= start && COLON.containsMatchIn(m.f, before) || it.start >= end && it.start - end <= 4 }) { form = maxOf(form, 7); asked = true }
        // "7726 will let you in", "482615 is the number for ...", "609473 to add Meera".
        val does = m.hits.all(Tag.CODE_DOES).any { it.start - end in 0..2 }
        if (does || IS_CODE.containsMatchIn(m.f, after)) form = maxOf(form, 8)
        if (IS_WHAT.containsMatchIn(m.f, after)) form = maxOf(form, if (aim || ASKED.containsMatchIn(m.f, after)) 8 else 5)
        if (FOR.containsMatchIn(m.f, after) && aims.any { it.start >= end && it.start - end <= 30 }) form = maxOf(form, 8)
        // "Mobile number check: 273695", "Kartio login 825139", "आधार जाँच के लिए 208357".
        val over = BOOKED.containsMatchIn(m.f, before) || m.has(Tag.SEAT_WORD, Tag.TRIP_PNR)
        val closed = after.isBlank() || CLOSED.containsMatchIn(m.f, after)
        if (closed && !over && aims.any { it.start >= from && it.end <= start && start - it.end <= 28 && m.low.substring(it.end, start).none { c -> c == ',' || c.isDigit() } }) form = maxOf(form, 7)
        if (m.hits.all(Tag.CODE_ONCE).any { it.end <= start && it.start >= from && start - it.end <= 30 || it.start >= end && it.start - end <= 24 && it.start < to }) form = maxOf(form, 7)
        if (secret && (COLON.containsMatchIn(m.f, before) || alone) && closed) form = maxOf(form, 7)
        // "Approve login? 126684".
        if (alone && !over && aimBefore(m, start, 40)) form = maxOf(form, 7)
        // "Your login number is 158926", "to go on, your number is 492036", "740391 ही आपका लॉगिन नंबर है".
        if (!over && (closed || BE.containsMatchIn(m.f, after)) && YOURS.containsMatchIn(m.f, before) && aimBefore(m, start, if (before.endsWith("your number is ")) 90 else 24)) form = maxOf(form, 8)
        if (aims.any { it.start >= end && it.start - end <= 24 && it.end < to && THEN_NUMBER.containsMatchIn(m.f, m.low.substring(it.end, to)) && m.low.substring(end, it.start).none { c -> c == ',' || c.isDigit() } }) form = maxOf(form, 8)
        if (form == 0) return NONE
        return Found(form + (if (aim) 2 else 0) + (if (once) 1 else 0) + (if (secret) 1 else 0) + (if (limit) 1 else 0), form >= 7 && (aim || once || does || secret && asked || asked && end - start == 6))
    }

    /** A dot inside "Rs. 500" or "4.30" does not end a sentence. */
    private fun ends(m: Message, i: Int) = when (m.low[i]) {
        '!', '?', '\n', '\u0964' -> true
        '.' -> !(m.low.getOrNull(i + 1)?.isDigit() ?: false) && !(i >= 2 && m.low.startsWith("rs", i - 2)) && !(i >= 2 && m.low.startsWith("no", i - 2) && (i == 2 || m.low[i - 3] == ' '))
        else -> false
    }

    fun sentenceStart(m: Message, at: Int): Int { var i = at; while (i > 0 && !ends(m, i - 1)) i--; while (i < at && m.low[i] in " <>#\"'(*-") i++; return i }
    fun sentenceEnd(m: Message, at: Int): Int { var i = at; while (i < m.low.length && !ends(m, i)) i++; return i }

    private fun folded(pattern: String) = Rx(pattern, fold = true)
    private const val NUMBER = """(?:no|nos|num|number|numbers|id|नंबर|नम्बर|क्रमांक|संख्या|नं|નંબર|ક્રમાંક|સંખ્યા|নম্বর|নং|সংখ্যা|ਨੰਬਰ|எண்|నంబర్|సంఖ్య|నెంబర్|ಸಂಖ್ಯೆ|ನಂಬರ್|നമ്പർ|സംഖ്യ|നമ്പര്)"""
    private const val IS = """(?:is|are|hai|ahe|to|with|at|near|in|on|#|है|आहे|છે|ਹੈ)"""
    private val LINK = folded("""^[ :.#=()-]*(?:(?:$NUMBER|code)[^ :.#\d]{0,6}[ :.#=()-]*)?(?:$IS[ :.#=()-]*){0,2}(?:[a-z]{2,4}[ -]?)?$""")
    /** "Consumer number 20931177": a number with a name of its own. "Your number" and "this number" have none. */
    private val NAMED = folded("""(?<!your|this|the|aapka|yeh|ye|आपका|यह|तुमचा|हा|તમારો|આ|আপনার|এই|ਤੁਹਾਡਾ|ਇਹ|உங்கள்|இந்த|మీ|ఈ|ನಿಮ್ಮ|ಈ|നിങ്ങളുടെ|ഈ|in|digit|following|mobile) $NUMBER[^ :.#\d]{0,6}[ :.#=-]{0,3}$""")
    private val SENT_TO = folded("""^ ?(?:पर|वर|પર|নম্বরে|নং-এ|'ਤੇ|ਤੇ|க்கு|కు|కి|ಗೆ|ലേക്ക്|par|pe|var)(?=[ .,।]|$)""")
    private val CONTACT = Rx("""\b(?:call|dial|to|sms|ring|contact|reach us (?:on|at)|write to|whatsapp|from|ending|ends|over|above|below|up to|least|nearly|about|only|of|and|or|than|hrs?|worth|win|x|id|train|trn|year|last|upto|before|after|car|cab|on) ?:?$""")
    private val FILLER = Rx("""^[ :"'(-]{0,3}(?:(?:the|this|these|in|number|numbers|code|pin|digits?|figures?|following|below|four|six|on|one|time|one-time|password|passcode|4|6|\d-digit)[ :"'(-]{1,3}){0,5}$""")
    private val WITH = folded("""(?:\b(?:with|using|by entering|by typing|by|via|through|entering|typing)(?: (?:the|this))?(?: (?:number|code|digits))?) ["'(]?$""")
    private val COLON = Rx("""(?::| -|=) ?["'(]?$|^ ?["'(]?$""")
    private val BY = folded("""^ ?(?:से |ने |द्वारे |વડે |થી |দিয়ে|দ্বারা |ਨਾਲ |மூலம்|கொண்டு|తో |ద్వారా |ಮೂಲಕ |ಇಂದ |ഉപയോഗിച്ച് |കൊണ്ട് |se )""")
    private val IS_WHAT = Rx("""^ ?(?:is|=|--?|:) ?(?:the |your |what |a |all |for |needed|required|asked)""")
    private val BE = folded("""^ ?(?:hai|ahe|है|आहे|છે|ਹੈ|ആണ്)(?=[ .,।]|$)""")
    private val THEN_NUMBER = folded("""^[^ .,\d]{0,6} (?:number|num|no|$NUMBER)""")
    /** "QX482P is your Steam guard code", but not "GLOW25 is your promo code". */
    private val IS_CODE = Rx("""^ ?(?:is|=|--?|:) ?(?:the|your) [^.!?\d]{0,24}?(?<!promo|coupon|offer|voucher|referral|invite|invitation|discount|branch|area|zip|pin|postal|gift|store) ?\b(?:code|passcode|password|pin)\b(?! code)""")
    private val NEW_START = Rx("""[.!?] .*(?:code|pin)""")
    private val ASKED = Rx("""^ ?(?:is|=|-|:) ?(?:what|the (?:number|code|figure|one))""")
    private val FOR = Rx("""^ ?(?:-|:|,)? ?(?:to|for|is for|- use this to|will) """)
    private val CLOSED = Rx("""^ ?(?:[.,;)]|-|"|$)""")
    /** "Seat confirm ho gayi: 12780" reports something that is over. */
    private val BOOKED = folded("""\b(?:ho ga|hui\b|hua\b|done\b|confirmed\b|booked\b|changed\b|verified\b)|हो ग|हुआ|हुई|झाल|થઈ ગ|થયુ|হয়েছে|হয়ে গ|ਹੋ ਗ|ਹੋਇਆ|விட்டது|பட்டது|అయ్యింది|అయింది|ಆಗಿದೆ|ಲಾಗಿದೆ|കഴിഞ്ഞു|യിട്ടുണ്ട്""")
    private val YOURS = folded("""$NUMBER[^ :.#\d]{0,6}(?: (?:is|hai))?[ :=-]{0,3}$|:[ ]?$""")
}
