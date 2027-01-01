package com.dhananjaytech.messages.intel

import com.dhananjaytech.messages.intel.Detail.Transaction.Status

internal enum class Label { EVENT, BALANCE, LIMIT, MINIMUM, TOTAL_DUE, OFFER }

/** What each amount in the message means, from the words around it. */
internal class LabelledAmounts(m: Message) {
    class Item(val amount: Amount, val label: Label)

    val items: List<Item> = m.amounts.mapIndexed { i, a ->
        val floor = if (i == 0) 0 else m.amounts[i - 1].end
        fun lead(tag: Tag, reach: Int) = m.hits.all(tag).lastOrNull { it.end <= a.start && it.start >= floor && a.start - it.end <= reach }
        // "Minimum balance not kept: ₹118 charge": the balance is the reason, not the amount.
        val balance = lead(Tag.TXN_BALANCE, 34)?.takeIf { !(leastBalance.containsMatchIn(m.f, m.before(it.start, 24)) && fee.containsMatchIn(m.low.substring(it.end, a.start) + m.after(a.end, 24))) }
        val limit = lead(Tag.TXN_LIMIT, 26)
        val minimum = lead(Tag.BILL_MIN, 22)?.takeIf { h -> !(m.hits.all(Tag.TXN_BALANCE).any { it.start >= h.start && it.end <= a.start && it.start - h.end <= 3 } && fee.containsMatchIn(m.low.substring(h.end, a.start) + m.after(a.end, 24))) }
        val total = lead(Tag.BILL_TOTAL, 26)
        val cue = listOfNotNull(lead(Tag.TXN_DEBIT, 40), lead(Tag.TXN_CREDIT, 40)).maxOfOrNull { it.end } ?: -1
        val nearest = listOfNotNull(balance?.to(Label.BALANCE), limit?.to(Label.LIMIT), minimum?.to(Label.MINIMUM), total?.to(Label.TOTAL_DUE)).maxByOrNull { it.first.end }
        val text = m.before(a.start, 14)
        val label = when {
            // "total balance due", "minimum balance due": the bill word in front decides.
            balance != null && minimum != null && balance.start - minimum.end in -30..3 && minimum.end >= cue -> Label.MINIMUM
            balance != null && total != null && balance.start - total.end in -30..3 && total.end >= cue -> Label.TOTAL_DUE
            nearest != null && (nearest.first.end >= cue || nearest.second == Label.MINIMUM) && !sentenceBreak(m, nearest.first.end, a.start) -> nearest.second
            text.endsWith("up to ") || text.endsWith("upto ") || text.endsWith("above ") || text.endsWith("over ") || text.endsWith("min ") || text.endsWith("worth ") && m.has(Tag.OFFER_STRONG) || m.after(a.end, 5).trimStart().startsWith("off") -> Label.OFFER
            m.after(a.end, 22).let { it.startsWith(" is your available") || it.startsWith(" available bal") } -> Label.BALANCE
            m.amounts.size > 1 && isLeft.containsMatchIn(m.f, m.after(a.end, 22)) && m.amounts.getOrNull(i + 1).let { it == null || it.start - a.end > 24 } -> Label.BALANCE
            else -> Label.EVENT
        }
        Item(a, label)
    }

    fun first(label: Label): Amount? = items.firstOrNull { it.label == label }?.amount

    private companion object {
        private fun folded(pattern: String) = Rx(pattern, fold = true)
        val leastBalance = folded("""(?:\bmin(?:imum)?\b|\bavg\b|\baverage\b|न्यूनतम|मिनिमम|किमान|લઘુત્તમ|ન્યૂનતમ|મિનિમમ|ਘੱਟੋ-ਘੱਟ|ਘੱਟੋ ਘੱਟ|ਨਿਊਨਤਮ|குறைந்தபட்ச|கனீస|కనీస|ন্যূনতম|ಕನಿಷ್ಠ|മിനിമം|കുറഞ്ഞ)[^ ]*(?: (?:monthly|avg|average|qtrly|quarterly|मासिक|औसत))* ?$""")
        val fee = folded("""\b(?:charges?|charged|fees?|penalty|fine|debited|deducted|kaata|kata|kate)\b|शुल्क|चार्ज|दंड|ચાર્જ|શુલ્ક|દંડ|ਚਾਰਜ|ਜੁਰਮਾਨ|ਸ਼ੁਲਕ|கட்டண|அபராத|ఛార్జ|చార్జ|రుసుము|జరిమానా|চার্জ|জরিমানা|ফি|ಶುಲ್ಕ|ದಂಡ|ಚಾರ್ಜ್|ചാർജ|പിഴ|ഫീസ്""")
        val isLeft = folded("""^ ?(?:is |are )?(?:left\b|remaining\b|still available|bache|baki|baaki|बचे|बाकी|शेष|शिल्लक|उरले|બાકી|બચ્યા|ਬਾਕੀ|ਬਚੇ|மீதம்|மீதி|మిగిలి|বাকি|ಉಳಿದ|ബാക്കി)""")
    }

    private fun sentenceBreak(m: Message, from: Int, to: Int): Boolean {
        val between = m.low.substring(from, to)
        return between.contains(". ") && !between.contains("rs. ") || between.contains('\n') && between.trim().isNotEmpty()
    }
}

/** Account and card endings: XX4821, *1234, "ending 7702", "A/c no 00123454821". */
internal object Accounts {
    private val masked = Rx("""(?<![a-z0-9])(?:[x*]{1,16}[ -]?){1,4}(\d{2,6})(?!\d)""")
    private val ending = Rx("""(?:ending|ends|ending with|ending in|ending no)\s?(?:with|in|no\.?|-|:)?\s?[x*]*(\d{3,6})(?!\d)""")
    private val plain = Rx("""(?:a/?c|acct|account|card|khata|खाता|खाते|ખાતા|கணக்கு|ఖాతా|অ্যাকাউন্ট|ಖಾತೆ|അക്കൗണ്ട്|ਖਾਤਾ|ਖਾਤੇ)[^\d\n]{0,14}?[x*]*(\d{3,18})(?!\d|[.,]\d|[-/]\d)""")

    fun find(m: Message, incoming: Boolean): String? {
        val found = (masked.findAll(m.f) + ending.findAll(m.f)).toList()
        val all = found.ifEmpty { plain.findAll(m.f).filter { p -> !insideWord(m, p.range.first, p.range.last + 1) && m.amounts.none { it.start <= p.groups[1]!!.range.first && p.groups[1]!!.range.first < it.end } }.toList() }
            .filterNot { isForeign(m, it.range.first) }
        if (all.isEmpty()) return null
        val own = all.firstOrNull { match ->
            val lead = m.before(match.range.first, 26)
            if (incoming) lead.contains("to ") || lead.contains("in ") || lead.contains("your") else lead.contains("from") || lead.contains("frm") || lead.contains("your")
        } ?: all.first()
        return own.groupValues[1].takeLast(4)
    }

