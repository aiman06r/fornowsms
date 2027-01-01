package com.dhananjaytech.messages.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import com.dhananjaytech.messages.design.component.OrdersColor
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.component.ticketPaint
import com.dhananjaytech.messages.design.text.payAmount
import com.dhananjaytech.messages.design.text.payColours
import com.dhananjaytech.messages.design.text.payee
import com.dhananjaytech.messages.design.text.withPay
import com.dhananjaytech.messages.design.theme.Accent
import com.dhananjaytech.messages.design.theme.AccentSwatch
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.design.theme.MoneyColours
import com.dhananjaytech.messages.design.theme.Preset
import com.dhananjaytech.messages.design.theme.ThemeMode
import com.dhananjaytech.messages.design.theme.TicketStyle
import com.dhananjaytech.messages.design.theme.colorsNow
import com.dhananjaytech.messages.design.theme.contrast
import com.dhananjaytech.messages.design.theme.readOn
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The code of a payment: how much and to whom, found in every language and readable in every look. */
class PayWordsTest {
    private fun AnnotatedString.said() = payAmount?.let(text::substring) to payee?.let(text::substring)

    @Test fun `both are found in every language of the app`() {
        val files = File("src/main/res").listFiles { it: File -> it.name.startsWith("values") }.orEmpty().map { File(it, "strings.xml") }.filter { it.exists() }
        val forms = files.mapNotNull { file -> Regex("""name="common_amount_at">(.*?)<""").find(file.readText())?.groupValues?.get(1)?.replace("\\", "") }
        assertTrue("${forms.size} languages", forms.size >= 10)
        for (form in forms) assertEquals(form, "₹2,499" to "Myntra", form.format("₹2,499", "Myntra").withPay("₹2,499", "Myntra").said())
    }

    @Test fun `an SMS writes both in its own way`() {
        val sms = "Myntra: 482916 is your OTP for Rs 2,499.00 at MYNTRA. Do not share."
        val sum = sms.indexOf("Rs 2").let { it until it + "Rs 2,499.00".length }
        assertEquals("Rs 2,499.00" to "MYNTRA", sms.withPay(sum, "Myntra").said())
        assertEquals("only a whole word is a name", "₹90" to null, "₹90 for Gola tickets".withPay("₹90", "Ola").said())
        assertEquals("a name in the amount is none", "Rs 50" to "Rs", "Rs 50 to Rs".withPay(0..4, "Rs").said())
    }

    @Test fun `words that do not say the amount have no colours`() {
        val quiet = "Code for Myntra".withPay("₹2,499", "Myntra")
        assertEquals(null to null, quiet.said())
        assertEquals(quiet, quiet.payColours(Color.Red, Color.Blue))
        assertNull("Code for Myntra".withPay(null as String?, "Myntra").payAmount)
        assertEquals(2, "₹2,499 at Myntra".withPay("₹2,499", "Myntra").payColours(Color.Red, Color.Blue).spanStyles.size)
    }

    private val modes = listOf(ThemeMode.Light, ThemeMode.Dark, ThemeMode.Black)
    private val specs = AccentSwatch.entries.map { DesignSpec(accent = Accent.Swatch(it)) } + (0..345 step 15).map { DesignSpec(accent = Accent.Hue(it.toFloat(), 46f)) } +
        Preset.entries.map { it.applyTo(DesignSpec()) } + MoneyColours.entries.map { DesignSpec(moneyColours = it) }

    private fun check(name: String, ink: Color, on: Color) = contrast(ink, on).let { assertTrue("$name has contrast $it", it >= 4.5f) }

    @Test fun `both can be read on cards, on grey and on the page`() {
        for (spec in specs) for (mode in modes) {
            val c = colorsNow(spec, mode, null)
            val name = "${spec.accent} ${spec.moneyColours} $mode"
            for (ground in listOf(c.card, c.track, c.background)) {
                check("$name amount", c.moneyOut.readOn(ground), ground)
                check("$name merchant", c.payee.readOn(ground), ground)
            }
            assertEquals("$name: as it is on a card", c.moneyOut, c.moneyOut.readOn(c.card))
            assertNotEquals("$name: two colours", c.moneyOut, c.payee)
        }
    }

    @Test fun `both can be read on every ticket`() {
        val own = with(TileTint) { listOf(Blue, Teal, Green, Red, Pink, Violet, Brown, Grey) } + OrdersColor.Ticket + Color.Unspecified
        for (spec in specs) for (mode in modes) for (style in TicketStyle.entries) for (color in own) {
            val paint = ticketPaint(style, colorsNow(spec, mode, null), color)
            val name = "$style ${spec.accent} ${spec.moneyColours} $mode $color"
            check("$name amount", paint.onLabel, paint.label)
            // Where white itself is hardly readable, white is the best there is.
            val room = paint.fill.minOf { contrast(paint.ink, it.second) }
            for ((_, ground) in paint.fill) if (paint.payee != Color.White) check("$name merchant", paint.payee, ground)
            if (room >= 5.2f) assertNotEquals("$name: the merchant stands out", paint.ink, paint.payee)
        }
    }
}

/** Every text size of a screen comes from `AppType`, so that a change there reaches all pages. */
class OwnSizesTest {
    private val number = Regex("""\d\.sp\b""")
    private val size = Regex("""fontSize\s*=(?!=)""")
    private val weight = Regex("""type\.\w+\.copy\([^)]*fontWeight""")

    @Test fun `no page has a text size of its own`() {
        val sources = File("../../feature").listFiles().orEmpty().map { File(it, "src/main/kotlin") } + File("../../app/src/main/kotlin")
        val files = sources.flatMap { it.walkTopDown().filter { file -> file.extension == "kt" } }
        assertTrue("${files.size} files", files.size > 100)
        val found = files.flatMap { file ->
            file.readLines().mapIndexedNotNull { at, line ->
                // Allowed: a size made from the style's own, letters in a tile that does not grow, and text that shrinks to fit.
                val own = (number.containsMatchIn(line) && "TextAutoSize" !in line) || (size.containsMatchIn(line) && ".fontSize" !in line && "asTextSize()" !in line) || weight.containsMatchIn(line)
                if (own) "${file.name}:${at + 1} ${line.trim()}" else null
            }
        }
        assertEquals("Use a style of AppType", emptyList<String>(), found)
    }
}
