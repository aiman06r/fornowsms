package com.dhananjaytech.messages.design.component

import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R
import com.dhananjaytech.messages.design.motion.fourFrames
import com.dhananjaytech.messages.design.motion.rememberMoment
import com.dhananjaytech.messages.design.text.datePattern
import com.dhananjaytech.messages.design.text.textLocale
import com.dhananjaytech.messages.design.text.uses24Hour
import com.dhananjaytech.messages.design.theme.AppTheme
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.abs

/**
 * Picks a day and a time that is still to come. [confirm] words the button, for example "Send tomorrow, 6:00 PM". It gets
 * the day as it is written inside a sentence; when it puts the day first, the day gets its capital letter.
 * [onPick] runs when the sheet has closed. [use24Hour] null follows the phone. Give the app's own [zone].
 */
@Composable
fun WhenSheet(
    title: String,
    initial: Long,
    now: () -> Long,
    confirm: @Composable (String) -> String,
    onPick: (Long) -> Unit,
    onDismiss: () -> Unit,
    zone: ZoneId = ZoneId.systemDefault(),
    use24Hour: Boolean? = null,
) {
    val words = rememberDayWords(zone, use24Hour)
    val from = remember { Instant.ofEpochMilli(initial).atZone(zone) }
    var day by rememberSaveable { mutableLongStateOf(from.toLocalDate().toEpochDay()) }
    var minute by rememberSaveable { mutableIntStateOf(from.hour * 60 + from.minute) }
    var start by remember { mutableLongStateOf(now()) }
    // A shortcut changes the day and the hour at the same time: a short line under both shows it.
    var shortcuts by remember { mutableIntStateOf(0) }
    var byHand by remember { mutableStateOf(false) }
    val cue = rememberMoment(shortcuts, plays = AppTheme.motion.marks(editing = true)) { it.tween(CueTime, easing = LinearEasing) }
    val lively = AppTheme.motion.lively
    fun line(day: Boolean): Float = if (byHand) 0f else cueLine(cue.value * CueTime, day, lively)
    val date = LocalDate.ofEpochDay(day)
    val time = LocalTime.of(minute / 60, minute % 60)
    val at = date.atTime(time).atZone(zone).toInstant().toEpochMilli()
    val today = words.date(start)
    AppSheet(onDismiss, title = title, scrolls = false) { closer ->
        ScrollPart {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                remember(start, zone) { quickTimes(start, zone) }.forEach { quick ->
                    ChoiceChip(words.nearClock(quick, start), at == quick, {
                        if (at != quick) shortcuts++
                        byHand = false
                        val picked = Instant.ofEpochMilli(quick).atZone(zone)
                        day = picked.toLocalDate().toEpochDay()
                        minute = picked.hour * 60 + picked.minute
                    })
                }
            }
            Spacer(Modifier.height(12.dp))
            AppCard { MarkedCalendar(date, { byHand = true; day = it.toEpochDay() }, calendarSpace, today, today, today.plusYears(2)) { line(day = true) } }
            Spacer(Modifier.height(10.dp))
            AppCard { MarkedTimeSteps(time, { byHand = true; minute = it.hour * 60 + it.minute }, stepSpace, use24Hour) { line(day = false) } }
        }
        val future = at > start
        // Once it is pressed its words stay: the page behind may already have sent the message.
        var pressed by remember { mutableStateOf<String?>(null) }
        val label = pressed ?: if (future) inSentence(words.nearClock(at, start), words.nearClock(at, start, inside = true), confirm) else stringResource(R.string.design_later_time)
        AppButton(
            label,
            {
                // The sheet may have been open for a while.
                start = now()
                if (at > start) {
                    pressed = label
                    closer.act { onPick(at) }
                }
            },
            Modifier.padding(top = 14.dp).fillMaxWidth(), enabled = future,
        )
    }
}

/** Picks a day. [first] and [last] limit it; without them every day can be chosen. [onPick] runs at the tap. */
@Composable
fun DateSheet(title: String, date: LocalDate, today: LocalDate, onPick: (LocalDate) -> Unit, onDismiss: () -> Unit, first: LocalDate? = null, last: LocalDate? = null) {
    var day by rememberSaveable { mutableLongStateOf(date.toEpochDay()) }
    AppSheet(onDismiss, title = title, scrolls = false) { closer ->
        ScrollPart { AppCard { MonthCalendar(LocalDate.ofEpochDay(day), { day = it.toEpochDay() }, calendarSpace, today, first, last) } }
        AppButton(stringResource(R.string.common_done), { closer.act { onPick(LocalDate.ofEpochDay(day)) } }, Modifier.padding(top = 14.dp).fillMaxWidth())
    }
}

