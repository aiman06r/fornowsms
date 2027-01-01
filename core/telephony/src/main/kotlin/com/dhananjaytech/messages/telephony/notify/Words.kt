package com.dhananjaytech.messages.telephony.notify

import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import android.text.format.DateFormat
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.intel.ScamReason
import com.dhananjaytech.messages.intel.SmsInsight
import com.dhananjaytech.messages.model.FOREIGN_CURRENCY
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.SendError
import com.dhananjaytech.messages.model.settings.LanguageSettings
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.telephony.R
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Currency
import java.util.Date
import java.util.Locale

/**
 * This app in the user's language, or in the phone's. Always with the digits 0 to 9: Marathi and Bengali would write
 * their own digits in amounts and codes.
 */
internal fun Context.speaking(language: LanguageSettings): Context {
    val own = language.app?.let { arrayOf(Locale.forLanguageTag("${it.tag}-IN-u-nu-latn")) }
    val phone = resources.configuration.locales
    val locales = own ?: Array(phone.size()) {
        // The builder refuses a few old ones, such as Norwegian "no_NO_NY". No message may be lost over that.
        runCatching { Locale.Builder().setLocale(phone[it]).setUnicodeLocaleKeyword("nu", "latn").build() }.getOrDefault(phone[it])
    }
    return createConfigurationContext(Configuration(resources.configuration).apply { setLocales(LocaleList(*locales)) })
}

/** Short limits, so that a long row of digits in a hostile message costs no time. */
private const val NUMBER = """\p{Nd}(?:,?\p{Nd}){0,30}(?:\.\p{Nd}{1,4})?(?:\s{0,3}(?:lakhs?|lacs?|crores?|cr|k)(?!\p{L}))?"""

/**
 * An amount with its sign or its word, also in Indian digits: "₹500", "Rs. 1,499.00", "INR 5 lakh", "500 rupees", "500/-".
 * In "12 Rs 500" the sign can belong to either number, so both count.
 */
internal val AMOUNT = Regex(
    """(?i)(?:$NUMBER\s{0,3})?(?:(?<!\p{L})(?:rs\.?|inr|रुपये|रुपए|रु\.?)|₹|(?-i:$FOREIGN_CURRENCY))\s{0,3}$NUMBER|""" +
        """$NUMBER\s{0,3}(?:(?:₹|rs|inr|rupees?|(?-i:$FOREIGN_CURRENCY)|रुपये|रुपए|रु)(?![\p{L}\p{M}])|/-)""",
)

/** The words of a notification. [context] speaks the user's language; [use24Hour] null = as the phone does. */
class Words(val context: Context, private val now: Long, private val zone: ZoneId, use24Hour: Boolean? = null) {
    private val locale: Locale get() = context.resources.configuration.locales[0]
    private val hours24 = use24Hour ?: DateFormat.is24HourFormat(context)

    fun text(message: Message): String {
        val body = message.body.ifBlank { message.subject.orEmpty() }.trim()
        if (body.isNotEmpty()) return body
        val mime = message.parts.firstOrNull()?.mime ?: return context.getString(R.string.tel_new_message)
        return context.getString(
            when {
                mime.startsWith("image/") -> R.string.tel_photo
                mime.startsWith("video/") -> R.string.tel_video
                else -> R.string.tel_file
            },
        )
    }

    fun sender(address: String): String = address.ifBlank { context.getString(R.string.tel_unknown_sender) }

    /** "482916" as "482 916": easier to read, and copied without the space. */
    fun spaced(code: String): String = when {
        !code.all { it.isDigit() } -> code
        code.length == 6 -> code.take(3) + " " + code.drop(3)
        code.length == 8 -> code.take(4) + " " + code.drop(4)
        else -> code
    }

    /** For TalkBack: each digit on its own. */
    fun spoken(code: String): String = code.toList().joinToString(" ")

    fun money(money: Money): String {
        val currency = runCatching { Currency.getInstance(money.currency) }.getOrNull()
        val format = NumberFormat.getCurrencyInstance(if (money.currency == "INR") Locale.Builder().setLanguage("en").setRegion("IN").build() else locale)
        currency?.let { format.currency = it }
        val digits = currency?.defaultFractionDigits?.coerceAtLeast(0) ?: 2
        val unit = Math.pow(10.0, digits.toDouble()).toLong()
        val whole = money.minor % unit == 0L
        format.minimumFractionDigits = if (whole) 0 else digits
        format.maximumFractionDigits = if (whole) 0 else digits
        return format.format(java.math.BigDecimal.valueOf(money.minor, digits))
    }

    /** "26 Dec" */
    fun day(at: Long): String = written(at, "dMMM")

    /** "26 Dec, 6:30 pm" or "26 Dec, 18:30" */
    fun dayTime(at: Long): String = written(at, if (hours24) "dMMMHmm" else "dMMMhmma")

