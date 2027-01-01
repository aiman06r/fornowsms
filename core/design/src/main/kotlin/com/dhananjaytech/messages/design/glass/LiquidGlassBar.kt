package com.dhananjaytech.messages.design.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.capped
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.Curves
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.text.rememberTextDensity
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.MotionPart
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@Immutable
data class BarItem(val id: String, val icon: ImageVector, val label: String, val badge: Int = 0, /** For TalkBack, such as "12 unread". */ val badgeLabel: String? = null)

@Immutable
data class BarAction(val icon: ImageVector, val label: String, val danger: Boolean = false, val enabled: Boolean = true, val onClick: () -> Unit)

internal val Inset = 5.dp
private const val PressLift = 0.25f

/** The bar over its full width, without the round button. Prefer [BottomDock], which places both. */
@Composable
fun LiquidGlassBar(
    items: List<BarItem>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    backdrop: GlassBackdrop? = null,
    onReselect: () -> Unit = {},
) = BottomDock(items, selected, onSelect, null, modifier, backdrop, dock = null, onReselect = onReselect)

/** The same glass with plain actions, for detail screens. While messages are picked, use [DockContent] instead. */
@Composable
fun GlassActionBar(actions: List<BarAction>, modifier: Modifier = Modifier, backdrop: GlassBackdrop? = null) {
    val height = barHeight()
    val bottom = barBottom()
    TellBackdrop(backdrop, Headroom + height + bottom)
    BoxWithConstraints(modifier.fillMaxWidth().height(Headroom + height + bottom)) {
        val room = DockRoom(maxWidth, null)
        Rail(backdrop, Modifier.padding(start = room.start, top = Headroom).width(room.full).height(height)) { Actions(actions, room.full) }
    }
}

/** The lens over the tabs: where it is, whether a finger holds it and how to draw it. */
@Stable
internal class BarLens(val motion: LensMotion, val held: State<Float>, val shader: LensShader?, val glass: Boolean) {
    var finger by mutableStateOf<Float?>(null)
    var pressed by mutableStateOf(false)

    /** The tab that was tapped last, and how far its icon is in its own small movement, 0 to 1. */
    var tapped by mutableIntStateOf(-1)
    val play = Animatable(1f)
    fun lift() = motion.lift(held.value)
}

@Composable
internal fun rememberBarLens(): BarLens {
    val glass = AppTheme.spec.glass > 0.05f
    val motion = AppTheme.motion.of(MotionPart.Tabs)
    val held = remember { Animatable(0f) }
    val lens = remember(glass) { BarLens(LensMotion(), held.asState(), if (glass) LensShader.createOrNull() else null, glass) }
    LaunchedEffect(lens, motion) {
        snapshotFlow { if (!motion.full) 0f else if (lens.finger != null) 1f else if (lens.pressed) PressLift else 0f }
            .collectLatest { held.animateTo(it, motion.spring(Springs.LensLift)) }
    }
    return lens
}

