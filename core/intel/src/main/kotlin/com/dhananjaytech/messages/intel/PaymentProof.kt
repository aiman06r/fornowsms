package com.dhananjaytech.messages.intel

/**
 * Asks one question about a payment that [TransactionReader] found: did this amount move? Only the sentence with the
 * amount counts, and one thing it says about the state of the money ("not debited", "on hold", "is left in your wallet",
 * "please deposit") is stronger than a verb such as "credited". A wrong payment is worse than a missed one.
 */
internal object PaymentProof {
    enum class Verdict { MOVED, FAILED, WAITING, COMING, NONE }

    /**
     * [done]: the sentence has a finished verb for money that moved. [clear]: it also names an account: "Rs 500 debited
     * from A/c XX12".
     */
    class Found(val verdict: Verdict, val done: Boolean, val clear: Boolean)

    fun read(m: Message, event: Amount, incoming: Boolean): Found {
        val range = AccountSide.sentence(m, event.start, event.end)
        val from = range.first
        val to = range.last + 1
        val part = m.low.substring(from, to)
        val lead = m.low.substring(from, event.start)
        val tail = m.low.substring(event.end, to)
        val moves = moves(m, from, to)
        val used = CARD_USED.containsMatchIn(m.f, lead)
        val done = used || isDone(m, part)
        val over = done || moves.isNotEmpty() && ENDED.isIn(m.f, part)

        val verdict = when {
            CONDITION.isIn(m.f, lead) || ADVICE.containsMatchIn(m.f, lead) -> Verdict.NONE
            isDenied(m, part) || !(incoming && done) && others(m, from, to).any { moves(m, it.first, it.last + 1).isNotEmpty() && isDenied(m, it.text(m)) && !isBack(m, from, to) } -> Verdict.FAILED
            ATTEMPT.containsMatchIn(m.f, lead) -> Verdict.FAILED
            CANCELLED.isIn(m.f, tail) && !isBack(m, from, to) && !done -> Verdict.FAILED
            HELD.isIn(m.f, part) || TAKEN_IN.containsMatchIn(m.f, lead) -> Verdict.WAITING
            ACCEPT.isIn(m.f, tail) || !done && isBack(m, from, to) && SOON.isIn(m.f, m.low) -> Verdict.WAITING
            AVAILABLE_BEFORE.isIn(m.f, lead.takeLast(80)) || AVAILABLE_AFTER.isIn(m.f, tail) -> Verdict.NONE
            !done && (POLITE.isIn(m.f, lead) && !over || asks(m, moves, event, from, to)) -> Verdict.WAITING
            !done && GOING_ON.isIn(m.f, part) -> Verdict.WAITING
            !done && WILL.containsMatchIn(m.f, part) || !over && WILL_LOCAL.isIn(m.f, part.takeLast(60)) || MANDATE.containsMatchIn(m.f, part) && !TAKEN.containsMatchIn(m.f, part) -> Verdict.COMING
            CONVERT.containsMatchIn(m.f, part) && !TAKEN.containsMatchIn(m.f, part) || !done && (LURE.containsMatchIn(m.f, lead) || MAY.containsMatchIn(m.f, part) || SPEND.containsMatchIn(m.f, lead) && REWARD.containsMatchIn(m.f, tail)) || !done && WORTH.isIn(m.f, lead.takeLast(60)) || APPROVED.containsMatchIn(m.f, part) && !TAKEN.containsMatchIn(m.f, part) -> Verdict.NONE
            moves.isEmpty() && rests(m, event, part, lead, tail) -> Verdict.NONE
            else -> Verdict.MOVED
        }
        val moved = verdict == Verdict.MOVED && (used || moves.isNotEmpty())
        return Found(verdict, moved && over, moved && over && (used || OWN_ACCOUNT.containsMatchIn(m.f, part)))
    }

    /** The sentence tells of something that is over, and does not deny it. */
    fun isOver(m: Message, event: Amount): Boolean {
        val r = AccountSide.sentence(m, event.start, event.end)
        val part = m.low.substring(r.first, r.last + 1)
        return (isDone(m, part) || ENDED.isIn(m.f, part)) && !isDenied(m, part)
    }

