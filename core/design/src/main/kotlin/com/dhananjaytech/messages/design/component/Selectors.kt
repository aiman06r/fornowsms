package com.dhananjaytech.messages.design.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.motion.AppMotion
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.motion.catches
import com.dhananjaytech.messages.design.text.asTextSize
import com.dhananjaytech.messages.design.theme.AppColors
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.mixInto
import com.dhananjaytech.messages.design.theme.readableOn
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.launch

/** A marker that slides behind the selected child. Its two edges spring apart a little, so it stretches as it travels. */
internal class SlidingMarker {
    val places = mutableStateMapOf<Int, Rect>()
    val left = Animatable(0f)
    val right = Animatable(0f)
    var ready = false
    fun rect(): Rect? = places.values.firstOrNull()?.let { Rect(left.value, it.top, right.value, it.bottom) }
}

@Composable
internal fun rememberSlidingMarker(selected: Int): SlidingMarker {
    val marker = remember { SlidingMarker() }
    val motion = AppTheme.motion
    val index by rememberUpdatedState(selected)
    LaunchedEffect(marker, motion) {
        snapshotFlow { marker.places[index] }.collect { place ->
            if (place == null) return@collect
            if (!marker.ready || !motion.full) {
                marker.left.snapTo(place.left)
                marker.right.snapTo(place.right)
                marker.ready = true
                return@collect
            }
            val forward = place.left > marker.left.targetValue
            launch { marker.left.animateTo(place.left, motion.spring(if (forward) Springs.LensFollowTrail else Springs.Indicator)) }
            launch { marker.right.animateTo(place.right, motion.spring(if (forward) Springs.Indicator else Springs.LensFollowTrail)) }
        }
    }
    return marker
}

/** The current place of the marker, also before its first animation frame. */
internal fun SlidingMarker.now(selected: Int): Rect? = if (ready) rect() else places[selected]

/** Two to four choices side by side, such as Upcoming and Done. 40 dp high to see, 48 to touch. */
@Composable
fun SegmentedSwitch(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    icons: List<IconRef>? = null,
) {
    val colors = AppTheme.colors
    val haptics = AppTheme.haptics
    val marker = rememberSlidingMarker(selected)
    val outer = AppTheme.shapes.field
    Row(
        modifier
            .drawBehind { drawOutline(outer.createOutline(size, layoutDirection, this), colors.track) }
            .padding(3.dp)
            .drawBehind {
                val m = marker.now(selected) ?: return@drawBehind
                val inner = CornerRadius(10.dp.toPx())
                if (!colors.isDark) {
                    drawRoundRect(colors.shadow.copy(alpha = 0.10f), Offset(m.left, m.top + 1.dp.toPx()), m.size, inner)
                    drawRoundRect(colors.lineSoft, m.topLeft, m.size, inner, style = Stroke(1.5.dp.toPx()))
                }
                drawRoundRect(if (colors.isDark) colors.accentSoft else colors.card, m.topLeft, m.size, inner)
            }
            .selectableGroup(),
    ) {
        options.forEachIndexed { index, text ->
            val on = index == selected
            Row(
                Modifier
                    .weight(1f)
                    .onPlaced { marker.places[index] = it.boundsInParent() }
                    .reach(Modifier.tap(role = Role.RadioButton, haptic = false, ink = false) { if (!on) haptics.tick(); onSelect(index) })
                    .semantics { this.selected = on }
                    .heightIn(min = 34.dp)
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                Alignment.CenterVertically,
            ) {
                val ink = { if (!on) colors.inkSoft else if (colors.isDark) colors.onAccentSoft else colors.ink }
                icons?.getOrNull(index)?.let { AppIcon(it, ink, size = 18.dp) }
                AppText(text, ink, style = AppTheme.type.label, maxLines = 2, align = TextAlign.Center)
            }
        }
    }
}

// ---------- SIM: a cut corner always means SIM ----------

/** A rounded box with its top right corner cut off. */
internal fun simPath(size: Size, radius: Float, cut: Float): Path = Path().apply {
    val w = size.width
    val h = size.height
    val r = radius.coerceAtMost(h / 2)
    moveTo(r, 0f)
    lineTo(w - cut, 0f)
    lineTo(w, cut)
    lineTo(w, h - r)
    quadraticTo(w, h, w - r, h)
    lineTo(r, h)
    quadraticTo(0f, h, 0f, h - r)
    lineTo(0f, r)
    quadraticTo(0f, 0f, r, 0f)
    close()
}

