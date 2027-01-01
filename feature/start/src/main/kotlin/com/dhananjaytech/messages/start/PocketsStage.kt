package com.dhananjaytech.messages.start

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isUnspecified
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.capped
import com.dhananjaytech.messages.design.motion.AppMotion
import com.dhananjaytech.messages.design.motion.Curves
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.MotionLevel
import com.dhananjaytech.messages.design.theme.readableOn
import kotlin.math.min
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private const val Flight = 340f
private const val Sink = 90f

/** The last slip leaves at 455, flies 340 and sinks 90; the rest of the second is for the pockets to settle. */
internal const val IntroEnd = 995f

/** When the debit lands in Transactions. From then on the dot before its amount is the pocket's. */
internal val DebitLands = DebitSlip.start + Flight

/**
 * How much of the dot before the Transactions fact shows at [clock]. Normal and Playful hand it over from the flying
 * message when that lands; Calm fades it in over 100 ms; Reduced and Off do without it.
 */
internal fun markShown(clock: Float, motion: AppMotion): Float = when {
    !motion.full -> 0f
    motion.lively -> if (clock >= DebitLands) 1f else 0f
    else -> ((clock - DebitLands) / 100f).coerceIn(0f, 1f)
}

/** The first second: eight raw messages fly into six pockets. Kept outside the page, so a tap anywhere can end it. */
@Stable
internal class PocketsIntro(plays: Boolean, fades: Boolean) {
    val clock = Animatable(if (plays) 0f else IntroEnd)
    val physics = PocketPhysics(WelcomePockets.size, settled = !plays)
    val facts = Animatable(if (fades) 0f else 1f)
    var over by mutableStateOf(!plays)
        private set

    /** Draws the end at once. Safe at any time. */
    suspend fun skip() {
        over = true
        clock.snapTo(IntroEnd)
        physics.settle()
        facts.snapTo(1f)
    }

    /** Runs the flight once. Returns early when [skip] takes over. */
    suspend fun play(motion: AppMotion) {
        if (facts.value < 1f) facts.animateTo(1f, motion.fade())
        if (over) return
        val caught = BooleanArray(Slips.size)
        coroutineScope {
            clock.animateTo(IntroEnd, motion.tween(IntroEnd.toInt(), easing = LinearEasing)) {
                for (i in Slips.indices) {
                    val slip = Slips[i]
                    if (caught[i] || value < slip.start + Flight) continue
                    caught[i] = true
                    launch { physics.land(slip.pocket, 150f, motion) }
                    if (slip.fact) launch { physics.raise(slip.pocket, motion) }
                }
            }
        }
        over = true
    }
}

@Composable
internal fun rememberPocketsIntro(played: Boolean): PocketsIntro {
    val motion = AppTheme.motion
    return remember { PocketsIntro(plays = motion.full && !played, fades = motion.level == MotionLevel.Reduced && !played) }
}

/** Page 1. The pockets are there on the first frame; a tap on one shows its fact again, a pull takes the slip out. */
@Composable
internal fun PocketsStage(intro: PocketsIntro, pull: Boolean, modifier: Modifier = Modifier) {
    val motion = AppTheme.motion
    val haptics = AppTheme.haptics
    LaunchedEffect(intro, motion.level) {
        if (!motion.full) intro.skip() else intro.play(motion)
    }
    val facts = WelcomePockets.map { stringResource(it.fact) }
    val mark = remember(intro, motion) { FactMark(DebitSlip.pocket, WelcomePockets[DebitSlip.pocket].color) { markShown(intro.clock.value, motion) } }
    PocketBoard(
        WelcomePockets, facts, intro.physics, modifier,
        onPeek = { },
        pull = pull,
        factAlpha = { intro.facts.value },
        mark = mark,
        between = { g -> if (!intro.over) FlyingSlips(g, mark) { intro.clock.value } },
    )
}

/**
 * The raw messages on their way. Drawn only: no touch, nothing for TalkBack.
 *
 * The amount of the debit has a green line under it. While that message flies, the line gets short and moves to where
 * the dot before the pocket's fact will stand, so the eye sees which message the amount is from. Calm leaves it out.
 */
