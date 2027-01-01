package com.dhananjaytech.messages.design.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.MotionPart
import kotlin.math.PI
import kotlin.math.sin

/** Text with a line drawn through it, from its start, when [struck] turns true. Undo draws the line back. */
@Composable
fun StrikeText(text: String, struck: Boolean, modifier: Modifier = Modifier, style: TextStyle = AppTheme.type.bodyStrong, color: Color = Color.Unspecified, maxLines: Int = 2) {
    val drawn = animateFloatAsState(if (struck) 1f else 0f, AppTheme.motion.tween(if (struck) 340 else 140), label = "strike")
    StrikeText(text, { drawn.value }, modifier, style, color, maxLines)
}

/** The same with a line that somebody else moves: [struck] is 0 to 1. For [FileAway]. */
@Composable
fun StrikeText(text: String, struck: () -> Float, modifier: Modifier = Modifier, style: TextStyle = AppTheme.type.bodyStrong, color: Color = Color.Unspecified, maxLines: Int = 2) {
    val colors = AppTheme.colors
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    BasicText(
        text,
        modifier.drawWithContent {
            drawContent()
            val done = struck()
            val lines = layout ?: return@drawWithContent
            if (done <= 0f) return@drawWithContent
            // One pen: it finishes a line of text before it starts the next.
            var left = 0f
            for (i in 0 until lines.lineCount) left += lines.getLineRight(i) - lines.getLineLeft(i)
            left *= done
            for (i in 0 until lines.lineCount) {
                val from = lines.getLineLeft(i)
                val width = lines.getLineRight(i) - from
                val part = width.coerceAtMost(left)
                if (part <= 0f) break
                val y = lines.getLineBaseline(i) - style.fontSize.toPx() * 0.32f
                val rtl = lines.getParagraphDirection(lines.getLineStart(i)) == ResolvedTextDirection.Rtl
                val start = if (rtl) from + width else from
                drawLine(colors.inkSoft, Offset(start, y), Offset(if (rtl) start - part else start + part, y), 1.5.dp.toPx(), StrokeCap.Round)
                left -= part
            }
        },
        style, { layout = it }, TextOverflow.Ellipsis, maxLines = maxLines, color = ColorProducer { if (color == Color.Unspecified) colors.ink else color },
    )
}

/**
 * One line, smaller when there is no room, whose letters hop one after another each time [trigger] changes to something
 * that [plays], as a code does when it is copied. Calm: they stay.
 */
@Composable
fun HopText(
    text: AnnotatedString, trigger: Any?, modifier: Modifier = Modifier, style: TextStyle = AppTheme.type.ticketCode, color: Color = Color.Unspecified, plays: Boolean = true,
    /** The smallest size as a share of [style]; a text that is still too long ends in dots. */
    least: Float = 0.55f,
) {
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    val letters = text.length.coerceAtLeast(1)
    val run = rememberMoment(trigger, plays = plays && motion.lively) { it.tween(HopStep * (letters - 1) + HopTime, easing = LinearEasing) }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    BasicText(
        text,
        modifier.drawWithContent {
            val t = run.value
            val lines = layout
            if (t >= 1f || lines == null) return@drawWithContent drawContent()
            val now = t * (HopStep * (letters - 1) + HopTime)
            val high = (if (motion.playful) 7.dp else 5.dp).toPx()
            for (i in text.indices) {
                val part = ((now - i * HopStep) / HopTime).coerceIn(0f, 1f)
                val up = high * sin(part * PI.toFloat())
                val box = lines.getBoundingBox(i)
                translate(top = -up) { clipRect(box.left, -size.height, box.right, size.height * 2) { this@drawWithContent.drawContent() } }
            }
        },
        style, { layout = it }, if (least < 0.5f) TextOverflow.Ellipsis else TextOverflow.Clip, softWrap = false, maxLines = 1, color = ColorProducer { if (color == Color.Unspecified) colors.ink else color },
        autoSize = remember(style.fontSize, least) { TextAutoSize.StepBased(style.fontSize * least, style.fontSize, 0.5.sp) },
    )
}

private const val HopStep = 34
private const val HopTime = 260

