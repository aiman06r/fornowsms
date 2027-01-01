package com.dhananjaytech.messages.intel

/**
 * The spending category of a payee, a payment or another message: the rules of SpendSense on the words of merchants.txt.
 * A health word comes first, then a known shop, then the last word of the name, because a "School Canteen" sells food.
 * Words inside a longer one count too ("citypetrolpump").
 */
internal object SpendRules {
    private const val HEALTH = "Health"
    private const val HOTEL = "hotel"
    /** Money that comes in. A payment that goes out is never one of these. */
    val INCOME = setOf("Salary", "Interest", "Commission", "Part-time Work", "Refund", "Cashback")
    /** Every trade uses these words, so any other word says more: "Sai Medical Store", "Hotel Om Petrol Pump". */
    private val WEAK = setOf("store", "stores", "mall", "mart", "traders", "emporium", "collection", "installment", "instalment", HOTEL)
    /** Health, but the word beside it can say more: "Fitness Cafe". */
    private val SPORT = setOf("gym", "fitness")

    // ---- Payments

    /** What the name of a payee says. Null when it says nothing. */
    fun ofName(name: String, data: IntelData): String? {
        val low = Folded.plain(name)
        val found = data.index.find(low)
        val all = found.all(Tag.SHOP)
        val hits = all.filter { !isPlace(low, it) && !isHandle(low, it) && !otherTrade(low, it, data) && data.shops[it.value].category !in INCOME }
        pick(low, hits, data, inside(low, true) { start, end -> all.any { it.start < end && start < it.end } })?.let { return it }
        if (found.all(Tag.BRAND_NAME).any { data.brands[it.value].sector == "gas" && !isPlace(low, it) && !isHandle(low, it) }) return "Bills"
        return PAYEES[withoutForm(low)] ?: trade(low) ?: HEALTH.takeIf { isDoctor(low) }
    }

    /** What a shop from the list sells. "Titan Hospital" is no shop for watches. */
    fun ofShop(m: Message, shop: Hit): String? {
        val next = m.hits.all(Tag.SHOP).firstOrNull { it.start == shop.end + 1 }
        if (next != null && isMedical(m.low, next, m.data) && !isPlace(m.low, next)) return HEALTH
        return renewed(m, product(m.low, shop, m.data))
    }

    /** The same phone company sells prepaid recharges and sends monthly bills. */
    private fun product(low: String, shop: Hit, data: IntelData): String {
        val category = data.shops[shop.value].category
        return when (category) {
            "Bills" -> if (wordAt(low, shop.end) in PREPAID) "Recharge" else category
            "Recharge" -> if (wordAt(low, shop.end) in MONTHLY) "Bills" else category
            else -> category
        }
    }
    private val PREPAID = setOf("prepaid", "recharge", "topup")
    private val MONTHLY = setOf("postpaid", "broadband", "fibre", "fiber", "fibernet")

    /** Google Play sells games and films. It is a subscription only when the message says so. */
    private fun renewed(m: Message, category: String?): String? =
        if (category == "Entertainment" && ("google play" in m.low || "googleplay" in m.low) && RENEWS.any { it in m.low }) "Subscriptions" else category
    private val RENEWS = listOf("subscription", "autopay", "auto-pay", "auto pay", "mandate", "recurring", "standing instruction", "renew")

