package com.dhananjaytech.messages.intel

internal class Link(val start: Int, val end: Int, val url: String, val host: String)

/** One message with everything that several readers need. Built once per call. */
internal class Message(val input: SmsInput, val data: IntelData, val sender: Sender, money: MoneyReader) {
    val f = Folded.of(input.body)
    val text: String get() = f.text
    val low: String get() = f.low
    val hits: Hits = data.index.find(f.low)
    val time = When(f, hits, input)
    val links: List<Link> = Links.find(f)
    /** Amounts, without digits that belong to a link. */
    val amounts: List<Amount> = money.read(f, input.region).filter { a -> links.none { a.start < it.end && it.start < a.end } }

    /** What the first sentence with an amount says about the account, or null. */
    val side: AccountSide? by lazy(LazyThreadSafetyMode.NONE) {
        amounts.take(4).map { AccountSide.sentence(this, it.start, it.end) }.distinct().firstNotNullOfOrNull { sideOf(low.substring(it.first, it.last + 1)).takeIf { side -> side.any && !side.resting } }
            ?: if (amounts.size == 1 && length < 200) sideOf(low).takeIf { (it.intoOwn || it.outOfOwn) && !it.resting } else null
    }

    val labels: LabelledAmounts by lazy(LazyThreadSafetyMode.NONE) { LabelledAmounts(this) }
    /** What [TransactionReader] found, for the callers that ask again. */
    val payments = arrayOfNulls<TransactionReader.Answer>(2)

    private val sides = HashMap<String, AccountSide>(4)
    /** [AccountSide.of], read once for each sentence. */
    fun sideOf(part: String): AccountSide = sides.getOrPut(part) { AccountSide.of(f, part) }

    /** A mobile or a toll free number of India stands in the text. */
    val hasPhone: Boolean by lazy(LazyThreadSafetyMode.NONE) { phoneInText.containsMatchIn(f) }
    /** The sender writes their own number into the text, as advertisements do. */
    val hasOwnNumber: Boolean by lazy(LazyThreadSafetyMode.NONE) {
        val own = if (sender.info.isPhoneNumber) input.sender.filter { it.isDigit() }.takeLast(9) else ""
        own.length == 9 && low.replace(" ", "").replace("-", "").contains(own)
    }

    fun has(tag: Tag) = hits.has(tag)
    fun has(vararg tags: Tag) = hits.has(*tags)
    fun count(tag: Tag) = hits.count(tag)

    /** True when a phrase of [tag] stands within [reach] characters before [at]. */
    fun tagBefore(tag: Tag, at: Int, reach: Int): Hit? = hits.all(tag).lastOrNull { it.end <= at && at - it.end <= reach }
    fun tagAfter(tag: Tag, at: Int, reach: Int): Hit? = hits.all(tag).firstOrNull { it.start >= at && it.start - at <= reach }
    fun tagNear(tag: Tag, start: Int, end: Int, reach: Int) = tagBefore(tag, start, reach) ?: tagAfter(tag, end, reach)

    private companion object { val phoneInText = Rx("""(?<!\d)(?:\+?91[ -]?)?[6-9]\d{4}[ -]?\d{5}(?!\d)|1800[ -]?\d{3}[ -]?\d{3,4}""") }

    /** The part of [low] just before [at], for a look at the last words. */
    fun before(at: Int, size: Int) = low.substring(maxOf(0, at - size), at)
    fun after(at: Int, size: Int) = low.substring(minOf(at, low.length), minOf(low.length, at + size))
}

internal object Links {
    private val withScheme = Rx("""(?:https?://|www\.)[^\s<>"']{3,}""")
    private val bare = Rx("""(?<![@a-z0-9._/-])[a-z0-9-]{1,60}(?:\.[a-z0-9-]{1,60}){0,3}\.([a-z]{2,10})(?![a-z0-9@-])(?:/[^\s<>"']*)?""")
    private val endings = ("com in org net co io me ly gl app link info biz gov edu page dev ai bank sbi life money store shop xyz top icu club online site " +
        "click live buzz loan work tk ml ga cf gq vip win cc rest cam monster quest cyou sbs bond lol fun space website ru cn uk us ca au ae sg de fr pk bd lk np my id " +
        "at gd gy sh to tv st be do im so example gle inc art pro one tech cloud media news travel center support care help cards bike").split(' ').toSet()

    fun find(f: Folded): List<Link> {
        val s = f.low
        if ('.' !in s) return emptyList()
        val out = ArrayList<Link>(2)
        for (m in withScheme.findAll(f)) add(out, f, m.range.first, m.range.last + 1)
        for (m in bare.findAll(f)) {
            if (m.groupValues[1] !in endings || out.any { m.range.first < it.end && it.start <= m.range.last }) continue
            val host = m.value.substringBefore('/')
            if (host.none { it in 'a'..'z' && it != '.' } || host.substringBeforeLast('.').none { it in 'a'..'z' }) continue
            val ending = m.range.first + host.length - m.groupValues[1].length
            // "paid today.In case of doubt" is the end of a sentence, not a link.
            if (f.text[ending].isUpperCase() && f.text[m.range.first].isLowerCase()) continue
            if ('/' !in m.value && f.text[ending].isUpperCase() && !f.text[ending + 1].isUpperCase()) continue
            add(out, f, m.range.first, m.range.last + 1)
        }
        return out.sortedBy { it.start }
    }

