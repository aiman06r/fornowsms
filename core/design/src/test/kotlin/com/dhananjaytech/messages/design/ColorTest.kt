package com.dhananjaytech.messages.design

import androidx.compose.ui.graphics.Color
import com.dhananjaytech.messages.design.component.tileGround
import com.dhananjaytech.messages.design.component.tileTop
import com.dhananjaytech.messages.design.theme.readableOn
import com.dhananjaytech.messages.design.theme.mixInto
import com.dhananjaytech.messages.design.component.simFill
import com.dhananjaytech.messages.design.component.OrdersColor
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.theme.Accent
import com.dhananjaytech.messages.design.theme.AccentSwatch
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.design.theme.Preset
import com.dhananjaytech.messages.design.theme.ThemeMode
import com.dhananjaytech.messages.design.theme.colorsNow
import com.dhananjaytech.messages.design.theme.contrast
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Text stays readable whatever the user picks. */
class ColorTest {
    private val accents = AccentSwatch.entries.map { Accent.Swatch(it) } +
        (0..345 step 15).flatMap { hue -> listOf(16f, 46f, 70f).map { Accent.Hue(hue.toFloat(), it) } } +
        listOf(Color.White, Color.Black, Color.Yellow, Color(0xFF808080)).map { Accent.Custom(it) }
    private val modes = listOf(ThemeMode.Light, ThemeMode.Dark, ThemeMode.Black)

    private fun check(name: String, ink: Color, on: Color, least: Float) =
        contrast(ink, on).let { assertTrue("$name has contrast $it", it >= least) }

    @Test fun `every accent can be read on and beside`() {
        for (accent in accents) for (mode in modes) {
            val c = colorsNow(DesignSpec(accent = accent), mode, null)
            check("$accent $mode text on the accent", c.onAccent, c.accent, 4.2f)
            check("$accent $mode text on the soft accent", c.onAccentSoft, c.accentSoft, 4.5f)
            check("$accent $mode soft text on a card", c.inkSoft, c.card, 4.5f)
        }
    }

    @Test fun `every preset keeps its text readable`() {
        for (preset in Preset.entries) for (mode in modes) {
            val c = colorsNow(preset.applyTo(DesignSpec()), mode, null)
            check("$preset $mode ink", c.ink, c.background, 7f)
            check("$preset $mode soft ink", c.inkSoft, c.background, 4.5f)
            check("$preset $mode money out", c.moneyOut, c.card, 4.5f)
            check("$preset $mode money in", c.moneyIn, c.card, 4.5f)
        }
    }

    @Test fun `every category colour gives a readable tile`() {
        for (mode in modes) {
            val c = colorsNow(DesignSpec(), mode, null)
            for (category in CategoryIcon.entries) c.tones(category.color).let { check("$category $mode", it.ink, it.soft, 4.5f) }
        }
    }

    @Test fun `a white icon shows on every solid tile`() {
        val tints = with(TileTint) { listOf(Blue, DeepBlue, Sky, Teal, Green, Gold, Orange, Red, Wine, Pink, Violet, Purple, Brown, Grey) }
        for (color in tints + OrdersColor.Category + OrdersColor.Steps + OrdersColor.Ticket) check("$color", Color.White, color, 3f)
    }

    @Test fun `the user's own dark accent reaches tiles and tickets`() {
        for (color in listOf(Color(0xFFFFC873), Color.White, Color(0xFF2E7D32))) {
            val c = colorsNow(DesignSpec(darkAccent = color), ThemeMode.Dark, null)
            assertEquals(color, c.accentTone)
            check("$color ticket", Color.White, c.ticketStart, 4.5f)
            check("$color tile", c.tones(c.accentTone).ink, c.tones(c.accentTone).soft, 4.5f)
            assertEquals("the light look keeps its own", colorsNow(DesignSpec(), ThemeMode.Light, null).accentTone, colorsNow(DesignSpec(darkAccent = color), ThemeMode.Light, null).accentTone)
        }
    }

    @Test fun `the user's own background is calmed`() {
        for (mode in modes) for (color in listOf(Color.Red, Color.Black, Color.White, Color(0xFF3355AA))) {
            val c = colorsNow(DesignSpec(background = color), mode, null)
            check("$color $mode", c.ink, c.background, 7f)
        }
    }

    // ---------- every colour of the picker, in steps of 17 ----------

    private val all = (0..15).flatMap { r -> (0..15).flatMap { g -> (0..15).map { b -> Color(r * 17, g * 17, b * 17) } } }

    @Test fun `words on any own colour can be read`() {
        for (color in all) {
            // 4.24 is the best that white or near-black can do on the one grey between them.
            check("$color", readableOn(color), color, 4.2f)
            if (contrast(color, Color.White) >= 4.5f) assertEquals(Color.White, readableOn(color))
            check("$color SIM", readableOn(simFill(color)), simFill(color), 4.2f)
        }
    }

    @Test fun `the icon of a settings tile is white and can be seen on any colour`() {
        for (color in all) {
            val ground = tileGround(color)
            check("$color tile", Color.White, tileTop(ground), 3f)
            if (contrast(Color.White, tileTop(color)) >= 3f) assertEquals("a dark colour stays", color, ground)
        }
    }

    @Test fun `small text on any own background can be read`() {
        for (mode in modes) for (color in all) {
            val c = colorsNow(DesignSpec(background = color), mode, null)
            check("$color $mode ink", c.ink, c.background, 7f)
            check("$color $mode soft ink", c.inkSoft, c.background, 4.5f)
        }
    }

    @Test fun `tiles, tags and tinted bubbles in any own colour can be read`() {
        for (mode in modes) {
            val c = colorsNow(DesignSpec(), mode, null)
            for (color in all) {
                check("$color $mode tile", c.tones(color).ink, c.tones(color).soft, 4.5f)
                check("$color $mode tinted bubble", c.ink, color.mixInto(c.card, 0.20f), 4.5f)
            }
            check("$mode red button", c.tones(c.error).ink, c.tones(c.error).soft, 4.5f)
            check("$mode last red button", c.onDanger, c.danger, 4.5f)
        }
    }

    @Test fun `any own accent can be read on and beside`() {
        for (mode in modes) for (color in all) {
            val c = colorsNow(DesignSpec(accent = Accent.Custom(color)), mode, null)
            check("$color $mode text on the accent", c.onAccent, c.accent, 4.2f)
            check("$color $mode text on the soft accent", c.onAccentSoft, c.accentSoft, 4.5f)
            val own = colorsNow(DesignSpec(darkAccent = color), mode, null)
            check("$color $mode text on the own dark accent", own.onAccent, own.accent, 4.2f)
        }
    }
}
