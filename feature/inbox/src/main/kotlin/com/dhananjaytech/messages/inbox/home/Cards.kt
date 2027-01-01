package com.dhananjaytech.messages.inbox.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.component.CopyChip
import com.dhananjaytech.messages.design.component.RouteLine
import com.dhananjaytech.messages.design.component.SmallButton
import com.dhananjaytech.messages.design.component.StepLine
import com.dhananjaytech.messages.design.component.capped
import com.dhananjaytech.messages.design.component.cardSurface
import com.dhananjaytech.messages.design.component.rowDivider
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.FileAway
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.motion.StrikeText
import com.dhananjaytech.messages.design.motion.shared
import com.dhananjaytech.messages.design.motion.underStamp
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.inbox.R
import com.dhananjaytech.messages.inbox.row.Fact
import com.dhananjaytech.messages.inbox.row.PictureTile
import com.dhananjaytech.messages.inbox.text.dots
import com.dhananjaytech.messages.model.settings.HomeSectionKind
import com.dhananjaytech.messages.model.settings.SectionSize

/** What the user can do with a card above the list. */
@Stable
internal interface CardActions {
    fun open(card: CardUi)
    fun hold(kind: HomeSectionKind)
    fun finish(card: CardUi)
    fun folded(card: CardUi)
    fun copy(code: Fact.Code)
    val copiedCode: String?
    val moving: HomeSectionKind?
}

private val StripHeight = 56.dp

/** Between two cards, and between the parts of Home. */
private val Gap = 8.dp

/**
 * Bills, trips and parcels side by side. With [byTime] the soonest stands first, whatever its kind; otherwise the order
 * and the names of the user count. The strip keeps its own sideways drag; the pager under it does not move.
 */
@Composable
internal fun CardStrip(sections: List<CardsUi>, actions: CardActions, edge: Dp, onEdit: (() -> Unit)?, byTime: Boolean, modifier: Modifier = Modifier) {
    val motion = AppTheme.motion
    val glide = if (motion.full) motion.spring<androidx.compose.ui.unit.IntOffset>(Springs.Settle) else null
    val sorted = if (byTime && sections.none { it.title != null }) remember(sections) { sections.byTime() } else null
    val strip = rememberStart((sorted?.firstOrNull()?.second ?: sections.firstOrNull()?.cards?.firstOrNull())?.key)
    @Composable
    fun LazyItemScope.One(section: CardsUi, card: CardUi) = Leave(card, sideways = true, actions, Modifier.animateItem(null, glide, null), hurry = { strip.isScrollInProgress }) { struck ->
        StripCard(card, section, struck, actions, Modifier.padding(end = Gap))
    }
    LazyRow(
        modifier.fillMaxWidth(), strip, PaddingValues(horizontal = edge), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (sorted != null) items(sorted, { it.second.key }, { "card" }) { (section, card) -> One(section, card) }
        else sections.forEach { section ->
            if (section.title != null) item("title-" + section.kind, "title") { SectionTitle(section, Modifier.padding(end = 10.dp).widthIn(max = 120.dp).animateItem(null, glide, null)) }
            items(section.cards, { it.key }, { "card" }) { card -> One(section, card) }
        }
        if (onEdit != null) item("edit", "edit") { EditTile(onEdit) }
    }
}

/** Late bills first, then today, then later. What has no day, such as a balance, stands at the end. */
internal fun List<CardsUi>.byTime(): List<Pair<CardsUi, CardUi>> = flatMap { section -> section.cards.map { section to it } }.sortedBy { it.second.at ?: Long.MAX_VALUE }

/** A list holds on to its first item, so a card that comes back in front of it would be out of sight. At its start the strip stays at its start. */
@Composable
internal fun rememberStart(first: Any?): LazyListState {
    val state = rememberLazyListState()
    val before = remember { arrayOf(first) }
    SideEffect {
        if (before[0] != first && !state.canScrollBackward) state.requestScrollToItem(0)
        before[0] = first
    }
    return state
}

/** The user's own name for a section. Sections have no heading unless the user writes one. */
@Composable
private fun SectionTitle(section: CardsUi, modifier: Modifier = Modifier) {
    val colors = AppTheme.colors
    AppText(section.title.orEmpty(), { section.color?.let { colors.tones(it).ink } ?: colors.inkSoft }, modifier.plate().semantics { heading() }, AppTheme.type.section, maxLines = 2)
}

