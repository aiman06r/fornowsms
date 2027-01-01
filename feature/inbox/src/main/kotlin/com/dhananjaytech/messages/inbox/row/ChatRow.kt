package com.dhananjaytech.messages.inbox.row

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.sensitiveContent
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.Amount
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.Avatar
import com.dhananjaytech.messages.design.component.IconTile
import com.dhananjaytech.messages.design.component.MessageRow
import com.dhananjaytech.messages.design.component.Money
import com.dhananjaytech.messages.design.component.Tag
import com.dhananjaytech.messages.design.component.pressScale
import com.dhananjaytech.messages.design.component.reach
import com.dhananjaytech.messages.design.component.smallTap
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.motion.catches
import com.dhananjaytech.messages.design.motion.shared
import com.dhananjaytech.messages.design.text.asTextSize
import com.dhananjaytech.messages.design.text.payColours
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.LocalCodesHiddenWhenShared
import com.dhananjaytech.messages.design.theme.IconStyle
import com.dhananjaytech.messages.inbox.R
import com.dhananjaytech.messages.inbox.common.rememberPhoto
import com.dhananjaytech.messages.inbox.text.HIDDEN_AMOUNT
import com.dhananjaytech.messages.inbox.text.dots
import kotlinx.coroutines.delay

/** What the user can do with a row. One stable object per screen, so scrolling creates nothing. */
@Stable
internal interface RowActions {
    fun open(row: RowUi)
    fun hold(row: RowUi)
    fun copy(row: RowUi, code: Fact.Code)
    fun reveal(row: RowUi)

    /** "Not sure", or a tap on the picture of a company: where does this belong? */
    fun sort(row: RowUi)

    /** The clock that codes run by. */
    fun now(): Long
}

/** The picture of a row, or of a card. */
@Composable
internal fun PictureTile(picture: Picture, size: Dp, modifier: Modifier = Modifier) {
    when (picture) {
        is Picture.Person -> Avatar(picture.name, modifier, size, rememberPhoto(picture.photo), picture.group)
        is Picture.Icon -> IconTile(picture.icon, modifier, picture.color, size)
        is Picture.Letters -> LetterTile(picture, size, modifier)
    }
}

/** A square, so a company does not look like a person. */
@Composable
private fun LetterTile(picture: Picture.Letters, size: Dp, modifier: Modifier) {
    val colors = AppTheme.colors
    val style = AppTheme.spec.iconStyle
    val tones = { colors.tones(if (style == IconStyle.OneColour) colors.accentTone else picture.color) }
    val shape = AppTheme.shapes.tile(size)
    val plain = style == IconStyle.Line
    Box(
        modifier.size(size).clearAndSetSemantics { }.background(if (plain) Color.Transparent else tones().soft, shape).border(1.dp, if (plain) colors.line else tones().line, shape), Alignment.Center,
    ) {
        // The tile does not grow with the text, so its letters must not either.
        AppText(picture.text, { if (plain) colors.ink else tones().ink }, style = AppTheme.type.bodyStrong.copy(fontSize = (size * 0.36f).coerceAtLeast(11.dp).asTextSize()), maxLines = 1)
    }
}

