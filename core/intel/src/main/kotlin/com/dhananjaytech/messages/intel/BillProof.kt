package com.dhananjaytech.messages.intel

/**
 * Whether anybody asks the user for the money that [BillReader] found. "Bill", "EMI", "fee" or "recharge" with a date also
 * stand in offers, receipts and notices, and a reminder for those is worse than none.
 */
internal object BillProof {
    /** [ASKED]: money is owed, or something of the user's own ends. [OPEN]: nothing speaks for or against it. */
    enum class Verdict { ASKED, OPEN, OFFER, NOTICE }

    /** Money is owed. This beats every offer beside it: "Total due Rs 990. Pay with the app and earn points". */
    private val owed = Rx("""\bdue\b(?! to (?!be paid)| every|[^.!?\n]{0,14}\?)|\b(?:overdue|unpaid|outstanding|arrears|payable|bounced)\b|\byou owe\b|\blate (?:fee|payment|charges?|fine)\b|\bdisconnect|\bnot (?:yet |been |yet been )?(?:paid|cleared|received)\b|\bto be (?:paid|cleared)\b|\b(?:bill|dues|payment|amount|emi|fees?|rent|premium|maintenance|charges)\b[^.!?\n]{0,40}(?:(?:\brs\.?|₹|\binr) ?[\d.,]+[^.!?\n]{0,40})?\b(?:pending|still open|is open|baaki|baki)\b""")
    /** The same words with a "no", or about the next round. */
    private val notOwed = Rx("""\b(?:no|nothing|zero)\b[^.!?\n\d]{0,30}\b(?:dues?|payable|outstanding)\b|\b(?:next|agl[ai])\b[^.!?\n]{0,20}\bdue\b|\b(?:in|with) (?:the|your) (?:next )?bill (?:due|dated)\b""")
    /** "Your bill for December is Rs 1,220", "Pay your bill of Rs 990 by 30 Dec": this person's own bill. A cashback beside it changes nothing. */
    private val stated = Rx("""\b(?:your|ur|aapka|apka)\b(?! (?:last|next|previous))[^.!?\n]{0,40}\b(?:bill|invoice|statement|stmt)\b(?! (?:can|plan|payments?|above|over)\b)[^.!?\n]{0,30}(?:\bis (?:rs\.?|inr|₹)|\b(?:is|has been|is now) (?:ready|generated|here|out|due)\b|\b(?:rs\.? ?|inr ?|₹ ?)[\d.,]+ (?:hai|is (?:ready|generated|due))\b)|\b(?:your|ur)\b[^.!?\n]{0,40}\b(?:policy|insurance)\b[^.!?\n]{0,30}\b(?:expires|expiring|lapses|ends|will (?:expire|lapse|end)) (?:on|in|by|today|tomorrow)\b|\bpay\b[^.!?\n]{0,40}\bbill of (?:rs\.?|inr|₹) ?[\d.,]+ (?:by|before|on or before)\b""")
    /** "Your electricity bill: Rs 1,220". It is the user's own when a day to pay by stands in the message too, and no word of [lure] in between. */
    private val claimed = Rx("""(?:\b(?:bill|invoice|dues|challan)\b|\b(?:your|ur)\b[^.!?\n]{0,30}\b(?:premium|emi|rent|fees?|maintenance)\b)[^.!?\n]{0,40}?(?:\brs\.?|₹|\binr) ?\d[\d,]*(?:\.\d{1,2})?""")
    private val lure = Rx("""\b(?:get|win|save|earn|cashback|discount|flat|off|up ?to|above|over|more|only|just|from|starting|starts|at|can|payments?|convert)\b""")
    private val lureBefore = Rx("""\b(?:min(?:imum)?\.?|last|next|previous|any|every|on|one|first) (?:[a-z]+ )?$""")
    private val lureAfter = Rx("""^ ?(?:/-)? ?(?:or (?:more|above)|and (?:above|more)|\+|off\b|back\b|cashback|discount|per\b|a month|/|to (?:rs|₹|inr))""")
    private val payDay = Rx("""\b(?:pay|paid|payment|payable|clear|deposit|settle|remit|due|last (?:date|day))\b[^.!?\n]{0,30}\b(?:by|before|till|until|up ?to|on|date|is)\b[^.!?\n\d]{0,12}\d|\b(?:last|due) (?:date|day)\b[^.!?\n\d]{0,6}\d""")
    private val insured = Rx("""\b(?:your|ur)\b[^.!?\n]{0,40}\b(?:policy|insurance)\b[^.!?\n]{0,30}\b(?:expires|expiring|lapses|ends|will (?:expire|lapse|end)) (?:on|in|by)\b[\s\S]{0,60}\brenew(?:al)?\b[^.!?\n]{0,30}(?:\brs\b|₹|\binr\b)""")
    private val loan = Rx("""\bloan\b""")
    /** Words with which a company sells: loans, instalments for a new purchase, prizes, prices "from" and offers with an end. */
    private val sells = listOf(
        // A loan or a card that the user does not have yet, and a bill that can be turned into instalments.
        """\bpre-?\s?(?:approved|qualified|sanctioned)\b|\bno[- ]cost emi|\bemis? (?:starts?|starting|from|at|as low|only|just|sirf|options?)\b|\beasy emis?\b|\b(?:convert|pay|paid|split|change)\b[^.!?\n]{0,60}\b(?:into|to|in)\b[^.!?\n]{0,14}\bemis?\b|\bloan\b[^.!?\n]{0,40}\b(?:is ready|ready for|taiyar|offer|facility|approved|up to|upto|in \d+ (?:min|hour))|\b(?:instant|insta|top-?up|personal|gold) loan (?:of|up ?to|at|on|offer)\b|\b(?:get|avail|take|need|want)\b[^.!?\n]{0,30}\bloan\b|\bloan on your\b|\bbuy\b[^.!?\n]{0,30}\bpay later\b|\beligible for\b|\b(?:balance transfer|transfer (?:the |your )?balance)\b|\bprocessing fee waived\b|\b(?:nil|zero) processing fee\b""",
        // Prizes and points.
        """\b(?:cashback|coupons?|vouchers?|gift cards?|scratch cards?|reward points|lucky draw|contest|freebies|wallet cash)\b|\bchance to win\b|\bwin (?:a|an|gold|cash|big|assured|up ?to|rs|₹|prizes?|exciting)\b|\bpoints\b[^.!?\n]{0,30}\b(?:valid|expir\w*|earned|redeem|lapse)|\b(?:earned|redeem)\b[^.!?\n]{0,30}\b(?:points|worth)\b|\b(?:rs\.?|inr|₹) ?[\d,]+ back\b|\brefer (?:a|your) friend""",
        // Prices and offers with an end.
        """\b(?:from|starts? at|starting at|starts from|starting @|at just|at only|for just|for only) ?(?:rs\.?|inr|₹) ?\d|\boffer (?:valid|ends?|lapses|expires|till|closes|due|\d)|\b(?:limited|festival|festive|special|exclusive) (?:period|time|seats|offer|price)\b|\bnew plan launched\b|\bcloses? for sale\b|\brecharge\b[^.!?\n]{0,40}\b(?:and|&|to) get\b|\binvest (?:rs\b|₹|inr\b|just|only|from)|\b(?:credit )?limit can be (?:increased|raised|enhanced)\b|\bfee waiver\b|\bearly bird\b|\bpercent off\b|% (?:off|less|cheaper)\b|\b(?:zero|no|nil) down ?payment\b|\bpay (?:just|only) (?:rs\b|₹|inr\b)|\b(?:buy|get|own|grab)\b[^.!?\n]{0,70}(?:\bper month\b|/month\b|/mo\b|\ba month\b)|\bto register\b|\b(?:warranty|guarantee)\b[^.!?\n]{0,50}\b(?:ends?|expir\w*)\b|\bbuy (?:1|one) get\b|\bapply (?:now|today|by|in|on|karein)\b|\bjoin (?:now|today)\b|\bjoining fee\b|\benroll? (?:now|today|by|in|for)\b|\b(?:no|without) extra cost\b|\bgive (?:a|us a) missed call\b|\bsave (?:up ?to )?(?:rs|₹|inr|\d)|\b(?:sale (?:ends|is)|(?:mega|end|flash|big|festive|clearance) sale)\b|\b(?:switch|upgrade) to\b|\bbook (?:now|today|by)\b|\bshop now\b|\badmissions? (?:is |are )?open\b|\b(?:year[- ]end|great|best|hot|exciting) (?:deals?|offers?)\b|\bfee (?:rs\.? ?|₹ ?)?[\d,]* ?waived\b|\bnext (?:visit|purchase|order|recharge)\b|\bvisit (?:us )?again\b|\bget (?:a |an |up ?to |extra |flat )?(?:rs\.? ?|₹ ?)?[\d,]+%? (?:off|discount|cashback)\b|\bcode:? ?[a-z]{3,}\d{2,}\b""",
        """प्री-?अप्रूव्ड|ऑफर |ऑफ़र |कैशबैक|कॅशबॅक|कूपन|₹? ?\d से शुरू|₹? ?\d पासून सुरू|પ્રી-?અપ્રૂવ્ડ|કેશબેક|પ્રી-?એપ્રુવ્ડ""",
    ).map { Rx(it, fold = true) }
    /** Something about a bill that asks for nothing now. */
    private val notice = Rx("""\bthank(?:s| you) for (?:visiting|your (?:visit|order))|\bexchange within\b|\binstal?l?ments?\b[^.!?\n]{0,50}\b(?:released|credited to (?:your|beneficiar))|\bfees?\b[^.!?\n]{0,20}\bappl(?:y|ies)\b|\b(?:plan|tariff|rental) will change\b|\bsafety check\b|\b(?:auto-?pay|e?-?mandate|standing instruction|request)\b[^.!?\n]{0,60}\b(?:registered|activated?|active|set up|cancelled|created)\b(?![^!?\n]{0,60}\b(?:debited|charged|deducted|paid)\b[^!?\n]{0,20} (?:on|by) \d)|\bsave paper\b|\blast (?:date|day) (?:to|for|of) (?:file|filing|apply|applying|application|register|registration|submit|submission|update|link)\b(?![^.!?\n]{0,30}\b(?:fees?|bill|premium|dues)\b)""")
    /** "Your plan ends on 29 Dec": what the user has already runs out. */
    private val ownEnds = Rx("""\b(?:your|ur|current|aapk[aei]|apk[aei])\b[^.!?\n]{0,60}\b(?:plan|pack|validity|policy|insurance|cover|membership|subscription|service|connection|account|internet)\b[^.!?\n]{0,50}\b(?:expir\w*|ends?|ended|ending|laps\w*|khatam|over|deactivated|stops?|renews|ran out|runs out|band)\b""")
    /** Somebody names a day for paying a sum that is not in question. */
    private val asks = Rx("""\bissued against\b|\bdeposit (?:by|before|up ?to|on or before)\b|\blast (?:date|day) (?:of|for|to) pay|\bdue (?:on|by|date)\b|\bpa(?:y|yable) (?:by|on or before)\b""")

