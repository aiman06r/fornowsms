package com.dhananjaytech.messages.inbox.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.motion.AppMotion
import com.dhananjaytech.messages.design.motion.Curves
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.mixInto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Pulling the list down at its top shows a small envelope that peeks out of a pocket. At the end of the pull its flap
 * opens and a slip looks out. New messages come by themselves, so it loads nothing: it is only a friendly end of the list.
 */
@Stable
internal class Pull(private val scope: CoroutineScope, private val limit: Float, private val motion: AppMotion, private val onOpen: () -> Unit) : NestedScrollConnection {
    /** How far the list has moved down, in pixels. */
    val shift = mutableFloatStateOf(0f)
    private var returning: Job? = null

    /** 1 = the flap of the envelope stands open. */
    val flap = Animatable(0f)
    private val finger get() = shift.floatValue / 0.32f
    private var open = false

    private fun follow(delta: Float) {
        returning?.cancel()
        val out = (shift.floatValue + delta * 0.32f).coerceIn(0f, limit)
        shift.floatValue = out
        if (out >= limit && !open && motion.lively) {
            open = true
            onOpen()
            scope.launch { flap.animateTo(1f, motion.tween(120, easing = Curves.Beat)) }
        } else if (out < limit * 0.8f && open) shut()
    }

    private fun shut() {
        open = false
        scope.launch { flap.animateTo(0f, motion.tween(120)) }
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (available.y >= 0f || finger <= 0f || source != NestedScrollSource.UserInput) return Offset.Zero
        val used = available.y.coerceAtLeast(-finger)
        follow(used)
        return Offset(0f, used)
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (available.y <= 0f || source != NestedScrollSource.UserInput || !motion.full || limit == 0f) return Offset.Zero
        follow(available.y)
        return Offset(0f, available.y)
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (finger <= 0f) return Velocity.Zero
        if (open) shut()
        returning?.cancel()
        // A list that is all the way down can go no further: it turns at once.
        val speed = (available.y * 0.32f).let { if (shift.floatValue >= limit) it.coerceAtMost(0f) else it }
        returning = scope.launch {
            animate(shift.floatValue, 0f, speed, motion.spring(Springs.Flick)) { value, _ ->
                shift.floatValue = value.coerceIn(0f, limit)
            }
        }
        // Upward momentum can still scroll the list. Horizontal motion belongs to the pager.
        return Velocity(0f, available.y.coerceAtLeast(0f))
    }
}

@Composable
internal fun rememberPull(picking: Boolean): Pull {
    val scope = rememberCoroutineScope()
    val motion = AppTheme.motion
    val limit = with(LocalDensity.current) { 32.dp.toPx() }
    val haptics = AppTheme.haptics
    return remember(scope, motion, limit, haptics, picking) { Pull(scope, if (picking) 0f else limit, motion) { haptics.tick() } }
}

/** The envelope behind the list. It draws nothing at rest. */
@Composable
internal fun Pocket(pull: Pull, modifier: Modifier = Modifier) {
    val colors = AppTheme.colors
    Box(
        modifier.padding(top = 2.dp).size(44.dp, 32.dp).clipToBounds().clearAndSetSemantics { }.drawBehind {
            val out = pull.shift.value
            if (out < 1f) return@drawBehind
            val share = (out / size.height).coerceIn(0f, 1f)
            val w = 28.dp.toPx()
            val h = 18.dp.toPx()
            val left = (size.width - w) / 2
            // It rises from the lip of the card under it.
            val top = out - 3.dp.toPx() - h * share
            val line = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            val ink = colors.accentTone.copy(alpha = share)
            val flap = pull.flap.value
            val paper = colors.accent.mixInto(colors.card, 0.16f).copy(alpha = share)
            val inset = 3.dp.toPx()
            val round = CornerRadius(4.dp.toPx())
            val middle = left + w / 2
            fun roof(tip: Float) = Path().apply {
                moveTo(left + inset, top + inset)
                lineTo(middle, tip)
                lineTo(left + w - inset, top + inset)
            }
            // The tip of the flap turns from the middle of the envelope to above its edge.
            val deep = top + h * 0.6f
            val tip = deep - (deep - top + 9.dp.toPx()) * flap
            drawRoundRect(paper, Offset(left, top), Size(w, h), round)
            if (flap > 0f) {
                // Open: the flap stands behind the slip, and the slip behind the front.
                if (tip < top + inset) {
                    drawPath(roof(tip).apply { close() }, paper)
                    drawPath(roof(tip), ink, style = line)
                }
                val at = Offset(left + 2 * inset, top + inset - 8.dp.toPx() * flap)
                val slip = Size(w - 4 * inset, h * 0.6f)
                drawRoundRect(colors.card.copy(alpha = share), at, slip, CornerRadius(1.5.dp.toPx()))
                drawRoundRect(ink, at, slip, CornerRadius(1.5.dp.toPx()), style = Stroke(1.2.dp.toPx()))
                drawLine(ink, Offset(at.x + inset, at.y + 3.dp.toPx()), Offset(at.x + slip.width - inset, at.y + 3.dp.toPx()), 1.2.dp.toPx(), StrokeCap.Round)
                drawPath(
                    Path().apply {
                        moveTo(left, top + inset)
                        lineTo(middle, deep)
                        lineTo(left + w, top + inset)
                        lineTo(left + w, top + h - inset)
                        lineTo(left + w - inset, top + h)
                        lineTo(left + inset, top + h)
                        lineTo(left, top + h - inset)
                        close()
                    },
                    colors.accent.mixInto(colors.card, 0.16f).copy(alpha = share),
                )
            }
            drawPath(roof(deep), ink, style = line)
            // The upper edge opens with the flap.
            clipRect(top = top + if (flap > 0f) inset else -line.width) { drawRoundRect(ink, Offset(left, top), Size(w, h), round, style = line) }
        },
    )
}