    /** What the words of a payment or a bill say, without the sender's own name and without [isAside]. [named] = it has a payee, and a hotel in the text is then not the shop. */
    fun ofText(m: Message, named: Boolean, own: (Hit) -> Boolean): String? {
        val all = m.hits.all(Tag.SHOP)
        val hits = all.filter { h -> m.data.shops[h.value].category.let { it !in INCOME && it != "Gifts & Rewards" && it != "Business" } && !own(h) && !isAside(m, h) && !(named && word(m.low, h) == HOTEL) }
        // The first word is the nearest to the payment.
        val picked = pick(m.low, hits.asReversed(), m.data, inside(m.low, false) { start, end -> all.any { it.start < end && start < it.end } || m.links.any { it.start < end && start < it.end } || isHelp(m.low, start) })
        if (picked != null) return renewed(m, picked)
        // A transit wallet names the purpose of the fare even when the named counterparty is the toll plaza.
        if (all.any { m.data.shops[it.value].category == "Travel" && wordAt(m.low, it.end) == "wallet" && !isPlace(m.low, it) && !isHelp(m.low, it.start) }) return "Travel"
        // The payee reader can stop at the full stop in "Dr. A Sen". In a statement DR by itself means debit.
        for (h in m.hits.all(Tag.TYPE_DOCTOR)) {
            val lead = m.before(h.start, 4).trim()
            if ((lead == "at" || lead == "to") && !isAside(m, h) && isDoctor(m.after(h.start, 48))) return HEALTH
        }
        return localTrade(m.low)
    }

    /** What the company that writes sells. Null for a bank and for a sender that nobody knows. */
    fun ofSender(m: Message): String? {
        val brand = m.sender.brand ?: return null
        val sells = TransactionReader.SECTOR_CATEGORY[brand.sector] ?: return null
        // Star Health, and the health policy of any other insurer.
        if (brand.sector == "insurance") return if (healthWords(m) || ofName(brand.name, m.data) == HEALTH) HEALTH else sells
        // "Your Swiggy Instamart order": the longer name of the company says more than the company.
        return m.hits.all(Tag.SHOP).firstOrNull { h -> word(m.low, h).startsWith(brand.name.lowercase() + " ") && m.links.none { it.start <= h.start && h.end <= it.end } }?.let { m.data.shops[it.value].category } ?: sells
    }

    /** A company that sells one thing knows better than the words of its message. */
    fun ofTrade(m: Message): String? = ofSender(m)?.takeIf { it !in ANYTHING }
    private val ANYTHING = setOf("Bills", "Shopping", "EMI/Loan", "SIP/Investment")

    /** "Payment of INR 4,000 received towards your Axis Bank Credit Card": the bill of the card. The shops were paid before. */
    fun isCardBill(m: Message): Boolean = isCardBill(m.low)

    /** [low] = the message in small letters. */
    fun isCardBill(low: String): Boolean {
        val card = low.indexOf("credit card")
        if (card < 0) return false
        val before = low.substring(0, card)
        val lead = CARD_LEADS.maxOf { before.lastIndexOf(it) }
        return lead >= 0 && card - lead < 60 && '.' !in before.substring(lead) && before.lastIndexOf("payment", lead) >= 0
    }
    private val CARD_LEADS = listOf("towards ", "against ", "for your ", "to your ", "on your ")

    private fun healthWords(m: Message) = m.hits.all(Tag.SHOP).any { isMedical(m.low, it, m.data) }

    // ---- Messages that are no payment

    /**
     * What a message is about when it is not a payment: an appointment, an order, a report. Null when no word says it
     * clearly, for everything a person writes, and for the kinds that have a place of their own.
     */
    fun topic(m: Message, kind: MessageKind, detail: Detail?): String? {
        if (kind !in WITH_TOPIC || detail is Detail.Transaction || m.sender.info.isPhoneNumber || m.input.isSavedContact) return null
        if (detail is Detail.Bill) return detail.spendCategory.takeIf { it != "Bills" } // Bills have a tab of their own.
        val sector = m.sender.brand?.sector
        if (sector != null && sector !in OPEN) return ofSender(m)?.takeIf { it in TOPICS && (it != "Shopping" || kind == MessageKind.ORDER) }
        fun relevant(tag: Tag) = !m.has(tag) || m.hits.all(tag).any { !isAside(m, it) }
        when ((detail as? Detail.Event)?.type) {
            Detail.Event.Type.DOCTOR -> if (relevant(Tag.TYPE_DOCTOR)) return HEALTH
            Detail.Event.Type.TABLE -> if (relevant(Tag.TYPE_TABLE)) return "Food"
            Detail.Event.Type.FILM, Detail.Event.Type.SHOW -> return "Entertainment"
            else -> Unit
        }
        // "Your order from Netmeds is out for delivery", from the courier.
        if (kind == MessageKind.ORDER) ofText(m, false) { false }?.takeIf { it in TOPICS }?.let { return it }
        // Places in the text: "hospital" is in two lists and counts once.
        fun clues(tag: Tag, isOne: (Hit) -> Boolean) = (m.hits.all(tag) + m.hits.all(Tag.SHOP).filter(isOne)).filterNot { isAside(m, it) }.distinctBy { it.start }.size
        val health = clues(Tag.TYPE_DOCTOR) { m.data.shops[it.value].category == HEALTH } + CARE.count { it in m.low } * 2
        val food = clues(Tag.TYPE_TABLE) { m.data.shops[it.value].category == "Food" } + MEALS.count { it in m.low } * 2
        val school = clues(Tag.SERVICE_SCHOOL) { m.data.shops[it.value].category == "Education" } + LESSONS.count { it in m.low } * 2
        return when {
            maxOf(health, food, school) < 2 -> singleClue(m)
            school >= health && school >= food -> "Education"
            health >= food -> HEALTH
            else -> "Food"
        }
    }