    /** "Has been debited", but not "once the account is debited". */
    private fun isDone(m: Message, part: String) = DONE.all(m.f, part).any { !NOT_YET.containsMatchIn(m.f, part.substring(maxOf(0, it.range.first - 24), it.range.first)) }

    /** "Not debited", "नहीं निकले", "வரவில்லை". "If you did not do this" and "Not you?" say nothing about the money. */
    private fun isDenied(m: Message, part: String): Boolean {
        if (part.endsWith('?')) return false
        val no = NOT_MOVED.find(m.f, part)?.takeIf { NO_WORDS.any(part::contains) } ?: DENIAL.find(m.f, part) ?: return false
        return !IF_NOT.isIn(m.f, part) && !BY_YOU.isIn(m.f, part.substring(maxOf(0, no.range.first - 30), no.range.first))
    }

    private fun isBack(m: Message, from: Int, to: Int) = m.hits.all(Tag.TXN_REFUND).any { it.start >= from && it.end <= to } || m.hits.all(Tag.MEAN_BACK).any { it.start >= from && it.end <= to }

    /** Words for money that moves, without "credit" in "credit limit" and without the ones that also describe a balance. */
    private fun moves(m: Message, from: Int, to: Int): List<Hit> {
        val nouns = CREDIT_NOUN.all(m.f, m.low.substring(from, to)).map { from + it.range.first..from + it.range.last }.toList()
        return MOVES.flatMap { m.hits.all(it) }.filter { h -> h.start >= from && h.end <= to && nouns.none { h.start in it } && m.low.substring(h.start, h.end) !in STANDS }
    }

    /** A request in the words after or before the amount: "please deposit ₹3,200", "₹3,200 जमा करें". */
    private fun asks(m: Message, moves: List<Hit>, event: Amount, from: Int, to: Int): Boolean {
        val lead = m.low.substring(from, event.start)
        if (PLEASE.isIn(m.f, lead)) return true
        val ask = DO_IT.find(m.f, m.low.substring(event.end, to)) ?: return false
        val at = event.end + ask.range.first
        return moves.none { it.start >= event.end && it.end <= at } && m.amounts.none { it.start > event.end && it.end <= at }
    }

    /** Nothing moves in this sentence, and it says what is there: a balance, a limit, a deposit or a bill. */
    private fun rests(m: Message, event: Amount, part: String, lead: String, tail: String): Boolean {
        val next = m.amounts.firstOrNull { it.start >= event.end }?.start ?: Int.MAX_VALUE
        // "Rs 900 at Cafe Nova, Avl Lmt Rs 5,000": the word belongs to the next amount.
        fun own(r: Cue) = r.isIn(m.f, lead) || r.find(m.f, tail)?.let { event.end + it.range.last + 24 < next } == true
        return THERE.isIn(m.f, tail) || YOU_HAVE.containsMatchIn(m.f, lead) || own(LIMIT) || own(STOCK) || own(DUE) ||
            m.hits.all(Tag.TXN_BALANCE).any { it.start >= event.start - lead.length && it.end <= event.start || it.start >= event.end && it.end <= event.end + tail.length && it.end + 24 < next }
    }

    private class Part(val first: Int, val last: Int) { fun text(m: Message) = m.low.substring(first, last + 1) }

    /** The other sentences of the message. */
    private fun others(m: Message, from: Int, to: Int): List<Part> {
        val out = ArrayList<Part>(4)
        var i = 0
        while (i < m.low.length && out.size < 8) {
            val r = AccountSide.sentence(m, i, i)
            if (r.isEmpty()) { i++; continue }
            val end = minOf(m.low.length - 1, r.last + 1)
            if (r.first >= to || r.last < from) out += Part(r.first, end)
            i = r.last + 2
        }
        return out
    }

    /** [local] holds the wordings that need a letter of an app language. An English sentence does not pay for them. */
    private class Cue(latin: String?, local: String?) {
        private val latin = latin?.let(::folded)
        private val local = local?.let(::folded)

