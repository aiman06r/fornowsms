package com.dhananjaytech.messages.look.screen

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.theme.colorsNow
import com.dhananjaytech.messages.design.theme.toSpec
import com.dhananjaytech.messages.design.theme.wallpaperAccent
import com.dhananjaytech.messages.look.R
import com.dhananjaytech.messages.look.common.OptionTile
import com.dhananjaytech.messages.look.common.Tiles
import com.dhananjaytech.messages.look.theme.activePreset
import com.dhananjaytech.messages.look.theme.applyTo
import com.dhananjaytech.messages.model.settings.ListDensity
import com.dhananjaytech.messages.model.settings.LookPreset
import com.dhananjaytech.messages.model.settings.LookSettings

internal val LookPreset.label: Int
    get() = when (this) {
        LookPreset.AURORA -> DesignR.string.common_preset_aurora
        LookPreset.MATERIAL_YOU -> DesignR.string.common_preset_material
        LookPreset.PURE_BLACK -> R.string.look_preset_black
        LookPreset.COMPACT -> DesignR.string.common_preset_compact
        LookPreset.LARGE_AND_CLEAR -> R.string.look_preset_large
        LookPreset.CLASSIC -> DesignR.string.common_preset_classic
        LookPreset.CUSTOM -> DesignR.string.common_preset_own
    }

@Composable
internal fun PresetTiles(look: LookSettings, onPick: (LookPreset) -> Unit) = Tiles(88.dp, gap = 6.dp, maxColumns = 6) {
    val active = look.activePreset()
    for (preset in LookPreset.entries) if (preset != LookPreset.CUSTOM) {
        OptionTile(stringResource(preset.label), preset == active, { onPick(preset) }) { Thumbnail(preset.applyTo(look)) }
    }
}

/** A list page of [look] in a few strokes. */
@Composable
internal fun Thumbnail(look: LookSettings) {
    val wallpaper = wallpaperAccent()
    val spec = look.toSpec()
    val colors = remember(spec, wallpaper) { colorsNow(spec, spec.mode, wallpaper) }
    Canvas(Modifier.fillMaxSize()) {
        val unit = 1.dp.toPx()
        fun bar(color: Color, x: Float, y: Float, w: Float, h: Float, r: Float = h / 2) =
            drawRoundRect(color, Offset(x * unit, y * unit), Size(w * unit, h * unit), CornerRadius(r * unit))
        val wide = size.width / unit
        drawRect(colors.background)
        if (colors.glowTop.alpha > 0f) drawCircle(colors.glowTop, size.width * 0.5f, Offset(0f, 0f))
        val big = look.textScale >= 1.25f && look.highContrast
        bar(colors.ink, 10f, 9f, if (big) 44f else 32f, if (big) 7f else 5f)
        val corner = look.cardCorner / 3.2f
        bar(colors.card, 8f, 22f, wide - 16f, 60f, corner)
        val step = when {
            look.density == ListDensity.ONE_LINE -> 9f
            big -> 20f
            else -> 15f
        }
        var y = 28f
        var first = true
        while (y < 66f) {
            val dot = if (step < 10f) 5f else 9f
            bar(if (first) colors.accent else colors.accentSoft, 14f, y, dot, dot)
            bar(colors.ink.copy(alpha = 0.75f), 18f + dot, y + (if (step < 10f) 1f else 0f), wide * 0.36f, if (big) 4.5f else 3f)
            if (step >= 10f) bar(colors.inkSoft.copy(alpha = 0.5f), 18f + dot, y + (if (big) 7f else 5.5f), wide * 0.5f, if (big) 3.5f else 2.5f)
            first = false
            y += step
        }
        drawCircle(colors.accent, 8f * unit, Offset(size.width - 15f * unit, size.height - 15f * unit))
    }
}
