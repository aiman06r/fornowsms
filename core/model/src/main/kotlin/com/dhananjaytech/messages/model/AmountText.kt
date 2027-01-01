package com.dhananjaytech.messages.model

import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Money
import java.math.BigDecimal
import java.time.Month
import java.time.format.TextStyle
import java.util.Currency
import java.util.Locale

// Where the text of a message says an amount. One place for the lists, the chat and the detail pages.

private const val NUMBER = """\p{Nd}+(?:[,٬]\p{Nd}+)*(?:[.٫]\p{Nd}{1,2})?"""

/** The other currencies that `currencies.txt` of the engine knows. The rare ones only in capitals: "php 8" and "try 5" are no amounts. */
private const val NAMES = """(?i:usd|eur|gbp|aed|sgd|cad|aud|jpy)|SAR|QAR|KWD|OMR|BHD|MYR|NZD|HKD|CNY|KRW|IDR|THB|PHP|VND|BDT|NPR|LKR|PKR|NGN|KES|GHS|ZAR|BRL|MXN|TRY|RUB|CHF|SEK|PLN|EGP"""
const val FOREIGN_CURRENCY: String = """(?:(?<![\p{L}\p{M}])(?:$NAMES|(?:US|NZ|HK|[SACR])\$)|[$€£¥₩฿₱₫৳₦₺₽])"""

/** A currency and a number, or a number and a currency: "1250 JPY", "1250 Rs". "hours 5" has no "rs", but "ofRs.500" has.
 * "4521 rupees 500" does not say which one it is, so both go, each for itself: one of them can be part of a phone number that stays. */
private val signed = Regex("""(?:(?<![\p{L}\p{M}])(?i:rs\.?|inr|rupees?)|(?<=[a-z])(?:Rs\.?|INR)|₹)\s*$NUMBER|(?<=(?i:rupees?)\s{1,2})$NUMBER|$FOREIGN_CURRENCY\s{0,2}(?:\p{Nd}+(?:[,٬]\p{Nd}+)*[.٫]\p{Nd}{3}(?!\p{Nd})|$NUMBER)|(?<![\p{L}\p{Nd}*#.,])\p{Nd}+(?:[,٬]\p{Nd}+)*(?:[.٫]\p{Nd}{1,3})?\s{0,2}(?:(?i:rupees?)(?![\p{L}\p{M}])|(?:$NAMES|(?i:rs|inr)|[$€£¥₩฿₱₫৳₦₺₽₹])(?![\p{L}\p{M}\p{Nd}]|\.?\s{0,2}\p{Nd}))""")
private val number = Regex(NUMBER)

/** Another currency just before the number belongs to the amount. */
private val currency = Regex("""$FOREIGN_CURRENCY\s{0,2}$""")
private val unit = Regex("""(?i)(?:rs|inr|rupees?|usd|only)(?!\p{L})""")

/** "98765 43210", "1800 123 4567", "+91 22 5550 0142": groups that belong to one phone number. */
private val phone = Regex("""(?<![\p{Nd},.])(?:\+\p{Nd}{1,3}(?:[ -]?\p{Nd}{2,5}){2,4}|18[06]0(?:[ -]\p{Nd}{3,4}){2}|0\p{Nd}{2,4}[ -]\p{Nd}{3,4}[ -]?\p{Nd}{3,4}|[6-9]\p{Nd}{4}[ -]\p{Nd}{5})(?![\p{Nd},]|\.\p{Nd})""")
private val call = Regex("""(?i)(?<!\p{L})(?:call|dial|contact|helpline|whatsapp|sms to)(?: no| number| us| at| on)?[ .:]{0,3}$""")
private val clock = Regex("""(?i)^\s?(?:am|pm|a\.m|p\.m|hrs?|बजे|वाजता)(?![\p{L}\p{M}])""")
private val nextWord = Regex("""^(?:st|nd|rd|th)?[ '’-]{0,2}([\p{L}\p{M}]+)""")
private val lastWord = Regex("""([\p{L}\p{M}]+)\.?[ '’-]{0,2}(?:\p{Nd}{1,2}(?:st|nd|rd|th)?,? ?)?$""")

/** The names of the months, in the languages of the app. */
private val months: Set<String> by lazy {
    val names = HashSet<String>()
    for (language in listOf("en", "hi", "mr", "gu", "bn", "ta", "te", "kn", "ml", "pa")) for (month in Month.entries) {
        for (style in listOf(TextStyle.FULL, TextStyle.FULL_STANDALONE, TextStyle.SHORT, TextStyle.SHORT_STANDALONE)) names += month.getDisplayName(style, Locale.forLanguageTag("$language-IN")).lowercase().trimEnd('.')
    }
    names + "sept"
}

/** Every amount that a message holds as a fact. */
private val Detail?.amounts: List<Money>
    get() = when (this) {
        is Detail.Transaction -> listOfNotNull(amount, balance)
        is Detail.Bill -> listOfNotNull(amount, minimumDue)
        is Detail.Balance -> listOf(balance)
        is Detail.Parcel -> listOfNotNull(amount)
        is Detail.Otp -> listOfNotNull(amount)
        is Detail.Trip, is Detail.Event, is Detail.Offer, null -> emptyList()
    }