        fun isIn(f: Folded, s: String) = latin?.containsMatchIn(f, s) == true || local != null && local.containsMatchIn(f, s) && isLocal(s)
        fun all(f: Folded, s: String): Sequence<MatchResult> = (latin?.findAll(f, s) ?: emptySequence()) + (if (local != null && local.openIn(f) && isLocal(s)) local.findAll(f, s) else emptySequence())
        fun find(f: Folded, s: String): MatchResult? {
            val a = latin?.find(f, s)
            val b = local?.find(f, s)?.takeIf { isLocal(s) }
            return if (a == null || b != null && b.range.first < a.range.first) b else a
        }

        private fun isLocal(s: String) = s.any { it in '\u0600'..'\u0DFF' }
        private fun folded(pattern: String) = Rx(pattern, fold = true)
    }

    private const val END = """(?=[ .,;:!।)-]|$)"""
    private val MOVES = arrayOf(Tag.TXN_DEBIT, Tag.TXN_CREDIT, Tag.TXN_REFUND, Tag.TXN_CASHBACK, Tag.MEAN_IN, Tag.MEAN_OUT, Tag.MEAN_BACK)
    /** Words of the lists that also tell what is there. */
    private val STANDS = setOf("is in your", "are in your", "new balance", "is available in", "is available in your", "ready to spend", "is ready to spend", "wallet now holds", "used for", "deposit", "permanent", "increased by", "matured", "statement", "towards", "cr", "dr", "sitting in", "dispute", "payout")

    /** "Thank you for using your card XX8802 for INR 1875 at Landmark": the card paid, though no verb says it. */
    val CARD_USED = Rx("""\b(?:thank you|thanks) for (?:using|the use of)\b[^!?\n]{0,50}\bcard\b[^!?\n]{0,50}\b(?:for|of|worth) $""")
    private val DONE = Cue("""\b(?:has been|have been|is|was|been|successfully|just|got|stands) (?:successfully )?(?:debited|credited|deducted|paid|withdrawn|spent|transferred|received|refunded|reversed|deposited|charged|sent|added|loaded)\b|\b(?:debited|credited|deducted|withdrawn|reversed|refunded|spent|deposited)\b|\b(?:sent|paid|received)\b(?= (?:rs|inr|₹|to |from |via |by |in |at |on |using |towards |for )|[: ]+(?:rs|inr|₹))|\b(?:kat|cut|nikal|mil|aa|jama ho|jama kar|bhej|debit ho|credit ho|nikaal|kaat) ?(?:gay[aei]|di?y[ae]|liy[ae])\b""", """(?:जमा|डेबिट|क्रेडिट|कट|काट|निकाल|भेज|मिल|खर्च|चुका|अदा|वापस)[^ ]* (?:हुए|हुआ|हुई|हो ग|कर दि|किए ग|किया ग|की ग|गए|गया|गई|दि[एय]|लिए|झाल|केल|करण्यात आल|गेल)""")
    private val NOT_YET = Rx("""\b(?:will|shall|would|to|should|may|can|cannot|not|never|no) (?:be |get |yet |been |have been |auto-?)*$|\b(?:once|when|until|till|before|if|unless)\b[^.]{0,24}$""")
    /** An own account with a number or "your account"; a card says nothing, because its bill is paid the same way. */
    private val OWN_ACCOUNT = Rx("""\b(?:a/?c|acc?t|account|khat[ae]|wallet)\b|वॉलेट|વૉલેટ|વોલેટ|ਵਾਲਿਟ|வாலட்|వాలెట్|ওয়ালেট|ವಾಲೆಟ್|വാലറ്റ|खात|ખાત|ਖਾਤ|கணக்க|ఖాతా|অ্যাকাউন্ট|ಖಾತೆ|അക്കൗണ്ട""")
    private val TAKEN = Rx("""\b(?:debited|deducted|withdrawn|credited|disbursed|paid|charged|recovered|collected)\b""")

