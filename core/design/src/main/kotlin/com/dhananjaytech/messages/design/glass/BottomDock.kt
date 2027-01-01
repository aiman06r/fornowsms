package com.dhananjaytech.messages.design.glass

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.component.pressScale
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.motion.AppMotion
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.motion.SwapIcon
import com.dhananjaytech.messages.design.theme.AppTheme
import kotlin.math.roundToInt

private val MinBottom = 18.dp
private val MaxWidth = 560.dp

/** Room above the bar for the lifted lens, and around it for the shadow. */
internal val Headroom = 12.dp

/** The round button at the end of the bar. */
@Immutable
data class DockButton(val icon: ImageVector, val label: String, val onClick: () -> Unit)

/** What the open page asks of the dock. The app keeps one and gives it to the pages as [LocalDock]. */
@Stable
class DockState {
    internal val claims = mutableStateListOf<DockClaim>()
    internal val claim get() = claims.lastOrNull()

    /** The page has scrolled down into its list. */
    val tucked: Boolean get() = claim?.tucked?.invoke() ?: false

    /** Messages are being picked, so the dock shows actions. */
    val selecting: Boolean get() = claim?.actions != null
}

@Stable
internal class DockClaim {
    var button by mutableStateOf<DockButton?>(null)
    var tucked by mutableStateOf<(() -> Boolean)?>(null)
    var actions by mutableStateOf<List<BarAction>?>(null)
    var onReselect by mutableStateOf<(() -> Unit)?>(null)
}

val LocalDock = staticCompositionLocalOf<DockState?> { null }

/**
 * Tells the dock what the page needs, for as long as the page is on screen. [button] replaces the app's own button.
 * While [tucked] is true the button makes room; use `composeExpandsOn(list)`. With [actions] the whole dock becomes the
 * action bar. [onReselect] is a tap on the tab that is open: scroll to the top.
 */
@Composable
fun DockContent(button: DockButton? = null, tucked: () -> Boolean = { false }, actions: List<BarAction>? = null, onReselect: () -> Unit = {}) {
    val dock = LocalDock.current ?: return
    val claim = remember(dock) { DockClaim() }
    SideEffect {
        claim.button = button
        claim.tucked = tucked
        claim.actions = actions
        claim.onReselect = onReselect
    }
    DisposableEffect(dock, claim) {
        dock.claims.add(claim)
        onDispose { dock.claims.remove(claim) }
    }
}

/** From the bottom of the screen to the top of the dock: the bottom padding of every list under it. */
@Composable
fun glassBarTop(): Dp = barBottom() + barHeight()

@Composable
internal fun barHeight(): Dp = AppTheme.spec.barHeight.coerceIn(54.dp, 76.dp) + 10.dp * (LocalDensity.current.fontScale.coerceIn(1f, 1.3f) - 1f) / 0.3f

@Composable
internal fun barBottom(): Dp {
    val inset = with(LocalDensity.current) { WindowInsets.navigationBars.getBottom(this).toDp() }
    return maxOf(inset, MinBottom)
}

/** Where the bar and its button stand. The two together are centred and never wider than 560 dp. */
@Immutable
internal class DockRoom(width: Dp, button: Dp?) {
    private val small = width <= 380.dp
    private val side = if (small) 8.dp else 12.dp
    val full = (width - side * 2).coerceAtMost(MaxWidth)
    val start = (width - full) / 2
    val bar = if (button == null) full else full - button - if (small) 6.dp else 8.dp
}

/**
 * The bottom of the app: the liquid glass tab bar and, beside it at the same height, one round button. It never stands
 * above a row. The bar keeps its place and width on every tab, so no tab moves under a finger.
 *
 * The selection is a lens of glass: its two edges spring apart, so it stretches as it travels, it magnifies the tabs
 * under it, and a finger can press and slide it along the bar.
 *
 * Place it at the bottom of the screen, over the pages that carry `Modifier.glassBackdrop(backdrop)`. Pages speak to it
 * with [DockContent], or, where there is only one page, through [tucked]. Without [button] the bar takes the full
 * width. [buttonAtStart] puts it on the other side of the bar, for the left hand. [hidden] slides everything out of the
 * screen. [gone] moves it there by hand, 0 in its place and 1 out of the screen, so it can go with a change of the page.
 *
 * With [steady] the bar has one width on every page: when a page has no button, the button shrinks away and the bar
 * slides to the middle with a soft spring (at once with calm or reduced motion), and back when a button returns. So a
 * tab never changes its size.
 */
