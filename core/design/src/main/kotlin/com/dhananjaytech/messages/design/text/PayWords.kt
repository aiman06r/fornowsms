package com.dhananjaytech.messages.design.text

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.readOn

// The words of a code for a payment: how much, and to whom. Both places are marked where the words are written, because
// each language has its own order. The colours come where they are drawn. Words without the amount have no marks, so
// whatever hides the amount also hides that this is a payment.

private const val PAY = "pay"
private const val AMOUNT = "amount"
private const val PAYEE = "payee"

/** These words with [amount] and [payee] marked. Nothing is marked when the amount is not in them. */
fun String.withPay(amount: String?, payee: String?): AnnotatedString =
    withPay(amount?.takeIf { it.isNotEmpty() }?.let { indexOf(it) }?.takeIf { it >= 0 }?.let { it until it + amount.length }, payee)

/** The same for an SMS, which writes an amount in its own way: [amount] is its place. */
fun String.withPay(amount: IntRange?, payee: String?): AnnotatedString {
    if (amount == null) return AnnotatedString(this)
    val to = payee?.let { placeOf(it, amount) }
    return buildAnnotatedString {
        append(this@withPay)
        addStringAnnotation(PAY, AMOUNT, amount.first, amount.last + 1)
        if (to != null) addStringAnnotation(PAY, PAYEE, to.first, to.last + 1)
    }
}

/** [name] as whole words, whatever its capitals. A bank writes the merchant after the amount; the words of a language can put it before. */
private fun String.placeOf(name: String, amount: IntRange): IntRange? {
    if (name.isBlank()) return null
    fun letterAt(at: Int) = getOrNull(at)?.isLetterOrDigit() == true
    val all = generateSequence(indexOf(name, ignoreCase = true)) { indexOf(name, it + name.length, ignoreCase = true) }.takeWhile { it >= 0 }.map { it until it + name.length }
        .filter { (it.first > amount.last || it.last < amount.first) && !(letterAt(it.first) && letterAt(it.first - 1)) && !(letterAt(it.last) && letterAt(it.last + 1)) }.toList()
    return all.firstOrNull { it.first > amount.last } ?: all.lastOrNull()
}

private fun AnnotatedString.payPlace(what: String): IntRange? = getStringAnnotations(PAY, 0, length).firstOrNull { it.item == what && it.start < it.end }?.let { it.start until it.end }

/** Where the marked amount stands, or null when these are no words of a payment code. */
val AnnotatedString.payAmount: IntRange? get() = payPlace(AMOUNT)
val AnnotatedString.payee: IntRange? get() = payPlace(PAYEE)

/** The marked amount and payee in these colours. */
fun AnnotatedString.payColours(amount: Color, payee: Color): AnnotatedString {
    val sum = payAmount ?: return this
    return buildAnnotatedString {
        append(this@payColours)
        addStyle(SpanStyle(amount, fontWeight = FontWeight(680)), sum.first, sum.last + 1)
        this@payColours.payee?.let { addStyle(SpanStyle(payee, fontWeight = FontWeight(600)), it.first, it.last + 1) }
    }
}

/** The same in the app's colours, as they can be read on this [ground]. */
@Composable
fun AnnotatedString.payColours(ground: Color = AppTheme.colors.card): AnnotatedString {
    if (payAmount == null) return this
    val colors = AppTheme.colors
    val out = colors.moneyOut.readOn(ground)
    val to = colors.payee.readOn(ground)
    return remember(this, out, to) { payColours(out, to) }
}
