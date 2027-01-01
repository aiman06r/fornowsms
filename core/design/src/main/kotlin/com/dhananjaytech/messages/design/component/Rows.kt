package com.dhananjaytech.messages.design.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.Curves
import com.dhananjaytech.messages.design.motion.DropMark
import com.dhananjaytech.messages.design.text.oneLine
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.RowStyle
import kotlinx.coroutines.delay

/** A SIM's name and colour as the user set them. [short] is the one or two letters on its small card; null: the first letter of the name, see [marked]. */
@Immutable
data class SimStyle(val name: String, val color: Color, val short: String? = null) {
    internal val letters: String get() = (short?.trim()?.ifEmpty { null } ?: name.take(1)).take(2).uppercase()
}

/** The SIMs of this phone, each with a mark of its own: the first letter of its name, or 1 and 2 when two names begin with the same letter. */
fun List<SimStyle>.marked(): List<SimStyle> {
    val same = groupingBy { it.letters }.eachCount()
    return mapIndexed { index, sim -> if (sim.short.isNullOrBlank() && same.getValue(sim.letters) > 1) sim.copy(short = (index + 1).toString()) else sim }
}

enum class Money { Out, In, Plain }

/** An amount in the money colours. Red and green mean money and nothing else. */
@Composable
fun Amount(text: String, kind: Money, modifier: Modifier = Modifier, style: TextStyle = AppTheme.type.amount) {
    val colors = AppTheme.colors
    AppText(
        // The sign stays before the number, also where the language is written from the right.
        text, modifier = modifier, style = style.copy(textDirection = TextDirection.Ltr), maxLines = 1,
        color = {
            when (kind) {
                Money.Out -> colors.moneyOut
                Money.In -> colors.moneyIn
                Money.Plain -> colors.ink
            }
        },
    )
}

/**
 * One conversation or message in a list. It follows the user's density, up to a single line.
 *
 * [leading] is an [Avatar] or [IconTile] of `AppTheme.sizes.avatar`; [trailing] holds the useful part on the second
 * line: an [Amount], a [CopyChip]. While [selecting] the avatar becomes a [SelectCircle].
 */
@Composable
fun MessageRow(
    title: String,
    snippet: AnnotatedString,
    time: String,
    leading: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    unread: Int = 0,
    pinned: Boolean = false,
    starred: Boolean = false,
    muted: Boolean = false,
    sim: SimStyle? = null,
    selecting: Boolean = false,
    selected: Boolean = false,
    divider: Boolean = false,
    /** Read out by TalkBack instead of the parts, for example "HDFC Bank, paid 1,856 rupees to DMart, 9:18 AM, unread". */
    spoken: String? = null,
    onLongClick: (() -> Unit)? = null,
    /** For a name that travels to the next page: `Modifier.shared("name-$id", text = true)`. */
    titleModifier: Modifier = Modifier,
    /** Writes the whole name of the [sim]. Normally the row shows its small card and TalkBack says the name. */
    simName: Boolean = false,
    /** Name and words stand out. It can differ from [unread]: a company's new message is bold without a dot. */
    bold: Boolean = unread > 0,
    /** On the dot or number, for example a scale while it comes or goes. */
    badgeModifier: Modifier = Modifier,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = AppTheme.colors
    val sizes = AppTheme.sizes
    val type = AppTheme.type
    val motion = AppTheme.motion
    val picked = animateFloatAsState(if (selected) 1f else 0f, motion.fade(120), label = "picked")
    val lead = if (sizes.oneLine) 12.dp else 14.dp
    val gap = if (sizes.oneLine) 9.dp else 12.dp
    val spec = AppTheme.spec
    val pictures = selecting || spec.showPictures
    val lined = divider && spec.dividers && spec.rowStyle != RowStyle.OwnCards
    val soft = { colors.inkSoft }
    Box(
        modifier
            .fillMaxWidth()
            .drawBehind {
                if (picked.value > 0f) drawRect(colors.accent.copy(alpha = 0.10f * picked.value))
                if (lined) {
                    val x = (if (pictures) lead + sizes.avatar + gap else lead).toPx()
                    val w = size.width - x - 14.dp.toPx()
                    val left = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) 14.dp.toPx() else x
                    drawRect(colors.lineSoft, Offset(left, 0f), Size(w, 1.dp.toPx()))
                }
            }
            .tap(role = null, onClick = onClick, onLongClick = onLongClick, longLabel = stringResource(R.string.common_select), haptic = false)
            .semantics(mergeDescendants = true) {
                if (selecting) this.selected = selected
                if (spoken != null) contentDescription = spoken
            },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = lead, vertical = sizes.rowPadding)
                .heightIn(min = if (sizes.oneLine) 40.dp else 0.dp),
            Arrangement.spacedBy(gap),
            Alignment.CenterVertically,
        ) {
            if (pictures) Box(Modifier.size(sizes.avatar), Alignment.Center) {
                Turning(selecting, selected, sizes.avatar, leading)
            }
            if (sizes.oneLine) {
                OneLine(title, titleModifier, snippet, time, unread, bold, badgeModifier, pinned, sim, trailing)
            } else {
                Column(Modifier.weight(1f)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                            AppText(title, Modifier.weight(1f, fill = false).then(titleModifier), if (bold) type.nameUnread else type.name, maxLines = 1)
                            DropMark(pinned, LineIcons.PinFilled, tint = soft)
                            DropMark(starred, LineIcons.StarFilled, pops = true, tint = soft)
                            if (muted) AppIcon(LineIcons.Mute, soft, size = 13.dp)
                        }
                        if (sim != null) SimTag(sim, short = !simName || AppTheme.bigText)
                        AppText(time, soft, style = type.small, maxLines = 1)
                    }
                    val words = @Composable { place: Modifier -> AppText(snippet, soft, place, type.snippet, maxLines = sizes.snippetLines) }
                    val end = @Composable { row: RowScope ->
                        // With two lines the row's parts stand at the top, in the middle of the first one.
                        if (trailing != null && sizes.snippetLines > 1) Row(Modifier.heightIn(min = type.snippet.oneLine()), verticalAlignment = Alignment.CenterVertically) { trailing() }
                        else trailing?.invoke(row)
                        if (sizes.snippetLines == 1) UnreadBadge(unread, badgeModifier)
                        else if (unread > 0) Box(Modifier.heightIn(min = type.snippet.oneLine()), Alignment.Center) { UnreadBadge(unread, badgeModifier) }
                    }
                    val across = if (sizes.snippetLines > 1) Alignment.Top else Alignment.CenterVertically
                    val line = Modifier.padding(top = sizes.lineGap).heightIn(min = 19.dp)
                    if (AppTheme.bigText && trailing != null) WordsAndEnd({ words(Modifier) }, { Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = across) { end(this) } }, across, line)
                    else Row(line, Arrangement.spacedBy(8.dp), across) {
                        words(Modifier.weight(1f))
                        end(this)
                    }
                }
            }
        }
    }
}