@Composable
private fun FlyingSlips(g: PocketGeometry, mark: FactMark, clock: () -> Float) {
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    val density = LocalDensity.current
    val paper = if (colors.isDark) readableOn(colors.background) else colors.card
    val ink = readableOn(paper)
    val width = min(182f * density.density, g.width * 0.52f)
    val height = 86f * density.density
    Slips.forEach { slip ->
        val path = remember(g, slip) { SlipPath(g, slip, width, height) }
        val followed = slip === DebitSlip && motion.lively
        val amount = remember(slip) { AmountPlace() }
        Column(
            Modifier.size(with(density) { width.toDp() }, with(density) { height.toDp() })
                .graphicsLayer { path.pose(this, clock()) }
                .drawBehind {
                    val r = CornerRadius(14.dp.toPx())
                    drawRoundRect(colors.shadow.copy(alpha = 0.16f), Offset(0f, 5.dp.toPx()), size, r)
                    drawRoundRect(paper, cornerRadius = r)
                }
                // The line lies on the paper and under the words: it never strikes a word out on its way to the pocket.
                .drawBehind {
                    val time = clock() - slip.start
                    if (!followed || amount.foot.isUnspecified || time >= Flight) return@drawBehind
                    // Width 36, 24, 4, 4 dp at 0, 30, 60 and 100% of the flight, whatever size the message has by then.
                    val share = (time / Flight).coerceIn(0f, 1f)
                    val scale = path.scale(time)
                    val long = fourFrames(share, 36f, 24f, 4f, 4f).dp.toPx() / scale
                    val thick = (2f + 2f * share).dp.toPx() / scale
                    // The text is placed inside the padding of the message; the line lies clear under the digits and their comma.
                    val start = Offset(12.dp.toPx(), 10.dp.toPx()) + amount.text + amount.foot + Offset(18.dp.toPx(), 4.dp.toPx())
                    val end = path.local(g.markAt(mark.pocket, mark.text) + Offset(0f, RiseFrom * g.unit))
                    // It stays in the gap under the amount while it gets short. Only the dot it has become leaves for the
                    // pocket, in the last part of the flight, so no line ever runs through the words.
                    val leave = ((share - 0.6f) / 0.4f).coerceIn(0f, 1f)
                    val at = lerp(start, end, leave * leave * (3f - 2f * leave))
                    drawRoundRect(mark.color, at - Offset(long / 2f, thick / 2f), Size(long, thick), CornerRadius(thick / 2f))
                }
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .clearAndSetSemantics { },
        ) {
            AppText(stringResource(slip.sender), style = AppTheme.type.section.capped(1f), color = ink, maxLines = 1)
            val text = stringResource(slip.text)
            BasicText(
                text,
                Modifier.onPlaced { amount.text = it.positionInParent() },
                AppTheme.type.meta.capped(1f),
                onTextLayout = { layout ->
                    val digit = text.indexOfFirst { it.isDigit() }
                    if (followed && digit >= 0) amount.foot = Offset(layout.getHorizontalPosition(digit, true), layout.getLineBaseline(layout.getLineForOffset(digit)))
                },
                overflow = TextOverflow.Ellipsis, maxLines = 3, color = { ink.copy(alpha = 0.72f) },
            )
        }
    }
}

/** Where the amount stands in a message, for the line under it. Written by layout, read while drawing. */
private class AmountPlace {
    /** The text's corner inside the padded message. */
    var text = Offset.Zero

    /** The left end of the first digit on its writing line, inside the text. */
    var foot = Offset.Unspecified
}

/** A value with four fixed frames at 0, 30, 60 and 100% of [share], and straight lines between them. */
private fun fourFrames(share: Float, a: Float, b: Float, c: Float, d: Float): Float = when {
    share < 0.3f -> a + (b - a) * share / 0.3f
    share < 0.6f -> b + (c - b) * (share - 0.3f) / 0.3f
    else -> c + (d - c) * (share - 0.6f) / 0.4f
}

/** One slip's way: it lies tilted, arcs to its pocket while it shrinks and straightens, then sinks behind the front. */
private class SlipPath(g: PocketGeometry, private val slip: Slip, private val width: Float, private val height: Float) {
    private val x0 = slip.x * (g.width - width) + width / 2f
    private val y0 = slip.y * (g.height - height).coerceAtLeast(0f) + height / 2f
    private val x2 = g.left(slip.pocket) + g.cellWidth / 2f
    private val y2 = g.top(slip.pocket) + g.lip - EndScale * height / 2f + 4f * g.unit
    private val x1 = (x0 + x2) / 2f
    private val y1 = min(y0, y2) - 32f * g.density.density
    private val sink = EndScale * height + 10f * g.unit

    /** How far along its flight the slip is, 0 to 1, [time] ms after it left. */
    fun progress(time: Float) = Curves.Pocket.transform((time / Flight).coerceIn(0f, 1f))

    fun scale(time: Float) = 1f - (1f - EndScale) * progress(time)

    /** The point [stage] of the stage, in the slip's own pixels at the moment it lands. */
    fun local(stage: Offset) = Offset((stage.x - x2) / EndScale + width / 2f, (stage.y - y2) / EndScale + height / 2f)

    fun pose(layer: GraphicsLayerScope, time: Float) = with(layer) {
        val local = time - slip.start
        var x = x0
        var y = y0
        var size = 1f
        var turn = slip.turn
        when {
            local <= 0f -> Unit
            local < Flight -> {
                val u = Curves.Pocket.transform(local / Flight)
                val v = 1f - u
                x = v * v * x0 + 2f * v * u * x1 + u * u * x2
                y = v * v * y0 + 2f * v * u * y1 + u * u * y2
                size = 1f - (1f - EndScale) * u
                turn = slip.turn * v
            }
            local < Flight + Sink -> {
                val u = (local - Flight) / Sink
                x = x2
                y = y2 + sink * u
                size = EndScale - 0.06f * u
                turn = 0f
            }
            else -> alpha = 0f
        }
        translationX = x - width / 2f
        translationY = y - height / 2f
        scaleX = size
        scaleY = size
        rotationZ = turn
    }

    private companion object {
        const val EndScale = 0.56f
    }
}
