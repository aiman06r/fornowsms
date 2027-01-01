package com.dhananjaytech.messages.design.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.MotionPart
import kotlinx.coroutines.delay
import kotlin.math.acos
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

// One-off effects. Each plays once when its trigger changes and never for the value it first appears with, so
// scrolling, rotation and recomposition replay nothing. In Reduced and Off nothing moves and nothing is drawn.

/** 1 at rest; runs 0 to 1 each time [trigger] changes while motion is Full. */
@Composable
fun rememberMoment(trigger: Any?, delayMillis: Int = 0, plays: Boolean = true, spec: (AppMotion) -> AnimationSpec<Float>): State<Float> {
    val progress = remember { Animatable(1f) }
    val motion = AppTheme.motion
    var seen by remember { mutableStateOf(trigger) }
    LaunchedEffect(trigger, motion.full) {
        val fresh = trigger != seen
        seen = trigger
        if (!motion.full) progress.snapTo(1f)
        if (!fresh || !motion.full || !plays) return@LaunchedEffect
        progress.snapTo(1f)
        if (delayMillis > 0) delay(motion.millis(delayMillis).toLong())
        progress.snapTo(0f)
        progress.animateTo(1f, spec(motion))
    }
    return progress.asState()
}

/** A short burst of paper and stars from the edge of its bounds. Normal throws up to 14 bits for 700 ms, Playful the whole confetti for 1200 ms, Calm nothing. */
@Composable
fun ConfettiBurst(
    trigger: Any?,
    modifier: Modifier = Modifier,
    pieces: Int = 22,
    field: Dp = 280.dp,
    delayMillis: Int = 0,
    palette: List<Color> = with(AppTheme.colors) { listOf(accent, Color(0xFFF2B84B), moneyIn, Color(0xFFEC5FB8), Color(0xFF38BDF8)) },
) {
    val motion = AppTheme.motion.of(MotionPart.Celebration)
    if (!motion.lively) return
    val count = if (motion.playful) pieces else pieces.coerceAtMost(14)
    val progress = rememberMoment(trigger, delayMillis) { it.tween(if (it.playful) ConfettiMillis else 700, easing = LinearEasing) }
    Spacer(
        modifier.drawWithCache {
            val star = star(5.dp.toPx())
            val rim = size.minDimension / 2f - 2.dp.toPx()
            val room = field.toPx()
            onDrawBehind {
                val p = progress.value
                if (p < 1f) confetti(p, count, rim, room, palette, star, if (motion.playful) 1f else 0.62f)
            }
        },
    )
}

/**
 * A few bits of paper that jump off something torn or stamped. Normal throws [pieces], Playful twice as many and
 * farther, Calm none. [palette] is the paper's own colour in a few shades.
 */
@Composable
fun PaperBits(
    trigger: Any?,
    modifier: Modifier = Modifier,
    palette: List<Color> = with(AppTheme.colors) { listOf(accent, ticketEnd, Color(0xFFC9BEFF), Color(0xFFE8A13A)) },
    pieces: Int = 14,
    field: Dp = 190.dp,
    delayMillis: Int = 0,
    playfulOnly: Boolean = false,
) {
    val motion = AppTheme.motion.of(MotionPart.Celebration)
    if (!motion.lively || (playfulOnly && !motion.playful)) return
    val count = if (motion.playful) pieces * 2 else pieces
    val progress = rememberMoment(trigger, delayMillis) { it.tween(if (it.playful) ConfettiMillis else 700, easing = LinearEasing) }
    Spacer(
        modifier.drawWithCache {
            val star = star(4.dp.toPx())
            val room = field.toPx() * if (motion.playful) 1.5f else 1f
            onDrawBehind {
                val p = progress.value
                if (p < 1f) confetti(p, count, 0f, room, palette, star, if (motion.playful) 1f else 0.62f)
            }
        },
    )
}

private const val ConfettiMillis = 1200

