package com.dhananjaytech.messages.design.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.math.max
import kotlin.math.min

/** [share] of this colour mixed into [other], like CSS `color-mix(in srgb, …)`. */
fun Color.mixInto(other: Color, share: Float): Color {
    val a = alpha * share + other.alpha * (1 - share)
    if (a <= 0f) return Color.Transparent
    fun channel(x: Float, y: Float) = ((x * alpha * share + y * other.alpha * (1 - share)) / a).coerceIn(0f, 1f)
    return Color(channel(red, other.red), channel(green, other.green), channel(blue, other.blue), a)
}

/** WCAG contrast of two solid colours, 1 to 21. */
fun contrast(a: Color, b: Color): Float {
    val x = a.luminance()
    val y = b.luminance()
    return (max(x, y) + 0.05f) / (min(x, y) + 0.05f)
}

/** This colour, moved toward white or black until it can be read on [ground]. */
internal fun Color.readOn(ground: Color): Color {
    val end = if (contrast(ground, Color.White) > contrast(ground, Color.Black)) Color.White else Color.Black
    var share = 1f
    var out = this
    while (contrast(out, ground) < 4.5f && share > 0f) {
        share -= 0.1f
        out = mixInto(end, share.coerceAtLeast(0f))
    }
    return out
}

fun Color.hue(): Float {
    val high = max(red, max(green, blue))
    val low = min(red, min(green, blue))
    val span = high - low
    if (span == 0f) return 0f
    val h = when (high) {
        red -> (green - blue) / span
        green -> 2f + (blue - red) / span
        else -> 4f + (red - green) / span
    }
    return (h * 60f + 360f) % 360f
}

internal fun Color.saturation(): Float {
    val high = max(red, max(green, blue))
    val low = min(red, min(green, blue))
    val l = (high + low) / 2f
    return if (high == low) 0f else (high - low) / (1f - kotlin.math.abs(2f * l - 1f)).coerceAtLeast(0.001f)
}

/** The accent for light and for dark surfaces. */
data class AccentPair(val light: Color, val dark: Color)

/** What the contrast guard says about an accent. [fixed] is null when the accent is easy to read as it is. */
data class AccentReport(val ratio: Float, val fixed: Accent?)

object AccentGuard {
    private const val Readable = 4.5f

    /**
     * Checks an accent as text and as a button in light mode. Show a warning and offer [AccentReport.fixed];
     * never swap the user's colour in silence.
     */
    fun check(accent: Accent, wallpaper: AccentPair? = null): AccentReport {
        val color = pairOf(accent, wallpaper).light
        val ratio = contrast(color, Color.White)
        if (ratio >= Readable) return AccentReport(ratio, null)
        val fixed = when (accent) {
            is Accent.Hue -> {
                var tone = accent.tone
                while (tone > 12f && contrast(hueLight(accent.hue, tone), Color.White) < Readable + 0.1f) tone -= 1f
                accent.copy(tone = tone)
            }
            else -> Accent.Custom(darkenUntilReadable(color))
        }
        return AccentReport(ratio, fixed)
    }

    fun darkenUntilReadable(color: Color): Color {
        var out = color
        var share = 1f
        while (contrast(out, Color.White) < Readable + 0.1f && share > 0.1f) {
            share -= 0.03f
            out = color.mixInto(Color.Black, share)
        }
        return out
    }

    internal fun hueLight(hue: Float, tone: Float) = Color.hsl(hue.mod(360f), 0.68f, (tone / 100f).coerceIn(0.05f, 0.95f))

    internal fun pairOf(accent: Accent, wallpaper: AccentPair?): AccentPair = when (accent) {
        is Accent.Swatch -> AccentPair(accent.swatch.light, accent.swatch.dark)
        is Accent.Hue -> AccentPair(hueLight(accent.hue, accent.tone), Color.hsl(accent.hue.mod(360f), 0.82f, 0.79f))
        is Accent.Custom -> AccentPair(
            accent.color,
            Color.hsl(accent.color.hue(), (accent.color.saturation() + 0.1f).coerceIn(0f, 0.82f), 0.79f),
        )
        Accent.Wallpaper -> wallpaper ?: AccentPair(AccentSwatch.Green.light, AccentSwatch.Green.dark)
    }
}