@Composable
fun BottomDock(
    items: List<BarItem>,
    selected: Int,
    onSelect: (Int) -> Unit,
    button: DockButton?,
    modifier: Modifier = Modifier,
    backdrop: GlassBackdrop? = null,
    dock: DockState? = LocalDock.current,
    labels: Boolean = true,
    hidden: Boolean = false,
    gone: () -> Float = { 0f },
    tucked: () -> Boolean = { false },
    onReselect: () -> Unit = {},
    buttonAtStart: Boolean = false,
    steady: Boolean = false,
) {
    if (items.isEmpty()) return
    val motion = AppTheme.motion
    val colors = AppTheme.colors
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val height = barHeight()
    val bottom = barBottom()
    val claim = dock?.claim
    val actions = claim?.actions
    val latestTucked by rememberUpdatedState(tucked)
    val away by remember(dock) { derivedStateOf { dock?.tucked == true || latestTucked() } }
    val round = claim?.button ?: button
    // The button that shrinks away is still drawn while it goes.
    val lastRound = remember { mutableStateOf(round) }
    if (round != null) lastRound.value = round
    // 0 beside the button, 1 in the middle of the screen.
    val middle = animateFloatAsState(if (steady && round == null) 1f else 0f, motion.spring(Springs.Card), label = "dockMiddle")
    val lens = rememberBarLens()
    val hides = animateFloatAsState(if (hidden) 1f else 0f, motion.tween(AppMotion.Standard), label = "dockGone")
    val latestGone by rememberUpdatedState(gone)
    val outside = { maxOf(hides.value, latestGone()).coerceIn(0f, 1f) }
    val seen by remember { derivedStateOf { outside() < 1f } }
    // 0 with the tabs, 1 with the actions of a selection.
    val open = animateFloatAsState(if (actions != null) 1f else 0f, motion.tween(AppMotion.Quick), label = "dockActions")
    val showsTabs by remember { derivedStateOf { open.value < 1f } }
    val showsActions by remember { derivedStateOf { open.value > 0f } }
    val lastActions = remember { mutableStateOf<List<BarAction>>(emptyList()) }
    if (actions != null) lastActions.value = actions

    TellBackdrop(backdrop, Headroom + height + bottom) { seen }
    BoxWithConstraints(
        modifier.fillMaxWidth().height(Headroom + height + bottom).graphicsLayer { translationY = size.height * outside() }
            // Out of the screen nothing is drawn: the blur would work for every frame of a chat that scrolls.
            .drawWithContent { if (seen) drawContent() },
    ) {
        val hasButton = round != null || steady
        val room = remember(maxWidth, height, hasButton) { DockRoom(maxWidth, if (hasButton) height else null) }
        val names = remember(items) { items.map { it.label } }
        val fit = rememberBarLabels(names, (room.bar - Inset * 2).value, labels)
        val slots = remember(fit, room, density, rtl) {
            with(density) { Slots.of(if (rtl) fit.widths.reversedArray() else fit.widths, Inset.toPx(), (room.bar - Inset * 2).toPx()) }
        }
        // The bar stands behind the button when the button comes first.
        val behind = if (buttonAtStart) room.full - room.bar else 0.dp
        // The way to the middle: half of the room that the button had, towards the button.
        val toMiddle = with(density) { ((room.full - room.bar) / 2).toPx() } * if (buttonAtStart) -1f else 1f
        val circle = if (steady) lastRound.value else round
        if (circle != null) {
            DockCircle(
                circle, round != null && !away && actions == null, height, if (rtl != buttonAtStart) 0.4f else -0.4f,
                Modifier.align(if (buttonAtStart) Alignment.TopStart else Alignment.TopEnd).padding(horizontal = room.start).padding(top = Headroom),
            )
        }
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val lift = lens.lift()
                renderEffect = if (lens.shader == null || lift <= 0.004f) null else {
                    val r = lens.motion.bounds(slots, height.toPx(), Inset.toPx(), lift)
                    val first = room.start + behind + (toMiddle * middle.value).toDp()
                    val left = if (rtl) size.width - (first + room.bar).toPx() else first.toPx()
                    lens.shader.effect(
                        LensFrame(left + (r.left + r.right) / 2, (Headroom + height / 2).toPx(), r.width / 2, r.height / 2, lift.coerceIn(0f, 1f)),
                        Zoom, 0.6.dp.toPx(), 8.dp.toPx(), 1.4.dp.toPx(), !colors.isDark,
                    )
                }
            },
        ) {
            Rail(
                backdrop,
                Modifier.padding(start = room.start, top = Headroom).layout { measurable, _ ->
                    val from = room.bar.toPx()
                    val w = (from + (room.full.toPx() - from) * open.value).roundToInt()
                    val h = height.roundToPx()
                    val placeable = measurable.measure(Constraints.fixed(w, h))
                    val x = ((behind.toPx() + toMiddle * middle.value) * (1f - open.value)).roundToInt()
                    layout(x + w, h) { placeable.placeRelative(x, 0) }
                },
            ) {
                // Tabs and actions keep to the outer end, so they stand still while the bar grows over the button.
                val outer = if (buttonAtStart) Alignment.End else Alignment.Start
                Box(Modifier.fillMaxSize().graphicsLayer { clip = open.value > 0f; shape = CircleShape }, if (buttonAtStart) Alignment.TopEnd else Alignment.TopStart) {
                    if (showsTabs) {
                        Tabs(
                            items, selected, onSelect, { claim?.onReselect?.invoke(); onReselect() }, lens, slots, fit, actions == null,
                            Modifier.width(room.bar).fillMaxHeight().graphicsLayer { alpha = (1f - 2f * open.value).coerceIn(0f, 1f) },
                        )
                    }
                    if (showsActions) {
                        Actions(
                            // While they fade they are only a picture: the tabs under them have the touches.
                            lastActions.value, room.full, live = actions != null, modifier =
                            Modifier.wrapContentWidth(outer, unbounded = true).requiredWidth(room.full)
                                .graphicsLayer { alpha = (2f * open.value - 1f).coerceIn(0f, 1f) },
                        )
                    }
                }
            }
        }
        if (showsTabs) TabWords(
            items, selected, lens, slots, fit,
            Modifier.offset { IntOffset((toMiddle * middle.value).roundToInt(), 0) }
                .padding(start = room.start + behind, top = Headroom).width(room.bar).height(height)
                .graphicsLayer { alpha = (1f - 2f * open.value).coerceIn(0f, 1f) },
        )
    }
}