    /** "by Account linked to mobile number XX5707", "credited to the beneficiary account XX2720": not an account of the user. */
    fun isForeign(m: Message, at: Int): Boolean = m.before(at, 34).let { lead -> FOREIGN.any { it in lead } }

    /** These digits stand in the message only as somebody else's number. */
    fun onlyForeign(m: Message, ending: String): Boolean = generateSequence(m.low.indexOf(ending)) { m.low.indexOf(ending, it + 1) }.takeWhile { it >= 0 }.toList().let { all -> all.isNotEmpty() && all.all { isForeign(m, it) } }

    /** "acbae734526a49" in an address holds no "ac" and no number. */
    private fun insideWord(m: Message, start: Int, end: Int) = isLatin(m.low[start]) && start > 0 && (isLatin(m.low[start - 1]) || m.low[start - 1] in '0'..'9') || end < m.low.length && isLatin(m.low[end]) && end + 1 < m.low.length && m.low[end + 1] in '0'..'9'
    private fun isLatin(c: Char) = c in 'a'..'z'

    private val FOREIGN = listOf("mobile", "phone no", "phone number", "mob no", "beneficiary", "payee a", "for pan ", "customer id", "cust id")
}

/** Which account the message is about, and of which sort. The words just before the digits decide, never the bank's name. */
internal object AccountHints {
    fun read(m: Message, detail: Detail?): AccountHint? {
        if (!m.sender.sectorIs("bank", "card", "wallet")) return null
        val closed = isClosed(m)
        val ending = when (detail) {
            is Detail.Transaction -> detail.accountEnding
            is Detail.Bill -> detail.accountEnding
            is Detail.Balance -> detail.accountEnding
            else -> if (closed) Accounts.find(m, false) else null
        } ?: return null
        val type = type(m, ending)
        val available = if (type == AccountType.CREDIT_CARD) m.labels.first(Label.LIMIT)?.money else null
        return AccountHint(ending, type, closed, available)
    }

    private fun type(m: Message, ending: String): AccountType? {
        var at = m.low.indexOf(ending)
        while (at >= 0) {
            if (m.low.getOrNull(at + ending.length)?.isDigit() != true && !Accounts.isForeign(m, at)) of(m, m.before(at, 46))?.let { return it }
            at = m.low.indexOf(ending, at + 1)
        }
        return null
    }

    private fun of(m: Message, lead: String): AccountType? {
        val text = lead.substringAfterLast('\n').ifBlank { lead }
        val card = text.lastIndexOf("card")
        val account = ACCOUNT.maxOf { word -> text.lastIndexOf(word).let { if (it > 0 && text[it - 1] in 'a'..'z') -1 else it } }
        val wallet = text.lastIndexOf("wallet")
        val near = maxOf(card, account, wallet)
        if (near < 0) return null
        val words = text.substring(maxOf(0, near - 20), near)
        return when (near) {
            wallet -> AccountType.WALLET
            card -> when {
                "debit" in words || "atm" in words -> AccountType.DEBIT_CARD
                "credit" in words -> AccountType.CREDIT_CARD
                else -> card(m)
            }
            else -> when {
                "loan" in words -> AccountType.LOAN
                "saving" in words || words.endsWith("sb ") -> AccountType.SAVINGS
                "current" in words -> AccountType.CURRENT
                "salary" in words -> AccountType.SALARY
                else -> AccountType.ACCOUNT
            }
        }
    }

    /** "Spent on Card XX6467. Avl Limit": only a credit card has a limit to spend, and only a debit card takes from a balance. */
    private fun card(m: Message): AccountType = when {
        m.sender.sectorIs("card") || m.has(Tag.INSTR_CREDIT) || "block cc" in m.low || m.labels.first(Label.LIMIT) != null || LIMIT.any { it in m.low } -> AccountType.CREDIT_CARD
        m.has(Tag.INSTR_DEBIT) || "block dc" in m.low || m.labels.first(Label.BALANCE) != null -> AccountType.DEBIT_CARD
        else -> AccountType.CARD
    }

    private fun isClosed(m: Message) = "closed" in m.low && CLOSED.any { it in m.low } && m.low.replace("per your request", "").let { text -> NOT_CLOSED.none { it in text } }

    private val ACCOUNT = listOf("a/c", "acct", "account", "acc")
    private val LIMIT = listOf("avl limit", "avl lmt", "avbl limit", "avbl lmt", "avail limit", "available limit", "available credit")
    private val CLOSED = listOf("acct closed", "a/c closed", "account closed", "closed in full", "has been closed", "is closed", "been successfully closed", "successfully closed", "stands closed")
    private val NOT_CLOSED = listOf("will be closed", "request", "initiated", "if ", "avoid", "deposit", " fd ", "complaint", "ticket", "not closed", "before ", "sr no", "query")
}

/** "Avl Bal in A/c XX4821 is ₹12,400": a message that tells what is there, and of no payment. */
internal object Balances {
    private val asked = Rx("""\b(?:maintain|keep|sufficient|enough|ensure|insufficient|below|under|min|minimum|avg|average|least|required?|shortfall|transfer)\b|पर्याप्त|न्यूनतम|मिनिमम|पुरेस|पुरेश|किमान|পর্যাপ্ত|ন্যূনতম|પૂરત|લઘુત્તમ|ન્યૂનતમ|போதிய|போதுமான|குறைந்தபட்ச|తగినంత|కనీస|ಸಾಕಷ್ಟು|ಕನಿಷ್ಠ|മതിയായ|മിനിമം|ਲੋੜੀਂਦ|ਘੱਟੋ""", fold = true)

    fun read(m: Message): Detail.Balance? {
        if (!m.sender.sectorIs("bank", "card", "wallet") || isOther(m)) return null
        val sum = m.labels.first(Label.BALANCE)?.takeIf { it.start <= NEAR } ?: return null
        if (m.labels.items.any { it.label != Label.BALANCE && it.label != Label.LIMIT } || m.labels.items.count { it.label == Label.BALANCE } > 1 || asked.containsMatchIn(m.f)) return null
        return Detail.Balance(sum.money, Accounts.find(m, true), at(m))
    }

    /** The words are about a payment that failed or waits, or about a bill: its sum is no balance. */
    private fun isOther(m: Message) = m.has(Tag.TXN_FAILED, Tag.TXN_PENDING, Tag.TXN_REQUEST, Tag.TXN_UPCOMING, Tag.BILL_DUE, Tag.BILL_WORD)

    /** A balance further back is an addition to other news. */
    private const val NEAR = 72

