package com.dhananjaytech.messages.design.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.MotionPart
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Stable
private class Farewell {
    var pending = false
    val stamp = Animatable(0f)
    val strike = Animatable(0f)
    val fold = Animatable(0f)
    val close = Animatable(0f)
    val fade = Animatable(1f)

    suspend fun play(motion: AppMotion, stamped: Boolean, hurry: () -> Boolean) = coroutineScope {
        if (!motion.full) {
            stamp.snapTo(1f)
            strike.snapTo(1f)
            fade.animateTo(0f, motion.fade())
            return@coroutineScope
        }
        if (stamped) launch { stamp.animateTo(1f, motion.stampSpec()) }
        strike.animateTo(1f, motion.tween(if (stamped) 340 else 260))
        if (hurry()) return@coroutineScope
        if (motion.lively) fold.animateTo(1f, motion.tween(160, easing = Curves.Beat))
        close.animateTo(1f, motion.tween(if (motion.lively) 140 else 200))
    }

    /** The share of the card that still takes room. The flap turns, so its half goes with the cosine. */
    fun left(): Float = (0.5f + 0.5f * cos(fold.value * 88f * PI.toFloat() / 180f)) * (1f - close.value)

    suspend fun undo(motion: AppMotion) = coroutineScope {
        for (part in arrayOf<Animatable<Float, AnimationVector1D>>(stamp, strike, fold, close)) launch { part.animateTo(0f, motion.tween(140)) }
        launch { fade.animateTo(1f, motion.fade()) }
    }
}

/**
 * The end of a finished card. While [leaving] the [stamp] lands, a line crosses the title, one half folds under the
 * other and the space closes. [onGone] is called once, at the end: take the card out of the list there. Set [leaving]
 * back to false for Undo; everything runs back from where it is.
 *
 * [content] gets the strike, 0 to 1, for a [StrikeText]; put `Modifier.underStamp(struck)` on what stands under the stamp. [sideways] is for a card in a strip: it closes its width.
 * When [hurry] is true, for example while the list scrolls, the card goes without the fold. Calm has no fold and no
 * bounce; Playful adds paper bits.
 */
@Composable
fun FileAway(
    leaving: Boolean,
    onGone: () -> Unit,
    modifier: Modifier = Modifier,
    stamp: String? = null,
    stampColor: Color = Color(0xFF2F8F4E),
    stampAt: Alignment = Alignment.CenterEnd,
    sideways: Boolean = false,
    hurry: () -> Boolean = { false },
    content: @Composable (struck: () -> Float) -> Unit,
) {
    val motion = AppTheme.motion.of(MotionPart.Celebration)
    val farewell = remember { Farewell() }
    val gone by rememberUpdatedState(onGone)
    val rush by rememberUpdatedState(hurry)
    val active by rememberUpdatedState(leaving)
    fun finish() {
        if (!farewell.pending) return
        farewell.pending = false
        gone()
    }
    // Register the departure on composition. Disposal can precede the first animation frame.
    DisposableEffect(farewell, leaving) {
        farewell.pending = leaving
        onDispose { if (leaving && active) finish() }
    }
    LaunchedEffect(leaving, motion.off) {
        if (leaving) {
            if (!motion.off && !rush()) {
                val play = launch { farewell.play(motion, stamp != null) { rush() } }
                val stop = launch { snapshotFlow { rush() }.first { it }; play.cancel() }
                play.join()
                stop.cancel()
            }
            finish()
        } else {
            if (farewell.strike.value != 0f || farewell.stamp.value != 0f || farewell.fade.value != 1f) farewell.undo(motion)
        }
    }
    val flap = rememberGraphicsLayer()
    Box(
        modifier
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                val part = farewell.left()
                val w = if (sideways) (placeable.width * part).roundToInt() else placeable.width
                val h = if (sideways) placeable.height else (placeable.height * part).roundToInt()
                layout(w, h) { placeable.placeRelative(0, 0) }
            }
            .graphicsLayer { alpha = farewell.fade.value * (1f - farewell.close.value) }
            .drawWithContent {
                val fold = farewell.fold.value
                when {
                    farewell.close.value > 0f -> {
                        // What is left of the card is cut, so it never lies under its neighbour.
                        val part = farewell.left()
                        val start = if (sideways && layoutDirection == LayoutDirection.Rtl) size.width * (1f - part) else 0f
                        if (sideways) clipRect(start, 0f, start + size.width * part) { this@drawWithContent.drawContent() }
                        else clipRect(bottom = size.height * part) { this@drawWithContent.drawContent() }
                    }
                    fold <= 0f -> drawContent()
                    else -> folded(flap, fold, sideways)
                }
            },
    ) {
        content { farewell.strike.value }
        if (stamp != null && leaving) {
            Box(Modifier.align(stampAt).padding(horizontal = 16.dp)) {
                Stamp(stamp, { farewell.stamp.value }, color = stampColor)
                PaperBits(leaving, Modifier.matchParentSize(), pieces = 9, field = 200.dp, delayMillis = 200, playfulOnly = true)
            }
        }
    }
}

/** For an amount or a button in the corner where the stamp lands: it goes at once, so no two texts are on top of each other. */
fun Modifier.underStamp(struck: () -> Float): Modifier = graphicsLayer { alpha = if (struck() > 0f) 0f else 1f }

/** The first half lies still; the second half swings under it and gets darker. */
private fun ContentDrawScope.folded(flap: GraphicsLayer, fold: Float, sideways: Boolean) {
    val content = this
    val rtl = layoutDirection == LayoutDirection.Rtl
    val halfW = if (sideways) size.width / 2 else size.width
    val halfH = if (sideways) size.height else size.height / 2
    val stillX = if (sideways && rtl) halfW else 0f
    clipRect(stillX, 0f, stillX + halfW, halfH) { content.drawContent() }
    if (fold >= 1f) return
    val x = if (sideways && !rtl) halfW else 0f
    val y = if (sideways) 0f else halfH
    flap.clip = true
    flap.record(size = IntSize(halfW.roundToInt(), halfH.roundToInt())) {
        translate(-x, -y) { content.drawContent() }
        drawRect(Color.Black, alpha = 0.12f * fold)
    }
    flap.topLeft = IntOffset(x.roundToInt(), y.roundToInt())
    flap.pivotOffset = if (!sideways) Offset(halfW / 2, 0f) else Offset(if (rtl) halfW else 0f, halfH / 2)
    flap.cameraDistance = 14f
    if (sideways) flap.rotationY = (if (rtl) 88f else -88f) * -fold else flap.rotationX = -88f * fold
    drawLayer(flap)
}
