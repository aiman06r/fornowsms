package com.dhananjaytech.messages.design.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key as keyed
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollDispatcher
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.dhananjaytech.messages.design.R
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.AppMotion
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.theme.AppTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@Stable
private class Reorder<K : Any>(private val scope: CoroutineScope) {
    val order = mutableStateListOf<K>()
    val heights = HashMap<K, Int>()
    private val shifts = HashMap<K, Animatable<Float, AnimationVector1D>>()
    var held by mutableStateOf<K?>(null)
    var drag by mutableFloatStateOf(0f)

    /** Where the finger is on the screen. */
    var finger by mutableFloatStateOf(0f)
    var list: LayoutCoordinates? = null
    val scroller = NestedScrollDispatcher()

    /**
     * How fast the page has to scroll now, in dp for each second: more, the deeper the finger is in the 48 dp at the
     * edge. 0 when no row of this list is hidden on that side.
     */
    fun push(density: Density, covered: Dp): Float = with(density) {
        val place = list?.takeIf { it.isAttached && held != null } ?: return 0f
        val seen = place.boundsInRoot()
        val top = place.positionInRoot().y
        val hidden = place.findRootCoordinates().size.height - covered.toPx()
        val last = minOf(seen.bottom, hidden)
        val band = EdgeBand.toPx().coerceAtMost((last - seen.top) / 3)
        if (band <= 0f) return 0f
        val up = (seen.top + band - finger) / band
        val down = (finger - (last - band)) / band
        when {
            down > 0f && top + place.size.height > last + 1f -> EdgeSpeed * down.coerceIn(0.1f, 1f)
            up > 0f && top < seen.top - 1f -> -EdgeSpeed * up.coerceIn(0.1f, 1f)
            else -> 0f
        }
    }

    /** Scrolls the page while the finger rests at its edge. The held row stays under the finger. */
    suspend fun followEdges(density: Density, covered: Dp, onSwap: () -> Unit, motion: () -> AppMotion) {
        snapshotFlow { held != null && push(density, covered) != 0f }.collectLatest { near ->
            if (!near) return@collectLatest
            var last = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                val id = held ?: break
                val wanted = push(density, covered) * density.density * (now - last).coerceAtMost(50_000_000) / 1e9f
                last = now
                if (wanted == 0f) continue
                val done = scroller.dispatchPostScroll(Offset.Zero, Offset(0f, -wanted), NestedScrollSource.SideEffect).y
                if (done != 0f && dragBy(id, -done, motion())) onSwap()
            }
        }
    }

    fun shift(id: K) = shifts.getOrPut(id) { Animatable(0f) }

    fun take(ids: List<K>) {
        if (held != null || order.toList() == ids) return
        order.clear()
        order.addAll(ids)
    }

    /** Moves the held row by [amount]; true when it passed the middle of a neighbour, or of several, and took its place. */
    fun dragBy(id: K, amount: Float, motion: AppMotion): Boolean {
        drag += amount
        var moved = false
        repeat(order.size) {
            val index = order.indexOf(id)
            val next = order.getOrNull(index + 1)
            val previous = order.getOrNull(index - 1)
            if (next != null && drag > height(next) / 2) {
                drag -= height(next)
                swap(index, index + 1, motion)
            } else if (previous != null && drag < -height(previous) / 2) {
                drag += height(previous)
                swap(index, index - 1, motion)
            } else {
                return moved
            }
            moved = true
        }
        return moved
    }

    private fun height(id: K) = (heights[id] ?: 0).toFloat()

    private fun top(ids: List<K>, id: K): Float = ids.takeWhile { it != id }.fold(0f) { sum, each -> sum + height(each) }

    private fun swap(from: Int, to: Int, motion: AppMotion) {
        val moving = order[from]
        val other = shift(order[to])
        val distance = if (to > from) height(moving) else -height(moving)
        order.add(to, order.removeAt(from))
        scope.launch {
            other.snapTo(other.value + distance)
            other.animateTo(0f, motion.spring(Springs.Settle))
        }
    }

    private var before: List<K> = emptyList()

    fun pick(id: K) {
        before = order.toList()
        held = id
        // A row that is still on its way home is taken where it stands.
        drag = shift(id).value
    }

    /** [speed] is the finger's, in pixels a second. With [keep] false, when the system took the finger away, everything goes back to where it was. */
    fun drop(id: K, motion: AppMotion, speed: Float = 0f, keep: Boolean = true) {
        val shift = shift(id)
        var from = drag
        if (!keep && order.toList() != before) {
            from += top(order, id) - top(before, id)
            order.clear()
            order.addAll(before)
        }
        scope.launch {
            shift.snapTo(from)
            held = null
            drag = 0f
            shift.animateTo(0f, motion.spring(Springs.Flick), if (motion.full) speed else 0f)
        }
    }

    fun step(id: K, by: Int): Boolean {
        val index = order.indexOf(id)
        if (index < 0 || index + by !in order.indices) return false
        order.add(index + by, order.removeAt(index))
        return true
    }
}