    fun read(m: Message): Verdict {
        val clear = if (notOwed.containsMatchIn(m.f)) notOwed.replace(m.low, " ") else null
        if (if (clear == null) owed.containsMatchIn(m.f) else owed.containsMatchIn(m.f, clear)) return Verdict.ASKED
        if (stated.containsMatchIn(m.f) || claims(m)) return Verdict.ASKED
        if (sells.any { it.containsMatchIn(m.f) }) return Verdict.OFFER
        if (notice.containsMatchIn(m.f)) return Verdict.NOTICE
        return if (ownEnds.containsMatchIn(m.f)) Verdict.ASKED else Verdict.OPEN
    }

    /** The user's own bill with its sum and the day to pay by. A cashback for paying in time changes nothing. */
    fun claims(m: Message): Boolean = payDay.containsMatchIn(m.f) && claimed.findAll(m.f).any { r ->
        !lure.containsMatchIn(m.f, r.value) && !lureBefore.containsMatchIn(m.f, m.before(r.range.first, 24)) && !lureAfter.containsMatchIn(m.f, m.after(r.range.last + 1, 16))
    }

    /** "Your car insurance ends on 2 January. Renew at Rs 8,450": also what looks like an offer. */
    fun renews(m: Message) = m.amounts.isNotEmpty() && m.time.dates.any { !it.relative } && insured.containsMatchIn(m.f) && !loan.containsMatchIn(m.f)