    /** [now] with its topic, after the model changed what the message is. */
    fun again(input: SmsInput, now: SmsInsight): SmsInsight = try {
        now.copy(topic = topic(Message(input, Readers.data, Readers.senders.read(input.sender, input.region), Readers.money), now.kind, now.detail))
    } catch (e: RuntimeException) {
        now
    }

    private val WITH_TOPIC = setOf(MessageKind.BILL, MessageKind.ORDER, MessageKind.APPOINTMENT, MessageKind.SERVICE, MessageKind.TRANSACTION)
    /** What a tab can collect besides payments. Bills and trips have their own tabs. */
    private val TOPICS = setOf(HEALTH, "Food", "Groceries", "Shopping", "Entertainment", "Education", "Fuel", "SIP/Investment")
    /** These write about the things of others. */
    private val OPEN = setOf("courier", "gov")
    private val CARE = listOf("lab report", "blood test", "test report", "blood report", "prescription", "discharge summary", "dear patient", "patient name", "patient id", "your medicine", "health insurance", "health check", "mediclaim", "sample collect", "diagnostic lab", "diagnostic cent")
    private val LESSONS = listOf("homework", "unit test", "class teacher", "parent teacher", "parent-teacher", "report card", "term fee", "time table", "timetable")
    private val MEALS = listOf("food order", "your meal", "table booking", "dine-in", "dine in", "home chef")

    /** A clinic, a speciality or a named provider is sufficient. A lone "hospital" can be a landmark. */
    private fun singleClue(m: Message): String? {
        for (h in m.hits.all(Tag.SHOP)) {
            val shop = m.data.shops[h.value]
            if (shop.category in CARE_OR_FOOD &&
                (shop.name != null || word(m.low, h) in CLEAR_TRADES) && !isAside(m, h)) return shop.category
        }
        if (m.hits.all(Tag.TYPE_DOCTOR).any { word(m.low, it) in SPECIALISTS && !isAside(m, it) }) return HEALTH
        return localTrade(m.low)
    }
    private val CLEAR_TRADES = setOf("clinic", "clinics", "polyclinic", "pharmacy", "pathology", "diagnostics", "dentist", "restaurant", "restaurants", "canteen", "tiffin", "tiffins", "bakery", "dhaba", "tea stall")
    private val SPECIALISTS = setOf("physician", "paediatrician", "pediatrician", "cardiologist", "dermatologist", "gynaecologist", "surgeon", "vaccination", "dialysis")

    // ---- One name or text

    /** [hits] in the order of their weight, the best one last. */
    private fun pick(low: String, hits: List<Hit>, data: IntelData, inside: String?): String? {
        fun category(h: Hit) = data.shops[h.value].category
        if (hits.any { isMedical(low, it, data) }) return HEALTH
        hits.lastOrNull { data.shops[it.value].name != null }?.let { return product(low, it, data) }
        if (inside == HEALTH) return HEALTH
        hits.lastOrNull { word(low, it) !in WEAK }?.let { return category(it) }
        if (inside != null) return inside
        // In India a hotel is a place to eat, unless its name speaks of rooms.
        if (hits.any { word(low, it) == HOTEL }) return if (words(low).any { it in LODGING }) "Travel" else "Food"
        return hits.lastOrNull()?.let(::category)
    }

