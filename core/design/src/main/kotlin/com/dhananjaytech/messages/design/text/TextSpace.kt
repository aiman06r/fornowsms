package com.dhananjaytech.messages.design.text

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import kotlin.math.ceil

// Space that is kept free for text. Android makes large text grow less than small text. A text on the screen follows
// that curve for the phone's and the app's text size together, but `LocalDensity` inside `AppTheme` does not: it
// multiplies by the app's text size. So never turn `sp` into `dp` with `LocalDensity`; use these.

/** The density that text is really drawn with. Give it to a text measurer. */
@Composable
fun rememberTextDensity(): Density {
    val now = LocalDensity.current
    return remember(now.density, now.fontScale) { Density(now.density, now.fontScale) }
}

/** The height of a text of [lines] lines in this style, as it is drawn now. */
@Composable
fun TextStyle.linesHeight(lines: Int = 1): Dp =
    // Measured, because a font that is taller than its line height gets some space above and below the text.
    rememberTextSize(remember(lines) { List(lines) { "0" }.joinToString("\n") }, this).height

/** The height of one line without a measurement, for a row that comes in while the list moves. All of `AppTheme.type` have a line height in em. */
@Composable
internal fun TextStyle.oneLine(): Dp {
    val density = rememberTextDensity()
    return remember(density, fontSize, lineHeight) { with(density) { ceil(fontSize.toPx() * lineHeight.value).toDp() } }
}

/** The size that [text] takes when it is drawn now, in at most [maxWidth]. */
@Composable
fun rememberTextSize(text: AnnotatedString, style: TextStyle, maxWidth: Dp = Dp.Infinity, maxLines: Int = Int.MAX_VALUE): DpSize {
    val density = rememberTextDensity()
    val measurer = rememberTextMeasurer(0)
    return remember(measurer, density, text, style, maxWidth, maxLines) {
        with(density) {
            val room = if (maxWidth == Dp.Infinity) Constraints() else Constraints(maxWidth = maxWidth.roundToPx())
            measurer.measure(text, style, maxLines = maxLines, constraints = room, density = density).size.let { DpSize(it.width.toDp(), it.height.toDp()) }
        }
    }
}

@Composable
fun rememberTextSize(text: String, style: TextStyle, maxWidth: Dp = Dp.Infinity, maxLines: Int = Int.MAX_VALUE): DpSize =
    rememberTextSize(remember(text) { AnnotatedString(text) }, style, maxWidth, maxLines)

/** A text size that always looks this high, for letters in a tile that does not grow with the text. */
@Composable
fun Dp.asTextSize(): TextUnit {
    val density = rememberTextDensity()
    return remember(density, this) { with(density) { toSp() } }
}

/** The space of [size] inside a text of [style], for `InlineTextContent`. */
@Composable
fun rememberInlineSpace(size: DpSize, style: TextStyle, align: PlaceholderVerticalAlign = PlaceholderVerticalAlign.TextCenter): Placeholder {
    val density = rememberTextDensity()
    return remember(density, size, style.fontSize, align) {
        with(density) {
            val em = style.fontSize.toPx()
            Placeholder((size.width.toPx() / em).em, (size.height.toPx() / em).em, align)
        }
    }
}
