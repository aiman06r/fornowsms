package com.dhananjaytech.messages.look.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.dhananjaytech.messages.design.component.ChatPattern
import com.dhananjaytech.messages.design.theme.AccentGuard
import com.dhananjaytech.messages.model.settings.AvatarShape
import com.dhananjaytech.messages.model.settings.BubbleFill
import com.dhananjaytech.messages.model.settings.BubbleShape
import com.dhananjaytech.messages.model.settings.CardStyle
import com.dhananjaytech.messages.model.settings.ChatWallpaper
import com.dhananjaytech.messages.model.settings.LookPreset
import com.dhananjaytech.messages.model.settings.LookSettings
import com.dhananjaytech.messages.model.settings.SurfaceStyle
import com.dhananjaytech.messages.model.settings.TicketStyle
import kotlin.random.Random

/**
 * A new look that can be read. It leaves alone what a person needs (text, contrast, light or dark, motion, vibration,
 * money colours, list size), the app icon and the user's own photos.
 */
internal fun LookSettings.surprise(random: Random): LookSettings {
    val accent = Color.hsl(random.nextInt(360).toFloat(), 0.45f + random.nextFloat() * 0.4f, 0.34f + random.nextFloat() * 0.14f)
    return copy(
        preset = LookPreset.CUSTOM,
        accent = AccentGuard.darkenUntilReadable(accent).toArgb(), wallpaperColours = false, darkAccent = null,
        sentBubble = null, receivedBubble = null, background = null,
        surfaces = SurfaceStyle.entries.random(random), glow = random.nextInt(0, 5) * 0.4f,
        bubble = BubbleShape.entries.random(random), bubbleFill = BubbleFill.entries.random(random),
        cardStyle = CardStyle.entries.random(random), cardCorner = random.nextInt(2, 15) * 2,
        ticketStyle = TicketStyle.entries.random(random), avatarShape = AvatarShape.entries.random(random),
        chatWallpaper = if (chatWallpaper is ChatWallpaper.Photo) chatWallpaper
        else (ChatPattern.entries.map { ChatWallpaper.Pattern(it.key) } + ChatWallpaper.None).random(random),
    )
}