/** A SIM card shape for big SIM cards and previews. */
val SimCardShape: androidx.compose.ui.graphics.Shape = object : androidx.compose.ui.graphics.Shape {
    override fun createOutline(size: Size, layoutDirection: androidx.compose.ui.unit.LayoutDirection, density: androidx.compose.ui.unit.Density) =
        androidx.compose.ui.graphics.Outline.Generic(simPath(size, with(density) { 22.dp.toPx() }, size.height * 0.24f))
}

/** A SIM colour as a surface that white text can sit on. */
fun simFill(color: Color): Color = color.mixInto(Color(0xFF0A0A22), 0.80f)

/** The SIM of a message: a small coloured card and the name. [short] shows only the card, with [SimStyle.short] on it. */
@Composable
fun SimTag(sim: SimStyle, modifier: Modifier = Modifier, short: Boolean = AppTheme.bigText) {
    val colors = AppTheme.colors
    if (short) {
        // Soft, so that the names and the amounts stay the strongest things in a list.
        val tones = { colors.tones(sim.color) }
        val letters = sim.letters
        Box(
            modifier.size(if (letters.length > 1) 20.dp else 15.dp, 16.dp).drawBehind { drawPath(simPath(size, 2.5.dp.toPx(), 5.dp.toPx()), tones().soft) }
                .clearAndSetSemantics { contentDescription = sim.name },
            Alignment.Center,
        ) {
            AppText(
                letters, { tones().ink }, maxLines = 1,
                style = AppTheme.type.section.copy(fontSize = (if (letters.length > 1) 11.dp else 12.dp).asTextSize()),
            )
        }
    } else {
        Row(modifier, Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            SimMark { sim.color }
            AppText(sim.name, { colors.inkSoft }, style = AppTheme.type.meta, maxLines = 1)
        }
    }
}

/** The small SIM card in its colour that stands before a SIM's name. */
@Composable
private fun SimMark(color: () -> Color) {
    Box(Modifier.size(8.dp, 10.dp).drawBehind { drawPath(simPath(size, 1.2.dp.toPx(), 3.dp.toPx()), color()) })
}

/**
 * The SIM switch in the page header: All, then each SIM. [selected] is 0 for all, 1 for the first SIM. In a narrow place
 * the names share the room, the longest gives way first, and where not even two letters fit stands the SIM's short name.
 * TalkBack always says the whole name. The text grows with the phone's text size up to [maxText] times.
 * Its smallest intrinsic width is the one at which each name can still be recognised.
 */
@Composable
fun SimSwitch(allLabel: String, sims: List<SimStyle>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, maxText: Float = 1.3f) {
    val colors = AppTheme.colors
    val haptics = AppTheme.haptics
    val motion = AppTheme.motion
    val marker = rememberSlidingMarker(selected)
    val coloured = animateFloatAsState(if (selected == 0) 0f else 1f, motion.fade(), label = "sim")
    val simColor = androidx.compose.animation.animateColorAsState(
        simFill(sims.getOrNull(selected - 1)?.color ?: sims.firstOrNull()?.color ?: Color.Gray), motion.fade(), label = "simColour",
    )
    Layout(
        content = {
            (listOf<SimStyle?>(null) + sims).forEachIndexed { index, sim ->
                val on = index == selected
                Box(
                    Modifier
                        .onPlaced { marker.places[index] = it.boundsInParent() }
                        .reach(Modifier.tap(role = Role.RadioButton, haptic = false, ink = false) { if (!on) haptics.tick(); onSelect(index) })
                        .semantics {
                            this.selected = on
                            if (sim != null) contentDescription = sim.name
                        }
                        .sizeIn(minWidth = NarrowestSim, minHeight = Finger, maxWidth = 96.dp.withText(1.3f))
                        .padding(horizontal = 9.dp),
                    Alignment.Center,
                ) {
                    val ink = when {
                        !on -> colors.inkSoft
                        sim != null -> readableOn(simFill(sim.color))
                        else -> colors.ink
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                        // On its own colour the mark is written in the ink of the name.
                        if (sim != null) SimMark { if (on) ink else if (colors.isDark) colors.tones(sim.color).ink else sim.color }
                        val style = AppTheme.type.label.capped(maxText)
                        if (sim == null) WholeWords(allLabel, style, { ink }) else SimName(sim, ink, style)
                    }
                }
            }
        },
        modifier = modifier
            .drawBehind {
                val top = 6.dp.toPx()
                val box = Size(size.width, size.height - 2 * top)
                val r = CornerRadius(12.dp.toPx())
                drawRoundRect(colors.cardFill, Offset(0f, top), box, r)
                val line = 1.dp.toPx()
                drawRoundRect(colors.cardEdge, Offset(line / 2, top + line / 2), Size(box.width - line, box.height - line), r, style = Stroke(line))
            }
            .padding(horizontal = 3.dp)
            .drawBehind {
                val m = marker.now(selected) ?: return@drawBehind
                val inset = 9.dp.toPx()
                translate(m.left, inset) {
                    drawPath(
                        simPath(Size(m.width, size.height - 2 * inset), 4.dp.toPx(), 9.dp.toPx()),
                        lerp(colors.trackStrong, simColor.value, coloured.value),
                    )
                }
            }
            .selectableGroup(),
        measurePolicy = ShareRoom,
    )
}