/** One conversation. [revealed] shows an amount or a code that the settings hide. */
@Composable
internal fun ChatRow(
    row: RowUi,
    actions: RowActions,
    modifier: Modifier = Modifier,
    divider: Boolean = false,
    selecting: Boolean = false,
    selected: Boolean = false,
    revealed: Boolean = false,
    copied: Boolean = false,
    /** Name and words stand out. The dot is only for people; a company's new message is bold without one. */
    bold: Boolean = row.unread > 0,
    /** Changes when a new message has just landed in this row while the user looks: picture and dot answer. */
    landed: Int = 0,
    /** Several rows are read together: their dots leave one after another. */
    dotDelay: Int = 0,
    /** Swipes, for people who cannot swipe. */
    more: List<CustomAccessibilityAction> = emptyList(),
    /** Picture and name travel to the chat. False where one chat can stand in two rows of a page. */
    travels: Boolean = true,
    /** A tap on the picture of a company asks for its category. A person's picture is part of the row. */
    sorts: Boolean = false,
) {
    val locks = LocalLocks.current
    @Suppress("NAME_SHADOWING") val row = remember(row, locks) { locks.row(row) }
    val sizes = AppTheme.sizes
    val copy = stringResource(DesignR.string.common_copy_code)
    val show = stringResource(DesignR.string.common_show)
    val sort = stringResource(R.string.inbox_not_sure_action)
    val change = stringResource(R.string.inbox_change_category)
    val picks = sorts && row.split && !row.locked && !selecting
    val fact = row.fact
    // The row was written while its code still worked.
    var over by remember(fact) { mutableStateOf(row.spokenOld != null && actions.now() >= ((fact as? Fact.Code)?.until ?: Long.MAX_VALUE)) }
    val lineAmount = sizes.oneLine && fact is Fact.Amount && (!fact.hidden || revealed)
    val snippet = if (lineAmount) amountFirst(fact, row.snippet) else row.snippet.payColours()
    val spoken = remember(row, more, copy, show, sort, change, picks) {
        buildList {
            when (fact) {
                is Fact.Code -> add(CustomAccessibilityAction(copy) { actions.copy(row, fact); true })
                is Fact.NotSure -> add(CustomAccessibilityAction(sort) { actions.sort(row); true })
                else -> Unit
            }
            if ((fact as? Fact.Code)?.hidden == true || (fact as? Fact.Amount)?.hidden == true) add(CustomAccessibilityAction(show) { actions.reveal(row); true })
            if (picks && fact != Fact.NotSure) add(CustomAccessibilityAction(change) { actions.sort(row); true })
            addAll(more)
        }
    }
    val dot = rememberDot(row, landed, dotDelay)
    // Large text needs the whole first line for the name. The time stands at the end of the second one.
    val below = AppTheme.bigText && !sizes.oneLine && row.time.isNotEmpty()
    // Replace just the row face on entry and exit. All visible rings start together.
    androidx.compose.runtime.key(selecting) {
        MessageRow(
            row.title, snippet, if (below) "" else row.time,
            leading = {
                val picture = @Composable { PictureTile(row.picture, sizes.avatar, (if (travels) Modifier.shared("avatar-" + row.id.value) else Modifier).catches(landed)) }
                if (picks) PicksCategory({ actions.sort(row) }, { actions.hold(row) }, picture) else picture()
            },
            onClick = { actions.open(row) }, onLongClick = { actions.hold(row) },
            modifier = (if (row.secret && LocalCodesHiddenWhenShared.current) modifier.sensitiveContent(true) else modifier)
                .then(if (spoken.isEmpty() || selecting) Modifier else Modifier.semantics { customActions = spoken }),
            unread = dot.count, bold = bold, badgeModifier = dot.modifier, pinned = row.pinned, starred = row.starred, muted = row.muted, sim = row.sim, simName = row.simName, selecting = selecting, selected = selected, divider = divider,
            spoken = row.spokenOld?.takeIf { over } ?: row.spoken, titleModifier = if (travels) Modifier.shared("name-" + row.id.value, text = true) else Modifier,
            trailing = if (!below && (fact == null || lineAmount)) null else ({
                // A code hangs out of its line, so the time keeps away from it.
                if (below) Column(verticalArrangement = Arrangement.spacedBy(if (fact is Fact.Code) 6.dp else 0.dp), horizontalAlignment = Alignment.End) {
                    if (fact != null) FactView(row, fact, revealed, copied, actions) { over = true }
                    AppText(row.time, style = AppTheme.type.meta, color = AppTheme.colors.inkSoft, maxLines = 1)
                } else if (fact != null && !lineAmount) FactView(row, fact, revealed, copied, actions) { over = true }
            }),
        )
    }
}