/** The icons, the lens over them and the finger that slides it. The words and the counts stand over the glass, see [TabWords]. */
@Composable
internal fun Tabs(
    items: List<BarItem>, selected: Int, onSelect: (Int) -> Unit, onReselect: () -> Unit,
    lens: BarLens, slots: Slots, labels: BarLabels, enabled: Boolean, modifier: Modifier,
) {
    val colors = AppTheme.colors
    val motion = AppTheme.motion.of(MotionPart.Tabs)
    val haptics = AppTheme.haptics
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val count = slots.count
    val latestSelected by rememberUpdatedState(selected)
    val latestSelect by rememberUpdatedState(onSelect)
    val latestSlots by rememberUpdatedState(slots)
    val scope = rememberCoroutineScope()
    fun act(index: Int) {
        if (!motion.lively) return
        lens.tapped = index
        scope.launch {
            lens.play.snapTo(0f)
            lens.play.animateTo(1f, motion.tween(IconTime, easing = LinearEasing))
        }
    }
    fun physical(index: Int) = index.coerceIn(0, count - 1).let { if (rtl) count - 1 - it else it }
    fun indexAt(x: Float) = physical(latestSlots.place(x).toInt())
    lens.motion.place(count, rtl, physical(selected) + 0.5f)

    LaunchedEffect(lens, motion, count, rtl) {
        snapshotFlow { lens.finger to latestSelected }.collect { (x, index) ->
            val target = x?.let { latestSlots.place(it).coerceIn(0.5f, count - 0.5f) } ?: (physical(index) + 0.5f)
            lens.motion.go(this, target, following = x != null, motion = motion)
        }
    }

    val slide = if (!enabled) Modifier else Modifier.pointerInput(lens, count, rtl) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            lens.pressed = true
            var over = indexAt(down.position.x)
            var sliding = false
            try {
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) {
                        if (sliding) {
                            change.consume()
                            val index = indexAt(change.position.x)
                            if (index != latestSelected) latestSelect(index)
                        }
                        break
                    }
                    if (!sliding && abs(change.position.x - down.position.x) > viewConfiguration.touchSlop) sliding = true
                    if (sliding) {
                        change.consume()
                        lens.finger = change.position.x
                        val index = indexAt(change.position.x)
                        if (index != over) {
                            over = index
                            haptics.tick()
                        }
                    }
                }
            } finally {
                lens.pressed = false
                lens.finger = null
            }
        }
    }
    Box(
        modifier.selectableGroup().then(slide)
            .drawBehind { drawLens(lens.motion, slots, lens.held.value, Inset.toPx(), colors, lens.shader != null, lens.glass) },
    ) {
        val path = remember { Path() }
        // The tabs in ink, except where the lens is.
        TabRow(
            items, labels, RowPart.Icons, lens = lens,
            modifier =
            Modifier.drawWithContent {
                clipPath(litPath(path, lens.motion, slots, lens.held.value, Inset.toPx()), ClipOp.Difference) { this@drawWithContent.drawContent() }
            },
        ) { item, index ->
            Modifier
                .selectable(
                    selected = index == selected,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = enabled,
                    role = Role.Tab,
                    onClick = {
                        if (index == latestSelected) {
                            haptics.tap()
                            onReselect()
                        } else {
                            haptics.tick()
                            act(index)
                            onSelect(index)
                        }
                    },
                )
                .semantics { contentDescription = listOfNotNull(item.label, item.badgeLabel).joinToString(", ") }
        }
        // The same icons in the accent, only where the lens is, and larger under it.
        TabRow(
            items, labels, RowPart.LitIcons, lens = lens,
            modifier =
            Modifier.clearAndSetSemantics { }.drawWithContent {
                val lift = lens.lift()
                litPath(path, lens.motion, slots, lens.held.value, Inset.toPx())
                val middle = path.getBounds().center.x
                val zoom = if (lens.shader != null || !lens.glass) 1f else 1f + Zoom * lift
                clipPath(path) {
                    withTransform({ scale(zoom, zoom, Offset(middle, size.height / 2)) }) { this@drawWithContent.drawContent() }
                }
            },
        ) { _, _ -> Modifier }
    }
}

/**
 * The words and the counts of the tabs, over the glass: the lens never bends or splits a letter. The word of the tab under the lens or
 * the finger turns to the accent as a whole.
 */
@Composable
internal fun TabWords(items: List<BarItem>, selected: Int, lens: BarLens, slots: Slots, labels: BarLabels, modifier: Modifier) {
    if (!labels.shown && items.none { it.badge > 0 }) return
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val latestSelected by rememberUpdatedState(selected)
    val over by remember(lens, slots, rtl) {
        derivedStateOf {
            val at = lens.finger?.let { slots.place(it).toInt().coerceIn(0, slots.count - 1) }
            if (at == null) latestSelected else if (rtl) slots.count - 1 - at else at
        }
    }
    Box(modifier.clearAndSetSemantics { }) { TabRow(items, labels, RowPart.Words, Modifier, over) { _, _ -> Modifier } }
}