private val NarrowestSim = 44.dp

/** Room for a mark and about five letters. */
private val ReadableSim = 80.dp

/** The parts of the SIM switch side by side. When they do not all fit, each long name gets an equal share of what the short ones leave. */
private object ShareRoom : MeasurePolicy {
    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val needs = measurables.map { it.maxIntrinsicWidth(constraints.maxHeight) }
        val least = NarrowestSim.roundToPx()
        val widths = IntArray(needs.size)
        var left = constraints.maxWidth
        // "All" is a short word that everybody has to see whole.
        val order = needs.indices.sortedWith(compareBy({ it != 0 }, { needs[it] }))
        order.forEachIndexed { done, i ->
            val share = if (constraints.hasBoundedWidth) (if (i == 0) left - least * (needs.size - 1) else left / (needs.size - done)) else needs[i]
            widths[i] = needs[i].coerceAtMost(share).coerceAtLeast(least)
            left -= widths[i]
        }
        val parts = measurables.mapIndexed { i, part -> part.measure(constraints.copy(minWidth = widths[i], maxWidth = widths[i])) }
        return layout(constraints.constrainWidth(widths.sum()), constraints.constrainHeight(parts.maxOf { it.height })) {
            var x = 0
            parts.forEachIndexed { i, part -> part.placeRelative(x, 0); x += widths[i] }
        }
    }

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int) = measurables.sumOf { it.maxIntrinsicWidth(height) }
    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int {
        val readable = ReadableSim.roundToPx()
        return measurables.withIndex().sumOf { (i, part) -> part.maxIntrinsicWidth(height).let { if (i == 0) it else it.coerceAtMost(readable) } }
    }
}

/** A SIM's name, cut with "…" when it must be; the short name when only one letter would be left of it. */
@Composable
private fun SimName(sim: SimStyle, ink: Color, style: TextStyle) {
    Layout({
        AppText(sim.name, style = style, color = ink, maxLines = 1)
        AppText(sim.letters, Modifier.clearAndSetSemantics { }, style, ink, maxLines = 1)
    }) { (name, short), constraints ->
        val whole = name.maxIntrinsicWidth(constraints.maxHeight)
        val part = (if (whole <= constraints.maxWidth || constraints.maxWidth >= style.fontSize.toPx() * 2.1f) name else short).measure(constraints.copy(minWidth = 0))
        layout(part.width, part.height) { part.place(0, 0) }
    }
}

// ---------- category tabs ----------

/** [spoken] is what TalkBack says instead of the parts, for example "Bills, 3 unread". */
@Immutable
data class RailTab(val id: String, val label: String, val color: Color, val icon: IconRef? = null, val count: Int = 0, val spoken: String? = null)

