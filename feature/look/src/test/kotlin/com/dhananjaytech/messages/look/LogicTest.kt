package com.dhananjaytech.messages.look

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.dhananjaytech.messages.design.theme.colorsNow
import com.dhananjaytech.messages.design.theme.contrast
import com.dhananjaytech.messages.design.theme.hue
import com.dhananjaytech.messages.design.theme.readableOn
import com.dhananjaytech.messages.design.theme.toSpec
import com.dhananjaytech.messages.look.common.hex
import com.dhananjaytech.messages.look.common.parseHex
import com.dhananjaytech.messages.look.preview.groupCode
import com.dhananjaytech.messages.look.preview.linesOf
import com.dhananjaytech.messages.look.screen.DevGroup
import com.dhananjaytech.messages.look.screen.sampleLetters
import com.dhananjaytech.messages.look.screen.saving
import com.dhananjaytech.messages.look.theme.activePreset
import com.dhananjaytech.messages.look.theme.applyTo
import com.dhananjaytech.messages.look.theme.bubbleRepairOf
import com.dhananjaytech.messages.look.theme.darkRepairOf
import com.dhananjaytech.messages.look.theme.fromPhoto
import com.dhananjaytech.messages.look.theme.photoColours
import com.dhananjaytech.messages.look.theme.surprise
import com.dhananjaytech.messages.look.theme.themeFrom
import com.dhananjaytech.messages.look.theme.themeText
import com.dhananjaytech.messages.model.settings.AppIcon
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.BubbleFill
import com.dhananjaytech.messages.model.settings.ChatWallpaper
import com.dhananjaytech.messages.model.settings.CodeGrouping
import com.dhananjaytech.messages.model.settings.HapticLevel
import com.dhananjaytech.messages.model.settings.HomeLayoutSettings
import com.dhananjaytech.messages.model.settings.HomeSectionKind
import com.dhananjaytech.messages.model.settings.LookPreset
import com.dhananjaytech.messages.model.settings.LookSettings
import com.dhananjaytech.messages.model.settings.MoneyColours
import com.dhananjaytech.messages.model.settings.SavedTheme
import com.dhananjaytech.messages.model.settings.SectionSize
import com.dhananjaytech.messages.model.settings.SettingsCodec
import com.dhananjaytech.messages.model.settings.ThemeMode
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {
    private val own = LookSettings(textScale = 1.6f, haptics = HapticLevel.OFF, mode = ThemeMode.DARK, pictures = false, moneyColours = MoneyColours.ORANGE_BLUE, nightFrom = 1260, nightTo = 420)

    @Test fun `every preset is recognised after it was applied and keeps what people need`() {
        for (preset in LookPreset.entries - LookPreset.CUSTOM) {
            val look = preset.applyTo(own)
            assertEquals(preset, look.activePreset())
            assertEquals(HapticLevel.OFF, look.haptics)
            assertEquals(1.6f, look.textScale)
            assertFalse(look.pictures)
            assertEquals(MoneyColours.ORANGE_BLUE, look.moneyColours)
            assertEquals(1260, look.nightFrom)
            assertNull(look.copy(cardCorner = 3).activePreset())
        }
    }

    @Test fun `large text and black of a preset go away with it`() {
        assertEquals(1f, LookPreset.AURORA.applyTo(LookPreset.LARGE_AND_CLEAR.applyTo(LookSettings())).textScale)
        assertEquals(ThemeMode.AUTO, LookPreset.AURORA.applyTo(LookPreset.PURE_BLACK.applyTo(LookSettings())).mode)
        assertEquals(ThemeMode.DARK, LookPreset.COMPACT.applyTo(own).mode)
    }

    @Test fun `a theme travels without the photo and keeps the reader's text size`() {
        val sent = LookSettings(accent = 0xFF123456.toInt(), textScale = 0.85f, chatWallpaper = ChatWallpaper.Photo("file:///secret/me.jpg"))
        val text = themeText(sent)
        assertFalse("secret" in text)
        val got = themeFrom(text, own)!!
        assertEquals(sent.accent, got.accent)
        assertEquals(1.6f, got.textScale)
        assertEquals(HapticLevel.OFF, got.haptics)
        assertEquals(MoneyColours.ORANGE_BLUE, got.moneyColours)
        assertEquals(ChatWallpaper.None, got.chatWallpaper)
    }

    @Test fun `other files are not themes`() {
        for (text in listOf("", "{}", "[1]", "hello", SettingsCodec.encode(AppSettings()))) assertNull(themeFrom(text, own))
    }

    @Test fun `a theme with wild numbers is tamed`() {
        val got = themeFrom("""{"type":"messages-theme","look":{"cardCorner":900,"previewLines":-4,"glow":50.0}}""", own)!!
        assertEquals(30, got.cardCorner)
        assertEquals(1, got.previewLines)
        assertEquals(2f, got.glow)
    }

    @Test fun `each developer group resets only itself`() {
        for (group in DevGroup.entries) assertFalse(group.changed(AppSettings()))
        val changed = AppSettings().let { it.copy(look = it.look.copy(cardCorner = 4, glass = 0f)) }
        assertEquals(listOf(DevGroup.CARDS, DevGroup.BAR), DevGroup.entries.filter { it.changed(changed) })
        val reset = with(DevGroup.CARDS) { reset(changed, AppSettings()) }
        assertEquals(22, reset.look.cardCorner)
        assertEquals(0f, reset.look.glass)
    }

    @Test fun `colour codes`() {
        assertEquals("#0E8F8E", hex(0xFF0E8F8E.toInt()))
        assertEquals(0xFF0E8F8E.toInt(), parseHex("0e8f8e"))
        for (wrong in listOf("", "#12", "#GGGGGG", "+12345")) assertNull(parseHex(wrong))
    }

    @Test fun `cards of several sections share a strip and large ones stand alone`() {
        val on = HomeLayoutSettings().sections.filter { it.on }
        assertEquals(listOf(1, 3, 1), linesOf(on, true).map { it.size })
        assertEquals(on.size, linesOf(on, false).size)
        val large = on.map { if (it.kind == HomeSectionKind.TRIPS) it.copy(size = SectionSize.LARGE) else it }
        assertEquals(listOf(1, 1, 1, 1, 1), linesOf(large, true).map { it.size })
    }

    @Test fun `a theme with a known name takes the old one's place`() {
        val old = listOf(SavedTheme("Blue", own), SavedTheme("Red", own))
        val next = old.saving(SavedTheme("blue", LookSettings()))
        assertEquals(listOf("blue", "Red"), next.map { it.name })
        assertEquals(LookSettings(), next.first().look)
        assertEquals(3, old.saving(SavedTheme("Green", own)).size)
    }

    @Test fun `codes are split as the user wants`() {
        assertEquals(listOf("482 913", "482913", "48 29 13", "482 913"), CodeGrouping.entries.map { groupCode("482913", it) })
    }

    private val modes = listOf(ThemeMode.LIGHT, ThemeMode.DARK, ThemeMode.BLACK)

    /** Everything that can be written on something in this look. */
    private fun assertReadable(look: LookSettings, note: String) = modes.forEach { mode ->
        val spec = look.copy(mode = mode).toSpec(night = false)
        val c = colorsNow(spec, spec.mode, null)
        fun check(name: String, ink: Color, ground: Color) = assertTrue("$note $mode $name ${contrast(ink, ground)}", contrast(ink, ground) >= 4.5f)
        check("ink", c.ink, c.background)
        check("small text on the page", c.inkSoft, c.background)
        check("small text on a card", c.inkSoft, c.card)
        check("button", c.onAccent, c.accent)
        check("soft button", c.onAccentSoft, c.accentSoft)
        for (own in listOfNotNull(look.sentBubble, look.receivedBubble)) check("bubble", readableOn(Color(own)), Color(own))
    }

    @Test fun `every surprise can be read and keeps what people need`() {
        val mine = own.copy(appIcon = AppIcon.OCEAN, chatWallpaper = ChatWallpaper.Photo("file:///me.jpg"), highContrast = false)
        val looks = (0 until 300).map { mine.surprise(Random(it)) }
        looks.forEachIndexed { seed, look ->
            assertReadable(look, "seed $seed")
            val back = look.copy(
                preset = mine.preset, accent = mine.accent, surfaces = mine.surfaces, glow = mine.glow, bubble = mine.bubble, bubbleFill = mine.bubbleFill,
                cardStyle = mine.cardStyle, cardCorner = mine.cardCorner, ticketStyle = mine.ticketStyle, avatarShape = mine.avatarShape,
            )
            assertEquals(mine, back)
        }
        assertTrue(looks.distinct().size > 290)
    }

    @Test fun `the colours of a photo are found and can be read`() {
        // Two thirds orange, one third blue.
        val sunset = photoColours(IntArray(900) { if (it < 600) 0xFFF2A65A.toInt() else 0xFF1B6E8C.toInt() })
        assertEquals(30f, Color(sunset.main).hue(), 6f)
        assertEquals(196f, sunset.otherHue, 6f)
        val grey = photoColours(IntArray(900) { 0xFF808080.toInt() })
        for ((name, colours) in mapOf("sunset" to sunset, "grey" to grey)) for (mode in modes) assertReadable(LookSettings(mode = mode).fromPhoto("file:///a.jpg", colours), name)
        for (hue in 0 until 360 step 10) assertReadable(LookSettings().fromPhoto("file:///a.jpg", photoColours(IntArray(100) { Color.hsl(hue.toFloat(), 0.9f, 0.6f).toArgb() })), "hue $hue")
    }

    @Test fun `hard colours are repaired`() {
        for (colour in listOf(0xFFE8743B, 0xFF0EA5A5, 0xFFD97706, 0xFF777777).map { it.toInt() }) {
            val fixed = bubbleRepairOf(colour, BubbleFill.SOLID) ?: colour
            assertTrue(contrast(readableOn(Color(fixed)), Color(fixed)) >= 4.5f)
            assertNull(bubbleRepairOf(colour, BubbleFill.OUTLINE))
        }
        assertNull(darkRepairOf(LookSettings(darkAccent = 0xFFA99EF5.toInt())))
        val violet = LookSettings(darkAccent = 0xFF5A48E0.toInt())
        assertNull(darkRepairOf(violet.copy(darkAccent = darkRepairOf(violet)!!)))
    }

    @Test fun `the photo behind Home stays on the phone`() {
        val look = LookSettings(homePhoto = ChatWallpaper.Photo("file:///secret/home.jpg"))
        assertFalse("secret" in themeText(look))
        assertEquals(look.homePhoto, themeFrom(themeText(LookSettings()), look)!!.homePhoto)
        assertEquals(look.homePhoto, LookPreset.CLASSIC.applyTo(look).homePhoto)
    }

    @Test fun `each Indian script shows a letter of its own`() {
        val languages = listOf("hi", "mr", "bn", "ta", "te", "kn", "ml", "gu", "pa")
        assertTrue(languages.all { sampleLetters(it).length == 4 })
        assertEquals("Aa", sampleLetters("en"))
        assertEquals(8, languages.map { sampleLetters(it) }.distinct().size)
    }
}
