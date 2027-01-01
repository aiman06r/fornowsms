package com.dhananjaytech.messages.design.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeightIn
import androidx.compose.foundation.layout.requiredSizeIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dhananjaytech.messages.design.R
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.theme.AppTheme

/** [Danger] is red on a soft red: Block, Delete tab. [LastDanger] is solid red, only for the last question before something is gone. */
enum class ButtonKind { Primary, Soft, Quiet, Danger, Outline, LastDanger }

/** The main button, 44 dp high to see and 48 to touch. Give it `Modifier.fillMaxWidth()` or a weight. */
@Composable
fun AppButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.Primary,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    height: Dp = 44.dp,
) {
    val colors = AppTheme.colors
    val ink = {
        when (kind) {
            ButtonKind.Primary -> colors.onAccent
            ButtonKind.Soft -> colors.onAccentSoft
            ButtonKind.Quiet, ButtonKind.Outline -> colors.ink
            ButtonKind.Danger -> colors.tones(colors.error).ink
            ButtonKind.LastDanger -> colors.onDanger
        }
    }
    Row(
        modifier
            .smallTap(enabled = enabled, onClick = onClick)
            .heightIn(min = height)
            .then(if (enabled) Modifier else Modifier.alpha(0.45f))
            .drawBehind {
                val r = CornerRadius(minOf(size.height / 2, 28.dp.toPx()))
                when (kind) {
                    ButtonKind.Primary -> drawRoundRect(colors.accent, cornerRadius = r)
                    ButtonKind.Soft -> drawRoundRect(colors.accentSoft, cornerRadius = r)
                    ButtonKind.Quiet -> drawRoundRect(colors.track, cornerRadius = r)
                    ButtonKind.Danger -> drawRoundRect(colors.tones(colors.error).soft, cornerRadius = r)
                    ButtonKind.LastDanger -> drawRoundRect(colors.danger, cornerRadius = r)
                    ButtonKind.Outline -> drawRoundRect(colors.line, cornerRadius = r, style = Stroke(1.5.dp.toPx()))
                }
            }
            .padding(horizontal = 18.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            AppIcon(icon, ink, size = 20.dp)
            Spacer(Modifier.width(8.dp))
        }
        val style = AppTheme.type.button
        BasicText(
            text, style = style.copy(textAlign = TextAlign.Center), maxLines = 2, overflow = TextOverflow.Ellipsis,
            color = ColorProducer(ink),
            // Large text shrinks a little before a word is cut.
            autoSize = if (AppTheme.bigText) TextAutoSize.StepBased(style.fontSize * 0.65f, style.fontSize, 0.5.sp) else null,
        )
    }
}

/**
 * A small pill inside a card: Mark paid, Pay, Track. 30 dp high to see, 48 to touch; the room between the two may lie over the padding of the card. [spoken] is its full name for
 * TalkBack, such as "Mark Tata Power paid"; a description in [modifier] would go to the card instead.
 */
@Composable
fun SmallButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, soft: Boolean = false, tint: Color = Color.Unspecified, spoken: String? = null,
) {
    val colors = AppTheme.colors
    val ink = { if (tint == Color.Unspecified) colors.onAccentSoft else tint }
    Box(modifier, Alignment.Center) {
        Row(
            Modifier
                .smallTap(onClick = onClick)
                .then(if (spoken == null) Modifier else Modifier.semantics { contentDescription = spoken })
                .heightIn(min = 30.dp)
                .drawBehind {
                    val r = CornerRadius(size.height / 2)
                    drawRoundRect(if (soft) colors.accentSoft else colors.card, cornerRadius = r)
                    if (!soft) {
                        val line = 1.dp.toPx()
                        drawRoundRect(
                            if (tint == Color.Unspecified) colors.line else tint, Offset(line / 2, line / 2),
                            androidx.compose.ui.geometry.Size(size.width - line, size.height - line), r, Stroke(line),
                        )
                    }
                }
                .padding(horizontal = 12.dp, vertical = 5.dp),
            Arrangement.spacedBy(5.dp),
            Alignment.CenterVertically,
        ) {
            if (icon != null) AppIcon(icon, ink, size = 14.dp)
            WholeWords(text, AppTheme.type.buttonSmall.copy(textAlign = TextAlign.Center), ink, maxLines = if (AppTheme.bigText) 2 else 1)
        }
    }
}