    private fun word(low: String, h: Hit) = low.substring(h.start, h.end)
    private fun words(low: String) = low.split(' ', '-', '.', ',', '/', '@', '_', '\n')
    private fun isMedical(low: String, h: Hit, data: IntelData) = data.shops[h.value].let { it.name == null && it.category == HEALTH } && word(low, h) !in SPORT

    private class Inside(val category: String, vararg val words: String)

    /** SpendSense's order: the first row wins. */
    private val INSIDE = listOf(
        Inside(HEALTH, "hospital", "clinic", "pharma", "chemist", "medical", "diagnostic", "patholog", "dental", "eyecare", "pathlab", "healthcare"),
        Inside("Education", "school", "college", "university", "tuition", "academy", "institute", "coaching", "edtech"),
        Inside("Fuel", "petrol", "diesel", "fuel", "carwash"),
        Inside("Bills", "electricity", "broadband", "postpaid", "waterbill", "metrowater", "gasbill", "internet", "wifi"),
        Inside("Travel", "metro", "travels", "airlines", "airways", "parking", "fastag", "busticket", "buspass", "busservice", "citybus"),
        Inside("Food", "restaurant"),
    )
    /** Longer words that hold one of the above and mean something else. */
    private val OTHERS = listOf("hospitality", "chemistry", "accidental", "incidental", "occidental", "transcendental", "internetbanking", "metropol")

    /** The first row of [INSIDE] with a word that stands in a word of [low]. [skip] = the word is a hit of its own. [payee] = also words that a bank uses for itself. */
    private inline fun inside(low: String, payee: Boolean, skip: (start: Int, end: Int) -> Boolean): String? {
        var best = INSIDE.size
        var at = 0
        while (at < low.length) {
            if (low[at] !in 'a'..'z') { at++; continue }
            var end = at
            while (end < low.length && (low[end] in 'a'..'z' || low[end] in '0'..'9')) end++
            if (end - at >= SHORTEST) for (row in 0 until best) {
                val found = INSIDE[row].words.any { low.startsIn(it, at, end) && (it != "internet" || payee && !low.startsWith(" banking", end)) }
                if (found && OTHERS.none { low.startsIn(it, at, end) } && !skip(at, end)) { best = row; break }
            }
            at = end
        }
        return INSIDE.getOrNull(best)?.category
    }
    private const val SHORTEST = 4

    private fun String.startsIn(word: String, from: Int, to: Int): Boolean {
        for (i in from..to - word.length) if (startsWith(word, i)) return true
        return false
    }

    // ---- Words that do not name the shop

    /** This shop or trade is not where the money went: a link, a help line, the name of a card, a place on the map. */
    fun isAside(m: Message, h: Hit): Boolean =
        m.links.any { it.start < h.end && h.start < it.end } || isHandle(m.low, h) || isPlace(m.low, h) || isCardName(m.low, h) || isHelp(m.low, h.start) || otherTrade(m.low, h, m.data)

    /** A title or brand can open a longer business name. Stop at the next clause or landmark. */
    private fun otherTrade(low: String, h: Hit, data: IntelData): Boolean {
        val shop = if (h.tag == Tag.SHOP) data.shops[h.value] else null
        val brand = shop?.name != null && shop.category !in CARE_OR_FOOD
        val title = (h.tag == Tag.TYPE_DOCTOR || shop?.category == HEALTH) && word(low, h) in TITLES
        if (!brand && !title && shop?.category != "Food") return false
        var at = h.end
        repeat(3) {
            val next = wordAt(low, at)
            if (next.isEmpty() || next in LEADS || next in BESIDE || next in PRODUCTS) return false
            at += 1 + next.length
            if (brand) {
                if (next in CLEAR_TRADES && wordAt(low, at) !in STREETS) return true
            } else if (differentTrade(next)) return true
        }
        return false
    }
    private val TITLES = setOf("dr", "dr.", "doctor")
    private val CARE_OR_FOOD = setOf(HEALTH, "Food")
    private val TRADES = setOf("salon", "garage", "motors", "photography", "rentals", "hardware", "tyres", "repairs", "waterproofing")
    private fun differentTrade(word: String) = word in TRADES || word.startsWith("fix") && word != "fixed" && word != "fixing"

