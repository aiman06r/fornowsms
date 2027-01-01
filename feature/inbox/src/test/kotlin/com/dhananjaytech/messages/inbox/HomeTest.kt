package com.dhananjaytech.messages.inbox

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.dhananjaytech.messages.design.component.Money as Sum
import com.dhananjaytech.messages.design.component.OrdersColor
import com.dhananjaytech.messages.design.component.SimStyle
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.inbox.home.SectionMaker
import com.dhananjaytech.messages.inbox.row.Fact
import com.dhananjaytech.messages.inbox.row.Picture
import com.dhananjaytech.messages.inbox.row.RowMaker
import com.dhananjaytech.messages.inbox.row.RowPrefs
import com.dhananjaytech.messages.inbox.row.picture
import com.dhananjaytech.messages.inbox.row.pictureOf
import com.dhananjaytech.messages.inbox.row.styles
import com.dhananjaytech.messages.inbox.text.Words
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.CategoryOrigin
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Folder
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.RuleCondition
import com.dhananjaytech.messages.model.SimLook
import com.dhananjaytech.messages.model.SimSettings
import com.dhananjaytech.messages.model.settings.HomeSectionKind
import com.dhananjaytech.messages.model.settings.SectionSize
import com.dhananjaytech.messages.model.settings.SwipeAction
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/** All cards of the strip are on the screen. */
private const val WIDE = "en-rIN-w900dp-h1700dp-xhdpi"
private const val TALL = "en-rIN-w390dp-h1700dp-xhdpi"

class HomeTest : Stage() {
    private fun row(title: String) = rule.onAllNodesWithText(title, useUnmergedTree = true).onFirst()
    /** The card stands above the list, whatever the order in which both were drawn. */
    private fun card(title: String) = rule.onAllNodesWithText(title, useUnmergedTree = true).let { all -> all[all.fetchSemanticsNodes().withIndex().minBy { it.value.boundsInRoot.top }.index] }
    private fun clip() = ApplicationProvider.getApplicationContext<Context>().getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()

    @Test fun theTicketCopiesTheCodeAsItCame() {
        home(spec = Moving)
        say("Copy").performClick()
        rule.waitForIdle()
        assertEquals("482916", clip())
    }

    @Test @Config(qualifiers = WIDE) fun payingABillFoldsItAndUndoBringsItBack() {
        val graph = home(spec = Moving)
        rule.onAllNodesWithText("Mark as paid")[0].performClick()
        rule.waitForIdle()
        assertTrue(runBlocking { graph.reminders.reminder(ReminderId("r1")).first()!!.done })
        graph.undoLast()
        assertFalse(runBlocking { graph.reminders.reminder(ReminderId("r1")).first()!!.done })
        await("Tata Power", true)
    }

    @Test @Config(qualifiers = WIDE) fun aPaymentThatMayBeTheBillIsAskedFirst() {
        val graph = home(asking(graph()), spec = Moving)
        text("Paid?").performClick()
        await("Is Tata Power paid?")
        assertFalse(runBlocking { graph.reminders.reminder(ReminderId("r1")).first()!!.done })
        text("Yes, paid").performClick()
        rule.waitUntil(8_000) { runBlocking { graph.reminders.reminder(ReminderId("r1")).first()!!.done } }
    }

    @Test fun aTapOpensTheChat() {
        home()
        row("Rohan Kulkarni").performClick()
        assertEquals(listOf("chat t5"), opened)
    }

    @Test fun aSwipeArchivesAndUndoBringsItBack() {
        val graph = home(spec = Moving)
        row("Rohan Kulkarni").performTouchInput { swipe(Offset(500f, 10f), Offset(-150f, 10f), 250) }
        rule.waitUntil(10_000) { "t5" in graph.ids(Folder.ARCHIVE) }
        awaitGone("Rohan Kulkarni", true)
        graph.undoLast()
        await("Rohan Kulkarni", true)
    }