    /** Also what the judge calls a notice is a bill when it names a sum and asks for it. */
    fun asks(m: Message, bill: Detail.Bill) = !bill.paid && bill.amount != null && asks.containsMatchIn(m.f)

    // ---- What the bill says

    private val received = Rx("""\b(?:premium|fees?|instal?l?ment|emi|kisht|kist)\b(?: no\.? \w+)?(?: of| for| -|:)? ?(?:\brs\.?|₹|\binr) ?[\d.,]*\d(?:/-)? (?:(?:is|was|has been) )?(?:successfully )?(?:received\b|receive ho (?:ga|chuk))(?! late)(?![^\n]{0,80}\b(?:next|pending|balance|remaining)\b)(?![^!?\n]{0,60}(?<!\bno|\brs)[.!?;][^\n]{0,60}(?:(?<!\bwas |\bwere )(?:\bdue (?:(?:on|by|date)\b|\d)|\b(?:payable|to be paid)\b)|\bpay (?:(?:by|before|now|on|at|via|using|immediately|it)\b|(?:the|your) (?!(?:[a-z]+ )?(?:premiums|bills|emis)\b))|\bauto-?pay (?:is|has|will|set|scheduled|on|due)\b|(?<!\bno )\b(?:overdue|upcoming)\b(?!(?: amount)?:? (?:rs\.? ?)?(?:0\b|nil\b|zero\b))))(?! by (?:e-?mail|sms|post|courier)\b)|(?:\brs\.?|₹|\binr) ?[\d.,]*\d(?:/-)? (?:(?:is|was|has been) )?(?:successfully )?(?:received\b|receive ho (?:ga|chuk))(?! late)(?![^\n]{0,80}\b(?:next|pending|balance|remaining)\b)(?![^!?\n]{0,60}(?<!\bno|\brs)[.!?;][^\n]{0,60}(?:(?<!\bwas |\bwere )(?:\bdue (?:(?:on|by|date)\b|\d)|\b(?:payable|to be paid)\b)|\bpay (?:(?:by|before|now|on|at|via|using|immediately|it)\b|(?:the|your) (?!(?:[a-z]+ )?(?:premiums|bills|emis)\b))|\bauto-?pay (?:is|has|will|set|scheduled|on|due)\b|(?<!\bno )\b(?:overdue|upcoming)\b(?!(?: amount)?:? (?:rs\.? ?)?(?:0\b|nil\b|zero\b))))(?! by (?:e-?mail|sms|post|courier)\b) (?:against|towards?|for|on) [^.!?\n]{0,40}\b(?:bill|premium|fees?|instal?l?ment|emi|dues)\b|\b(?:recharge|payment|renewal)\b[^.!?\n]{0,60}(?:(?:\brs\.?|₹|\binr) ?[\d.,]+[^.!?\n]{0,40})?\b(?:successful|done|completed|accepted|received)\b|\breceived\b(?:(?! ?[-–—] )[^.!?,;\n]|,(?=\d)){0,12}(?<!\bmake |\bdo |\bcomplete |\bfor )\b(?:premium|payment|fees?)\b(?! (?:(?:is|was|now|still) ){0,2}(?:due|payable|pending|overdue|outstanding|required|needed|expected|requested|request|to be|link|reminder)\b| (?:by|before|till|until) (?:\d|today|tomorrow|tonight|the due|due|[a-z]+day\b))|\breceived (?:with thanks )?(?:your|ur|the) (?:[a-z]+ ){0,2}(?:premium|payment|fees?|emi|instal?l?ment) due (?:on|for|dated|of)\b|(?:^|[.!?\n] ?|, |\bwe |\bhave )received (?:with thanks )?(?:(?:rs\.?|₹|inr) ?[\d.,]*\d(?:/-)? )?(?:towards )?(?:[a-z]+ ){0,2}(?:premium|payment|fees?|emi|instal?l?ment) due (?:(?:on|for|dated|of)\b|\d)|\b(?:premium|fees?|instal?l?ment|emi|kisht|kist)\b[^.!?\n]{0,60}(?:(?:\brs\.?|₹|\binr) ?[\d.,]+[^.!?\n]{0,40})?\breceived with thanks\b|\b(?:premium|fees?|instal?l?ment|emi|kisht|kist)\b[^.!?\n]{0,60}(?:(?:\brs\.?|₹|\binr) ?[\d.,]+[^.!?\n]{0,40})?\b(?:(?:is|was|has been|have been) (?:successfully )?(?:received|paid)|mil (?:gay[aei]|gai|chuk[aei])|prapt h(?:o|ui|ua))\b|\bfees? receipt\b|\bfully paid\b|\bthank(?:s| you) for paying (?:the |your )?(?:[a-z]+ )?(?:emi|bill|premium|fees?|instal?l?ment|dues|rent)\b|\b(?:kisht|kist|emi|premium|fees?|bill)\b[^.!?\n]{0,60}\bjama ho (?:ga|chuk)|(?:रिचार्ज|भुगतान|पेमेंट|રિચાર્જ|ચુકવણી)[^.!?\n]{0,16}(?:सफल|यशस्वी|સફળ)|(?:किस्त|हप्ता|फीस|फी)[^.!?\n]{0,30}जमा (?:हो ग|झाल)""", fold = true)
    /** "Bill of Rs 1,875 received. Thank you." But the bill itself is also received, "by email": somebody has to say thanks, and nothing in the message may ask for the money. */
    private val billReceived = Rx("""\bbill\b(?: no\.? \w+)?(?: of| for| -|:)? ?(?:\brs\.?|₹|\binr) ?[\d.,]*\d(?:/-)? (?:(?:is|was|has been) )?(?:successfully )?(?:received\b|receive ho (?:ga|chuk))(?! (?:late|by|via|on|in|at|from|through)\b)""", fold = true)
    private val thanks = Rx("""\bthank(?:s| ?you)\b(?! for (?:going|choosing|registering|being|joining|subscribing|visiting|using|opting|switching)\b(?! (?:google|amazon|phone|g) ?pay))|\bdhanya?vaa?d\b|\bshukriya\b|\breceipt\b|धन्यवाद|शुक्रिया|આભાર""", fold = true)
    /** Words about paying that ask for nothing: "paid with Google Pay", "thanks for your payment", "pay your next bill in the app". */
    private val noAsking = Rx("""\b(?:google|amazon|phone|apple|samsung|g) ?pay\b|\bthank(?:s| you) for (?:(?:the|your|making|timely|prompt|online|advance|a) ){0,3}payment\b|\bpay (?:your |the )?(?:next|future)\b|\bpayment (?:mode|method|id|ref\w*|(?:is |was |has been )?(?:successful|received|credited))\b|\bpayment(?: update| confirmation| receipt)? ?:|\b(?:next|future) (?:bill|payment)\b|\bno (?:amount|dues?|payment)\b""", fold = true)
    private val paying = Rx("""\b(?:pay(?:ment|able|ing)?|needful|your (?:part|share))\b|(?<!\bvia |\bby |\bthrough |\busing )\bauto-?pay\b|\b(?:over)?due\b|\b(?:deposit|remit|settle|deadline|last date|disconnect\w*|bhugtan|jama)\b|\bclear (?:it|your|the|this)\b|भुगतान|पेमेंट|ચુકવ""", fold = true)
    /** "Payment for your bill of Rs 1,875 received". But in "Payment reminder: your bill of Rs 1,875 received" the bill came. */
    private val forBill = Rx("""\b(?:of|for|towards?|against|to|on)\b""", fold = true)
    private val reminds = Rx("""[:;]|\b(?:reminder|request|due|alert|link|pending|required)\b""", fold = true)
    private val notYet = Rx("""\b(?:not|if|once|unless|until|after|when|fail\w*|yet|agar|jab|pending)\b|नहीं|नाही|असफल|अयशस्वी""", fold = true)
    /** "Must be received by 5 January", "will be accepted": asked for, or still to come. */
    private val toCome = Rx("""\b(?:must|should|shall|will|to|can|may) (?:[a-z]+ )?(?:be|have been|get) (?:[a-z]+ ){0,2}[a-z]+$|\byet to\b""")
    /** "Please make sure the payment is received in time." */
    private val wished = Rx("""\b(?:ensure|make sure|be sure|see to it|so that|request(?:ed)?)\b[^.!?\n]*$""")
    /** "Payments received after 5 January are charged." But "Payment received before the due date" is a receipt. */
    private val inTime = Rx("""^ (?:only )?(?:by|before|after|later than|on or before|within|till|until|up ?to) (?:the |your )?(?:\d|due|last|this|that)[^.!?\n]{0,24}\b(?:will|shall|may|can|is|are|gets?|attracts?|incurs?|costs?|earns?)\b""")
    /** "Previous payment received", "last month's payment of Rs 900 received": it says nothing about the bill that is open now. */
    private val earlier = Rx("""\b(?:last|previous|prev|earlier|prior|past)\b[^.!?\n]{0,24}$""")
    /** A part was paid, and the rest is asked for. */
    private val rest = Rx("""\b(?:remaining|balance|rest|partial|part payment|baaki|baki|still)\b[^.!?\n]{0,40}(?:\bdue\b|\bpay|\brs\b|₹|\binr\b)""")

