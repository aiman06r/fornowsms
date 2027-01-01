package com.dhananjaytech.messages.inbox.text

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.text.format.DateFormat
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.icon.spendIcon
import com.dhananjaytech.messages.design.text.Times
import com.dhananjaytech.messages.design.text.textLocale
import com.dhananjaytech.messages.inbox.R
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart

/**
 * Words, dates and times in the user's language and clock. Safe on any thread: rows are written in the background.
 * Equal when made from the same: a page that comes back must not write all its rows again.
 */
@Stable
internal data class Words(private val context: Context, val zone: ZoneId, private val locale: Locale, private val use24Hour: Boolean) {
    /** The formats are those of the whole app. */
    private val times = Times(context, zone, use24Hour, locale)

    fun get(@StringRes id: Int, vararg args: Any): String = if (args.isEmpty()) context.getString(id) else context.getString(id, *args)
    fun count(@PluralsRes id: Int, n: Int): String = context.resources.getQuantityString(id, n, n)

    fun date(at: Long): LocalDate = times.date(at)

    /** "9:18 AM". */
    fun time(at: Long): String = times.time(at)

    /** "7 PM" on the full hour, otherwise "7:15 PM". */
    fun shortTime(at: Long): String = times.shortTime(at)

    /** "28 Dec", with the year when it is far away. */
    fun day(date: LocalDate, today: LocalDate): String = times.day(date, today)

    fun weekday(date: LocalDate): String = times.weekday(date)
    fun month(date: LocalDate, today: LocalDate): String = if (date.year == today.year) times.month(date) else times.monthAndYear(date)

    /** "Today", "Tomorrow", "28 Dec". */
    fun near(date: LocalDate, today: LocalDate): String = times.near(date, today)

    private fun ahead(at: Long, today: LocalDate) = (date(at).toEpochDay() - today.toEpochDay()).toInt()

    /** The day first, because the end of a line is cut: "Tomorrow, Desk lamp", "28 Dec at 11 AM, Dr Mehta". */
    fun dayFirst(at: Long, today: LocalDate, dayOnly: Boolean, what: String): String {
        val time = if (dayOnly || times.isDayOnly(at)) null else shortTime(at)
        return when (ahead(at, today)) {
            0 -> if (time == null) get(R.string.inbox_today_what, what) else get(R.string.inbox_today_at_what, time, what)
            1 -> if (time == null) get(R.string.inbox_tomorrow_what, what) else get(R.string.inbox_tomorrow_at_what, time, what)
            else -> near(date(at), today).let { day -> if (time == null) get(DesignR.string.common_pair, day, what) else get(R.string.inbox_day_at_what, day, time, what) }
        }
    }

    /** "Tomorrow, Pune to Mumbai". */
    fun dayOfTrip(at: Long, today: LocalDate, from: String, to: String): String = when (ahead(at, today)) {
        0 -> get(R.string.inbox_today_trip, from, to)
        1 -> get(R.string.inbox_tomorrow_trip, from, to)
        else -> get(R.string.inbox_day_trip, near(date(at), today), from, to)
    }

    /** "By 7 PM, Desk lamp". Without a name "Arrives by 7 PM". */
    fun arrives(at: Long, today: LocalDate, dayOnly: Boolean, what: String?): String {
        val time = if (dayOnly || times.isDayOnly(at)) null else shortTime(at)
        if (what != null && time == null) return dayFirst(at, today, true, what)
        return when (ahead(at, today)) {
            0 -> if (time == null) get(R.string.inbox_arrives_today) else if (what == null) get(R.string.inbox_arrives_today_by, time) else get(R.string.inbox_today_by_what, time, what)
            1 -> if (time == null) get(R.string.inbox_arrives_tomorrow) else if (what == null) get(R.string.inbox_arrives_tomorrow_by, time) else get(R.string.inbox_tomorrow_by_what, time, what)
            else -> day(date(at), today).let { day ->
                if (time == null) get(R.string.inbox_arrives_day, day) else if (what == null) get(R.string.inbox_arrives_day_by, day, time) else get(R.string.inbox_day_by_what, day, time, what)
            }
        }
    }

    /** Under the name of a parcel on its card: "By 7 PM", "Tomorrow", "28 Dec by 7 PM". */
    fun arrival(at: Long, today: LocalDate, dayOnly: Boolean): String {
        val time = if (dayOnly || times.isDayOnly(at)) null else shortTime(at)
        return when {
            time == null -> near(date(at), today)
            ahead(at, today) == 0 -> get(DesignR.string.common_by_time, time)
            ahead(at, today) == 1 -> get(R.string.inbox_tomorrow_by, time)
            else -> get(DesignR.string.common_day_by_time, near(date(at), today), time)
        }
    }

    /** "today", "tomorrow", "in 3 days", "2 days late". */
    fun left(date: LocalDate, today: LocalDate): String {
        val days = (date.toEpochDay() - today.toEpochDay()).toInt()
        return when {
            days == 0 -> get(DesignR.string.common_today_inside)
            days == 1 -> get(DesignR.string.common_tomorrow_inside)
            days > 0 -> count(R.plurals.inbox_in_days, days)
            else -> count(DesignR.plurals.common_days_late, -days)
        }
    }

