package com.dhananjaytech.messages.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.component.*
import com.dhananjaytech.messages.design.glass.BarAction
import com.dhananjaytech.messages.design.glass.BarItem
import com.dhananjaytech.messages.design.glass.BottomDock
import com.dhananjaytech.messages.design.glass.DockButton
import com.dhananjaytech.messages.design.glass.DockContent
import com.dhananjaytech.messages.design.glass.DockState
import com.dhananjaytech.messages.design.glass.GlassActionBar
import com.dhananjaytech.messages.design.glass.LocalDock
import com.dhananjaytech.messages.design.glass.glassBackdrop
import com.dhananjaytech.messages.design.glass.rememberGlassBackdrop
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.TileIcon
import com.dhananjaytech.messages.design.motion.RollingText
import com.dhananjaytech.messages.design.motion.Stamp
import com.dhananjaytech.messages.design.motion.StrikeText
import com.dhananjaytech.messages.design.theme.AccentSwatch
import com.dhananjaytech.messages.design.text.withPay
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.defaultSimColour

/** What the code of a payment is for. */
internal val MyntraPay = "₹2,499 at Myntra".withPay("₹2,499", "Myntra")

// Every name, number and message here is invented.

internal val Airtel = SimStyle("Airtel", Color(defaultSimColour(0)))
internal val Jio = SimStyle("Jio", Color(defaultSimColour(1)))
internal val Tabs = listOf(
    BarItem("messages", LineIcons.Message, "Messages", 12, "12 unread"),
    BarItem("reminders", LineIcons.Bell, "Reminders"),
    BarItem("money", LineIcons.Wallet, "Money"),
    BarItem("settings", LineIcons.Gear, "Settings"),
)

@Composable
internal fun WithBar(selected: Int, tucked: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val backdrop = rememberGlassBackdrop()
    Box {
        Page(Modifier.glassBackdrop(backdrop)) { Column(Modifier.fillMaxSize().wrapContentHeight(Alignment.Top, unbounded = true).padding(top = 28.dp), content = content) }
        CompositionLocalProvider(LocalDock provides remember { DockState() }) {
            DockContent(tucked = { tucked })
            BottomDock(Tabs, selected, {}, DockButton(LineIcons.Pencil, "New message") {}, Modifier.align(Alignment.BottomCenter), backdrop)
        }
    }
}

@Composable
internal fun Rows(selecting: Boolean = false) {
    val size = AppTheme.sizes.avatar
    MessageRow(
        "HDFC Bank", AnnotatedString("Paid to DMart"), "9:18 AM", { IconTile(CategoryIcon.Groceries.ref, color = CategoryIcon.Groceries.color, size = size) }, {},
        unread = 1, sim = Airtel, selecting = selecting, selected = selecting, trailing = { Amount("−₹1,856", Money.Out) },
    )
    MessageRow(
        "Tata Power", AnnotatedString("Due 28 Dec, in 3 days"), "8:55 AM", { IconTile(CategoryIcon.Electricity.ref, color = CategoryIcon.Electricity.color, size = size) }, {},
        unread = 1, sim = Airtel, divider = true, selecting = selecting, trailing = { Amount("₹2,084", Money.Plain) },
    )
    MessageRow(
        "Rohan Kulkarni", AnnotatedString("Sent you the final deck. Can you check it before the call?"), "8:41 AM", { Avatar("Rohan Kulkarni", size = size) }, {},
        unread = 1, sim = Jio, divider = true, selecting = selecting, selected = selecting,
    )
    MessageRow(
        "Amazon", AnnotatedString("Desk lamp, today by 7 PM"), "8:20 AM", { IconTile(CategoryIcon.Shopping.ref, color = CategoryIcon.Shopping.color, size = size) }, {},
        sim = Jio, divider = true, selecting = selecting, trailing = { CopyChip("6071", OrdersColor.Category, {}) },
    )
    MessageRow(
        "Priya", AnnotatedString("See you there"), "8:02 AM", { Avatar("Priya", size = size) }, {},
        sim = Jio, divider = true, starred = true, muted = true, selecting = selecting,
    )
}

