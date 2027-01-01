@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.dhananjaytech.messages.design.motion

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.MotionPart

private val LocalSharedScope = staticCompositionLocalOf<SharedTransitionScope?> { null }
private val LocalScreenScope = staticCompositionLocalOf<AnimatedVisibilityScope?> { null }

/** Put this once around the navigation host. */
@Composable
fun SharedStage(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    SharedTransitionLayout(modifier) { CompositionLocalProvider(LocalSharedScope provides this, content = content) }
}

/** Put this around the content of each destination, with that destination's own scope. */
@Composable
fun SharedScreen(scope: AnimatedVisibilityScope, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalScreenScope provides scope, content = content)
}

/**
 * Grows from its place on one screen to its place on the next. Use the same [key] on both, for example
 * `"avatar-$threadId"`. A [text] grows from its size in one place to its size in the other, and is never cut on the way.
 * Without a [SharedStage], or when motion is not Full, it does nothing.
 */
@Composable
fun Modifier.shared(key: Any, sameContent: Boolean = true, text: Boolean = false): Modifier {
    val stage = LocalSharedScope.current
    val screen = LocalScreenScope.current
    val motion = AppTheme.motion.of(MotionPart.Opening)
    if (stage == null || screen == null || !motion.full) return this
    return with(stage) {
        val state = rememberSharedContentState(key)
        // The same picture or name is drawn once, by the page that comes. This is no `sharedElement`: that one leaves an
        // empty place for one frame when the way is turned round and ends where it began.
        sharedBounds(
            state, screen,
            enter = fadeIn(if (sameContent) snap() else motion.fade()), exit = fadeOut(if (sameContent) snap() else motion.fade()),
            boundsTransform = { _, _ -> motion.tween(AppMotion.Slow, easing = Curves.Morph) },
            resizeMode = if (text) SharedTransitionScope.ResizeMode.scaleToBounds(ContentScale.FillHeight, Alignment.CenterStart) else SharedTransitionScope.ResizeMode.RemeasureToBounds,
        )
    }
}
