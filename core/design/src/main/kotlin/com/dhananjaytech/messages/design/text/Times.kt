package com.dhananjaytech.messages.design.text

import android.content.Context
import android.telephony.TelephonyManager
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.dhananjaytech.messages.design.R
import com.dhananjaytech.messages.model.AppClock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DecimalStyle
import java.util.Locale
import kotlin.math.abs

/**
 * The language that the texts of the app are really in, for dates beside them. A phone can speak a language that the app
 * has no texts for yet; then a Hindi month would stand in an English sentence. The country of the phone stays, but with an
 * Indian SIM it is India: many phones there are set to "English (United States)", and "Dec 28" is not how India writes it.
 */
fun textLocale(context: Context): Locale {
    val phone = context.resources.configuration.locales[0]
    val texts = context.getString(R.string.design_language)
    val own = Locale.forLanguageTag(texts).language == phone.language
    val country = if (hasIndianSim(context)) "IN" else phone.country
    return if (own && country == phone.country) phone else Locale.Builder().setLanguage(if (own) phone.language else texts).setRegion(country).build()
}

private fun hasIndianSim(context: Context): Boolean {
    val phone = context.getSystemService(TelephonyManager::class.java) ?: return false
    return phone.simCountryIso.orEmpty().ifEmpty { phone.networkCountryIso.orEmpty() }.equals("in", ignoreCase = true)
}

/** The same in a screen. */
@Composable
fun textLocale(): Locale {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    return remember(context, configuration) { textLocale(context) }
}

/**
 * Keeps an amount, a time or a name in one piece inside a sentence that is written from the right. Without it "−₹1,856"
 * reads "₹1,856−" there. Does nothing in the other languages.
 */
fun isolated(text: String, locale: Locale): String =
    if (TextUtils.getLayoutDirectionFromLocale(locale) == View.LAYOUT_DIRECTION_RTL) "\u2068$text\u2069" else text

/** The user's choice of clock; null follows the phone. */
@Composable
fun uses24Hour(choice: Boolean?): Boolean = choice ?: DateFormat.is24HourFormat(LocalContext.current)

/**
 * A pattern in the order of the language, such as `yMMMM`. The digits are 0 to 9 in every language. The clock says AM
 * and PM, never "in the morning", after a normal space.
 */
fun datePattern(skeleton: String, locale: Locale): DateTimeFormatter =
    DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton).replace('b', 'a').replace('B', 'a').replace('\u202f', ' '), locale)
        .withDecimalStyle(DecimalStyle.STANDARD)

/**
 * The one way to write times and days. [context] speaks the user's language. Safe on any thread, so rows can be written
 * in the background. In a screen: [rememberTimes].
 *
 * A function takes a day and today, or two moments in milliseconds: when it happened, and now.
 */
@Stable
class Times(private val context: Context, val zone: ZoneId, val is24Hour: Boolean, val locale: Locale = textLocale(context)) {
    private fun pattern(skeleton: String) = lazy { datePattern(skeleton, locale) }
    private fun word(form: String) = lazy { DateTimeFormatter.ofPattern(form, locale).withDecimalStyle(DecimalStyle.STANDARD) }

    private val hour by pattern(if (is24Hour) "Hm" else "hma")
    private val fullHour by pattern(if (is24Hour) "Hm" else "ha")
    private val dayMonth by pattern("dMMM")
    private val dayMonthYear by pattern("dMMMy")
    private val weekdayDayMonth by pattern("EEEdMMM")
    private val long by pattern("EEEEdMMMM")
    private val monthYear by pattern("MMMMy")
    private val weekday by word("EEE")
    private val month by word("LLLL")
    private val shortMonth by word("LLL")

    fun dateTime(at: Long): ZonedDateTime = Instant.ofEpochMilli(at).atZone(zone)
    fun date(at: Long): LocalDate = dateTime(at).toLocalDate()