/** Words that act: Select, Undo, Not now. As high as the words, 48 dp to touch. */
@Composable
fun TextAction(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, style: TextStyle = AppTheme.type.bodyStrong, color: Color = AppTheme.colors.onAccentSoft) {
    Box(modifier.smallTap(press = 1f, onClick = onClick).padding(horizontal = 14.dp), Alignment.Center) {
        AppText(text, style = style, color = color, maxLines = 1)
    }
}

/** A round button on the page: back, search, more. 40 dp to see, 48 to touch, 44 in the row. */
@Composable
fun RoundButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, filled: Boolean = true, tint: Color = Color.Unspecified) {
    val colors = AppTheme.colors
    Box(
        modifier.smallTap(press = 0.92f, onClick = onClick).size(44.dp)
            .semantics { contentDescription = label }
            .drawBehind {
                if (!filled) return@drawBehind
                val r = size.minDimension / 2 - 2.dp.toPx()
                drawCircle(colors.cardFill, r)
                drawCircle(colors.cardEdge, r - 0.5.dp.toPx(), style = Stroke(1.dp.toPx()))
            },
        Alignment.Center,
    ) { AppIcon(icon, size = 20.dp, tint = tint) }
}

/** An on/off switch of 48 by 28 dp. In a row, make the whole row toggleable and pass null for [onChange]. */
@Composable
fun AppToggle(checked: Boolean, onChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    val haptics = AppTheme.haptics
    val place = animateFloatAsState(if (checked) 1f else 0f, motion.spring(Springs.Press), label = "toggle")
    val tint = animateFloatAsState(if (checked) 1f else 0f, motion.fade(), label = "toggleTint")
    val source = remember { MutableInteractionSource() }
    val pressed = source.collectIsPressedAsState()
    val press = animateFloatAsState(if (pressed.value) 1f else 0f, motion.spring(Springs.Press), label = "togglePress")
    Box(
        modifier
            .then(
                if (onChange == null) Modifier else Modifier.reach(
                    Modifier.toggleable(checked, source, indication = null, enabled = enabled, role = Role.Switch) { haptics.tick(); onChange(it) },
                ),
            )
            .size(48.dp, 28.dp)
            .then(if (enabled) Modifier else Modifier.alpha(0.45f))
            .drawBehind {
                val p = place.value
                val t = tint.value
                val r = CornerRadius(size.height / 2)
                val rtl = layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl
                drawRoundRect(colors.trackStrong, cornerRadius = r)
                if (t < 1f) {
                    val line = 1.5.dp.toPx()
                    drawRoundRect(
                        colors.inkSoft.copy(alpha = 0.55f * (1f - t)), Offset(line / 2, line / 2),
                        androidx.compose.ui.geometry.Size(size.width - line, size.height - line), r, Stroke(line),
                    )
                }
                if (t > 0f) drawRoundRect(colors.accent, cornerRadius = r, alpha = t)
                val knob = 9.dp.toPx() * (1f + 0.1f * p)
                // The knob widens toward the way it will go while it is held.
                val stretch = 5.dp.toPx() * press.value
                val left = 14.dp.toPx()
                val travel = 20.dp.toPx() * p
                val x = left + travel - stretch * p
                val w = knob * 2 + stretch
                val from = x - knob
                val start = if (rtl) size.width - from - w else from
                drawRoundRect(
                    androidx.compose.ui.graphics.lerp(colors.inkSoft, colors.onAccent, t), Offset(start, size.height / 2 - knob),
                    androidx.compose.ui.geometry.Size(w, knob * 2), CornerRadius(knob),
                )
            },
    )
}