    /** The one day that the message names, unless it is still to come. */
    fun at(m: Message): Long? = m.time.dates.singleOrNull()?.takeIf { !it.date.isAfter(m.time.received.toLocalDate()) }?.let { d -> m.time.timeFor(d)?.takeIf { it.exact }?.let { m.time.moment(d, it) } ?: m.time.startOf(d.date) }
}

internal class TransactionReader {
    /**
     * [detail] is what the words of the message say, for the choice of the kind. [shown] is what the app may count: null
     * when no money moved, or when the direction is not clear. [clear]: the message says in full that the money moved.
     */
    class Found(val detail: Detail.Transaction, val confidence: Float, val amount: Amount, val shown: Detail.Transaction?, val clear: Boolean, val done: Boolean)

    private val direction = DirectionReader()
    private val plainAmount = Rx("""(?:debited|credited|withdrawn|paid|debit|credit|amt|amount|txn of|dr|cr|salary|pagar|pagaar|pension)\s?(?:by|for|with|of|ke|ka|:|-)?\s?(\d{1,3}(?:,\d{2,3})+(?:\.\d{1,2})?|\d{1,9}\.\d{1,2}|\d{1,9}(?=\s?(?:dr|cr|on|from|to|bank|account|a/c)\b))""")
    /** "140 debited", without a currency. */
    private val amountFirst = Rx("""(?<![\w.,/:*-])(\d{1,3}(?:,\d{2,3})+(?:\.\d{1,2})?|\d{1,7}(?:\.\d{1,2})?) (?:debited|credited|deducted|withdrawn|charged)\b""")
    private val plainBalance = Rx("""bal(?:ance)?[a-z ]{0,12}[:.-]?\s?(\d[\d,]*(?:\.\d{1,2})?)""")
    private val reference = Rx("""(?:upi ref(?:erence)?|ref(?:erence)?|refno|rrn|utr|txn id|txnid|trxn id|transaction id|txn no|txn#|txn|imps|neft|upi)\s?(?:no|number|id|num)?[ .:#/-]{0,3}(?:is )?((?=[a-z]{0,8}\d)[a-z0-9]{6,24})(?![a-z0-9@])""")
    private val rail = Rx("""(?:upi|imps|neft|rtgs)[/-](?:p2[amp]|dr|cr|cw|in)?[/-]?(\d{6,16})[/-]([^/\n]{2,40})""")
    private val vpa = Rx("""(?<![a-z0-9._-])([a-z0-9][a-z0-9._-]{1,48})@([a-z]{2,16})(?![a-z.]|\.[a-z])\s?(?:\(([^)\n]{2,40})\))?""")
    private val beneficiary = Rx("""[;,&.]\s?(?!\d)([^;,.\n]{2,36}?)\s(?:is |has been )?credited""")
    private val outgoingLeads = listOf(
        "trf to ", "transferred to ", "transfer to ", "sent to ", "paid to ", "payment to ", "successful to ", "\nto ", "to vpa ", "used at ", "spent at ", "spent on ", "purchase at ", "paid at ", "paid for ",
        "transaction with ", "txn with ", "txn at ", "transaction at ", "\nat ", " at ", "towards ", "in favour of ", "to: ", "beneficiary ", "info: ", "info:", "info ", " to ", " for ", " on ",
    ).map { Rx(it) }
    private val incomingLeads = listOf(
        "received from ", "transfer from ", "transferred from ", "trf from ", "sent by ", "deposited by ", "from vpa ", "\nfrom ", " from ", "neft by ", "by neft from ", "info: ", "info:", "info ", "towards ", " by ", " for ",
    ).map { Rx(it) }
    private val senderName = Rx("""(?:^|[.!\n] ?)([A-Z][A-Za-z.]+(?: [A-Z][A-Za-z.]*){0,3}) (?:has |have )?(?:sent|paid|requested|is requesting)""")
    private val doneAlready = Rx("""(?:has been|have been|is|was|been|successfully|just)\s(?:successfully )?(?:debited|credited|deducted|paid|withdrawn|spent|transferred)|debited (?:from|by|for|on|with)|credited (?:to|by|with|on|in)|\bspent\b|withdrawn (?:from|at|on)""")

    private val youPaid = Rx("""\byou(?:'ve| have)? (?:made an? .{1,20}(?:transaction|purchase|payment)|paid|spent|sent|received)\b""")
    /** The list of future words holds the beginning of this one: "is taken", but also "was taken". */
    private val takenAlready = Rx("""తీసుకోబడింది|తీసుకోబడ్డాయి""", fold = true)
    private val returnedTo = Rx("""\breturned (?:back )?(?:to|in|into) your (?:[a-z]+ ){0,2}(?:a/?c|acc?t|account|card|wallet|bank)\b""")
    private val movedNext = Rx("""^[ ,]*(?:(?:has|have|is|was|were) )?(?:been )?(?:successfully )?(?:debited|deducted|charged|paid|spent|withdrawn|credited|refunded|kat|kaat)""")
    private val asideBefore = Rx("""\b(?:discount|fees?|charges?|[cis]?gst|tax|stamp duty|duty|nav|mrp|bill|bill amount|bill value|order|order (?:value|total|amount)|cart value|fare|subtotal|saved|savings|outstanding|principal|unbilled|surcharge|tip|cap|(?:of|on|for|from|against) (?:your|an?|the)|earlier|commission|tds|price|worth|coupon|rate)(?: (?:of|is|was|incl|worth|amt|amount|applied|upto|up to|today))?[ :=(@-]*$""")
    private val asideAfter = Rx("""^ ?(?:/-)? ?(?:(?:is |as |was )?(?:discount|off\b|saved|order\b|bill\b|fee\b|tax\b|[cis]?gst\b|charges?\b|delivery|convenience|coupon|tip\b|tha\b|thi\b)|(?:ki|ke|ka|wale) (?:chhoot|chhut|order|bill|discount|delivery)|[^.]{0,30}\bearlier\b|per unit)""")
    private val inRupees = Rx("""[ (/=~,-]*(?:(?:approx|equal to|equivalent|equiv|i\.e\.?|in|inr|about)[ .:]*)*""")
    private val maybe = Rx("""\b(?:if|agar|jar)\b|यदि|अगर|जर """)
    private val refundDone = Rx("""(?:has been|is|was) (?:credited|refunded|reversed)""")
    private val named = Rx("""(?:to|from|by) ([A-Za-z][^(\n;,]{1,40}?) ?\((?=[a-z0-9._-]{2,49}@[a-z]{2,16}\))""")
    private val latinName = Rx("""(?<![A-Za-z0-9])[A-Z][A-Za-z&'.]+(?: [A-Z&][A-Za-z&'.]*){0,3}""")
    private val pesa = Rx("""^([a-z0-9]{8,12}) confirmed""")

