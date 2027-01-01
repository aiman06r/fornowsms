package com.dhananjaytech.messages.chat.common

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.dhananjaytech.messages.design.theme.AppTheme

/**
 * A small mark that draws itself once and then stays (docs/build/MOTION_IDEAS.md, part B). Read it only while drawing.
 * Calm fades the finished mark in; with less or no motion it is simply there.
 */
@Stable
internal class Cue(private val run: Animatable<Float, AnimationVector1D>, private val draws: Boolean) {
    val alpha: Float get() = if (draws) 1f else run.value

    /** A size with its values at 0, 30, 60 and 100% of the time. */
    fun size(start: Float, third: Float, most: Float, end: Float): Float {
        if (!draws) return end
        val t = run.value
        return when {
            t < 0.3f -> start + (third - start) * t / 0.3f
            t < 0.6f -> third + (most - third) * (t - 0.3f) / 0.3f
            else -> most + (end - most) * (t - 0.6f) / 0.4f
        }
    }
}

/**
 * Plays when [on] becomes true, or for the first time with it; not again after a rotation. A new [key] starts over.
 * [editing]: the user makes the change. Where the user wants no highlights the finished mark is simply there.
 */
@Composable
internal fun rememberCue(on: Boolean, millis: Int, editing: Boolean, key: Any? = Unit): Cue {
    val motion = AppTheme.motion
    val plays = motion.marks(editing)
    var seen by rememberSaveable(key) { mutableStateOf(false) }
    val run = remember(key) { Animatable(if (on && (seen || !plays)) 1f else 0f) }
    LaunchedEffect(key, on) {
        seen = on
        if (on && plays) run.animateTo(1f, motion.tween(if (motion.lively) millis else 100, easing = LinearEasing)) else run.snapTo(if (on) 1f else 0f)
    }
    return remember(run, motion.lively) { Cue(run, motion.lively) }
}