/** Where each tab is, so that a moved message can fly into it (see [FlightDeck][com.dhananjaytech.messages.design.motion.FlightDeck]). */
@Stable
class RailState {
    internal val tabs = HashMap<String, LayoutCoordinates>()
    internal var rail: LayoutCoordinates? = null
    internal val landed = mutableStateMapOf<String, Int>()

    /** Where the pill stands now, with its colour. */
    internal var pill: Pair<Rect, Color>? = null

    /** The place that the pill comes from while it goes to a tab that is not the next one, and how much of the way is done. */
    internal var from by mutableStateOf<Pair<Rect, Color>?>(null)
        private set
    internal val way = Animatable(1f)

    /** The pager [jump]s to a tab that is not the next one. The pill goes there in one move, from where it is. */
    suspend fun leap(motion: AppMotion, jump: suspend () -> Unit) {
        val start = pill
        if (!motion.full || start == null) return jump()
        way.snapTo(0f)
        from = start
        try {
            jump()
            way.animateTo(1f, motion.tween(AppMotion.Slow))
        } finally {
            // Not when a new leap has taken over.
            if (from === start) from = null
        }
    }

    /** The middle of a tab in the root. For a tab that is scrolled away it is the nearer end of the rail. */
    fun centre(id: String): Offset? {
        val seen = rail?.takeIf { it.isAttached }?.boundsInRoot() ?: return null
        val tab = tabs[id]?.takeIf { it.isAttached }
        val x = tab?.localToRoot(Offset(tab.size.width / 2f, 0f))?.x ?: seen.right
        val edge = 24f.coerceAtMost(seen.width / 2)
        return Offset(x.coerceIn(seen.left + edge, seen.right - edge), seen.center.y)
    }

    /** Something has just landed on this tab: it gives a little. */
    fun land(id: String) {
        landed[id] = (landed[id] ?: 0) + 1
    }
}

@Composable
fun rememberRailState(): RailState = remember { RailState() }

/**
 * Lets a row that scrolls sideways fade out over [width] where more of it is hidden, so that nobody takes the last chip
 * for the end. Put it before `horizontalScroll`.
 */
fun Modifier.edgeFade(scroll: ScrollState, width: Dp = 16.dp): Modifier = edgeFade({ scroll.canScrollBackward }, { scroll.canScrollForward }, width)

/** The same for a `LazyRow`: `edgeFade({ list.canScrollBackward }, { list.canScrollForward })`. */
fun Modifier.edgeFade(before: () -> Boolean, after: () -> Boolean, width: Dp = 16.dp): Modifier = drawWithContent {
    val rtl = layoutDirection == LayoutDirection.Rtl
    val left = if (rtl) after() else before()
    val right = if (rtl) before() else after()
    if (!left && !right) return@drawWithContent drawContent()
    val wide = width.toPx().coerceAtMost(size.width / 2)
    drawIntoCanvas { canvas ->
        // Only the row itself fades; the page behind it stays as it is, with its glow.
        canvas.saveLayer(Rect(Offset.Zero, size), Paint())
        drawContent()
        if (left) drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), 0f, wide), size = Size(wide, size.height), blendMode = BlendMode.DstIn)
        if (right) drawRect(Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), size.width - wide, size.width), Offset(size.width - wide, 0f), Size(wide, size.height), blendMode = BlendMode.DstIn)
        canvas.restore()
    }
}

/**
 * The category tabs over a pager. [position] is the pager's page plus its offset, read while drawing: the pill
 * stretches between two tabs and changes colour on the way. [trailing] is a fixed 48 dp button at the end. With
 * [iconsOnly] just the open tab shows its name; TalkBack still says all of them. [onHold] is a long press on a tab, with
 * its haptic; TalkBack says [holdLabel] for it.
 */