/** Picks a time of the day, to the minute. [onPick] runs at the tap. */
@Composable
fun TimeSheet(title: String, time: LocalTime, onPick: (LocalTime) -> Unit, onDismiss: () -> Unit, use24Hour: Boolean? = null) {
    var minute by rememberSaveable { mutableIntStateOf(time.hour * 60 + time.minute) }
    AppSheet(onDismiss, title = title, scrolls = false) { closer ->
        ScrollPart { AppCard { TimeSteps(LocalTime.of(minute / 60, minute % 60), { minute = it.hour * 60 + it.minute }, stepSpace, use24Hour) } }
        AppButton(stringResource(R.string.common_done), { closer.act { onPick(LocalTime.of(minute / 60, minute % 60)) } }, Modifier.padding(top = 14.dp).fillMaxWidth())
    }
}

private val calendarSpace = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
private val stepSpace = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)

/** Scrolls when it must, so the button below it always stays on the screen. */
@Composable
private fun ColumnScope.ScrollPart(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), content = content)

/** [confirm] with the day in small letters, or as it stands at the start when the sentence begins with it. */
@Composable
private fun inSentence(first: String, inside: String, confirm: @Composable (String) -> String): String {
    val text = confirm(inside)
    return if (text.startsWith(inside)) confirm(first) else text
}

private const val CueGrow = 180
private const val CueStay = 900
private const val CueTime = CueGrow + CueStay + 140

/** The length in dp of the line under the day or the hour, [now] ms after a shortcut. */
internal fun cueLine(now: Float, day: Boolean, lively: Boolean): Float = when {
    now >= CueTime -> 0f
    now > CueGrow + CueStay -> 8f * (CueTime - now) / 140f
    !lively -> 8f * (now / 100f).coerceAtMost(1f)
    day -> fourFrames(now / CueGrow, 0f, 6f, 10f, 8f)
    else -> fourFrames(now / CueGrow, 0f, 2f, 8f, 8f)
}

/** A short line at the lower edge of a chosen number. [length] is in dp, read while drawing. Calm: it fades at its full length. */
@Composable
internal fun Modifier.cueLine(length: () -> Float, up: Dp, color: () -> Color): Modifier {
    val lively = AppTheme.motion.lively
    return drawWithContent {
        drawContent()
        val long = length()
        if (long <= 0f) return@drawWithContent
        val half = (if (lively) long else 8f).dp.toPx() / 2
        val y = size.height - up.toPx()
        val ink = color()
        drawLine(ink, Offset(size.width / 2 - half, y), Offset(size.width / 2 + half, y), 2.dp.toPx(), StrokeCap.Round, alpha = if (lively) 1f else (long / 8f).coerceAtMost(1f))
    }
}

/** A few times that people often pick; only those still to come. */
internal fun quickTimes(now: Long, zone: ZoneId): List<Long> {
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val tomorrow = today.plusDays(1)
    val monday = today.with(TemporalAdjusters.next(DayOfWeek.MONDAY))
    return listOf(today.atTime(18, 0), today.atTime(21, 0), tomorrow.atTime(9, 0), tomorrow.atTime(18, 0), monday.atTime(9, 0))
        .map { it.atZone(zone).toInstant().toEpochMilli() }.filter { it > now + 5 * 60_000 }.distinct().take(4)
}

/** A day word at the start of a line and inside a sentence. */
internal class DayName(val first: String, val inside: String)

/** "Tomorrow, 6:00 PM" */
@Immutable
internal class DayWords(private val zone: ZoneId, private val locale: Locale, use24Hour: Boolean, private val today: DayName, private val tomorrow: DayName, private val pair: String) {
    private val clock = datePattern(if (use24Hour) "Hm" else "hma", locale)
    private val day = datePattern("EEEdMMM", locale)
    private val dayAndYear = datePattern("dMMMy", locale)

    fun date(at: Long): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()

    fun nearClock(at: Long, now: Long, inside: Boolean = false): String {
        val date = date(at)
        val days = date.toEpochDay() - date(now).toEpochDay()
        val near = when {
            days == 0L -> if (inside) today.inside else today.first
            days == 1L -> if (inside) tomorrow.inside else tomorrow.first
            abs(days) < 180 -> date.format(day)
            else -> date.format(dayAndYear)
        }
        return pair.format(near, Instant.ofEpochMilli(at).atZone(zone).format(clock).uppercase(locale))
    }
}

@Composable
private fun rememberDayWords(zone: ZoneId, use24Hour: Boolean?): DayWords {
    val locale = textLocale()
    val hours = uses24Hour(use24Hour)
    val today = DayName(stringResource(R.string.common_today), stringResource(R.string.common_today_inside))
    val tomorrow = DayName(stringResource(R.string.common_tomorrow), stringResource(R.string.common_tomorrow_inside))
    val pair = stringResource(R.string.common_pair)
    return remember(zone, locale, hours) { DayWords(zone, locale, hours, today, tomorrow, pair) }
}