@Composable
internal fun Inbox(copied: Boolean = false, composeOpen: Boolean = true) {
    Box {
        WithBar(0, tucked = !composeOpen) {
            PageHeader("Messages", actions = {
                SimSwitch("All", listOf(Airtel, Jio), 0, {})
                RoundButton(LineIcons.Search, "Search", {})
            })
            CategoryRail(
                listOf(
                    RailTab("all", "All", AppTheme.colors.accentTone),
                    RailTab("personal", "Personal", Color(0xFF7A5AE0), LineIcons.User.ref, 3),
                    RailTab("transactions", "Transactions", Color(0xFF2F8F4E), CategoryIcon.Cash.ref, 2),
                    RailTab("bills", "Bills", Color(0xFFC98A12), CategoryIcon.Bills.ref, 1),
                ),
                { 0f }, {},
                trailing = { Box(Modifier.size(48.dp).tap("All categories") {}, Alignment.Center) { AppIcon(LineIcons.Grid, tint = AppTheme.colors.inkSoft) } },
            )
            Column(Modifier.padding(horizontal = 13.dp, vertical = 8.dp), Arrangement.spacedBy(10.dp)) {
                CodeTicket(MyntraPay, "482 916", "HDFC Bank · 4:08 left", {}, timeLeft = 0.82f, copied = copied)
                AppCard {
                    SectionBand("Pinned", action = "Select")
                    MessageRow("Aai", AnnotatedString("Reach by 1, everyone is coming for lunch"), "9:32 AM", { Avatar("Aai", size = AppTheme.sizes.avatar) }, {}, unread = 2, pinned = true, sim = Airtel)
                }
                AppCard {
                    SectionBand("Today", action = "Select")
                    Rows()
                }
            }
        }
    }
}

@Composable
internal fun Settings() = WithBar(3) {
    PageHeader("Settings")
    Column(Modifier.padding(horizontal = 13.dp), Arrangement.spacedBy(12.dp)) {
        SearchField("", {}, "Search settings")
        AppCard {
            SettingRow("Notifications", value = "Working", leading = { SolidTile(TileIcon.Notifications.ref) }, onClick = {})
            SettingRow("Move from SMS Organizer", leading = { SolidTile(TileIcon.ImportTransactions.ref) }, onClick = {}, divider = true)
        }
        AppCard {
            SettingRow("Look", value = "Aurora", leading = { SolidTile(TileIcon.Theme.ref) }, onClick = {})
            ToggleRow("Hide codes on the lock screen", true, {}, leading = { SolidTile(TileIcon.PrivacyLock.ref) }, divider = true)
            ToggleRow("Read codes aloud", false, {}, leading = { SolidTile(LineIcons.Phone.ref, color = Color(0xFF0B7A75)) }, divider = true)
            SettingRow("Language", value = "English", leading = { SolidTile(LineIcons.Globe.ref, color = Color(0xFFB04A80)) }, onClick = {}, divider = true)
        }
        GroupTitle("List style")
        AppCard {
            RadioRow("One line", false, {})
            RadioRow("Normal", true, {}, divider = true)
            SettingRow("Delete everything", danger = true, onClick = {}, divider = true)
            SettingRow("Not available", enabled = false, value = "Off", divider = true)
        }
    }
}

