package com.dhananjaytech.messages.design.motion

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import com.dhananjaytech.messages.design.theme.MotionLevel
import com.dhananjaytech.messages.design.theme.MotionPart

/**
 * From one page of the bottom bar to another, for `AnimatedContent`. The new page comes from the side of its tab:
 * [toRight] is true when its tab stands to the right of the old one on the screen.
 */
fun AppMotion.tabTravel(toRight: Boolean): ContentTransform = with(of(MotionPart.Tabs)) {
    val side = if (toRight) 1 else -1
    travel(
        slideInHorizontally(tween(AppMotion.Slow)) { side * it / 10 } + scaleIn(tween(AppMotion.Slow), 0.985f) + fadeIn(tween(AppMotion.Slow)),
        slideOutHorizontally(tween(AppMotion.Slow)) { -side * it / 10 } + fadeOut(fade()),
    )
}

/**
 * Opening a conversation or a detail page. The shared avatar or icon travels. Only one of the two pages fades, the one
 * that comes or goes, over 180 ms; the other stands whole behind it, so the ground never shines through and no moment
 * is empty. The new page rises 12 dp. [back] is the way home: the page sinks.
 */
fun AppMotion.openTravel(back: Boolean = false): ContentTransform {
    // A phone's page is about 75 times 12 dp high; the transition only knows the height of the page.
    fun low(height: Int) = height / 75
    val fades = if (full) tween<Float>(AppMotion.Quick) else fade()
    val size = SizeTransform(clip = false) { _, _ -> tween(AppMotion.Slow) }
    return when {
        off -> ContentTransform(EnterTransition.None, ExitTransition.None, 1f, size)
        back -> ContentTransform(EnterTransition.None, fadeOut(fades) + slideOutVertically(tween(AppMotion.Standard)) { low(it) }, -1f, size)
        // The old page stays as it is until the new one covers it.
        else -> ContentTransform(fadeIn(fades) + slideInVertically(tween(AppMotion.Standard)) { low(it) }, fadeOut(snap(millis(AppMotion.Standard))), 1f, size)
    }
}

/** A small change inside a page, such as Upcoming to Done: 16 dp worth of travel and a fade. */
fun AppMotion.switchTravel(toRight: Boolean): ContentTransform = with(of(MotionPart.Tabs)) {
    val side = if (toRight) 1 else -1
    travel(
        slideInHorizontally(tween(200)) { side * it / 24 } + fadeIn(fade()),
        slideOutHorizontally(tween(200)) { -side * it / 24 } + fadeOut(fade(120)),
    )
}

private fun AppMotion.travel(enter: EnterTransition, exit: ExitTransition): ContentTransform {
    val size = SizeTransform(clip = false) { _, _ -> tween(AppMotion.Slow) }
    return when (level) {
        MotionLevel.Full -> ContentTransform(enter, exit, 1f, size)
        MotionLevel.Reduced -> ContentTransform(fadeIn(fade()), fadeOut(fade()), 1f, size)
        MotionLevel.Off -> ContentTransform(EnterTransition.None, ExitTransition.None, 1f, size)
    }
}