    private const val MOVED_WORD = """(?:debited|credited|deducted|dispensed|disbursed|paid|charged|completed|processed|transferred|received|sent|successful|withdrawn|made|refunded|taken|honou?red|cleared|deposited|settled|go through|gone through|complete|process|debit|credit|collect|move[d]?|left|approved|authori[sz]ed|accepted|permitted|allowed)"""
    /** Each wording of [NOT_MOVED] has one of these. */
    private val NO_WORDS = arrayOf("no", "never", "n't", "unable", "nah")
    private val NOT_MOVED = Cue("""\b(?:not|never|nothing|no (?:amount|money|cash|debit)|(?:is|was|has|have|could|did|were|does)n't|unable to|cannot|can't)\b(?: (?:yet|been|be|get|got|was|is|has|have|successfully|the|your|amount|money|any)){0,4} $MOVED_WORD\b|\bnahi?n?\b(?: \w+)? ?\b(?:nik[a]?l|kat|hu[aie]|ho |gay|aay|mil|pahunch|jama|debit|credit|bhej)|\b(?:nik[a]?l|kat|debit|credit|jama|transfer|pahunch|zal|jhal|aal|gel|mil)\w* (?:\w+ )?nahi""", null)
    /** The languages say it with a word after the verb, or with an ending of the verb. */
    private val DENIAL = Cue(null, """(?:^| )(?:नहीं|नाहीत?|નથી|નહીં|નહિ|ਨਹੀਂ|نہیں)$END|[^ ]*(?:வில்லை|లేదు|లేవు|ായില്ല|ിയില്ല|ട്ടില്ല|ന്നില്ല|ಿಲ್ಲ|ಲಿಲ್ಲ|হয়নি|যায়নি|েনি|য়নি|েরোয়নি)$END|(?:^| )(?:হয় নি|হোৱা নাই|না হওয়ায়)$END""")
    private val IF_NOT = Cue("""\b(?:if|agar|jar|unless|otherwise)\b|\bnahi?n? (?:\w+ ){1,2}(?:toh?|tar)\b""", """यदि|अगर|जर | तो(?: |,|$)| तर(?: |,|$)|જો | તો |ਜੇ |ਜੇਕਰ|যদি|தால்|ெனில்|ட்டால்|కపోతే|అయితే|ಿದ್ದರೆ|ದರೆ|െങ്കിൽ|اگر""")
    /** "आपने नहीं किया": the user did not do it. */
    private val BY_YOU = Cue("""\b(?:by you|you (?:did|have|had)?|aapne|tumhi|authori[sz]ed)\b""", """आपने|तुम्ही|તમે|ਤੁਸੀਂ|நீங்கள்|మీరు|আপনি|ನೀವು|നിങ്ങൾ(?= )""")
    private val CANCELLED = Cue("""\b(?:cancell?ed|stopped|revoked|expired|lapsed|reject(?:ed)?|refused|withheld|voided|aborted|cancel ho|cancel kar|radd)\b""", """रद्द|રદ|ਰੱਦ|ரத்து|రద్దు|বাতিল|ರದ್ದು|റദ്ദ|प्रत्याख्य|প্রত্যাখ্যা|নাকচ|ನಿರಾಕರಿಸ|ਨਕਾਰ|નકાર|नकार|நிராகரி|తిరస్కర|നിരസി""")
    private val HELD = Cue("""\bunder (?:review|dispute|investigation|verification|scrutiny)\b|\b(?:on|under) hold\b|\bhold (?:placed|of|for)\b|\bawaiting (?:settlement|confirmation|clearance|clearing|approval|bank|response)|\bqueued?\b|\byet to (?:be|arrive|reach|receive|get|come|clear)|\bfor (?:collection|clearing|clearance)\b|\bsent for clearing|\b(?:after|subject to|pending) (?:clearing|clearance|realisation|realization)|\bnot yet\b|\b(?:is|are|been|kept) (?:blocked|earmarked|reserved|frozen)\b|\blien\b|\bbeing (?:processed|verified|checked|reversed|reviewed)\b|\bwill be (?:retried|re-?tried|re-?presented|released|unblocked)\b""", """कतार में|रांगेत|કતારમાં|ਕਤਾਰ|வரிசையில்|క్యూలో|সারিতে|ಸರದಿಯಲ್ಲಿ|ക്യൂവിൽ""")
    /** "We have received your dispute for INR 3,299": what was received is no money. */
    private val TAKEN_IN = Rx("""\b(?:received|registered|logged|accepted|got) (?:your |the |a |an )?(?:\w+ ){0,2}(?:dispute|request|complaint|claim|application|cheque|instruction|query)\b(?! (?:cleared|credited))|\brequest (?:of|for) $""")
    private val GOING_ON = Cue("""\b(?:pending|in process|in progress|processing|await(?:ing|ed)|initiated|under process|ruka hai|atka hai|atka hua)\b|\b(?:started|approved|raised|accepted|begun) (?:your |the |a )?refund|\brefund\b.{0,50}\b(?:started|approved|raised|accepted|on its way|under way|manzoor|shuru|approve)\b""", """प्रोसेस (?:में|हो रह)|प्रोसेसिंग|प्रक्रिया में|प्रक्रियेत|प्रोसेसमध्ये|પ્રોસેસ(?:માં|િંગ)|પ્રક્રિયામાં|ਪ੍ਰੋਸੈਸ|ਪ੍ਰਕਿਰਿਆ|செயலாக்கத்தில்|செயல்பாட்டில்|பரிசீலனையில்|ప్రాసెస్‌?లో|ప్రాసెసింగ్|ప్రక్రియలో|প্রসেস|প্রক্রিয়া|ಪ್ರಕ್ರಿಯೆಯಲ್ಲಿ|ಪ್ರೊಸೆಸ್|ಪ್ರೋಸೆಸ್|പ്രോസസ്|പ്രക്രിയയിൽ""")
    private val WILL = Rx("""\b(?:will|shall|would|going to|about to|due to) (?:be |get |auto-?)?(?:auto-? ?)?(?:debited|deducted|charged|credited|refunded|reversed|paid|collected|taken|recovered|transferred|sent|processed|reflect|go out|renew|added)\b|\bto be (?:debited|deducted|charged|credited|refunded|paid|collected)\b""")
    /** The last word of the sentence tells of the future: "जाएगी", "કપાશે", "হবে". */
    private val WILL_LOCAL = Cue("""(?:[^ ]*(?:एगा|एगी|एंगे|एंगी|ेगा|ेगी|ेंगे|होगा|होगी|होंगे|ईल|तील|णार|શે|ੇਗਾ|ੇਗੀ|ਣਗੇ|ਵੇਗਾ|ਵੇਗੀ|ப்படும்|தாகும்|తుంది|తాయి|నుంది|బడును|বে|বেন|ುತ್ತದೆ|ಲಿದೆ|ುವುದು|െടും|ക്കും|യും)|[a-z]+(?:ega|egi|enge|aega|aegi|hoga|hogi|honge))(?: ?-? ?[a-z]{2,12})?[ .]*$""", null)
    private val SOON = Cue("""\b(?:dikheg|aayeg|ayeg|mileg|pahunch(?:eg|\w* jayeg)|aa jayeg|jama hog)""", """दिखेग|आएग|मिलेग|जाएंगे|मिळेल|मिळतील|येईल|येतील|દેખાશે|આવશે|મળશે|ਆਵੇਗ|ਮਿਲੇਗ|ਆਉਣਗੇ|வரும்|கிடைக்கும்|వస్తుంది|వస్తాయి|అందుతుంది|আসবে|পাবেন|ಬರುತ್ತದೆ|ಸಿಗುತ್ತದೆ|വരും|ലഭിക്കും""")
    private val ATTEMPT = Rx("""\b(?:attempt(?:ed|s)?|tried|trying)\b (?:to |of |for |a )?|\bblocked (?:an?|the|your|this)\b""")
    private val ACCEPT = Cue("""\b(?:approve|accept|manzoor|manjoor) (?:karen|karein|kare|karo|kijiye|kara)\b""", """(?:स्वीकार|स्वीकृत|मंजूर|मंज़ूर|अप्रूव|मान्य|મંજૂર|ਮਨਜ਼ੂਰ|ਮੰਜ਼ੂਰ) (?:करें|कीजिए|करा|કરો|ਕਰੋ)$END|(?:പുതുക്കുക|അംഗീകരിക്കുക|ಅನುಮೋದಿಸಿ|అంగీకరించండి|ఆమోదించండి|অনুমোদন করুন|মঞ্জুর করুন|ஒப்புதல் அளிக்கவும்)$END""")
    private val MANDATE = Rx("""\b(?:e-?mandate|mandate|autopay|auto pay|standing instruction|nach registration)\b.{0,90}\b(?:created|registered|set up|setup|approved|activated|active|modified|updated|revoked|paused|resumed|successful|successfully|confirmed|accepted)\b|\b(?:created|registered|set up|approved|activated|modified|revoked|paused)\b.{0,40}\b(?:mandate|autopay)\b""")
    private val CONVERT = Rx("""\bconvert(?:ed|ing)?\b|\binto (?:\d+ )?(?:easy |no cost )?(?:emis?|instal?lments)\b""")
    private val LURE = Rx("""\b(?:get|win|earn|avail|claim|unlock|enjoy|save|voucher|coupon|eligible for|up ?to|flat|chance to|offer of|worth|minimum of|min)(?: \w+){0,3} $""")
    private val MAY = Rx("""\b(?:can|may|could|might) (?:now )?(?:be|get) (?:instantly )?(?:credited|debited|added|paid|split|transferred|charged|withdrawn)\b""")
    private val SPEND = Rx("""^ ?(?:[a-z ]{0,20}[:!,-] ?)?(?:spend|shop|transact|recharge|pay|use|add|invest|book|order)\b""")
    private val REWARD = Rx("""\b(?:get|earn|win|avail|cashback|reward|off|free)\b""")
    /** "Deposit account value ₹41,015": the price of what is there. */
    private val WORTH = Cue("""(?:\b(?:value|valuation|worth)|मूल्य|किंमत|कीमत|મૂલ્ય|કિંમત|ਕੀਮਤ|ਮੁੱਲ|மதிப்பு|విలువ|মূল্য|ಮೌಲ್ಯ|മൂല്യം)[^ ]*(?: (?:is|of|now|today|hai))? ?:? ?$""", null)
    private const val READY = """(?:available|उपलब्ध|ઉપલબ્ધ|ਉਪਲਬਧ|கிடைக்கும்|అందుబాటు|లభ్య|উপলব্ধ|তোলা যাবে|ಲಭ್ಯ|ലഭ്യ|uplabdh)"""
    private val AVAILABLE_BEFORE = Cue("""$READY[^ ]*(?: (?:to (?:spend|withdraw)|for (?:withdrawal|spending)|on card|cash|नकद|नगद|रोख|રોકડ|राशि|रक्कम|રકમ|रकम|funds?|amount|is))*[ :-]*$""", null)
    private val AVAILABLE_AFTER = Cue("""^ ?(?:is |are |अभी |सध्या |હાલ |only )?$READY""", null)
    private val POLITE = Cue(null, """कृपया|कृपा करून|કૃપા|ਕਿਰਪਾ|தயவு|దయచేసి|অনুগ্রহ|দয়া করে|ದಯವಿಟ್ಟು|ദയവായി|ଦୟାକରି|براہ کرم""")
    /** The verb is finished; the languages say it with a small word or an ending. */
    private val ENDED = Cue("""\b(?:kata|kaata|kate|kaate|kati|kaati|dale|daale|dala|bheje|bheja|gaye|gaya|gayi|hue|hua|hui|diye|diya|liye|liya|aaye|aaya|aayi|mile|mili|mila|zale|zala|jhale|kele|kela|aale|gele)$END""", """(?:हुए|हुआ|हुई|गए|गया|गई|गये|दिए|दिये|दिया|लिए|लिया|आए|आया|मिले|मिली|वसूली|काटा|काटे|चुकाए|लौटे|निकले|झाला|झाली|झाले|केला|केली|केले|आला|आली|आले|गेला|गेली|गेले|दिले|मिळाली|मिळाले|भरले|वाढले|वळते|હતા|ગયા|ગઈ|ગયો|ગયું|કર્યા|કર્યો|કરી|થયા|થયો|થયું|થઈ|આવ્યા|આવી|મળ્યા|આપ્યા|કાપ્યો|કાપી|કાપ્યા|મોકલ્યા|વસૂલ્યો|ਗਏ|ਗਿਆ|ਗਈ|ਹੋਏ|ਹੋਇਆ|ਹੋਈ|ਦਿੱਤੇ|ਦਿੱਤਾ|ਮਿਲੇ|ਆਏ|ਕੱਟੇ|ਲਏ)$END|(?:ட்டது|டுள்ளது|டுள்ளன|ந்தது|ந்தன|த்தது|ன்றது|த்தீர்கள்|த்தீர்|த்தனர்|ீர்கள்)$END|(?:బడింది|బడ్డాయి|బడినది|ాయి|ింది|ారు|ైంది|యింది|యాయి)$END|(?:য়েছে|েছে|েছেন|লেন|ল|লো)$END|(?:ಗಿದೆ|ದಿದೆ|ದಿವೆ|ಗಿವೆ|ಯಿತು|ಿದರು|ಿದಿರಿ|ಿದ್ದೀರಿ|ಿತು|ಂತು|ದ್ದಾರೆ|ಟ್ಟಿರಿ)$END|(?:ട്ടുണ്ട്|ച്ചു|യി|ന്നു|ക്കി|കി|ത്തു|ട്ടു|ഞ്ഞു)$END""")
    private val APPROVED = Rx("""\b(?:loan|limit|credit line|overdraft|card)\b.{0,60}\b(?:approved|sanctioned|eligible|enhanced|increased|raised|revised|offered|available)\b""")