/** Only the picture itself reacts, and only when the finger stays on it: a scroll or a swipe that begins here goes on. For TalkBack the row has a named action. */
@Composable
private fun PicksCategory(onPick: () -> Unit, onHold: () -> Unit, picture: @Composable () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    Box(Modifier.clearAndSetSemantics { }) {
        Box(Modifier.reach(Modifier.tap(role = null, ink = false, source = touch, onLongClick = onHold, onClick = onPick)).pressScale(touch, 0.92f)) { picture() }
    }
}

/** The unread dot of a row. It stays for a moment after the count is gone, so it can shrink away. */
private class Dot(val count: Int, val modifier: Modifier)

@Composable
private fun rememberDot(row: RowUi, landed: Int, delayMillis: Int): Dot {
    val motion = AppTheme.motion
    val now = if (row.company) 0 else row.unread
    var shown by remember(row.id) { mutableIntStateOf(now) }
    val size = remember(row.id) { Animatable(1f) }
    val wait by rememberUpdatedState(delayMillis)
    LaunchedEffect(row.id, now) {
        if (now == 0 && shown > 0) {
            if (motion.full) delay(wait.toLong())
            size.animateTo(0f, if (motion.full) motion.tween(120) else motion.fade(100))
        }
        shown = now
        size.snapTo(1f)
    }
    val lands = remember(row.id) { intArrayOf(landed) }
    LaunchedEffect(landed) {
        if (landed == lands[0]) return@LaunchedEffect
        lands[0] = landed
        size.snapTo(if (motion.full) 0.7f else 1f)
        size.animateTo(1f, motion.spring(Springs.Press))
    }
    val calm = !motion.full
    return Dot(maxOf(now, shown), remember(size, calm) { Modifier.graphicsLayer { if (calm) alpha = size.value else { scaleX = size.value; scaleY = size.value } } })
}

@Composable
private fun amountFirst(fact: Fact.Amount, rest: AnnotatedString): AnnotatedString {
    val colors = AppTheme.colors
    val ink = when (fact.kind) {
        Money.Out -> colors.moneyOut
        Money.In -> colors.moneyIn
        Money.Plain -> colors.ink
    }
    return remember(fact, rest, ink) {
        buildAnnotatedString {
            withStyle(SpanStyle(ink, fontWeight = FontWeight(650), fontFeatureSettings = "tnum")) { append(fact.text) }
            append(" ")
            append(rest)
        }
    }
}

@Composable
private fun FactView(row: RowUi, fact: Fact, revealed: Boolean, copied: Boolean, actions: RowActions, onOld: () -> Unit) {
    when (fact) {
        is Fact.Amount ->
            if (fact.hidden && !revealed) Amount(HIDDEN_AMOUNT, Money.Plain, Modifier.revealOnTap(row, actions))
            else Amount(fact.text, fact.kind, if (fact.hidden) Modifier.revealOnTap(row, actions) else Modifier)
        is Fact.Code -> LiveChip(fact, if (fact.hidden && !revealed) dots(fact.shown) else fact.shown, copied, actions::now, onOld) { actions.copy(row, fact) }
        is Fact.Plain -> AppText(fact.text, style = AppTheme.type.amount, maxLines = 1)
        Fact.NotSure -> Tag(stringResource(DesignR.string.common_not_sure), AppTheme.colors.warn, Modifier.smallTap(ink = false, shape = AppTheme.shapes.chip) { actions.sort(row) })
    }
}

@Composable
private fun Modifier.revealOnTap(row: RowUi, actions: RowActions) = smallTap(stringResource(DesignR.string.common_show), ink = false) { actions.reveal(row) }.padding(horizontal = 2.dp)

/** Rows inside show up to [lines] lines of the message. The text is scaled already, so it is not scaled twice. */
@Composable
internal fun PreviewLines(lines: Int, content: @Composable () -> Unit) {
    val spec = AppTheme.spec
    AppTheme(remember(spec, lines) { spec.copy(previewLines = lines, textScale = 1f) }, content)
}
