package com.dhananjaytech.messages.inbox.row

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.dhananjaytech.messages.design.component.CopyChip
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.theme.AppTheme
import kotlinx.coroutines.delay

/** The chip of the design stands this much out of its line of text. It hangs a little low, clear of the time above it. */
private val Above = 1.dp
private val Below = 5.dp

/** Its corner, and the room of the copy mark at its end. */
private val Corner = 8.dp
private val Mark = 31.dp

/**
 * A code in a row that shows its time: the dashed edge runs out, and an old code is grey with a line through it. It
 * still copies. The clock looks at most sixty times in the life of a code, and only while the row is on the screen.
 */
@Composable
internal fun LiveChip(fact: Fact.Code, shown: String, copied: Boolean, now: () -> Long, /** Its time has run out on the screen. */ onOld: () -> Unit = {}, onCopy: () -> Unit) {
    val until = fact.until
    val clock by rememberUpdatedState(now)
    var time by remember(fact) { mutableLongStateOf(now()) }
    val old = until != null && time >= until
    if (until != null && !old) {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(fact, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    time = clock()
                    val left = until - time
                    if (left <= 0) { onOld(); break }
                    delay(minOf(left, ((until - fact.from) / 60).coerceAtLeast(1_000)))
                }
            }
        }
    }
    val colors = AppTheme.colors
    val left = if (until == null || until <= fact.from) 1f else ((until - time).toFloat() / (until - fact.from)).coerceIn(0f, 1f)
    val color = if (old) TileTint.Grey else fact.color
    val marks = when {
        old -> Modifier.drawWithCache {
            val line = 1.5.dp.toPx()
            val start = 7.dp.toPx()
            val end = size.width - Mark.toPx() + 2.dp.toPx()
            onDrawWithContent {
                drawContent()
                val y = (size.height + Below.toPx() - Above.toPx()) / 2
                fun x(at: Float) = if (layoutDirection == LayoutDirection.Rtl) size.width - at else at
                drawLine(colors.tones(color).ink, Offset(x(start), y), Offset(x(end), y), line, StrokeCap.Round)
            }
        }
        left < 1f && !copied -> Modifier.drawWithCache {
            // The part of the edge whose time is over is painted with the colour of the chip.
            val line = 1.dp.toPx()
            val edge = Path().apply {
                addRoundRect(RoundRect(Rect(line / 2, line / 2 - Above.toPx(), size.width - line / 2, size.height + Below.toPx() - line / 2), CornerRadius(Corner.toPx())))
            }
            val measure = PathMeasure().apply { setPath(edge, false) }
            val gone = Path().also { measure.getSegment(0f, measure.length * (1f - left), it, true) }
            onDrawWithContent {
                drawContent()
                drawPath(gone, colors.tones(color).soft, style = Stroke(line * 1.8f))
            }
        }
        else -> Modifier
    }
    Box(marks) { CopyChip(shown, color, onCopy, copied = copied) }
}
