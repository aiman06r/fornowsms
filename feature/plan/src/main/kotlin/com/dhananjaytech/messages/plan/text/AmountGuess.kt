package com.dhananjaytech.messages.plan.text

import com.dhananjaytech.messages.intel.Money

/** A word of a message. [amount] is set when the word could be the amount. */
data class Word(val text: String, val amount: Money? = null)

data class Guess(val amount: Money, val incoming: Boolean)

private val number = Regex("""^(?:rs\.?|inr|₹)?\s*(\d[\d,]*(?:\.\d{1,2})?)(?:/-)?[.,;:)]*$""", RegexOption.IGNORE_CASE)
private val before = Regex("""^(?:amt|amount|rs\.?|inr|₹)[.:]?$""", RegexOption.IGNORE_CASE)
private val carries = Regex("""^(?:rs\.?|inr|₹)\s*\d""", RegexOption.IGNORE_CASE)
private val out = Regex("""\b(?:dr|debit|debited|paid|spent|withdrawn|sent)\b""", RegexOption.IGNORE_CASE)
private val into = Regex("""\b(?:cr|credit|credited|received|deposited)\b""", RegexOption.IGNORE_CASE)

/** Splits a message into words and marks the numbers the user may pick as the amount. */
fun words(body: String): List<Word> = body.split(Regex("\\s+")).filter { it.isNotEmpty() }
    .map { word -> Word(word, number.find(word)?.groupValues?.get(1)?.let { parseAmount(it) }) }

/** Only when the text names one amount and one direction. Otherwise null, and the user decides. */
fun guess(body: String): Guess? {
    val words = words(body)
    val marked = words.filterIndexed { i, w -> w.amount != null && (carries.containsMatchIn(w.text) || i > 0 && before.matches(words[i - 1].text)) }
    val amount = marked.singleOrNull()?.amount ?: return null
    val paid = out.containsMatchIn(body)
    val received = into.containsMatchIn(body)
    return if (paid == received) null else Guess(amount, received)
}
