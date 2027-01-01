package com.dhananjaytech.messages.look.common

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.component.AppSlider
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.ChoiceChip
import com.dhananjaytech.messages.design.component.RoundButton
import com.dhananjaytech.messages.design.component.SegmentedSwitch
import com.dhananjaytech.messages.design.component.pressScale
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.text.rememberTextDensity
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.look.R

/** A choice shown as a small picture of itself with its name below. */
@Composable
internal fun OptionTile(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 66.dp,
    corner: Dp = 16.dp,
    picture: @Composable BoxScope.() -> Unit,
) {
    val colors = AppTheme.colors
    val haptics = AppTheme.haptics
    val ring = animateFloatAsState(if (selected) 1f else 0f, AppTheme.motion.fade(140), label = "ring")
    val source = remember { MutableInteractionSource() }
    Column(
        modifier
            .tap(role = Role.RadioButton, haptic = false, ink = false, source = source) { if (!selected) haptics.tick(); onClick() }
            .semantics(mergeDescendants = true) { this.selected = selected }
            .padding(4.dp),
        Arrangement.spacedBy(6.dp),
        Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.fillMaxWidth().height(height).pressScale(source, 0.96f)
                .drawWithContent {
                    drawContent()
                    val r = CornerRadius(corner.toPx())
                    drawRoundRect(colors.line, cornerRadius = r, style = Stroke(1.dp.toPx()))
                    if (ring.value > 0f) {
                        val out = 3.dp.toPx()
                        drawRoundRect(
                            colors.accent, Offset(-out, -out), Size(size.width + 2 * out, size.height + 2 * out),
                            CornerRadius(corner.toPx() + out), Stroke(2.dp.toPx()), alpha = ring.value,
                        )
                    }
                }
                .clip(RoundedCornerShape(corner)),
            Alignment.Center,
            content = picture,
        )
        AppText(label, style = AppTheme.type.section, color = if (selected) colors.ink else colors.inkSoft, maxLines = 2, align = TextAlign.Center)
    }
}

/**
 * Children of one width in as many columns as fit, at least one and at most [maxColumns]. The rows are evened out: six
 * tiles where four fit stand as three and three. With [words] below them they get wider with large text.
 */
@Composable
internal fun Tiles(minWidth: Dp, modifier: Modifier = Modifier, gap: Dp = 4.dp, maxColumns: Int = 8, words: Boolean = true, content: @Composable () -> Unit) {
    val grow = if (words) LocalDensity.current.fontScale.coerceIn(1f, 1.6f) else 1f
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Layout(content, modifier.fillMaxWidth().selectableGroup()) { items, constraints ->
        val space = gap.roundToPx()
        fun fit(tile: Dp) = ((constraints.maxWidth + space) / (tile.roundToPx() + space)).coerceIn(1, maxColumns)
        val fit = maxOf(fit(minWidth * grow), minOf(fit(minWidth), 2))
        val lines = lines(items.size, fit)
        val columns = lines(items.size, lines)
        val width = (constraints.maxWidth - space * (columns - 1)) / columns
        val rows = items.map { it.measure(Constraints(minWidth = width, maxWidth = width)) }.chunked(columns)
        val heights = rows.map { row -> row.maxOf { it.height } }
        layout(constraints.maxWidth, heights.sum() + space * (rows.size - 1).coerceAtLeast(0)) {
            var y = 0
            rows.forEachIndexed { index, row ->
                row.forEachIndexed { column, item ->
                    val x = column * (width + space)
                    item.place(if (rtl) constraints.maxWidth - x - width else x, y)
                }
                y += heights[index] + space
            }
        }
    }
}

/** How many lines [count] things need with [fit] on a line. */
private fun lines(count: Int, fit: Int) = ((count + fit - 1) / fit).coerceAtLeast(1)

/** Children in their own width that wrap into lines of about the same length, so no single one is left over. */
@Composable
internal fun EvenFlow(modifier: Modifier = Modifier, gap: Dp = 2.dp, content: @Composable () -> Unit) =
    Layout(content, modifier.fillMaxWidth()) { items, constraints ->
        val space = gap.roundToPx()
        val step = 8.dp.roundToPx()
        val all = items.map { it.measure(Constraints(maxWidth = constraints.maxWidth)) }
        fun wrap(limit: Int) = buildList<MutableList<Placeable>> {
            var x = 0
            for (item in all) {
                if (isEmpty() || x + item.width > limit) { add(mutableListOf()); x = 0 }
                last() += item
                x += item.width + space
            }
        }
        val widest = all.maxOfOrNull { it.width } ?: 0
        var rows = wrap(constraints.maxWidth)
        var limit = constraints.maxWidth - step
        while (limit >= widest) {
            val tighter = wrap(limit)
            if (tighter.size > rows.size) break
            rows = tighter
            limit -= step
        }
        val heights = rows.map { row -> row.maxOf { it.height } }
        val between = if (gap > 2.dp) space else 0
        layout(constraints.maxWidth, heights.sum() + between * (rows.size - 1).coerceAtLeast(0)) {
            var y = 0
            rows.forEachIndexed { index, row ->
                var x = 0
                for (item in row) {
                    item.placeRelative(x, y + (heights[index] - item.height) / 2)
                    x += item.width + space
                }
                y += heights[index] + between
            }
        }
    }