private const val IconTime = 420

/** What the icon of a tab does once when it is tapped: the bell swings, the gear turns by one tooth, the wallet hops and any other one is squeezed. */
private fun GraphicsLayerScope.iconAct(icon: ImageVector, progress: Float) {
    if (progress >= 1f) return
    val ms = progress * IconTime
    // Down in 70 ms, then back like the spring Flick.
    val push = if (ms < 70f) Curves.Beat.transform(ms / 70f) else ((ms - 70f) / 1000f).let { s -> exp(-12.6f * s) * (cos(9.4f * s) + 1.33f * sin(9.4f * s)) }
    when (icon) {
        LineIcons.Bell -> {
            val t = (ms / 320f).coerceAtMost(1f)
            transformOrigin = TransformOrigin(0.5f, 0.15f)
            rotationZ = 14f * exp(-4f * t) * sin(3f * PI.toFloat() * t) * 1.6f
        }
        LineIcons.Gear -> rotationZ = 60f * Curves.House.transform((ms / 260f).coerceAtMost(1f))
        LineIcons.Wallet -> translationY = -3.dp.toPx() * push
        else -> {
            scaleX = 1f - 0.12f * push
            scaleY = scaleX
        }
    }
}

/** All three rows have the same layout; each draws only its own part. */
private enum class RowPart { Icons, LitIcons, Words }

private val Unseen = Modifier.drawWithContent { }

@Composable
private fun TabRow(items: List<BarItem>, labels: BarLabels, part: RowPart, modifier: Modifier, over: Int = -1, lens: BarLens? = null, each: @Composable (BarItem, Int) -> Modifier) {
    val colors = AppTheme.colors
    val motion = AppTheme.motion.of(MotionPart.Tabs)
    val density = rememberTextDensity()
    val lit = part == RowPart.LitIcons
    val words = part == RowPart.Words
    val quiet = AppTheme.type.nav
    val strong = AppTheme.type.navSelected
    val style = remember(quiet, labels, density) { if (labels.shown) quiet.sized(labels.size, labels.tight, density) else quiet }
    val strongStyle = remember(strong, labels, density) { if (labels.shown) strong.sized(labels.size, labels.tight, density) else strong }
    Row(Modifier.fillMaxSize().then(modifier).padding(horizontal = Inset)) {
        items.forEachIndexed { index, item ->
            Column(
                Modifier.weight(labels.widths[index]).fillMaxHeight().then(each(item, index)),
                Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                Alignment.CenterHorizontally,
            ) {
                val size = if (labels.shown) 22.dp else 27.dp
                Box {
                    if (words) Spacer(Modifier.size(size)) else AppIcon(if (lit) LineIcons.strong(item.icon) else item.icon, { if (lit) colors.onAccentSoft else colors.ink }, if (lens == null) Modifier else Modifier.graphicsLayer { if (lens.tapped == index) iconAct(item.icon, lens.play.value) }, size)
                    if (words && item.badge > 0) BarBadge(item.badge, Modifier.align(Alignment.TopStart))
                }
                if (labels.shown) {
                    val on = words && index == over
                    val tint = if (words) animateFloatAsState(if (on) 1f else 0f, motion.fade(90), label = "word") else null
                    AppText(
                        item.label, { if (tint == null) colors.ink else lerp(colors.ink, colors.onAccentSoft, tint.value) },
                        if (words) Modifier else Unseen, if (on) strongStyle else style, 1,
                    )
                }
            }
        }
    }
}

/** Rounder corners would cut the first and last letter of a label that fills its place. */
private val ActionShape = RoundedCornerShape(16.dp)

