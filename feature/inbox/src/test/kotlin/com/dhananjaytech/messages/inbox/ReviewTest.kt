package com.dhananjaytech.messages.inbox

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.dhananjaytech.messages.design.component.RailState
import com.dhananjaytech.messages.design.component.SwipeAction
import com.dhananjaytech.messages.design.component.SwipeDemo
import com.dhananjaytech.messages.design.component.SwipeDeparture
import com.dhananjaytech.messages.design.component.SwipeRow
import com.dhananjaytech.messages.design.component.rememberScrollToStart
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.AppMotion
import com.dhananjaytech.messages.design.motion.FileAway
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.design.theme.MotionLevel
import com.dhananjaytech.messages.design.theme.contrast
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.fake.FakeData
import com.dhananjaytech.messages.inbox.common.HomeMemory
import com.dhananjaytech.messages.inbox.home.Arrival
import com.dhananjaytech.messages.inbox.home.CardUi
import com.dhananjaytech.messages.inbox.home.CardsUi
import com.dhananjaytech.messages.inbox.home.Doorbell
import com.dhananjaytech.messages.inbox.home.Pull
import com.dhananjaytech.messages.inbox.home.SectionMaker
import com.dhananjaytech.messages.inbox.home.byTime
import com.dhananjaytech.messages.inbox.home.categoryTarget
import com.dhananjaytech.messages.inbox.home.go
import com.dhananjaytech.messages.inbox.home.veilOver
import com.dhananjaytech.messages.inbox.home.withoutPagedRows
import com.dhananjaytech.messages.inbox.row.Fact
import com.dhananjaytech.messages.inbox.row.ListItem
import com.dhananjaytech.messages.inbox.row.RowMaker
import com.dhananjaytech.messages.inbox.row.RowPrefs
import com.dhananjaytech.messages.inbox.row.RowUi
import com.dhananjaytech.messages.inbox.row.key
import com.dhananjaytech.messages.inbox.row.styles
import com.dhananjaytech.messages.inbox.text.Words
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.BackupRepository
import com.dhananjaytech.messages.model.BackupState
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationKind
import com.dhananjaytech.messages.model.ConversationRepository
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.SearchQuery
import com.dhananjaytech.messages.model.SearchRepository
import com.dhananjaytech.messages.model.SimLook
import com.dhananjaytech.messages.model.SimSettings
import com.dhananjaytech.messages.model.UndoKind
import com.dhananjaytech.messages.model.settings.ChatWallpaper
import com.dhananjaytech.messages.model.settings.HomeSectionKind
import com.dhananjaytech.messages.model.settings.NotifyMode
import com.dhananjaytech.messages.model.settings.SectionSize
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

private const val WIDE = "en-rIN-w900dp-h1700dp-xhdpi"

