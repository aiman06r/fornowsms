package com.dhananjaytech.messages.design.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.MutableRect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.motion.AppMotion
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.theme.AppColors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal const val Zoom = 0.14f
private const val GrowX = 0.14f
private const val GrowY = 0.08f
private const val TravelLift = 0.45f

/** The edges of the tabs from left to right, in the bar's own pixels. A place on the bar is counted in tabs. */
internal class Slots(private val edges: FloatArray) {
    val count = edges.size - 1

    fun px(place: Float): Float {
        val i = floor(place).toInt().coerceIn(0, count - 1)
        return edges[i] + (edges[i + 1] - edges[i]) * (place - i)
    }

    fun place(px: Float): Float {
        var i = 0
        while (i < count - 1 && px >= edges[i + 1]) i++
        return i + (px - edges[i]) / (edges[i + 1] - edges[i])
    }

    companion object {
        /** [widths] from left to right, stretched to fill [total] from [start] on. */
        fun of(widths: FloatArray, start: Float, total: Float): Slots {
            val scale = total / widths.sum()
            val edges = FloatArray(widths.size + 1)
            edges[0] = start
            for (i in widths.indices) edges[i + 1] = edges[i] + widths[i] * scale
            return Slots(edges)
        }
    }
}

/**
 * The lens's two edges and the trip it is on. Everything is counted in tabs, so a bar that changes its width, or has
 * tabs of unequal width, carries its lens along. Read only while drawing.
 */
internal class LensMotion {
    private val left = Animatable(0f)
    private val right = Animatable(1f)
    private var ready by mutableStateOf(false)
    private var from = 0f
    private var to = 0f
    private var key = 0
    private var rest = 0.5f
    private var last = 0f
    private var forward = true
    private val box = MutableRect(0f, 0f, 0f, 0f)

    /** Until the first trip, and after a change of the number or side of the tabs, the lens stands at its tab. */
    fun place(count: Int, rtl: Boolean, centre: Float) {
        val now = if (rtl) -count else count
        if (key != now) {
            key = now
            ready = false
        }
        rest = centre
    }

    private fun l() = if (ready) left.value else rest - 0.5f
    private fun r() = if (ready) right.value else rest + 0.5f
    private fun middle() = (l() + r()) / 2

    /** The lift of the lens: under a finger, or halfway through a trip. */
    fun lift(held: Float): Float = maxOf(held, travel(middle())).coerceAtMost(1.05f)

    private fun travel(at: Float): Float {
        val distance = to - from
        if (!ready || abs(distance) < 0.02f) return 0f
        val lift = TravelLift * sin(PI.toFloat() * ((at - from) / distance).coerceIn(0f, 1f))
        return if (lift < 0.01f) 0f else lift
    }

    suspend fun go(scope: CoroutineScope, target: Float, following: Boolean, motion: AppMotion) {
        val l = target - 0.5f
        val r = target + 0.5f
        if (!ready || !motion.full) {
            left.snapTo(l)
            right.snapTo(r)
            from = target
            to = target
            last = target
            ready = true
            return
        }
        val at = middle()
        if (following) {
            from = at
            to = at
        } else {
            // A second tap on the way carries on from the lift that the lens already has.
            val ratio = (travel(at) / TravelLift).coerceIn(0f, 1f)
            val share = (asin(ratio) / PI.toFloat()).coerceAtMost(0.49f)
            from = if (ratio <= 0f) at else (at - share * target) / (1f - share)
            to = target
        }
        val lead = if (following) Springs.LensFollowLead else Springs.LensLandLead
        val trail = if (following) Springs.LensFollowTrail else Springs.LensLandTrail
        // Under a finger the side that leads changes when the finger turns, also while the lens is still behind it.
        val before = if (following) last else at
        if (target != before) forward = target > before
        last = target
        scope.launch { left.animateTo(l, motion.spring(if (forward) trail else lead, 0.001f)) }
        scope.launch { right.animateTo(r, motion.spring(if (forward) lead else trail, 0.001f)) }
    }

    /** The lens in the bar's own pixels, grown by [lift]. The same rectangle is used again on the next call. */
    fun bounds(slots: Slots, barHeight: Float, inset: Float, lift: Float): MutableRect {
        // A spring may pass its place; the lens then gets a little narrower at the end of the bar instead of leaving it.
        val l = slots.px(l().coerceIn(0f, slots.count - 0.1f))
        val r = slots.px(r().coerceIn(0.1f, slots.count.toFloat()))
        val half = ((r - l) / 2).coerceAtLeast(1f) * (1f + GrowX * lift)
        val h = (barHeight - 2 * inset) * (1f + GrowY * lift) / 2
        val x = (l + r) / 2
        box.set(x - half, barHeight / 2 - h, x + half, barHeight / 2 + h)
        return box
    }
}

/**
 * Where the tabs show in the accent. At rest it has fuller corners than the lens and a little more room, so a long
 * label is never in two colours.
 */
internal fun DrawScope.litPath(path: Path, lens: LensMotion, slots: Slots, held: Float, inset: Float): Path {
    val lift = lens.lift(held)
    val r = lens.bounds(slots, size.height, inset, lift)
    val calm = (1f - 4f * lift).coerceIn(0f, 1f)
    val room = 3.dp.toPx() * calm
    val round = r.height / 2 + (min(r.height / 2, 10.dp.toPx()) - r.height / 2) * calm
    path.rewind()
    path.addRoundRect(RoundRect(r.left - room, r.top, r.right + room, r.bottom, CornerRadius(round)))
    return path
}

internal fun DrawScope.drawLens(lens: LensMotion, slots: Slots, held: Float, inset: Float, colors: AppColors, shaded: Boolean, glass: Boolean) {
    val q = lens.lift(held).coerceIn(0f, 1f)
    val r = lens.bounds(slots, size.height, inset, q)
    val topLeft = Offset(r.left, r.top)
    val area = Size(r.width, r.height)
    val round = CornerRadius(r.height / 2)
    val line = 1.dp.toPx()
    val inner = Size(r.width - line, r.height - line)
    val at = Offset(r.left + line / 2, r.top + line / 2)
    if (!glass) {
        drawRoundRect(colors.accentSoft, topLeft, area, round)
        return
    }
    val clear = if (shaded) 1f - 0.6f * q else 1f
    if (colors.isDark) {
        drawRoundRect(Color.White.copy(alpha = (0.09f + 0.03f * q) * clear), topLeft, area, round)
        drawRoundRect(
            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.20f + 0.40f * q), Color.White.copy(alpha = 0.06f + 0.14f * q)), r.top, r.bottom),
            at, inner, round, style = Stroke(line),
        )
    } else {
        drawRoundRect(colors.ink.copy(alpha = 0.07f * clear), topLeft, area, round)
        drawRoundRect(Color.White.copy(alpha = 0.45f + 0.35f * q), at, inner, round, style = Stroke(line))
    }
    if (q > 0f && !shaded) {
        // Without the shader the catch of light is painted: strong at the top left, faint at the bottom right.
        val top = if (colors.isDark) 0.30f else 0.70f
        drawRoundRect(
            Brush.radialGradient(listOf(Color.White.copy(alpha = top * q), Color.Transparent), Offset(r.left + r.width * 0.22f, r.top), r.width * 0.5f),
            topLeft, area, round,
        )
        drawRoundRect(
            Brush.radialGradient(listOf(Color.White.copy(alpha = top * 0.55f * q), Color.Transparent), Offset(r.left + r.width * 0.84f, r.bottom), r.width * 0.42f),
            topLeft, area, round,
        )
    }
}
