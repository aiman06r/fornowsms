package com.dhananjaytech.messages.design.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.BubbleFill
import com.dhananjaytech.messages.design.theme.BubbleShape
import com.dhananjaytech.messages.design.theme.contrast
import com.dhananjaytech.messages.design.theme.mixInto
import com.dhananjaytech.messages.design.theme.readableOn

@Immutable
internal class BubbleColors(val fill: Color, val ink: Color, val edge: Color)

@Composable
@ReadOnlyComposable
internal fun bubbleColors(mine: Boolean, waiting: Boolean): BubbleColors {
    val colors = AppTheme.colors
    val spec = AppTheme.spec
    val own = if (mine) spec.sentBubble else spec.receivedBubble
    val clear = waiting || (mine && spec.bubbleFill == BubbleFill.Outline)
    val fill = when {
        clear || (!mine && own == null) -> colors.card
        own != null -> if (mine && spec.bubbleFill == BubbleFill.Tint) own.mixInto(colors.card, 0.20f) else own
        spec.bubbleFill == BubbleFill.Tint -> colors.accentSoft
        else -> colors.accent
    }
    val ink = when {
        clear || (!mine && own == null) -> colors.ink
        own != null -> if (mine && spec.bubbleFill == BubbleFill.Tint) colors.ink else readableOn(own)
        spec.bubbleFill == BubbleFill.Tint -> colors.onAccentSoft
        else -> colors.onAccent
    }
    val edge = when {
        clear -> own ?: colors.accent
        !mine && own == null -> colors.lineSoft
        // A bubble in nearly the colour of the page would have no shape.
        contrast(fill, colors.background) < 1.2f -> colors.line
        else -> Color.Transparent
    }
    return BubbleColors(fill, ink, edge)
}

/**
 * One chat bubble in the user's shape, fill and colours. [tail] is true on the last bubble of a run. A message that is
 * [waiting] for its time has a dotted edge. [content] gets the ink that can be read on the bubble.
 */
@Composable
fun ChatBubble(mine: Boolean, modifier: Modifier = Modifier, tail: Boolean = true, waiting: Boolean = false, content: @Composable (ink: Color) -> Unit) {
    val spec = AppTheme.spec
    val shape = AppTheme.shapes.bubble(mine, tail)
    val look = bubbleColors(mine, waiting)
    val clear = waiting || (mine && spec.bubbleFill == BubbleFill.Outline)
    val extra = if (spec.bubble == BubbleShape.Cloud) 3.dp else 0.dp
    Box(
        modifier.drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val line = Stroke((if (clear) 1.5.dp else 1.dp).toPx(), pathEffect = if (waiting) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())) else null)
            onDrawBehind {
                drawOutline(outline, look.fill)
                if (look.edge.alpha > 0f) drawOutline(outline, look.edge, style = line)
            }
        }.padding(horizontal = 12.dp + extra, vertical = 8.dp + extra),
    ) { content(look.ink) }
}