    /**
     * With [sure], KindJudge already found that the message is about money. What is found without it is the same with it,
     * so each message is read once, or twice when nothing was found.
     */
    fun read(m: Message, sure: Boolean = false): Found? {
        m.payments[0]?.let { if (it.found != null || !sure) return it.found }
        val at = if (sure) 1 else 0
        return (m.payments[at] ?: Answer(find(m, m.labels, sure)).also { m.payments[at] = it }).found
    }

    class Answer(val found: Found?)

    private fun find(m: Message, labels: LabelledAmounts, sure: Boolean): Found? {
        val moves = m.side != null && !m.has(Tag.MEAN_POLICY)
        val money = sure || moves || m.has(Tag.TXN_DEBIT, Tag.TXN_CREDIT, Tag.TXN_REFUND, Tag.TXN_FAILED, Tag.TXN_UPCOMING, Tag.TXN_REQUEST, Tag.TXN_CASHBACK)
        if (!money) return null
        val debits = m.hits.all(Tag.TXN_DEBIT).filter { !weakAbbreviation(m, it) }
        val cardWords = m.hits.all(Tag.INSTR_CREDIT) + m.hits.all(Tag.BILL_CARD)
        val credits = m.hits.all(Tag.TXN_CREDIT).filter { c -> !weakAbbreviation(m, c) && cardWords.none { it.start <= c.start && c.end <= it.end } }
        val event = pickAmount(m, labels, debits + credits) ?: (plainAmount.find(m.f) ?: amountFirst.find(m.f))?.let { p ->
            val g = p.groups[1]!!
            if (!sure && !m.has(Tag.TXN_ACCOUNT, Tag.MEAN_MONEY) && !m.sender.sectorIs("bank", "card", "wallet")) null
            else Readers.money.plain(g.value, m.input.region)?.let { Amount(g.range.first, g.range.last + 1, it) }
        } ?: return null
        val cue = (debits + credits).minByOrNull { distance(it, event) }

        val context = (if (m.has(Tag.TXN_ACCOUNT, Tag.INSTR_CARD, Tag.INSTR_CREDIT, Tag.INSTR_DEBIT)) 2 else 0) +
            (if (m.has(Tag.INSTR_UPI, Tag.INSTR_NEFT, Tag.INSTR_IMPS, Tag.INSTR_RTGS, Tag.INSTR_NACH, Tag.INSTR_ATM, Tag.INSTR_WALLET)) 2 else 0) +
            (if (m.sender.sectorIs("bank", "card", "wallet", "invest")) 2 else 0) + (if (labels.first(Label.BALANCE) != null) 1 else 0) +
            (if (reference.containsMatchIn(m.f)) 1 else 0) + (if (moves && cue == null) 2 else 0) + (if (cue != null && distance(cue, event) <= 40) 2 else 0) + (if (m.has(Tag.TXN_REFUND)) 1 else 0) + (if (m.has(Tag.TXN_REQUEST, Tag.TXN_FAILED, Tag.TXN_UPCOMING)) 1 else 0) + (if (youPaid.containsMatchIn(m.f)) 1 else 0) +
            (if (labels.first(Label.BALANCE) == null && m.has(Tag.TXN_LIMIT, Tag.TXN_BALANCE)) 1 else 0) + (if (m.hits.all(Tag.SHOP).any { m.data.shops[it.value].category == "Salary" }) 1 else 0) +
            (if (m.sender.brand != null && paymentTaken.containsMatchIn(m.f)) 1 else 0)
        if (context < 3 && !sure) return null

        val returned = (m.has(Tag.TXN_REFUND) && m.has(Tag.TXN_FAILED) && credits.isNotEmpty() || m.has(Tag.TXN_FAILED, Tag.MEAN_FAIL) && cameBack(m, event)) && !m.has(Tag.TXN_LATER) && !maybe.containsMatchIn(m.f)
        val status = if (returned) Status.DONE else status(m, event)
        val side = if (returned) null else direction.read(m, event, debits, credits, status)
        val incoming = side == null || side.incoming
        val shopHit = shop(m, event)
        val name = counterparty(m, event, incoming, shopHit)
        val instrument = instrument(m)
        val date = pickDate(m, event, status)
        val detail = Detail.Transaction(
            amount = event.money, incoming = incoming, counterparty = name, accountEnding = Accounts.find(m, incoming),
            instrument = instrument, balance = labels.first(Label.BALANCE)?.money ?: plainBalance.find(m.f)?.takeIf { !isPhone(it) && (m.sender.sectorIs("bank", "card", "wallet") || m.has(Tag.TXN_ACCOUNT)) }?.let { b ->
                Readers.money.plain(b.groupValues[1], m.input.region)?.takeIf { event.start != b.groups[1]!!.range.first }
            },
            at = date?.let { m.time.moment(it, m.time.timeFor(it)) }, spendCategory = category(m, incoming, instrument, name, shopHit),
            reference = reference(m), status = status, dayOnly = date != null && m.time.timeFor(date) == null, directionSure = side == null || side.sure, teller = m.sender.teller,
        )
        val confidence = when {
            context >= 6 -> 0.96f
            context >= 4 -> 0.9f
            else -> 0.75f
        }
        val proof = if (status == Status.DONE) PaymentProof.read(m, event, incoming) else null
        val shown = when (proof?.verdict) {
            null -> detail
            PaymentProof.Verdict.MOVED -> detail.takeIf { it.directionSure }
            PaymentProof.Verdict.FAILED -> detail.copy(status = Status.FAILED)
            PaymentProof.Verdict.WAITING -> detail.copy(status = Status.PENDING)
            PaymentProof.Verdict.COMING -> detail.copy(status = Status.UPCOMING)
            PaymentProof.Verdict.NONE -> null
        }
        return Found(detail, confidence, event, shown, proof?.clear == true && detail.directionSure, proof?.done == true && detail.directionSure)
    }

    /** "WhatsApp BAL to 919000041006" tells where to ask for the balance. Nobody writes ten digits of money without a comma or a point. */
    private fun isPhone(balance: MatchResult): Boolean {
        val digits = balance.groupValues[1]
        return digits.length >= 10 && digits.all { it in '0'..'9' } || " to " in balance.value.substringBefore(digits)
    }

    /** "₹220 of the failed payment put back into your account": both words stand in the sentence of the amount. */
    private fun cameBack(m: Message, event: Amount): Boolean {
        val r = AccountSide.sentence(m, event.start, event.end)
        fun here(tag: Tag) = m.hits.all(tag).any { it.start >= r.first && it.end <= r.last + 1 }
        if (returnedTo.containsMatchIn(m.f, m.low.substring(r.first, r.last + 1))) return true
        // "The cheque deposited in your account has been returned" brings no money.
        return m.hits.all(Tag.MEAN_BACK).any { it.start >= r.first && it.end <= r.last + 1 && !m.low.startsWith("returned", it.start) } && here(Tag.TXN_CREDIT) && PaymentProof.isOver(m, event)
    }