    private val CONDITION = Cue("""\b(?:if|in case|agar|jar|whenever|every time)\b""", """(?:^| )(?:यदि|अगर|जर|જો|ਜੇ|ਜੇਕਰ|যদি|اگر) """)
    private val ADVICE = Rx("""\b(?:never|do not|don't|beware|fraudsters?|scam(?:mers)?|fake|example|e\.g)\b""")
    private val PLEASE = Cue("""\b(?:please|kindly|pls|plz|kripya|request you to|requested to|need to|have to|must|remember to)(?: \w+){0,3} (?:pay|deposit|transfer|remit|send|approve|add|clear|recharge|maintain|keep|submit)\b|^ ?(?:[a-z ]{0,14}[:,-] ?)?(?:pay|deposit|transfer|remit|send|approve|add|recharge with|maintain|keep) (?:a |the |your |min(?:imum)? |balance |of |amount )*$""", null)
    private val DO_IT = Cue("""\b(?:jama|pay|bhugtan|transfer|deposit|payment|bharna|ada|recharge) (?:karen|karein|kare|karo|kijiye|kijie|kara|kar den|kar dein|karave)\b|\b(?:bharen|bharein|bharo|bhara|bhejen|bhejein|bhejo|pathva)\b""", """(?:जमा|भुगतान|अदा|ट्रांसफर|पेमेंट|रिचार्ज|स्वीकृत|स्वीकार|मंजूर|भरणा) (?:करें|कराएं|करवाएं|कराइए|करना है|कीजिए|कर दें|करा|करावे|करावी|करावा)$END|(?:^| )(?:भरें|भरिए|भरा|कराएं|करवाएं|भरावे|भरावी|भेजें|पाठवा|चुकाएं|द्या|ભરો|ચૂકવો|મોકલો|ਭਰੋ|ਭੇਜੋ)$END|(?:જમા|ચુકવણી|ટ્રાન્સફર|પેમેન્ટ|અદા|રિચાર્જ) (?:કરો|કરાવો|કરી દો|કરશો)$END|(?:ਜਮ੍ਹਾਂ?|ਜਮਾ|ਅਦਾ|ਭੁਗਤਾਨ|ਟ੍ਰਾਂਸਫਰ) (?:ਕਰੋ|ਕਰਵਾਓ|ਕਰ ਦਿਓ)$END|[^ ]*(?:செலுத்தவும்|செலுத்துங்கள்|கட்டவும்|கட்டுங்கள்|அனுப்பவும்|அனுப்புங்கள்)$END|(?:జమ|చెల్లింపు|బదిలీ|డిపాజిట్|పేమెంట్) చేయండి|(?:చెల్లించండి|కట్టండి|పంపండి)$END|(?:জমা|পরিশোধ|পেমেন্ট|ট্রান্সফার|প্রদান) (?:দিন|করুন)$END|(?:পাঠান|মেটান)$END|(?:ಜಮಾ|ಜಮೆ|ಪಾವತಿ|ವರ್ಗಾವಣೆ|ಡೆಪಾಸಿಟ್) ಮಾಡಿ$END|(?:ಪಾವತಿಸಿ|ಕಟ್ಟಿ|ಕಳುಹಿಸಿ)$END|(?:അടയ്ക്കുക|അടയ്ക്കൂ|അടക്കുക|നിക്ഷേപിക്കുക|നിക്ഷേപിക്കൂ|അയയ്ക്കുക|അയക്കൂ)$END""")

