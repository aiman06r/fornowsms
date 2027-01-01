package com.dhananjaytech.messages.plan.common

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import com.dhananjaytech.messages.design.text.rememberTextDensity
import com.dhananjaytech.messages.design.theme.AppTheme

/**
 * Android breaks a word that is wider than its line anywhere: "Appointme-nt". Here the text gets smaller until its
 * longest word fits, or all of it with [oneLine]. Only texts with a long word are measured. Not inside a parent that asks for intrinsic sizes.
 */
@Composable
internal fun WholeWords(text: AnnotatedString, style: TextStyle, modifier: Modifier = Modifier, oneLine: Boolean = false, content: @Composable (TextStyle) -> Unit) {
    val short = if (AppTheme.bigText) 6 else 8
    if (!oneLine && remember(text, short) { text.text.split(' ', '\n').none { it.length > short } }) return Box(modifier) { content(style) }
    val density = rememberTextDensity()
    val measurer = rememberTextMeasurer(0)
    BoxWithConstraints(modifier) {
        val room = constraints.maxWidth
        content(
            remember(text, style, density, room, oneLine) {
                val widest = measurer.measure(text, style, density = density).multiParagraph.let { if (oneLine) it.maxIntrinsicWidth else it.minIntrinsicWidth }
                if (widest <= room) style
                else with(density) {
                    // A pixel is kept free for rounding.
                    val part = ((room - 1) / widest).coerceAtLeast(0.4f)
                    // Through pixels: large sp do not grow in step with small ones.
                    style.copy(
                        fontSize = (style.fontSize.toPx() * part).toSp(),
                        lineHeight = if (style.lineHeight.isSp) (style.lineHeight.toPx() * part).toSp() else style.lineHeight,
                    )
                }
            },
        )
    }
}

@Composable
internal fun WholeWords(text: String, style: TextStyle, modifier: Modifier = Modifier, oneLine: Boolean = false, content: @Composable (TextStyle) -> Unit) =
    WholeWords(remember(text) { AnnotatedString(text) }, style, modifier, oneLine, content)
