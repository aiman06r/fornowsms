package com.dhananjaytech.messages.intel

import java.nio.ByteBuffer

/** The web addresses and other names are split only when they are asked for: few messages need them, and the list is long. */
internal class Brand(val name: String, val sector: String, val headers: List<String>, private val domainCell: String, private val aliasCell: String) {
    @Volatile private var domainList: List<String>? = null
    @Volatile private var aliasList: List<String>? = null
    val domains: List<String> get() = domainList ?: cells(domainCell).also { domainList = it }
    val aliases: List<String> get() = aliasList ?: cells(aliasCell).also { aliasList = it }
    @Volatile private var keyText: String? = null
    val key: String get() = keyText ?: ("brand:" + name.lowercase().map { if (it.isLetterOrDigit()) it else '-' }.joinToString("").trim('-')).also { keyText = it }
}

internal class Shop(val name: String?, val category: String, private val wordCell: String) {
    val words: List<String> get() = cells(wordCell)
}

/** "a, b" as a list. */
private fun cells(cell: String): List<String> = ArrayList<String>(4).also { split(cell, 0, cell.length, ',') { part -> if (part.isNotEmpty()) it += part } }

/** The trimmed parts of one line. A cold start reads some hundred lines, so this makes no list and no text on the way. */
private inline fun split(text: String, from: Int, to: Int, by: Char, part: (String) -> Unit) {
    var start = from
    while (true) {
        val end = text.indexOf(by, start).let { if (it < 0 || it > to) to else it }
        var a = start
        var b = end
        while (a < b && text[a].isWhitespace()) a++
        while (b > a && text[b - 1].isWhitespace()) b--
        part(text.substring(a, b))
        if (end == to) return
        start = end + 1
    }
}

/** How a country writes its phone numbers: its code, the digit in front of a national number, and how many digits follow. */
internal class PhonePlan(val code: String, val trunk: String, val digits: IntRange)

internal class CurrencyInfo(val code: String, val digits: Int)

/** Reads the data files once. The files are in src/main/resources/sms-intel and hold no code; words.bin is made from src/main/lists. */
internal class IntelData(private val read: (String) -> ByteArray) {
    val brands: List<Brand>
    val shops: List<Shop>
    val currencies: Map<String, CurrencyInfo>
    val currencyWords: Map<String, String>
    // Few messages need these three, so the first message after a cold start does not wait for them.
    val places: Map<String, String> by lazy { rows("places.txt").associate { "${it[0]}:${it[1]}" to it[2] } }
    val trains: Map<String, String> by lazy { rows("trains.txt").associate { it[0] to it[1] } }
    val replies: Map<String, List<String>> by lazy { rows("replies.txt").associate { "${it[0]}:${it[1]}" to it[2].split(';').map(String::trim) } }
    val phonePlans: Map<String, PhonePlan>
    val trustedSuffixes: List<String>
    val shorteners: Set<String>
    val riskyEndings: Set<String>
    private val byHeader = HashMap<String, Brand>()
    private val words by lazy { Words(ByteBuffer.wrap(read("words.bin"))) }
    val index: PhraseIndex get() = words.index
    val judge: KindJudge get() = words.judge

    private class Words(file: ByteBuffer) {
        val index = PhraseIndex(file)
        val judge = file.asFloatBuffer().let { all -> KindJudge(Array(KindJudge.SIZE) { FloatArray(KindJudge.KINDS.size).also(all::get) }) }
    }

    init {
        brands = rows("brands.txt").map { c ->
            Brand(c[0], c[1], cells(c[2]), c[3], c[4])
        }
        brands.forEach { b -> b.headers.forEach { byHeader.putIfAbsent(it, b) } }
        // Many senders use the first six letters of a one-word name as their header. Banks, cards, wallets and offices must match exactly.
        brands.forEach { b ->
            if (b.sector !in PROTECTED && b.name.length >= 7 && b.name.all { it.isLetter() } && b.name.lowercase() !in AMBIGUOUS) byHeader.putIfAbsent(b.name.take(6).uppercase(), b)
        }
        shops = rows("merchants.txt").map { Shop(it[0].takeIf { n -> n != "-" }, it[1], it[2]) }

        val money = rows("currencies.txt")
        currencies = money.associate { it[0] to CurrencyInfo(it[0], it[1].toInt()) }
        currencyWords = HashMap<String, String>().apply {
            money.forEach { c -> cells(c[2]).forEach { putIfAbsent(Folded.plain(it), c[0]) } }
        }
        phonePlans = rows("phones.txt").associate { c -> c[0] to PhonePlan(c[1], c[2], c[3].split('-').map(String::toInt).let { it.first()..it.last() }) }
        val domains = HashMap<String, List<String>>()
        sections("domains.txt") { section, line -> domains[section] = line.split('|').map(String::trim) }
        trustedSuffixes = domains.getValue("trusted-suffix")
        shorteners = domains.getValue("shortener").toSet()
        riskyEndings = domains.getValue("risky-ending").toSet()
    }

    /** The names of companies and shops, which are searched in the text with the word lists. */
    fun phrases(add: (phrase: String, tag: Tag, value: Int) -> Unit) {
        brands.forEachIndexed { i, b ->
            if (b.sector in CLAIMED_SECTORS || b.name in CLAIMED_SHOPS) (b.aliases + b.name.lowercase()).filter { it.length > 2 && it !in AMBIGUOUS }.forEach { add(it, Tag.BRAND_NAME, i) }
        }
        shops.forEachIndexed { i, shop -> shop.words.forEach { add(it, Tag.SHOP, i) } }
    }

