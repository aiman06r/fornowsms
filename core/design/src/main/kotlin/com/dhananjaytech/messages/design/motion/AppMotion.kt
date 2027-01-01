package com.dhananjaytech.messages.design.motion

import android.animation.ValueAnimator
import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring as springSpec
import androidx.compose.animation.core.tween as tweenSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import com.dhananjaytech.messages.design.theme.ChangeHighlights
import com.dhananjaytech.messages.design.theme.MotionLevel
import com.dhananjaytech.messages.design.theme.MotionPart
import com.dhananjaytech.messages.design.theme.Playfulness
import com.dhananjaytech.messages.design.theme.SendEffect
import kotlin.math.roundToInt

/** The house curves of docs/build/MOTION.md, by letter. */
object Curves {
    /** Leaves quickly, lands softly. */
    val House: Easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)

    /** Shared elements that grow from one place to another. */
    val Morph: Easing = CubicBezierEasing(0.20f, 0.80f, 0.20f, 1f)

    /** A short squash and release. */
    val Beat: Easing = CubicBezierEasing(0.40f, 0f, 0.20f, 1f)

    /** Something slipping into a pocket. */
    val Pocket: Easing = CubicBezierEasing(0.50f, 0f, 0.30f, 1f)

    /** A bar that fills or a picture that settles. */
    val Fill: Easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
}

/** The named springs of docs/build/MOTION.md. */
enum class Springs(internal val damping: Float, internal val stiffness: Float) {
    Press(1f, 503.55f),
    Settle(1f, 246.74f),
    Flick(0.80f, 246.74f),
    /** A row that the finger let go: home in a quarter of a second, without a bounce. */
    Return(1f, 1100f),
    Sheet(0.80f, 438.65f),
    Card(0.90f, 170f),
    Pop(0.70f, 157.9f),
    Indicator(1f, 1500f),
    LensFollowLead(1f, 1800f),
    LensFollowTrail(1f, 900f),
    LensLandLead(0.90f, 520f),
    LensLandTrail(0.95f, 340f),
    LensLift(0.90f, 380f),
}

/**
 * How things move now. [level] is Off when the phone's own animations are off, whatever the user chose.
 *
 * Use [spring] and [tween] for anything that travels or changes size, and [fade] for alpha and colour:
 * in Reduced the first two jump to the end and only the fade stays.
 */
@Immutable
data class AppMotion(
    val level: MotionLevel, val speed: Float, val play: Playfulness = Playfulness.Normal, val still: Set<MotionPart> = emptySet(),
    val send: SendEffect = SendEffect.Bubble, val highlights: ChangeHighlights = ChangeHighlights.All,
) {
    /** How this [part] moves: the user can switch single parts off. Celebration then is Calm, the others are Reduced. */
    fun of(part: MotionPart): AppMotion = when {
        part !in still || !full -> this
        part == MotionPart.Celebration -> copy(play = Playfulness.Calm)
        else -> copy(level = MotionLevel.Reduced)
    }

    /** Travel, springs and one-off effects may play. */
    val full: Boolean get() = level == MotionLevel.Full

    /** Rings, bounces and stamps may play. */
    val lively: Boolean get() = full && play != Playfulness.Calm

    /** Confetti may fly. */
    val playful: Boolean get() = full && play == Playfulness.Playful

    /** The short mark of a change may play. [editing]: the user makes the change, such as an undo or a new time. */
    fun marks(editing: Boolean): Boolean = full && (highlights == ChangeHighlights.All || editing && highlights == ChangeHighlights.WhileEditing)

    /** Nothing at all may animate. */
    val off: Boolean get() = level == MotionLevel.Off

    fun millis(base: Int): Int = (base / speed).roundToInt()

    fun <T> spring(kind: Springs, threshold: T? = null): FiniteAnimationSpec<T> =
        if (full) springSpec(kind.damping, kind.stiffness * speed * speed, threshold) else snap()

    fun <T> tween(millis: Int = Standard, delay: Int = 0, easing: Easing = Curves.House): FiniteAnimationSpec<T> =
        if (full) tweenSpec(millis(millis), millis(delay), easing) else snap()

    /** Alpha and colour. Reduced keeps a short linear fade. */
    fun <T> fade(millis: Int = Quick, delay: Int = 0): FiniteAnimationSpec<T> = when (level) {
        MotionLevel.Full -> tweenSpec(millis(millis), millis(delay), LinearEasing)
        MotionLevel.Reduced -> tweenSpec(millis(100), 0, LinearEasing)
        MotionLevel.Off -> snap()
    }

    companion object {
        const val Quick = 180
        const val Standard = 240
        const val Slow = 300
    }
}

/** Everything inside moves as the user set it for this [part]. */
@Composable
fun MotionOf(part: MotionPart, content: @Composable () -> Unit) {
    val motion = LocalMotion.current
    CompositionLocalProvider(LocalMotion provides remember(motion, part) { motion.of(part) }, content = content)
}

val LocalMotion = staticCompositionLocalOf { AppMotion(MotionLevel.Full, 1f) }

/** False while the phone's "remove animations" setting is on. Follows changes while on screen. */
@Composable
internal fun phoneAllowsMotion(): Boolean {
    val context = LocalContext.current.applicationContext ?: LocalContext.current
    if (LocalInspectionMode.current) return true
    var allowed by remember { mutableStateOf(animatorsEnabled(context)) }
    DisposableEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                allowed = animatorsEnabled(context)
            }
        }
        context.contentResolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer,
        )
        allowed = animatorsEnabled(context)
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    return allowed
}

private fun animatorsEnabled(context: Context): Boolean =
    ValueAnimator.areAnimatorsEnabled() &&
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