/** A dashed gear at the end of the strip: Edit Home. */
@Composable
private fun EditTile(onEdit: () -> Unit) {
    val colors = AppTheme.colors
    val label = stringResource(R.string.inbox_edit_home)
    Box(
        Modifier.size(StripHeight).plate(RoundedCornerShape(17.dp)).clip(AppTheme.shapes.tile(StripHeight)).tap(press = 0.96f, onClick = onEdit).semantics { contentDescription = label }.drawBehind {
            val line = 1.5.dp.toPx()
            drawRoundRect(
                colors.inkSoft.copy(alpha = 0.45f), Offset(line, line), Size(size.width - 2 * line, size.height - 2 * line), CornerRadius(17.dp.toPx()),
                Stroke(line, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))),
            )
        },
        Alignment.Center,
    ) { AppIcon(LineIcons.Gear, size = 20.dp, tint = colors.inkSoft) }
}

/** Stamp, strike, then fold: the end of a finished card. Undo runs it back. */
@Composable
private fun Leave(card: CardUi, sideways: Boolean, actions: CardActions, modifier: Modifier = Modifier, hurry: () -> Boolean = { false }, content: @Composable (struck: () -> Float) -> Unit) {
    val latest by rememberUpdatedState(card)
    FileAway(
        card.leaving, { actions.folded(latest) }, modifier, stringResource(if (card.pays) DesignR.string.common_paid else R.string.inbox_stamp_done), sideways = sideways, hurry = hurry, content = content,
    )
}

@Composable
private fun cardFrame(card: CardUi, section: CardsUi, actions: CardActions, modifier: Modifier): Modifier {
    val colors = AppTheme.colors
    val shape = AppTheme.shapes.card
    val moving = actions.moving == card.kind
    val options = stringResource(R.string.inbox_card_options)
    val edge = if (moving) colors.accent else section.color?.let { colors.tones(it).line } ?: Color.Unspecified
    return modifier
        .then(if (card.message == null) Modifier else Modifier.shared("message-" + card.message.value, sameContent = false))
        .cardSurface(shape, edge = edge)
        .clip(shape)
        .tap(press = 0.985f, enabled = !card.leaving, onLongClick = { actions.hold(card.kind) }, longLabel = options) { actions.open(card) }
        .semantics(mergeDescendants = true) { customActions = listOf(CustomAccessibilityAction(options) { actions.hold(card.kind); true }) }
}

@Composable
private fun StripCard(card: CardUi, section: CardsUi, struck: () -> Float, actions: CardActions, modifier: Modifier) {
    // Large text gets more lines, and the button its own line under them.
    val big = AppTheme.bigText
    val end = @Composable { if (section.size != SectionSize.SMALL) CardEnd(card, struck, actions) }
    val frame = cardFrame(card, section, actions, modifier).heightIn(min = StripHeight)
    val words = @Composable { AppText(card.words(card.sub), style = AppTheme.type.meta, color = AppTheme.colors.inkSoft, maxLines = if (big) Int.MAX_VALUE else 1) }
    if (big) Row(frame.widthIn(max = 330.dp).padding(12.dp, 10.dp, 14.dp, 10.dp), Arrangement.spacedBy(11.dp), Alignment.CenterVertically) {
        PictureTile(card.picture, 32.dp)
        Column(Modifier.weight(1f, fill = false).padding(end = 3.dp)) {
            StrikeText(card.title, struck, style = AppTheme.type.cardTitle, maxLines = 2)
            words()
            Box(Modifier.padding(top = 4.dp, bottom = if (card.code != null) 3.dp else 0.dp)) { end() }
        }
    } else StripLine({ PictureTile(card.picture, 32.dp) }, { StrikeText(card.title, struck, style = AppTheme.type.cardTitle, maxLines = 1) }, words, end, frame.padding(12.dp, 6.dp, 14.dp, 6.dp))
}

/**
 * Picture, title over words, and the end of a card. The words say how much and how late, so they are never cut: for them the
 * card grows, since the strip has all the room to the side. The title gets what a card of the normal width leaves, and ends
 * with "…" when that is too little. Every card keeps the same height, so nothing jumps while the strip moves.
 */
