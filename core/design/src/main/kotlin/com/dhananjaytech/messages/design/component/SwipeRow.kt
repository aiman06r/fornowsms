package com.dhananjaytech.messages.design.component

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.readableOn
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What a swipe does. With [removes] the row slides away; otherwise it springs back. */
@Immutable
data class SwipeAction(val label: String, val icon: ImageVector, val color: Color, val removes: Boolean = false, val onTrigger: () -> Unit)

/** So long a removed row waits out of sight for its list to let it go. After that the action has failed, and it comes back. */
private const val WaitsFor = 1_000L

/** A removed row is gone in this time; a quick finger takes less. */
private const val Leaves = 160

/** A removed conversation carries its last displayed displacement through a Paging update. */
@Stable
class SwipeDeparture internal constructor(internal val offset: MutableFloatState) {
    internal var reversed by mutableStateOf(false)
    fun reverse() { reversed = true }
}

/** One demonstration of the live swipe. A finger can take it over at any point. */
class SwipeDemo(val right: Boolean, val onStart: (() -> Unit)? = null) {
    var started = false
        internal set
}

/**
 * A row that follows the finger. The action's colour shows only where the row has left, its icon grows at the trigger
 * point with one tick, and the action runs at the moment the finger lifts. [right] is for a swipe to the right.
 * [distance] is the trigger point: 56 dp short, 84 normal, 130 long; or give [share], a part of the row's width such as
 * `SwipeSettings.distance`. A quick flick alone never triggers.
 * TalkBack users get both as actions of the row.
 */
