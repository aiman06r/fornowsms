package com.dhananjaytech.messages.design

import androidx.compose.ui.test.onAllNodesWithText
import com.dhananjaytech.messages.testing.assertSizes
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import com.dhananjaytech.messages.design.theme.AppFont
import com.dhananjaytech.messages.design.component.SimStyle
import com.dhananjaytech.messages.design.component.marked
import com.dhananjaytech.messages.design.text.isolated
import com.dhananjaytech.messages.design.text.textLocale
import android.app.Activity
import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.database.sqlite.SQLiteFullException
import android.telephony.TelephonyManager
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import com.dhananjaytech.messages.design.component.Amount
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.CategoryRail
import com.dhananjaytech.messages.design.component.CodeTicket
import com.dhananjaytech.messages.design.component.CopyChip
import com.dhananjaytech.messages.design.component.DetailHeader
import com.dhananjaytech.messages.design.component.HeaderStub
import com.dhananjaytech.messages.design.component.IconTile
import com.dhananjaytech.messages.design.component.MessageRow
import com.dhananjaytech.messages.design.component.Money
import com.dhananjaytech.messages.design.component.OrdersColor
import com.dhananjaytech.messages.design.component.Page
import com.dhananjaytech.messages.design.component.RailState
import com.dhananjaytech.messages.design.component.RailTab
import com.dhananjaytech.messages.design.component.SmallButton
import com.dhananjaytech.messages.design.component.TicketSize
import com.dhananjaytech.messages.design.component.ToastHost
import com.dhananjaytech.messages.design.component.ToastState
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.label
import com.dhananjaytech.messages.design.phone.LocalOwnerCheck
import com.dhananjaytech.messages.design.phone.OwnerCheck
import com.dhananjaytech.messages.design.phone.SafeWrites
import com.dhananjaytech.messages.design.phone.fitsOnPhone
import com.dhananjaytech.messages.design.phone.rememberOwnerCheck
import com.dhananjaytech.messages.design.phone.rememberOwnerKey
import com.dhananjaytech.messages.design.phone.rememberSafeWrites
import com.dhananjaytech.messages.design.text.Times
import com.dhananjaytech.messages.design.text.asTextSize
import com.dhananjaytech.messages.design.text.linesHeight
import com.dhananjaytech.messages.design.text.rememberInlineSpace
import com.dhananjaytech.messages.design.text.rememberTextSize
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.design.theme.ThemeMode
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.fake.FakeData
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.IOException
import java.time.LocalDate
import java.time.LocalTime
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What several modules had an own copy of (docs/build/SHARED_MOVE.md). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "en-rIN-w392dp-h850dp-xhdpi")
class SharedTest {
    @get:Rule val rule = createComposeRule()

    private val light = DesignSpec(mode = ThemeMode.Light)
    private val big = light.copy(textScale = 2f)
    private fun shoot(name: String) = rule.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")

    // ---------- times ----------