/** Pieces leave the rim in a ragged burst; the air stops them within 0.15 s, then they sink, flutter and tumble. */
private fun DrawScope.confetti(progress: Float, pieces: Int, rim: Float, field: Float, palette: List<Color>, star: Path, force: Float = 1f) {
    val unit = density.toDouble()
    val time = progress * ConfettiMillis / 1000.0
    val fade = if (progress < 0.6f) 1.0 else ((1.0 - progress) / 0.4).coerceAtLeast(0.0)
    val half = field / 2.0
    for (index in 0 until pieces) {
        val i = index.toDouble()
        val grain = (i * 0.618) % 1.0
        val t = time - 0.05 * grain
        if (t <= 0.0) continue
        val angle = -PI / 2 + (i / pieces - 0.5) * 2.6 + sin(i * 2.1) * 0.25
        val slowed = 0.15 * (1 - exp(-t / 0.15))
        val out = rim + (280 + 140 * grain) * force * slowed * unit
        val flutter = (3 + 3 * grain) * sin(t * (7 + 3 * grain) + i) * (1 - exp(-t / 0.3)) * unit
        val dx = cos(angle) * out + flutter
        val dy = sin(angle) * out + (60 + 45 * grain) * (t - slowed) * unit
        val edge = min(half - abs(dx), half - abs(dy))
        val alpha = fade * (edge / (28 * unit)).coerceIn(0.0, 1.0)
        if (alpha <= 0.0) continue
        val color = palette[index % palette.size].let { it.copy(alpha = it.alpha * alpha.toFloat()) }
        val turn = Math.toDegrees(t * (if (index % 2 == 0) 5 else -4) + i).toFloat()
        withTransform({
            translate(center.x + dx.toFloat(), center.y + dy.toFloat())
            rotate(turn, Offset.Zero)
            if (index % 4 != 0) scale(1f, cos(t * (9 + 4 * grain) + i).toFloat(), Offset.Zero)
        }) {
            if (index % 4 == 0) {
                drawPath(star, color)
            } else {
                val u = density
                drawRoundRect(color, Offset(-2.5f * u, -4.5f * u), Size(5f * u, 9f * u), CornerRadius(1.5f * u))
            }
        }
    }
}

private fun star(radius: Float): Path {
    val pinch = radius * 0.18f
    return Path().apply {
        moveTo(0f, -radius)
        quadraticTo(pinch, -pinch, radius, 0f)
        quadraticTo(pinch, pinch, 0f, radius)
        quadraticTo(-pinch, pinch, -radius, 0f)
        quadraticTo(-pinch, -pinch, 0f, -radius)
        close()
    }
}

/** A ring that swells out from behind its bounds. */
@Composable
fun PulseRing(trigger: Any?, modifier: Modifier = Modifier, color: Color = AppTheme.colors.accent, delayMillis: Int = 0) {
    if (!AppTheme.motion.of(MotionPart.Celebration).lively) return
    val progress = rememberMoment(trigger, delayMillis) { it.tween(620, easing = Curves.Fill) }
    Spacer(
        modifier.drawBehind {
            val p = progress.value
            if (p >= 1f) return@drawBehind
            val swell = 0.86f + 0.8f * p
            val line = (2.4f - 1.4f * p).dp.toPx()
            drawCircle(
                color.copy(alpha = color.alpha * 0.75f * (1f - p) * (1f - p)),
                (size.minDimension / 2f - line / 2f) * swell, style = Stroke(line * swell),
            )
        },
    )
}

/** Squash, spring up with a wobble, settle. For the thing that was just done: a stamp, a tile, a badge. */
@Composable
fun Modifier.celebrate(trigger: Any?): Modifier {
    if (!AppTheme.motion.of(MotionPart.Celebration).lively) return this
    val beat = rememberMoment(trigger) { it.tween(620, easing = LinearEasing) }
    val pose = remember { Pose() }
    return graphicsLayer {
        val t = beat.value
        // A repeat goes on from the pose of the last frame.
        if (t < pose.time) pose.begin()
        pose.time = t
        if (t >= 1f) return@graphicsLayer pose.rest()
        val taken = (t / 0.14f).coerceAtMost(1f)
        val s = when {
            t < 0.14f -> 1f - 0.18f * Curves.Beat.transform(t / 0.14f)
            t < 0.40f -> 0.82f + 0.32f * Curves.Beat.transform((t - 0.14f) / 0.26f)
            else -> {
                val q = (t - 0.40f) / 0.60f
                1f + 0.14f * exp(-4f * q) * cos(q * 9f)
            }
        }
        pose.scale = lerp(pose.fromScale, s, taken)
        pose.turn = if (t < 0.14f) lerp(pose.fromTurn, 0f, taken) else -8f * sin((t - 0.14f) / 0.86f * 2f * PI.toFloat() * 1.25f) * (1f - t)
        scaleX = pose.scale
        scaleY = pose.scale
        rotationZ = pose.turn
    }
}

/** What [celebrate] drew last, and where its present run began. */
private class Pose {
    var time = 1f
    var scale = 1f
    var turn = 0f
    var fromScale = 1f
    var fromTurn = 0f

    fun begin() {
        fromScale = scale
        fromTurn = turn
    }

    fun rest() {
        scale = 1f
        turn = 0f
    }
}

/**
 * Tears a stub off along its start edge while [torn] is true: it swings out about its lower corner and hangs 2 dp away
 * at 1 degree. Calm goes straight there. Put it on the paper only, not on the words and buttons on it: they stay.
 */