    /** Midnight and 23:59 stand for a message that names a day and no time. Then no time may be shown. */
    fun isDayOnly(at: Long): Boolean = dateTime(at).let { it.hour == 0 && it.minute == 0 || it.hour == 23 && it.minute == 59 }

    /** "9:18 AM" or "09:18". */
    fun time(time: LocalTime): String = isolated(time.format(hour).uppercase(locale), locale)
    fun time(at: Long): String = time(dateTime(at).toLocalTime())

    /** "7 PM" on the full hour, else "7:15 PM". */
    fun shortTime(time: LocalTime): String = isolated(time.format(if (time.minute == 0) fullHour else hour).uppercase(locale), locale)
    fun shortTime(at: Long): String = shortTime(dateTime(at).toLocalTime())

    /** "28 Dec". The year comes with it only when another year could be meant. */
    fun day(date: LocalDate, today: LocalDate): String =
        isolated(date.format(if (date.year == today.year || abs(date.toEpochDay() - today.toEpochDay()) < 60) dayMonth else dayMonthYear), locale)

    fun day(at: Long, now: Long): String = day(date(at), date(now))

    /** "28 Dec 2026". */
    fun fullDay(date: LocalDate): String = date.format(dayMonthYear)

    /** "Sat". */
    fun weekday(date: LocalDate): String = date.format(weekday)

    /** "Sat, 26 Dec". */
    fun weekdayAndDay(date: LocalDate): String = date.format(weekdayDayMonth)

    /** "Saturday, 26 December", for TalkBack and large titles. */
    fun longDay(date: LocalDate): String = date.format(long)

    /** "December", or "Dec" when [short]. */
    fun month(date: LocalDate, short: Boolean = false): String = date.format(if (short) shortMonth else month)

    /** "December 2026". */
    fun monthAndYear(date: LocalDate): String = date.format(monthYear)

    /** "Today", "Tomorrow", "Yesterday" or "28 Dec". [inside] a sentence: "today". */
    fun near(date: LocalDate, today: LocalDate, inside: Boolean = false): String = when (date.toEpochDay() - today.toEpochDay()) {
        0L -> context.getString(if (inside) R.string.common_today_inside else R.string.common_today)
        1L -> context.getString(if (inside) R.string.common_tomorrow_inside else R.string.common_tomorrow)
        -1L -> context.getString(if (inside) R.string.design_yesterday_inside else R.string.common_yesterday)
        else -> day(date, today)
    }

    fun near(at: Long, now: Long): String = near(date(at), date(now))

    /** "Today, 9:18 AM" or "28 Dec, 9:18 AM". */
    fun nearTime(at: Long, today: LocalDate, inside: Boolean = false): String =
        context.getString(R.string.common_pair, near(date(at), today, inside), time(at))

    fun nearTime(at: Long, now: Long): String = nearTime(at, date(now))

    /** The end of a time: "By 7 PM" today, "By tomorrow, 7 PM", "By 28 Dec". With [dayOnly] no time is shown, and the present day is "Today". */
    fun by(at: Long, today: LocalDate, dayOnly: Boolean = isDayOnly(at)): String {
        val date = date(at)
        val end = when {
            date == today && dayOnly -> return near(date, today)
            date == today -> shortTime(at)
            dayOnly -> near(date, today, inside = true)
            else -> context.getString(R.string.common_pair, near(date, today, inside = true), shortTime(at))
        }
        return context.getString(R.string.common_by_time, end)
    }
}

/** The [Times] of this screen: its language, the zone of [clock] and `settings.language.use24Hour`. */
@Composable
fun rememberTimes(clock: AppClock, use24Hour: Boolean?): Times {
    val context = LocalContext.current
    val locale = textLocale()
    val hours = uses24Hour(use24Hour)
    val zone = clock.zone
    return remember(context, locale, zone, hours) { Times(context, runCatching { ZoneId.of(zone) }.getOrDefault(ZoneId.systemDefault()), hours, locale) }
}