/** Not [live]: only the picture of actions that are over, without touches and without words for TalkBack. */
@Composable
internal fun Actions(actions: List<BarAction>, width: Dp, modifier: Modifier = Modifier, live: Boolean = true) {
    val colors = AppTheme.colors
    val density = rememberTextDensity()
    val names = remember(actions) { actions.map { it.label } }
    val labels = rememberBarLabels(names, (width - Inset * 2).value, true)
    val base = AppTheme.type.nav
    val style = remember(base, labels, density) { if (labels.shown) base.sized(labels.size, labels.tight, density) else base }
    Row(modifier.then(if (live) Modifier else Modifier.clearAndSetSemantics { }).fillMaxSize().padding(horizontal = Inset)) {
        actions.forEachIndexed { index, action ->
            val ink = { if (action.danger) colors.error else colors.ink }
            Column(
                Modifier.weight(labels.widths[index]).fillMaxHeight().padding(vertical = Inset).clip(ActionShape)
                    .then(if (live) Modifier.tap(enabled = action.enabled, press = 0.94f, onClick = action.onClick) else Modifier)
                    .then(if (labels.shown) Modifier else Modifier.semantics { contentDescription = action.label })
                    .graphicsLayer { alpha = if (action.enabled) 1f else 0.4f },
                Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                Alignment.CenterHorizontally,
            ) {
                AppIcon(action.icon, ink, size = if (labels.shown) 22.dp else 26.dp)
                if (labels.shown) AppText(action.label, ink, style = style, maxLines = 1)
            }
        }
    }
}

/** The glass itself. */
@Composable
internal fun Rail(backdrop: GlassBackdrop?, modifier: Modifier, content: @Composable BoxScope.() -> Unit) {
    val colors = AppTheme.colors
    val strength = AppTheme.spec.glass.coerceIn(0f, 1f)
    Box(
        modifier
            .dropShadow(CircleShape) {
                radius = 28.dp.toPx()
                offset = Offset(0f, 10.dp.toPx())
                color = colors.byNight(colors.shadow.copy(alpha = 0.16f), Color.Black.copy(alpha = 0.55f))
            }
            .frosted(
                backdrop, CircleShape,
                // Clearer glass at full strength, never so clear that a label drops below 4.5 to 1.
                tint = {
                    // By day it is the colour of a card. It darkens together with the page behind it.
                    colors.byNight(colors.card, if (colors.isBlack) Color(0xFF14151C) else Color(0xFF1B1D28))
                        .copy(alpha = 0.62f + 0.04f * colors.night + 0.30f * (1f - strength))
                },
                solid = { colors.card },
            )
            .drawBehind {
                val line = 1.dp.toPx()
                val r = CornerRadius(size.height / 2)
                val box = Size(size.width - line, size.height - line)
                val at = Offset(line / 2, line / 2)
                if (colors.isDark) {
                    drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.26f), Color.White.copy(alpha = 0.06f))), at, box, r, style = Stroke(line))
                } else {
                    drawRoundRect(colors.shadow.copy(alpha = 0.07f), Offset(-line / 4, -line / 4), Size(size.width + line / 2, size.height + line / 2), r, style = Stroke(line / 2))
                    drawRoundRect(Brush.verticalGradient(listOf(Color.White, Color.White.copy(alpha = 0.5f))), at, box, r, style = Stroke(line))
                }
            },
        content = content,
    )
}

@Composable
private fun BarBadge(count: Int, modifier: Modifier) {
    val colors = AppTheme.colors
    Box(
        modifier
            .absoluteOffset { IntOffset(17.dp.roundToPx(), (-7).dp.roundToPx()) }
            .widthIn(min = 17.dp)
            .drawBehind { drawRoundRect(colors.accent, cornerRadius = CornerRadius(size.height / 2)) }
            .padding(horizontal = 5.dp, vertical = 0.5.dp)
            .clearAndSetSemantics { },
        Alignment.Center,
    ) { AppText(if (count > 99) "99+" else count.toString(), { colors.onAccent }, style = AppTheme.type.navSelected.capped(1f), maxLines = 1) }
}