/** Some values side by side; the value itself is given back. When a word would break, they become chips that wrap. */
@Composable
internal fun <T> Choice(options: List<Pair<T, String>>, value: T, onPick: (T) -> Unit, modifier: Modifier = Modifier) = BoxWithConstraints(modifier.fillMaxWidth()) {
    val measurer = rememberTextMeasurer()
    val style = AppTheme.type.label
    val density = rememberTextDensity()
    val room = with(density) { (maxWidth - 6.dp).roundToPx() / options.size - 8.dp.roundToPx() }
    val names = options.map { it.second }
    val fits = remember(names, room, style, density) {
        room > 0 && names.all { name ->
            name.split(' ').all { measurer.measure(it, style, maxLines = 1, density = density).size.width <= room } &&
                measurer.measure(name, style, constraints = Constraints(maxWidth = room), density = density).lineCount <= 2
        }
    }
    if (fits) SegmentedSwitch(names, options.indexOfFirst { it.first == value }, { onPick(options[it].first) }, Modifier.fillMaxWidth())
    else EvenFlow(Modifier.selectableGroup(), gap = 6.dp) {
        for ((one, name) in options) ChoiceChip(name, one == value, { onPick(one) })
    }
}

/** A label with a control beside it, or [below] it, as always with large text. Above a control it is as big as a card's title. */
@Composable
internal fun Labelled(
    label: String, modifier: Modifier = Modifier, value: String? = null, below: Boolean = AppTheme.bigText, onNormal: (() -> Unit)? = null,
    control: @Composable (Modifier) -> Unit,
) {
    val name: @Composable (Modifier) -> Unit = { place ->
        Row(place.then(if (onNormal == null) Modifier else Modifier.doubleTap(onNormal)), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            AppText(label, Modifier.weight(1f, fill = false), if (below) AppTheme.type.label else AppTheme.type.value)
            if (value != null) AppText(value, if (onNormal == null) Modifier else Modifier.normalAction(onNormal), AppTheme.type.value, AppTheme.colors.inkSoft)
        }
    }
    if (below) Column(modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
        name(Modifier)
        control(Modifier.fillMaxWidth())
    } else Row(modifier.fillMaxWidth().heightIn(min = 44.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        name(Modifier.widthIn(min = 72.dp, max = 150.dp))
        control(Modifier.weight(1f))
    }
}

@Composable
internal fun LabelledSlider(
    label: String, value: Float, range: ClosedFloatingPointRange<Float>, onHold: (Float) -> Unit, onDone: () -> Unit,
    modifier: Modifier = Modifier, steps: Int = 0, valueText: String? = null,
    /** A double tap on the value goes back to this. */
    normal: Float? = null,
) {
    val haptics = AppTheme.haptics
    val back = normal?.let { { haptics.tick(); onHold(it); onDone() } }
    Labelled(label, modifier, valueText, onNormal = back) { place -> AppSlider(value, onHold, label, place, range, steps, valueText, onDone = onDone) }
}

@Composable
private fun Modifier.doubleTap(onTap: () -> Unit): Modifier {
    val now by rememberUpdatedState(onTap)
    return pointerInput(Unit) { detectTapGestures(onDoubleTap = { now() }) }
}

/** The same for TalkBack. */
@Composable
private fun Modifier.normalAction(onTap: () -> Unit): Modifier {
    val name = stringResource(R.string.look_normal)
    return semantics { customActions = listOf(CustomAccessibilityAction(name) { onTap(); true }) }
}

/** Minus, a number, plus. One adjustable thing for TalkBack. */
@Composable
internal fun Stepper(value: Int, range: IntRange, label: String, less: String, more: String, onChange: (Int) -> Unit, modifier: Modifier = Modifier) {
    val colors = AppTheme.colors
    Row(
        modifier.semantics { stateDescription = "$label $value" }
            .drawBehind { drawRoundRect(colors.track, cornerRadius = CornerRadius(size.height / 2)) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RoundButton(LineIcons.Minus, less, { if (value > range.first) onChange(value - 1) }, filled = false, tint = if (value > range.first) colors.ink else colors.inkSoft)
        AppText(
            value.toString(), Modifier.widthIn(min = 28.dp).semantics { contentDescription = "$label $value" },
            AppTheme.type.bodyStrong, align = TextAlign.Center, maxLines = 1,
        )
        RoundButton(LineIcons.Plus, more, { if (value < range.last) onChange(value + 1) }, filled = false, tint = if (value < range.last) colors.ink else colors.inkSoft)
    }
}