@Composable
fun SwipeRow(right: SwipeAction?, left: SwipeAction?, modifier: Modifier = Modifier, enabled: Boolean = true, distance: Dp = 84.dp, share: Float? = null,
    departure: SwipeDeparture? = null, onDeparture: (SwipeDeparture) -> Unit = {}, demo: SwipeDemo? = null, content: @Composable () -> Unit) {
    val motion = AppTheme.motion
    val haptics = AppTheme.haptics
    val scope = rememberCoroutineScope()
    // Set directly by the finger: a coroutine for each step could run after the lift and stop the way home.
    val offset = remember { mutableFloatStateOf(departure?.offset?.floatValue ?: 0f) }
    var removed by remember { mutableStateOf<SwipeDeparture?>(null) }
    val departing by rememberUpdatedState(onDeparture)
    var moving by remember { mutableStateOf<Job?>(null) }
    var showing by remember { mutableStateOf(false) }
    var touching by remember { mutableStateOf(false) }
    var width by remember { mutableIntStateOf(0) }
    var armed by remember { mutableStateOf(false) }
    val hintDistance = with(LocalDensity.current) { 76.dp.toPx() }
    val fixed = with(LocalDensity.current) { distance.toPx() }
    val part by rememberUpdatedState(share)
    val rightNow by rememberUpdatedState(right)
    val leftNow by rememberUpdatedState(left)
    val motionNow by rememberUpdatedState(motion)
    val side by remember { derivedStateOf { if (offset.floatValue > 0.5f) 1 else if (offset.floatValue < -0.5f) -1 else 0 } }

    fun home(velocity: Float) {
        moving?.cancel()
        removed = null
        if (!motionNow.full) {
            offset.floatValue = 0f
            return
        }
        moving = scope.launch {
            val from = offset.floatValue
            val on = if (velocity * from < 0) velocity else 0f
            animate(from, 0f, on, motionNow.spring(Springs.Return, 0.5f)) { x, _ ->
                offset.floatValue = if (from > 0) x.coerceAtLeast(0f) else x.coerceAtMost(0f)
            }
        }
    }

    LaunchedEffect(departure) { if (departure != null) home(0f) }
    LaunchedEffect(removed?.reversed, motion.full) {
        if (!touching && (removed?.reversed == true || !motion.full)) home(0f)
    }
    LaunchedEffect(demo, enabled, width, right?.label, left?.label, share, motion) {
        if (showing) { moving?.cancel(); showing = false; offset.floatValue = 0f }
        if (demo == null || demo.started || !enabled || !motion.full || touching || width == 0) return@LaunchedEffect
        if ((if (demo.right) right else left) == null) return@LaunchedEffect
        val hint = demo.onStart != null
        if (hint && !motion.lively) return@LaunchedEffect
        showing = true
        val distancePx = if (hint) hintDistance else width * (share ?: 0.3f)
        moving = scope.launch {
            delay(if (hint) 1600 else 200)
            // Only now: what stops it while it waits must not use it up.
            demo.started = true
            demo.onStart?.invoke()
            animate(0f, if (demo.right) distancePx else -distancePx, animationSpec = motion.tween(300)) { x, _ -> offset.floatValue = x }
            delay(if (hint) 900 else 260)
            animate(offset.floatValue, 0f, animationSpec = motion.tween(300)) { x, _ -> offset.floatValue = x }
            showing = false
        }
    }

    Box(
        modifier
            .fillMaxWidth()
            .onSizeChanged { width = it.width }
            .semantics {
                customActions = if (!enabled || removed != null) emptyList() else listOfNotNull(right, left).map { action -> CustomAccessibilityAction(action.label) { action.onTrigger(); true } }
            }
            // Its action has run already: what is left of the row opens nothing. The list under it can still be scrolled.
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { if (removed != null && it.pressed != it.previousPressed) it.consume() }
                }
            }
            .pointerInput(enabled && (right != null || left != null)) {
                if (!enabled || rightNow == null && leftNow == null) return@pointerInput
                fun follow(delta: Float) {
                    val raw = offset.floatValue + delta
                    val allowed = if (raw > 0) rightNow != null else leftNow != null
                    // Without an action on that side the row gives a little and no more.
                    val next = if (allowed) raw else offset.floatValue + delta * 0.12f
                    offset.floatValue = next.coerceIn(-width.toFloat(), width.toFloat())
                    val trigger = part?.let { it.coerceIn(0.1f, 0.9f) * width } ?: fixed
                    val nowArmed = allowed && abs(next) >= trigger
                    if (nowArmed != armed) {
                        armed = nowArmed
                        haptics.tick()
                    }
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // Its action has run already. A touch on what is left of the row must not run it again.
                    if (removed != null) return@awaitEachGesture
                    touching = true
                    if (showing) { moving?.cancel(); showing = false }
                    var lifted = false
                    val speed = VelocityTracker().apply { addPointerInputChange(down) }
                    // A row on its way home is taken at once.
                    var taken = offset.floatValue != 0f
                    if (taken) { moving?.cancel(); down.consume() }
                    try {
                        val start = if (taken) down else awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
                            change.consume()
                            speed.addPointerInputChange(change)
                            moving?.cancel()
                            taken = true
                            follow(over)
                        }
                        if (start != null) lifted = horizontalDrag(start.id) { change ->
                            speed.addPointerInputChange(change)
                            follow(change.positionChange().x)
                            change.consume()
                        }
                    } finally {
                        // Also when the touch is taken away or the row is switched off under the finger.
                        touching = false
                        if (taken) {
                            val velocity = speed.calculateVelocity().x
                            val action = (if (offset.floatValue > 0) rightNow else leftNow).takeIf { lifted && armed }
                            armed = false
                            if (action?.removes == true && motionNow.full) {
                                val operation = SwipeDeparture(offset)
                                removed = operation
                                departing(operation)
                                moving = scope.launch {
                                    val end = if (offset.floatValue > 0) width.toFloat() else -width.toFloat()
                                    // The house curve starts 2.25 times as fast as it goes on average: this time goes on as fast as the finger.
                                    val thrown = if (velocity * end > 0) (2250 * abs(end - offset.floatValue) / abs(velocity)).toInt() else Leaves
                                    animate(offset.floatValue, end, animationSpec = motionNow.tween(thrown.coerceIn(80, Leaves))) { x, _ -> offset.floatValue = x }
                                    delay(WaitsFor)
                                    home(0f)
                                }
                            } else home(velocity)
                            action?.onTrigger?.invoke()
                        }
                    }
                }
            },
    ) {
        val action = if (side > 0) right else if (side < 0) left else null
        if (action != null) SwipeBackground(action, side, { offset.floatValue }, armed || removed != null || showing && demo?.onStart != null, Modifier.matchParentSize())
        Box(Modifier.absoluteOffset { IntOffset(offset.floatValue.roundToInt(), 0) }.then(if (removed != null) Modifier.clearAndSetSemantics { } else Modifier)) { content() }
    }
}

@Composable
private fun SwipeBackground(action: SwipeAction, side: Int, offset: () -> Float, armed: Boolean, modifier: Modifier) {
    val motion = AppTheme.motion
    val ink = readableOn(action.color)
    val grow = animateFloatAsState(if (armed) 1f else 0f, motion.spring(Springs.Pop), label = "armed")
    Row(
        modifier
            .drawBehind {
                val x = offset()
                if (x > 0) drawRect(action.color, Offset.Zero, Size(x, size.height))
                else drawRect(action.color, Offset(size.width + x, 0f), Size(-x, size.height))
            }
            .padding(horizontal = 22.dp),
        if (side > 0) Arrangement.Absolute.Left else Arrangement.Absolute.Right,
        Alignment.CenterVertically,
    ) {
        Row(
            Modifier.graphicsLayer {
                val shown = (abs(offset()) / 56.dp.toPx()).coerceIn(0f, 1f)
                alpha = shown
                val s = 0.88f + 0.24f * grow.value
                scaleX = s
                scaleY = s
            },
            Arrangement.spacedBy(8.dp),
            Alignment.CenterVertically,
        ) {
            AppIcon(action.icon, size = 22.dp, tint = ink)
            if (armed) AppText(action.label, style = AppTheme.type.label, color = ink, maxLines = 1)
        }
    }
}