    private fun distance(h: Hit, a: Amount) = if (h.end <= a.start) a.start - h.end else if (h.start >= a.end) h.start - a.end else 0

    /** "dr" and "cr" are debit and credit only next to a number or "to" and "from"; "Dr Mehta" is a doctor. */
    private fun weakAbbreviation(m: Message, h: Hit): Boolean {
        if (h.end - h.start != 2) return false
        val before = m.before(h.start, 3).trimEnd()
        val after = m.after(h.end, 6).trimStart(' ', '.')
        return !(before.isNotEmpty() && before.last().isDigit()) && !(after.startsWith("to") || after.startsWith("from") || after.startsWith("frm") || after.startsWith("a/c") || after.startsWith("rs") || after.startsWith("inr"))
    }

    private fun pickAmount(m: Message, labels: LabelledAmounts, cues: List<Hit>): Amount? {
        val options = labels.items.filter { it.label == Label.EVENT || it.label == Label.TOTAL_DUE }.map { it.amount }
        if (options.isEmpty()) return null
        if (options.size == 1) return options.first()
        // The price of the order, a fee, a discount or the rate of a fund stands next to the amount that moved.
        val main = options.filterNot { isAside(m, it) }.ifEmpty { options }
        val best = if (main.size == 1 || cues.isEmpty()) main.first() else main.minByOrNull { a -> cues.minOf { distance(it, a) + if (it.start >= a.end) 2 else 0 } * 4 + main.indexOf(a) * 12 }!!
        // "USD 12.99 (Rs.1,090.40)": the account pays in rupees.
        if (m.input.region != "IN" || best.money.currency == "INR") return best
        return options.firstOrNull { it.money.currency == "INR" && it.start >= best.end && it.start - best.end <= 12 && inRupees.matches(m.low.substring(best.end, it.start)) } ?: best
    }

    /** A sum beside the payment: a fee, a tax, a discount, the price of the order. */
    fun isAside(m: Message, a: Amount): Boolean = !movedNext.containsMatchIn(m.f, m.after(a.end, 30)) && (asideBefore.containsMatchIn(m.f, m.before(a.start, 34)) || asideAfter.containsMatchIn(m.f, m.after(a.end, 34)))

    private fun status(m: Message, event: Amount): Status {
        val done = doneAlready.containsMatchIn(m.f)
        val refundLater = m.has(Tag.TXN_REFUND) && m.has(Tag.TXN_LATER) && !refundDone.containsMatchIn(m.f)
        return when {
            m.has(Tag.TXN_FAILED) || m.has(Tag.MEAN_FAIL) && !done -> Status.FAILED
            m.has(Tag.TXN_REQUEST) || m.has(Tag.MEAN_ASK) && !done -> Status.PENDING
            m.has(Tag.TXN_UPCOMING) && !done -> Status.UPCOMING
            m.has(Tag.TXN_UPCOMING) && m.tagNear(Tag.TXN_UPCOMING, event.start, event.end, 40) != null && !m.low.contains("has been") && !m.low.contains("successfully") -> Status.UPCOMING
            refundLater -> Status.PENDING
            m.has(Tag.TXN_PENDING) && !done -> Status.PENDING
            m.has(Tag.MEAN_FUTURE) && !done && !m.hits.all(Tag.MEAN_FUTURE).all { takenAlready.matchesAt(m.low, it.start) } -> Status.UPCOMING
            else -> Status.DONE
        }
    }

    private fun instrument(m: Message): String? = when {
        m.has(Tag.INSTR_ATM) && m.low.contains("withdraw") || m.low.contains("cash wdl") || m.low.contains("atm wdl") -> "ATM"
        m.has(Tag.INSTR_CREDIT) -> "Credit Card"
        m.has(Tag.INSTR_DEBIT) -> "Debit Card"
        m.has(Tag.INSTR_NACH) -> "AutoPay"
        m.has(Tag.INSTR_UPI) || vpa.containsMatchIn(m.f) -> "UPI"
        m.has(Tag.INSTR_NEFT) -> "NEFT"
        m.has(Tag.INSTR_IMPS) -> "IMPS"
        m.has(Tag.INSTR_RTGS) -> "RTGS"
        m.has(Tag.INSTR_ATM) -> "ATM"
        // "Added to your Paytm wallet" from a bank is not a wallet of that bank.
        m.has(Tag.INSTR_WALLET) && !m.sender.sectorIs("bank", "card") -> "Wallet"
        m.has(Tag.INSTR_CARD) -> if (m.sender.sectorIs("card")) "Credit Card" else "Card"
        m.has(Tag.INSTR_NETBANKING) -> "Net Banking"
        m.has(Tag.INSTR_CHEQUE) -> "Cheque"
        else -> null
    }

    private fun pickDate(m: Message, event: Amount, status: Status): DateToken? {
        val written = m.time.dates.filter { !it.relative }
        if (written.isEmpty()) return m.time.dates.firstOrNull { status == Status.UPCOMING }
        val today = m.time.received.toLocalDate()
        val fitting = if (status == Status.UPCOMING) written.filter { !it.date.isBefore(today) } else written.filter { !it.date.isAfter(today.plusDays(1)) }
        return fitting.minByOrNull { kotlin.math.abs(it.start - event.end) }
    }

    private fun reference(m: Message): String? {
        rail.find(m.f)?.let { return m.text.substring(it.groups[1]!!.range.first, it.groups[1]!!.range.last + 1) }
        pesa.find(m.f)?.let { return m.text.substring(it.groups[1]!!.range.first, it.groups[1]!!.range.last + 1) }
        return reference.findAll(m.f).map { it.groups[1]!! }.firstOrNull { g -> g.value.count { it.isDigit() } >= 4 && m.time.dates.none { !it.relative && it.start < g.range.last && g.range.first < it.end } }
            ?.let { m.text.substring(it.range.first, it.range.last + 1).uppercase() } ?: Near.reference(m, Tag.REF_WORD)?.let { Near.text(m, it) }
    }

    /** A shop from merchants.txt that is named after a lead word such as "at" or "to". */
    private fun shop(m: Message, event: Amount): Hit? =
        m.hits.all(Tag.SHOP).filter { m.data.shops[it.value].name != null && !SpendRules.isAside(m, it) }.firstOrNull { h ->
            val lead = m.before(h.start, 28)
            LEADS.any { lead.endsWith(it) } || vpa.findAll(m.f).any { it.range.first <= h.start && h.end <= it.range.last + 1 }
        } ?: m.hits.all(Tag.SHOP).firstOrNull { h -> m.data.shops[h.value].name != null && kotlin.math.abs(h.start - event.end) < 90 && !ownName(m, h) && !SpendRules.isAside(m, h) }