private val Detail?.code: String? get() = (this as? Detail.Otp)?.code ?: (this as? Detail.Parcel)?.deliveryCode

/** The value of [NUMBER], in the figures of any language. */
private fun valueOf(said: String): BigDecimal? = buildString {
    for (c in said) if (c.isDigit()) append(Character.digit(c, 10)) else if (c == '.' || c == '٫') append('.')
}.toBigDecimalOrNull()

private fun Money.value(): BigDecimal {
    val decimals = if (currency == "INR") 2 else runCatching { Currency.getInstance(currency).defaultFractionDigits }.getOrDefault(2).coerceAtLeast(0)
    return BigDecimal.valueOf(minor, decimals).abs()
}

private fun BigDecimal.isOneOf(sums: List<BigDecimal>) = sums.any { it.compareTo(this) == 0 }

/** The places of a code, also when it is written in groups: "482 916". */
private fun String.placesOfCode(code: String?): List<IntRange> =
    if (code.isNullOrBlank()) emptyList() else Regex(code.filter(Char::isLetterOrDigit).toList().joinToString("[ -]?") { Regex.escape(it.toString()) }).findAll(this).map { it.range }.toList()

private infix fun IntRange.meets(other: IntRange) = first <= other.last && other.first <= last

/** What stands between the parts of a date, a time or a phone number. */
private const val JOINS = "-/:.,٬"
private fun Char.isLatin() = this in 'a'..'z' || this in 'A'..'Z'

/** True when the number at [place] is one part of something longer: a date, a time, a phone number, an account or an id. */
private fun String.isPart(place: IntRange): Boolean {
    val before = getOrNull(place.first - 1)
    val after = getOrNull(place.last + 1)
    val plain = substring(place).all(Char::isDigit)
    // "Bal48,210.00" is an amount; "XX2468" and "#2468" are not.
    if (before != null && ((plain && (before.isLatin() || before in "#*•@_+")) || (before in JOINS && getOrNull(place.first - 2)?.isDigit() == true))) return true
    if (after != null && ((after.isLatin() && unit.matchAt(this, place.last + 1) == null) || after in "*_@" || (after in JOINS && getOrNull(place.last + 2)?.isDigit() == true))) return true
    if (!plain) return false
    val head = substring(maxOf(0, place.first - 24), place.first)
    val tail = substring(place.last + 1, minOf(length, place.last + 25))
    if (call.containsMatchIn(head) || clock.containsMatchIn(tail)) return true
    val said = valueOf(substring(place))?.toInt() ?: return false
    if (said !in 1..31 && said !in 1990..2099) return false
    // "28 Dec 2026", "Dec 28, 2026"
    return (said <= 31 && nextWord.find(tail)?.groupValues?.get(1)?.lowercase() in months) || lastWord.find(head)?.groupValues?.get(1)?.lowercase() in months
}

/** Numbers without a currency that are one of [sums]. A code, a date and a phone number are never one. */
private fun String.bare(sums: List<BigDecimal>, code: String?): List<IntRange> {
    if (sums.isEmpty()) return emptyList()
    val found = number.findAll(this).map { it.range }.filter { valueOf(substring(it))?.isOneOf(sums) == true && !isPart(it) }.toList()
    if (found.isEmpty()) return found
    val taken = placesOfCode(code) + phone.findAll(this).map { it.range }
    return found.filter { place -> taken.none { it meets place } }.map { place ->
        val start = maxOf(0, place.first - 6)
        (currency.find(substring(start, place.first))?.let { start + it.range.first } ?: place.first)..place.last
    }
}

/** Where this text says [money]; with its currency when it stands there so. */
fun String.placeOf(money: Money): IntRange? {
    val sum = listOf(money.value())
    return signed.findAll(this).map { it.range }.firstOrNull { place -> number.find(substring(place))?.let { valueOf(it.value) }?.isOneOf(sum) == true } ?: bare(sum, null).firstOrNull()
}

/**
 * This text with [cover] in place of every amount: each number with a currency, and each number that is one of the facts
 * of the message, as [detail] holds them. What stands at one of the places in [keep] stays, such as an address.
 */
fun String.withoutAmounts(cover: String, detail: Detail?, keep: () -> List<IntRange> = ::emptyList): String {
    val sure = signed.findAll(this).map { it.range }.toList()
    val all = sure + bare(detail.amounts.map { it.value() }, detail.code).filter { place -> sure.none { it meets place } }
    if (all.isEmpty()) return this
    val kept = keep()
    val places = all.filter { place -> kept.none { it meets place } }.sortedBy { it.first }
    return buildString {
        var from = 0
        for (place in places) {
            append(this@withoutAmounts, from, place.first).append(cover)
            from = place.last + 1
        }
        append(this@withoutAmounts, from, this@withoutAmounts.length)
    }
}
