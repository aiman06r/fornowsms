package com.dhananjaytech.messages.inbox.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.contrast
import com.dhananjaytech.messages.model.settings.ChatWallpaper

/* The user's own photo behind Home: what stands on a card needs nothing, words beside the cards get a soft layer of the page's colour. */

/** At least so much of the page's colour, so that a photo with many shapes does not make the words restless. */
private const val CALM = 0.86f

/** How strong that layer is, 0 without a photo. */
internal val LocalVeil = staticCompositionLocalOf { 0f }

/** The layer under which [ink] can be read on every photo, also on its black and its white parts. [dim] of the page's colour lies over the photo already. */
internal fun veilOver(dim: Float, ink: Color, page: Color): Float {
    val whole = (0..100).map { it / 100f }.firstOrNull { part -> listOf(Color.Black, Color.White).all { contrast(ink, page.copy(alpha = part).compositeOver(it)) >= 4.5f } }?.coerceAtLeast(CALM) ?: 1f
    return if (dim >= whole) 0f else (whole - dim) / (1f - dim)
}

@Composable
internal fun rememberVeil(photo: ChatWallpaper.Photo?): Float {
    val ink = AppTheme.colors.inkSoft
    val page = AppTheme.colors.background
    return remember(photo?.dim, ink, page) { if (photo == null) 0f else veilOver(photo.dim.coerceIn(0f, 1f), ink, page) }
}

/** Behind the title and the tabs, up to the top of the screen. It fades out under the first cards. */
@Composable
internal fun Modifier.headerVeil(strength: Float): Modifier {
    if (strength == 0f) return this
    val page = AppTheme.colors.background
    return drawBehind {
        val above = 160.dp.toPx()
        val fade = 36.dp.toPx()
        drawRect(page, Offset(0f, -above), Size(size.width, above + size.height), alpha = strength)
        drawRect(Brush.verticalGradient(listOf(page.copy(alpha = strength), page.copy(alpha = 0f)), size.height, size.height + fade), Offset(0f, size.height), Size(size.width, fade))
    }
}

/** Behind a few words that stand on the page itself. */
@Composable
internal fun Modifier.plate(shape: Shape = AppTheme.shapes.chip): Modifier {
    val strength = LocalVeil.current
    if (strength == 0f) return this
    val page = AppTheme.colors.background
    return drawBehind { drawOutline(shape.createOutline(size, layoutDirection, this), page, alpha = strength) }
}