    /** The sender's own name in its footer is not the shop. */
    private fun ownName(m: Message, h: Hit): Boolean {
        val brand = m.sender.brand ?: return false
        val word = m.low.substring(h.start, h.end)
        return brand.name.lowercase().contains(word) || word.contains(brand.name.lowercase())
    }

    private fun counterparty(m: Message, event: Amount, incoming: Boolean, shopHit: Hit?): String? {
        if (!incoming && m.low.contains("withdrawn") && m.has(Tag.INSTR_ATM)) return "ATM"
        shopHit?.let { return m.data.shops[it.value].name }
        rail.find(m.f)?.let { r ->
            val g = r.groups[2]!!
            Names.clean(m.text.substring(g.range.first, g.range.last + 1))?.let { return it }
        }
        named.findInText(m.f)?.let { n -> Names.clean(n.groupValues[1])?.let { if (!isOwn(m, it)) return it } }
        vpa.find(m.f)?.let { v ->
            v.groups[3]?.let { g -> Names.clean(m.text.substring(g.range.first, g.range.last + 1))?.let { return it } }
            Names.readAt(m.text, v.range.last + 1, 30).takeIf { m.low.getOrNull(v.range.last + 1) == ' ' && m.text.getOrNull(v.range.last + 2)?.isUpperCase() == true && !m.after(v.range.last + 1, 5).startsWith(" upi") && !m.after(v.range.last + 1, 5).startsWith(" ref") }?.let { return it }
            return m.text.substring(v.range.first, v.groups[2]!!.range.last + 1)
        }
        senderName.findInText(m.f)?.let { s -> if (incoming || m.has(Tag.TXN_REQUEST)) Names.clean(s.groupValues[1])?.let { return it } }
        if (!incoming) beneficiary.find(m.f)?.groups?.get(1)?.let { g -> Names.clean(m.text.substring(g.range.first, g.range.last + 1))?.let { n -> if (!n.lowercase().contains("a/c")) return n } }
        for (words in if (incoming) incomingLeads else outgoingLeads) {
            if (!words.open(m.f)) continue
            val lead = words.pattern
            var at = m.low.indexOf(lead)
            while (at >= 0) {
                val from = at + lead.length
                val short = lead == " on " || lead == " for " || lead == " by "
                val next = m.text.getOrNull(from)
                if (next != null && (!short || next.isUpperCase()) && !next.isDigit()) {
                    val name = Names.readAt(m.text, from)
                    if (name != null && !isOwn(m, name)) return name
                }
                at = m.low.indexOf(lead, at + 1)
            }
        }
        if (m.low.any(::isIndic)) latinName.findAllInText(m.f).map { it.value }.firstOrNull { n ->
            val first = n.substringBefore(' ').trim('.')
            first.uppercase() !in NOT_SHOPS && first.lowercase().let { low -> m.data.banks.none { b -> b.name.startsWith(first, true) || low in b.aliases } } && !isOwn(m, n)
        }?.let { n -> Names.clean(n)?.let { return it } }
        val brand = m.sender.brand
        return brand?.name?.takeIf { brand.sector !in listOf("bank", "card", "wallet", "gov") }
    }

    private fun isOwn(m: Message, name: String): Boolean {
        val low = name.lowercase()
        val brand = m.sender.brand
        if (low.contains(" bank") || low.endsWith("bank") || low.contains("bank ")) return true
        if (brand != null && (low == brand.name.lowercase() || brand.aliases.any { low == it || low.startsWith("$it ") })) return true
        return NOT_NAMES.any { low.startsWith(it) } || m.time.dates.any { d -> !d.relative && m.low.substring(d.start, minOf(d.end, m.low.length)).startsWith(low) }
    }

    fun category(m: Message, incoming: Boolean, instrument: String?, name: String?, shopHit: Hit?): String {
        val shops = m.hits.all(Tag.SHOP).filter { !ownName(m, it) }.map { m.data.shops[it.value].category }
        if (SpendRules.isCardBill(m) && !m.has(Tag.TXN_REFUND, Tag.TXN_CASHBACK)) return "Bills"
        if (incoming) {
            if (m.has(Tag.TXN_CASHBACK) || "Cashback" in shops) return "Cashback"
            if (m.has(Tag.TXN_REFUND)) return "Refund"
            shops.firstOrNull { it in INCOME }?.let { return it }
            return when (instrument) { "UPI" -> "UPI"; "NEFT", "IMPS", "RTGS", "Net Banking" -> "Transfer"; else -> "Other" }
        }
        if (instrument == "ATM") return "Cash"
        val said = shopHit?.let { SpendRules.ofShop(m, it) } ?: name?.let { SpendRules.ofName(it, m.data) } ?: SpendRules.ofTrade(m) ?: SpendRules.ofText(m, name != null) { ownName(m, it) } ?: SpendRules.ofSender(m)
        if (said != null) return said
        return when (instrument) { "UPI" -> "UPI"; "NEFT", "IMPS", "RTGS", "Net Banking" -> "Transfer"; else -> "Other" }
    }

    companion object {
        private val LEADS = listOf(" at ", " to ", " on ", " for ", "\nat ", "\nto ", "towards ", "info: ", "info:", " from ", "via ", "vpa ", "/", " your ", "of ", "-", ": ")
        private val NOT_SHOPS = setOf("UPI", "FAILED", "ATM", "IMPS", "NEFT", "RTGS", "REF", "TXN", "UTR", "RRN", "XX", "A", "AC", "RS", "INR", "SMS", "EMI", "OTP", "AUTOPAY", "NACH", "SUCCESS", "PENDING", "DECLINED", "DEBIT", "CREDIT", "CARD", "BANK", "BHIM", "AM", "PM", "IOB", "BOB", "BOI", "PNB", "SBI", "HDFC", "ICICI", "AXIS", "KOTAK", "MANDATE", "ID", "NO", "BAL", "AVL", "APP", "KYC", "POS", "DATE", "REFUND", "REVERSED", "INFO", "CALL")
        private val NOT_NAMES = listOf("end ", "stop", "opt out", "your", "a/c", "upi", "report", "block", "sms", "call", "rs", "inr", "beneficiary", "linked", "ref", "txn", "avl", "the ", "alert", "statement", "trf", "neft", "imps", "rtgs", "credit card", "debit card", "sms ", "dispute", "xx", "date", "successful", "processing", "insufficient", "low balance", "technical", "autopay", "wallet", "savings", "mandate", "ac ", "acct", "mob bk", "net banking", "internet banking", "clearing", "cash", "customer")
        private val INCOME = SpendRules.INCOME + setOf("Gifts & Rewards", "Business", "SIP/Investment")
        val SECTOR_CATEGORY = mapOf(
            "telecom" to "Bills", "broadband" to "Bills", "dth" to "Bills", "power" to "Bills", "gas" to "Bills", "water" to "Bills", "insurance" to "Bills",
            "shop" to "Shopping", "tech" to "Shopping", "grocery" to "Groceries", "food" to "Food", "travel" to "Travel", "rail" to "Travel", "air" to "Travel", "bus" to "Travel",
            "cab" to "Travel", "metro" to "Travel", "hotel" to "Travel", "film" to "Entertainment", "media" to "Entertainment", "game" to "Entertainment", "health" to "Health",
            "school" to "Education", "loan" to "EMI/Loan", "invest" to "SIP/Investment",
        )
    }
}

