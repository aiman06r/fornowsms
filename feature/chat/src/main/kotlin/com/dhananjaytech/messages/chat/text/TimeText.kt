package com.dhananjaytech.messages.chat.text

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.text.Times
import com.dhananjaytech.messages.design.text.rememberTimes
import com.dhananjaytech.messages.model.AppGraph
import java.time.temporal.ChronoUnit
import com.dhananjaytech.messages.design.R as DesignR

/** Dates and times in the user's language, zone and clock. */
internal val LocalTimeText = staticCompositionLocalOf<Times> { error("No Times") }

@Composable
internal fun rememberTimeText(graph: AppGraph): Times {
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    return rememberTimes(graph.clock, settings.language.use24Hour)
}

internal fun Times.daysFrom(now: Long, at: Long): Int = ChronoUnit.DAYS.between(date(now), date(at)).toInt()

/**
 * When something happened that a message names. A message that names only a day is read as midnight: on the day it
 * came, the time it came says more. On another day `isDayOnly` stays true and no time may be shown.
 */
internal fun Times.happened(named: Long?, came: Long): Long = if (named == null || isDayOnly(named) && daysFrom(named, came) == 0) came else named

/** Sat, 26 Dec, 7:10 PM */
@Composable
internal fun Times.weekdayTime(at: Long): String = stringResource(DesignR.string.common_pair, weekdayAndDay(date(at)), time(at))

/** The line between messages: "Today, 9:30 AM", "Yesterday, 8:10 PM", "Wed 8:10 PM", "3 Nov, 8:10 PM". */
internal fun Times.separator(at: Long, now: Long): String = if (daysFrom(now, at) in -6..-2) weekday(date(at)) + " " + time(at) else nearTime(at, now)

/** The next full hour that is at least 30 minutes away. */
internal fun Times.soon(now: Long): Long = dateTime(now + 30 * 60_000).plusHours(1).withMinute(0).withSecond(0).withNano(0).toInstant().toEpochMilli()
