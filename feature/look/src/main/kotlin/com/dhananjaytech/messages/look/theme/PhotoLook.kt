package com.dhananjaytech.messages.look.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.dhananjaytech.messages.design.theme.AccentGuard
import com.dhananjaytech.messages.design.theme.AccentSwatch
import com.dhananjaytech.messages.model.Argb
import com.dhananjaytech.messages.model.settings.BubbleFill
import com.dhananjaytech.messages.model.settings.ChatWallpaper
import com.dhananjaytech.messages.model.settings.LookPreset
import com.dhananjaytech.messages.model.settings.LookSettings
import com.dhananjaytech.messages.model.settings.ThemeMode
import kotlin.math.abs

/** The colours of a photo: its strongest one, dark enough for white text, and the hue of another one in it. */
internal class PhotoColours(val main: Argb, val otherHue: Float, val otherStrength: Float)

private const val Bins = 24
private const val BinWidth = 360f / Bins

/** Reads the colours from the [pixels] of a small copy of the photo. */
internal fun photoColours(pixels: IntArray): PhotoColours {
    val weight = FloatArray(Bins)
    val hues = FloatArray(Bins)
    val strengths = FloatArray(Bins)
    for (pixel in pixels) {
        val r = (pixel shr 16 and 0xFF) / 255f
        val g = (pixel shr 8 and 0xFF) / 255f
        val b = (pixel and 0xFF) / 255f
        val high = maxOf(r, g, b)
        val chroma = high - minOf(r, g, b)
        // Greys, near black and near white have a hue only by accident.
        if (chroma < 0.12f) continue
        val sixth = when (high) {
            r -> ((g - b) / chroma).mod(6f)
            g -> (b - r) / chroma + 2f
            else -> (r - g) / chroma + 4f
        }
        val hue = sixth * 60f
        val light = high - chroma / 2f
        val bin = (hue / BinWidth).toInt().coerceIn(0, Bins - 1)
        weight[bin] += chroma
        hues[bin] += hue * chroma
        strengths[bin] += (chroma / (1f - abs(2f * light - 1f)).coerceAtLeast(0.05f)).coerceAtMost(1f) * chroma
    }
    val first = weight.indices.maxBy { weight[it] }
    if (weight[first] < pixels.size * 0.004f) return PhotoColours(AccentSwatch.Graphite.light.toArgb(), 220f, 0.08f)
    fun hue(bin: Int) = hues[bin] / weight[bin]
    fun strength(bin: Int) = strengths[bin] / weight[bin]
    val main = Color.hsl(hue(first).mod(360f), strength(first).coerceIn(0.35f, 0.85f), 0.42f)
    // Another colour is at least two steps of the rainbow away and not a mere speck.
    val other = weight.indices.filter { bin -> abs(bin - first).let { minOf(it, Bins - it) } >= 4 && weight[bin] > weight[first] * 0.08f }.maxByOrNull { weight[it] } ?: first
    return PhotoColours(AccentGuard.darkenUntilReadable(main).toArgb(), hue(other).mod(360f), strength(other))
}

/** The look of the photo at [uri]: behind the chats, with its colours for the app and both bubbles. */
internal fun LookSettings.fromPhoto(uri: String, colours: PhotoColours): LookSettings {
    val strength = colours.otherStrength.coerceAtMost(0.5f)
    val received = if (mode == ThemeMode.LIGHT) Color.hsl(colours.otherHue, strength, 0.92f) else Color.hsl(colours.otherHue, strength * 0.7f, 0.26f)
    return copy(
        preset = LookPreset.CUSTOM, accent = colours.main, wallpaperColours = false, darkAccent = null,
        sentBubble = colours.main, receivedBubble = received.toArgb(), bubbleFill = BubbleFill.SOLID, chatWallpaper = ChatWallpaper.Photo(uri),
    )
}
