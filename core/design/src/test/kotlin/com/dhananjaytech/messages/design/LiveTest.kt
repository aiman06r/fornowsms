package com.dhananjaytech.messages.design

import org.junit.Assert.assertFalse
import com.dhananjaytech.messages.design.component.MenuItem
import com.dhananjaytech.messages.design.component.AppDialog
import com.dhananjaytech.messages.design.component.AppMenu
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.component.*
import com.dhananjaytech.messages.design.glass.BottomDock
import com.dhananjaytech.messages.design.glass.DockButton
import com.dhananjaytech.messages.design.glass.glassBackdrop
import com.dhananjaytech.messages.design.glass.rememberGlassBackdrop
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.design.theme.MotionLevel
import com.dhananjaytech.messages.design.theme.ThemeMode
import com.dhananjaytech.messages.testing.intoView
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The components under a finger, and pictures of the glass bar and the overlays while they move. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w392dp-h850dp-xhdpi")
class LiveTest {
    @get:Rule val rule = createComposeRule()

    private val light = DesignSpec(mode = ThemeMode.Light)
    private val dark = DesignSpec(mode = ThemeMode.Dark)
    private fun file(name: String) = "build/outputs/roborazzi/$name.png"

    private fun bar(spec: DesignSpec): () -> Int {
        var page by mutableIntStateOf(0)
        rule.setContent {
            AppTheme(spec) {
                val backdrop = rememberGlassBackdrop()
                Box(Modifier.fillMaxSize()) {
                    Page(Modifier.glassBackdrop(backdrop)) { Column(Modifier.padding(13.dp)) { repeat(3) { AppCard(Modifier.padding(bottom = 10.dp)) { Rows() } } } }
                    BottomDock(Tabs, page, { page = it }, DockButton(LineIcons.Pencil, "New message") {}, Modifier.align(Alignment.BottomCenter).testTag("bar"), backdrop)
                }
            }
        }
        return { page }
    }

    private fun scrub(name: String, spec: DesignSpec) {
        val page = bar(spec)
        rule.mainClock.autoAdvance = false
        val node = rule.onNodeWithTag("bar")
        node.performTouchInput { down(Offset(width * 0.14f, height * 0.4f)) }
        repeat(8) { node.performTouchInput { moveBy(Offset(width * 0.025f, 0f)) }; rule.mainClock.advanceTimeBy(16) }
        node.captureRoboImage(file("bar_${name}_moving"))
        rule.mainClock.advanceTimeBy(600)
        node.captureRoboImage(file("bar_${name}_held"))
        assertEquals("a slide only previews", 0, page())
        node.performTouchInput { up() }
        rule.mainClock.advanceTimeBy(32)
        assertEquals("lifting the finger opens the tab", 1, page())
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        node.captureRoboImage(file("bar_${name}_rest"))
    }

    @Test fun barLight() = scrub("light", light)
    @Test fun barDark() = scrub("dark", dark)
    @Test @Config(sdk = [30]) fun barWithoutShader() = scrub("api30", light)
    @Test fun barReduced() = scrub("reduced", light.copy(motion = MotionLevel.Reduced))

    @Test fun barTapTravels() {
        val page = bar(light)
        rule.mainClock.autoAdvance = false
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.mainClock.advanceTimeBy(100)
        assertEquals(3, page())
        rule.onNodeWithTag("bar").captureRoboImage(file("bar_light_travel"))
    }

