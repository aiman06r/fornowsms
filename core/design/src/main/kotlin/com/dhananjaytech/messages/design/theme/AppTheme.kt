package com.dhananjaytech.messages.design.theme

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import com.dhananjaytech.messages.design.motion.AppHaptics
import com.dhananjaytech.messages.design.motion.AppMotion
import com.dhananjaytech.messages.design.motion.Curves
import com.dhananjaytech.messages.design.motion.LocalHaptics
import com.dhananjaytech.messages.design.motion.LocalMotion
import com.dhananjaytech.messages.design.motion.phoneAllowsMotion

private val LocalColors = staticCompositionLocalOf { colorsNow(DesignSpec(), ThemeMode.Light, null) }
private val LocalType = staticCompositionLocalOf { AppType(AppFont.Inter) }
private val LocalShapes = staticCompositionLocalOf { AppShapes(CornerStyle.Round, BubbleShape.Round) }
private val LocalSizes = staticCompositionLocalOf { AppSizes(ListDensity.Cosy) }
private val LocalSpec = staticCompositionLocalOf { DesignSpec() }

/** The current look. */
object AppTheme {
    val colors: AppColors @Composable @ReadOnlyComposable get() = LocalColors.current
    val type: AppType @Composable @ReadOnlyComposable get() = LocalType.current
    val shapes: AppShapes @Composable @ReadOnlyComposable get() = LocalShapes.current
    val sizes: AppSizes @Composable @ReadOnlyComposable get() = LocalSizes.current
    val motion: AppMotion @Composable @ReadOnlyComposable get() = LocalMotion.current
    val haptics: AppHaptics @Composable @ReadOnlyComposable get() = LocalHaptics.current
    val spec: DesignSpec @Composable @ReadOnlyComposable get() = LocalSpec.current

    /** Text is so large that rows should wrap or drop their least useful part. */
    val bigText: Boolean @Composable @ReadOnlyComposable get() = LocalDensity.current.fontScale >= 1.25f
}

/**
 * Gives everything inside it the look of [spec]. Can be nested: a preview or one chat can have its own look.
 * A change of [spec] fades every colour in place; sizes and text change at once.
 */
@Composable
fun AppTheme(spec: DesignSpec, content: @Composable () -> Unit) {
    val systemDark = LocalNight.current ?: isSystemInDarkTheme()
    val mode = when (spec.mode) {
        ThemeMode.System -> if (systemDark) ThemeMode.Dark else ThemeMode.Light
        else -> spec.mode
    }
    val wallpaper = if (spec.accent == Accent.Wallpaper) wallpaperAccent() else null
    val motion = AppMotion(if (phoneAllowsMotion()) spec.motion else MotionLevel.Off, spec.motionSpeed.coerceIn(0.25f, 4f), spec.playfulness, spec.still, spec.sendEffect, spec.highlights)
    val target = remember(spec, mode, wallpaper) { colorsFor(spec, mode, accentsOf(spec, wallpaper)) }
    val colors = remember { AppColors(target, mode != ThemeMode.Light, mode == ThemeMode.Black) }
    val inspection = LocalInspectionMode.current
    if (motion.off || inspection) SideEffect { colors.show(target, mode) }
    LaunchedEffect(target, mode, motion) {
        val from = colors.set
        val dusk = colors.night
        val night = if (mode == ThemeMode.Light) 0f else 1f
        colors.isDark = mode != ThemeMode.Light
        colors.isBlack = mode == ThemeMode.Black
        if (from == target || motion.off) {
            if (from != target) colors.set = target
            colors.night = night
            return@LaunchedEffect
        }
        val millis = if (motion.full) motion.millis(260) else motion.millis(100)
        // Quick in the middle, where the words and their ground meet in the same grey.
        Animatable(0f).animateTo(1f, tween(millis, easing = Curves.Beat)) {
            colors.set = lerp(from, target, value)
            colors.night = dusk + (night - dusk) * value
        }
    }

    val density = LocalDensity.current
    val scaled = remember(density, spec.textScale) {
        if (spec.textScale == 1f) density else ScaledDensity(density, spec.textScale.coerceIn(0.7f, 2f))
    }
    val type = remember(spec.font, spec.textWeight, spec.lineSpacing) { AppType(spec.font, spec.textWeight, spec.lineSpacing) }
    val shapes = remember(spec.corners, spec.bubble, spec.cardCorner, spec.avatarShape) { AppShapes(spec.corners, spec.bubble, spec.cardCorner, spec.avatarShape) }
    val sizes = remember(spec.density, spec.previewLines) { AppSizes(spec.density, spec.previewLines) }
    val view = LocalView.current
    val haptics = remember(view, spec.haptics) { AppHaptics(view, spec.haptics) }
    val scheme = remember(target, mode) { materialScheme(target, mode != ThemeMode.Light) }

    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(
            LocalSpec provides spec,
            LocalColors provides colors,
            LocalType provides type,
            LocalShapes provides shapes,
            LocalSizes provides sizes,
            LocalMotion provides motion,
            LocalHaptics provides haptics,
            LocalDensity provides scaled,
            LocalIndication provides PressInk(colors),
            LocalContentColor provides target.ink,
            LocalTextStyle provides type.body,
            LocalTextSelectionColors provides TextSelectionColors(target.accent, target.accent.copy(alpha = 0.3f)),
            content = content,
        )
    }
}

