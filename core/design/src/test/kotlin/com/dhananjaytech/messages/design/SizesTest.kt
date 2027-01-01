package com.dhananjaytech.messages.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.AnnotatedString
import com.dhananjaytech.messages.design.component.Avatar
import com.dhananjaytech.messages.design.component.CopyChip
import com.dhananjaytech.messages.design.component.MessageRow
import com.dhananjaytech.messages.design.component.OrdersColor
import com.dhananjaytech.messages.design.theme.AccentSwatch
import com.dhananjaytech.messages.design.theme.ListDensity
import com.dhananjaytech.messages.design.theme.tonesOf
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.unit.height
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.Page
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.TextAction
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.design.theme.ThemeMode
import com.dhananjaytech.messages.testing.assertSizes
import com.dhananjaytech.messages.testing.sizeProblems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Report 08: no text under 11 sp, nothing to tap under 48 dp, and rows that stay as low as the list asks. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h3000dp-xhdpi")
class SizesTest {
    @get:Rule val rule = createComposeRule()
    private val light = DesignSpec(mode = ThemeMode.Light)

    private fun check(content: @Composable () -> Unit) {
        rule.setContent { AppTheme(light) { Box(Modifier.width(392.dp)) { content() } } }
        rule.waitForIdle()
        rule.assertSizes()
    }

    @Test fun inbox() = check { Inbox() }
    @Test fun settings() = check { Settings() }
    @Test fun detail() = check { Detail() }
    @Test fun controls() = check { Controls() }
    @Test fun overlays() = check { Overlays() }

    /** `code_chip.png`. The chip is higher than a line of text; it may touch neither the SIM above it nor the row below. */
    @Test fun `the code chip stays clear of the SIM and does not make the row higher`() {
        data class Case(val density: ListDensity, val text: Float, val chip: Color)
        val otp = AccentSwatch.Violet.light
        val cases = listOf(ListDensity.Compact, ListDensity.Cosy, ListDensity.Roomy)
            .flatMap { d -> listOf(1f, 1.3f).flatMap { t -> listOf(otp, OrdersColor.Category).map { Case(d, t, it) } } }
        rule.setContent {
            Column(Modifier.width(392.dp)) {
                cases.forEachIndexed { i, c ->
                    AppTheme(light.copy(density = c.density, textScale = c.text)) {
                        val leading: @Composable () -> Unit = { Avatar("Google", size = AppTheme.sizes.avatar) }
                        val words = AnnotatedString("Your code")
                        Box(Modifier.background(Color.White)) { MessageRow("Google", words, "8:20 AM", leading, {}, Modifier.testTag("chip$i"), sim = Airtel, divider = true) { CopyChip("482 916", c.chip, {}) } }
                        if (i == 0 || cases[i - 1].let { it.density != c.density || it.text != c.text }) Box(Modifier.requiredHeight(0.dp)) {
                            MessageRow("Google", words, "8:20 AM", leading, {}, Modifier.wrapContentHeight(unbounded = true).testTag("plain$i").alpha(0f), sim = Airtel)
                        }
                    }
                }
            }
        }
        val picture = frame(File("build/outputs/roborazzi/code_chip.png")) { rule.onRoot().captureRoboImage("build/outputs/roborazzi/code_chip.png", it) }
        fun soft(color: Color) = tonesOf(color, Color.White, dark = false).soft.toArgb()
        val found = cases.mapIndexed { i, c ->
            val row = rule.onNodeWithTag("chip$i").fetchSemanticsNode().boundsInRoot
            fun lines(color: Int) = (row.top.toInt() until row.bottom.toInt()).filter { y -> (0 until picture.width).count { picture.getPixel(it, y) == color } >= 4 }
            val chip = lines(soft(c.chip))
            val tag = lines(soft(Airtel.color))
            val above = (chip.first() - tag.last() - 1) / 2f
            val below = (row.bottom - chip.last() - 1) / 2f
            val plain = if (i % 2 == 0) rule.onNodeWithTag("plain$i").fetchSemanticsNode().size.height else null
            Triple("$c: $above dp above, $below below, row ${row.height / 2}, without chip ${plain?.div(2f)}", above >= 3f && below >= 3f, plain == null || plain == row.height.toInt())
        }
        assertTrue(found.joinToString("\n") { it.first }, found.all { it.second && it.third })
    }

    @Test fun `the test finds small text and small buttons`() {
        rule.setContent {
            AppTheme(light) {
                Page { Column { AppText("Tiny", style = AppTheme.type.meta.copy(fontSize = 9.sp)); Box(Modifier.size(20.dp).tap("Close") {}) } }
            }
        }
        val problems = rule.sizeProblems()
        assertTrue(problems.toString(), problems.any { "Tiny" in it && "9.0 sp" in it } && problems.any { "Close" in it && "20 × 20" in it })
    }

    @Test fun `the text button in a row is hit beside its letters and does not make the row higher`() {
        var undo = 0
        var opened = 0
        rule.setContent {
            AppTheme(light) {
                Page {
                    SettingRow("Rohan Kulkarni", Modifier.testTag("row"), trailing = { TextAction("Undo", { undo++ }) }, onClick = { opened++ })
                }
            }
        }
        val row = rule.onNodeWithTag("row").getBoundsInRoot()
        val word = rule.onNodeWithText("Undo", useUnmergedTree = true).getBoundsInRoot()
        assertTrue("row ${row.height}", row.height <= 53.dp)
        val x = (word.left.value + word.right.value) / 2
        rule.onRoot().performTouchInput { down(Offset(x * 2, (row.top.value + 4) * 2)); up() }
        rule.waitForIdle()
        assertEquals(1 to 0, undo to opened)
    }
}