internal class BillReader {
    class Found(val detail: Detail.Bill, val confidence: Float)

    private val cardPaid = Rx("""payment .{0,40}(?:received|credited).{0,24}(?:towards?|on|to|for|against) (?:your )?.{0,30}(?:bill|card|loan|dues)""")
    /** The lender or the power company says that the money is there. */
    private val theyGotIt = Rx("""^(?![\s\S]*\b(?:not|if|once|unless|after|until|when)\b[^.]{0,30}received)[\s\S]*(?:\b(?:emi|instal?ment|premium|payment|kisht)\b[^.]{0,20}(?:rs|inr|₹)[^!?\n]{0,70}\b(?:has been|is|was) (?:successfully )?received\b|\b(?:emi|kisht|premium)\b[\s\S]{0,40}\b(?:kat|cut|jama ho|mil) gay[aei]\b)""")
    private val paidAgainst = Rx("""received .{1,24}(?:against|towards|for) your .{0,30}(?:bill|invoice|dues|premium|fees?|tax)\b""")
    /** "Library fee 110", "summary total 8860": the bill word names the amount, so it needs no currency. */
    private val bareAmount = Rx("""^[^\d\n.;]{0,22}?(\d{1,3}(?:,\d{2,3})+(?:\.\d{2})?|\d{2,6}(?:\.\d{2})?)(?![\d%]|[.,/:-]\d| ?(?:am|pm|days?|st|nd|rd|th|jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec|units?|of)\b)""")
    private val phoneNumber = Rx("""(?<!\d)[6-9]\d{9}(?!\d)""")
    private val label = Rx("""\b(?:no|number|id|ref|card|a/c|for)\b""")
    private val loanWord = Rx("""\bemi\b|\bloan\b|instal""")
    private val planWord = Rx("""plan|pack|recharge|prepaid""")
    private val feeWord = Rx("""\bfees?\b|शुल्क|फीस|ਫੀਸ|ಶುಲ್ಕ|கட்டணம்|ఫీజు""")
    private val inDays = Rx("""(?:due|expires?|expiring|ends?|payable|renew(?:al)?|due date is) (?:in|within) (\d{1,2}) days?""")
    private val daysLeft = Rx("""(\d{1,2}) days? (?:left|remaining|to go)""")
    private val ownPayment = Rx("""\b(?:debited|spent|withdrawn|deducted)\b""")
    private val billerFrom = Rx("""(?:your|for|of)\s([A-Z][A-Za-z.&' ]{2,30}?)\s(?:bill|electricity bill|gas bill|water bill|postpaid|credit card|statement|premium|emi|policy|broadband)""")

    /** The bill as far as its words say, for wording that [read] does not know. */
    fun loose(m: Message, labels: LabelledAmounts): Detail.Bill {
        val due = dueDate(m, m.hits.all(Tag.BILL_DUE) + m.hits.all(Tag.MEAN_PAYBY))
        val amount = labels.first(Label.TOTAL_DUE) ?: labels.first(Label.EVENT) ?: labels.first(Label.BALANCE) ?: bare(m)
        return Detail.Bill(billerName(m), amount?.money, labels.first(Label.MINIMUM)?.money, due?.at, Accounts.find(m, false) ?: connection(m), category(m), paid = false, dueDayOnly = due?.dayOnly ?: true)
    }

    fun read(m: Message, labels: LabelledAmounts): Found? {
        val dueHits = m.hits.all(Tag.BILL_DUE)
        val generated = m.has(Tag.BILL_GENERATED)
        val billWord = m.has(Tag.BILL_WORD)
        val biller = m.sender.sectorIs(*BILLERS)
        if (!billWord && dueHits.isEmpty() && !(biller && m.has(Tag.BILL_PAID))) return null
        val minimum = labels.first(Label.MINIMUM)
        val amount = labels.first(Label.TOTAL_DUE) ?: labels.first(Label.EVENT) ?: labels.first(Label.BALANCE).takeIf { billWord } ?: bare(m, dueHits)
        val request = BillProof.isRequest(m)
        if (!request && amount != null && paidAgainst.containsMatchIn(m.f)) return Found(Detail.Bill(billerName(m), amount.money, null, null, Accounts.find(m, false), category(m), paid = true), 0.9f)
        if (!request && (biller || m.low.contains("your payment of")) && amount != null && !m.sender.sectorIs("bank", "wallet") && theyGotIt.containsMatchIn(m.f)) return Found(Detail.Bill(billerName(m), amount.money, null, null, Accounts.find(m, false), category(m), paid = true), 1.35f)
        if (amount == null && !billWord && m.has(Tag.ORDER_WORD)) return null
        if (!request && cardPaid.containsMatchIn(m.f) && amount != null && biller && !ownPayment.containsMatchIn(m.f)) {
            return Found(Detail.Bill(billerName(m), amount.money, null, null, Accounts.find(m, false), category(m), paid = true), 1.35f)
        }

        // "recharge now" is a sales line unless the message also gives the last day.
        val reminder = dueHits.isNotEmpty() && dueHits.all { m.low.startsWith("recharge", it.start) }
        if (reminder && dueDate(m, dueHits) == null) return null
        if (amount == null && !billWord && !m.has(Tag.BILL_CARD) && !m.low.contains("payment")) return null
        val received = !request && biller && (!m.sender.sectorIs("bank") || m.has(Tag.BILL_CARD) && m.has(Tag.BILL_PAID)) && billWord && amount != null && dueHits.none { it.start > amount.start } && m.has(Tag.TXN_CREDIT) && m.low.any(::isIndic) && !m.has(Tag.TXN_FAILED, Tag.TXN_UPCOMING, Tag.TXN_REFUND)
        if (received && dueDate(m, dueHits) == null) return Found(Detail.Bill(billerName(m), amount!!.money, null, null, Accounts.find(m, false) ?: connection(m), category(m), paid = true), if (m.sender.sectorIs("bank")) 1.35f else 0.9f)

        val firmDue = dueHits.any { h -> m.low.substring(h.start, h.end).let { !it.startsWith("pay ") && !it.startsWith("please") && !it.startsWith("kindly") } }
        val paid = !request && m.has(Tag.BILL_PAID) && !(firmDue && (minimum != null || dueDate(m, dueHits) != null)) && !m.has(Tag.TXN_FAILED, Tag.TXN_PENDING, Tag.TXN_UPCOMING)
        if (paid) {
            if (!biller && !(billWord && !ownPayment.containsMatchIn(m.f) && !m.has(Tag.INSTR_UPI))) return null
            if (amount == null) return null
            return Found(Detail.Bill(billerName(m), amount.money, null, null, Accounts.find(m, false), category(m), paid = true), if (biller) 0.9f else 0.75f)
        }
        if (ownPayment.containsMatchIn(m.f) && !m.has(Tag.TXN_UPCOMING) && !(minimum != null)) return null
        val due = dueDate(m, dueHits)
        if (due == null && amount == null && minimum == null) return null
        var score = 0
        if (billWord) score += 2
        if (dueHits.isNotEmpty()) score += 2
        if (generated) score += 1
        if (due != null) score += 2
        if (amount != null) score += 1
        if (minimum != null) score += 2
        if (biller) score += 1
        if (score < 4 || (dueHits.isEmpty() && !generated && !(billWord && amount != null && due != null))) return null
        return Found(
            Detail.Bill(billerName(m), amount?.money, minimum?.money, due?.at, Accounts.find(m, false) ?: connection(m), category(m), paid = false, dueDayOnly = due?.dayOnly ?: true),
            if (score >= 6) 0.95f else 0.8f,
        )
    }

