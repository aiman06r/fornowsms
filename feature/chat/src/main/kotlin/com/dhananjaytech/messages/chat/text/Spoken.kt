package com.dhananjaytech.messages.chat.text

import com.dhananjaytech.messages.intel.Detail
import java.util.Locale

/** What the phone's voice says for a message: a link is only "link", covered amounts stay covered, a [code] is said figure by figure. */
internal fun spokenWords(body: String, code: String?, hidesAmounts: Boolean, link: String, amount: String, detail: Detail? = null): String {
    val links = findLinks(body).filter { it.kind == LinkKind.WEB }
    val open = buildString {
        var from = 0
        links.forEach {
            append(body, from, it.range.first).append(link)
            from = it.range.last + 1
        }
        append(body, from, body.length)
    }
    val covered = if (hidesAmounts) open.withCoveredAmounts(amount, detail) else open
    return if (code.isNullOrBlank()) covered else covered.replace(code, code.toList().joinToString(" "))
}

/** The language of a text by its letters. Hindi and Marathi share theirs, so the phone's own language decides. */
internal fun languageOf(text: String, phone: Locale): Locale {
    val counts = HashMap<Character.UnicodeScript, Int>()
    text.forEach { if (it.isLetter() || Character.getType(it) == Character.NON_SPACING_MARK.toInt()) counts.merge(Character.UnicodeScript.of(it.code), 1, Int::plus) }
    // English words stand in most Indian messages; a fifth of the letters is enough for the other voice, which can read both.
    val main = counts.filterKeys { it != Character.UnicodeScript.LATIN }.maxByOrNull { it.value }?.takeIf { it.value * 5 >= counts.values.sum() }?.key
    val language = when (main) {
        Character.UnicodeScript.DEVANAGARI -> if (phone.language == "mr") "mr" else "hi"
        Character.UnicodeScript.TAMIL -> "ta"
        Character.UnicodeScript.TELUGU -> "te"
        Character.UnicodeScript.KANNADA -> "kn"
        Character.UnicodeScript.MALAYALAM -> "ml"
        Character.UnicodeScript.BENGALI -> "bn"
        Character.UnicodeScript.GUJARATI -> "gu"
        Character.UnicodeScript.GURMUKHI -> "pa"
        Character.UnicodeScript.ORIYA -> "or"
        Character.UnicodeScript.ARABIC -> "ur"
        else -> "en"
    }
    return Locale.forLanguageTag("$language-IN")
}