    private fun add(out: ArrayList<Link>, f: Folded, start: Int, rawEnd: Int) {
        var end = rawEnd
        while (end > start && f.low[end - 1] in ".,;:!?)]}'\"*>\u0964") end--
        if (end - start < 4) return
        // For a browser a "\" ends the site like a "/": "evil.example\@bank.example" opens the first one.
        val host = f.low.substring(start, end).let { if (it.startsWith("http://") || it.startsWith("https://")) it.substringAfter("://") else it }.takeWhile { it !in "/\\?#" }.substringAfterLast('@').substringBefore(':').removePrefix("www.")
        if (host.isNotEmpty()) out += Link(start, end, f.text.substring(start, end), host)
    }

    fun isUnder(host: String, domain: String) = host == domain || (host.length > domain.length && host.endsWith(domain) && host[host.length - domain.length - 1] == '.')
}

/** Reads what stands next to a word from the lists: booking numbers, the label in front, the words before the date. */
internal object Near {
    private val code = Rx("""^[ \t:#.,(/*-]{0,5}(?:(?:id|no|number|is|code|ref)[ :#.-]{1,3}){0,2}([A-Za-z0-9][A-Za-z0-9-]{3,23})(?![A-Za-z0-9])""")

    /** "Ref DO6612", "Conf# AMC99201", "बुकिंग आईडी: BMS44109". */
    fun reference(m: Message, tag: Tag): IntRange? {
        for (h in m.hits.all(tag)) {
            val g = code.find(m.f, m.text.substring(h.end, minOf(m.text.length, h.end + 40)))?.groups?.get(1) ?: continue
            val range = h.end + g.range.first..h.end + g.range.last
            if (isCode(g.value) && free(m, range)) return range
        }
        return null
    }

    private val goods = Rx("""(parcel|package|\bpkg|shipment|consignment|courier|\bawb|tracking|article|speed post|पार्सल|पैकेज|पॅकेज|पॅकेट|कुरिअर|कूरियर|પાર્સલ|કુરિયર|பார்சல்|கூரியர்|పార్సిల్|పార్శిల్|కొరియర్|পার্সেল|কুরিয়ার|ಪಾರ್ಸೆಲ್|ಕೊರಿಯರ್|പാഴ്സൽ|പാർസൽ|കൊറിയർ|ਪਾਰਸਲ|ਕੋਰੀਅਰ|پارسل|colis|\bpaket|pakket|kargo|gönderi|sendung|envío|encomenda|encomienda|przesyłk|paczk|pacco|spedizione|kiriman|посылк)|order|\bordr|ऑर्डर|आर्डर|ઓર્ડર|ஆர்டர்|ఆర్డర్|অর্ডার|ಆರ್ಡರ್|ഓർഡർ|ਆਰਡਰ|آرڈر|pedido|commande|bestell|ordine|sipariş|zamówieni|pesanan|заказ""", fold = true)

    /** "Shipment 7918" and "AWB 7918" are the courier's number, "order 7918" is the shop's. Null = no such word stands before it. */
    fun isCourierNumber(m: Message, at: Int): Boolean? = goods.findAll(m.f, m.before(at, 32)).lastOrNull()?.let { it.groups[1] != null }

    fun text(m: Message, range: IntRange) = m.text.substring(range.first, range.last + 1)

    private fun isCode(s: String): Boolean {
        val digits = s.count { it in '0'..'9' }
        val letters = s.count { it.isLetter() }
        if (digits == 0) return s.length == 6 && s == s.uppercase()
        return if (letters > 0) digits >= 2 && s == s.uppercase() else digits >= 6
    }

    private fun free(m: Message, r: IntRange) =
        m.time.dates.none { it.start <= r.last && r.first < it.end } && m.amounts.none { it.start <= r.last && r.first < it.end } && m.time.times.none { it.start <= r.last && r.first < it.end }

    /** "Dishoom: Table for 2..." has the label "Dishoom" and the body after it. */
    fun label(m: Message): IntRange? {
        val at = m.text.indexOf(':')
        if (at !in 2..48 || m.text[at - 1].isDigit()) return null
        val from = m.text.lastIndexOfAny(charArrayOf('.', '!', '\n'), at).let { if (it < 0 || m.text.getOrNull(it + 1) != ' ') 0 else it + 1 }
        return from until at
    }