@Composable
internal fun Detail() {
    val backdrop = rememberGlassBackdrop()
    val color = CategoryIcon.Groceries.color
    Box {
        Page(Modifier.glassBackdrop(backdrop), glow = { Color(0xFFE2243B) }) {
            Column(Modifier.fillMaxSize().wrapContentHeight(Alignment.Top, unbounded = true).padding(top = 28.dp)) {
                PageHeader("Transaction details", onBack = {}, actions = { SimTag(Airtel); RoundButton(LineIcons.More, "More", {}) })
                Column(Modifier.padding(horizontal = 13.dp), Arrangement.spacedBy(12.dp)) {
                    DetailHeader(
                        "₹1,856", "DMart", Color(0xFFD3204A), HeaderStub("25 Dec", "9:18 AM", CategoryIcon.Groceries.ref, "Groceries") {},
                        heroColor = AppTheme.colors.moneyOut, tag = { Tag("Expense", Color(0xFFD3204A), icon = LineIcons.ArrowUpRight) },
                    )
                    AppCard {
                        SettingRow("Balance after this", value = "₹1,73,144", leading = { IconTile(LineIcons.Wallet.ref, color = Color(0xFF0B7A75), size = 36.dp) })
                        SettingRow("Similar messages", leading = { IconTile(LineIcons.Search.ref, size = 36.dp) }, onClick = {}, divider = true)
                    }
                    DetailHeader(
                        "Desk lamp", null, OrdersColor.Category, HeaderStub("25 Dec", "By 7 PM", CategoryIcon.Shopping.ref, "Shopping"), smallHero = true,
                        tag = { Tag("Out for delivery", CategoryIcon.Shopping.color, icon = LineIcons.Box) },
                    )
                    CopyChip("6071", OrdersColor.Category, {}, large = true, label = "Delivery code")
                    CopyChip("6071", OrdersColor.Category, {}, large = true, copied = true, label = "Delivery code")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Tag("Paid", color); Tag("4:12 left", AppTheme.colors.accentTone, icon = LineIcons.Clock)
                    }
                }
            }
        }
        GlassActionBar(
            listOf(
                BarAction(LineIcons.Pin, "Pin") {}, BarAction(LineIcons.Star, "Star") {}, BarAction(LineIcons.Copy, "Copy") {},
                BarAction(LineIcons.Archive, "Archive", enabled = false) {}, BarAction(LineIcons.Trash, "Delete", danger = true) {},
            ),
            Modifier.align(Alignment.BottomCenter), backdrop,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Controls() = Tall {
    AppButton("Primary", {}, Modifier.fillMaxWidth(), icon = LineIcons.Check)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AppButton("Soft", {}, Modifier.weight(1f), ButtonKind.Soft)
        AppButton("Quiet", {}, Modifier.weight(1f), ButtonKind.Quiet)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AppButton("Block", {}, Modifier.weight(1f), ButtonKind.Danger)
        AppButton("Outline", {}, Modifier.weight(1f), ButtonKind.Outline)
        AppButton("Off", {}, Modifier.weight(1f), enabled = false)
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        SmallButton("Mark paid", {})
        SmallButton("Remind me", {}, icon = LineIcons.Bell, soft = true)
        TextAction("Clear", {})
        AppToggle(true, {})
        AppToggle(false, {})
        AppToggle(true, {}, enabled = false)
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ChoiceChip("Unread", true, {}); ChoiceChip("Bills", false, {}, icon = CategoryIcon.Bills.ref); ChoiceChip("With links", false, {}, icon = LineIcons.Link.ref)
    }
    SegmentedSwitch(listOf("Upcoming", "Done"), 0, {}, Modifier.fillMaxWidth())
    SegmentedSwitch(listOf("Inbox", "Chat", "Code"), 2, {}, Modifier.fillMaxWidth())
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        SimSwitch("All", listOf(Airtel, Jio), 1, {}); SimTag(Airtel); SimTag(Jio)
    }
    AppTextField("", {}, "Amount")
    AppTextField("2,499", {}, "Amount", leading = { AppIcon(LineIcons.Rupee, tint = AppTheme.colors.inkSoft) })
    AppTextField("99999999", {}, "Phone number", error = true)
    SearchField("electricity", {}, "Search messages")
    AppSlider(0.4f, {}, "Glow")
    AppSlider(1.2f, {}, "Text size", range = 0.8f..2f, steps = 7, valueText = "120%")
    AppSlider(0.6f, {}, "Colour", track = HueTrack)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        AccentSwatch.entries.forEach { ColorDot(if (AppTheme.colors.isDark) it.dark else it.light, it == AccentSwatch.Violet, it.name, {}) }
        ColorDot(Color(0xFF2C7A39), false, "Any colour", {}, icon = LineIcons.Palette.ref)
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Avatar("Aai"); Avatar("Rohan Kulkarni"); Avatar("+91 90000 00000"); Avatar("Trip to Goa", group = true)
        SelectCircle(true); SelectCircle(false); UnreadBadge(3); UnreadBadge(120)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Amount("−₹1,856", Money.Out); Amount("+₹48,000", Money.In); Amount("₹2,084", Money.Plain)
        RollingText("₹1,73,144", 173144.0, style = AppTheme.type.figure)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        StrikeText("Tata Power bill for December, flat 402, second meter", true, Modifier.weight(1f))
        Stamp("Paid", true)
    }
    AppCard { Rows(selecting = true) }
    AppCard {
        ReorderList(listOf("Personal", "Transactions", "Bills"), { it }, {}) { item, handle, _ ->
            SettingRow(item, leading = { IconTile(CategoryIcon.Bills.ref, color = CategoryIcon.Bills.color, size = 36.dp) }, trailing = { ReorderGrip(handle) })
        }
    }
    CopyChip("7342", CategoryIcon.Travel.color, {}, copied = true)
    CopyChip("PNR 0000000123", CategoryIcon.Travel.color, {}, small = true)
    CodeTicket("Delivery code", "6071", "Amazon · Desk lamp", {}, color = OrdersColor.Ticket)
    EmptyState("No reminders", LineIcons.Bell.ref, action = "Add reminder")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Icons() = Tall {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CategoryIcon.entries.forEach { IconTile(it.ref, color = it.color) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TileIcon.entries.forEach { SolidTile(it.ref) }
    }
    // The own colours of the categories, light ones too: the icon is white on each.
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CategoryIcon.entries.forEach { SolidTile(LineIcons.Bell.ref, color = it.color) }
        SolidTile(LineIcons.Bell.ref, color = Color(0xFFFFE27A))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SimCard("Airtel", "SIM 1", Airtel.color, true, {}, Modifier.weight(1f), editable = true)
        SimCard("Jio", "SIM 2", Jio.color, false, {}, Modifier.weight(1f), editable = true)
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LineIcons.byKey.values.forEach { AppIcon(it()) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LineIcons.byKey.values.take(24).forEach { AppIcon(LineIcons.strong(it()), tint = AppTheme.colors.accent) }
    }
    val type = AppTheme.type
    listOf("Display" to type.display, "Page title" to type.pageTitle, "₹1,73,144.50" to type.hero, "Body ₹1,856 −₹20" to type.body, "Strong" to type.bodyStrong, "Meta 9:18 AM" to type.meta)
        .forEach { (text, style) -> AppText(text, style = style) }
    AppText("Weight 400 to 800", style = type.body.copy(fontWeight = FontWeight(800)))
}

@Composable
internal fun Overlays() = Tall {
    Column(Modifier.fillMaxWidth()) {
        SheetHandle()
        SheetBody("Filter", false) {
            SettingRow("Has a code", onClick = {}, leading = { IconTile(LineIcons.Key.ref, size = 36.dp) })
            SettingRow("Money spent", onClick = {}, divider = true, leading = { IconTile(LineIcons.Rupee.ref, size = 36.dp) })
            AppButton("Show 12 messages", {}, Modifier.fillMaxWidth().padding(top = 12.dp))
        }
    }
    DialogCard("Delete 12 messages for ever?", "This cannot be undone.", "Delete", "Cancel", true, {}, {})
    Box(Modifier.align(Alignment.End)) {
        MenuCard(listOf(MenuItem("Mute", LineIcons.Mute) {}, MenuItem("Move to a tab", LineIcons.Move) {}, MenuItem("Block and report", LineIcons.ShieldAlert, danger = true) {}), {})
    }
    ToastCard("Moved to Bin", "Undo", {})
    ToastCard("Copied", null, {})
}

@Composable
private fun Tall(content: @Composable ColumnScope.() -> Unit) = Page {
    Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(14.dp), content = content)
}
