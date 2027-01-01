package com.dhananjaytech.messages.design.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.theme.AppTheme

/** The drawn chat wallpapers. [key] is what the settings store. */
enum class ChatPattern(val key: String) {
    Dots("dots"), Kolam("kolam"), Lines("lines"), Dusk("dusk"), Hills("hills");

    companion object {
        fun of(key: String?): ChatPattern? = entries.firstOrNull { it.key == key }
    }
}

/** Draws a wallpaper behind the messages, in the accent colour. [strength] runs from 0 to 1. Null draws nothing. */
@Composable
fun Modifier.chatWallpaper(pattern: ChatPattern?, strength: Float = 0.24f): Modifier {
    if (pattern == null || strength <= 0f) return this
    val colors = AppTheme.colors
    val a = strength.coerceAtMost(1f)
    return drawWithCache {
        val w = size.width
        val h = size.height
        // The pattern starts softly under the header.
        fun ink(share: Float) = colors.accent.copy(alpha = a * share).let {
            Brush.verticalGradient(0f to it.copy(alpha = 0f), 1f to it, startY = 0f, endY = 40.dp.toPx())
        }
        val paint: DrawScope.() -> Unit = when (pattern) {
            ChatPattern.Dots -> {
                val dots = grid(w, h, 20.dp.toPx(), 10.dp.toPx())
                val brush = ink(0.7f)
                val dot = 3.dp.toPx();
                { drawPoints(dots, PointMode.Points, brush, dot, StrokeCap.Round) }
            }
            ChatPattern.Kolam -> {
                val pitch = 36.dp.toPx()
                val dots = grid(w, h, pitch, pitch / 2)
                val rings = Path().apply { grid(w, h, pitch, 0f).forEach { addOval(Rect(it, 12.dp.toPx())) } }
                val full = ink(1f)
                val soft = ink(0.6f)
                val dot = 3.4.dp.toPx()
                val line = Stroke(1.dp.toPx());
                {
                    drawPoints(dots, PointMode.Points, full, dot, StrokeCap.Round)
                    drawPath(rings, soft, style = line)
                }
            }
            ChatPattern.Lines -> {
                val step = 14.dp.toPx() * 1.4142f
                val lines = buildList {
                    var x = 0f
                    while (x < w + h) {
                        add(Offset(x, 0f))
                        add(Offset(x - h, h))
                        x += step
                    }
                }
                val brush = ink(0.45f)
                val line = 1.2.dp.toPx();
                { drawPoints(lines, PointMode.Lines, brush, line) }
            }
            ChatPattern.Dusk -> {
                val sky = Brush.verticalGradient(0f to Color(0xFFE8798A), 0.6f to Color(0xFFF7C27A), 1f to Color(0x00F7C27A));
                { drawRect(sky, alpha = a) }
            }
            ChatPattern.Hills -> {
                val sky = Brush.verticalGradient(listOf(Color(0xFFBFE0EF), Color(0xFFF7E3C6)));
                {
                    drawRect(sky, alpha = a)
                    hill(Color(0xFF4C9A83).copy(alpha = a), Offset(w * 0.9f, h * 1.04f), Size(w * 0.9f, h * 0.46f))
                    hill(Color(0xFF2F7D6B).copy(alpha = a), Offset(w * 0.2f, h), Size(w * 0.9f, h * 0.40f))
                }
            }
        }
        onDrawBehind { clipRect { paint() } }
    }
}

private fun grid(w: Float, h: Float, pitch: Float, from: Float): List<Offset> = buildList {
    var y = from
    while (y < h + pitch) {
        var x = from
        while (x < w + pitch) {
            add(Offset(x, y))
            x += pitch
        }
        y += pitch
    }
}

private fun DrawScope.hill(color: Color, centre: Offset, reach: Size) {
    withTransform({ scale(1f, reach.height / reach.width, centre) }) { drawCircle(color, reach.width * 0.71f, centre) }
}
