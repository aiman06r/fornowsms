package com.dhananjaytech.messages.design.theme

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** A round bubble with a small curved tail that leans 6 dp out of its bounds, on the last bubble of a run. */
internal class TailShape(private val mine: Boolean, private val tail: Boolean) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = with(density) {
        val corner = CornerRadius(minOf(18.dp.toPx(), size.minDimension / 2))
        val body = Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero, size), corner)) }
        if (!tail) return Outline.Generic(body)
        val right = mine == (layoutDirection == LayoutDirection.Ltr)
        val unit = 1.dp.toPx()
        fun x(out: Float) = if (right) size.width + out * unit else -out * unit
        fun y(up: Float) = size.height - up * unit
        val beak = Path().apply {
            moveTo(x(0f), y(17f))
            cubicTo(x(0f), y(7f), x(1.5f), y(2.5f), x(6f), y(0f))
            cubicTo(x(0f), y(0.5f), x(-6f), y(1f), x(-11f), y(5f))
            close()
        }
        Outline.Generic(Path.combine(PathOperation.Union, body, beak))
    }

    override fun equals(other: Any?) = other is TailShape && other.mine == mine && other.tail == tail
    override fun hashCode() = (if (mine) 2 else 0) + if (tail) 1 else 0
}

/** A bubble with soft bumps all round. */
internal object CloudShape : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = with(density) {
        val inset = 3.dp.toPx()
        val line = Path().apply {
            addRoundRect(RoundRect(Rect(inset, inset, size.width - inset, size.height - inset), CornerRadius(minOf(16.dp.toPx(), size.minDimension / 2 - inset))), Path.Direction.Clockwise)
        }
        val measure = PathMeasure().apply { setPath(line, true) }
        val bumps = (measure.length / 17.dp.toPx()).roundToInt().coerceAtLeast(6)
        val step = measure.length / bumps
        val rise = 7.dp.toPx()
        val cloud = Path()
        val start = measure.getPosition(0f)
        cloud.moveTo(start.x, start.y)
        for (i in 0 until bumps) {
            val top = measure.getPosition(step * (i + 0.5f))
            val along = measure.getTangent(step * (i + 0.5f))
            val end = measure.getPosition((step * (i + 1)) % measure.length)
            // The path runs clockwise, so outward is to its left.
            cloud.quadraticTo(top.x + along.y * rise, top.y - along.x * rise, end.x, end.y)
        }
        cloud.close()
        Outline.Generic(cloud)
    }
}