    /** "example1@airtel": the bank or the app of a UPI ID. */
    private fun isHandle(low: String, h: Hit) = h.start > 0 && low[h.start - 1] == '@'

    /** "Kirana, Hospital Road" and "Cafe near City School". */
    private fun isPlace(low: String, h: Hit): Boolean {
        if (wordAt(low, h.end) in STREETS) return true
        val before = low.substring(maxOf(0, h.start - 24), h.start).substringAfterLast(',').trim().split(' ').takeLast(3)
        return before.any { it.trimEnd('.') in BESIDE }
    }
    private val STREETS = setOf("road", "rd", "marg", "chowk", "naka", "nagar", "gate", "circle", "lane", "square", "junction")
    private val BESIDE = setOf("near", "opp", "opposite", "behind", "beside")

    /** "Swiggy HDFC Bank Credit Card at DMART": the card has the name of a shop. */
    private fun isCardName(low: String, h: Hit): Boolean {
        if (low.startsWith("at ", h.start - 3)) return false
        if (low.startsWith("amazon pay", h.start) && !low.startsWith("amazon pay india", h.start) && low.substring(0, h.start).trimEnd().substringAfterLast(' ') in WITH) return true
        var at = h.end
        repeat(4) {
            val word = wordAt(low, at)
            if (word in PRODUCTS) return true
            if (word.isEmpty() || word in LEADS) return false
            at += 1 + word.length
        }
        return false
    }
    private val PRODUCTS = setOf("bank", "card", "cards", "wallet", "later", "emi")
    private val LEADS = setOf("at", "to", "on", "from", "via", "by", "for", "in", "of", "with", "using", "is", "was", "has", "and", "ref", "upi", "rs", "inr")
    private val WITH = setOf("via", "using", "with", "through", "from")

    /** The word after one space at [at], or "". */
    private fun wordAt(low: String, at: Int): String {
        if (low.getOrNull(at) != ' ') return ""
        var end = at + 1
        while (end < low.length && low[end] in 'a'..'z') end++
        return low.substring(at + 1, end)
    }

    /** "Not you? Call 1800…", "For help visit the store": what follows is not about the payment. */
    private fun isHelp(low: String, at: Int): Boolean {
        val from = low.lastIndexOfAny(SENTENCE, at - 1).let { if (it < 0) 0 else it + 1 }
        if (from >= at) return false
        val lead = low.substring(from, at)
        return HELP.any { help ->
            val i = lead.indexOf(help)
            i >= 0 && (lead.substring(0, i).trimEnd().let { it.isEmpty() || it.last() in ",;:-" || it.substringAfterLast(' ') in ASKED })
        }
    }
    private val SENTENCE = charArrayOf('.', '!', '?', '\n')
    private val HELP = listOf("call ", "sms ", "visit ", "click ", "report ", "dial ", "download ", "contact ")
    private val ASKED = setOf("or", "help", "details", "queries", "query", "please", "pls", "plz", "kindly", "you", "dispute", "info", "support", "else")

    // ---- Names

    private val FORMS = setOf("ltd", "limited", "pvt", "private", "india", "app", "online", "services", "technologies", "com", "in")
    private fun withoutForm(low: String) = words(low).filter { it.isNotEmpty() }.dropLastWhile { it in FORMS }.joinToString(" ")