    /** The time column of a row. Under a day heading the day itself is not repeated. With [now] today's times say "5 min". */
    fun rowTime(at: Long, today: LocalDate, headings: Boolean, now: Long? = null): String {
        val date = date(at)
        val ago = today.toEpochDay() - date.toEpochDay()
        return when {
            ago <= 0L -> now?.let { since(it - at) } ?: time(at)
            ago == 1L -> if (headings) time(at) else near(date, today)
            ago < 7L -> weekday(date)
            else -> day(date, today)
        }
    }

    private fun since(millis: Long): String? = when (val minutes = millis / 60_000) {
        in 1L..59L -> count(R.plurals.inbox_minutes_ago, minutes.toInt())
        in 60L..1439L -> count(R.plurals.inbox_hours_ago, (minutes / 60).toInt())
        0L -> get(R.string.inbox_just_now)
        else -> null
    }

    /** For TalkBack: always the day and the time. */
    fun spokenTime(at: Long, today: LocalDate): String = date(at).let { if (it == today) time(at) else get(DesignR.string.common_pair, near(it, today), time(at)) }

    fun name(category: Category): String = category.name ?: when (category.id) {
        CategoryId.ALL -> get(DesignR.string.common_all)
        CategoryId.PERSONAL -> get(DesignR.string.common_category_personal)
        CategoryId.MONEY -> get(DesignR.string.common_category_transactions)
        CategoryId.OTP -> get(DesignR.string.common_category_otp)
        CategoryId.BILLS -> get(DesignR.string.common_category_bills)
        CategoryId.TRAVEL -> get(DesignR.string.common_category_travel)
        CategoryId.ORDERS -> get(DesignR.string.common_category_orders)
        CategoryId.OFFERS -> get(DesignR.string.common_category_offers)
        CategoryId.SPAM -> get(DesignR.string.common_category_spam)
        CategoryId.SERVICES -> get(DesignR.string.common_category_services)
        else -> spendIcon(category.spendCategory ?: category.iconKey)?.let { get(it.label) } ?: category.iconKey.replaceFirstChar { it.uppercase() }
    }

    /** The engine's English status in the user's language. A waiting list keeps its number. */
    fun tripStatus(status: String): String = when {
        status == "Confirmed" -> get(DesignR.string.common_trip_confirmed)
        status == "Cancelled" -> get(DesignR.string.common_trip_cancelled)
        status == "Rescheduled" -> get(DesignR.string.common_trip_new_time)
        status == "Delayed" -> get(R.string.inbox_trip_delayed)
        status == "Arriving" -> get(DesignR.string.common_trip_arriving)
        status == "Waitlist" -> get(DesignR.string.common_trip_waiting_list)
        status.startsWith("Waitlist ") -> get(DesignR.string.common_waiting_list_number, status.removePrefix("Waitlist ").trim())
        else -> status
    }
}

/** The user's time zone. */
internal fun AppClock.zoneId(): ZoneId = runCatching { ZoneId.of(zone) }.getOrDefault(ZoneId.systemDefault())

/** What the phone's clock is set to. */
private data class PhoneTime(val zone: ZoneId, val hours24: Boolean, val today: LocalDate)

private fun AppClock.read(context: Context): PhoneTime = zoneId().let { PhoneTime(it, DateFormat.is24HourFormat(context), Instant.ofEpochMilli(now()).atZone(it).toLocalDate()) }

/** Says when the user, the network or a journey has set the clock, its format or the time zone. */
private fun Context.clockChanges(): Flow<Unit> = callbackFlow {
    val receiver = object : BroadcastReceiver() { override fun onReceive(context: Context, intent: Intent) { trySend(Unit) } }
    registerReceiver(receiver, IntentFilter(Intent.ACTION_TIME_CHANGED).apply { addAction(Intent.ACTION_TIMEZONE_CHANGED); addAction(Intent.ACTION_DATE_CHANGED) })
    // The clock is read once more, for a change that came before this.
    trySend(Unit)
    awaitClose { unregisterReceiver(receiver) }
}.flowOn(Dispatchers.Default)

/** The words of a page and today's date. They follow the phone's clock; at rest they wake once, at midnight, and only while the screen is visible. */
@Composable
internal fun rememberWords(clock: AppClock, use24Hour: Boolean?): Pair<Words, LocalDate> {
    val context = LocalContext.current
    val locale = textLocale()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var time by remember(clock, context) { mutableStateOf(clock.read(context)) }
    LaunchedEffect(clock, context, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            context.clockChanges().onStart { emit(Unit) }.collectLatest {
                while (true) {
                    val now = clock.read(context)
                    time = now
                    delay((now.today.plusDays(1).atStartOfDay(now.zone).toInstant().toEpochMilli() - clock.now()).coerceAtLeast(1_000))
                }
            }
        }
    }
    val hours24 = use24Hour ?: time.hours24
    return remember(context, locale, time.zone, hours24) { Words(context, time.zone, locale, hours24) } to time.today
}
