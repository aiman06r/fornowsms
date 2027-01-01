package com.dhananjaytech.messages.design.glass

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.dhananjaytech.messages.design.text.rememberTextDensity
import com.dhananjaytech.messages.design.theme.AppTheme

/** How the labels of a bar are written so that every one can be read in full. */
@Immutable
internal class BarLabels(
    /** False only when nothing else fits: then the icons stand alone and are larger. */
    val shown: Boolean,
    /** The label size in dp, with the user's text size in it. */
    val size: Float,
    /** Letters a little closer together. Never for joined or stacked scripts, which would break. */
    val tight: Boolean,
    /** The width of each tab, in reading order. Only the shares count. */
    val widths: FloatArray,
)

/** One way to write the labels. [even] gives every tab the same width. */
internal class LabelStep(val size: Float, val tight: Boolean, val even: Boolean)

/** From the best look to the last one with words. [full] is the label size at the user's text size. */
internal fun labelSteps(full: Float, latin: Boolean): List<LabelStep> = buildList {
    for (size in listOf(full, Least).distinct()) {
        add(LabelStep(size, tight = false, even = true))
        if (latin) add(LabelStep(size, tight = true, even = true))
        add(LabelStep(size, tight = false, even = false))
    }
    if (latin) add(LabelStep(Least, tight = true, even = false))
}

/** The first of [steps] in which every label fits into [width] dp; icons alone when none does. [measure] gives dp. */
internal fun fitLabels(count: Int, width: Float, steps: List<LabelStep>, measure: (LabelStep) -> FloatArray): BarLabels {
    val even = FloatArray(count) { width / count }
    for (step in steps) {
        val words = measure(step)
        if (step.even) {
            if (words.all { it + 2 * EvenGap <= width / count }) return BarLabels(true, step.size, step.tight, even)
        } else {
            val least = FloatArray(count) { maxOf(words[it] + 2 * Gap, SmallestTab.coerceAtMost(width / count)) }
            val spare = width - least.sum()
            if (spare >= 0f) return BarLabels(true, step.size, step.tight, FloatArray(count) { least[it] + spare / count })
        }
    }
    return BarLabels(false, 0f, false, even)
}

/** No label is written smaller than this. */
private const val Least = 11f

private const val EvenGap = 2.5f
private const val Gap = 3f

/** A tab is never narrower than a finger, unless the bar itself is too short for that. */
private const val SmallestTab = 44f

/** Tamil, Malayalam and the other scripts of India need their own letter spacing. */
private fun latin(labels: List<String>) = labels.all { word -> word.all { it.code < 0x0250 } }

@Composable
internal fun rememberBarLabels(labels: List<String>, width: Float, wanted: Boolean): BarLabels {
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val density = rememberTextDensity()
    val style = AppTheme.type.navSelected
    return remember(labels, width, wanted, density, style) {
        if (!wanted || width <= 0f) return@remember BarLabels(false, 0f, false, FloatArray(labels.size) { 1f })
        val full = Least * density.fontScale.coerceIn(1f, 1.2f)
        fitLabels(labels.size, width, labelSteps(full, latin(labels))) { step ->
            FloatArray(labels.size) {
                val word = measurer.measure(labels[it], style.sized(step.size, step.tight, density), softWrap = false, maxLines = 1, constraints = Constraints(), density = density)
                word.size.width / density.density
            }
        }
    }
}

/** This style at [size] dp, whatever the user's text size is. */
internal fun TextStyle.sized(size: Float, tight: Boolean, density: androidx.compose.ui.unit.Density): TextStyle =
    copy(fontSize = with(density) { size.dp.toSp() }, letterSpacing = if (tight) (-0.04).em else letterSpacing)
