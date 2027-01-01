package com.dhananjaytech.messages.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import com.dhananjaytech.messages.design.component.*
import com.dhananjaytech.messages.design.glass.*
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.design.theme.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val Icons = listOf(LineIcons.Message, LineIcons.Bell, LineIcons.Wallet, LineIcons.Gear, LineIcons.Star)

private fun tabs(vararg labels: String) = labels.mapIndexed { i, label -> BarItem("$i", Icons[i], label, if (i == 0) 12 else 0) }

private val English = tabs("Messages", "Reminders", "Money", "Settings")
private val Five = tabs("Messages", "Reminders", "Money", "Settings", "Starred")
private val Tamil = tabs("செய்திகள்", "நினைவூட்டல்", "பணம்", "அமைப்புகள்")
private val Malayalam = tabs("സന്ദേശങ്ങൾ", "ഓർമ്മകൾ", "പണം", "ക്രമീകരണം")
private val Long = tabs("Nachrichten", "Erinnerungen", "Finanzen", "Einstellungen")

/** The bar and its round button, on every width and in long languages: `dock_*.png`. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w720dp-h1700dp-xhdpi")
class DockTest {
    @get:Rule val rule = createComposeRule()

    private val light = DesignSpec(mode = ThemeMode.Light)
    private val pencil = DockButton(LineIcons.Pencil, "New message") {}
    private val actions = listOf(
        BarAction(LineIcons.MailOpen, "Read") {}, BarAction(LineIcons.Pin, "Pin") {}, BarAction(LineIcons.Move, "Move") {},
        BarAction(LineIcons.Archive, "Archive") {}, BarAction(LineIcons.Trash, "Delete", danger = true) {},
    )

    @Composable
    private fun Stage(width: Int, items: List<BarItem>, selected: Int, spec: DesignSpec = light, labels: Boolean = true, tucked: Boolean = false, picks: Boolean = false, rtl: Boolean = false, button: DockButton? = pencil, atStart: Boolean = false, steady: Boolean = false) {
        val state = remember { DockState() }
        CompositionLocalProvider(LocalDock provides state, LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
            AppTheme(spec) {
                val backdrop = rememberGlassBackdrop()
                Box(Modifier.width(width.dp).height(112.dp).drawBehind { drawRect(Color(0xFF8A8D9A)) }.padding(bottom = 2.dp)) {
                    Page(Modifier.glassBackdrop(backdrop)) { AppCard(Modifier.padding(horizontal = 13.dp)) { Rows() } }
                    DockContent(tucked = { tucked }, actions = if (picks) actions else null)
                    BottomDock(items, selected, {}, button, Modifier.align(Alignment.BottomCenter), backdrop, labels = labels, buttonAtStart = atStart, steady = steady)
                }
            }
        }
    }

    private fun sheet(name: String, content: @Composable () -> Unit) {
        rule.setContent { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { content() } }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/dock_$name.png")
    }

    @Test fun widths() = sheet("widths") {
        Stage(392, English, 0)
        Stage(360, English, 1)
        Stage(320, English, 1)
        Stage(392, Five, 1)
        Stage(360, Five, 1)
        Stage(320, Five, 0)
        Stage(700, English, 2)
        Stage(392, English, 0, labels = false)
        Stage(392, English, 0, button = null)
        Stage(392, English, 2, button = null, steady = true)
        Stage(320, Long, 1)
        Stage(392, Long, 3)
    }

    @Test fun states() = sheet("states") {
        val dark = light.copy(mode = ThemeMode.Dark)
        Stage(392, English, 0, tucked = true)
        Stage(392, English, 0, picks = true)
        Stage(320, English, 0, picks = true)
        Stage(392, English, 1, dark)
        Stage(392, English, 0, dark, picks = true)
        Stage(392, English, 0, light.copy(mode = ThemeMode.Black))
        Stage(392, English, 1, rtl = true)
        Stage(360, English, 1, light.copy(textScale = 2f))
        Stage(360, English, 0, light.copy(textScale = 2f), picks = true)
        Stage(392, English, 2, light.copy(glass = 0f))
    }

    @Test fun leftHand() = sheet("left_hand") {
        Stage(392, English, 0, atStart = true)
        Stage(320, English, 1, atStart = true)
        Stage(392, English, 0, atStart = true, tucked = true)
        Stage(392, English, 0, atStart = true, picks = true)
        Stage(392, English, 1, atStart = true, rtl = true)
    }

    @Test fun languages() = sheet("languages") {
        Stage(392, Tamil, 1)
        Stage(360, Tamil, 1)
        Stage(320, Tamil, 1)
        Stage(392, Malayalam, 3)
        Stage(360, Malayalam, 0)
        Stage(320, Malayalam, 0)
        Stage(360, tabs("संदेश", "रिमाइंडर", "पैसे", "सेटिंग"), 1)
        Stage(360, tabs("پیغامات", "یاد دہانیاں", "رقم", "ترتیبات"), 1, rtl = true)
    }

    @Test fun `the button stands beside the bar at the same height`() {
        var width by mutableIntStateOf(320)
        rule.setContent { Stage(width, English, 0) }
        for (w in listOf(320, 360, 392, 430, 700)) {
            width = w
            rule.waitForIdle()
            val button = rule.onNodeWithContentDescription("New message").getUnclippedBoundsInRoot()
            val tab = rule.onNodeWithContentDescription("Settings").getUnclippedBoundsInRoot()
            assertTrue("$w: they do not touch", button.left - tab.right >= 6.dp)
            assertEquals("$w: same top", tab.top.value, button.top.value, 0.6f)
            assertEquals("$w: same bottom", tab.bottom.value, button.bottom.value, 0.6f)
            assertTrue("$w: a finger fits", tab.width >= 44.dp)
        }
    }

    @Test fun `the button can stand before the bar`() {
        rule.setContent { Stage(360, English, 0, atStart = true) }
        val button = rule.onNodeWithContentDescription("New message").getUnclippedBoundsInRoot()
        val tab = rule.onNodeWithContentDescription("Messages").getUnclippedBoundsInRoot()
        val last = rule.onNodeWithContentDescription("Settings").getUnclippedBoundsInRoot()
        assertTrue(tab.left - button.right >= 6.dp)
        assertTrue("inside the screen", button.left >= 8.dp && last.right <= 352.dp)
    }

    @Test fun `without its button the bar keeps its width and goes to the middle`() {
        var round by mutableStateOf<DockButton?>(pencil)
        var side by mutableStateOf(false)
        rule.setContent { Stage(392, English, 0, button = round, atStart = side, steady = true) }
        fun tab(name: String) = rule.onNodeWithContentDescription(name).getUnclippedBoundsInRoot()
        for (start in listOf(false, true)) {
            side = start
            round = pencil
            rule.waitForIdle()
            val first = tab("Messages")
            val last = tab("Settings")
            round = null
            rule.waitForIdle()
            assertEquals("same tabs", first.width.value, tab("Messages").width.value, 0.6f)
            assertEquals("same bar", (last.right - first.left).value, (tab("Settings").right - tab("Messages").left).value, 0.6f)
            assertEquals("in the middle", tab("Messages").left.value, 392f - tab("Settings").right.value, 1f)
            rule.onNodeWithContentDescription("New message").assertDoesNotExist()
            round = pencil
            rule.waitForIdle()
            assertEquals("back beside the button", first.left.value, tab("Messages").left.value, 0.6f)
        }
    }

    @Test fun `a page speaks to the dock`() {
        val dock = DockState()
        var page by mutableStateOf(0)
        var tucked by mutableStateOf(false)
        var picking by mutableStateOf(false)
        var pressed = ""
        rule.setContent {
            CompositionLocalProvider(LocalDock provides dock) {
                AppTheme(light) {
                    Box(Modifier.fillMaxSize().testTag("root")) {
                        if (page == 0) DockContent(tucked = { tucked }, actions = if (picking) listOf(BarAction(LineIcons.Trash, "Delete") { pressed = "delete" }) else null) { pressed = "top" }
                        else DockContent(DockButton(LineIcons.Plus, "Add reminder") { pressed = "add" })
                        BottomDock(English, page, { page = it }, DockButton(LineIcons.Pencil, "New message") { pressed = "new" }, Modifier.align(Alignment.BottomCenter))
                    }
                }
            }
        }
        rule.onNodeWithContentDescription("New message").performClick()
        assertEquals("new", pressed)
        rule.onNodeWithContentDescription("Messages").performClick()
        assertEquals("a tap on the open tab goes to the page", "top", pressed)

        tucked = true
        rule.waitForIdle()
        rule.onNodeWithContentDescription("New message").assertDoesNotExist()
        tucked = false

        picking = true
        rule.waitForIdle()
        assertTrue(dock.selecting)
        rule.onNodeWithContentDescription("Money").assertDoesNotExist()
        rule.onNodeWithContentDescription("New message").assertDoesNotExist()
        rule.onNodeWithText("Delete").performClick()
        assertEquals("delete", pressed)
        picking = false
        rule.waitForIdle()

        rule.onNodeWithContentDescription("Reminders").performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Reminders").assertIsSelected()
        rule.onNodeWithContentDescription("Add reminder").performClick()
        assertEquals("add", pressed)
        page = 0
        rule.waitForIdle()
        assertFalse(dock.selecting)
        rule.onNodeWithContentDescription("New message").assertExists()
    }

    @Test fun `labels shrink step by step and go last`() {
        // A word of n letters is n * size * 0.5 wide.
        fun fit(width: Float, vararg letters: Int) = fitLabels(letters.size, width, labelSteps(12f, latin = true)) { step ->
            FloatArray(letters.size) { letters[it] * step.size * if (step.tight) 0.46f else 0.5f }
        }
        val wide = fit(300f, 8, 9, 5, 8)
        assertTrue(wide.shown && wide.size == 12f && !wide.tight && wide.widths.all { it == 75f })
        assertTrue("letters closer together first", fit(228f, 8, 9, 5, 8).let { it.shown && it.tight && it.size == 12f })
        val shares = fit(240f, 10, 11, 4, 8)
        assertTrue("then longer words get more room", shares.shown && shares.size == 12f && shares.widths[1] > shares.widths[2] && shares.widths.min() >= 44f)
        assertTrue("then smaller text, but not under 11", fit(228f, 11, 12, 5, 8).let { it.shown && it.size == 11f })
        assertFalse("icons alone at last", fit(228f, 16, 16, 14, 14).shown)
    }
}