/** Large text: the amount or code stands beside the words when these stay whole, or when it is small. Else it goes under them, at the same edge. */
@Composable
private fun WordsAndEnd(words: @Composable () -> Unit, end: @Composable () -> Unit, across: Alignment.Vertical, modifier: Modifier) =
    Layout(listOf(words, end), modifier.fillMaxWidth()) { (texts, ends), room ->
        val gap = 8.dp.roundToPx()
        val loose = room.copy(minWidth = 0, minHeight = 0)
        val right = ends.first().measure(loose)
        val left = room.maxWidth - right.width - gap
        val beside = left >= room.maxWidth * 3 / 5 || texts.first().maxIntrinsicWidth(room.maxHeight) <= left
        val text = texts.first().measure(if (beside) loose.copy(maxWidth = left) else loose)
        val height = maxOf(room.minHeight, if (beside) maxOf(text.height, right.height) else text.height + right.height)
        layout(room.maxWidth, height) {
            text.placeRelative(0, if (beside) across.align(text.height, height) else 0)
            right.placeRelative(room.maxWidth - right.width, if (beside) across.align(right.height, height) else height - right.height)
        }
    }

/** When picking starts the picture turns over and is the circle; when it ends it turns back. The row that was held goes first, then the others from the top. */
@Composable
private fun Turning(selecting: Boolean, selected: Boolean, size: Dp, picture: @Composable () -> Unit) {
    val motion = AppTheme.motion
    val turn = remember { Animatable(if (selecting) 1f else 0f) }
    val row = remember { intArrayOf(0) }
    LaunchedEffect(selecting) {
        val target = if (selecting) 1f else 0f
        if (turn.value == target) return@LaunchedEffect
        if (motion.full && !selected) delay(motion.millis(16 * row[0]).toLong())
        turn.animateTo(target, if (motion.full) motion.tween(TurnAway + TurnBack, easing = LinearEasing) else motion.fade())
    }
    val circle by remember { derivedStateOf { turn.value >= TurnHalf } }
    Box(
        Modifier
            .onPlaced { row[0] = (it.positionInRoot().y / (it.size.height * 1.5f).coerceAtLeast(1f)).toInt().coerceIn(1, 8) }
            .graphicsLayer {
                val t = turn.value
                if (t == 0f || t == 1f) return@graphicsLayer
                // 1 is flat, 0 is the edge.
                val flat = if (t < TurnHalf) 1f - Curves.Beat.transform(t / TurnHalf) else Curves.House.transform((t - TurnHalf) / (1f - TurnHalf))
                if (motion.full) rotationY = (if (t < TurnHalf) 90f else -90f) * (1f - flat) else alpha = flat
                cameraDistance = 12f
            },
        Alignment.Center,
    ) { if (circle) SelectCircle(selected, place = size) else picture() }
}

