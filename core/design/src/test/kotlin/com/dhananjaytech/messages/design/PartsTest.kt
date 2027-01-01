package com.dhananjaytech.messages.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.component.Amount
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.Avatar
import com.dhananjaytech.messages.design.component.CategoryRail
import com.dhananjaytech.messages.design.component.ChoiceChip
import com.dhananjaytech.messages.design.component.CodeTicket
import com.dhananjaytech.messages.design.component.DetailHeader
import com.dhananjaytech.messages.design.component.FilterChip
import com.dhananjaytech.messages.design.component.IconTile
import com.dhananjaytech.messages.design.component.MessageRow
import com.dhananjaytech.messages.design.component.Money
import com.dhananjaytech.messages.design.component.Page
import com.dhananjaytech.messages.design.component.RailState
import com.dhananjaytech.messages.design.component.RailTab
import com.dhananjaytech.messages.design.component.ReorderGrip
import com.dhananjaytech.messages.design.component.ReorderList
import com.dhananjaytech.messages.design.component.SectionBand
import com.dhananjaytech.messages.design.component.SelectCircle
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.SimTag
import com.dhananjaytech.messages.design.component.SmallButton
import com.dhananjaytech.messages.design.component.SolidTile
import com.dhananjaytech.messages.design.component.SwipeAction
import com.dhananjaytech.messages.design.component.SwipeRow
import com.dhananjaytech.messages.design.component.TicketSize
import com.dhananjaytech.messages.design.component.cardSlice
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.TileIcon
import com.dhananjaytech.messages.design.icon.categoryIcon
import com.dhananjaytech.messages.design.icon.spendIcon
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.design.theme.IconStyle
import com.dhananjaytech.messages.design.theme.MoneyColours
import com.dhananjaytech.messages.design.theme.MotionLevel
import com.dhananjaytech.messages.design.theme.RowStyle
import com.dhananjaytech.messages.design.theme.TextWeight
import com.dhananjaytech.messages.design.theme.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The parts that the feature modules asked for. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w392dp-h850dp-xhdpi")
class PartsTest {
    @get:Rule val rule = createComposeRule()

    private val light = DesignSpec(mode = ThemeMode.Light)
    private val dark = DesignSpec(mode = ThemeMode.Dark)
    private fun shoot(name: String) = rule.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")

    private fun sheetCloses(level: MotionLevel) {
        var open by mutableStateOf(true)
        var after = 0
        rule.setContent {
            AppTheme(light.copy(motion = level)) { if (open) AppSheet({ open = false }, title = "Filter") { closer -> SettingRow("Done", onClick = { closer.close { after++ } }) } }
        }
        rule.onNodeWithText("Done").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Done").assertDoesNotExist()
        assertEquals(1, after)
    }

    @Test fun `a sheet closes with motion Full`() = sheetCloses(MotionLevel.Full)
    @Test fun `a sheet closes with motion Reduced`() = sheetCloses(MotionLevel.Reduced)
    @Test fun `a sheet closes with motion Off`() = sheetCloses(MotionLevel.Off)

    @Test fun `the user's swipe distance counts`() {
        var done = 0
        rule.setContent {
            AppTheme(light) {
                SwipeRow(SwipeAction("Read", LineIcons.MailOpen, Color.Blue) { done++ }, null, Modifier.testTag("row"), share = 0.6f) { SettingRow("Row") }
            }
        }
        fun drag(part: Float) = rule.onNodeWithTag("row").performTouchInput { down(center); repeat(10) { moveBy(Offset(width * part / 10, 0f)) }; up() }
        drag(0.45f)
        rule.waitForIdle()
        assertEquals("not far enough", 0, done)
        drag(0.75f)
        rule.waitForIdle()
        assertEquals(1, done)
    }

    @Test fun `a drag that the system stops changes nothing`() {
        var saved = 0
        var items by mutableStateOf(listOf("Personal", "Bills", "Orders"))
        rule.setContent {
            AppTheme(light) { AppCard { ReorderList(items, { it }, { items = it; saved++ }) { item, handle, _ -> SettingRow(item, Modifier.testTag("row $item"), trailing = { ReorderGrip(handle, Modifier.testTag(item)) }) } } }
        }
        val grip = rule.onNodeWithTag("Personal", useUnmergedTree = true)
        grip.performTouchInput { down(center); repeat(24) { moveBy(Offset(0f, 5f * density)) } }
        grip.performTouchInput { cancel() }
        rule.waitForIdle()
        assertEquals(0, saved)
        fun top(name: String) = rule.onNodeWithTag("row $name").fetchSemanticsNode().positionInRoot.y
        assertTrue("the old order is back", top("Personal") < top("Bills") && top("Bills") < top("Orders"))
    }

