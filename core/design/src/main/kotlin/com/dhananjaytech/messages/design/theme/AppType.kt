@file:OptIn(ExperimentalTextApi::class)

package com.dhananjaytech.messages.design.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.dhananjaytech.messages.design.R

private val weights = listOf(300, 350, 400, 450, 500, 550, 600, 650, 680, 700, 800)

private fun variable(file: Int, drawn: (Int) -> Int = { it }) = FontFamily(
    weights.map { Font(file, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(drawn(it)))) },
)

val InterFamily: FontFamily = variable(R.font.inter)
val SoraFamily: FontFamily = variable(R.font.sora)
val NunitoFamily: FontFamily = rounded(weights, variable(R.font.nunito, ::roundedWeight))

/**
 * Text sizes by job, never under 11. No screen sets a size of its own; the phone's and the app's text size scale them.
 * A list row has the sizes of SpendSense's Activity tab: 14 for the name and the amount, 12 under it, 11 for the time.
 */
@Immutable
class AppType internal constructor(font: AppFont, private val weight: TextWeight = TextWeight.Normal, spacing: Float = 1f) {
    private val lines = spacing.coerceIn(0.9f, 1.4f).toDouble()

    /** The fonts of all styles below. */
    private val fonts = LinkedHashSet<Pair<FontFamily, FontWeight>>()

    private val text = when (font) {
        AppFont.Inter -> InterFamily
        AppFont.Sora -> SoraFamily
        AppFont.System -> FontFamily.Default
        AppFont.Serif -> FontFamily.Serif
        AppFont.Rounded -> NunitoFamily
        AppFont.Mono -> FontFamily.Monospace
    }
    private val title = if (font == AppFont.Inter) SoraFamily else text

    private fun text(size: Double, weight: Int, line: Double = 1.35, spacing: Double = 0.0, tabular: Boolean = false) =
        style(text, size, weight, line, spacing, tabular)

    private fun title(size: Double, weight: Int, line: Double = 1.2, spacing: Double = -0.03, tabular: Boolean = false) =
        style(title, size, weight, line, spacing, tabular)

    private fun style(family: FontFamily, size: Double, weight: Int, line: Double, spacing: Double, tabular: Boolean) = TextStyle(
        fontFamily = family,
        fontSize = size.sp,
        fontWeight = FontWeight(heavier(weight)).also { fonts += family to it },
        lineHeight = line.em,
        letterSpacing = spacing.em,
        fontFeatureSettings = if (tabular) "tnum" else null,
        platformStyle = PlatformTextStyle(includeFontPadding = false),
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    )

    /**
     * Makes the fonts that no text has used yet. Without it, the first page that writes in a new weight waits for that on
     * the main thread. Call it on another one; Compose keeps what it finds for all texts.
     */
    fun prepare(resolver: FontFamily.Resolver) = fonts.forEach { (family, weight) -> resolver.resolve(family, weight) }

    /** Every style moves by the same two steps, so an unread name stays bolder than a read one. */
    private fun heavier(normal: Int): Int = when (weight) {
        TextWeight.Light -> weights[(weights.indexOf(normal) - 2).coerceAtLeast(0)]
        TextWeight.Normal -> normal
        TextWeight.Bold -> weights[(weights.indexOf(normal) + 2).coerceAtMost(weights.lastIndex)]
    }

    /** Big first-start headline. */
    val display = title(26.0, 700, 1.12, -0.04)
    val pageTitle = title(20.0, 700)
    val detailTitle = title(16.0, 650, spacing = -0.02)
    val sheetTitle = title(16.0, 650, spacing = -0.02)

    /** The amount or code at the top of a detail screen. */
    val hero = title(26.0, 700, 1.15, tabular = true)
    val heroName = title(15.0, 650, 1.25, -0.02)
    val ticketCode = title(35.0, 700, 1.16, 0.01, tabular = true)

    /** Balances, departure times, dates in a strip. */
    val figure = title(18.0, 700, tabular = true)
    val figureSmall = title(15.0, 650, tabular = true)

    /** The amount on a card. */
    val cardFigure = title(14.0, 650, spacing = -0.02, tabular = true)

    val body = text(14.0, 400, 1.4 * lines)
    val bodyMedium = text(14.0, 500, 1.4 * lines)
    val bodyStrong = text(14.0, 600)
    val bubble = text(14.0, 400, 1.4 * lines)

    /** The whole words of an SMS where its facts already stand above them. */
    val words = text(13.0, 400, 1.4 * lines)

    /** The title of a card, and the line under it. */
    val cardTitle = text(14.0, 600)
    val sub = text(12.0, 500, tabular = true)

    /** The small line under an amount, and times. */
    val small = text(11.0, 500, tabular = true)

    /** Sender name in a list row; [nameUnread] when there is something new. */
    val name = text(14.0, 550, 1.3)
    val nameUnread = text(14.0, 700, 1.3)
    val snippet = text(12.0, 500, 1.35 * lines)
    val amount = text(14.0, 650, tabular = true)
    val meta = text(11.0, 500, tabular = true)
    val label = text(12.0, 600)
    val section = text(11.0, 650)

    /** "PAID" and other stamps. */
    val stamp = text(12.0, 700)
    val value = text(13.0, 500, tabular = true)
    val button = text(13.0, 600)
    val buttonSmall = text(12.0, 600)
    val tab = text(12.0, 550)
    val tabSelected = text(12.0, 650)

    /** A code in a list row. */
    val rowCode = text(14.0, 700, 1.2, tabular = true)
    val nav = text(11.0, 600, 1.2)
    val navSelected = text(11.0, 680, 1.2)
    val field = text(14.0, 500, tabular = true)
}