/** What the third review changed. */
class ReviewTest : Stage() {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 25)
    private fun maker() = RowMaker(Words(ApplicationProvider.getApplicationContext(), zone, Locale.forLanguageTag("en-IN"), false), today, RowPrefs(), emptyList())
    private fun rowOf(id: String): RowUi = maker().row(graph().chat(id)!!)
    private fun nodes(text: String) = rule.onAllNodes(hasText(text, true) or hasContentDescription(text, true), useUnmergedTree = true).fetchSemanticsNodes()
    private fun texts(text: String) = rule.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().size
    private fun row(title: String) = rule.onAllNodesWithText(title, useUnmergedTree = true).onFirst()
    private fun tab(name: String) = rule.onNode(hasContentDescription(name, substring = true) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
    private fun seen() = memory().getString("seen", null).orEmpty().split('\n').filter { it.isNotEmpty() }

    // ---------- bold until it was seen ----------

    @Test @Config(qualifiers = WIDE) fun aCompanyIsSeenAfterTwoSecondsAndStaysUnread() {
        val chats = OwnChats(graph().conversations) { if (it.kind == ConversationKind.COMPANY) it.copy(unreadCount = 2) else it }
        rule.mainClock.autoAdvance = true
        home(graph().with(chats))
        assertEquals("too early", emptyList<String>(), seen())
        rule.mainClock.advanceTimeBy(2_200)
        rule.waitForIdle()
        val ids = seen()
        val offer = chats.all.value.first { it.id.value == "t12" }
        assertTrue("$ids", offer.last!!.id.value in ids)
        // People are not part of this, and the phone's own count does not change.
        val people = chats.all.value.filter { it.kind != ConversationKind.COMPANY }.map { it.last!!.id.value }
        assertTrue(ids.none { it in people })
        assertTrue(chats.all.value.filter { it.kind == ConversationKind.COMPANY }.all { it.unreadCount == 2 })
    }

    @Test fun aTabKeepsItsScrollPlaceAfterItsPagingCacheWasEvicted() {
        val model = InboxModel(graph())
        val personal = model.page(CategoryId.PERSONAL)
        personal.attach()
        personal.detach(173, 29)
        val current = model.page(CategoryId.ALL)
        current.attach()
        model.page(CategoryId.OTP)
        model.page(CategoryId.TRAVEL)
        model.page(CategoryId.OFFERS)
        assertTrue(model.page(CategoryId.ALL) === current)
        val again = model.page(CategoryId.PERSONAL)
        assertTrue(again !== personal)
        assertEquals(173 to 29, again.position)
        assertEquals(null, current.position)
    }

    @Test fun moneyOutScamsAndDueBillsStayBoldUntilTheyAreOpened() {
        val memory = HomeMemory()
        val model = InboxModel(graph(), memory)
        fun bold(id: String): Pair<Boolean, Boolean> {
            val row = rowOf(id).copy(unread = 1)
            val before = model.isBold(row)
            model.saw(row.messageId!!)
            return before to model.isBold(row)
        }
        // Money that left, a bill that is due, a scam: only opening them helps.
        listOf("t3", "t4", "t10").forEach { assertEquals(it, true to true, bold(it)) }
        // A parcel, an offer, a salary: seen is enough.
        listOf("t6", "t12", "t13").forEach { assertEquals(it, true to false, bold(it)) }
        // A person is bold until the chat is read.
        assertEquals(true to true, bold("t2"))
        assertFalse("read", model.isBold(rowOf("t3").copy(unread = 0)))
    }

    @Test fun boldUntilSeenCanBeSwitchedOff() {
        val s = Proto.copy(screens = Proto.screens.copy(inbox = Proto.screens.inbox.copy(boldUntilSeen = false)))
        val model = InboxModel(graph(s))
        val row = rowOf("t6").copy(unread = 1)
        model.saw(row.messageId!!)
        assertTrue(model.isBold(row))
    }

    @Test fun whatWasSeenIsRememberedByTheNextStart() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        HomeMemory.of(context).run { see(MessageId("a")); ask(ConversationId("c")) }
        val next = HomeMemory.of(context)
        assertEquals(setOf("a"), next.seen)
        assertEquals(setOf("c"), next.asked)
    }

    // ---------- one fact, one place ----------

    @Test fun aRowBesideItsCardSaysOnlyTheDay() {
        val bill = rowOf("t4")
        assertNotNull(bill.fact)
        assertEquals("Due 28 Dec", bill.brief!!.snippet.text)
        assertNull(bill.brief.fact)
        assertFalse(bill.brief.spoken.contains("2,084"))
        assertTrue((rowOf("t6").fact as Fact.Code).code == "6071")
        assertNull("the code is on the card", rowOf("t6").brief!!.fact)
        assertNull("the seat is on the card", rowOf("t7").brief!!.fact)
        assertNull("no card for a payment", rowOf("t3").brief)
        // A one-line list says the time in the row, and beside the card it does not.
        val one = maker().lines(true).row(graph().chat("t7")!!)
        assertTrue(one.snippet.text, "7:15" in one.snippet.text)
        assertEquals("Tomorrow Pune to Mumbai CSMT", one.brief!!.snippet.text)
    }

    @Test @Config(qualifiers = WIDE) fun homeDoesNotSayAFactTwice() {
        val graph = home()
        // "₹2,084, in 3 days" on the card, "6071" on the parcel, "C2 41" on the trip.
        listOf("2,084", "6071", "C2 41").forEach { assertEquals(it, 1, texts(it)) }
        assertEquals("Due 28 Dec", 1, texts("Due 28 Dec"))
        // Without the card the row says it all again.
        runBlocking { graph.settings.update { it.section(HomeSectionKind.BILLS, on = false) } }
        rule.waitUntil(8_000) { texts("in 3 days") == 1 && rule.onAllNodesWithText("₹2,084", useUnmergedTree = true).fetchSemanticsNodes().size == 1 }
    }

    // ---------- the SIM ----------

    @Test fun twoSimsWithTheSameLetterGetNumbersAndTheNameIsAChoice() {
        val sims = runBlocking { graph().sims.sims.first() }.map { it.copy(label = "Jio " + it.id, shortName = null) }
        assertEquals(listOf("1", "2"), sims.styles().map { it.short })
        val s = Proto.copy(screens = Proto.screens.copy(inbox = Proto.screens.inbox.copy(simNames = true)))
        home(graph(s))
        assertTrue("the whole name", texts("Airtel") > 1)
        shoot("inbox_sim_names")
    }

    // ---------- the strip ----------

    @Test fun theSoonestCardStandsFirstWhateverItsKind() {
        fun card(key: String, kind: HomeSectionKind, day: Int?) = rowOf("t6").let { CardUi(key, kind, key, "", it.picture as com.dhananjaytech.messages.inbox.row.Picture.Icon, null, null, at = day?.let { d -> FakeData.dec(d, 9, 0) }) }
        val sections = listOf(
            CardsUi(HomeSectionKind.BILLS, Proto.home.sections[1].size, listOf(card("bill in 8 days", HomeSectionKind.BILLS, 31), card("late bill", HomeSectionKind.BILLS, 23)), null, null),
            CardsUi(HomeSectionKind.TRIPS, Proto.home.sections[1].size, listOf(card("trip", HomeSectionKind.TRIPS, 26)), null, null),
            CardsUi(HomeSectionKind.PARCELS, Proto.home.sections[1].size, listOf(card("parcel", HomeSectionKind.PARCELS, 25), card("no day", HomeSectionKind.PARCELS, null)), null, null),
        )
        assertEquals(listOf("late bill", "parcel", "trip", "bill in 8 days", "no day"), sections.byTime().map { it.second.key })
    }

    @Test fun aLateBillSaysWhichWordsAreRed() {
        fun bill(day: Int) = SectionMaker(maker()).reminder(Reminder(ReminderId("x"), ReminderKind.BILL, "Airtel", FakeData.dec(day, 9, 0), amount = Money(49_900)), HomeSectionKind.BILLS)
        assertEquals("₹499, 2 days late", bill(23).sub)
        assertEquals("2 days late", bill(23).late)
        assertNull(bill(25).late)
        assertNull(bill(28).late)
    }

    // ---------- the trip of today ----------

    private fun travelDay(hour: Int = 6): FakeAppGraph = graph().also { it.clock.time = FakeData.dec(26, hour, 0) }

    @Test @Config(qualifiers = WIDE) fun theTripOfTodayTakesTheTicketPlace() {
        home(travelDay(), waitFor = "PNR 0000000123")
        val ticket = rule.onNode(hasContentDescription("PNR 0000000123", substring = true)).fetchSemanticsNode()
        val says = ticket.config[SemanticsProperties.ContentDescription].single()
        listOf("Pune to Mumbai CSMT", "7:15 AM", "C2 41").forEach { assertTrue("$says: $it", it in says) }
        await("Rohan Kulkarni", substring = true)
        shoot("trip_today")
        // The card is gone: one fact, one place.
        assertEquals(0, rule.onAllNodesWithText("Pune to Mumbai CSMT").fetchSemanticsNodes().size)
        rule.runOnIdle { ticket.config[SemanticsActions.CustomActions].single { it.label == "Copy PNR" }.action() }
        await("PNR copied")
        val clip = ApplicationProvider.getApplicationContext<Context>().getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()
        assertEquals("0000000123", clip)
        rule.runOnIdle { ticket.config[SemanticsActions.OnClick].action!!() }
        assertEquals("message m7", opened.last())
    }

    @Test fun aLiveCodeAndATripThatIsOverLeaveThePlaceAlone() {
        val trips = runBlocking { graph().reminders.reminder(ReminderId("r3")).first()!! }
        val place = Proto.home.sections.first { it.kind == HomeSectionKind.CODE_TICKET }
        val onTheDay = RowMaker(maker().words, today.plusDays(1), RowPrefs(), emptyList())
        assertNotNull(SectionMaker(onTheDay).tripOfToday(listOf(trips), place, FakeData.dec(26, 6, 0), null))
        assertNull("arrived", SectionMaker(onTheDay).tripOfToday(listOf(trips), place, FakeData.dec(26, 12, 0), null))
        assertNull("tomorrow", SectionMaker(maker()).tripOfToday(listOf(trips), place, FakeData.NOW, null))
        // Today there is a code, so Home shows the code.
        home()
        assertTrue(nodes("PNR ").isEmpty())
    }

    // ---------- the ticket after a copy ----------

    @Test fun theTicketIsOneLineThreeSecondsAfterACopy() {
        home(spec = Moving)
        // The next part of Home moves up with the end of the ticket.
        fun below() = rule.onAllNodesWithText("Today", useUnmergedTree = true).fetchSemanticsNodes().minOf { it.boundsInRoot.top }
        val whole = below()
        say("Copy").performClick()
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        assertEquals("still whole", whole, below(), 2f)
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        assertTrue("$whole to ${below()}", whole - below() > 60f)
    }

    // ---------- heading ----------

    @Test @Config(qualifiers = WIDE) fun selectStandsOnceOnAPage() {
        home()
        assertTrue(texts("Yesterday") > 0)
        assertEquals(1, rule.onAllNodesWithText("Select", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals("pinned chats need no heading", 0, rule.onAllNodesWithText("Pinned", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun allTabsHoldsTheRowSizeAndTheOtherPlaces() {
        val graph = home()
        say("All tabs").performClick()
        await("One-line list")
        text("One-line list").performClick()
        rule.waitUntil(8_000) { graph.settings.settings.value.look.density == com.dhananjaytech.messages.model.settings.ListDensity.ONE_LINE }
        rule.onNode(hasContentDescription("Archive, ", substring = true)).performClick()
        rule.waitUntil(8_000) { opened.lastOrNull() == "archive" }
    }

    // ---------- mute, block, tabs ----------

    @Test fun moreHoldsPinMuteBlockAndSpam() {
        val graph = home()
        row("Rohan Kulkarni").performTouchInput { longClick() }
        await("1 selected")
        text("More").performClick()
        await("Mute")
        listOf("Pin", "Block", "Spam").forEach { assertTrue(it, rule.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty()) }
        text("Mute").performClick()
        rule.waitUntil(8_000) { graph.chat("t5")!!.muted }
        assertEquals(UndoKind.MUTE, graph.undo.pending.value!!.kind)
        await("Messages")
    }

    @Test fun holdingATabMutesOrReadsIt() {
        val graph = home()
        tab("Transactions").performTouchInput { longClick() }
        await("Mark all read")
        text("Mute").performClick()
        rule.waitUntil(8_000) { graph.settings.settings.value.notifications.categories[CategoryId.MONEY] == NotifyMode.SILENT }
        rule.waitForIdle()
        // The long press was not a tap: "All" is still open.
        tab("All").fetchSemanticsNode().let { assertEquals(true, it.config.getOrNull(SemanticsProperties.Selected)) }
        tab("Transactions").performTouchInput { longClick() }
        await("Unmute")
    }

    @Test fun theMessagesSortThemselvesOnlyAtTheFirstVisit() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertFalse(HomeMemory.of(context).sorted)
        home(spec = Moving)
        rule.mainClock.advanceTimeBy(1_500)
        rule.waitUntil(8_000) { HomeMemory.of(context).sorted }
        // A phone that used the app before this was remembered.
        memory().edit().clear().commit()
        HomeMemory.of(context).see(MessageId("a"))
        assertTrue(HomeMemory.of(context).sorted)
    }

    @Test fun manyUnreadOffersAreAskedAboutOnce() {
        val chats = OwnChats(graph().conversations) { if (it.id.value == "t12") it.copy(unreadCount = 6, last = it.last!!.copy(at = FakeData.NOW - 60_000)) else it }
        home(graph().with(chats))
        await("Mute, Swiggy")
        assertEquals(setOf("t12"), HomeMemory.of(ApplicationProvider.getApplicationContext()).asked)
        say("Close").performClick()
        awaitGone("Mute, Swiggy")
        // Another start of Home does not ask again.
        val model = InboxModel(graph().with(chats), HomeMemory.of(ApplicationProvider.getApplicationContext()))
        assertTrue("t12" in model.memory.asked)
    }

    // ---------- backup ----------

    @Test fun afterAWeekWithoutABackupHomeSaysSoUntilItIsHidden() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        shadowOf(context.packageManager).getInternalMutablePackageInfo(context.packageName).firstInstallTime = FakeData.NOW - 8 * 86_400_000L
        val base = graph()
        val never = object : AppGraph by base { override val backup = object : BackupRepository by base.backup { override val state = MutableStateFlow(BackupState()) } }
        val to = InboxNav(nav.openChat, nav.openMessage, nav.openSearch, nav.newMessage, nav.openArchive, nav.openStarred, nav.openBin, nav.editReminder, nav.openTabs, openBackup = { opened += "backup" })
        home(never, waitFor = "No backup yet", nav = to)
        await("Rohan Kulkarni", true)
        shoot("inbox_no_backup")
        text("Back up").performClick()
        assertEquals("backup", opened.last())
        text("Hide").performClick()
        awaitGone("No backup yet")
        assertTrue(base.settings.settings.value.backup.reminderHidden)
    }

    // ---------- movements ----------

    @Test fun theBellRingsForANewMessageOnly() {
        val bell = Doorbell()
        val old = rowOf("t5").copy(messageId = MessageId("a"), at = 1_000_000)
        assertNull("the first look", bell.ring(old, 1_000_000, true, 10_000))
        assertNull("the same", bell.ring(old, 1_000_500, true, 11_000))
        val new = old.copy(messageId = MessageId("b"), at = 1_002_000)
        assertEquals(MessageId("b"), bell.ring(new, 1_002_100, true, 12_000))
        assertNull("a burst rings once", bell.ring(old.copy(messageId = MessageId("c"), at = 1_002_500), 1_002_600, true, 12_300))
        assertNull("history", bell.ring(old.copy(messageId = MessageId("d"), at = 1_003_000), 9_000_000, true, 20_000))
        assertNull("while scrolling", bell.ring(old.copy(messageId = MessageId("e"), at = 9_100_000), 9_100_000, false, 30_000))
    }

    /** The title beside two long SIM names, on normal and narrow phones: smaller, but whole. */
    private fun head(name: String, text: Float, second: String = "Business") {
        home(graph(Proto.copy(sims = SimSettings(looks = mapOf(1 to SimLook("Personal"), 2 to SimLook(second))))), Light.copy(textScale = text), "Today")
        val seen = mutableListOf<TextLayoutResult>()
        rule.onNode(hasText("Messages") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(seen) }
        val line = seen.single()
        assertFalse("the title is cut", line.hasVisualOverflow || line.getLineRight(0) > line.size.width + 0.5f)
        // TalkBack says the whole name, also where the switch shows only a part of it. The title is the largest text.
        listOf("Personal", second).forEach { sim ->
            val part = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton) and hasContentDescription(sim)
            rule.onNode(part).assertWidthIsAtLeast(44.dp).assertHeightIsAtLeast(48.dp)
            val name = mutableListOf<TextLayoutResult>()
            rule.onAllNodes(hasText(sim) and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)).fetchSemanticsNodes().firstOrNull()?.config?.get(SemanticsActions.GetTextLayoutResult)?.action?.invoke(name)
            name.firstOrNull()?.let { assertTrue("the title is the largest: ${fontOf(line)} and ${fontOf(it)}", fontOf(line) > fontOf(it) * 1.1f) }
        }
        shoot(name)
    }
    private fun fontOf(line: TextLayoutResult) = with(line.layoutInput.density) { line.layoutInput.style.fontSize.toPx() }
    @Test fun theTitleAt130WithWork() = head("head_130_work", 1.3f, "Work")

    /** 7.21: words beside the cards can be read on any photo, however little the user dims it. */
    @Test fun wordsCanBeReadOnEveryPhoto() {
        listOf(Color(0xFF5A5F71) to Color(0xFFF8F4EE), Color(0xFFAEB3C4) to Color(0xFF07080E)).forEach { (ink, page) ->
            listOf(0f, 0.4f, 0.8f, 1f).forEach { dim ->
                val veil = veilOver(dim, ink, page)
                listOf(Color.Black, Color.White, Color(0xFF808080), Color.Red, Color.Yellow).forEach { photo ->
                    val seen = page.copy(alpha = veil).compositeOver(page.copy(alpha = dim).compositeOver(photo))
                    assertTrue("dim $dim on $photo", contrast(ink, seen) >= 4.45f)
                }
            }
            assertEquals("a photo that is dimmed enough gets no layer", 0f, veilOver(0.95f, ink, page))
        }
    }

    /** A photo with hard edges in black, white and strong colours. */
    private fun busyPhoto(): String {
        val file = java.io.File.createTempFile("busy", ".png")
        val picture = android.graphics.Bitmap.createBitmap(390, 844, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(picture)
        val random = kotlin.random.Random(7)
        val colours = listOf(0xFF000000, 0xFFFFFFFF, 0xFFE4572E, 0xFF17BEBB, 0xFFFFC914, 0xFF2E282A, 0xFF76B041, 0xFF3A5FCD)
        repeat(900) {
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = colours[random.nextInt(colours.size)].toInt() }
            canvas.drawCircle(random.nextInt(390).toFloat(), random.nextInt(844).toFloat(), 8f + random.nextInt(34), paint)
        }
        file.outputStream().use { picture.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        return android.net.Uri.fromFile(file).toString()
    }
    private fun onPhoto(spec: DesignSpec, name: String, faces: Boolean = false) {
        val settings = if (faces) Proto.section(HomeSectionKind.PINNED, size = SectionSize.SMALL) else Proto
        home(graph(settings.copy(look = settings.look.copy(homePhoto = ChatWallpaper.Photo(busyPhoto())))), spec, "Today")
        // The photo is read on a thread of its own.
        repeat(10) { Thread.sleep(50); rule.waitForIdle() }
        shoot(name)
    }
    @Test fun homeOnAPhoto() = onPhoto(Light, "inbox_photo")
    @Test fun homeOnAPhotoDark() = onPhoto(Dark, "inbox_photo_dark")
    @Test fun facesOnAPhoto() = onPhoto(Light, "inbox_photo_faces", faces = true)
    @Test fun theTitleIsWholeAtNormalText() = head("head_100", 1f)
    @Test fun theTitleIsWholeAt130() = head("head_130", 1.3f)
    @Test fun theTitleIsWholeAt200() = head("head_200", 2f)
    @Test @Config(qualifiers = "en-rIN-w320dp-h640dp-xhdpi") fun theTitleIsWholeOnANarrowPhone() = head("head_320", 1f)
    @Test @Config(qualifiers = "en-rIN-w320dp-h640dp-xhdpi") fun theTitleIsWholeOnANarrowPhoneAt200() = head("head_320_200", 2f)

    @Test fun pinningKeepsOneConversationWhileTheQueriesCatchUp() {
        val row = rowOf("t5")
        val pinned = listOf(row.copy(pinned = true))
        val ordinary = ListItem.Row(row)
        assertEquals(emptyList<Any>(), pinned.withoutPagedRows(listOf(ordinary)))
        assertEquals(pinned, pinned.withoutPagedRows(emptyList()))
        assertEquals(ordinary.key, ListItem.Row(pinned.single()).key)
    }

    @Test fun onlyANewConversationCanLand() {
        val row = rowOf("t5")
        val arrival = Arrival()
        arrival.previous = listOf(ListItem.Row(row))
        assertFalse(arrival.inserted(row.copy(messageId = MessageId("later"))))
        assertTrue(arrival.inserted(rowOf("t2")))
    }

    @Test fun selectionKeepsTheSameConversationAtTheSameHeight() {
        val base = graph(Proto.copy(screens = Proto.screens.copy(inbox = Proto.screens.inbox.copy(tabsAtBottom = true))))
        val chats = OwnChats(base.conversations)
        val sample = base.chat("t5")!!
        chats.all.value = List(60) { n ->
            val id = ConversationId("sample$n")
            sample.copy(id = id, title = "Sample $n", last = sample.last!!.copy(id = MessageId("sample$n"), conversationId = id))
        }
        home(base.with(chats), waitFor = "Sample 0")
        val list = rule.onNode(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        list.performScrollToIndex(30)
        rule.waitForIdle()
        val target = rule.onAllNodes(hasText("Sample ", substring = true), useUnmergedTree = true).fetchSemanticsNodes()[2]
        val title = target.config[SemanticsProperties.Text].first().text
        val y = row(title).fetchSemanticsNode().positionInRoot.y
        row(title).performTouchInput { longClick() }
        await("1 selected")
        rule.waitForIdle()
        assertEquals(y, row(title).fetchSemanticsNode().positionInRoot.y, 1f)
        say("Stop selecting").performClick()
        await("Messages")
        rule.waitForIdle()
        assertEquals(y, row(title).fetchSemanticsNode().positionInRoot.y, 1f)
    }

    @Test fun scrollingToTheStartDoesNotVisitAnIntermediatePage() {
        lateinit var list: LazyListState
        lateinit var scrollHome: suspend (AppMotion) -> Unit
        lateinit var scope: CoroutineScope
        show(Moving) {
            list = rememberLazyListState(500)
            scrollHome = rememberScrollToStart(list)
            scope = rememberCoroutineScope()
            LazyColumn(state = list) { items(600) { Box(Modifier.size(100.dp)) } }
        }
        rule.mainClock.autoAdvance = false
        rule.runOnIdle { scope.launch { scrollHome(AppMotion(MotionLevel.Full, 1f)) } }
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle { assertEquals(0, list.firstVisibleItemIndex) }
    }

    @Test fun aHiddenBackupReminderDoesNotOpenBackup() {
        val fake = graph(Proto.copy(backup = Proto.backup.copy(reminderHidden = true)))
        val base = object : AppGraph by fake {
            override val backup: BackupRepository get() = error("backup opened for a hidden card")
        }
        val to = InboxNav(nav.openChat, nav.openMessage, nav.openSearch, nav.newMessage, nav.openArchive, nav.openStarred, nav.openBin, nav.editReminder, nav.openTabs, openBackup = {})
        home(base, nav = to)
    }

    @Test fun rowsDoNotWaitForTheInstallDate() {
        val base = graph()
        val wait = java.util.concurrent.CountDownLatch(1)
        val model = InboxModel(base, HomeMemory { wait.await(20, java.util.concurrent.TimeUnit.SECONDS); Long.MAX_VALUE })
        try {
            show {
                com.dhananjaytech.messages.inbox.home.Home(base, nav, Modifier, bars, emptyFlow(), {}, model)
            }
            await("Rohan Kulkarni", true)
            assertNull(model.since.value)
        } finally {
            wait.countDown()
        }
    }

    @Test fun rowsDoNotWaitForTheConversationCount() {
        val base = graph()
        home(base.with(object : ConversationRepository by base.conversations {
            override fun count(filter: ConversationFilter) = emptyFlow<Int>()
        }))
        assertTrue(texts("Rohan Kulkarni") > 0)
    }

    @Test fun pendingSearchDoesNotShowThePreviousAnswer() {
        val base = graph()
        val graph = object : AppGraph by base {
            override val search = object : SearchRepository by base.search {
                override fun search(query: SearchQuery) = if (query.text == "pending") emptyFlow() else base.search.search(query)
                override fun count(query: SearchQuery) = if (query.text == "pending") emptyFlow() else base.search.count(query)
            }
        }
        show(Moving) { SearchScreen(graph, list) }
        rule.onNode(hasSetTextAction()).performTextInput("cake")
        await("1 message")
        rule.onNode(hasSetTextAction()).performTextReplacement("pending")
        rule.waitUntil(5_000) { rule.onAllNodes(hasContentDescription("Can you bring a cake", substring = true)).fetchSemanticsNodes().isEmpty() }
    }

    @Test fun disposalConsumesAFarewellOnlyOnce() {
        var visible by mutableStateOf(true)
        var leaving by mutableStateOf(false)
        var gone = 0
        show(Moving) {
            if (visible) FileAway(leaving, { gone++; leaving = false }, Modifier.testTag("fold")) { Box(Modifier.size(100.dp)) }
        }
        rule.mainClock.autoAdvance = false
        rule.runOnIdle { leaving = true }
        repeat(6) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }
        rule.runOnIdle { assertEquals(0, gone); visible = false }
        repeat(3) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }
        rule.onNodeWithTag("fold").assertDoesNotExist()
        rule.runOnIdle { assertEquals(1, gone); visible = true }
        rule.mainClock.advanceTimeBy(900)
        assertEquals(1, gone)
    }

    @Test fun pullRegrabsTheVisibleDisplacementAndLeavesUpwardVelocity() {
        lateinit var pull: Pull
        lateinit var scope: CoroutineScope
        show(Moving) {
            scope = rememberCoroutineScope()
            pull = androidx.compose.runtime.remember { Pull(scope, 32f, AppMotion(MotionLevel.Full, 1f)) {} }
        }
        rule.mainClock.autoAdvance = false
        rule.runOnIdle {
            pull.onPostScroll(Offset.Zero, Offset(0f, 100f), NestedScrollSource.UserInput)
            assertEquals(32f, pull.shift.value, 0.01f)
            scope.launch { assertEquals(Velocity.Zero, pull.onPreFling(Velocity(0f, -100f))) }
        }
        rule.mainClock.advanceTimeBy(64)
        rule.runOnIdle {
            val at = pull.shift.value
            assertTrue(at > 1f && at < 32f)
            pull.onPreScroll(Offset(0f, -2f), NestedScrollSource.UserInput)
            assertEquals(at - 0.64f, pull.shift.value, 0.01f)
        }
    }

    @Test fun swipePreviewStopsWhenItsActionIsDisabled() {
        var enabled by mutableStateOf(true)
        var demo by mutableStateOf<SwipeDemo?>(null)
        show(Moving) {
            SwipeRow(if (enabled) SwipeAction("Read", LineIcons.MailOpen, Color.Blue) {} else null, null, demo = demo) {
                Box(Modifier.fillMaxWidth().size(72.dp).testTag("sample"))
            }
        }
        fun x() = rule.onNodeWithTag("sample", useUnmergedTree = true).fetchSemanticsNode().positionInRoot.x
        // The setting changes after the sample has been measured.
        rule.mainClock.autoAdvance = false
        rule.runOnIdle { demo = SwipeDemo(true) }
        repeat(25) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }
        assertTrue("the live sample moved (started = ${demo?.started}, x = ${x()})", x() > 1f)
        rule.runOnIdle { enabled = false }
        repeat(4) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }
        assertEquals(0f, x(), 0.5f)
    }

    @Test fun distantTapDoesNotVisitOtherCategories() {
        lateinit var pager: PagerState
        lateinit var scope: CoroutineScope
        show(Moving) {
            pager = rememberPagerState { 6 }
            scope = rememberCoroutineScope()
            HorizontalPager(pager) { Box(Modifier.size(100.dp)) }
        }
        rule.mainClock.autoAdvance = false
        rule.runOnIdle { scope.launch { pager.go(5, AppMotion(MotionLevel.Full, 1f), androidx.compose.animation.core.Animatable(1f), RailState()) } }
        repeat(22) {
            rule.mainClock.advanceTimeByFrame()
            rule.runOnIdle { assertTrue(pager.layoutInfo.visiblePagesInfo.all { it.index == 0 || it.index == 5 }) }
        }
        assertEquals(5, pager.currentPage)
    }

    @Test fun undoReversesTheLiveSwipeWithoutWaitingForPaging() {
        var operation: SwipeDeparture? = null
        var actions = 0
        show(Moving) {
            SwipeRow(
                SwipeAction("Archive", LineIcons.Archive, Color.Green, removes = true) { actions++ },
                null, Modifier.testTag("swipe"), onDeparture = { operation = it },
            ) { Box(Modifier.fillMaxWidth().size(72.dp).testTag("face")) }
        }
        fun x() = rule.onNodeWithTag("face", useUnmergedTree = true).fetchSemanticsNode().positionInRoot.x
        rule.mainClock.autoAdvance = false
        for (elapsed in listOf(30L, 100L, 190L, 500L)) {
            rule.onNodeWithTag("swipe").performTouchInput {
                down(center)
                repeat(10) { moveBy(Offset(15f * density, 0f)) }
                up()
            }
            rule.mainClock.advanceTimeBy(elapsed)
            val before = x()
            rule.runOnIdle { checkNotNull(operation).reverse() }
            rule.mainClock.advanceTimeBy(96)
            assertTrue(x() <= before + 1f)
            rule.mainClock.advanceTimeBy(480)
            assertEquals(0f, x(), 0.5f)
        }
        assertEquals(4, actions)
    }

    @Test fun categoryReleaseChoosesOnlyAnAdjacentPage() {
        assertEquals(2, categoryTarget(2.4f, 350f, 350f, 5))
        assertEquals(3, categoryTarget(2.4f, 351f, 350f, 5))
        assertEquals(2, categoryTarget(2.6f, -351f, 350f, 5))
        assertEquals(5, categoryTarget(5f, 1000f, 350f, 5))
    }

    // ---------- search ----------

    @Test fun pickedResultsAreDeletedAndTheirChatsStay() {
        val graph = graph()
        show { SearchScreen(graph, list) }
        rule.onNode(hasSetTextAction()).performTextInput("cake")
        await("1 message")
        rule.onNode(hasContentDescription("Can you bring a cake", substring = true)).performTouchInput { longClick() }
        await("1 selected")
        text("Delete").performClick()
        await("Nothing found")
        assertTrue(opened.isEmpty())
        assertTrue("the chat stays", "t2" in graph.ids())
        val there = { id: String -> runBlocking { graph.messages.indexOf(ConversationId("t2"), MessageId(id)) } != null }
        assertFalse("the message goes", there("m2e"))
        assertTrue("the others stay", there("m2"))
    }

    @Test fun allResultsCanBePickedAndTheirChatsArchived() {
        val graph = graph()
        show { SearchScreen(graph, list) }
        rule.onNode(hasSetTextAction()).performTextInput("Aai")
        await(" message", true)
        await("Aai, ", true)
        val hits = runBlocking { graph.search.count(SearchQuery("Aai")).first() }
        rule.onAllNodes(hasContentDescription("Aai, ", substring = true) and SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)).onFirst().performTouchInput { longClick() }
        await("1 selected")
        text("All $hits").performClick()
        await("$hits selected")
        text("Archive").performClick()
        rule.waitUntil(8_000) { "t2" !in graph.ids() }
    }

    @Test fun insideOneChatResultsAreOnlyStarredOrDeleted() {
        show { SearchScreen(graph(), list, inChat = ConversationId("t2")) }
        rule.onNode(hasSetTextAction()).performTextInput("cake")
        await("1 message")
        rule.onNode(hasContentDescription("Can you bring a cake", substring = true)).performTouchInput { longClick() }
        await("1 selected")
        text("Star").assertExists()
        assertTrue(rule.onAllNodesWithText("Archive").fetchSemanticsNodes().isEmpty())
        assertTrue(rule.onAllNodesWithText("Move").fetchSemanticsNodes().isEmpty())
    }
}