@Composable
fun Modifier.tearOff(torn: Boolean): Modifier {
    val motion = AppTheme.motion
    val progress = remember { Animatable(if (torn) 1f else 0f) }
    LaunchedEffect(torn, motion.level) {
        if (torn == (progress.value == 1f) && !progress.isRunning) return@LaunchedEffect
        progress.animateTo(if (torn) 1f else 0f, if (torn && motion.lively) motion.tween(TearOut + TearBack, easing = LinearEasing) else motion.tween(180))
    }
    val swings = motion.lively && torn
    val side = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    return graphicsLayer {
        val p = progress.value
        if (p == 0f) return@graphicsLayer
        transformOrigin = TransformOrigin(if (side > 0) 0f else 1f, 1f)
        translationX = side * (if (swings) swing(p, 4f, 2f) else 2f * p).dp.toPx()
        rotationZ = side * if (swings) swing(p, 3f, 1f) else p
    }
}

private const val TearOut = 120
private const val TearBack = 100

private fun swing(p: Float, far: Float, rest: Float): Float {
    val turn = TearOut / (TearOut + TearBack).toFloat()
    return if (p < turn) far * Curves.Beat.transform(p / turn) else far + (rest - far) * Curves.House.transform(((p - turn) / (1f - turn)).coerceAtMost(1f))
}

/** A value with four fixed frames at 0, 30, 60 and 100% of the time [t], and straight lines between them. */
internal fun fourFrames(t: Float, a: Float, b: Float, c: Float, d: Float): Float = when {
    t < 0.3f -> a + (b - a) * (t / 0.3f).coerceAtLeast(0f)
    t < 0.6f -> b + (c - b) * (t - 0.3f) / 0.3f
    else -> c + (d - c) * ((t - 0.6f) / 0.4f).coerceAtMost(1f)
}

/**
 * Folds its content away like a paper slip when [visible] turns false, and unfolds it when it turns true. The space
 * closes with it. The content leaves the composition once it is folded.
 */
@Composable
fun FoldAway(visible: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val motion = AppTheme.motion
    val open = remember { Animatable(if (visible) 1f else 0f) }
    LaunchedEffect(visible, motion.level) { open.animateTo(if (visible) 1f else 0f, motion.tween(AppMotion.Quick, easing = Curves.House)) }
    val present by remember { androidx.compose.runtime.derivedStateOf { open.value > 0f } }
    if (!present && !visible) return
    androidx.compose.foundation.layout.Box(
        modifier
            // What is folding never lies over the rows that close up under it.
            .drawWithContent { if (open.value >= 1f) drawContent() else clipRect { this@drawWithContent.drawContent() } }
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                val height = (placeable.height * open.value).roundToInt()
                layout(placeable.width, height) { placeable.place(0, 0) }
            }
            .graphicsLayer {
                val p = open.value
                if (p >= 1f) return@graphicsLayer
                // The angle at which the card is exactly as tall as the space that is left.
                rotationX = -Math.toDegrees(acos(p.coerceIn(0f, 1f)).toDouble()).toFloat().coerceAtMost(84f)
                transformOrigin = TransformOrigin(0.5f, 0f)
                cameraDistance = 16f
                alpha = (p * 1.6f).coerceIn(0f, 1f)
            },
    ) { content() }
}

/** Remembers that a list has just appeared, so its first rows may rise in turn. Rows added later do not. */
class Entrance internal constructor(internal val plays: Boolean) {
    internal val started = android.os.SystemClock.uptimeMillis()
}

/** One per screen. Pass [once] false to skip the entrance, for example after a rotation or a shared element. */
@Composable
fun rememberEntrance(once: Boolean = true): Entrance {
    val motion = AppTheme.motion
    return remember { Entrance(once && motion.full) }
}

/** Rises 14 dp into place, a little later for each [index]. Rows past the first ten and late rows are simply there. */
@Composable
fun Modifier.entrance(entrance: Entrance, index: Int): Modifier {
    val motion = AppTheme.motion
    val plays = remember { entrance.plays && index < 10 && android.os.SystemClock.uptimeMillis() - entrance.started < 400 }
    if (!plays) return this
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(motion.millis(index * 28).toLong())
        progress.animateTo(1f, motion.spring(Springs.Card))
    }
    return graphicsLayer {
        val p = progress.value
        if (p == 1f) return@graphicsLayer
        translationY = 14.dp.toPx() * (1f - p)
        // Never fully invisible: the words are there from the first frame.
        alpha = 0.35f + 0.65f * p.coerceIn(0f, 1f)
    }
}