    /** "Dr Mehta" or "Dr. A Rao", but not "Dr 500". */
    private fun isDoctor(low: String): Boolean {
        if (!low.startsWith("dr ") && !low.startsWith("dr.")) return false
        val names = low.drop(3).trim().substringBefore('@').split(' ', '.', limit = 4).filter { it.isNotEmpty() }
        val first = names.firstOrNull() ?: return false
        val name = if (first.length == 1) names.getOrNull(1) ?: return false else first
        return name.length > 2 && name.all { it in 'a'..'z' } && !differentTrade(name)
    }

    /** Payee descriptions, not arbitrary mentions in the bank's text. */
    private fun trade(low: String): String? {
        val name = low.substringBefore('@')
        val parts = words(name)
        if (parts.any { it in BESIDE || differentTrade(it) && it !in RETAIL }) return null
        return when {
            parts.any { it in CARE_TRADES } && parts.none { it == "fibre" || it == "fiber" } || "eye centre" in name || "eye center" in name || "path lab" in name -> HEALTH
            parts.any { it in DISHES || it.endsWith("cafe") || it.endsWith("sweets") || it.endsWith("bhojanalaya") } -> "Food"
            parts.any { it in RETAIL } -> "Shopping"
            parts.any { it.endsWith("yatri") && it.removeSuffix("yatri") in TRANSPORT } -> "Travel"
            else -> localTrade(name)
        }
    }
    private val CARE_TRADES = setOf("ambulance", "optical", "optics", "surgical", "druggist", "druggists", "drugstore", "drugstores", "paediatrics", "pediatrics", "vaccination", "radiology", "cardiology", "oncology")
    private val DISHES = setOf("café", "dosa", "idli", "paratha", "noodles", "snacks", "thali", "momos", "samosa", "biryani")
    private val RETAIL = setOf("apparel", "clothing", "tyres", "tires", "hardware")
    private val TRANSPORT = setOf("rail", "bus", "metro", "cab", "air")
    private fun localTrade(low: String) = when {
        "औषधालय" in low || "दवाखाना" in low -> HEALTH
        "उपहारगृह" in low || "टिफिन" in low || "जेवणाचा डबा" in low || "உணவக" in low || "உணவு ஆர்டர்" in low -> "Food"
        else -> null
    }

    /** Common words that are a company only when they are the whole name of the payee. */
    private val PAYEES = listOf(
        "Food" to "mcd, ccd, dunkin, box8, faasos, oven story, lunch box, firangi bake", "Groceries" to "more, more retail, spencer, fresh",
        "Travel" to "bounce, vogo, revv, chalo, meru, yatra, vistara, trip", "Entertainment" to "aha, voot, steam, discovery, hungama, district, audible, discord, xbox, wynk, apple tv",
        "Bills" to "igl, mgl, pmc, act, torrent, utility", HEALTH to "apollo, manipal, max hospital, fortis, 1 mg", "Shopping" to "boat, jockey, woodland, fastrack, minimalist, apple, shoppers, trent",
        "SIP/Investment" to "cams, jar, nsdl, cdsl",
    ).flatMap { (category, names) -> names.split(", ").map { it to category } }.toMap()

    /** Words of a hotel to sleep in. */
    private val LODGING = setOf(
        "inn", "suites", "rooms", "lodge", "lodging", "stay", "stays", "booking", "residency", "taj", "vivanta", "oberoi", "trident", "leela", "itc", "marriott", "courtyard", "hyatt", "hilton",
        "sheraton", "westin", "radisson", "novotel", "ibis", "ginger",
    )
}

/** A bank thanks for a purchase too: "Payment of Rs 900 made on your Credit Card. Thank you for using your card." */
private fun hasArrived(low: String) = "received" in low || "credited" in low || "thank" in low && "using your" !in low && ("made on" !in low || "for your payment" in low)

/** "Payment of Rs 4,000 received towards your Axis Bank Credit Card", and not something that was paid with the card. Next to a condition a "Thank you" may only be polite. */
fun isCardPayment(text: String): Boolean = text.lowercase().let { low ->
    val rest = BillProof.withoutConditions(low)
    SpendRules.isCardBill(rest) && (if (rest == low) hasArrived(low) else "received" in rest || "credited" in rest || "thank you for your payment" in rest) && !BillProof.cameBack(low)
}