/**
 * A rubber stamp, such as Paid. It lands when [shown] turns true; if it is there from the start it just stands. It hangs
 * on its end edge while it lands, so it never leaves the card, and it covers what is under it. Calm fades it in.
 */
@Composable
fun Stamp(text: String, shown: Boolean, modifier: Modifier = Modifier, color: Color = Color(0xFF2F8F4E)) {
    val motion = AppTheme.motion.of(MotionPart.Celebration)
    val land = remember { Animatable(if (shown) 1f else 0f) }
    LaunchedEffect(shown, motion.level) {
        if (shown) land.animateTo(1f, motion.stampSpec()) else land.animateTo(0f, motion.fade(140))
    }
    Stamp(text, { land.value }, modifier, color)
}

internal fun AppMotion.stampSpec() = if (lively) tween<Float>(StampHit + StampRest, easing = LinearEasing) else fade()

private const val StampHit = 100
private const val StampRest = 80

/** The same stamp on somebody else's clock: [landed] is 0 to 1. For [FileAway]. */
@Composable
fun Stamp(text: String, landed: () -> Float, modifier: Modifier = Modifier, color: Color = Color(0xFF2F8F4E)) {
    val motion = AppTheme.motion.of(MotionPart.Celebration)
    val colors = AppTheme.colors
    val ink = { colors.tones(color).ink }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(
        modifier
            .graphicsLayer {
                val t = landed()
                val side = if (rtl) -1f else 1f
                transformOrigin = TransformOrigin(if (rtl) 0f else 1f, 0.5f)
                rotationZ = side * RestAngle
                if (!motion.lively) {
                    alpha = t.coerceIn(0f, 1f)
                    return@graphicsLayer
                }
                alpha = if (t > 0f) 1f else 0f
                val hit = StampHit / (StampHit + StampRest).toFloat()
                val fall = Curves.Beat.transform((t / hit).coerceIn(0f, 1f))
                val rest = Curves.House.transform(((t - hit) / (1f - hit)).coerceIn(0f, 1f))
                val s = 1.15f - 0.17f * fall + 0.02f * rest
                scaleX = s
                scaleY = s
                rotationZ = side * (-6f + (RestAngle + 6f) * fall)
            }
            .drawBehind {
                val line = 2.dp.toPx()
                val r = CornerRadius(6.dp.toPx())
                drawRoundRect(colors.card, cornerRadius = r)
                drawRoundRect(ink(), Offset(line / 2, line / 2), Size(size.width - line, size.height - line), r, Stroke(line))
            }
            .padding(horizontal = 9.dp, vertical = 3.dp),
    ) { AppText(text, ink, style = AppTheme.type.stamp, maxLines = 1) }
}

private const val RestAngle = -2f

/**
 * A small mark beside a name that comes when [shown] turns true: the pin drops in, the star [pops]. A mark that is there
 * from the start just stands, and one that goes is gone at once. Reduced fades it in.
 */
@Composable
fun DropMark(shown: Boolean, icon: ImageVector, modifier: Modifier = Modifier, size: Dp = 13.dp, pops: Boolean = false, tint: () -> Color) {
    val motion = AppTheme.motion
    val come = remember { Animatable(if (shown) 1f else 0f) }
    LaunchedEffect(shown) {
        if (!shown) return@LaunchedEffect come.snapTo(0f)
        if (come.value == 1f) return@LaunchedEffect
        if (pops && motion.full) {
            come.animateTo(1.2f, motion.tween(90, easing = Curves.Beat))
            come.animateTo(1f, motion.spring(Springs.Flick))
        } else come.animateTo(1f, if (motion.full) motion.tween(160) else motion.fade())
    }
    if (!shown) return
    AppIcon(
        icon, tint,
        modifier.graphicsLayer {
            val t = come.value
            if (t == 1f) return@graphicsLayer
            if (!motion.full) alpha = t
            else {
                val s = if (pops) t.coerceAtLeast(0f) else 0.8f + 0.2f * t
                scaleX = s
                scaleY = s
                if (!pops) { rotationZ = -18f * (1f - t); alpha = (t * 3f).coerceIn(0f, 1f) }
            }
        },
        size,
    )
}
