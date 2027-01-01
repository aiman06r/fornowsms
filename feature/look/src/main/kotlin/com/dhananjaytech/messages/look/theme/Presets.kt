package com.dhananjaytech.messages.look.theme

import androidx.compose.ui.graphics.toArgb
import com.dhananjaytech.messages.design.theme.AccentSwatch
import com.dhananjaytech.messages.model.settings.BubbleShape
import com.dhananjaytech.messages.model.settings.ListDensity
import com.dhananjaytech.messages.model.settings.LookPreset
import com.dhananjaytech.messages.model.settings.LookSettings
import com.dhananjaytech.messages.model.settings.SurfaceStyle
import com.dhananjaytech.messages.model.settings.ThemeMode

/**
 * A ready-made look on top of [now]. It never touches what a person needs in order to read or feel the app:
 * a larger text size, light or dark, motion, haptics, font, pictures, money colours and their own chat wallpaper stay.
 */
internal fun LookPreset.applyTo(now: LookSettings): LookSettings {
    if (this == LookPreset.CUSTOM) return now
    val leaving = now.preset != this
    val base = LookSettings(
        preset = this, motion = now.motion, haptics = now.haptics, font = now.font, pictures = now.pictures,
        chatWallpaper = now.chatWallpaper, glass = now.glass, ticketStyle = now.ticketStyle, avatarShape = now.avatarShape,
        appIcon = now.appIcon, fontWeight = now.fontWeight, lineSpacing = now.lineSpacing, iconStyle = now.iconStyle, rowStyle = now.rowStyle,
        homePhoto = now.homePhoto,
        dividers = now.dividers, moneyColours = now.moneyColours, nightFrom = now.nightFrom, nightTo = now.nightTo,
        textScale = if (leaving && now.preset == LookPreset.LARGE_AND_CLEAR && now.textScale == LargeText) 1f else now.textScale,
        mode = if (leaving && now.preset == LookPreset.PURE_BLACK && now.mode == ThemeMode.BLACK) ThemeMode.AUTO else now.mode,
        autoUsesBlack = now.autoUsesBlack,
    )
    val blue = AccentSwatch.Blue.light.toArgb()
    return when (this) {
        LookPreset.AURORA, LookPreset.CUSTOM -> base
        LookPreset.MATERIAL_YOU -> base.copy(
            accent = AccentSwatch.Green.light.toArgb(), wallpaperColours = true, surfaces = SurfaceStyle.TINTED, glow = 0f, bubble = BubbleShape.PILL,
        )
        LookPreset.PURE_BLACK -> base.copy(mode = ThemeMode.BLACK)
        LookPreset.COMPACT -> base.copy(density = ListDensity.ONE_LINE, previewLines = 1, bubble = BubbleShape.SOFT)
        LookPreset.LARGE_AND_CLEAR -> base.copy(
            accent = blue, highContrast = true, glow = 0f, textScale = maxOf(LargeText, base.textScale), bubble = BubbleShape.SOFT,
        )
        LookPreset.CLASSIC -> base.copy(accent = blue, surfaces = SurfaceStyle.COOL, glow = 0f, cardCorner = 10, bubble = BubbleShape.SQUARE)
    }
}

private const val LargeText = 1.25f

/** The preset that this look still is, or null after the user changed something of it. */
internal fun LookSettings.activePreset(): LookPreset? = preset.takeIf { it != LookPreset.CUSTOM && it.applyTo(this) == this }
