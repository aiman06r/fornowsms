package com.dhananjaytech.messages.design.component

import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/**
 * A short label in a narrow place. Words of the Indian languages are long: before one is cut or broken in the middle,
 * the text gets smaller, down to three quarters. Latin letters stay as they are.
 */
@Composable
fun WholeWords(text: String, style: TextStyle, color: () -> Color, modifier: Modifier = Modifier, maxLines: Int = 1) {
    val long = remember(text) { text.any { it > '\u024F' } }
    BasicText(
        // One line keeps its height when it gets smaller, so what stands under it does not move.
        text, modifier, if (long && maxLines == 1 && style.lineHeight.isEm) style.copy(lineHeight = style.fontSize * style.lineHeight.value) else style,
        maxLines = maxLines, overflow = TextOverflow.Ellipsis, color = ColorProducer(color),
        autoSize = remember(long, style.fontSize, maxLines) { if (long) WordFit(style.fontSize, maxLines) else null },
    )
}

private data class WordFit(val full: TextUnit, val maxLines: Int) : TextAutoSize {
    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit {
        var size = full.value
        while (size > full.value * 0.75f && !fits(constraints, text, size.sp)) size -= 0.5f
        return size.sp
    }

    private fun TextAutoSizeLayoutScope.fits(constraints: Constraints, text: AnnotatedString, size: TextUnit): Boolean {
        val layout = performLayout(constraints, text, size)
        if (layout.hasVisualOverflow || layout.lineCount > maxLines || layout.isLineEllipsized(layout.lineCount - 1)) return false
        return (0 until layout.lineCount - 1).all { line -> text[layout.getLineEnd(line) - 1].let { it.isWhitespace() || it == '-' } }
    }
}