/** The page then records only what the bar covers, and nothing while it is out of the screen. */
@Composable
internal fun TellBackdrop(backdrop: GlassBackdrop?, height: Dp, seen: () -> Boolean = { true }) {
    if (backdrop == null) return
    val depth = with(LocalDensity.current) { height.toPx() }
    val now = seen()
    SideEffect {
        backdrop.depth = depth
        backdrop.seen = now
    }
}

/** The button slips under the bar when it makes room: [toBar] is the way there, in parts of its width. */
@Composable
private fun DockCircle(button: DockButton, shown: Boolean, size: Dp, toBar: Float, modifier: Modifier) {
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    val there = animateFloatAsState(if (shown) 1f else 0f, if (motion.full) motion.spring(Springs.Flick) else motion.fade(), label = "dockButton")
    val source = remember { MutableInteractionSource() }
    Box(
        modifier
            .size(size)
            .graphicsLayer {
                val s = there.value
                alpha = s.coerceIn(0f, 1f)
                // A picture of its own would cut the shadow to a square while the button fades.
                compositingStrategy = CompositingStrategy.ModulateAlpha
                if (!motion.full) return@graphicsLayer
                scaleX = 0.5f + 0.5f * s
                scaleY = 0.5f + 0.5f * s
                translationX = (1f - s) * this.size.width * toBar
            }
            .then(if (!shown) Modifier else Modifier.pressScale(source, 0.94f).semantics { contentDescription = button.label })
            .dropShadow(CircleShape) {
                radius = 22.dp.toPx()
                offset = Offset(0f, 8.dp.toPx())
                color = colors.accentTone.copy(alpha = if (colors.isBlack) 0f else 0.32f)
            }
            .drawBehind { drawCircle(colors.accent) }
            .clip(CircleShape)
            .then(if (!shown) Modifier else Modifier.tap(source = source, onClick = button.onClick)),
        Alignment.Center,
    ) { SwapIcon(button.icon, size = 24.dp, tint = { colors.onAccent }) }
}
