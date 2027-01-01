package com.dhananjaytech.messages.intel

internal class Amount(val start: Int, val end: Int, val money: Money)

/** Finds amounts: ₹1,25,000.50, Rs.500/-, INR 1.2 lakh, 500 रुपये, $12.99, 12,99 €. */
internal class MoneyReader(private val data: IntelData) {
    private val number = Rx("""\d{1,3}(?:[,.']\d{2,3}){1,5}(?:[.,]\d{1,2})?(?!\d)|\d{1,12}(?:[.,]\d{1,3})?(?!\d)""")
    /** The letters that a currency word and a scale begin with: most words need no look into the lists. */
    private val currencyBegins = begins(data.currencyWords.keys)
    private val scales = setOf("lakh", "lakhs", "lac", "lacs", "crore", "crores", "cr", "l", "k", "mn", "million", "लाख", "करोड", "कोटी", "લાખ", "કરોડ", "கோடி", "லட்சம்", "లక్షల", "లక్ష", "লক্ষ", "লাখ", "ಲಕ್ಷ", "ലക്ഷം", "ਲੱਖ")

    private val scaleBegins = begins(scales)
    private fun begins(words: Collection<String>) = java.util.BitSet().apply { words.forEach { if (it.isNotEmpty()) set(it[0].code) } }

    fun read(f: Folded, region: String): List<Amount> {
        val s = f.low
        var found: ArrayList<Amount>? = null
        var i = 0
        while (i < s.length) {
            if (s[i] !in '0'..'9') { i++; continue }
            var end = i
            while (end < s.length && s[end] in '0'..'9') end++
            // Digits alone are a number when they are at most twelve. With a point or a comma behind them the pattern decides.
            val plain = end == s.length || s[end] != ',' && s[end] != '.' && s[end] != '\''
            val digits = if (i > 1 && s[i - 1] == '.' && s[i - 2] in '0'..'9') null else if (plain) (if (end - i <= 12) s.substring(i, end) else null) else number.matchAt(s, i)?.value
            if (digits == null) {
                i = end
                continue
            }
            end = i + digits.length
            val numberEnd = end
            val left = wordBefore(f, i)
            var scale = wordAfter(s, end, scaleBegins)?.takeIf { it.text in scales }
            val credit = scale?.text == "cr" && BALANCE_LEAD.containsMatchIn(s.substring(maxOf(0, i - 48), left?.start ?: i))
            if (scale?.text == "l" && !isLakh(f, digits, left, scale)) scale = null
            // The credit of a balance belongs to its sum. Any other "CR" stays a word of the message: money came.
            if (scale != null && (credit || scale.text != "cr" || !PAISE.matches(digits))) end = scale.end else scale = null
            val right = if (left == null) currencyAfter(s, end, digits) else null
            val word = left?.text ?: right?.text
            val money = word?.let { value(digits, if (credit) "" else scale?.text.orEmpty(), it, region) }
            if (money != null) {
                if (right != null) end = right.end
                else if (s.startsWith("/-", end)) end += 2
                (found ?: ArrayList<Amount>(4).also { found = it }) += Amount(left?.start ?: i, end, money)
                i = end
            } else i = numberEnd
        }
        return found ?: emptyList()
    }

    /** "INR 5L", "Rs 1.25 L". Not "Rs 250 L&T" and not the litres in "Rs 90 L". */
    private fun isLakh(f: Folded, digits: String, currency: Word?, l: Word): Boolean {
        if (currency == null || currency.text !in RUPEE || ',' in digits || digits.substringBefore('.').length > 3) return false
        val next = f.low.getOrNull(l.end)
        if (next == '&' || next == '/' || next == '\'' || next == '.' && f.low.getOrNull(l.end + 1)?.isLetterOrDigit() == true) return false
        return f.low[l.start - 1] != ' ' || f.text[l.start] == 'L' && ('.' in digits || digits.length < 3)
    }

    private class Word(val text: String, val start: Int, val end: Int)

    /** The currency word that ends just before position [at]: "rs.", "₹", "inr ". */
    private fun wordBefore(f: Folded, at: Int): Word? {
        val s = f.low
        var end = at
        var steps = 0
        while (end > 0 && (s[end - 1] == ' ' || s[end - 1] == '.' || s[end - 1] == ':' || s[end - 1] == '=') && steps < 4) { end--; steps++ }
        if (end == 0) return null
        var start = end
        if (!s[end - 1].isSpacedLetter()) {
            start = end - 1
            while (start > 0 && end - start < 4 && s[start - 1] in 'a'..'z') start--
            while (start < end) {
                if (currencyBegins[s[start].code]) {
                    val word = s.substring(start, end)
                    if (word in data.currencyWords) return Word(word, start, end)
                }
                start++
            }
            return null
        }
        while (start > 0 && s[start - 1].isSpacedLetter() && end - start < 14) start--
        if (currencyBegins[s[start].code]) {
            val word = s.substring(start, end)
            if (word in data.currencyWords) return Word(word, start, end)
        }
        // Glued to the word before: "byRs.500".
        for (short in GLUED) {
            val from = end - short.length
            if (from > start && s.startsWith(short, from) && f.text[from].isUpperCase() && f.text[from - 1].isLowerCase()) return Word(short, from, end)
        }
        return null
    }

    /** The word after [at], or null when it does not begin with one of the letters in [begins]. */
    private fun wordAfter(s: String, at: Int, begins: java.util.BitSet): Word? {
        var start = at
        if (start < s.length && s[start] == ' ') start++
        if (start == s.length || !begins[s[start].code]) return null
        var end = start
        while (end < s.length && s[end].isSpacedLetter() && end - start < 14) end++
        return if (end == start) null else Word(s.substring(start, end), start, end)
    }

