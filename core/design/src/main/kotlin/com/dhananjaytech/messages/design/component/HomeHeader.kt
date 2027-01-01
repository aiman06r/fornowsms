package com.dhananjaytech.messages.design.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.text.asTextSize
import com.dhananjaytech.messages.design.text.rememberTextDensity
import com.dhananjaytech.messages.design.theme.AppTheme

/** So much the names of the SIMs in the header grow with the phone's text size. The title grows more and stays the largest. */
const val HOME_SIM_TEXT = 1.15f

/**
 * The top of Home, also in its small preview: the [title], the [sims] switch and the [search] button. Where there is little room, the SIM names get shorter as
 * long as they can be recognised, then the title gets smaller, and on the narrowest phones the names give the rest.
 * The title is never cut.
 */
@Composable
fun HomeHeader(title: String, sims: (@Composable () -> Unit)?, search: (@Composable () -> Unit)?) {
    val colors = AppTheme.colors
    val style = AppTheme.type.pageTitle.capped(1.3f)
    val measurer = rememberTextMeasurer()
    val density = rememberTextDensity()
    val smallest = style.copy(fontSize = 17.dp.asTextSize())
    val whole = remember(measurer, density, title, style) { measurer.measure(title, style, softWrap = false, maxLines = 1, density = density).size.width + 2 }
    val least = remember(measurer, density, title, smallest) { measurer.measure(title, smallest, softWrap = false, maxLines = 1, density = density).size.width + 2 }
    Layout({
        BasicText(
            title, Modifier.semantics { heading() }, style, maxLines = 1, softWrap = false, color = { colors.ink },
            // In dp: a limit in sp grows with the text, and then the word is cut.
            autoSize = TextAutoSize.StepBased(minFontSize = 9.dp.asTextSize(), maxFontSize = style.fontSize, stepSize = 0.5.dp.asTextSize()),
        )
        Box { sims?.invoke() }
        Box { search?.invoke() }
    }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) { (name, switch, button), constraints ->
        val gap = 8.dp.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val end = button.measure(loose)
        val room = constraints.maxWidth - if (end.width > 0) end.width + gap else 0
        val natural = switch.maxIntrinsicWidth(loose.maxHeight)
        val readable = switch.minIntrinsicWidth(loose.maxHeight)
        val forSims = if (natural == 0) 0 else (room - gap - whole).coerceIn(readable.coerceAtMost(natural), natural).coerceAtMost(room - gap - least).coerceAtLeast(0)
        val middle = switch.measure(loose.copy(maxWidth = forSims))
        val start = name.measure(loose.copy(maxWidth = (room - if (middle.width > 0) middle.width + gap else 0).coerceAtLeast(0)))
        val height = maxOf(40.dp.roundToPx(), start.height, middle.height, end.height).coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(constraints.maxWidth, height) {
            start.placeRelative(0, (height - start.height) / 2)
            middle.placeRelative(room - middle.width, (height - middle.height) / 2)
            end.placeRelative(constraints.maxWidth - end.width, (height - end.height) / 2)
        }
    }
}