@Composable
private fun StripLine(picture: @Composable () -> Unit, title: @Composable () -> Unit, words: @Composable () -> Unit, end: @Composable () -> Unit, modifier: Modifier) =
    Layout(listOf(picture, title, words, end), modifier) { (pictures, titles, lines, ends), room ->
        val free = Constraints()
        val gap = 11.dp.roundToPx()
        val left = pictures.map { it.measure(free) }
        val right = ends.map { it.measure(free) }
        val below = lines.map { it.measure(free) }
        val start = left.maxOf { it.width } + gap
        val after = if (right.isEmpty()) 3.dp.roundToPx() else 3.dp.roundToPx() + gap + right.maxOf { it.width }
        val wide = maxOf(below.maxOfOrNull { it.width } ?: 0, StripRoom.roundToPx() - start - after)
        val above = titles.map { it.measure(Constraints(maxWidth = wide)) }
        val text = maxOf(above.maxOf { it.width }, below.maxOfOrNull { it.width } ?: 0)
        val tall = above.sumOf { it.height } + below.sumOf { it.height }
        val height = maxOf(room.minHeight, tall, maxOf(left.maxOf { it.height }, right.maxOfOrNull { it.height } ?: 0))
        layout(start + text + after, height) {
            left.forEach { it.placeRelative(0, (height - it.height) / 2) }
            var y = (height - tall) / 2
            (above + below).forEach { it.placeRelative(start, y); y += it.height }
            right.forEach { it.placeRelative(start + text + after - it.width, (height - it.height) / 2) }
        }
    }

/** What a card of the strip has for its parts, unless its words need more. */
private val StripRoom = 274.dp

/** The words under a title. "2 days late" is red, the amount beside it is not. */
@Composable
private fun CardUi.words(text: String): AnnotatedString {
    val red = AppTheme.colors.error
    return remember(text, late, red) {
        buildAnnotatedString {
            append(text)
            val at = late?.let(text::indexOf) ?: -1
            if (at >= 0) addStyle(SpanStyle(red, fontWeight = FontWeight(600)), at, at + late!!.length)
        }
    }
}

@Composable
private fun CodeChip(code: Fact.Code, actions: CardActions, large: Boolean = false) {
    val copied = actions.copiedCode == code.code
    CopyChip(if (code.hidden && !copied) dots(code.shown) else code.shown, code.color, { actions.copy(code) }, copied = copied, large = large, label = code.label.takeIf { large })
}

/** The one useful thing at the end of a card: Mark as paid, the seat or the delivery code. */
@Composable
private fun CardEnd(card: CardUi, struck: () -> Float, actions: CardActions) {
    when {
        card.code != null -> CodeChip(card.code, actions)
        card.finish != null -> SmallButton(card.finish, { actions.finish(card) }, Modifier.underStamp(struck), soft = card.asks)
        card.seat != null -> AppText(card.seat, Modifier.widthIn(max = 120.dp), AppTheme.type.amount, maxLines = 1)
    }
}

/** The cards of one section under each other: compact rows, a card each, or large cards. With two [columns] small and medium cards stand side by side. */
@Composable
internal fun CardStack(section: CardsUi, columns: Int, actions: CardActions, modifier: Modifier = Modifier) = Column(modifier) {
    if (section.title != null) SectionTitle(section, Modifier.padding(start = 6.dp, bottom = 8.dp))
    val two = columns > 1 && section.size != SectionSize.LARGE && !AppTheme.bigText
    when {
        two -> section.cards.chunked(2).forEach { pair ->
            key(pair.first().key) {
                // A card without a neighbour takes the whole width.
                if (pair.size == 1) Leave(pair[0], sideways = false, actions) { struck -> RowCard(pair[0], section, struck, actions) }
                else Row(Modifier.padding(bottom = 8.dp), Arrangement.spacedBy(8.dp)) {
                    pair.forEach { card -> key(card.key) { Leave(card, sideways = false, actions, Modifier.weight(1f)) { struck -> TileCard(card, section, struck, actions) } } }
                }
            }
        }
        section.size == SectionSize.SMALL -> AppCard(Modifier.padding(bottom = 8.dp), edge = if (actions.moving == section.kind) AppTheme.colors.accent else Color.Unspecified) {
            section.cards.forEachIndexed { index, card ->
                key(card.key) { Leave(card, sideways = false, actions) { struck -> StackRow(card, struck, actions, divider = index > 0, tile = 28.dp) } }
            }
        }
        else -> section.cards.forEach { card ->
            key(card.key) {
                Leave(card, sideways = false, actions) { struck ->
                    if (section.size == SectionSize.LARGE) LargeCard(card, section, struck, actions, Modifier.padding(bottom = 8.dp))
                    else RowCard(card, section, struck, actions)
                }
            }
        }
    }
}

@Composable
private fun RowCard(card: CardUi, section: CardsUi, struck: () -> Float, actions: CardActions) =
    Box(cardFrame(card, section, actions, Modifier.padding(bottom = 8.dp).fillMaxWidth())) { StackRow(card, struck, actions, divider = false, tile = 40.dp, taps = false) }