    /** The receipt of a shop. */
    private val bought = Rx("""\bthank(?:s| you) for (?:shopping|your purchase)\b""")

    /** The words before a sum that nobody has to pay now. */
    private val aside = Rx("""\b(?:principal|credit limit|limit|sum (?:assured|insured)|idv|sanctioned|loan amount|cover(?:age)? of)\b[^.!?\d]{0,14}$""")
    private val main = Rx("""\b(?:emi|premium|instal?l?ment|bill|amount|payable|due|kisht|kist|fees?|renewal|pay)\b[^.!?\d]{0,14}$""")
    private val least = Rx("""\bmin(?:imum)?\.? ?(?:of )?$""")
    private val since = Rx("""\b(?:since|from|dated|dt|of)\.? ?$""")
    private val until = Rx("""\b(?:by|before|till|until|up ?to|latest)\.? ?$""")

    /** "You have received a payment request for your bill", "Payment request of Rs 799 has been received": what came is the question, not the money. */
    private val request = Rx("""\b(?:payment|collect) requests?\b(?:[^.!?\n]|\.(?! [a-z])){0,60}\breceived\b|\breceived (?:(?:a|an|the|new|one) ){0,2}(?:(?!(?:via|by|against|from|on|for|through|using|towards?|your)\b)[a-z]+ )?(?:payment|collect) (?:requests?|links?)\b""")
    fun isRequest(m: Message): Boolean = request.containsMatchIn(m.f)

