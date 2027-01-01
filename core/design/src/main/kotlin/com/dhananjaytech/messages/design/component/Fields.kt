package com.dhananjaytech.messages.design.component

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.CornerStyle
import kotlin.math.abs
import kotlin.math.roundToInt

/** A filled text field, 48 dp high. [hint] shows while it is empty and names the field for TalkBack. */
@Composable
fun AppTextField(
    value: String,
    onChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    style: TextStyle = AppTheme.type.field,
    singleLine: Boolean = true,
    error: Boolean = false,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    actions: KeyboardActions = KeyboardActions.Default,
    transformation: VisualTransformation = VisualTransformation.None,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = AppTheme.colors
    var focused by remember { mutableStateOf(false) }
    val shape = AppTheme.shapes.field
    InputBox(value, onChange, hint, style, singleLine, keyboard, actions, transformation, modifier.onFocusChanged { focused = it.isFocused }) { field ->
        Row(
            Modifier
                .fillMaxWidth()
                .drawBehind {
                    val outline = shape.createOutline(size, layoutDirection, this)
                    val radius = (outline as? androidx.compose.ui.graphics.Outline.Rounded)?.roundRect?.topLeftCornerRadius ?: CornerRadius.Zero
                    drawRoundRect(colors.track, cornerRadius = radius)
                    if (focused || error) {
                        val line = 1.5.dp.toPx()
                        drawRoundRect(
                            if (error) colors.error else colors.accent, Offset(line / 2, line / 2),
                            Size(size.width - line, size.height - line), radius, Stroke(line),
                        )
                    }
                }
                .heightIn(min = 48.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            Arrangement.spacedBy(10.dp),
            Alignment.CenterVertically,
        ) {
            leading?.invoke()
            Box(Modifier.weight(1f), Alignment.CenterStart) { field() }
            trailing?.invoke()
        }
    }
}

/** The round search field with a clear button. 44 dp high. */
@Composable
fun SearchField(
    value: String,
    onChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    onSearch: () -> Unit = {},
) {
    val colors = AppTheme.colors
    InputBox(
        value, onChange, hint, AppTheme.type.body, true, KeyboardOptions(imeAction = ImeAction.Search),
        KeyboardActions(onSearch = { onSearch() }), VisualTransformation.None, modifier,
    ) { field ->
        Row(
            Modifier
                .fillMaxWidth()
                .drawBehind {
                    val r = CornerRadius(minOf(size.height / 2, 26.dp.toPx()))
                    val line = 1.dp.toPx()
                    drawRoundRect(colors.cardFill, cornerRadius = r)
                    drawRoundRect(colors.cardEdge, Offset(line / 2, line / 2), Size(size.width - line, size.height - line), r, Stroke(line))
                }
                .heightIn(min = 44.dp)
                .padding(start = 14.dp),
            Arrangement.spacedBy(9.dp),
            Alignment.CenterVertically,
        ) {
            AppIcon(LineIcons.Search, size = 19.dp, tint = colors.inkSoft)
            Box(Modifier.weight(1f).padding(vertical = 8.dp), Alignment.CenterStart) { field() }
            if (value.isNotEmpty()) {
                Box(
                    Modifier.smallTap { onChange("") }.size(44.dp),
                    Alignment.Center,
                ) { AppIcon(LineIcons.Close, size = 17.dp, tint = colors.inkSoft, label = stringResource(R.string.design_clear)) }
            } else {
                Spacer(Modifier.size(5.dp))
            }
        }
    }
}

@Composable
private fun InputBox(
    value: String, onChange: (String) -> Unit, hint: String, style: TextStyle, singleLine: Boolean, keyboard: KeyboardOptions,
    actions: KeyboardActions, transformation: VisualTransformation, modifier: Modifier, frame: @Composable (@Composable () -> Unit) -> Unit,
) {
    val colors = AppTheme.colors
    BasicTextField(
        value = value, onValueChange = onChange, modifier = modifier.semantics { contentDescription = hint },
        textStyle = style.copy(color = colors.ink), singleLine = singleLine, keyboardOptions = keyboard, keyboardActions = actions,
        visualTransformation = transformation, cursorBrush = SolidColor(colors.accent),
        decorationBox = { inner ->
            frame {
                if (value.isEmpty()) AppText(hint, style = style, color = colors.inkSoft, maxLines = if (singleLine && keyboard.keyboardType != KeyboardType.Password) 1 else 3)
                inner()
            }
        },
    )
}

/**
 * A slider with the accent track and a ring thumb. [steps] places are marked by a tick under the finger; 0 is
 * smooth. [track] replaces the track, for example with a rainbow.
 */
@Composable
fun AppSlider(
    value: Float,
    onChange: (Float) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    range: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    valueText: String? = null,
    track: Brush? = null,
    thumb: Color = Color.Unspecified,
    onDone: () -> Unit = {},
) {
    val colors = AppTheme.colors
    val haptics = AppTheme.haptics
    val motion = AppTheme.motion
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val span = (range.endInclusive - range.start).takeIf { it > 0f } ?: 1f
    var held by remember { mutableStateOf(false) }
    val grow = androidx.compose.animation.core.animateFloatAsState(if (held) 1f else 0f, motion.spring(Springs.Press), label = "thumb")
    val change by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    val now by rememberUpdatedState(value)
    fun snapped(share: Float): Float {
        val s = share.coerceIn(0f, 1f)
        val stepped = if (steps > 0) (s * steps).roundToInt() / steps.toFloat() else s
        return range.start + stepped * span
    }
    Box(
        modifier
            .fillMaxWidth()
            .height(44.dp)
            .semantics {
                contentDescription = label
                if (valueText != null) stateDescription = valueText
                progressBarRangeInfo = ProgressBarRangeInfo(value, range, steps)
                setProgress { target ->
                    change(snapped((target - range.start) / span))
                    done()
                    true
                }
            }
            .pointerInput(range, steps, rtl) {
                val inset = 13.dp.toPx()
                fun move(x: Float) {
                    val share = ((x - inset) / (size.width - 2 * inset)).let { if (rtl) 1f - it else it }
                    val next = snapped(share)
                    if (abs(next - now) > span * 0.0005f) {
                        if (steps > 0) haptics.tick()
                        change(next)
                    }
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    // A vertical drag still scrolls the page: the thumb moves at once, the page takes over if it wants to.
                    held = true
                    move(down.position.x)
                    horizontalDrag(down.id) { it.consume(); move(it.position.x) }
                    held = false
                    done()
                }
            }
            .drawBehind {
                val inset = 13.dp.toPx()
                val h = (if (track != null) 12.dp else 8.dp).toPx()
                val y = size.height / 2
                val share = ((value - range.start) / span).coerceIn(0f, 1f)
                val room = size.width - 2 * inset
                val x = inset + room * if (rtl) 1f - share else share
                val r = CornerRadius(h / 2)
                if (track != null) {
                    drawRoundRect(track, Offset(0f, y - h / 2), Size(size.width, h), r)
                } else {
                    drawRoundRect(colors.trackStrong, Offset(0f, y - h / 2), Size(size.width, h), r)
                    if (rtl) drawRoundRect(colors.accent, Offset(x, y - h / 2), Size(size.width - x, h), r)
                    else drawRoundRect(colors.accent, Offset(0f, y - h / 2), Size(x, h), r)
                    if (steps in 1..12) for (i in 0..steps) {
                        val dot = inset + room * i / steps
                        drawCircle((if (dot <= x) colors.onAccent else colors.inkSoft).copy(alpha = 0.45f), 1.5.dp.toPx(), Offset(dot, y))
                    }
                }
                val big = 13.dp.toPx() * (1f + 0.12f * grow.value)
                drawCircle(Color.Black.copy(alpha = 0.10f), big + 1.dp.toPx(), Offset(x, y + 1.dp.toPx()))
                drawCircle(if (track != null) Color.White else colors.accent, big, Offset(x, y))
                drawCircle(if (track == null) Color.White else if (thumb == Color.Unspecified) colors.accent else thumb, big - (if (track != null) 3.dp else 7.dp).toPx(), Offset(x, y))
            },
    )
}

/** The rainbow of a hue slider. */
val HueTrack: Brush = Brush.horizontalGradient((0..12).map { Color.hsl(it * 30f % 360f, 0.68f, 0.52f) })

/** One of a row of colour dots. 48 dp to touch, 34 to see. */
@Composable
fun ColorDot(color: Color, selected: Boolean, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: IconRef? = null) {
    val colors = AppTheme.colors
    val haptics = AppTheme.haptics
    val motion = AppTheme.motion
    val on = androidx.compose.animation.core.animateFloatAsState(if (selected) 1f else 0f, motion.spring(Springs.Pop), label = "dot")
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Box(
        modifier.reach(Modifier.tap(role = androidx.compose.ui.semantics.Role.RadioButton, haptic = false, ink = false, source = source) { haptics.tick(); onClick() })
            .size(44.dp).pressScale(source, 0.86f)
            .semantics { contentDescription = label; this.selected = selected }
            .drawBehind {
                val r = 16.dp.toPx()
                drawCircle(color, r)
                if (on.value > 0f) drawCircle(colors.ink, r + 3.dp.toPx() * on.value, alpha = on.value.coerceIn(0f, 1f), style = Stroke(2.dp.toPx()))
            },
        Alignment.Center,
    ) {
        val ink = com.dhananjaytech.messages.design.theme.readableOn(color)
        if (selected) AppIcon(LineIcons.Check, size = 18.dp, tint = ink) else if (icon != null) AppIcon(icon, size = 18.dp, tint = ink)
    }
}