/** Half a row wide: picture and words, then the one useful thing. */
@Composable
private fun TileCard(card: CardUi, section: CardsUi, struck: () -> Float, actions: CardActions) {
    Column(cardFrame(card, section, actions, Modifier.fillMaxWidth()).heightIn(min = 76.dp).padding(horizontal = 12.dp, vertical = 9.dp), Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            PictureTile(card.picture, 32.dp)
            Column(Modifier.weight(1f)) {
                StrikeText(card.title, struck, style = AppTheme.type.cardTitle, maxLines = 1)
                AppText(card.words(card.sub), style = AppTheme.type.meta, color = AppTheme.colors.inkSoft)
            }
        }
        if (section.size != SectionSize.SMALL) CardEnd(card, struck, actions)
    }
}

@Composable
private fun StackRow(card: CardUi, struck: () -> Float, actions: CardActions, divider: Boolean, tile: Dp, taps: Boolean = true) {
    val options = stringResource(R.string.inbox_card_options)
    Row(
        Modifier.fillMaxWidth().rowDivider(divider, 14.dp + tile + 12.dp)
            .then(if (taps) Modifier.tap(onLongClick = { actions.hold(card.kind) }, longLabel = options, enabled = !card.leaving) { actions.open(card) } else Modifier)
            .heightIn(min = if (tile > 30.dp) 64.dp else 48.dp).padding(horizontal = 14.dp, vertical = 6.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        PictureTile(card.picture, tile)
        if (tile > 30.dp || AppTheme.bigText) {
            Column(Modifier.weight(1f)) {
                StrikeText(card.title, struck, maxLines = 1)
                AppText(card.words(card.sub), style = AppTheme.type.meta, color = AppTheme.colors.inkSoft)
            }
            if (tile > 30.dp) CardEnd(card, struck, actions)
        } else {
            StrikeText(card.title, struck, Modifier.weight(1f), maxLines = 1)
            AppText(card.words(card.sub), style = AppTheme.type.meta, color = AppTheme.colors.inkSoft, maxLines = 1)
        }
    }
}

@Composable
private fun LargeCard(card: CardUi, section: CardsUi, struck: () -> Float, actions: CardActions, modifier: Modifier) {
    val colors = AppTheme.colors
    val type = AppTheme.type
    Column(cardFrame(card, section, actions, modifier.fillMaxWidth()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            PictureTile(card.picture, 40.dp)
            Column(Modifier.weight(1f)) {
                StrikeText(card.title, struck)
                AppText(card.words(card.more?.ifEmpty { null } ?: card.sub), style = type.value, color = colors.inkSoft)
            }
            if (card.leg != null && card.seat != null) AppText(card.seat, Modifier.widthIn(max = 120.dp), type.amount, maxLines = 2)
        }
        when {
            card.leg != null -> LegView(card.leg, card.key, section.color ?: card.picture.color)
            card.step != null -> {
                val names = listOf(DesignR.string.common_parcel_ordered, DesignR.string.common_parcel_shipped, DesignR.string.common_parcel_out, DesignR.string.common_parcel_delivered).map { stringResource(it).replaceFirstChar(Char::uppercase) }
                AppText(card.sub, style = type.figureSmall.capped(1.4f))
                StepLine(names, card.step, rider = card.picture.icon)
            }
            else -> AppText(card.figure ?: card.sub, style = if (card.figure != null) type.figure.capped(1.4f) else type.figureSmall.capped(1.4f), maxLines = if (card.figure != null) 1 else 3)
        }
        if (card.code != null) CodeChip(card.code, actions, large = true)
        if (card.finish != null) AppButton(
            card.finish, { actions.finish(card) }, Modifier.fillMaxWidth().underStamp(struck), ButtonKind.Soft, enabled = !card.leaving,
        )
    }
}

/** 7:15 AM and 10:25 AM, with the train on its way between them. */
@Composable
private fun LegView(leg: Leg, trip: String, color: Color) {
    val colors = AppTheme.colors
    val type = AppTheme.type
    val figure = type.figureSmall.capped(1.5f)
    if (AppTheme.bigText) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            AppText(leg.leaves + "  " + leg.from, style = figure)
            AppText(if (leg.arrives != null) leg.arrives + "  " + leg.to else leg.to, style = figure)
        }
        return
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1.3f, fill = false)) {
            AppText(leg.leaves, style = figure, maxLines = 1)
            AppText(leg.from, style = type.meta, color = colors.inkSoft, maxLines = 1)
        }
        RouteLine(leg.vehicle, color, Modifier.weight(1f), trip = trip)
        Column(Modifier.weight(1.3f, fill = false), horizontalAlignment = Alignment.End) {
            AppText(leg.arrives ?: leg.to, style = figure, maxLines = 1)
            if (leg.arrives != null) AppText(leg.to, style = type.meta, color = colors.inkSoft, maxLines = 1)
        }
    }
}