    private val app: Context get() = ApplicationProvider.getApplicationContext<Application>()
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 25)
    private fun at(month: Int, day: Int, hour: Int = 0, minute: Int = 0, year: Int = 2026) = LocalDateTime.of(year, month, day, hour, minute).atZone(zone).toInstant().toEpochMilli()
    private fun times(tag: String, use24Hour: Boolean = false): Times {
        val locale = Locale.forLanguageTag(tag)
        return Times(app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocale(locale) }), zone, use24Hour, locale)
    }

    @Test fun `times and days in English`() = with(times("en-IN")) {
        val now = at(12, 25, 12)
        assertEquals("9:18 AM", time(at(12, 25, 9, 18)))
        assertEquals("7 PM", shortTime(at(12, 25, 19)))
        assertEquals("7:15 PM", shortTime(at(12, 25, 19, 15)))
        assertEquals("Today, 9:18 AM", nearTime(at(12, 25, 9, 18), now))
        assertEquals("tomorrow, 6:00 PM", nearTime(at(12, 26, 18), today, inside = true))
        assertEquals("Yesterday, 10:02 AM", nearTime(at(12, 24, 10, 2), today))
        assertEquals("28 Dec", near(at(12, 28), now))
        assertEquals("a day of last May has no year", "12 May", day(at(5, 12), now))
        assertEquals("the next May has one", "12 May 2027", day(at(5, 12, year = 2027), now))
        assertEquals("1 Jan", day(at(1, 1, year = 2027), now))
        assertEquals("Sat, 26 Dec", weekdayAndDay(LocalDate.of(2026, 12, 26)))
        assertEquals("By 28 Dec", by(at(12, 28), today))
        assertEquals("By 28 Dec", by(at(12, 28, 23, 59), today))
        assertEquals("By 7 PM", by(at(12, 25, 19), today))
        assertEquals("By tomorrow, 7 PM", by(at(12, 26, 19), today))
        assertEquals("Today", by(at(12, 25, 23, 59), today))
    }

    @Test fun `the clock of 24 hours`() = with(times("en-IN", use24Hour = true)) {
        assertEquals("19:00", shortTime(at(12, 25, 19)))
        assertEquals("Today, 09:18", nearTime(at(12, 25, 9, 18), today))
    }

    @Test fun `digits are 0 to 9 in every language`() {
        val tags = listOf("en", "hi", "mr", "gu", "ta", "te", "bn", "kn", "ml", "pa").flatMap { listOf(it, "$it-IN", "$it-IN-u-nu-latn") } + listOf("mr-IN-u-nu-deva", "ar-EG", "ne-NP")
        for (tag in tags) for (full in listOf(false, true)) with(times(tag, full)) {
            val texts = listOf(time(at(12, 25, 9, 18)).trim('\u2068', '\u2069'), shortTime(at(12, 25, 19)), nearTime(at(12, 28, 9, 18), today), day(at(5, 12, year = 2027), at(12, 25)), by(at(12, 28), today), monthAndYear(today), longDay(today))
            texts.forEach { text -> assertTrue("$tag: $text", text.none { it.isDigit() && it !in '0'..'9' } && '\u202f' !in text) }
            // Marathi writes 9:18 where others write 09:18.
            assertTrue("$tag: ${texts[0]}", if (full) texts[0].removePrefix("0") == "9:18" else "9:18" in texts[0])
        }
    }

    // ---------- a full phone ----------

    @Test fun `dates speak the language of the texts`() {
        fun phone(tag: String) = app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) })
        fun day(tag: String) = Times(phone(tag), zone, false).day(LocalDate.of(2026, 12, 28), today)
        assertEquals("hi-IN", textLocale(phone("hi-IN")).toLanguageTag())
        assertTrue(day("hi-IN"), day("hi-IN").startsWith("28 दिस"))
        // The app has no French texts, so a phone in French gets English months, and its own country.
        assertEquals("en-IN", textLocale(phone("fr-IN")).toLanguageTag())
        assertEquals("28 Dec", day("fr-IN"))
    }

    @Test fun `with an Indian SIM the day comes before the month`() {
        val american = app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocale(Locale.US) })
        val day = LocalDate.of(2026, 12, 28)
        assertEquals("Dec 28", Times(american, zone, false).day(day, today))
        shadowOf(american.getSystemService(TelephonyManager::class.java)).setSimCountryIso("in")
        assertEquals("28 Dec", Times(american, zone, false).day(day, today))
        assertEquals("9:18 AM", Times(american, zone, false).time(LocalTime.of(9, 18)))
    }

    /** `stub_names.png` */
    @Test @Config(qualifiers = "en-rIN-w1300dp-h3200dp-xhdpi") fun `a category word on the stub never breaks inside`() {
        // The longest names, and the Hindi words for them.
        val names = listOf(
            "Groceries", "Electricity", "Entertainment", "Subscriptions", "SIP/Investment", "Gifts & Rewards", "Personal care",
            "इलेक्ट्रॉनिक्स", "सब्सक्रिप्शन", "एंटरटेनमेंट", "किराने का सामान", "उपहार और पुरस्कार",
        )
        val scales = listOf(1f, 1.3f, 1.6f, 2f)
        rule.setContent {
            Row {
                scales.forEach { scale ->
                    Column(Modifier.width(320.dp)) {
                        names.forEach { name ->
                            AppTheme(DesignSpec(mode = ThemeMode.Light, textScale = scale)) {
                                DetailHeader("₹1,23,856", "DMart", CategoryIcon.Groceries.color, HeaderStub("25 Dec", "10:18 AM", CategoryIcon.Groceries.ref, name, onClick = {}))
                            }
                        }
                    }
                }
            }
        }
        shoot("stub_names")
        for (name in names) rule.onAllNodesWithText(name, useUnmergedTree = true).fetchSemanticsNodes().also { assertEquals(name, scales.size, it.size) }.forEachIndexed { i, node ->
            val out = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action!!(out)
            val layout = out.single()
            val lines = (0 until layout.lineCount).map { name.substring(layout.getLineStart(it), layout.getLineEnd(it)) }
            assertEquals("$name at ${scales[i]}: $lines", name.split(' '), lines.flatMap { it.trim().split(' ') })
            assertFalse("$name at ${scales[i]} is cut", (0 until layout.lineCount).any(layout::isLineEllipsized))
            val size = with(layout.layoutInput.density) { layout.layoutInput.style.fontSize.toDp() }
            assertTrue("$name at ${scales[i]} is only $size", size >= 10.95.dp)
        }
        rule.assertSizes()
    }

    @Test fun `a time stays in one piece from right to left`() {
        assertEquals("9:18 AM", isolated("9:18 AM", Locale.forLanguageTag("en-IN")))
        assertEquals("\u2068−₹1,856\u2069", isolated("−₹1,856", Locale.forLanguageTag("ur-IN")))
    }

    @Test fun `two SIMs never have the same mark`() {
        fun marks(vararg names: String) = names.map { SimStyle(it, Color.Red) }.marked().map { it.letters }
        assertEquals(listOf("A", "J"), marks("Airtel", "Jio"))
        assertEquals(listOf("1", "2"), marks("Jio", "Jio work"))
        assertEquals("the user's own letters stay", listOf("WK", "2"), listOf(SimStyle("Jio", Color.Red, "WK"), SimStyle("Jio", Color.Red, "2")).marked().map { it.letters })
    }

    @Test fun `a full phone is told once and undone`() {
        val toast = ToastState()
        var shown = 0
        var undone = 0
        lateinit var writes: SafeWrites
        rule.setContent { AppTheme(light) { writes = rememberSafeWrites(toast); ToastHost(toast) } }
        rule.runOnIdle {
            writes.write(onFull = { undone++ }) { throw IOException("ENOSPC"); }
            writes.write(onFull = { undone++ }) { throw SQLiteFullException("database or disk is full") }
        }
        rule.onNodeWithText("The phone is full, so nothing was changed").assertIsDisplayed()
        val first = toast.current!!.id
        rule.runOnIdle { writes.write { throw IOException("ENOSPC") }; writes.write { shown++ } }
        rule.waitForIdle()
        assertEquals("the same message does not start again", first, toast.current!!.id)
        assertEquals(2, undone)
        assertEquals(1, shown)
    }

    @Test fun `what the app stores by itself says nothing`() {
        val toast = ToastState()
        lateinit var writes: SafeWrites
        rule.setContent { AppTheme(light) { writes = rememberSafeWrites(toast) } }
        rule.runOnIdle { writes.write(tell = false) { throw IOException("ENOSPC") } }
        rule.waitForIdle()
        assertEquals(null, toast.current)
    }

    @Test fun `a change finishes after the screen has gone, and other errors go on`() {
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val slow = CompletableDeferred<Unit>()
        var stored = false
        SafeWrites(scope).write { slow.await(); stored = true }
        scope.cancel()
        slow.complete(Unit)
        assertTrue(stored)
        assertTrue(runBlocking { fitsOnPhone { } })
        assertFalse(runBlocking { fitsOnPhone { throw SQLiteFullException() } })
        assertThrows(IllegalStateException::class.java) { runBlocking { fitsOnPhone { error("a bug") } } }
    }

    // ---------- the owner of the phone ----------

    private fun screenLock(on: Boolean) = shadowOf(app.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(on)

    /** Android's PIN page, which answers with [result]. */
    private inner class PinPage(var result: Int) : ActivityResultRegistryOwner {
        var asked = 0
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                asked++
                dispatchResult(requestCode, result, null as Intent?)
            }
        }
    }

    @Test @Config(sdk = [28]) fun `before Android 11 the page of the phone opens the lock`() {
        screenLock(true)
        val page = PinPage(Activity.RESULT_CANCELED)
        var opened = 0
        val answers = mutableListOf<Boolean>()
        rule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides page) {
                AppTheme(light) {
                    val key = rememberOwnerKey("Unlock Money") { opened++ }
                    val check = rememberOwnerCheck()
                    Column { SmallButton("Unlock", key); SmallButton("Check", { check.ask("Confirm") { answers += it } }) }
                }
            }
        }
        rule.onNodeWithText("Unlock").performClick()
        rule.waitForIdle()
        assertEquals("a cancel opens nothing", 0, opened)
        page.result = Activity.RESULT_OK
        rule.onNodeWithText("Unlock").performClick()
        rule.onNodeWithText("Check").performClick()
        rule.waitForIdle()
        assertEquals(1, opened)
        assertEquals(listOf(true), answers)
        assertEquals(3, page.asked)
    }

    @Test fun `a phone without a screen lock has nothing to ask`() {
        screenLock(false)
        var opened = 0
        rule.setContent { AppTheme(light) { SmallButton("Unlock", rememberOwnerKey("Unlock Money") { opened++ }) } }
        rule.onNodeWithText("Unlock").performClick()
        assertEquals(1, opened)
    }

    @Test fun `a test can answer for the phone`() {
        var passes = false
        var opened = 0
        val fake = object : OwnerCheck {
            override val ready = true
            override fun ask(title: String, onResult: (Boolean) -> Unit) = onResult(passes)
        }
        rule.setContent { CompositionLocalProvider(LocalOwnerCheck provides fake) { AppTheme(light) { SmallButton("Unlock", rememberOwnerKey("Unlock Money") { opened++ }) } } }
        rule.onNodeWithText("Unlock").performClick()
        assertEquals(0, opened)
        passes = true
        rule.onNodeWithText("Unlock").performClick()
        assertEquals(1, opened)
    }

    // ---------- space for text ----------

    @Test fun `space for text is as large as the text`() {
        var lines = 0.dp
        var straight = 0.dp
        var size = DpSize.Zero
        rule.setContent {
            AppTheme(big) {
                val style = AppTheme.type.pageTitle
                lines = style.linesHeight(2)
                size = rememberTextSize("Reminders", style)
                straight = with(LocalDensity.current) { (style.fontSize * style.lineHeight.value * 2).toDp() }
                Column {
                    AppText("One\nTwo", Modifier.testTag("two"), style)
                    AppText("Reminders", Modifier.testTag("word"), style)
                    AppText("RK", Modifier.testTag("tile"), style.copy(fontSize = 20.dp.asTextSize(), lineHeight = 1.5.em))
                }
            }
        }
        fun px(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().size
        assertEquals(px("two").height.toFloat(), lines.value * 2, 1f)
        assertEquals(px("word").width.toFloat(), size.width.value * 2, 1f)
        assertEquals(px("word").height.toFloat(), size.height.value * 2, 1f)
        assertEquals("20 dp letters stay 20 dp", 20f * 2 * 1.5f, px("tile").height.toFloat(), 1f)
        assertNotEquals("LocalDensity is not the real size", px("two").height.toFloat(), straight.value * 2, 4f)
    }

    // ---------- pictures ----------

    @Test fun headerStubs() {
        var copied = 0
        rule.setContent {
            AppTheme(light) {
                Page {
                    Column(Modifier.padding(13.dp), Arrangement.spacedBy(12.dp)) {
                        DetailHeader("₹1,856", "DMart", CategoryIcon.Groceries.color, HeaderStub("25 Dec", "9:18 AM", CategoryIcon.Groceries.ref, "Groceries", onClick = {}))
                        DetailHeader("482 916", "HDFC Bank", CategoryIcon.Bills.color, HeaderStub("25 Dec", "9:18 AM", LineIcons.Copy.ref, "Copy", onClick = { copied++ }, arrow = false))
                        DetailHeader("Desk lamp", null, OrdersColor.Category, null, smallHero = true, tag = { CopyChip("482913", OrdersColor.Category, {}, large = true, label = "Delivery code") })
                    }
                }
            }
        }
        shoot("header_stubs")
        rule.onNodeWithText("Copy", substring = true).performClick()
        assertEquals(1, copied)
    }

    private fun longCodes(name: String, spec: DesignSpec) {
        rule.setContent {
            AppTheme(spec) {
                Page {
                    Column(Modifier.width(320.dp).padding(26.dp), Arrangement.spacedBy(12.dp)) {
                        CopyChip("7342", OrdersColor.Category, {}, large = true, label = "Delivery code")
                        CopyChip("482913", OrdersColor.Category, {}, large = true, label = "Delivery code")
                        CopyChip("AB12-CD34-EF", OrdersColor.Category, {}, large = true, label = "Delivery code")
                        CopyChip("AB12-CD34-EF56-GH78-IJ90-KL", OrdersColor.Category, {}, large = true, label = "Delivery code")
                    }
                }
            }
        }
        shoot(name)
    }

    @Test fun longCodes() = longCodes("chip_long", light)
    @Test fun longCodesBig() = longCodes("chip_long_big", big)

    private val tabs = listOf("All", "Personal", "Bills", "Travel", "Orders", "Offers", "Spam").map { RailTab(it, it, Color(0xFF5A48E0), LineIcons.Message.ref) }

    @Test fun rightToLeft() {
        val first = RailState()
        val last = RailState()
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                AppTheme(light) {
                    Page {
                        Column(Modifier.fillMaxSize().padding(vertical = 13.dp), Arrangement.spacedBy(12.dp)) {
                            CategoryRail(tabs, { 0f }, {}, state = first)
                            CategoryRail(tabs, { 6f }, {}, state = last)
                            Column(Modifier.padding(horizontal = 13.dp), Arrangement.spacedBy(12.dp)) {
                                CodeTicket(MyntraPay, "482 916", "HDFC Bank", {})
                                CodeTicket(MyntraPay, "482 916", "HDFC Bank", {}, size = TicketSize.Small)
                                CopyChip("482 916", OrdersColor.Category, {})
                                CopyChip("482 916", OrdersColor.Category, {}, large = true)
                            }
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
        shoot("rtl")
        for (code in rule.onAllNodesWithContentDescription("4 8 2 9 1 6", useUnmergedTree = true).fetchSemanticsNodes()) {
            val text = mutableListOf<TextLayoutResult>()
            code.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(text)
            val places = "482 916".indices.map { text.single().getBoundingBox(it).left }
            assertEquals("the code reads 482 916", places.sorted(), places)
        }
        assertTrue("the first tab is open at the right", first.centre("All")!!.x in 600f..784f)
        assertTrue("the last tab is open at the left", last.centre("Spam")!!.x in 0f..184f)
    }

    @Composable
    private fun Scripts() = Column(Modifier.padding(16.dp), Arrangement.spacedBy(6.dp)) {
        // "Messages" in English and the nine languages.
        for (word in listOf("Messages 9:18", "संदेश 9:18", "સંદેશા 9:18", "செய்திகள் 9:18", "సందేశాలు 9:18", "বার্তা 9:18", "ಸಂದೇಶಗಳು 9:18", "സന്ദേശങ്ങൾ 9:18", "ਸੁਨੇਹੇ 9:18")) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                AppText(word, style = AppTheme.type.body)
                AppText(word, style = AppTheme.type.bodyStrong)
            }
        }
    }

    @Test fun roundedScripts() {
        rule.setContent {
            Column {
                AppTheme(light.copy(font = AppFont.Rounded)) { Page(Modifier.height(400.dp)) { Scripts() } }
                AppTheme(light) { Page(Modifier.height(400.dp)) { Scripts() } }
            }
        }
        rule.waitForIdle()
        shoot("rounded_scripts")
    }

    @Composable
    private fun TwoLines() = AppCard {
        MessageRow("HDFC Bank", AnnotatedString("Paid to DMart from the account ending in 4821 on 25 December"), "9:18 AM", { IconTile(CategoryIcon.Groceries.ref) }, {}, unread = 1, trailing = { Amount("−₹1,856", Money.Out) })
        MessageRow("Rohan Kulkarni", AnnotatedString("See you there at six, bring the blue folder and the keys"), "8:41 AM", { IconTile(LineIcons.User.ref) }, {}, unread = 3, divider = true)
    }

    @Test fun twoLineRows() {
        rule.setContent {
            Column {
                for (spec in listOf(light, big)) AppTheme(spec.copy(previewLines = 2)) { Column(Modifier.padding(13.dp)) { TwoLines() } }
            }
        }
        shoot("rows_two_lines")
    }

    /** The label of a blocked link stands inside a sentence. Its space must hold it at 200%. */
    @Test fun spaceInsideAText() {
        rule.setContent {
            AppTheme(big) {
                Page {
                    val style = AppTheme.type.bubble
                    val label = AppTheme.type.label
                    val pill = InlineTextContent(rememberInlineSpace(rememberTextSize("Link blocked", label), style)) { AppText("Link blocked", style = label, color = Color.Red, maxLines = 1) }
                    BasicText(buildAnnotatedString { append("Pay now at "); appendInlineContent("a", "Link blocked"); append(" or lose your account") }, Modifier.padding(13.dp), style, inlineContent = mapOf("a" to pill))
                }
            }
        }
        shoot("inline_space")
        rule.onNodeWithText("Link blocked", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun `the Services tab keeps its name with any picture`() {
        var name = ""
        val services = FakeData.categories.first { it.id == CategoryId.SERVICES }
        rule.setContent { AppTheme(light) { name = services.copy(iconKey = "k:food").label() } }
        rule.waitForIdle()
        assertEquals("Services", name)
    }
}
