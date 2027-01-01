package com.dhananjaytech.messages.plan.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.model.AppClock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow

/** Today, and where the phone is. */
internal data class Day(val date: LocalDate, val zone: ZoneId)

internal fun AppClock.day(): Day {
    val here = runCatching { ZoneId.of(zone) }.getOrDefault(ZoneId.systemDefault())
    return Day(Instant.ofEpochMilli(now()).atZone(here).toLocalDate(), here)
}

/**
 * Changes at midnight, on a journey, and when the user sets the clock. One long delay would miss the last two, and the
 * sleep of the phone; so this looks once a minute, and only while a page listens. :core:data does the same.
 */
internal fun AppClock.days(): Flow<Day> = flow {
    while (true) {
        val day = day()
        emit(day)
        val midnight = day.date.plusDays(1).atStartOfDay(day.zone).toInstant().toEpochMilli()
        delay((midnight - now()).coerceIn(1_000, 60_000))
    }
}.distinctUntilChanged()

@Composable
internal fun rememberDay(clock: AppClock): Day = remember(clock) { clock.days() }.collectAsStateWithLifecycle(remember(clock) { clock.day() }).value