/** A choice in a wrap of choices. 36 dp high to see, 48 to touch. With [many] several can be on, and TalkBack calls it a checkbox. */
@Composable
fun ChoiceChip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, icon: IconRef? = null, many: Boolean = false) {
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    val on = animateFloatAsState(if (selected) 1f else 0f, motion.fade(120), label = "choice")
    Row(
        modifier
            .smallTap(role = if (many) Role.Checkbox else Role.RadioButton, press = 0.96f, onClick = onClick)
            .semantics { if (many) toggleableState = ToggleableState(selected) else this.selected = selected }
            .heightIn(min = 36.dp)
            .drawBehind {
                val r = CornerRadius(size.height / 2)
                val line = 1.dp.toPx()
                drawRoundRect(androidx.compose.ui.graphics.lerp(colors.card, colors.accentSoft, on.value), cornerRadius = r)
                drawRoundRect(
                    androidx.compose.ui.graphics.lerp(colors.line, colors.accent, on.value), Offset(line / 2, line / 2),
                    androidx.compose.ui.geometry.Size(size.width - line, size.height - line), r, Stroke(line),
                )
            }
            .padding(horizontal = 14.dp, vertical = 6.dp),
        Arrangement.spacedBy(7.dp),
        Alignment.CenterVertically,
    ) {
        val ink = { if (selected) colors.onAccentSoft else colors.ink }
        if (icon != null) AppIcon(icon, ink, size = 18.dp)
        AppText(text, ink, style = if (selected) AppTheme.type.tabSelected else AppTheme.type.tab, maxLines = 1)
    }
}

/**
 * A filter over a list: "Person" with an arrow, or the choice that was made, with a cross that takes it away. With
 * [menu] false it is just on or off: [onClick] turns it on and [onClear] off.
 */
@Composable
fun FilterChip(name: String, value: String?, onClick: () -> Unit, onClear: () -> Unit, modifier: Modifier = Modifier, menu: Boolean = true) {
    val colors = AppTheme.colors
    val on = value != null
    val ink = { if (on) colors.onAccentSoft else colors.ink }
    val fill = animateFloatAsState(if (on) 1f else 0f, AppTheme.motion.fade(140), label = "filter")
    val clear = stringResource(R.string.design_clear_name, name)
    val spoken = if (value == null || value == name) name else "$name, $value"
    Row(
        modifier.drawBehind {
            val line = 1.dp.toPx()
            val r = CornerRadius(size.height / 2)
            drawRoundRect(colors.cardFill, cornerRadius = r, alpha = 1f - fill.value)
            drawRoundRect(colors.accentSoft, cornerRadius = r, alpha = fill.value)
            drawRoundRect(androidx.compose.ui.graphics.lerp(colors.cardEdge, colors.accent, fill.value), Offset(line / 2, line / 2), androidx.compose.ui.geometry.Size(size.width - line, size.height - line), r, Stroke(line))
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.reach(Modifier.tap(ink = false) { if (on && !menu) onClear() else onClick() }).semantics { contentDescription = spoken; selected = on }
                .heightIn(min = 36.dp).padding(start = 14.dp, end = if (on && menu) 4.dp else if (menu) 11.dp else 14.dp),
            Arrangement.spacedBy(7.dp),
            Alignment.CenterVertically,
        ) {
            AppText(value ?: name, ink, style = AppTheme.type.tab, maxLines = 1)
            if (menu && !on) AppIcon(LineIcons.ChevronDown, ink, size = 16.dp)
        }
        if (on && menu) Box(Modifier.reach(Modifier.tap(ink = false, onClick = onClear)).semantics { contentDescription = clear }.size(36.dp), Alignment.Center) { AppIcon(LineIcons.Close, ink, size = 15.dp) }
    }
}

/** A small label with an icon, such as "4:12 left" or "Out for delivery". Not tappable. */
@Composable
fun Tag(text: String, color: Color, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    val colors = AppTheme.colors
    val ink = { colors.tones(color).ink }
    Row(
        modifier.heightIn(min = 26.dp).drawBehind {
            val r = CornerRadius(size.height / 2)
            val line = 1.dp.toPx()
            val tones = colors.tones(color)
            drawRoundRect(tones.soft, cornerRadius = r)
            drawRoundRect(tones.line, Offset(line / 2, line / 2), androidx.compose.ui.geometry.Size(size.width - line, size.height - line), r, Stroke(line))
        }.padding(horizontal = 10.dp, vertical = 4.dp),
        Arrangement.spacedBy(5.dp),
        Alignment.CenterVertically,
    ) {
        if (icon != null) AppIcon(icon, ink, size = 13.dp)
        AppText(text, ink, style = AppTheme.type.section, maxLines = 2)
    }
}
