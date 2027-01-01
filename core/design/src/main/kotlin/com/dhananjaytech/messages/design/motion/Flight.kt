package com.dhananjaytech.messages.design.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.IconRef
import com.dhananjaytech.messages.design.theme.AppTheme
import kotlin.math.min

/**
 * Carries its content along a curve: from the middle of [from] to the middle of [to], [rise] above the higher end,
 * while it straightens from [turn] degrees and shrinks to [endScale]. [progress] is linear time, 0 to 1; the layer eases
 * it. Offsets are in the parent, for the middle of the content. Calm flies straight; Playful higher and with more turn.
 *
 * Draw the back of a pocket, then the slips, then its front, and the slip falls into it.
 */
@Composable
fun Modifier.arcFlight(from: Offset, to: Offset, progress: () -> Float, rise: Dp = 32.dp, turn: Float = 0f, endScale: Float = 0.56f): Modifier {
    val motion = AppTheme.motion
    val more = if (motion.playful) 1.6f else if (motion.lively) 1f else 0f
    return graphicsLayer {
        val u = Curves.Pocket.transform(progress().coerceIn(0f, 1f))
        val v = 1f - u
        val midX = (from.x + to.x) / 2
        val midY = if (more == 0f) (from.y + to.y) / 2 else min(from.y, to.y) - rise.toPx() * more
        translationX = v * v * from.x + 2 * v * u * midX + u * u * to.x - size.width / 2
        translationY = v * v * from.y + 2 * v * u * midY + u * u * to.y - size.height / 2
        val s = 1f - (1f - endScale) * u
        scaleX = s
        scaleY = s
        rotationZ = turn * more * v
    }
}

/**
 * The one that catches: each time [landed] grows, it is pressed down by 4 dp and comes back. For the front of a pocket
 * and for a tab that something flew into. Calm stays still.
 */
@Composable
fun Modifier.catches(landed: Int): Modifier {
    val motion = AppTheme.motion
    if (!motion.lively) return this
    val beat = rememberMoment(landed) { it.tween(200 + if (it.playful) 180 else 0, easing = LinearEasing) }
    val down = 70f / (200 + if (motion.playful) 180 else 0)
    return graphicsLayer {
        val t = beat.value
        if (t >= 1f) return@graphicsLayer
        val press = if (t < down) Curves.Beat.transform(t / down) else {
            val back = (t - down) / (1f - down)
            if (motion.playful) kotlin.math.exp(-3.2f * back) * kotlin.math.cos(back * 8f) * (1f - back) else 1f - Curves.House.transform(back)
        }
        transformOrigin = TransformOrigin(0.5f, 1f)
        translationY = 4.dp.toPx() * press
        scaleY = 1f - 0.04f * press
    }
}

@Immutable
internal class IconFlight(val icon: IconRef, val from: Offset, val to: Offset, val color: Color, val onLand: () -> Unit)

/** Small icons on their way over the whole screen, such as a category icon that flies into its tab. One per screen. */
@Stable
class FlightDeck internal constructor() {
    internal val inAir = mutableStateListOf<IconFlight>()
    internal var motion = AppMotion(com.dhananjaytech.messages.design.theme.MotionLevel.Off, 1f)

    /** From the middle of one thing to the middle of another, both in the root. [onLand] always comes, also without a flight. */
    fun fly(icon: IconRef, from: Offset, to: Offset, color: Color = Color.Unspecified, onLand: () -> Unit = {}) {
        if (motion.full && inAir.size < 6) inAir += IconFlight(icon, from, to, color, onLand) else onLand()
    }
}

@Composable
fun rememberFlightDeck(): FlightDeck {
    val motion = AppTheme.motion
    return remember { FlightDeck() }.also { it.motion = motion }
}

/** Draws the flights of [deck]. Put it last in the root box of the screen. */
@Composable
fun FlightLayer(deck: FlightDeck, modifier: Modifier = Modifier) {
    if (deck.inAir.isEmpty()) return
    var origin by remember { mutableStateOf(Offset.Zero) }
    val motion = AppTheme.motion
    Box(modifier.fillMaxSize().onPlaced { origin = it.positionInRoot() }.clearAndSetSemantics { }) {
        for (flight in deck.inAir) key(flight) {
            val time = remember { Animatable(0f) }
            LaunchedEffect(Unit) {
                try {
                    time.animateTo(1f, motion.tween(260, easing = LinearEasing))
                } finally {
                    deck.inAir.remove(flight)
                    flight.onLand()
                }
            }
            AppIcon(
                flight.icon,
                Modifier.arcFlight(flight.from - origin, flight.to - origin, { time.value }, rise = 24.dp),
                20.dp, flight.color,
            )
        }
    }
}
