package com.dhananjaytech.messages.look.preview

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.theme.AppTheme
import kotlin.math.PI
import kotlin.math.sin

/** What a preview can show. A section of Home is its own `HomeSectionKind`. */
internal enum class Part { TICKET, BUBBLE, GROUND, HEADER, TABS, ROWS, BAR }

/** Tap a part of the preview and its controls open. Without this the preview only shows. */
@Stable
internal class PartTaps {
    internal var last by mutableStateOf<Any?>(null)
    internal var count by mutableIntStateOf(0)

    /** The parts that have controls on this page, each with the name of those controls for TalkBack. */
    internal var names: Map<Any, String> = emptyMap()
    internal var open: (Any) -> Unit = {}

    fun tap(part: Any) {
        last = part
        count++
        open(part)
    }
}

private val LocalPartTaps = staticCompositionLocalOf<PartTaps?> { null }

@Composable
internal fun PartsOpen(names: Map<Any, String>, onOpen: (Any) -> Unit, content: @Composable () -> Unit) {
    val taps = remember { PartTaps() }
    taps.names = names
    taps.open = onOpen
    CompositionLocalProvider(LocalPartTaps provides taps, content)
}

/**
 * Makes this a part that can be tapped. A tap gives it one short pulse. Its own buttons do not react, but a [ground]
 * leaves the tap to what stands on it.
 */
@Composable
internal fun Modifier.part(part: Any, shape: Shape = AppTheme.shapes.card, ground: Boolean = false): Modifier {
    val taps = LocalPartTaps.current ?: return this
    val name = taps.names[part] ?: return this
    val haptics by rememberUpdatedState(AppTheme.haptics)
    val motion = AppTheme.motion
    val colors = AppTheme.colors
    val pulse = remember { Animatable(0f) }
    val count = taps.count
    val seen = remember { intArrayOf(count) }
    LaunchedEffect(count) {
        if (count == seen[0]) return@LaunchedEffect
        seen[0] = count
        if (taps.last != part || motion.off) return@LaunchedEffect
        pulse.snapTo(1f)
        pulse.animateTo(0f, if (motion.full) motion.tween(420) else motion.fade(100))
    }
    val full = motion.full && !ground
    val pass = if (ground) PointerEventPass.Main else PointerEventPass.Initial
    return this
        .semantics { onClick(name) { taps.tap(part); true } }
        .graphicsLayer {
            val p = pulse.value
            if (full && p > 0f) (1f + 0.035f * sin(p * PI.toFloat())).let { scaleX = it; scaleY = it }
        }
        .drawWithContent {
            drawContent()
            if (pulse.value > 0f) drawOutline(shape.createOutline(size, layoutDirection, this), colors.accent, pulse.value, Stroke(2.dp.toPx()))
        }
        .pointerInput(part, taps, pass) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = ground, pass = pass)
                waitForUpOrCancellation(pass)?.let {
                    it.consume()
                    haptics.tick()
                    taps.tap(part)
                }
            }
        }
}