    /** [bill] = what was found: a receipt with another sum is not about it when it is still asked for. */
    fun isPaid(m: Message, bill: Detail.Bill? = null): Boolean {
        if (isRequest(m)) return false
        // What came is the bill, not the payment that is named behind it.
        val came = billReceived.findAll(m.f).toList()
        val receipts = received.findAll(m.f).filter { r ->
            came.none { r.range.first <= it.range.last && it.range.first <= r.range.last } ||
                m.low.substring(r.range.first, maxOf(r.range.first, came.first { it.range.last >= r.range.first }.range.first)).let { forBill.containsMatchIn(m.f, it) && !reminds.containsMatchIn(m.f, it) }
        }
        val thanked = came.isNotEmpty() && thanks.containsMatchIn(m.f) && !owed.containsMatchIn(m.f) && !payDay.containsMatchIn(m.f) && !paying.containsMatchIn(m.f, noAsking.replace(m.low, " "))
        return (if (thanked) receipts + came else receipts).any { r -> tells(m, r.range, bill) } && !rest.containsMatchIn(m.f) || bought.containsMatchIn(m.f) && !owed.containsMatchIn(m.f)
    }

    private fun tells(m: Message, found: IntRange, bill: Detail.Bill?): Boolean {
        val said = m.low.substring(maxOf(0, found.first - 12), found.last + 1)
        return !earlier.containsMatchIn(m.f, m.before(found.first, 32)) && !isOther(m, found, bill) &&
        !notYet.containsMatchIn(m.f, said) && !toCome.containsMatchIn(m.f, said) && !wished.containsMatchIn(m.f, m.before(found.first, 40)) && !inTime.containsMatchIn(m.f, m.after(found.last + 1, 64))
    }