    @Test fun swipesAreAlsoActionsForTalkBack() {
        val graph = home(graph(Proto.copy(swipes = Proto.swipes.copy(toLeft = SwipeAction.DELETE, toRight = SwipeAction.PIN))))
        val node = rule.onNode(hasContentDescription("Rohan Kulkarni", substring = true) and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)).fetchSemanticsNode()
        val actions = node.config[SemanticsActions.CustomActions]
        assertEquals(setOf("Pin", "Delete"), actions.map { it.label }.toSet())
        rule.runOnIdle { actions.first { it.label == "Pin" }.action() }
        rule.waitUntil(10_000) { graph.chat("t5")!!.pinned }
    }

    @Test fun selectManyWithTheChipsAndActTogether() {
        val graph = home()
        row("Rohan Kulkarni").performTouchInput { longClick() }
        await("1 selected")
        await(chip("Unread"))
        rule.onNode(chip("Unread")).performClick()
        val unread = graph.ids().count { graph.chat(it)!!.unreadCount > 0 }
        await("$unread selected")
        // The code on the ticket is a normal row now.
        await("HDFC Bank, ₹2,499 at Myntra", true)
        text("Read").let { rule.onAllNodesWithText("Read") }.let { nodes -> nodes[nodes.fetchSemanticsNodes().lastIndex].performClick() }
        rule.waitUntil(10_000) { graph.ids().all { graph.chat(it)!!.unreadCount == 0 } }
        await("Messages")
        graph.undoLast()
        assertEquals(unread, graph.ids().count { graph.chat(it)!!.unreadCount > 0 })
    }

    @Test fun aDayCanBePickedWhole() {
        home()
        row("Rohan Kulkarni").performTouchInput { longClick() }
        awaitPicking()
        say("Select all, Today").performClick()
        rule.waitForIdle()
        say("Select all, Today").assertIsOn()
    }

    @Test @Config(qualifiers = TALL) fun aFingerDownTheCirclesPicksARange() {
        home()
        row("Rohan Kulkarni").performTouchInput { longClick() }
        // The cards step aside first, and the rows move.
        awaitPicking()
        val from = rule.onNode(hasContentDescription("Amazon", substring = true) and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions).not() and hasContentDescription("Desk lamp", substring = true)).fetchSemanticsNode().boundsInRoot
        rule.onNodeWithContentDescription("Stop selecting")
        rule.onAllNodes(androidx.compose.ui.test.isRoot())[0].performTouchInput {
            down(Offset(60f, from.center.y))
            repeat(18) { moveBy(Offset(0f, from.height / 6)) }
            up()
        }
        await("4 selected")
    }

    @Test fun movingToATabCanBecomeARule() {
        val graph = home()
        row("Amazon").performTouchInput { longClick() }
        await("1 selected")
        text("Move").performClick()
        await("Move Amazon")
        await("Always for Amazon · Orders")
        text("Always for Amazon · Orders").performClick()
        text("School").performClick()
        rule.waitUntil(10_000) { graph.chat("t6")!!.category.value == "school" }
        assertEquals(listOf(RuleCondition.SenderIs("AMAZON"), RuleCondition.InTab(CategoryId.ORDERS)), runBlocking { graph.categories.rules.first() }.last().conditions)
        graph.undoLast()
        assertEquals(CategoryId.ORDERS, graph.chat("t6")!!.category)
    }

    /** There is no "only this time" for the one chat of a person, so nobody is asked. */
    @Test fun aPersonIsMovedWithoutAQuestion() {
        val graph = home()
        row("Rohan Kulkarni").performTouchInput { longClick() }
        await("1 selected")
        text("Move").performClick()
        await("Move Rohan Kulkarni")
        rule.onNode(hasText("Always for", substring = true)).assertDoesNotExist()
        text("School").performClick()
        rule.waitUntil(10_000) { graph.chat("t5")!!.category.value == "school" }
    }

    @Test @Config(qualifiers = WIDE) fun aCardCanBeHiddenMovedAndEdited() {
        val graph = home()
        card("Tata Power").performTouchInput { longClick() }
        await("Hide")
        text("Hide").performClick()
        await("Bills hidden")
        assertFalse(graph.settings.settings.value.home.sections.first { it.kind == HomeSectionKind.BILLS }.on)
        text("Undo").performClick()
        rule.waitUntil(10_000) { graph.settings.settings.value.home.sections.first { it.kind == HomeSectionKind.BILLS }.on }
        await("Mark as paid")
        rule.waitForIdle()
        // It comes back where it was, not out of sight to the left.
        card("Tata Power").assertIsDisplayed()
        assertEquals("the card and the row", 2, rule.onAllNodesWithText("Tata Power", useUnmergedTree = true).fetchSemanticsNodes().size)
        val before = graph.settings.settings.value.home.sections.map { it.kind }
        card("Tata Power").performTouchInput { longClick() }
        await("Move")
        text("Move").performClick()
        await("Move down")
        say("Move down").performClick()
        rule.waitUntil(10_000) { graph.settings.settings.value.home.sections.map { it.kind } != before }
        text("Done").performClick()
        rule.waitForIdle()
        // The trip is first now, and the strip still shows its start.
        card("Pune to Mumbai CSMT").assertIsDisplayed().performTouchInput { longClick() }
        await("Edit Home")
        text("Edit Home").performClick()
        rule.waitForIdle()
        assertEquals("layout", opened.last())
    }

    @Test fun aTabShowsOnlyItsOwnMessages() {
        home(spec = Moving)
        rule.onNode(hasContentDescription("Travel", substring = true) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).performScrollTo().performClick()
        await("IRCTC", true)
        rule.waitForIdle()
        rule.onNode(hasContentDescription("Travel", substring = true) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).assertIsSelected()
    }

    @Test fun oneSimShowsItsOwnMessagesAndIsRemembered() {
        val graph = home()
        rule.onNode(hasText("Jio") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).performClick()
        awaitGone("Aai", true)
        await("Rohan Kulkarni", true)
        assertEquals("One(simId=SimId(value=2))", graph.settings.settings.value.sims.filter.toString())
    }

    @Test fun aNewMessageArrivesOnTop() {
        val graph = home(spec = Moving)
        graph.does(ConversationAction.ARCHIVE, "t5")
        awaitGone("Rohan Kulkarni", true)
        graph.does(ConversationAction.UNARCHIVE, "t5")
        await("Rohan Kulkarni", true)
    }

    @Test fun homeOpensOnTheLastTabAndKeepsTheStartTab() {
        val s = Proto.copy(tabs = Proto.tabs.copy(start = CategoryId.BILLS, rememberLast = true, last = CategoryId.TRAVEL))
        val graph = home(graph(s), waitFor = "IRCTC")
        rule.onNode(hasContentDescription("Personal", substring = true) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).performScrollTo().performClick()
        rule.waitUntil(8_000) { graph.settings.settings.value.tabs.last == CategoryId.PERSONAL }
        assertEquals(CategoryId.BILLS, graph.settings.settings.value.tabs.start)
    }

    @Test fun serviceMessagesHaveTheirOwnTab() {
        val graph = graph()
        runBlocking {
            graph.conversations.move(setOf(ConversationId("t5")), CategoryId.SERVICES, false)
        }
        home(graph, waitFor = "Aai")
        rule.onNode(hasContentDescription("Services", substring = true) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).performScrollTo().performClick()
        await("Rohan Kulkarni", true)
        assertEquals(listOf("t5"), graph.ids(category = CategoryId.SERVICES))
    }

    @Test fun wordsOfTheEngineAndOfSpendingTabsAreTranslated() {
        val zone = ZoneId.of("Asia/Kolkata")
        val words = Words(ApplicationProvider.getApplicationContext(), zone, Locale.forLanguageTag("en-IN"), use24Hour = false)
        assertEquals("Waiting list 12", words.tripStatus("Waitlist 12"))
        assertEquals("New time", words.tripStatus("Rescheduled"))
        assertEquals("Food", words.name(Category(CategoryId("spend-food"), origin = CategoryOrigin.SPENDING, colour = 0, iconKey = "food", spendCategory = "food")))
        val today = LocalDate.of(2026, 12, 25)
        val at = today.minusDays(1).atTime(16, 10).atZone(zone).toInstant().toEpochMilli()
        assertTrue(words.spokenTime(at, today).startsWith("Yesterday, 4:10 PM"))
    }

    @Test fun theDayStandsFirstAndADayWithoutATimeHasNone() {
        val zone = ZoneId.of("Asia/Kolkata")
        val words = Words(ApplicationProvider.getApplicationContext(), zone, Locale.forLanguageTag("en-IN"), use24Hour = true)
        val today = LocalDate.of(2026, 12, 25)
        fun at(day: Int, hour: Int, minute: Int = 0) = today.withDayOfMonth(day).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
        assertEquals("By 19:00, Desk lamp", words.arrives(at(25, 19), today, false, "Desk lamp"))
        assertEquals("Tomorrow by 19:00, Desk lamp", words.arrives(at(26, 19), today, false, "Desk lamp"))
        assertEquals("28 Dec by 19:00, Desk lamp", words.arrives(at(28, 19), today, false, "Desk lamp"))
        assertEquals("Today, Desk lamp", words.arrives(at(25, 23, 59), today, true, "Desk lamp"))
        // The flag is lost in old rows; the last minute of the day says the same.
        assertEquals("Today, Desk lamp", words.arrives(at(25, 23, 59), today, false, "Desk lamp"))
        assertEquals("Arrives today", words.arrives(at(25, 23, 59), today, true, null))
        assertEquals("Arrives by 19:00", words.arrives(at(25, 19), today, false, null))
        assertEquals("Today", words.arrival(at(25, 23, 59), today, false))
        assertEquals("By 19:00", words.arrival(at(25, 19), today, false))
        assertEquals("Tomorrow, Pune to Mumbai CSMT", words.dayOfTrip(at(26, 7, 15), today, "Pune", "Mumbai CSMT"))
        assertEquals("29 Dec at 11:00, Dr Mehta", words.dayFirst(at(29, 11), today, false, "Dr Mehta"))
        assertEquals("29 Dec, Dr Mehta", words.dayFirst(at(29, 9), today, true, "Dr Mehta"))
    }

    private val zone = ZoneId.of("Asia/Kolkata")
    private fun words(use24Hour: Boolean = false, tag: String = "en-IN") = Words(ApplicationProvider.getApplicationContext(), zone, Locale.forLanguageTag(tag), use24Hour)
    private fun maker(prefs: RowPrefs = RowPrefs()) = RowMaker(words(), LocalDate.of(2026, 12, 25), prefs, emptyList())
    /** The chat [id] with other facts in its last message. */
    private fun chatWith(id: String, kind: MessageKind? = null, detail: (Detail) -> Detail) = graph().chat(id)!!.let { c ->
        val last = c.last!!
        val insight = last.insight!!
        c.copy(last = last.copy(insight = insight.copy(kind = kind ?: insight.kind, detail = detail(insight.detail!!))))
    }

    @Test fun theClockIsWrittenAsInTheChat() {
        val at = LocalDate.of(2026, 12, 25).atTime(9, 18).atZone(zone).toInstant().toEpochMilli()
        val evening = LocalDate.of(2026, 12, 25).atTime(19, 0).atZone(zone).toInstant().toEpochMilli()
        listOf("en-IN", "en-US", "en-GB").forEach { tag ->
            assertEquals(tag, "9:18 AM", words(tag = tag).time(at))
            assertEquals(tag, "7 PM", words(tag = tag).shortTime(evening))
            assertEquals(tag, "09:18", words(true, tag).time(at))
            assertEquals(tag, "19:00", words(true, tag).shortTime(evening))
        }
    }

    @Test fun homeFollowsTheClockOfTheSettings() {
        val graph = home()
        await("9:18 AM", true)
        runBlocking { graph.settings.update { it.copy(language = it.language.copy(use24Hour = true)) } }
        await("09:18", true)
        assertTrue(rule.onAllNodes(hasText("9:18 AM", true) or hasContentDescription("9:18 AM", true), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    @Test fun aMessageShowsThePictureOfWhatItIsAbout() {
        fun icon(topic: String?, detail: Detail?) = graph().chat("t17")!!.let { c ->
            val last = c.last!!
            (pictureOf(c.copy(last = last.copy(insight = last.insight!!.copy(kind = MessageKind.SERVICE, detail = detail, topic = topic))), null) as? Picture.Icon)?.icon
        }
        val parcel = Detail.Parcel(null, null, null, Detail.Parcel.Stage.SHIPPED, null, null)
        assertEquals(CategoryIcon.Food.ref, icon("food", parcel))
        assertEquals(CategoryIcon.Shopping.ref, icon(null, parcel))
        assertEquals(CategoryIcon.Food.ref, icon("food", Detail.Event("Table for 4", null, null, emptyList(), null, type = Detail.Event.Type.TABLE)))
        assertEquals(CategoryIcon.Health.ref, icon("health", null))
        assertEquals("without a topic the company shows its letters", null, icon(null, null))
    }

    @Test fun onlyAFilmHasThePictureOfTheCinema() {
        val meeting = chatWith("t16", MessageKind.SERVICE) { Detail.Event("Parents' meeting", "School hall", null, emptyList(), null) }
        assertEquals(LineIcons.Calendar.ref, (pictureOf(meeting, null) as Picture.Icon).icon)
        assertEquals(CategoryIcon.Entertainment.ref, (pictureOf(graph().chat("t16")!!, null) as Picture.Icon).icon)
        assertEquals(CategoryIcon.Health.ref, (pictureOf(graph().chat("t17")!!, null) as Picture.Icon).icon)
        fun booking(type: Detail.Event.Type) = chatWith("t16", MessageKind.APPOINTMENT) { Detail.Event("Lotus", null, null, emptyList(), null, type = type) }
        assertEquals("a technician is no doctor", LineIcons.Calendar.ref, (pictureOf(booking(Detail.Event.Type.SERVICE), null) as Picture.Icon).icon)
        assertEquals(CategoryIcon.Entertainment.ref, (pictureOf(booking(Detail.Event.Type.FILM), null) as Picture.Icon).icon)
        assertEquals(TileTint.Sky, (pictureOf(meeting, null) as Picture.Icon).color)
        val corrected = chatWith("t16", MessageKind.APPOINTMENT) { Detail.Event("Lotus", null, null, listOf("F1"), null, type = Detail.Event.Type.FILM) }.let { c -> c.copy(last = c.last!!.let { it.copy(insight = it.insight!!.copy(topic = "food")) }) }
        assertEquals("what the user says counts more", CategoryIcon.Food.ref, (pictureOf(corrected, null) as Picture.Icon).icon)
        fun card(kind: ReminderKind) = Reminder(ReminderId("x"), kind, "Fire drill", null).picture()
        assertEquals(Picture.Icon(LineIcons.Calendar.ref, TileTint.Sky), card(ReminderKind.EVENT))
        assertEquals(CategoryIcon.Entertainment.ref, card(ReminderKind.FILM).icon)
    }

    @Test fun aParcelHasTheColourOfTheOrdersTab() {
        val parcel = Reminder(ReminderId("x"), ReminderKind.PARCEL, "Desk lamp", null)
        assertEquals(Picture.Icon(CategoryIcon.Shopping.ref, OrdersColor.Category), parcel.picture())
        val red = listOf(Category(CategoryId.ORDERS, origin = CategoryOrigin.BUILT_IN, colour = 0xFFAA0000.toInt(), iconKey = "orders"))
        val words = maker().let { RowMaker(it.words, it.today, it.prefs, red) }
        assertEquals(Color(0xFFAA0000), SectionMaker(words).reminder(parcel, HomeSectionKind.PARCELS).picture.color)
    }

    /** A forwarded code waits in the box of a chat, or has gone out from there. */
    @Test fun aCodeInADraftIsHiddenLikeInAMessage() {
        val text = "Your OTP is 482916. Do not share it."
        val draft = graph().chat("t2")!!.copy(draft = text)
        val sent = draft.copy(draft = null, last = draft.last!!.copy(body = text, outgoing = true, insight = null))
        val failed = sent.copy(last = sent.last!!.copy(state = DeliveryState.FAILED))
        listOf(draft, sent, failed).forEach { chat ->
            val row = maker(RowPrefs(hideCodes = true)).row(chat)
            assertTrue(row.snippet.text, "••••••" in row.snippet.text)
            assertTrue("482916" !in row.toString())
            maker().row(chat).let { open -> assertTrue("482916" in open.snippet.text); assertTrue("not for a shared screen", open.secret) }
        }
        assertTrue("1830" in maker(RowPrefs(hideCodes = true)).row(draft.copy(draft = "The train leaves at 1830")).snippet.text)
    }

    @Test fun aCodeThatAContactPassesOnIsHidden() {
        val chat = graph().chat("t5")!!
        fun row(body: String, subject: String? = null, hide: Boolean = true) =
            maker(RowPrefs(hideCodes = hide)).row(chat.copy(draft = null, last = chat.last!!.copy(body = body, subject = subject, outgoing = false, insight = null)))
        val code = row("Your OTP is 482916 for login. Do not share.")
        assertTrue(code.secret)
        for (said in listOf(code.snippet.text, code.spoken)) { assertFalse(said, "482916" in said); assertTrue(said, "for login" in said) }
        assertFalse("482916" in row("482916", subject = "Your OTP").snippet.text)
        assertFalse("482916" in row(" ", subject = "OTP 482916").snippet.text)
        assertTrue("482916" in row("Your OTP is 482916 for login.", hide = false).snippet.text)
        val plain = row("The gate is 4417 steps away")
        assertFalse(plain.secret)
        assertTrue("4417" in plain.snippet.text)
    }

    @Test fun anUnsurePaymentHasNoSignAndNoColour() {
        val unsure = maker().row(chatWith("t3") { (it as Detail.Transaction).copy(directionSure = false) })
        assertEquals("DMart", unsure.snippet.text)
        assertEquals(Fact.Amount("₹1,856", Sum.Plain, false), unsure.fact)
        val nobody = maker().row(chatWith("t3") { (it as Detail.Transaction).copy(directionSure = false, counterparty = null) })
        assertEquals("Payment", nobody.snippet.text)
        assertEquals(Fact.Amount("−₹1,856", Sum.Out, false), maker().row(graph().chat("t3")!!).fact)
    }

    @Test fun aTripWithoutATimeShowsNone() {
        val day = chatWith("t7") { (it as Detail.Trip).copy(dayOnly = true) }
        assertFalse(maker().row(day).spoken.contains("7:15 AM"))
        assertTrue(maker(RowPrefs(oneLine = true)).row(day).snippet.text.startsWith("Tomorrow C2 41"))
        assertTrue(maker().row(graph().chat("t7")!!).spoken.contains("7:15 AM"))
    }

    @Test fun aNumberAloneIsCalledATrain() {
        val route = Detail.Trip(Detail.Trip.Mode.TRAIN, "67324", null, null, null, null, null, emptyList(), null, null)
        fun said(d: Detail.Trip) = maker().row(chatWith("t7") { d }).snippet.text
        assertTrue(said(route), said(route).startsWith("Train 67324"))
        assertTrue(said(route.copy(name = "Deccan Queen")).startsWith("Deccan Queen"))
        assertTrue(said(route.copy(mode = Detail.Trip.Mode.FLIGHT, number = "6E 5317")).startsWith("6E 5317"))
        val card = Reminder(ReminderId("x"), ReminderKind.TRAIN, "67324", null, detail = route)
        assertEquals("Train 67324", SectionMaker(maker()).reminder(card, HomeSectionKind.TRIPS).title)
        assertEquals("Deccan Queen", SectionMaker(maker()).reminder(card.copy(title = "Deccan Queen", detail = route.copy(name = "Deccan Queen")), HomeSectionKind.TRIPS).title)
    }

    @Test fun aSimHasOneColourAndOneShortName() {
        val graph = graph(Proto.copy(sims = SimSettings(looks = mapOf(1 to SimLook("Office", 0xFF0E8F8E.toInt(), "WK")))))
        val sims = graph.sims.sims.value
        val office = SimStyle("Office", Color(0xFF0E8F8E), "WK")
        assertEquals(office, sims.styles().first())
        assertEquals(office, maker(RowPrefs(simMarks = sims)).row(graph.chat("t3")!!).sim)
    }

    /** Moves the list with a finger that stops before it lets go. */
    private fun drag(by: Float) = rule.onAllNodes(isRoot()).onFirst().performTouchInput {
        down(Offset(300f, if (by < 0) 1400f else 600f))
        repeat(12) { moveBy(Offset(0f, by / 12), 20) }
        advanceEventTime(400)
        up()
    }

    @Test fun theRoundButtonMakesRoomForACodeBehindIt() {
        // Enough above the list that the parcel can lie behind the bar after some scrolling.
        // Without a card for the parcel, or its row would leave the code to the card.
        inDock(graph(Proto.section(HomeSectionKind.SHORTCUTS, size = SectionSize.LARGE).section(HomeSectionKind.BALANCES, size = SectionSize.SMALL).section(HomeSectionKind.PARCELS, on = false)))
        val button = hasContentDescription("New message") and SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)
        fun buttons() = rule.onAllNodes(button).fetchSemanticsNodes().count { it.boundsInRoot.top > 1_450f && it.boundsInRoot.left > 600f }
        fun code() = rule.onAllNodes(hasContentDescription("Copy 6071"), useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()?.boundsInRoot?.takeIf { it.height > 0f }
        assertEquals("at the top", 1, buttons())
        repeat(8) { if ((code()?.center?.y ?: 9_999f) > 1_200f) drag(-500f) }
        rule.waitForIdle()
        assertEquals("further down", 0, buttons())
        // Back up until the parcel stands exactly where the button would be.
        repeat(8) { code()!!.center.y.let { y -> if (y < 1_560f) drag(1_590f - y + 20f) } }
        rule.waitForIdle()
        val place = code()!!
        assertTrue("$place", place.center.y in 1_540f..1_660f)
        shoot("dock_code")
        assertEquals("over the code", 0, buttons())
        // The copy button is the end of the chip, in the room that the round button left.
        rule.onAllNodes(isRoot()).onFirst().performTouchInput { click(Offset(place.right - 40f, place.center.y)) }
        rule.waitForIdle()
        assertEquals("6071", clip())
        // Without a code behind it the button is back.
        drag(330f)
        rule.waitForIdle()
        assertEquals("away from the code", 1, buttons())
    }

    @Test fun nothingRunsWhileNothingHappens() {
        home(spec = Moving)
        rule.mainClock.advanceTimeBy(3_000)
        rule.waitForIdle()
        val frames = rule.mainClock.currentTime
        rule.waitForIdle()
        // A running animation would push the clock on.
        assertEquals(frames, rule.mainClock.currentTime)
    }
}
