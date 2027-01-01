package com.dhananjaytech.messages.design.motion

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateTo
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.Playfulness
import kotlin.math.abs
import kotlin.math.roundToInt

/** Where a throw ends: it runs 0.18 s of its speed further, [most] slots at the most, and stops on a whole slot. */
fun slotAfter(position: Float, velocity: Float, pitch: Float, most: Int = 7): Float {
    val run = (velocity * 0.18f).coerceIn(-most * pitch, most * pitch)
    val from = (position / pitch).roundToInt()
    return ((position + run) / pitch).roundToInt().coerceIn(from - most, from + most) * pitch
}

/**
 * The throw of a strip of days or months: it always lands on a slot and a finger can stop it at any moment. [position]
 * is how far the strip is scrolled, [landing] where a throw from there ends, for example [slotAfter]. Calm glides in,
 * Normal has a small bounce, Playful a bigger one. Reduced goes to the slot at once; Off leaves the strip alone.
 */
@Composable
fun rememberSlotFling(position: () -> Float, landing: (position: Float, velocity: Float) -> Float): FlingBehavior {
    val motion = AppTheme.motion
    val latestPosition by rememberUpdatedState(position)
    val latestLanding by rememberUpdatedState(landing)
    return remember(motion) { SlotFling({ latestPosition() }, { at, speed -> latestLanding(at, speed) }, motion) }
}

private class SlotFling(private val position: () -> Float, private val landing: (Float, Float) -> Float, private val motion: AppMotion) : FlingBehavior {
    override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
        if (motion.off) return 0f
        val start = position()
        val distance = landing(start, if (motion.full) initialVelocity else 0f) - start
        if (abs(distance) < 0.5f) return 0f
        if (!motion.full) {
            scrollBy(distance)
            return 0f
        }
        val spring = when (motion.play) {
            Playfulness.Calm -> Springs.Settle
            Playfulness.Normal -> Springs.Flick
            Playfulness.Playful -> Springs.Pop
        }
        var last = 0f
        var left = 0f
        AnimationState(0f, initialVelocity).animateTo(distance, motion.spring(spring, 0.5f)) {
            val step = value - last
            val used = scrollBy(step)
            last = value
            left = velocity
            // The end of the strip.
            if (abs(step - used) > 0.5f) cancelAnimation()
        }
        return if (last == distance) 0f else left
    }
}
