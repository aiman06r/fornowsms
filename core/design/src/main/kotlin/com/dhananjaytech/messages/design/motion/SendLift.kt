package com.dhananjaytech.messages.design.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.component.bubbleColors
import com.dhananjaytech.messages.design.text.rememberTextDensity
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.BubbleShape
import com.dhananjaytech.messages.design.theme.SendEffect
import kotlin.math.PI
import kotlin.math.sin

/** The words that were just sent, on their way from the text box to their bubble. One per chat. */
@Stable
class SendLift internal constructor() {
    internal class Lifted(val id: Any, val text: AnnotatedString, val box: Rect, val textAt: Offset) {
        var bubble by mutableStateOf<Rect?>(null)
    }

    internal var lifted by mutableStateOf<Lifted?>(null)

    /** The id of the message whose words are in the air now. */
    val flying: Any? get() = lifted?.id
    internal var motion = AppMotion(com.dhananjaytech.messages.design.theme.MotionLevel.Off, 1f)

    /**
     * Call it in the click on Send, before the box is emptied. [id] is the new message's id, [box] the text box and
     * [textAt] the top left corner of the words in it, both in the root. A new send ends a flight that is still on.
     */
    fun start(id: Any, text: AnnotatedString, box: Rect, textAt: Offset) {
        lifted = if (motion.full && motion.send != SendEffect.Instant) Lifted(id, text, box, textAt) else null
    }

    /** Shows the real bubble at once: on scroll, when the keyboard moves, with new words in the box, when sending fails. */
    fun stop() {
        lifted = null
    }
}

@Composable
fun rememberSendLift(): SendLift {
    val motion = AppTheme.motion
    return remember { SendLift() }.also { it.motion = motion }
}

/** Put this on the `ChatBubble` of message [id]. It stays invisible while its words are in the air; if only the outline flies, it shows at once. */
fun Modifier.sendLanding(lift: SendLift, id: Any): Modifier =
    onGloballyPositioned { place -> lift.lifted?.let { if (it.id == id) it.bubble = place.boundsInRoot() } }
        .drawWithContent { if (lift.lifted?.id != id || lift.motion.send == SendEffect.Outline) drawContent() }

/**
 * Draws the flight. Put it last in the chat's root box. It is the finished bubble from the first frame: its own fill, ink
 * and line breaks. It leaves from the place of the text box, never smaller than its words, and narrows on the way.
 * Calm goes straight up; Normal bends 12 dp; Playful takes longer and tilts on the way. The user can choose that only
 * its outline flies, or nothing.
 */