    private val CREDIT_NOUN = Cue("""(?:credit|debit|क्रेडिट|डेबिट|ક્રેડિટ|ડેબિટ|ਕ੍ਰੈਡਿਟ|ਡੈਬਿਟ|கிரெடிட்|டெபிட்|క్రెడిట్|డెబిట్|ক্রেডিট|ডেবিট|ಕ್ರೆಡಿಟ್|ಡೆಬಿಟ್|ക്രെഡിറ്റ്|ഡെബിറ്റ്|கடன்) ?(?:card|limit|line|score|कार्ड|सीमा|मर्यादा|लिमिट|કાર્ડ|મર્યાદા|લિમિટ|ਕਾਰਡ|ਸੀਮਾ|ਲਿਮਿਟ|கார்டு|கார்ட்|வரம்பு|லிமிட்|కార్డ|పరిమితి|లిమిట్|কার্ড|সীমা|লিমিট|ಕಾರ್ಡ|ಮಿತಿ|ಲಿಮಿಟ್|കാർഡ|പരിധി|ലിമിറ്റ്)""", null)
    private val LIMIT = Cue("""\b(?:limit|lmt)\b""", """सीमा|लिमिट|मर्यादा|મર્યાદા|લિમિટ|ਸੀਮਾ|ਲਿਮਿਟ|வரம்பு|லிமிட்|పరిమితి|లిమిట్|সীমা|লিমিট|ಮಿತಿ|ಲಿಮಿಟ್|പരിധി|ലിമിറ്റ്""")
    private val STOCK = Cue("""\b(?:unbilled|principal|portfolio|holdings?|current value|maturity (?:value|amount)|value today|funds in your|savings goal|available (?:for|to)|left (?:in|on|for)|remaining|bacha|bache|bachi|baaki|baki|shesh|pade hain|shillak|urle|urla)\b""", """बचे |बचा |बाकी|शेष|शिल्लक|उरले|બચ્યા|બાકી|ਬਚੇ|ਬਾਕੀ|மீதம்|மீதி|మిగిలి|বাকি|অবশিষ্ট|ಉಳಿದ|ಉಳಿಕೆ|ബാക്കി|ബാക്കിയുണ്ട്""")
    private val DUE = Cue("""\b(?:due|payable|overdue|outstanding|premium of|bill of)\b""", null)
    private val YOU_HAVE = Rx("""\b(?:you(?:'ve| have| still have)|there is|there are|now have|now has|holds|contains)(?: (?:only|just|got|a balance of|about|over))?  ?$|\b(?:balance|bal)\b[^.]{0,60}\b(?:is|was|stands at|at|:) $""")
    /** "₹641 है", "₹641 உள்ளது": the amount is there. */
    private val THERE = Cue("""^ ?(?:(?:only|hi|ही|फक्त|केवल|मात्र|જ|ਹੀ|மட்டுமே|మాత్రమే|মাত্র|ಮಾತ್ರ|മാത്രമേ|രൂപ|रुपये|रुपए|રૂપિયા|টাকা|ரூபாய்|రూపాయలు|ರೂಪಾಯಿ|ਰੁਪਏ) ?)?(?:हैं|है|आहेत|आहे|છે|ਹਨ|ਹੈ|உள்ளது|உள்ளன|இருக்கிறது|உண்டு|ఉన్నాయి|ఉంది|ఉన్నవి|আছে|রয়েছে|ಇದೆ|ಇವೆ|ಉಂಟು|ഉണ്ട്|ഉള്ളത്|ہیں|ہے|hain?|ahet?|aahet?|chhe|che|(?:is |are )?(?:left|remaining|available|there|in your))$END""", null)
}