    @Test fun sheetOpensAndCloses() {
        var open by mutableStateOf(true)
        rule.setContent {
            AppTheme(light) {
                Page { Column(Modifier.padding(13.dp)) { AppCard { Rows() } } }
                if (open) AppSheet({ open = false }, title = "Filter") { closer ->
                    SettingRow("Has a code", onClick = {}, leading = { IconTile(LineIcons.Key.ref, size = 36.dp) })
                    AppButton("Done", { closer.close { } })
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Has a code").assertIsDisplayed()
        captureScreenRoboImage(file("sheet_light"))
        rule.onNodeWithText("Done").performClick()
        rule.waitForIdle()
        assertTrue(!open)
    }

    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun longBackupQuestionCanBeAnsweredAtDoubleTextSize() {
        var deleted = false
        rule.setContent {
            AppTheme(light.copy(textScale = 2f)) {
                AppDialog("Delete all backups on Google Drive", {}, "Delete", { deleted = true },
                    text = (1..20).joinToString { "Test phone $it" }, cancel = "Cancel", danger = true)
            }
        }
        rule.onNodeWithText("Cancel").intoView().assertIsDisplayed()
        rule.onNodeWithText("Delete").intoView().assertIsDisplayed().performClick()
        rule.runOnIdle { assertTrue(deleted) }
    }

    @Test fun dialogAndToast() {
        var asking by mutableStateOf(true)
        var undone = false
        val toast = ToastState()
        rule.setContent {
            AppTheme(dark) {
                Page {
                    Column(Modifier.padding(13.dp)) { AppCard { Rows() } }
                    ToastHost(toast, Modifier.align(Alignment.BottomCenter).padding(bottom = 90.dp))
                }
                if (asking) AppDialog("Delete for ever?", { asking = false }, "Delete", { asking = false; toast.show("Deleted", "Undo") { undone = true } }, cancel = "Cancel", danger = true)
            }
        }
        rule.waitForIdle()
        captureScreenRoboImage(file("dialog_dark"))
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText("Delete").performClick()
        rule.mainClock.advanceTimeBy(700)
        captureScreenRoboImage(file("toast_dark"))
        rule.onNodeWithText("Undo").performClick()
        rule.mainClock.advanceTimeBy(700)
        assertTrue(undone)
        rule.onNodeWithText("Deleted").assertDoesNotExist()
    }

    @Test fun menuOpensByItsButton() {
        var picked = ""
        rule.setContent {
            AppTheme(light) {
                var open by remember { mutableStateOf(false) }
                Page {
                    PageHeader("Aai", onBack = {}, actions = {
                        Box {
                            RoundButton(LineIcons.More, "More", { open = true })
                            AppMenu(open, { open = false }, listOf(MenuItem("Mute", LineIcons.Mute) { picked = "mute" }, MenuItem("Block and report", LineIcons.ShieldAlert, danger = true) {}))
                        }
                    })
                }
            }
        }
        rule.onNodeWithContentDescription("More").performClick()
        rule.waitForIdle()
        captureScreenRoboImage(file("menu_light"))
        rule.onNodeWithText("Mute").performClick()
        rule.waitForIdle()
        assertEquals("mute", picked)
        rule.onNodeWithText("Mute").assertDoesNotExist()
    }

    @Test fun swipeActsOnlyPastItsTriggerPoint() {
        var archived = 0
        rule.setContent {
            AppTheme(light) {
                Page {
                    SwipeRow(SwipeAction("Read", LineIcons.MailOpen, AppTheme.colors.accent) { archived++ }, null, Modifier.testTag("row")) {
                        MessageRow("Aai", AnnotatedString("Lunch?"), "9:32", { Avatar("Aai") }, {}, Modifier.sky())
                    }
                }
            }
        }
        val row = rule.onNodeWithTag("row")
        fun drag(by: Float) = row.performTouchInput { down(Offset(20f, centerY)); repeat(10) { moveBy(Offset(by * density / 10, 0f)) }; up() }
        drag(70f)
        rule.waitForIdle()
        assertEquals(0, archived)
        row.performTouchInput { down(Offset(20f, centerY)); repeat(10) { moveBy(Offset(13f * density, 0f)) } }
        rule.onRoot().captureRoboImage(file("swipe_light"))
        row.performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(1, archived)
        drag(-200f)
        rule.waitForIdle()
        assertEquals("no action on that side", 1, archived)
    }

    @Test fun reorderKeepsTheNewOrder() {
        var items by mutableStateOf(listOf("Personal", "Bills", "Orders"))
        rule.setContent {
            AppTheme(light) {
                Page { AppCard { ReorderList(items, { it }, { items = it }) { item, handle, _ -> SettingRow(item, trailing = { ReorderGrip(handle, Modifier.testTag(item)) }) } } }
            }
        }
        val grip = rule.onNodeWithTag("Personal", useUnmergedTree = true)
        grip.performTouchInput { down(center); repeat(24) { moveBy(Offset(0f, 5f * density)) } }
        rule.onRoot().captureRoboImage(file("reorder_light"))
        grip.performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(listOf("Bills", "Orders", "Personal"), items)
    }

    @Test fun reorderScrollsThePageAtItsEdge() {
        var items by mutableStateOf(List(20) { "Tab ${it + 1}" })
        val scroll = ScrollState(0)
        rule.setContent {
            AppTheme(light) {
                Page {
                    Column(Modifier.height(400.dp).verticalScroll(scroll).padding(13.dp)) {
                        AppCard { ReorderList(items, { it }, { items = it }) { item, handle, _ -> SettingRow(item, trailing = { ReorderGrip(handle, Modifier.testTag(item)) }) } }
                    }
                }
            }
        }
        val grip = rule.onNodeWithTag("Tab 2", useUnmergedTree = true)
        rule.mainClock.autoAdvance = false
        grip.performTouchInput { down(center); repeat(33) { moveBy(Offset(0f, 9f * density)) } }
        repeat(60) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }
        val early = scroll.value
        assertTrue("the page goes on while the finger rests at the edge: $early", early > 100)
        rule.onRoot().captureRoboImage(file("reorder_edge"))
        repeat(200) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }
        assertTrue("it stops when the last row is there: ${scroll.value} of ${scroll.maxValue}", scroll.maxValue - scroll.value in 0..(26 * 2))
        grip.performTouchInput { up() }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertTrue("it lands near the end: ${items.indexOf("Tab 2")}", items.indexOf("Tab 2") >= 17)
        assertEquals(20, items.toSet().size)
    }

    @Test fun copyChipIsEasyToHitAndKeepsTheRowLow() {
        var copied = 0
        var opened = 0
        rule.setContent {
            AppTheme(light) {
                Page {
                    AppCard {
                        MessageRow("Amazon", AnnotatedString("Desk lamp"), "8:20", { Avatar("Amazon") }, { opened++ }, Modifier.testTag("row"), trailing = { CopyChip("6071", AppTheme.colors.accent, { copied++ }) })
                    }
                }
            }
        }
        val chip = rule.onNodeWithContentDescription("Copy 6071", useUnmergedTree = true)
        chip.assertHeightIsAtLeast(48.dp)
        chip.performTouchInput { down(Offset(centerX, 2f)); up() }
        rule.waitForIdle()
        assertEquals(1 to 0, copied to opened)
        assertTrue(rule.onNodeWithTag("row").fetchSemanticsNode().size.height <= 74 * 2)
    }

    @Test fun `a long press on a tab opens its menu and does not choose the tab`() {
        var held = -1
        var chosen = -1
        val tabs = listOf(RailTab("a", "Personal", Color.Blue), RailTab("b", "Offers", Color.Red))
        rule.setContent { AppTheme(light) { Page { CategoryRail(tabs, { 0f }, { chosen = it }, onHold = { held = it }, holdLabel = "Options") } } }
        val offers = rule.onNodeWithText("Offers")
        offers.performTouchInput { longClick() }
        assertEquals(1 to -1, held to chosen)
        assertEquals("Options", offers.fetchSemanticsNode().config[SemanticsActions.OnLongClick].label)
        offers.performClick()
        assertEquals(1, chosen)
    }

    @Test fun `a row can be bold without a dot`() {
        var plain = 0
        var dot = 0
        rule.setContent {
            AppTheme(light) {
                Page {
                    MessageRow("Shop", AnnotatedString("Sale"), "8:20", {}, {}, bold = true, badgeModifier = Modifier.onPlaced { plain++ })
                    MessageRow("Asha", AnnotatedString("Hello"), "8:21", {}, {}, unread = 1, badgeModifier = Modifier.onPlaced { dot++ })
                }
            }
        }
        rule.waitForIdle()
        assertEquals("no dot", 0, plain)
        assertTrue("a dot", dot > 0)
    }

    @Test fun `a menu runs the choice at once and closes by itself`() {
        var open by mutableStateOf(true)
        var muted = 0
        rule.mainClock.autoAdvance = false
        rule.setContent { AppTheme(light) { Page { Box { AppMenu(open, { open = false }, listOf(MenuItem("Mute") { muted++ })) } } } }
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithText("Mute").performClick()
        rule.mainClock.advanceTimeByFrame()
        assertEquals("at the tap", 1, muted)
        rule.onNodeWithText("Mute").performClick()
        rule.mainClock.advanceTimeBy(48)
        rule.onNodeWithText("Mute").assertExists()
        rule.mainClock.advanceTimeBy(200)
        rule.onNodeWithText("Mute").assertDoesNotExist()
        assertEquals("a menu that goes takes no second tap", 1, muted)
        rule.runOnIdle { open = true }
        // The clock stands still, so the news of the change must reach Compose first.
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithText("Mute").performClick()
        assertEquals("it opens again", 2, muted)
    }

    @Test fun `a question acts at once and leaves softly`() {
        var asked by mutableStateOf(true)
        var deleted = 0
        rule.mainClock.autoAdvance = false
        rule.setContent { AppTheme(light) { Page { if (asked) AppDialog("Delete?", { asked = false }, "Delete", { deleted++ }, cancel = "Cancel", danger = true) } } }
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithText("Delete").performClick()
        assertEquals("at the tap", 1, deleted)
        rule.onNodeWithText("Cancel").performClick()
        rule.mainClock.advanceTimeBy(48)
        assertTrue("it still fades", asked)
        rule.onNodeWithText("Delete").performClick()
        assertEquals("no action while it goes", 1, deleted)
        rule.mainClock.advanceTimeBy(200)
        assertFalse(asked)
    }
}