    @Test fun rail() {
        val state = RailState()
        var picked = -1
        val tabs = listOf(
            RailTab("all", "All", Color(0xFF5A48E0), LineIcons.Message.ref), RailTab("bills", "Bills", Color(0xFFC98A12), CategoryIcon.Bills.ref, 3, "Bills, 3 unread"),
            RailTab("travel", "Travel", Color(0xFF0B7A75), CategoryIcon.Travel.ref), RailTab("orders", "Orders", Color(0xFF8A5A2B), CategoryIcon.Shopping.ref),
            RailTab("offers", "Offers", Color(0xFFB0467F), CategoryIcon.GiftsRewards.ref), RailTab("spam", "Spam", Color(0xFFC53434), LineIcons.ShieldAlert.ref),
        )
        rule.setContent {
            AppTheme(light) {
                Column {
                    CategoryRail(tabs, { 0f }, { picked = it }, state = state)
                    CategoryRail(tabs, { 1f }, { picked = it }, iconsOnly = true)
                }
            }
        }
        rule.waitForIdle()
        shoot("rail")
        val bills = state.centre("bills")!!
        assertTrue("inside the screen, right of All", bills.x > state.centre("all")!!.x && bills.x < 784f)
        assertTrue("a tab that is scrolled away is at the end", state.centre("spam")!!.x in 700f..784f)
        assertNull(RailState().centre("bills"))
        rule.onNodeWithContentDescription("Travel").performClick()
        assertEquals("an icon alone still has a name", 2, picked)
        state.land("bills")
        rule.waitForIdle()
    }