private val EdgeBand = 48.dp
private const val EdgeSpeed = 600f
private val NoScroll = object : NestedScrollConnection {}

/**
 * A column whose rows can be dragged into a new order. For settings lists, up to about fifty rows; put it in a
 * scrolling page, which then scrolls by itself while a row is held at its edge. Give the row's grip the `handle`
 * modifier, or use [ReorderGrip]. [onMove] is called once, when the finger lifts, with the whole new order; a drag that
 * the system stops changes nothing. TalkBack users get Move up and Move down. [covered] is the height at the bottom of the screen that a bar hides.
 */
@Composable
fun <T, K : Any> ReorderList(
    items: List<T>,
    key: (T) -> K,
    onMove: (List<T>) -> Unit,
    modifier: Modifier = Modifier,
    covered: Dp = 0.dp,
    row: @Composable (item: T, handle: Modifier, dragging: Boolean) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state = remember { Reorder<K>(scope) }
    val byId = items.associateBy(key)
    val latestItems by rememberUpdatedState(byId)
    val latestMove by rememberUpdatedState(onMove)
    state.take(items.map(key))
    val commit = remember(state) { { latestMove(state.order.mapNotNull { latestItems[it] }) } }
    val density = LocalDensity.current
    val motion by rememberUpdatedState(AppTheme.motion)
    val haptics by rememberUpdatedState(AppTheme.haptics)
    LaunchedEffect(state, density, covered) { state.followEdges(density, covered, { haptics.tick() }) { motion } }
    Column(modifier.nestedScroll(NoScroll, state.scroller).onPlaced { state.list = it }) {
        for (id in state.order) {
            keyed(id) {
                val item = byId[id]
                if (item != null) ReorderSlot(state, id, commit) { handle, dragging -> row(item, handle, dragging) }
            }
        }
    }
}

@Composable
private fun <K : Any> ReorderSlot(state: Reorder<K>, id: K, commit: () -> Unit, row: @Composable (Modifier, Boolean) -> Unit) {
    val colors = AppTheme.colors
    val motion by rememberUpdatedState(AppTheme.motion)
    val haptics = AppTheme.haptics
    val held = state.held == id
    val lift = animateFloatAsState(if (held) 1f else 0f, motion.spring(Springs.Press), label = "lift")
    val up = stringResource(R.string.common_move_up)
    val down = stringResource(R.string.common_move_down)
    val shift = state.shift(id)
    val grip = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val speed = remember { VelocityTracker() }
    val handle = Modifier.onPlaced { grip[0] = it }.pointerInput(id) {
        detectDragGestures(
            onDragStart = {
                state.finger = grip[0]?.localToRoot(it)?.y ?: 0f
                speed.resetTracking()
                state.pick(id)
                haptics.hold()
            },
            onDrag = { change, amount ->
                change.consume()
                state.finger += amount.y
                // On the screen: the row itself moves under the finger.
                speed.addPosition(change.uptimeMillis, Offset(0f, state.finger))
                if (state.dragBy(id, amount.y, motion)) haptics.tick()
            },
            onDragEnd = {
                state.drop(id, motion, speed.calculateVelocity().y)
                commit()
            },
            onDragCancel = { state.drop(id, motion, keep = false) },
        )
    }
    Box(
        Modifier
            .zIndex(if (held) 2f else if (shift.isRunning) 1f else 0f)
            .onSizeChanged { state.heights[id] = it.height }
            .graphicsLayer {
                translationY = if (state.held == id) state.drag else shift.value
                val s = 1f + 0.025f * lift.value
                scaleX = s
                scaleY = s
            }
            .drawBehind {
                val p = lift.value
                if (p <= 0f) return@drawBehind
                val r = CornerRadius(14.dp.toPx())
                for (i in 1..9) {
                    val grow = i * 1.2.dp.toPx() - 2.dp.toPx()
                    drawRoundRect(
                        colors.shadow.copy(alpha = 0.018f * p), Offset(-grow, 5.dp.toPx() - grow),
                        Size(size.width + 2 * grow, size.height + 2 * grow), r,
                    )
                }
                drawRoundRect(colors.card, cornerRadius = r, alpha = p.coerceIn(0f, 1f))
            }
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction(up) { state.step(id, -1).also { if (it) commit() } },
                    CustomAccessibilityAction(down) { state.step(id, 1).also { if (it) commit() } },
                )
            },
    ) { row(handle, held) }
}

/** The six dots that a row is dragged by. */
@Composable
fun ReorderGrip(handle: Modifier, modifier: Modifier = Modifier) {
    val colors = AppTheme.colors
    val label = stringResource(R.string.design_reorder)
    Box(modifier.reach(handle.semantics { contentDescription = label }).size(44.dp, 40.dp), Alignment.Center) {
        AppIcon(LineIcons.Grip, { colors.inkSoft }, size = 20.dp)
    }
}
