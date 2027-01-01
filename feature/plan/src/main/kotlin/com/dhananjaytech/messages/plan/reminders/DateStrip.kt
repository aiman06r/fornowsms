package com.dhananjaytech.messages.plan.reminders

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateTo
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.capped
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.component.withText
import com.dhananjaytech.messages.design.motion.AppMotion
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.motion.rememberSlotFling
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.plan.R
import com.dhananjaytech.messages.plan.common.KindColours
import com.dhananjaytech.messages.plan.common.isLow
import com.dhananjaytech.messages.plan.text.Dates
import java.time.LocalDate
import kotlin.math.abs

private val DayWidth = 50.dp
private val DayHeight = 60.dp
/** On a phone on its side: weekday and number on one line. */
private val LowDayWidth = 68.dp
private val LowDayHeight = 48.dp
private val DayGap = 2.dp
private val MonthWidth = 48.dp

@Composable
@ReadOnlyComposable
private fun dayHeight(): Dp = if (isLow()) LowDayHeight.withText(1.3f) else DayHeight.withText(1.5f)

@Composable
internal fun rememberStripMap(first: LocalDate, days: Int): StripMap {
    val density = LocalDensity.current
    val day = if (isLow()) LowDayWidth.withText(1.3f) else DayWidth.withText(1.3f)
    val month = MonthWidth.withText(1.5f)
    // Whole pixels, as the list lays them out.
    return remember(first, days, density, day, month) {
        with(density) { StripMap(first, days, day.roundToPx().toFloat(), DayGap.roundToPx().toFloat(), month.roundToPx().toFloat()) }
    }
}

/** How far the strip is scrolled, in the pixels of [StripMap]. */
internal fun LazyListState.position(map: StripMap): Float = map.slot(firstVisibleItemIndex.coerceAtMost(map.days - 1)) + firstVisibleItemScrollOffset

/**
 * The row of dates. It follows the finger, a throw runs on and lands on a day, and the pill marks [selected]. Throwing
 * it only looks ahead; a tap chooses a day.
 */
@Composable
internal fun DateStrip(
    map: StripMap,
    state: LazyListState,
    selected: LocalDate,
    today: LocalDate,
    /** The kinds of reminders on each day: a dot for each. */
    dots: Map<LocalDate, List<ReminderKind>>,
    colours: KindColours,
    dates: Dates,
    onSelect: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
    edge: Dp = 12.dp,
) {
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    val height = dayHeight()
    val index = map.index(selected)
    // The pill lives in the strip's own coordinates, so scrolling never restarts its movement.
    val pill = remember(map) { Animatable(map.dayStart(index)) }
    LaunchedEffect(map, index, motion) { pill.animateTo(map.dayStart(index), motion.spring(Springs.Indicator)) }
    // A throw runs 0.18 s of its speed further, at most a week, and lands on a day.
    val fling = rememberSlotFling({ state.position(map) }, map::landing)
    LazyRow(
        modifier
            .fillMaxWidth()
            .height(height)
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val fade = 24.dp.toPx() / size.width
                drawRect(Brush.horizontalGradient(0f to Color.Transparent, fade / 2 to Color.Black, 1f - fade to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
            }
            .drawBehind {
                val left = edge.toPx() + pill.value - state.position(map)
                val x = if (layoutDirection == LayoutDirection.Rtl) size.width - left - map.day else left
                drawRoundRect(colors.accent, Offset(x, 0f), Size(map.day, size.height), CornerRadius(18.dp.toPx()))
            },
        state = state,
        contentPadding = PaddingValues(horizontal = edge),
        horizontalArrangement = Arrangement.spacedBy(DayGap),
        flingBehavior = fling,
    ) {
        items(map.days, key = { map.first.toEpochDay() + it }, contentType = { map.startsMonth(it) }) { i ->
            val date = map.date(i)
            StripDay(map, i, date, date == selected, date == today, dots[date].orEmpty(), colours, dates) { onSelect(date) }
        }
    }
}

@Composable
private fun StripDay(map: StripMap, index: Int, date: LocalDate, on: Boolean, today: Boolean, dots: List<ReminderKind>, colours: KindColours, dates: Dates, onClick: () -> Unit) {
    val colors = AppTheme.colors
    val haptics = AppTheme.haptics
    val density = LocalDensity.current
    val spoken = dates.spoken(date) + ", " + pluralStringResource(R.plurals.plan_reminder_count, dots.size, dots.size)
    val tick = { if (!on) haptics.tick(); onClick() }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (map.startsMonth(index)) {
            Box(Modifier.width(with(density) { map.month.toDp() }).clearAndSetSemantics { }, Alignment.Center) {
                AppText(dates.month(date), style = AppTheme.type.label.capped(1.5f), color = colors.onAccentSoft, maxLines = 1)
            }
        }
        val ink by animateColorAsState(if (on) colors.onAccent else colors.ink, AppTheme.motion.fade(120), label = "day")
        val soft by animateColorAsState(if (on) colors.onAccent else colors.inkSoft, AppTheme.motion.fade(120), label = "weekday")
        Column(
            Modifier
                .width(with(density) { map.day.toDp() })
                .height(dayHeight())
                .clip(RoundedCornerShape(18.dp))
                .drawBehind {
                    if (!today || on) return@drawBehind
                    val line = 1.5.dp.toPx()
                    drawRoundRect(colors.accent.copy(alpha = 0.55f), Offset(line / 2, line / 2), Size(size.width - line, size.height - line), CornerRadius(17.dp.toPx()), Stroke(line))
                }
                .tap(haptic = false, onClick = tick)
                .clearAndSetSemantics {
                    contentDescription = spoken
                    role = Role.Tab
                    selected = on
                    onClick { tick(); true }
                },
            Arrangement.spacedBy(if (isLow()) 0.dp else 2.dp, Alignment.CenterVertically),
            Alignment.CenterHorizontally,
        ) {
            val weekday: @Composable () -> Unit = { AppText(dates.weekday(date), style = AppTheme.type.section.capped(1.3f), color = soft, maxLines = 1) }
            val number: @Composable () -> Unit = { AppText(date.dayOfMonth.toString(), style = AppTheme.type.figureSmall.capped(1.3f), color = ink, maxLines = 1) }
            if (isLow()) Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) { weekday(); number() }
            else { weekday(); number() }
            Spacer(
                Modifier.size(24.dp, 7.dp).drawBehind {
                    val r = 3.dp.toPx()
                    val shown = dots.take(3)
                    val step = 9.dp.toPx()
                    shown.forEachIndexed { i, kind ->
                        val dot = colours.of(kind)
                        val fill = if (on) colors.onAccent else if (colors.isDark) colors.tones(dot).ink else dot
                        drawCircle(fill, r, Offset(size.width / 2 + (i - (shown.size - 1) / 2f) * step, size.height / 2))
                    }
                },
            )
        }
    }
}

/** Brings the chosen day into view with one day of room before it. Does nothing when it is already well inside. */
internal suspend fun LazyListState.reveal(map: StripMap, date: LocalDate, motion: AppMotion, always: Boolean) {
    val index = map.index(date)
    val now = position(map)
    val start = map.dayStart(index)
    val width = layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset
    if (width <= 0) {
        scrollToItem((index - 1).coerceAtLeast(0))
        return
    }
    if (!always && start >= now && start + map.day <= now + width * 0.9f) return
    val target = map.slot((index - 1).coerceAtLeast(0))
    if (!motion.full || abs(target - now) > width * 2) scrollToItem((index - 1).coerceAtLeast(0))
    else animateScrollBy(target - now, motion.tween(AppMotion.Standard))
}
