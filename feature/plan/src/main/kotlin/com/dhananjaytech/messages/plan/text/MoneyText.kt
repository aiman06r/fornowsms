package com.dhananjaytech.messages.plan.text

import android.telephony.TelephonyManager
import android.content.Context
import com.dhananjaytech.messages.intel.Money
import java.math.BigDecimal
import java.util.Currency
import java.util.Locale
import kotlin.math.abs

/** Shown instead of a figure while amounts are hidden. Always the same width, so it gives nothing away. */
const val HIDDEN_AMOUNT = "₹ ••••"

/** "₹1,73,144", with paise only when there are some. Rupees use Indian grouping, other currencies groups of three. */
fun Money.text(): String {
    val digits = decimals()
    val unit = pow10(digits)
    val whole = abs(minor / unit)
    val part = abs(minor % unit)
    val sign = if (minor < 0) "−" else ""
    val tail = if (part == 0L) "" else "." + part.toString().padStart(digits, '0')
    return sign + symbol() + group(whole.toString(), indian = currency == "INR") + tail
}

/** "−₹1,856" or "+₹92,500". */
fun Money.signed(incoming: Boolean): String = (if (incoming) "+" else "−") + text()

/** One sum for a place with room for one: the money of the user's country, else the first. */
fun List<Money>.main(home: String): Money? = firstOrNull { it.currency == home } ?: firstOrNull()

/** What the user edits: "2084" or "2084.50". */
fun Money.plain(): String = BigDecimal.valueOf(minor, decimals()).let { if (minor % pow10(decimals()) == 0L) it.toBigInteger().toString() else it.toPlainString() }

/** Reads "2,084.50". Null when it is not a positive amount. */
fun parseAmount(text: String, currency: String = "INR"): Money? {
    val clean = text.replace(",", "").trim().trimEnd('.')
    if (!Regex("\\d{1,12}(\\.\\d{1,3})?").matches(clean)) return null
    val money = Money(0, currency)
    val minor = BigDecimal(clean).movePointRight(money.decimals()).toBigInteger().toLong()
    return if (minor > 0) Money(minor, currency) else null
}

/** Keeps digits and one decimal point with two places, while the user types. */
fun cleanAmountInput(text: String): String {
    val kept = text.filter { it.isDigit() && it in '0'..'9' || it == '.' }
    val whole = kept.substringBefore('.').take(10)
    return if ('.' in kept) whole + "." + kept.substringAfter('.').filter { it != '.' }.take(2) else whole
}

/**
 * The money of the user's country. Rupees on a phone with an Indian SIM or set to India; else the money of the SIM's
 * country, else of the phone's region. The network says only where the phone is today, not whose money it is.
 */
fun homeCurrency(context: Context): String {
    val sim = context.getSystemService(TelephonyManager::class.java)?.simCountryIso
    val places = listOfNotNull(sim, context.resources.configuration.locales[0].country).map { it.uppercase(Locale.ROOT) }.filter { it.length == 2 }
    if ("IN" in places) return "INR"
    return places.firstNotNullOfOrNull { runCatching { Currency.getInstance(Locale.Builder().setRegion(it).build())?.currencyCode }.getOrNull() } ?: "INR"
}

/** One sum per currency, the biggest group first. Empty when nothing has an amount. */
fun List<Money>.totals(): List<Money> = groupBy { it.currency }.values
    .sortedByDescending { it.size }.map { group -> Money(group.sumOf { it.minor }, group.first().currency) }

private fun Money.decimals(): Int = when (currency) {
    "INR", "USD", "EUR", "GBP" -> 2
    else -> runCatching { Currency.getInstance(currency).defaultFractionDigits }.getOrDefault(2).coerceAtLeast(0)
}

/** What stands before a field for an amount: "₹", "$", "KES". */
fun currencySign(code: String): String = Money(0, code).symbol().trim()

private fun Money.symbol(): String = when (currency) {
    "INR" -> "₹"
    "USD" -> "$"
    "EUR" -> "€"
    "GBP" -> "£"
    else -> runCatching { Currency.getInstance(currency).getSymbol(Locale.getDefault()) }.getOrDefault(currency).let { if (it.last().isLetter()) "$it " else it }
}

private fun pow10(n: Int): Long = generateSequence(1L) { it * 10 }.elementAt(n)

private fun group(digits: String, indian: Boolean): String {
    if (digits.length <= 3) return digits
    val head = digits.dropLast(3)
    val size = if (indian) 2 else 3
    return head.reversed().chunked(size).joinToString(",").reversed() + "," + digits.takeLast(3)
}
