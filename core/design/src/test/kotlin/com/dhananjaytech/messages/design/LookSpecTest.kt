package com.dhananjaytech.messages.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.theme.Accent
import com.dhananjaytech.messages.design.theme.AccentSwatch
import com.dhananjaytech.messages.design.theme.toSpec
import com.dhananjaytech.messages.model.settings.*
import org.junit.Assert.assertEquals
import org.junit.Test
import com.dhananjaytech.messages.design.theme.SurfaceStyle as DesignSurface
import com.dhananjaytech.messages.design.theme.ThemeMode as DesignMode

class LookSpecTest {
    private val look = LookSettings()

    @Test fun `auto follows the phone and can use black`() {
        assertEquals(DesignMode.Light, look.toSpec(night = false).mode)
        assertEquals(DesignMode.Dark, look.toSpec(night = true).mode)
        assertEquals(DesignMode.Black, look.copy(autoUsesBlack = true).toSpec(night = true).mode)
        assertEquals(DesignMode.Light, look.copy(mode = ThemeMode.LIGHT).toSpec(night = true).mode)
    }

    @Test fun `our colours keep their dark partner and others are custom`() {
        assertEquals(Accent.Swatch(AccentSwatch.Violet), look.toSpec(false).accent)
        val own = Color(0xFF123456)
        assertEquals(Accent.Custom(own), look.copy(accent = own.toArgb()).toSpec(false).accent)
    }

    @Test fun `every choice has its own look`() {
        fun <T> distinct(values: List<T>, spec: (T) -> Any?) = assertEquals(values.size, values.map(spec).toSet().size)
        distinct(FontChoice.entries) { look.copy(font = it).toSpec(false).font }
        distinct(BubbleShape.entries) { look.copy(bubble = it).toSpec(false).bubble }
        distinct(BubbleFill.entries) { look.copy(bubbleFill = it).toSpec(false).bubbleFill }
        distinct(CardStyle.entries) { look.copy(cardStyle = it).toSpec(false).cardStyle }
        distinct(TicketStyle.entries) { look.copy(ticketStyle = it).toSpec(false).ticketStyle }
        distinct(AvatarShape.entries) { look.copy(avatarShape = it).toSpec(false).avatarShape }
        distinct(ListDensity.entries) { look.copy(density = it).toSpec(false).density }
        distinct(HapticLevel.entries) { look.copy(haptics = it).toSpec(false).haptics }
        distinct(MotionLevel.entries) { look.copy(motion = MotionSettings(level = it)).toSpec(false).motion }
        distinct(Playfulness.entries) { look.copy(motion = MotionSettings(playfulness = it)).toSpec(false).playfulness }
        distinct(SendEffect.entries) { look.copy(motion = MotionSettings(sendEffect = it)).toSpec(false).sendEffect }
        distinct(ChangeHighlights.entries) { look.copy(motion = MotionSettings(highlights = it)).toSpec(false).highlights }
        distinct(SurfaceStyle.entries) { look.copy(surfaces = it).toSpec(false).surfaces }
        assertEquals(DesignSurface.HighContrast, look.copy(highContrast = true).toSpec(false).surfaces)
        assertEquals(70.dp, look.toSpec(false, barHeight = 70).barHeight)
    }
}