    /** "500/-", "500 rupees", "12.99 €". A currency word that belongs to the next number is not taken. */
    private fun currencyAfter(s: String, at: Int, number: String): Word? {
        if (s.startsWith("/-", at)) return Word("rs", at, at + 2)
        val word = wordAfter(s, at, currencyBegins)
        if (word != null) {
            val known = data.currencyWords.containsKey(word.text) || (isIndic(word.text[0]) && data.currencyWords.keys.any { it.length > 3 && word.text.startsWith(it) })
            if (!known || word.text in UNCLEAR_AFTER || startsNumber(s, word.end) && !(word.text.length > 3 && (number.any { it == ',' || it == '.' } || DAY_NEXT.matchesAt(s, word.end)))) return null
            return if (word.text in data.currencyWords) word else Word("rs", word.start, word.end)
        }
        val start = if (at < s.length && s[at] == ' ') at + 1 else at
        if (start >= s.length || !currencyBegins[s[start].code]) return null
        val symbol = s[start].toString()
        return if (symbol in data.currencyWords && !startsNumber(s, start + 1)) Word(symbol, start, start + 1) else null
    }

    private fun startsNumber(s: String, at: Int): Boolean {
        var i = at
        while (i < s.length && i < at + 3 && (s[i] == ' ' || s[i] == '.')) i++
        return i < s.length && s[i] in '0'..'9'
    }

    /** An amount without a currency word, as in "debited by 500.0". */
    fun plain(number: String, region: String): Money? = value(number, "", "rs", region)

    private fun value(digits: String, scale: String, word: String, region: String): Money? {
        val code = currency(word, region)
        val minorDigits = data.currencies[code]?.digits ?: 2
        val clean = digits.replace(" ", "").replace("'", "")
        val lastDot = clean.lastIndexOf('.')
        val lastComma = clean.lastIndexOf(',')
        val decimalAt = when {
            lastDot >= 0 && lastComma >= 0 -> maxOf(lastDot, lastComma)
            lastDot >= 0 -> if (clean.count { it == '.' } > 1 || (clean.length - lastDot == 4 && code in DOT_GROUPS)) -1 else lastDot
            lastComma >= 0 && clean.length - lastComma <= 3 && clean.count { it == ',' } == 1 && code !in COMMA_GROUPS -> lastComma
            else -> -1
        }
        val whole = (if (decimalAt >= 0) clean.substring(0, decimalAt) else clean).filter { it in '0'..'9' }
        val fraction = if (decimalAt >= 0) clean.substring(decimalAt + 1).filter { it in '0'..'9' } else ""
        if (whole.length > 13) return null
        val factor = when (scale) {
            "" -> 1L
            "k" -> 1_000L
            "mn", "million" -> 1_000_000L
            "cr", "crore", "crores", "करोड", "कोटी", "કરોડ", "கோடி" -> 10_000_000L
            else -> 100_000L
        }
        var minor = (whole.toLongOrNull() ?: return null)
        val padded = fraction.padEnd(minorDigits, '0').take(minorDigits)
        repeat(minorDigits) { minor *= 10 }
        if (padded.isNotEmpty()) minor += padded.toLong()
        if (factor > 1) {
            if (minor > Long.MAX_VALUE / factor) return null
            minor *= factor
            // "1.255 lakh": digits beyond the minor unit still count.
            val rest = fraction.drop(minorDigits).take(4)
            if (rest.isNotEmpty()) minor += rest.toLong() * factor / listOf(1, 10, 100, 1000, 10000)[rest.length]
        }
        return Money(minor, code)
    }

    private fun currency(word: String, region: String): String = when (word) {
        "rs", "re", "rupees", "rupee" -> when (region) { "PK" -> "PKR"; "NP" -> "NPR"; "LK" -> "LKR"; else -> "INR" }
        "$" -> when (region) { "CA" -> "CAD"; "AU" -> "AUD"; "SG" -> "SGD"; "NZ" -> "NZD"; "HK" -> "HKD"; "MX" -> "MXN"; else -> "USD" }
        else -> data.currencyWords[word] ?: "INR"
    }

    private companion object {
        /** "500 rupees 31 December": the next number is a day. */
        val DAY_NEXT = Rx(""" [0-3]?\d(?![\d.,/])""")
        /** "5110.50CR" and "Avl Bal Rs 5110 CR" are a credit; "5 CR" and "1.25 Cr" are crore. */
        val PAISE = Rx("""(?:\d{4,}|\d[\d,]*,\d{3})\.\d{2}""")
        val BALANCE_LEAD = Rx("""\b(?:bal|balance|avl|avbl)\b\.?(?: ?(?:in|of|for|on) (?:your )?(?:a/?c|acct|account)[^.\n]{0,24}?)?(?: ?(?:is|now))? ?[:=-]? ?$""")
        val RUPEE = setOf("rs", "re", "inr", "₹")
        val GLUED = listOf("rs", "inr")
        val UNCLEAR_AFTER = setOf("r", "re", "rm", "tl", "try", "rp", "tk")
        val DOT_GROUPS = setOf("IDR", "VND", "EUR", "BRL", "TRY")
        val COMMA_GROUPS = setOf("INR", "USD", "GBP", "PKR", "NPR", "LKR", "BDT", "JPY", "KRW")
    }
}