    /** "9 am" or "09:00" */
    fun hour(hour: Int): String = written(Instant.ofEpochMilli(now).atZone(zone).toLocalDate().atTime(hour, 0).atZone(zone).toInstant().toEpochMilli(), if (hours24) "Hmm" else "ha")

    /** Each language has its own order and marks. */
    private fun written(at: Long, parts: String): String =
        SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, parts), locale).apply { timeZone = java.util.TimeZone.getTimeZone(zone) }.format(Date(at))

    /** Two sentences, or the one that is there. Hindi and others do not end a sentence with a full stop. */
    fun sentences(first: String?, second: String?): String =
        if (first.isNullOrBlank() || second.isNullOrBlank()) first?.ifBlank { null } ?: second.orEmpty() else context.getString(R.string.tel_two_sentences, first, second)

    fun due(at: Long?): String? {
        if (at == null) return null
        val days = ChronoUnit.DAYS.between(Instant.ofEpochMilli(now).atZone(zone).toLocalDate(), Instant.ofEpochMilli(at).atZone(zone).toLocalDate())
        return when {
            days < 0 -> context.getString(R.string.tel_overdue, day(at))
            days == 0L -> context.getString(R.string.tel_due_today)
            days == 1L -> context.getString(R.string.tel_due_tomorrow)
            else -> context.getString(R.string.tel_due, day(at))
        }
    }

    /** What the code is for, or who gets the money: "Swiggy". */
    fun purpose(code: Detail.Otp, hideMoney: Boolean = false): String? = code.purpose?.takeIf { it.isNotBlank() }?.let { if (hideMoney) quiet(it) else it }

    /** The text with every amount covered, for the lock on Money. The inbox does the same. */
    fun quiet(text: String): String = AMOUNT.replace(text, HIDDEN_AMOUNT)

    /** A payment, a bill or a balance without its amounts and its own words: "Payment · Zepto", "Balance". */
    fun payment(insight: SmsInsight?): String {
        val detail = insight?.detail
        val paid = detail as? Detail.Transaction
        val what = when {
            detail is Detail.Balance -> DesignR.string.common_balance
            detail is Detail.Bill -> if (detail.paid) R.string.tel_bill_paid else R.string.tel_bill
            paid?.status == Detail.Transaction.Status.FAILED -> R.string.tel_payment_failed
            paid?.status == Detail.Transaction.Status.PENDING -> R.string.tel_payment_pending
            paid?.status == Detail.Transaction.Status.UPCOMING -> R.string.tel_payment_upcoming
            paid == null && insight?.kind == MessageKind.BILL -> R.string.tel_bill
            else -> R.string.tel_payment
        }
        return listOfNotNull(context.getString(what), paid?.counterparty?.takeIf { it.isNotBlank() }?.let(::quiet)).joinToString(" · ")
    }

    fun scam(reason: ScamReason): String = context.getString(
        when (reason) {
            ScamReason.PERSONAL_NUMBER_AS_COMPANY -> R.string.tel_scam_personal_number
            ScamReason.LINK_NOT_FROM_SENDER -> R.string.tel_scam_link
            ScamReason.SHORTENED_LINK -> R.string.tel_scam_short_link
            ScamReason.URGENT_THREAT -> R.string.tel_scam_threat
            ScamReason.ASKS_FOR_SECRET -> R.string.tel_scam_secret
            ScamReason.PRIZE_OR_REFUND_BAIT -> R.string.tel_scam_bait
            ScamReason.APP_INSTALL -> R.string.tel_scam_app
            ScamReason.LOOKALIKE_SENDER -> R.string.tel_scam_lookalike
            ScamReason.HIDDEN_CHARACTERS -> R.string.tel_scam_hidden
            ScamReason.LOOKS_LIKE_FRAUD -> R.string.tel_scam_looks_like
        },
    )

    fun error(error: SendError?): String? = when (error) {
        SendError.AIRPLANE_MODE -> R.string.tel_error_airplane
        SendError.NO_SERVICE -> R.string.tel_error_service
        SendError.NO_SIM -> R.string.tel_error_sim
        SendError.TOO_MANY -> R.string.tel_error_many
        SendError.TOO_LARGE -> R.string.tel_error_large
        SendError.NOT_DEFAULT_APP -> R.string.tel_error_role
        SendError.OTHER, null -> null
    }?.let(context::getString)

    /** A text without anything that could be opened. */
    fun withoutLinks(text: String): String = LINK.replace(text, context.getString(R.string.tel_link_removed))

    private companion object {
        const val HIDDEN_AMOUNT = "₹ ••••"
        val LINK = Regex("""(?i)\b(?:https?://|www\.)\S+|\b[\p{L}\d-]+(?:\.[\p{L}\d-]+)*\.[a-z]{2,}(?:/\S*)?""")
    }
}
