package com.dhananjaytech.messages.chat.text

import com.dhananjaytech.messages.design.text.isolated
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.settings.CodeGrouping
import java.util.Currency
import java.util.Locale

/** ₹1,73,144 or ₹86.50: paise only when there are any, with Indian grouping for rupees. */
internal fun Money.text(): String {
    val sign = if (minor < 0) "−" else ""
    val abs = kotlin.math.abs(minor)
    val whole = abs / 100
    val rest = (abs % 100).toInt()
    val grouped = if (currency == "INR") indian(whole) else String.format(Locale.ENGLISH, "%,d", whole)
    return isolated(sign + symbol(currency) + grouped + if (rest == 0) "" else ".%02d".format(Locale.ENGLISH, rest), Locale.getDefault())
}

private fun symbol(code: String): String = when (code) {
    "INR" -> "₹"
    "USD" -> "$"
    "EUR" -> "€"
    "GBP" -> "£"
    else -> runCatching { Currency.getInstance(code).getSymbol(Locale.ENGLISH) }.getOrDefault(code).let { if (it.length > 1) "$it " else it }
}

private fun indian(value: Long): String {
    val digits = value.toString()
    if (digits.length <= 3) return digits
    return digits.dropLast(3).reversed().chunked(2).joinToString(",").reversed() + "," + digits.takeLast(3)
}

/** What the user typed in an amount field, in plain digits: 1856 or 86.50. */
internal fun Money.typed(): String = (minor / 100).toString() + (minor % 100).let { if (it == 0L) "" else ".%02d".format(Locale.ENGLISH, it) }

/** Null when it is not an amount above zero. */
internal fun parseAmount(text: String, currency: String = "INR"): Money? {
    val clean = text.replace(",", "").replace("₹", "").trim()
    if (!Regex("""\d{1,12}(\.\d{0,2})?""").matches(clean)) return null
    val minor = clean.toBigDecimalOrNull()?.movePointRight(2)?.toLong() ?: return null
    return if (minor > 0) Money(minor, currency) else null
}

/** "482916" is easier to read as "482 916". Only for the eye: a copy has no spaces. */
internal fun groupCode(code: String, grouping: CodeGrouping = CodeGrouping.AUTO): String {
    if (!code.all(Char::isDigit)) return code
    val size = when (grouping) {
        CodeGrouping.NONE -> return code
        CodeGrouping.PAIRS -> 2
        CodeGrouping.THREES -> 3
        CodeGrouping.AUTO -> when (code.length) {
            6 -> 3
            8 -> 4
            else -> return code
        }
    }
    return code.chunked(size).joinToString(" ")
}

/** A 10-digit PNR as the railway prints it: 000 0000 123. */
internal fun groupReference(reference: String): String =
    if (reference.length == 10 && reference.all(Char::isDigit)) "${reference.take(3)} ${reference.substring(3, 7)} ${reference.takeLast(3)}" else reference