private const val TurnAway = 70
private const val TurnBack = 90
private const val TurnHalf = TurnAway / (TurnAway + TurnBack).toFloat()

@Composable
private fun RowScope.OneLine(
    title: String, titleModifier: Modifier, snippet: AnnotatedString, time: String, unread: Int, bold: Boolean, badgeModifier: Modifier, pinned: Boolean, sim: SimStyle?,
    trailing: (@Composable RowScope.() -> Unit)?,
) {
    val colors = AppTheme.colors
    val type = AppTheme.type
    val big = AppTheme.bigText
    val soft = { colors.inkSoft }
    AppText(
        title, Modifier.widthIn(max = 118.dp.withText(1.4f)).then(titleModifier),
        if (bold) type.cardTitle else type.value, maxLines = 1,
    )
    AppText(snippet, if (bold) ({ colors.ink }) else soft, Modifier.weight(1f), type.snippet, maxLines = 1)
    trailing?.invoke(this)
    if (sim != null) SimTag(sim, short = true)
    DropMark(pinned, LineIcons.PinFilled, size = 12.dp, tint = soft)
    if (!big) AppText(time, soft, style = type.meta, maxLines = 1)
    if (unread > 0) UnreadBadge(1, badgeModifier.size(7.dp))
}

/** A row of a card: tile, title, value and an arrow. 52 dp high with a 32 dp tile. */
@Composable
fun SettingRow(
    title: String,
    modifier: Modifier = Modifier,
    value: String? = null,
    leading: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    arrow: Boolean = onClick != null,
    divider: Boolean = false,
    enabled: Boolean = true,
    danger: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = AppTheme.colors
    val start = if (leading == null) 14.dp else 58.dp
    val stacked = AppTheme.bigText && value != null && title.length + value.length > 13
    Row(
        modifier
            .fillMaxWidth()
            .rowDivider(divider, start)
            .then(if (onClick == null) Modifier else Modifier.tap(enabled = enabled, onClick = onClick))
            .heightIn(min = 52.dp)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        leading?.invoke()
        val ink = {
            when {
                !enabled -> colors.inkSoft.copy(alpha = 0.6f)
                danger -> colors.error
                else -> colors.ink
            }
        }
        val soft = if (enabled) ({ colors.inkSoft }) else ink
        if (stacked) {
            Column(Modifier.weight(1f)) {
                AppText(title, ink, style = AppTheme.type.bodyMedium)
                AppText(value.orEmpty(), soft, style = AppTheme.type.value)
            }
        } else {
            AppText(title, ink, Modifier.weight(1f), AppTheme.type.bodyMedium)
            if (value != null) {
                AppText(value, soft, Modifier.widthIn(max = 190.dp), AppTheme.type.value, maxLines = 3, align = TextAlign.End)
            }
        }
        trailing?.invoke()
        if (arrow) AppIcon(LineIcons.ChevronRight, { colors.inkSoft }, size = 17.dp)
    }
}

/** A [SettingRow] with a switch. The whole row is one switch for touch and for TalkBack. */
@Composable
fun ToggleRow(
    title: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    divider: Boolean = false,
    enabled: Boolean = true,
) {
    val haptics = AppTheme.haptics
    SettingRow(
        title,
        modifier.toggleable(checked, enabled = enabled, role = Role.Switch) { haptics.tick(); onChange(it) },
        leading = leading, divider = divider, enabled = enabled,
        trailing = { AppToggle(checked, null, enabled = enabled) },
    )
}

/** A row that picks one of several values, with a round mark. */
@Composable
fun RadioRow(title: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, leading: (@Composable () -> Unit)? = null, divider: Boolean = false) {
    SettingRow(
        title, modifier.semantics { role = Role.RadioButton; this.selected = selected }, leading = leading, divider = divider, arrow = false, onClick = onClick,
        trailing = { SelectCircle(selected, place = 24.dp) },
    )
}

/** The hairline above a row, lined up with its text. */
@Composable
fun Modifier.rowDivider(show: Boolean, start: Dp = 58.dp, end: Dp = 14.dp): Modifier {
    if (!show || !AppTheme.spec.dividers) return this
    val colors = AppTheme.colors
    return drawBehind {
        val rtl = layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl
        val x = (if (rtl) end else start).toPx()
        drawRect(colors.lineSoft, Offset(x, 0f), Size(size.width - (start + end).toPx(), 1.dp.toPx()))
    }
}