    /** "Your payment could not be credited. Please pay again": nothing is paid. */
    fun cameBack(m: Message): Boolean = cameBack(m.low)
    fun cameBack(low: String): Boolean = refused.containsMatchIn(low)
    // Read only for a receipt, so a plain expression is fast enough.
    private val refused = Regex("""(?:^|[!?\n]|\.\s)(?:(?!\b(?:if|in case|unless|once|when)\b|\.\s)[^!?\n])*\b(?:(?:could not|couldn't|cannot|can't|not|hasn't|haven't|wasn't|isn't) (?:yet )?(?:be |been )?(?:yet )?(?:successfully )?|yet to be )(?:credited|received|processed|accepted|posted)\b""")

    /** "If payment is not received", "once your payment is received": a condition says nothing about what has happened. */
    fun withoutConditions(text: String): String = condition.replace(text, " ")
    private val condition = Regex("""\b(?:if|in case|unless|until|once|when)\b(?:(?!(?<!\brs)\.\s)[^!?\n])*""", RegexOption.IGNORE_CASE)

    /** Money came only as a condition: "If payment of Rs 12,000 is not received, late fees will apply." Without its conditions the message tells of no payment. */
    fun isOnlyIf(m: Message): Boolean {
        // Not the body itself: "In  case" with two spaces is a condition too.
        val rest = withoutConditions(m.text)
        if (rest == m.text) return false
        val left = Message(m.input.copy(body = rest), m.data, m.sender, Readers.money)
        return !corrected(left, Readers.bills.read(left, left.labels)?.detail ?: Readers.bills.loose(left, left.labels)).paid
    }

