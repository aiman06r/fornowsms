package com.dhananjaytech.messages.inbox.text

import com.dhananjaytech.messages.design.text.isolated
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.settings.CodeGrouping
import java.util.Currency
import java.util.Locale
import kotlin.math.abs

/** Shown instead of an amount while amounts are hidden. Always the same width, so it gives nothing away. */
internal const val HIDDEN_AMOUNT = "₹ ••••"

/** "₹1,73,144", with paise only when there are some. Rupees use Indian grouping, other currencies groups of three. */
internal fun Money.text(): String = isolated(plain(), Locale.getDefault())

private fun Money.plain(): String {
    val digits = decimals()
    var unit = 1L
    repeat(digits) { unit *= 10 }
    val part = abs(minor % unit)
    val tail = if (part == 0L) "" else "." + part.toString().padStart(digits, '0')
    return (if (minor < 0) "−" else "") + symbol() + group(abs(minor / unit).toString(), currency == "INR") + tail
}

/** "−₹1,856" or "+₹92,500". */
internal fun Money.signed(incoming: Boolean): String = isolated((if (incoming) "+" else "−") + plain(), Locale.getDefault())

private fun Money.decimals(): Int = when (currency) {
    "INR", "USD", "EUR", "GBP" -> 2
    else -> runCatching { Currency.getInstance(currency).defaultFractionDigits }.getOrDefault(2).coerceAtLeast(0)
}

private fun Money.symbol(): String = when (currency) {
    "INR" -> "₹"
    "USD" -> "$"
    "EUR" -> "€"
    "GBP" -> "£"
    else -> runCatching { Currency.getInstance(currency).getSymbol(Locale.getDefault()) }.getOrDefault(currency).let { if (it.last().isLetter()) "$it " else it }
}

internal fun group(digits: String, indian: Boolean): String {
    if (digits.length <= 3) return digits
    val head = digits.dropLast(3)
    return head.reversed().chunked(if (indian) 2 else 3).joinToString(",").reversed() + "," + digits.takeLast(3)
}

/** "482 916" is easier to read than "482916". Only the picture changes: a copy takes the code as it came. */
internal fun spaced(code: String, grouping: CodeGrouping = CodeGrouping.AUTO): String {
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

/** The same shape with dots, so the row does not jump when the code is shown. */
internal fun dots(shown: String): String = shown.map { if (it == ' ') ' ' else '•' }.joinToString("")
