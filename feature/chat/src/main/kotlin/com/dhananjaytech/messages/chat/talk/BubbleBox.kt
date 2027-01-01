package com.dhananjaytech.messages.chat.talk

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import com.dhananjaytech.messages.design.component.ChatBubble
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.BubbleShape
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.hasCode
import kotlinx.coroutines.delay

/** The space that `ChatBubble` leaves around its words. */
internal val BubbleSide = 12.dp
internal val BubbleTop = 8.dp

private val more: Dp @Composable get() = if (AppTheme.spec.bubble == BubbleShape.Cloud) 3.dp else 0.dp

/**
 * The bubble of a message. One that was not sent is soft with a red edge, so nobody takes it for sent; the edge fades
 * with the next try.
 */
@Composable
internal fun BubbleBox(message: Message, modifier: Modifier = Modifier, tail: Boolean = true, content: @Composable (ink: Color) -> Unit) {
    val colors = AppTheme.colors
    val failed = message.state == DeliveryState.FAILED
    val safe = modifier.hiddenWhenShared(remember(message.body, message.insight) { message.hasCode })
    val edged = if (message.outgoing || failed) safe.failureEdge(message.outgoing, tail, failed) else safe
    if (failed) Box(edged.padding(horizontal = BubbleSide + more, vertical = BubbleTop + more)) { content(colors.onAccentSoft) }
    else ChatBubble(message.outgoing, edged, tail, waiting = message.state == DeliveryState.SCHEDULED || message.state == DeliveryState.HELD, content)
}

@Composable
private fun Modifier.failureEdge(outgoing: Boolean, tail: Boolean, failed: Boolean): Modifier {
    val wrong = animateFloatAsState(if (failed) 1f else 0f, AppTheme.motion.fade(180), label = "failed")
    if (!failed && wrong.value == 0f) return this
    val colors = AppTheme.colors
    val shape = AppTheme.shapes.bubble(outgoing, tail)
    return drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val line = Stroke(1.5.dp.toPx())
        onDrawWithContent {
            if (failed) drawOutline(outline, colors.accentSoft)
            drawContent()
            if (wrong.value > 0f) drawOutline(outline, colors.error, wrong.value, line)
        }
    }
}

/** Lets pictures reach [edge] close to the edge of their bubble, over the space that is kept for words. */
@Composable
internal fun Modifier.toEdge(edge: Dp): Modifier {
    val side = BubbleSide + more - edge
    val top = BubbleTop + more - edge
    return layout { measurable, constraints ->
        val x = side.roundToPx()
        val y = top.roundToPx()
        val placeable = measurable.measure(constraints.offset(2 * x, 2 * y))
        layout((placeable.width - 2 * x).coerceAtLeast(0), (placeable.height - 2 * y).coerceAtLeast(0)) { placeable.place(-x, -y) }
    }
}

/** A line around the message that a jump has found. It comes, waits and goes. */
@Composable
internal fun Modifier.flashRing(flash: Boolean, shape: Shape): Modifier {
    if (!flash) return this
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    val ring = remember { Animatable(0f) }
    LaunchedEffect(flash) {
        ring.animateTo(1f, motion.fade(140))
        delay(900)
        ring.animateTo(0f, motion.fade(400))
    }
    return drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val stroke = Stroke(2.dp.toPx())
        onDrawWithContent {
            drawContent()
            if (ring.value > 0f) drawOutline(outline, colors.ink, ring.value, stroke)
        }
    }
}
