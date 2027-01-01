package com.dhananjaytech.messages.model

import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind

/** Figures that stand alone: "482916", and in groups "482 916", "48-29-16", "4829 1600", "4 8 2 9 1 6". The engine reads many spaces as one, so they count as one here too. */
private val figures = Regex(
    """(?<![\p{L}\p{N}.,/])(?:\p{Nd}{4,8}|\p{Nd}{3}(?: +|-)\p{Nd}{3,4}|\p{Nd}{2}(?: +|-)\p{Nd}{2}(?: +|-)\p{Nd}{2}|\p{Nd}{4}(?: +|-)\p{Nd}{4}|\p{Nd}(?: +\p{Nd}){3,7})(?![\p{L}\p{N}/]|[.,]\p{Nd})""",
)

/** What a message with a code calls it, in the ten languages of the app and in Odia. */
private val names = Regex(
    """\b(?:otp|code|password|passcode|pin|mpin)\b|to verify|verification|ओटीपी|कोड|पासवर्ड|पिन|ওটিপি|কোড|পাসওয়ার্ড|পিন|ઓટીપી|કોડ|પાસવર્ડ|પિન|ਓਟੀਪੀ|ਕੋਡ|ਪਾਸਵਰਡ|ਪਿੰਨ|""" +
        """ஓடிபி|ஒடிபி|குறியீடு|கடவுச்சொல்|பின் ?(?:எண்|நம்பர்)|ఓటీపీ|ఓటిపి|కోడ్|పాస్‌వర్డ్|పిన్|ಒಟಿಪಿ|ಓಟಿಪಿ|ಕೋಡ್|ಪಾಸ್‌ವರ್ಡ್|ಪಿನ್|ഒടിപി|കോഡ്|പാസ്‌വേഡ്|പിൻ|ଓଟିପି|କୋଡ""",
    RegexOption.IGNORE_CASE,
)

/** The number of a post office, beside its name. Every address has one, and it is no secret. "Your login PIN code" is another matter. */
private val postal = Regex(
    """(?:(?<!\b(?:login|sign-in|card|atm|upi|your|the|secret|security|verification|one-time|otp|account|transaction|delivery)[ -])\bpin ?code|\bpostal code|(?<!लॉगिन |लॉगइन )पिन ?कोड|পিন ?কোড|પિન ?કોડ|ਪਿੰਨ ?ਕੋਡ|பின் ?கோடு|పిన్ ?కోడ్|ಪಿನ್ ?ಕೋಡ್|പിൻ ?കോഡ്|ପିନ ?କୋଡ)[ :.–-]{0,3}\p{Nd}{3} *\p{Nd}{3}(?!\p{Nd})""",
    RegexOption.IGNORE_CASE,
)

/** The last line of a message that a website reads: "@shop.example #482916". */
private val forWebsite = Regex("""(?m)^@\S+ #([\p{L}\p{Nd}]{4,10})""")

/** A word that can be the code of a website. */
private val word = Regex("""(?<![\p{L}\p{Nd}])[\p{L}\p{Nd}]{4,10}(?![\p{L}\p{Nd}])""")

/** A message that an app reads by itself begins so. It can stand below other words of a draft. */
private val forApp = Regex("""(?m)^[ \t]*(?:<#>|\[#])""")

/** Letters and figures together: "A7B2C9". */
private const val MIXED = """(?<![\p{L}\p{N}])(?=\p{L}{0,9}\p{Nd})(?=\p{Nd}{0,9}\p{L})[\p{L}\p{Nd}]{4,10}(?![\p{L}\p{N}])"""
private const val COUPON = "promo|coupon|offer|voucher|discount|referral|invite|gift|product"

/** Such a password right beside its name: "password is A7B2C9", "A7B2C9 is your OTP". A coupon is no secret. */
private val spelled = Regex(
    """(?<!\b(?:$COUPON)[ -])\b(?:otp|password|passcode|(?:verification|login|security|one[ -]time) code|(?:code|m?pin)(?=\s{0,3}(?:is\b|[:=])))\b(?:\s{1,3}is\b)?[\s:=–-]{1,3}($MIXED)|""" +
        """($MIXED)\s{1,3}is\s{1,3}(?:your|the)\s{1,3}(?:(?!$COUPON)[\p{L}-]{1,20}\s{1,3}){0,3}?(?:otp|password|passcode|code|m?pin)\b""",
    RegexOption.IGNORE_CASE,
)

/** Right behind its name a code is one in any groups: "OTP: 48 29", "OTP is 482 - 916". */
private val named = Regex("""(?:${names.pattern})(?:\s{1,3}is\b)?[\s:=-]{1,3}(\p{Nd}(?:[ -]{0,3}\p{Nd}){3,7})(?![\p{L}\p{N}/]|[.,]\p{Nd})""", RegexOption.IGNORE_CASE)

