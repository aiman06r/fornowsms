package com.dhananjaytech.messages.design.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.MotionPart

/**
 * A small preview that grows until it is the screen: the phone that was just coloured in the first start becomes the
 * inbox. [content] is the real screen. It is laid out once at its full size and shown small in [from] (in the root, with
 * round [corner]s), then as large as it is. [sample] is what stood in the preview. It goes first, while the empty
 * page grows as one solid surface; only then the real rows come in on it, so the two lists are never on top of each other.
 * [onDone] comes once.
 *
 * In Reduced and in Calm nothing grows: the sample goes, then the screen comes. With [from] null the screen only fades in.
 */
@Composable
fun GrowReveal(
    from: Rect?,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    corner: Dp = 30.dp,
    sample: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val motion = AppTheme.motion.of(MotionPart.Opening)
    val colors = AppTheme.colors
    val density = LocalDensity.current
    val grows = from != null && motion.lively
    val millis = if (motion.playful) 480 else if (motion.lively) 340 else 240
    val time = remember { Animatable(if (motion.off) 1f else 0f) }
    val done by rememberUpdatedState(onDone)
    var full by remember { mutableStateOf(Size.Zero) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(Unit) {
        // The first frame lays out the real screen; the growth starts after it.
        repeat(2) { androidx.compose.runtime.withFrameNanos { } }
        time.animateTo(1f, if (motion.full && from != null) motion.tween(millis, easing = LinearEasing) else motion.fade())
        done()
    }
    val growing by remember { derivedStateOf { time.value < 1f } }
    val frame = {
        val end = Rect(Offset.Zero, full)
        if (from == null || full == Size.Zero) end else lerp(from.translate(-origin), end, Curves.Morph.transform(time.value))
    }
    Box(modifier.fillMaxSize().onPlaced { origin = it.positionInRoot() }.onSizeChanged { full = Size(it.width.toFloat(), it.height.toFloat()) }) {
        // An empty page of the new look grows; the real screen appears on it.
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val t = time.value
                if (t >= 1f || !grows) return@graphicsLayer
                val now = frame()
                val s = now.width / size.width.coerceAtLeast(1f)
                transformOrigin = TransformOrigin(0f, 0f)
                scaleX = s
                scaleY = s
                translationX = now.left
                translationY = now.top
                clip = true
                shape = GrownShape(now.height / s, corner.toPx() * (1f - t) / s)
            }.drawBehind {
                val t = time.value
                if (!grows || t >= 1f) return@drawBehind
                drawRect(colors.background)
                // The edge of the page, or nothing would show that it grows on a page of the same colour.
                val now = frame()
                val s = now.width / size.width
                drawRoundRect(colors.line, size = Size(size.width, now.height / s), cornerRadius = CornerRadius(corner.toPx() * (1f - t) / s), style = Stroke(3.dp.toPx() / s))
            },
        ) {
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    val t = time.value
                    alpha = if (from == null) t else if (!grows) part(t, 0.4f, 1f) else part(t * millis, SampleGone, SampleGone + 100f)
                },
            ) { content() }
        }
        if (growing && from != null) {
            Box(
                Modifier.size(with(density) { from.width.toDp() }, with(density) { from.height.toDp() }).clearAndSetSemantics { }.graphicsLayer {
                    val t = time.value
                    alpha = 1f - if (grows) part(t * millis, 0f, SampleGone) else part(t, 0f, 0.4f)
                    translationX = from.left - origin.x
                    translationY = from.top - origin.y
                },
            ) { sample() }
        }
    }
}

/** The sample has left after this many ms; only then the real rows come. */
private const val SampleGone = 70f

/** How much of the way from [start] to [end] is done at [now], 0 to 1. */
private fun part(now: Float, start: Float, end: Number): Float = ((now - start) / (end.toFloat() - start)).coerceIn(0f, 1f)

/** A round rectangle that is only [height] pixels of the layer high. */
private class GrownShape(private val height: Float, private val radius: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(RoundRect(0f, 0f, size.width, height, CornerRadius(radius)))
}
