package com.dhananjaytech.messages.plan.text

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.text.Times
import com.dhananjaytech.messages.design.text.rememberTimes
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.plan.R
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** The app's [Times] with the few sentences that only Reminders and Money need. */
@Stable
class Dates(private val context: Context, private val times: Times) {
    val zone: ZoneId get() = times.zone
    val is24Hour: Boolean get() = times.is24Hour

    fun date(at: Long): LocalDate = times.date(at)
    fun localTime(at: Long): LocalTime = times.dateTime(at).toLocalTime()
    fun time(time: LocalTime): String = times.time(time)
    fun time(at: Long): String = times.time(at)
    fun shortTime(at: Long): String = times.shortTime(at)
    fun weekday(date: LocalDate): String = times.weekday(date)
    fun month(date: LocalDate): String = times.month(date, short = true)
    fun monthAndYear(date: LocalDate): String = times.monthAndYear(date)
    fun weekdayAndDay(date: LocalDate): String = times.weekdayAndDay(date)
    fun spoken(date: LocalDate): String = times.longDay(date)
    fun near(date: LocalDate, today: LocalDate): String = times.near(date, today)
    fun day(date: LocalDate, today: LocalDate): String = times.day(date, today)

    /** "Today, 9:18 AM", "Tomorrow, 10:02 AM", "23 Dec, 8:50 AM"; [inside] a sentence "tomorrow, 10:02 AM". */
    fun dayAndTime(at: Long, today: LocalDate, inside: Boolean = false): String = times.nearTime(at, today, inside)

    /** As [dayAndTime]. Midnight sharp means that the message named a day only: then the day alone. */
    fun paidAt(at: Long, today: LocalDate): String = if (localTime(at) == LocalTime.MIDNIGHT) times.near(date(at), today) else times.nearTime(at, today)

    /** "As of 9:18 AM", "As of yesterday", "As of 22 Dec". */
    fun asOf(at: Long, today: LocalDate): String = date(at).let { context.getString(DesignR.string.common_as_of, if (it == today) time(at) else times.near(it, today, inside = true)) }

    /** "By 7 PM", "By tomorrow, 7 PM", "By 24 Dec", or "Today". */
    fun by(at: Long, today: LocalDate, dayOnly: Boolean): String {
        val time = times.shortTime(at)
        // "7" and "PM" stay on one line.
        return times.by(at, today, dayOnly).replace(time, time.replace(' ', '\u00a0'))
    }

    /** "By 7 PM", without the day. */
    fun byTime(at: Long): String = context.getString(DesignR.string.common_by_time, times.shortTime(at))

    /** "3 h 10 min". */
    fun duration(millis: Long): String {
        val minutes = (millis / 60_000).toInt()
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h == 0 -> context.resources.getQuantityString(DesignR.plurals.common_minutes, m, m)
            m == 0 -> context.resources.getQuantityString(DesignR.plurals.common_hours, h, h)
            else -> context.getString(DesignR.string.common_hours_minutes, h, m)
        }
    }

    /** "Today", "Tomorrow", "In 3 days", "2 days late". */
    fun relative(date: LocalDate, today: LocalDate): String {
        val days = (date.toEpochDay() - today.toEpochDay()).toInt()
        return when {
            days in 0..1 -> times.near(date, today)
            days > 0 -> context.resources.getQuantityString(R.plurals.plan_in_days, days, days)
            else -> context.resources.getQuantityString(DesignR.plurals.common_days_late, -days, -days)
        }
    }
}

@Composable
fun rememberDates(clock: AppClock, use24Hour: Boolean?): Dates {
    val context = LocalContext.current
    val times = rememberTimes(clock, use24Hour)
    return remember(context, times) { Dates(context, times) }
}