@Composable
fun SendLiftLayer(lift: SendLift, modifier: Modifier = Modifier, style: TextStyle = AppTheme.type.bubble) {
    val lifted = lift.lifted ?: return
    val motion = AppTheme.motion
    val spec = AppTheme.spec
    val shape = AppTheme.shapes.bubble(mine = true, tail = true)
    val measurer = rememberTextMeasurer()
    val density = rememberTextDensity()
    val go = remember(lifted) { Animatable(0f) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(lifted, motion) {
        // The bubble comes within a frame or two. If it does not, the message simply shows.
        var frames = 0
        while (motion.full && lifted.bubble == null && frames++ < 4) withFrameNanos { }
        if (motion.full && lifted.bubble != null) {
            go.animateTo(1f, motion.tween(if (motion.playful) 520 else if (motion.lively) 350 else 240, easing = Curves.Morph))
        }
        if (lift.lifted === lifted) lift.lifted = null
    }
    val width by remember(lifted) { derivedStateOf { lifted.bubble?.width } }
    val inset = if (spec.bubble == BubbleShape.Cloud) 3.dp else 0.dp
    val look = bubbleColors(mine = true, waiting = false)
    Spacer(
        modifier.fillMaxSize().clearAndSetSemantics { }.onGloballyPositioned { origin = it.positionInRoot() }.drawWithCache {
            val pad = Offset((12.dp + inset).toPx(), (8.dp + inset).toPx())
            // Without a bubble nothing is drawn: the box is empty already, and new words may stand in it.
            val room = (width ?: return@drawWithCache onDrawBehind { }) - 2 * pad.x
            val text = measurer.measure(lifted.text, style, constraints = Constraints(maxWidth = room.toInt().coerceAtLeast(1) + 1), density = density)
            onDrawBehind draw@{
                val to = lifted.bubble ?: return@draw
                val p = go.value
                val hollow = motion.send == SendEffect.Outline
                val middle = sin(p * PI).toFloat()
                val side = if (layoutDirection == LayoutDirection.Rtl) -1f else 1f
                val bend = Offset(if (motion.lively) 12.dp.toPx() * middle * side else 0f, if (motion.playful) -14.dp.toPx() * middle else 0f)
                val from = lifted.box.roomFor(to.size, side > 0)
                val textFrom = Offset(
                    lifted.textAt.x.coerceAtMost(from.right - pad.x - text.size.width).coerceAtLeast(from.left + pad.x),
                    lifted.textAt.y.coerceAtMost(from.bottom - pad.y - text.size.height).coerceAtLeast(from.top + pad.y),
                )
                val box = lerp(from, to, p).translate(bend - origin)
                val outline = shape.createOutline(box.size, layoutDirection, this)
                // The bare outline goes behind the bubble that is already there, not over its words.
                val behind = if (hollow) Path().apply { addOutline(shape.createOutline(to.size, layoutDirection, this@draw)); translate(to.topLeft - origin) } else null
                withTransform({
                    if (behind != null) clipPath(behind, ClipOp.Difference)
                    if (motion.playful) rotate(-2f * middle * side, box.center)
                }) {
                    translate(box.left, box.top) {
                        if (hollow) return@translate drawOutline(outline, look.fill, ((1f - p) * 3f).coerceAtMost(1f), Stroke(2.dp.toPx()))
                        drawOutline(outline, look.fill)
                        if (look.edge.alpha > 0f) drawOutline(outline, look.edge, style = Stroke(1.5.dp.toPx()))
                        val at = lerp(textFrom, to.topLeft + pad, p) + bend - origin - box.topLeft
                        clipPath(Path().apply { addOutline(outline) }) { drawText(text, look.ink, at) }
                    }
                }
            }
        },
    )
}

/** The text box, but at least as large as the bubble: it grows up from its lower edge, so no line of the words is cut. */
private fun Rect.roomFor(bubble: Size, ltr: Boolean): Rect {
    val w = maxOf(width, bubble.width)
    val x = if (ltr) left else right - w
    return Rect(x, bottom - maxOf(height, bubble.height), x + w, bottom)
}

/** The arrow of the send button leaves with each [sent] while a new one comes from below. Calm: it stays. */
@Composable
fun Modifier.sendsOff(sent: Any?): Modifier {
    val motion = AppTheme.motion
    if (!motion.lively) return this
    val run = rememberMoment(sent) { it.tween(if (it.playful) 460 else 320, easing = LinearEasing) }
    val old = rememberGraphicsLayer()
    val new = rememberGraphicsLayer()
    return drawWithContent {
        val t = run.value
        if (t >= 1f) return@drawWithContent drawContent()
        val far = (if (motion.playful) 26.dp else 20.dp).toPx()
        val side = if (layoutDirection == LayoutDirection.Rtl) -1f else 1f
        fun arrow(layer: GraphicsLayer, away: Float) {
            layer.record { this@drawWithContent.drawContent() }
            layer.alpha = (1f - away * away).coerceIn(0f, 1f)
            translate(far * away * side, -far * 0.5f * away) { drawLayer(layer) }
        }
        // They pass each other: the button is never empty.
        arrow(old, Curves.Pocket.transform((t / 0.55f).coerceAtMost(1f)))
        arrow(new, Curves.House.transform(((t - 0.15f) / 0.85f).coerceIn(0f, 1f)) - 1f)
    }
}