    /** Banks, cards and wallets. */
    val banks: List<Brand> by lazy { brands.filter { it.sector == "bank" || it.sector == "card" || it.sector == "wallet" } }

    fun brandOf(header: String): Brand? = byHeader[header]

    /** AXISBANK is the name of a company, not the header ISBANK. */
    fun isName(sender: String): Boolean = names.any { sender.startsWith(it) || it.startsWith(sender) }
    private val names by lazy { (brands.map { it.name } + brands.flatMap { it.headers }).map { n -> n.uppercase().filter(Char::isLetterOrDigit) }.filterTo(HashSet()) { n -> n.length > 4 && n.take(2) in SenderReader.OPERATORS } }

    /** A known header that differs in one place from [header], such as HDFCBX for HDFCBK. */
    fun lookalikeOf(header: String): Brand? {
        if (header.length !in 5..11 || byHeader.containsKey(header)) return null
        guarded(header)?.let { return it.brand }
        if (header.none(MASKS::containsKey)) return null
        val folded = unmask(header)
        byHeader[folded]?.let { return it }
        return (maxOf(5, folded.length - 1)..folded.length + 1)
            .mapNotNull { size -> byLength[size]?.firstOrNull { oneEditApart(it.header, folded) || oneLetterMore(it.header, folded) || oneLetterMore(folded, it.header) } }
            .minByOrNull { it.place }?.brand
    }

    /** A known header, and its place among all of them: the first one that is like another wins. */
    private class Known(val header: String, val brand: Brand, val place: Int) { val guarded = brand.sector in PROTECTED }
    private val byLength: Map<Int, List<Known>> by lazy { byHeader.entries.mapIndexed { i, (header, brand) -> Known(header, brand, i) }.groupBy { it.header.length } }

    /** Two headers that differ in one place have the same first half or the same second half. */
    private fun guarded(header: String): Known? {
        val half = header.length / 2
        val a = byHalf["<" + header.length + header.substring(0, half)]?.firstOrNull { oneEditApart(it.header, header) }
        val b = byHalf[">" + header.length + header.substring(half)]?.firstOrNull { oneEditApart(it.header, header) }
        return if (a == null || b != null && b.place < a.place) b else a
    }
    private val byHalf: Map<String, List<Known>> by lazy {
        val out = HashMap<String, ArrayList<Known>>()
        for (known in byLength.values.flatten()) if (known.guarded) known.header.let { h ->
            out.getOrPut("<" + h.length + h.substring(0, h.length / 2)) { ArrayList(2) } += known
            out.getOrPut(">" + h.length + h.substring(h.length / 2)) { ArrayList(2) } += known
        }
        out
    }

    /** "AMZ0N" to "AMZON": digits that stand in for letters. */
    fun unmask(header: String): String = header.map { c -> MASKS[c] ?: c }.joinToString("")

    private fun oneLetterMore(long: String, short: String): Boolean {
        if (long.length != short.length + 1) return false
        val at = short.indices.firstOrNull { short[it] != long[it] } ?: return true
        return long.substring(at + 1) == short.substring(at)
    }

    private fun oneEditApart(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var differences = 0
        for (i in a.indices) if (a[i] != b[i] && ++differences > 1) return false
        return differences == 1
    }

    private fun rows(file: String): List<List<String>> {
        val text = read(file).decodeToString()
        val out = ArrayList<List<String>>()
        var from = 0
        while (from < text.length) {
            val to = text.indexOf('\n', from).let { if (it < 0) text.length else it }
            if (text[from] != '#') {
                val row = ArrayList<String>(5)
                split(text, from, to, '|') { row += it }
                if (row.size > 1 || row[0].isNotEmpty()) { while (row.size < 5) row += ""; out += row }
            }
            from = to + 1
        }
        return out
    }

    private fun sections(file: String, line: (section: String, text: String) -> Unit) {
        var section = ""
        read(file).decodeToString().lineSequence().forEach {
            when {
                it.isBlank() || it.startsWith("#") -> Unit
                it.startsWith("[") -> section = it.trim().removeSurrounding("[", "]")
                else -> line(section, it)
            }
        }
    }

    companion object {
        /** Companies that fraud messages like to claim to be. Only these names are searched in the text. */
        private val CLAIMED_SECTORS = setOf("bank", "card", "wallet", "telecom", "power", "gas", "courier", "gov", "loan", "insurance", "shop", "media")
        /** Shops that count as Health, and not as a shop, for the spending. */
        private val CLAIMED_SHOPS = setOf("Lenskart")
        private val MASKS = mapOf('0' to 'O', '1' to 'I', '3' to 'E', '4' to 'A', '5' to 'S', '8' to 'B')
        private val PROTECTED = setOf("bank", "card", "wallet", "gov")
        private val AMBIGUOUS = setOf(
            "slice", "gst", "dot", "porter", "titan", "lifestyle", "trends", "bata", "navi", "simpl", "gati", "bmc", "umang", "best undertaking",
            "bses", "hero", "cred", "axis", "vi", "olx", "apple", "canara", "union bank", "federal bank", "district", "more supermarket", "yono",
        )

        val default: IntelData by lazy {
            IntelData { file ->
                val stream = requireNotNull(IntelData::class.java.getResourceAsStream("/sms-intel/$file")) { "Missing data file $file" }
                stream.use { it.readBytes() }
            }
        }
    }
}