    /** The label, but only when the sender's own header starts the same way, so a text cannot claim any name. */
    fun ownLabel(m: Message): String? {
        val header = m.sender.header?.lowercase()?.filter { it.isLetterOrDigit() } ?: return null
        if (m.sender.info.isPhoneNumber || header.length < 3) return null
        val end = label(m)?.last?.plus(1) ?: minOf(m.text.length, 30)
        val name = m.text.substring(0, end).trim()
        val size = minOf(5, header.length)
        val plain = name.lowercase().filter { it.isLetterOrDigit() }
        if (!plain.startsWith(header.take(size)) && !(plain.length >= 3 && header.startsWith(plain))) return null
        if (label(m) != null) return name
        var letters = 0
        val cut = name.indexOfFirst { if (it.isLetterOrDigit()) letters++; letters > header.length }
        return (if (cut < 0) name else name.substring(0, cut)).trim().ifEmpty { null }
    }

    /** Text from the label to the first date or time: usually the title and the place. */
    fun beforeDate(m: Message): String? {
        val from = label(m)?.last?.plus(2) ?: 0
        val end = listOfNotNull(m.time.dates.firstOrNull { it.start > from }?.start, m.time.times.firstOrNull { it.start > from }?.start, m.hits.all(Tag.DAYPART).firstOrNull { it.start > from }?.start).minOrNull() ?: return null
        return m.text.substring(from, end).trim().ifEmpty { null }
    }
}

/** Reads and tidies names of shops, people and places. */
internal object Names {
    private val stop = Rx(
        """\n|[;,(|]|\.(?=\s|$)|\s-\s|\s(?:on|via|ref|refno|upi|avl|avbl|bal|dated|dt|using|thru|through|by|for|at|is|has|have|was|will|info|not|if|with|and|from|to|in|rrn|utr|txn|your|you|successful|successfully|failed|credited|debited|towards|of|link|call|download|the|as|against|ending|valid|please|order|hai|ko|se|ke|ka|has been|due|today|tomorrow|kindly|now)(?=[\s.:]|$)|\s(?=\d{1,2}[-/:]\d)|\s(?=\d{6,})|[.!?]$|[:"]|\.(?=[A-Z][a-z]+\s)"""
    )
    private val honorific = Rx("""^(?:m/s|mr|mrs|ms|shri|smt)\.?\s+(?=\S)""", ignoreCase = true)
    private val generic = setOf(
        "your", "you", "a/c", "ac", "acct", "account", "bank", "upi", "card", "beneficiary", "the", "merchant", "vpa", "us", "self", "pay", "mobile", "any", "our", "this",
        "it", "me", "my", "wallet", "savings", "credit", "debit", "a", "an", "linked", "online", "successful", "all", "avoid", "know", "block", "view", "complete", "proceed",
        "enjoy", "continue", "verify", "login", "add", "confirm", "receive", "sms", "report", "dispute", "one", "get", "be", "customer", "customer care", "atm", "transaction", "payment", "txn",
        "rs", "inr", "bank account", "registered", "order", "no", "id", "neft", "imps", "rtgs", "date", "anyone", "minimum", "check", "track", "activate", "raise",
    )
    private val keepUpper = setOf("LIC", "EMI", "SIP", "ATM", "UPI", "IRCTC", "BSES", "PVR", "INOX", "DTH", "KFC", "HDFC", "ICICI", "SBI", "AXIS", "PNB", "IDFC", "TCS", "NSE", "BSE", "USA", "IT", "AC", "TV", "II", "III", "IV", "CSMT", "MG", "FC", "JM", "MSEDCL", "BESCOM", "RTO", "AJIO", "OYO", "IKEA", "H&M", "ACT")

    fun readAt(text: String, from: Int, max: Int = 48): String? {
        var i = from
        while (i < text.length && text[i] in " :.-*\"'") i++
        if (i >= text.length) return null
        val slice = text.substring(i, minOf(text.length, i + max))
        val lowSlice = slice.lowercase()
        val end = stop.find(lowSlice, 1)?.range?.first ?: slice.length
        return clean(slice.substring(0, minOf(end, slice.length)))
    }

    fun clean(raw: String): String? {
        val name = honorific.replace(raw.trim(' ', '.', '-', '*', ':', '\'', '"', '/', '_', '#', ','), "").trim()
        if (name.length < 2 || name.length > 48) return null
        if (name.count { it.isLetter() } < 2) return null
        val low = name.lowercase()
        val first = low.substringBefore(' ')
        if (low in generic || first in generic) return null
        if (first.startsWith("a/c") || first.startsWith("xx") || first.startsWith("rs.")) return null
        return title(name)
    }

    /** "RAHUL KUMAR" becomes "Rahul Kumar"; mixed case stays. */
    fun title(name: String): String {
        if (name.any { it in 'a'..'z' }) return name
        return name.split(' ').joinToString(" ") { w ->
            when {
                w in keepUpper || w.length <= 2 || w.none { it in "AEIOUY" } && w.length <= 4 -> w
                w.any { it.isDigit() } -> w
                else -> w.lowercase().replaceFirstChar { it.uppercaseChar() }
            }
        }
    }
}
