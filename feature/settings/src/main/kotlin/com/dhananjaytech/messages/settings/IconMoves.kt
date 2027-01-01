package com.dhananjaytech.messages.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.theme.AppTheme
import kotlin.math.PI
import kotlin.math.sin

/** The one small movement of a tile when Settings opens, as the thing itself would move. */
internal enum class IconMove {
    /** A bell on its hook. */
    SWING,
    /** The shackle of a lock that falls shut. */
    CLOSE,
    /** Something that goes off and comes back. */
    SLIDE,
    /** A globe or a brush. */
    TURN,
    /** Everything else. */
    NOD,
}

/** How far a movement is at time [p] from 0 to 1: it starts and ends at rest, and each swing is smaller. */
internal fun swing(p: Float, swings: Float): Float = (1f - p) * sin(p * swings * 2f * PI.toFloat())

/** Plays once when [play] is true at the first frame, [index] beats after the card came in. Only Normal and Playful have it. */
@Composable
internal fun Modifier.movesOnce(move: IconMove, index: Int, play: Boolean): Modifier {
    val motion = AppTheme.motion
    val plays = remember { play && motion.lively }
    if (!plays) return this
    val time = remember { Animatable(0f) }
    LaunchedEffect(Unit) { time.animateTo(1f, motion.tween(480, delay = 160 + 40 * index, easing = LinearEasing)) }
    return graphicsLayer {
        val p = time.value
        if (p == 0f || p == 1f) return@graphicsLayer
        when (move) {
            IconMove.SWING -> { transformOrigin = TransformOrigin(0.5f, 0f); rotationZ = 14f * swing(p, 2f) }
            IconMove.CLOSE -> { translationY = -4.dp.toPx() * swing(p, 1f).coerceAtLeast(0f); scaleY = 1f + 0.12f * swing(p, 1f) }
            IconMove.SLIDE -> translationX = 5.dp.toPx() * swing(p, 1f)
            IconMove.TURN -> rotationZ = 18f * swing(p, 1f)
            IconMove.NOD -> { scaleX = 1f + 0.1f * swing(p, 1f); scaleY = scaleX }
        }
    }
}