    private fun isOther(m: Message, receipt: IntRange, bill: Detail.Bill?): Boolean {
        val sum = bill?.amount ?: return false
        val named = m.amounts.filter { it.start in receipt }
        return bill.dueAt != null && named.isNotEmpty() && named.none { it.money == sum } && owed.containsMatchIn(m.f)
    }

    /** [bill] with the sum, the day and the state that the words around them give. */
    fun corrected(m: Message, bill: Detail.Bill): Detail.Bill {
        if (bill.paid) return bill
        if (isPaid(m, bill)) return bill.copy(dueAt = null, minimumDue = null, paid = true)
        return withMinimum(m, withDay(m, withSum(m, bill)))
    }

    /** "EMI Rs 5,230. Outstanding principal Rs 1,82,400": the first of the two is asked for. */
    private fun withSum(m: Message, bill: Detail.Bill): Detail.Bill {
        val taken = m.amounts.filter { it.money == bill.amount }
        if (taken.isEmpty() || !taken.all { aside.containsMatchIn(m.f, m.before(it.start, 40)) }) return bill
        val right = m.amounts.firstOrNull { it.money.minor > 0 && it.money != bill.amount && main.containsMatchIn(m.f, m.before(it.start, 34)) } ?: return bill
        return bill.copy(amount = right.money)
    }

    /** "Open since 1 December. Clear it before 30 December": the later day is the one to pay by. */
    private fun withDay(m: Message, bill: Detail.Bill): Detail.Bill {
        val today = m.time.received.toLocalDate()
        val due = bill.dueAt ?: return bill
        val taken = m.time.dates.filter { m.time.dayOf(it.date) == due }
        if (taken.none { it.date.isBefore(today) && since.containsMatchIn(m.f, m.before(it.start, 10)) }) return bill
        val last = m.time.dates.firstOrNull { !it.date.isBefore(today) && until.containsMatchIn(m.f, m.before(it.start, 12)) }
        return if (last == null) bill else bill.copy(dueAt = m.time.dayOf(last.date), dueDayOnly = true)
    }

    /** "Rs 41,230 (Min Rs 2,070)": only the bill of a credit card has a smallest sum. */
    private fun withMinimum(m: Message, bill: Detail.Bill): Detail.Bill {
        if (bill.minimumDue != null || bill.amount == null || !m.sender.sectorIs("bank", "card") && !m.has(Tag.BILL_CARD)) return bill
        val min = m.amounts.firstOrNull { it.money.minor in 1 until bill.amount.minor && least.containsMatchIn(m.f, m.before(it.start, 14)) } ?: return bill
        val name = bill.biller
        return bill.copy(minimumDue = min.money, biller = if (name != null && m.sender.sectorIs("bank") && !name.endsWith("Card")) "$name Credit Card" else name)
    }
}
