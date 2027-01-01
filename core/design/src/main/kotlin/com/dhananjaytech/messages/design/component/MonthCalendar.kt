package com.dhananjaytech.messages.design.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.motion.switchTravel
import com.dhananjaytech.messages.design.text.datePattern
import com.dhananjaytech.messages.design.text.textLocale
import com.dhananjaytech.messages.design.theme.AppTheme
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import kotlin.math.abs

/**
 * One month at a time; the arrows or a swipe turn it. The week begins as the user's country counts it.
 * Days before [first] and after [last] cannot be chosen. [today] has a ring.
 */
@Composable
fun MonthCalendar(
    selected: LocalDate,
    onSelect: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
    today: LocalDate = LocalDate.now(),
    first: LocalDate? = null,
    last: LocalDate? = null,
) = MarkedCalendar(selected, onSelect, modifier, today, first, last) { 0f }

/** The calendar with a line of [mark] dp under the chosen day. */
@Composable
internal fun MarkedCalendar(selected: LocalDate, onSelect: (LocalDate) -> Unit, modifier: Modifier, today: LocalDate, first: LocalDate?, last: LocalDate?, mark: () -> Float) {
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    val locale = textLocale()
    val title = remember(locale) { datePattern("yMMMM", locale) }
    val spokenDay = remember(locale) { datePattern("yMMMMEEEEd", locale) }
    val firstDay = remember(locale) { WeekFields.of(locale).firstDayOfWeek }
    var month by remember(YearMonth.from(selected)) { mutableStateOf(YearMonth.from(selected)) }
    val back = first == null || month > YearMonth.from(first)
    val forward = last == null || month < YearMonth.from(last)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val turn by rememberUpdatedState<(Long) -> Unit> { step -> if (if (step < 0) back else forward) month = month.plusMonths(step) }
    Column(
        modifier.fillMaxWidth().pointerInput(rtl) {
            var moved = 0f
            detectHorizontalDragGestures(
                onDragStart = { moved = 0f },
                onDragEnd = { if (abs(moved) > 40.dp.toPx()) turn(if ((moved < 0) != rtl) 1L else -1L) },
            ) { change, amount ->
                change.consume()
                moved += amount
            }
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppText(title.format(month), Modifier.weight(1f).padding(start = 8.dp).semantics { heading(); liveRegion = LiveRegionMode.Polite }, AppTheme.type.bodyStrong)
            Turn(false, back) { turn(-1L) }
            Turn(true, forward) { turn(1L) }
        }
        Row(Modifier.fillMaxWidth().clearAndSetSemantics { }) {
            repeat(7) { i ->
                AppText(
                    firstDay.plus(i.toLong()).getDisplayName(TextStyle.NARROW, locale), { colors.inkSoft }, Modifier.weight(1f).padding(vertical = 4.dp),
                    AppTheme.type.section.capped(1.3f), 1, TextAlign.Center,
                )
            }
        }
        AnimatedContent(month, transitionSpec = { motion.switchTravel(targetState > initialState) }, label = "month") { shown ->
            Column {
                val lead = (shown.atDay(1).dayOfWeek.value - firstDay.value + 7) % 7
                repeat((lead + shown.lengthOfMonth() + 6) / 7) { week ->
                    Row(Modifier.fillMaxWidth()) {
                        repeat(7) { column ->
                            val number = week * 7 + column - lead + 1
                            if (number in 1..shown.lengthOfMonth()) {
                                val date = shown.atDay(number)
                                val open = (first == null || date >= first) && (last == null || date <= last)
                                Day(date, date == selected, date == today, open, spokenDay, mark, Modifier.weight(1f)) { onSelect(date) }
                            } else Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Turn(forward: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = AppTheme.colors
    val label = stringResource(if (forward) R.string.design_next_month else R.string.design_previous_month)
    RoundButton(
        if (forward) LineIcons.ChevronRight else LineIcons.ChevronLeft, label, onClick,
        Modifier.semantics { if (!enabled) disabled() }, filled = false, tint = if (enabled) colors.ink else colors.line,
    )
}

@Composable
private fun Day(date: LocalDate, chosen: Boolean, today: Boolean, enabled: Boolean, spokenDay: DateTimeFormatter, mark: () -> Float, modifier: Modifier, onClick: () -> Unit) {
    val colors = AppTheme.colors
    val on = animateFloatAsState(if (chosen) 1f else 0f, AppTheme.motion.spring(Springs.Press), label = "day")
    val spoken = remember(date, spokenDay) { spokenDay.format(date) }
    Box(
        modifier.heightIn(min = Finger).clip(CircleShape)
            .tap(enabled = enabled, press = 0.92f, onClick = onClick)
            .semantics { contentDescription = spoken; selected = chosen }
            .drawBehind {
                val r = size.minDimension / 2 - 2.dp.toPx()
                val p = on.value
                if (today) drawCircle(colors.accent, r, style = Stroke(1.5.dp.toPx()))
                if (p > 0f) drawCircle(colors.accent, r * (0.6f + 0.4f * p), alpha = p.coerceAtMost(1f))
            },
        Alignment.Center,
    ) {
        AppText(
            date.dayOfMonth.toString(), { if (on.value > 0.6f) colors.onAccent else if (enabled) colors.ink else colors.inkSoft.copy(alpha = 0.5f) },
            Modifier.clearAndSetSemantics { }.then(if (chosen) Modifier.cueLine(mark, (-1).dp) { colors.onAccent } else Modifier), AppTheme.type.value.capped(1.4f), 1,
        )
    }
}