/** Every place of a code. */
private fun CharSequence.codePlaces(): Sequence<IntRange> {
    val sites = forWebsite.findAll(this).map { it.groupValues[1] }.toSet()
    val sure = sites.isNotEmpty() || forApp.containsMatchIn(this)
    val addresses = postal.findAll(this).map { it.range }.toList()
    /** Both lists run in the order of the text, so one look at each place is enough. */
    fun outside(): (IntRange) -> Boolean {
        var next = 0
        return { place ->
            while (next < addresses.size && addresses[next].last < place.first) next++
            next == addresses.size || place.first < addresses[next].first
        }
    }
    val numbers = if (figures.containsMatchIn(this) && (sure || outside().let { free -> names.findAll(this).any { free(it.range) } })) outside().let { free -> figures.findAll(this).map { it.range }.filter(free) } else emptySequence()
    val said = if (sites.isEmpty()) emptySequence() else word.findAll(this).filter { it.value in sites }.map { it.range }
    val grouped = outside().let { free -> named.findAll(this).map { it.groups[1]!!.range }.filter(free) }
    return numbers + said + grouped + spelled.findAll(this).map { (it.groups[1] ?: it.groups[2])!!.range }
}

/** True when a text that nobody has sorted may hold a one-time code: one that the user writes, passes on or gets from a friend. A word and a number together are enough. */
fun CharSequence.mayHoldCode(): Boolean {
    if (codePlaces().any()) return true
    // Some names of a code are written with a sign without a width, and such a sign can stand inside a code.
    val text = toString()
    val plain = text.withPlainLines()
    return plain != text && plain.codePlaces().any() || text.plainForCodes().let { it != plain && it.codePlaces().any() }
}

/** The same text as the engine reads it for a code: "482–916", also with a wide space or a sign without a width in it, is "482-916". */
fun String.plainForCodes(): String = withPlainLines().filter { it !in UNSEEN }

private fun String.withPlainLines() = lineSequence().joinToString("\n") { it.inPlainFigures() }

/** The same text with dots for what may be a code. */
fun String.withCoveredCode(): String {
    val shown = toCharArray()
    for (place in codePlaces()) for (at in place) if (this[at].isLetterOrDigit()) shown[at] = '•'
    return String(shown)
}

/** Signs without a width that the engine leaves out (`Folded.kt`). One of them can stand inside a code. */
private const val UNSEEN = "\u200B\u200C\u200D\u200E\u200F\u2060\uFEFF\u00AD\u180E\uFE0E\uFE0F\u034F"

/** The same length, with plain figures, spaces and hyphens. */
private fun String.inPlainFigures() = String(CharArray(length) { at ->
    val it = this[at]
    if (it.isDigit()) '0' + it.digitToInt() else if (it.isWhitespace() || it == '\u00A0') ' ' else if (it == '\u2212' || it.category == CharCategory.DASH_PUNCTUATION) '-' else it
})

/** The same text with [dots] for this one code, also where the text writes it in groups or in the figures of another script: "330 918", "३३०९१८" for "330918". */
fun String.withCovered(code: String, dots: String): String {
    val letters = code.inPlainFigures().filter { it.isLetterOrDigit() }
    if (letters.isEmpty()) return this
    val written = Regex("(?<!\\p{N})" + letters.toList().joinToString("[ $UNSEEN]*(?:-[$UNSEEN]*)?") { Regex.escape(it.toString()) } + "(?!\\p{N})", RegexOption.IGNORE_CASE)
    val places = written.findAll(inPlainFigures()).map { it.range }.toList()
    return places.asReversed().fold(this) { text, place -> text.replaceRange(place, dots) }
}

/** True when the text of this message shows a code, also when the engine cannot say which of two numbers it is. What people write, the user too, is not read for codes. */
val Message.hasCode: Boolean
    get() = insight?.kind == MessageKind.OTP || insight?.detail.let { it is Detail.Otp || it is Detail.Parcel && it.deliveryCode != null } ||
        // The engine reads only the body. "Your OTP" can be the subject and the number the body.
        ((outgoing || insight == null || insight?.kind == MessageKind.PERSONAL || !subject.isNullOrBlank()) && listOfNotNull(subject, body).joinToString("\n").mayHoldCode())

/**
 * The first words of this message as the title of a reminder. Null when they may not stand on the lock screen: the text
 * holds a code, or an amount that the user hides ([hidesAmounts]).
 */
fun Message.reminderTitle(length: Int, hidesAmounts: Boolean): String? {
    if (hasCode || hidesAmounts && body.withoutAmounts("", insight?.detail) != body) return null
    return body.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(length)
}

/** What the engine calls a code when it knows no merchant. */
private val noMerchant = setOf("Payment", "Add payee", "NEFT transfer", "IMPS transfer", "RTGS transfer", "UPI", "UPI PIN reset", "Password reset", "KYC", "Aadhaar", "Login", "Sign up", "Verification")

/** Whom a payment goes to, when the message of its code says that. */
val Detail.Otp.payee: String? get() = purpose?.takeIf { amount != null && it !in noMerchant }