    @Test fun chips() {
        var paid = 0
        var cleared = 0
        rule.setContent {
            AppTheme(light) {
                Column(Modifier.padding(13.dp), Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip("Person", null, {}, {})
                        FilterChip("SIM", "Airtel", {}, { cleared++ })
                        FilterChip("Unread", "Unread", {}, {}, menu = false)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { ChoiceChip("1 day before", true, {}, many = true); ChoiceChip("Same day", false, {}, many = true) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { SimTag(Jio); SimTag(Jio, short = true); SimTag(Jio.copy(short = "Wk"), short = true) }
                    DetailHeader("₹1,240", "Tata Power", CategoryIcon.Electricity.color, null, struck = true)
                    AppCard { SettingRow("Tata Power", onClick = {}, trailing = { SmallButton("Mark paid", { paid++ }, spoken = "Mark Tata Power paid") }) }
                }
            }
        }
        shoot("chips")
        val day = rule.onNodeWithText("1 day before")
        day.assertIsOn()
        assertEquals(Role.Checkbox, day.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
        rule.onNodeWithContentDescription("Mark Tata Power paid").performClick()
        rule.onNodeWithContentDescription("Clear SIM").performClick()
        assertEquals(1, paid)
        assertEquals(1, cleared)
    }

    @Test fun ticketSizes() {
        rule.setContent {
            AppTheme(light) {
                Page {
                    Column(Modifier.padding(13.dp), Arrangement.spacedBy(12.dp)) {
                        CodeTicket(MyntraPay, "482 916", "HDFC Bank · 4:08 left", {}, size = TicketSize.Small)
                        CodeTicket(MyntraPay, "482 916", "HDFC Bank · 4:08 left", {}, size = TicketSize.Small, copied = true)
                        CodeTicket(MyntraPay, "482 916", "HDFC Bank · 4:08 left", {})
                        CodeTicket(MyntraPay, "482 916", "HDFC Bank · 4:08 left", {}, size = TicketSize.Large)
                        CodeTicket("Net banking", "4829 1634 07", "HDFC Bank", {}, Modifier.width(292.dp))
                    }
                }
            }
        }
        shoot("ticket_sizes")
    }

    @androidx.compose.runtime.Composable
    private fun Slices(spec: DesignSpec) = AppTheme(spec) {
        Column {
            SectionBand("Today", Modifier.cardSlice(first = true, last = false, band = true), end = { SelectCircle(true) })
            MessageRow("HDFC Bank", AnnotatedString("Paid to DMart"), "9:18 AM", { IconTile(CategoryIcon.Groceries.ref) }, {}, Modifier.cardSlice(false, false), trailing = { Amount("−₹1,856", Money.Out) })
            MessageRow("Google", AnnotatedString("Your code is hidden"), "9:02 AM", { IconTile(TileIcon.PrivacyLock.ref) }, {}, Modifier.cardSlice(false, false), unread = 1, divider = true)
            MessageRow("Rohan Kulkarni", AnnotatedString("See you there"), "8:41 AM", { Avatar("Rohan Kulkarni") }, {}, Modifier.cardSlice(false, true), divider = true, trailing = { Amount("+₹500", Money.In) })
        }
    }

    private val rowLooks = listOf(
        light, light.copy(rowStyle = RowStyle.OwnCards, iconStyle = IconStyle.OneColour, moneyColours = MoneyColours.OrangeBlue),
        light.copy(rowStyle = RowStyle.Plain, iconStyle = IconStyle.Line, moneyColours = MoneyColours.None, textWeight = TextWeight.Light),
        light.copy(dividers = false, textWeight = TextWeight.Bold, lineSpacing = 1.4f),
    )

    @Test @Config(qualifiers = "w392dp-h1160dp-xhdpi") fun rowStylesLight() = rowStyles("light", rowLooks)
    @Test @Config(qualifiers = "w392dp-h1160dp-xhdpi") fun rowStylesDark() = rowStyles("dark", rowLooks.map { it.copy(mode = ThemeMode.Dark, darkAccent = Color(0xFFFFC873)) })

    private fun rowStyles(name: String, looks: List<DesignSpec>) {
        rule.setContent {
            AppTheme(looks.first()) {
                Page {
                    Column(Modifier.padding(13.dp), Arrangement.spacedBy(14.dp)) {
                        looks.forEach { Slices(it) }
                        AppTheme(looks[1]) { AppCard { SettingRow("Colour", leading = { SolidTile(LineIcons.Palette.ref, color = Color(0xFFB0467F)) }, onClick = {}) } }
                    }
                }
            }
        }
        shoot("rows_$name")
    }

    @Test fun `slices look like one card`() {
        rule.setContent {
            AppTheme(light) {
                Page {
                    Column(Modifier.padding(13.dp), Arrangement.spacedBy(14.dp)) {
                        AppCard(Modifier.testTag("card")) { SettingRow("One"); SettingRow("Two", divider = true); SettingRow("Three", divider = true) }
                        Column(Modifier.testTag("slices")) {
                            Box(Modifier.fillMaxWidth().cardSlice(true, false)) { SettingRow("One") }
                            Box(Modifier.fillMaxWidth().cardSlice(false, false)) { SettingRow("Two", divider = true) }
                            Box(Modifier.fillMaxWidth().cardSlice(false, true)) { SettingRow("Three", divider = true) }
                        }
                    }
                }
            }
        }
        fun picture(tag: String) = java.io.File("build/outputs/roborazzi/slices_$tag.png").let { file -> frame(file) { rule.onNodeWithTag(tag).captureRoboImage(file.path, it) } }
        val card = picture("card")
        val slices = picture("slices")
        assertEquals(card.height, slices.height)
        // The page's glow differs a little between the two places, so only the card itself is compared.
        for (y in 60 until card.height - 60 step 3) for (x in 4 until card.width - 4 step 5) assertEquals("at $x, $y", card.getPixel(x, y), slices.getPixel(x, y))
    }

    @Test fun `categories have one icon everywhere`() {
        assertEquals(CategoryIcon.Bills.ref, categoryIcon("bills"))
        assertEquals(CategoryIcon.Education.ref, categoryIcon("Education"))
        assertEquals(LineIcons.Train.ref, categoryIcon("train"))
        assertEquals(CategoryIcon.Taxi, spendIcon("transport"))
        assertEquals(CategoryIcon.Bills, spendIcon("credit_card_bill"))
        assertNull(spendIcon("nothing like this"))
        assertEquals(CategoryIcon.Services.ref, categoryIcon("services"))
    }
}
