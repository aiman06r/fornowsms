package com.dhananjaytech.messages.design.glass

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.theme.AppTheme
import kotlin.math.ceil

/** What the glass shows of the page behind it. */
internal enum class GlassRecording {
    /** The whole page is recorded and drawn from that recording, also while no bar is on the screen. */
    WholePage,

    /** Only the strip under the bar, and nothing while the bar is out of the screen. */
    Strip,

    /** Nothing: the bar is solid. The lens stays. */
    Nothing,
}

/** The one switch to compare the cost of the glass on a phone. */
internal val Recording = GlassRecording.Strip

/**
 * What lies behind the glass. The page records what stands under the bar in one GPU layer and the glass draws that
 * layer again, blurred. It stays on the GPU: no picture of the messages is ever made, saved or read back.
 */
@Stable
class GlassBackdrop internal constructor(internal val layer: GraphicsLayer) {
    /** Where the page begins in the root, and how high it is. */
    internal var origin by mutableStateOf(Offset.Zero)
    internal var tall by mutableFloatStateOf(0f)

    /** Where the recording begins in the root. */
    internal val from: Offset get() = if (Recording == GlassRecording.Strip) origin + Offset(0f, tall - depth) else origin

    /** The height in pixels, from the bottom of the page, that a bar covers. */
    internal var depth by mutableFloatStateOf(0f)

    /** False while the bar is out of the screen: then nobody looks at the recording. */
    internal var seen by mutableStateOf(true)
}

/** Null below Android 12, where there is no blur, and when the user has turned glass off. Then the bar is solid. */
@Composable
fun rememberGlassBackdrop(): GlassBackdrop? {
    val on = Recording != GlassRecording.Nothing && Build.VERSION.SDK_INT >= 31 && AppTheme.spec.glass > 0.05f && !LocalInspectionMode.current
    val layer = rememberGraphicsLayer()
    return remember(layer, on) { if (on) GlassBackdrop(layer) else null }
}

/** Put this on the pages that pass under the bar. They end at the bottom of the bar's own box. */
fun Modifier.glassBackdrop(backdrop: GlassBackdrop?): Modifier =
    if (backdrop == null) this
    else if (Recording == GlassRecording.Strip) onGloballyPositioned { backdrop.origin = it.positionInRoot(); backdrop.tall = it.size.height.toFloat() }.drawWithContent {
        drawContent()
        val depth = backdrop.depth
        if (depth <= 0f || !backdrop.seen) return@drawWithContent
        backdrop.layer.clip = true
        backdrop.layer.record(size = IntSize(size.width.toInt().coerceAtLeast(1), ceil(depth).toInt())) {
            translate(0f, depth - this@drawWithContent.size.height) { this@drawWithContent.drawContent() }
        }
    }
    else onGloballyPositioned { backdrop.origin = it.positionInRoot() }.drawWithContent {
        backdrop.layer.record(size = IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1))) {
            this@drawWithContent.drawContent()
        }
        drawLayer(backdrop.layer)
    }

/** Paints [shape] as frosted glass over the [backdrop], or as [solid] without one. */
@Composable
internal fun Modifier.frosted(backdrop: GlassBackdrop?, shape: Shape, tint: () -> Color, solid: () -> Color, blur: Dp = 10.dp): Modifier {
    if (backdrop == null) return drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        onDrawBehind { drawOutline(outline, solid()) }
    }
    val blurred = rememberGraphicsLayer()
    var place by remember { mutableStateOf(Offset.Zero) }
    return onGloballyPositioned { place = it.positionInRoot() }.drawWithCache {
        val path = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache)) }
        blurred.renderEffect = BlurEffect(blur.toPx(), blur.toPx(), TileMode.Clamp)
        onDrawBehind {
            blurred.record(size = IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1))) {
                translate(backdrop.from.x - place.x, backdrop.from.y - place.y) { drawLayer(backdrop.layer) }
            }
            clipPath(path) {
                drawLayer(blurred)
                drawRect(tint())
            }
        }
    }
}