@Composable
fun CategoryRail(
    tabs: List<RailTab>, position: () -> Float, onSelect: (Int) -> Unit, modifier: Modifier = Modifier,
    state: RailState = rememberRailState(), iconsOnly: Boolean = false,
    onHold: ((Int) -> Unit)? = null, holdLabel: String? = null, trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = AppTheme.colors
    val scroll = rememberScrollState()
    val places = remember { mutableStateMapOf<Int, Rect>() }
    val currentPosition by rememberUpdatedState(position)
    val last = tabs.lastIndex
    fun pill(): Pair<Rect, Color>? {
        val p = currentPosition().coerceIn(0f, last.coerceAtLeast(0).toFloat())
        val i = p.toInt().coerceAtMost((last - 1).coerceAtLeast(0))
        val a = places[i] ?: return null
        val b = places[(i + 1).coerceAtMost(last)] ?: a
        val f = p - i
        val stretch = (sin(PI * f) * 14).toFloat()
        val left = a.left + (b.left - a.left) * f - stretch / 2
        val width = a.width + (b.width - a.width) * f + stretch
        val here = Rect(left, a.top, left + width, a.bottom)
        val hue = lerp(tabs[i].color, tabs[(i + 1).coerceAtMost(last)].color, f)
        val (start, colour) = state.from ?: return here to hue
        return lerp(start, here, state.way.value) to lerp(colour, hue, state.way.value)
    }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    LaunchedEffect(tabs.size, rtl) {
        // Scrolling counts from the start of the line, places count from the left.
        snapshotFlow { pill()?.first?.center?.x?.let { x -> if (rtl) scroll.maxValue + scroll.viewportSize - x else x } to scroll.viewportSize }.collect { (centre, view) ->
            if (centre != null) scroll.scrollTo((centre - view / 2f).roundToInt())
        }
    }
    val nearest by remember(tabs.size) { derivedStateOf { currentPosition().roundToInt().coerceIn(0, last.coerceAtLeast(0)) } }
    Row(modifier.heightIn(min = Finger), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .weight(1f)
                .onPlaced { state.rail = it }
                .edgeFade(scroll)
                .horizontalScroll(scroll)
                .padding(horizontal = 12.dp)
                .drawBehind {
                    val (m, hue) = pill()?.also { state.pill = it } ?: return@drawBehind
                    val inset = 8.dp.toPx()
                    val r = CornerRadius(16.dp.toPx())
                    val box = Size(m.width, m.height - 2 * inset)
                    // In the dark the pill has the fill of the soft accent; less than that cannot be seen.
                    drawRoundRect(hue.mixInto(colors.card, if (colors.isDark) 0.55f else 0.45f), Offset(m.left, m.top + inset), box, r)
                    val line = 1.dp.toPx()
                    drawRoundRect(hue.mixInto(colors.card, if (colors.isDark) 0.32f else 0.15f), Offset(m.left + line, m.top + inset + line), Size(box.width - 2 * line, box.height - 2 * line), r)
                }
                .selectableGroup(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEachIndexed { index, tab -> RailTabItem(tab, index == nearest, iconsOnly, colors, state, { places[index] = it }, onHold?.let { { it(index) } }, holdLabel) { onSelect(index) } }
        }
        trailing?.invoke(this)
    }
}

@Composable
private fun RailTabItem(tab: RailTab, on: Boolean, iconsOnly: Boolean, colors: AppColors, state: RailState, onPlace: (Rect) -> Unit, onHold: (() -> Unit)?, holdLabel: String?, onClick: () -> Unit) {
    val named = on || !iconsOnly || tab.icon == null
    val spoken = tab.spoken ?: tab.label.takeIf { !named }
    val haptics = AppTheme.haptics
    val ink = { if (on) colors.tones(tab.color).ink else colors.inkSoft.mixInto(colors.ink, 0.70f) }
    Row(
        Modifier
            .onPlaced { state.tabs[tab.id] = it; onPlace(it.boundsInParent()) }
            .catches(state.landed[tab.id] ?: 0)
            .tap(role = Role.Tab, haptic = false, ink = false, onLongClick = onHold, longLabel = holdLabel) { if (!on) haptics.tick(); onClick() }
            .semantics {
                selected = on
                if (spoken != null) contentDescription = spoken
            }
            .sizeIn(minWidth = Finger, minHeight = Finger)
            .padding(horizontal = 10.dp),
        Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        Alignment.CenterVertically,
    ) {
        if (tab.icon != null) AppIcon(tab.icon, ink, size = 19.dp)
        if (named) AppText(tab.label, ink, style = if (on) AppTheme.type.tabSelected else AppTheme.type.tab, maxLines = 1)
        if (tab.count > 0) AppText(tab.count.toString(), ink, style = AppTheme.type.section, maxLines = 1)
    }
}