    private fun bare(m: Message, dueHits: List<Hit>): Amount? {
        if (dueHits.isEmpty() && !m.has(Tag.BILL_MIN)) return null
        return bare(m)
    }

    private fun bare(m: Message): Amount? {
        for (h in m.hits.all(Tag.BILL_WORD) + m.hits.all(Tag.BILL_TOTAL) + m.hits.all(Tag.MEAN_BILL)) {
            val g = bareAmount.find(m.f, m.low.substring(h.end, minOf(m.low.length, h.end + 40)))?.groups?.get(1) ?: continue
            val at = h.end + g.range.first
            val end = h.end + g.range.last + 1
            if (label.containsMatchIn(m.f, m.low.substring(h.end, at)) || m.low.getOrNull(end) in 'a'..'z') continue
            if (m.time.dates.any { !it.relative && it.start < end && at < it.end } || m.time.times.any { it.start < end && at < it.end }) continue
            return Readers.money.plain(g.value, m.input.region)?.let { Amount(at, end, it) }
        }
        return null
    }

    /** A phone bill names the number: its last four digits. */
    private fun connection(m: Message): String? =
        if (m.sender.sectorIs("telecom", "broadband", "dth") || m.has(Tag.BILL_WORD) && m.low.contains("postpaid")) phoneNumber.find(m.f)?.value?.takeLast(4) else null

    private class Due(val at: Long, val dayOnly: Boolean)

    private fun dueDate(m: Message, dueHits: List<Hit>): Due? {
        (inDays.find(m.f) ?: daysLeft.find(m.f))?.let { return Due(m.time.dayOf(m.time.received.toLocalDate().plusDays(it.groupValues[1].toLong())), true) }
        val today = m.time.received.toLocalDate()
        val dates = m.time.dates
        if (dates.isEmpty()) return null
        val strong = dueHits.filter { h -> DUE_LEAD.any { m.low.substring(h.start, h.end).contains(it) } || isIndic(m.low[h.start]) }
        val best = strong.firstNotNullOfOrNull { h -> dates.filter { it.start >= h.start && it.start - h.end <= 30 }.minByOrNull { it.start } }
            ?: dates.firstOrNull { d -> m.before(d.start, 22).let { b -> b.trimEnd().endsWith("by") || b.trimEnd().endsWith("before") || b.contains("due") || b.trimEnd().endsWith("till") } }
            ?: strong.firstNotNullOfOrNull { h -> dates.filter { it.end <= h.start && h.start - it.end <= 24 }.maxByOrNull { it.end } }
            ?: dates.filter { !it.date.isBefore(today) && (!it.relative || dueHits.isNotEmpty()) }.maxByOrNull { it.date }
            ?: return null
        val time = m.time.timeFor(best, 14) ?: dates.filter { it.date == best.date }.firstNotNullOfOrNull { m.time.timeFor(it, 14) }
        return if (time != null && time.exact) Due(m.time.moment(best, time)!!, false) else Due(m.time.dayOf(best.date), true)
    }

    private fun billerName(m: Message): String? {
        val brand = m.sender.brand
        if (brand != null && brand.sector != "wallet") return if (brand.sector == "bank" && m.has(Tag.BILL_CARD)) brand.name + " Credit Card" else brand.name
        m.hits.all(Tag.SHOP).firstOrNull { m.data.shops[it.value].let { s -> s.name != null && s.category in listOf("Bills", "Recharge") } }?.let { return m.data.shops[it.value].name }
        m.hits.all(Tag.BRAND_NAME).firstOrNull { m.data.brands[it.value].sector in BILLERS }?.let { return m.data.brands[it.value].name }
        return Near.ownLabel(m)?.let { Names.clean(it) } ?: billerFrom.findInText(m.f)?.let { Names.clean(it.groupValues[1]) } ?: brand?.name
    }

    fun category(m: Message): String {
        val sector = m.sender.brand?.sector
        val shops = m.hits.all(Tag.SHOP).map { m.data.shops[it.value].category }
        val sells = SpendRules.ofSender(m)
        val loan = m.has(Tag.BILL_WORD) && loanWord.containsMatchIn(m.f) && !m.has(Tag.BILL_CARD)
        return when {
            loan || sector == "loan" -> "EMI/Loan"
            sector == "telecom" && planWord.containsMatchIn(m.f) && !m.low.contains("postpaid") && !m.low.contains("bill") -> "Recharge"
            sells != null -> sells
            m.has(Tag.BILL_CARD) && sector in listOf("bank", "card") -> "Bills"
            "Education" in shops || m.has(Tag.SERVICE_SCHOOL) && feeWord.containsMatchIn(m.f) -> "Education"
            "Rent" in shops || m.low.contains("maintenance") -> "Rent"
            "SIP/Investment" in shops -> "SIP/Investment"
            else -> SpendRules.ofText(m, false) { false } ?: "Bills"
        }
    }

    companion object {
        val BILLERS = arrayOf("telecom", "broadband", "dth", "power", "gas", "water", "insurance", "card", "loan", "bank", "school", "gov")
        private val DUE_LEAD = listOf("due", "by", "before", "last date", "payable")
    }
}