/** The user's own accent for the dark looks wins over the one that is made from the light accent. */
private fun accentsOf(spec: DesignSpec, wallpaper: AccentPair?): AccentPair =
    AccentGuard.pairOf(spec.accent, wallpaper).let { if (spec.darkAccent == null) it else it.copy(dark = spec.darkAccent) }

private fun AppColors.show(target: ColorSet, mode: ThemeMode) {
    if (set != target) set = target
    night = if (mode == ThemeMode.Light) 0f else 1f
    isDark = mode != ThemeMode.Light
    isBlack = mode == ThemeMode.Black
}

/** The colours of a [spec] without a composition, for notifications, widgets and theme thumbnails. */
fun colorsNow(spec: DesignSpec, mode: ThemeMode, wallpaper: AccentPair?): AppColors {
    val plain = if (mode == ThemeMode.System) ThemeMode.Light else mode
    return AppColors(colorsFor(spec, plain, accentsOf(spec, wallpaper)), plain != ThemeMode.Light, plain == ThemeMode.Black)
}

/** True when the phone can lend its wallpaper colours. */
val wallpaperColoursAvailable: Boolean get() = Build.VERSION.SDK_INT >= 31

/** The phone's wallpaper colours, or null below Android 12. */
@Composable
fun wallpaperAccent(): AccentPair? {
    if (Build.VERSION.SDK_INT < 31) return null
    val context = LocalContext.current
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    return remember(context, configuration) {
        AccentPair(dynamicLightColorScheme(context).primary, dynamicDarkColorScheme(context).primary)
    }
}

private fun materialScheme(c: ColorSet, dark: Boolean) =
    (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = c.accent, onPrimary = c.onAccent, primaryContainer = c.accentSoft, onPrimaryContainer = c.onAccentSoft,
        secondary = c.accent, onSecondary = c.onAccent, secondaryContainer = c.accentSoft, onSecondaryContainer = c.onAccentSoft,
        background = c.background, onBackground = c.ink, surface = c.surface, onSurface = c.ink,
        surfaceVariant = c.track, onSurfaceVariant = c.inkSoft, outline = c.line, outlineVariant = c.lineSoft,
        surfaceContainer = c.surface, surfaceContainerLow = c.surface, surfaceContainerHigh = c.surface,
        surfaceContainerHighest = c.track, surfaceContainerLowest = c.surface, error = c.error, surfaceTint = c.surface,
    )

/** The app's own text size on top of the phone's, which may not be linear. */
@Immutable
private data class ScaledDensity(val base: Density, val scale: Float) : Density {
    override val density: Float get() = base.density
    override val fontScale: Float get() = base.fontScale * scale
    override fun TextUnit.toDp(): Dp = with(base) { toDp() } * scale
    override fun Dp.toSp(): TextUnit = with(base) { (this@toSp / scale).toSp() }
}
