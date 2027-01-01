package com.dhananjaytech.messages.plan

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import com.dhananjaytech.messages.design.motion.AppMotion
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.design.theme.MotionLevel
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.AppPermission
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderRepository
import com.dhananjaytech.messages.model.Repeat
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.PlanOptions
import com.dhananjaytech.messages.model.settings.ScreenOptions
import com.dhananjaytech.messages.plan.reminders.Agenda
import com.dhananjaytech.messages.plan.reminders.AgendaDay
import com.dhananjaytech.messages.plan.reminders.AgendaSync
import com.dhananjaytech.messages.plan.reminders.StripMap
import com.dhananjaytech.messages.testing.assertSizes
import com.dhananjaytech.messages.testing.intoView
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

private const val TALL = "en-rIN-w390dp-h1500dp-xhdpi"

class RemindersTest : Stage() {
    private fun open(graph: AppGraph = graph(), spec: DesignSpec = Light, waitFor: String = "Desk lamp") = graph.also { show(spec, waitFor, tab = 1) { RemindersScreen(it, reminders, contentPadding = bars) } }
    private fun AppGraph.get(id: String): Reminder? = runBlocking { reminders.reminder(ReminderId(id)).first() }
    private fun describe(text: String) = rule.onNodeWithContentDescription(text)
    private val list get() = rule.onAllNodes(hasScrollToKeyAction())[1]

    @Test @Config(qualifiers = TALL) fun payingFoldsTheCardAndUndoBringsItBack() {
        val graph = open(spec = Moving)
        describe("Mark Tata Power as paid").performClick()
        rule.waitForIdle()
        assertTrue(graph.get("r1")!!.done)
        await("₹15,960")
        await("Done 2")
        // Its next month arrives as a new reminder.
        val undo = (graph as FakeAppGraph).undo
        runBlocking { undo.undo(undo.pending.value!!.id) }
        assertFalse(graph.get("r1")!!.done)
        await("₹18,044")
        await("Mark Tata Power as paid")
    }

    @Test fun aDragDuringADistantDateJumpRestoresFullOpacity() {
        val today = LocalDate.of(2026, 12, 25)
        val days = List(40) { AgendaDay(today.plusDays(it.toLong()), emptyList()) }
        val map = StripMap(today, days.size, 40f, 4f, 60f)
        lateinit var sync: AgendaSync
        show(Moving) {
            val scope = rememberCoroutineScope()
            val list = rememberLazyListState()
            val strip = rememberLazyListState()
            sync = remember { AgendaSync(list, strip, scope, today) }
            LazyColumn(state = list) { items(days.size) { Box(Modifier.height(120.dp)) } }
            LazyRow(state = strip) { items(days.size) { Box(Modifier.height(10.dp)) } }
        }
        rule.mainClock.autoAdvance = false
        rule.runOnIdle {
            sync.show(Agenda(today, days, emptyList()), 0)
            sync.go(days[30].date, true, map, AppMotion(MotionLevel.Full, 1f))
        }
        rule.mainClock.advanceTimeBy(48)
        rule.runOnIdle {
            assertTrue(sync.opacity < 1f)
            sync.release()
            assertEquals(1f, sync.opacity)
        }
        rule.mainClock.advanceTimeBy(200)
        assertEquals(1f, sync.opacity)
    }

    @Test fun aTapOnTheOpenTabGoesBackToToday() {
        val ways = mutableListOf<Boolean>()
        val graph = graph()
        show(Moving, "Desk lamp", tab = 1) { RemindersScreen(graph, reminders, contentPadding = bars, onScrolled = { ways += it }) }
        list.performTouchInput { swipeUp() }
        rule.waitForIdle()
        assertTrue("the bar hears the way down", ways.last())
        assertTrue("the plus makes room", dock.tucked)
        rule.onNode((hasText("Reminders") or hasContentDescription("Reminders")) and hasClickAction()).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("3 bills to pay").assertIsDisplayed()
        assertFalse("and the way up", ways.last())
        assertFalse(dock.tucked)
    }

    private fun askGraph() = graph().also { graph -> runBlocking { graph.reminders.save(graph.get("r1")!!.copy(repeat = Repeat.NONE, maybePaidByMessageId = message("m3"))) } }

    @Test @Config(qualifiers = TALL) fun asksWhenAPaymentMayBeTheBill() {
        val graph = open(askGraph(), waitFor = "Already paid?")
        shoot("reminders_ask")
        rule.onNodeWithText("Already paid?").performClick()
        assertEquals(listOf<Any>(message("m3")), opened)
        describe("Mark Tata Power as paid").performClick()
        awaitGone("Already paid?")
        assertTrue(graph.get("r1")!!.done)
    }

    @Test @Config(qualifiers = TALL) fun noMeansNotPaid() {
        val fake = askGraph()
        val answers = mutableListOf<Pair<String, Boolean>>()
        val graph = object : AppGraph by fake {
            override val reminders = object : ReminderRepository by fake.reminders {
                override suspend fun setDone(id: ReminderId, done: Boolean) { answers += id.value to done }
            }
        }
        open(graph, waitFor = "Already paid?")
        describe("Tata Power is not paid").performClick()
        rule.waitForIdle()
        assertEquals(listOf("r1" to false), answers)
    }

    @Test fun theDateSheetSetsTheDate() {
        val graph = open(spec = Light.copy(motion = MotionLevel.Reduced))
        openLamp()
        await("Save")
        rule.onNodeWithText("Fri, 25 Dec").performClick()
        await("Done")
        rule.onAllNodes(hasContentDescription("30 December", substring = true)).onLast().performClick()
        rule.onNodeWithText("Done").performClick()
        await("Wed, 30 Dec")
        rule.onNodeWithText("Save").performClick()
        awaitGone("Save")
        assertEquals("the hour stays", com.dhananjaytech.messages.fake.FakeData.dec(30, 19), graph.get("r6")!!.at)
    }

    @Test @Config(qualifiers = TALL) fun snoozeUntilAnyTime() {
        val graph = open(spec = Moving)
        rule.onNodeWithText("Tata Power").performClick()
        await("Save")
        rule.onNodeWithText("Other time").performClick()
        await("Snooze until", substring = true)
        shoot("edit_snooze")
        rule.onNodeWithText("Tomorrow, 6:00 PM").intoView().performClick()
        await("Snooze until tomorrow", substring = true)
        rule.onNodeWithText("Snooze until tomorrow", substring = true).performClick()
        await("26 Dec", substring = true)
        rule.onNodeWithText("Save").performClick()
        awaitGone("Save")
        assertEquals(com.dhananjaytech.messages.fake.FakeData.dec(26, 18), graph.get("r1")!!.snoozedUntil)
    }

    @Test @Config(qualifiers = "en-rIN-w320dp-h1500dp-xhdpi") fun longCodeOnASmallPhone() {
        val graph = graph()
        val lamp = graph.get("r6")!!
        runBlocking { graph.reminders.save(lamp.copy(detail = (lamp.detail as Detail.Parcel).copy(deliveryCode = "482913"))) }
        open(graph)
        shoot("reminders_long_code")
    }

    @Test @Config(qualifiers = TALL) fun aCancelledTripSaysSo() {
        val graph = graph()
        val trip = runBlocking { graph.reminders.reminders(ReminderFilter.UPCOMING).first() }.first { it.detail is Detail.Trip }
        listOf("Cancelled", "Waitlist 12").forEachIndexed { i, status ->
            runBlocking { graph.reminders.save(trip.copy(id = ReminderId("trip$i"), detail = (trip.detail as Detail.Trip).copy(status = status))) }
        }
        open(graph, waitFor = "Cancelled")
        await("Waiting list 12")
        shoot("reminders_trip_status")
    }

    @Test fun thePagesStayBelowTheClock() {
        val graph = graph()
        lateinit var view: android.view.View
        var page by mutableStateOf(1)
        show(waitFor = "Desk lamp") {
            view = LocalView.current
            if (page == 1) RemindersScreen(graph, reminders) else MoneyScreen(graph, money)
        }
        listOf(1 to "Reminders", 2 to "Money").forEach { (number, title) ->
            rule.runOnUiThread { page = number }
            await(title)
            rule.runOnUiThread {
                ViewCompat.dispatchApplyWindowInsets(view.rootView, WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 100, 0, 0)).build())
            }
            rule.waitForIdle()
            val top = rule.onNodeWithText(title).fetchSemanticsNode().boundsInRoot.top
            assertTrue("$title starts at $top px", top >= 100f)
        }
    }

    @Test @Config(qualifiers = TALL) fun optionsHideTheStripTripsAndParcels() {
        val options = PlanOptions(dateStrip = false, showTrips = false, showParcels = false)
        open(graph(AppSettings(startDone = true, screens = ScreenOptions(plan = options))), waitFor = "Tata Power")
        listOf("Desk lamp", "Deccan Queen").forEach { rule.onNodeWithText(it).assertDoesNotExist() }
        assertEquals("only the list is left", 1, rule.onAllNodes(hasScrollToKeyAction()).fetchSemanticsNodes().size)
        shoot("reminders_options")
    }

    @Test @Config(qualifiers = TALL) fun stampAndFoldInTheMiddle() {
        val graph = open(spec = Moving)
        rule.mainClock.autoAdvance = false
        describe("Mark Tata Power as paid").performClick()
        rule.mainClock.advanceTimeBy(300)
        shoot("moving_stamp", wait = false)
        rule.mainClock.advanceTimeBy(150)
        shoot("moving_fold", wait = false)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertTrue(graph.get("r1")!!.done)
    }

    @Test fun undoDuringTheFarewell() {
        val graph = open(spec = Moving) as FakeAppGraph
        rule.mainClock.autoAdvance = false
        describe("Mark as delivered, Desk lamp").performClick()
        rule.mainClock.advanceTimeBy(200)
        runBlocking { graph.undo.undo(graph.undo.pending.value!!.id) }
        rule.mainClock.autoAdvance = true
        await("Mark as delivered, Desk lamp")
        rule.onNodeWithText("Desk lamp").assertIsDisplayed()
        assertFalse(graph.get("r6")!!.done)
    }

    @Test fun tapOnADayMovesTheList() {
        open(spec = Moving)
        describe("Tuesday, 29 December, 1 reminder").performClick()
        rule.waitForIdle()
        describe("Tuesday, 29 December, 1 reminder").assertIsSelected()
        rule.onNodeWithText("Dr Mehta, Apollo Clinic").assertIsDisplayed()
    }

    @Test fun scrollingTheListMovesTheStrip() {
        open(spec = Moving)
        describe("Friday, 25 December, 1 reminder").assertIsSelected()
        list.performTouchInput { swipeUp(startY = height * 0.8f, endY = height * 0.1f) }
        rule.waitForIdle()
        assertTrue(rule.onAllNodes(hasContentDescription("Friday, 25 December, 1 reminder")).fetchSemanticsNodes().none { it.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Selected) { false } })
    }

    @Test fun throwingTheStripDoesNotChoose() {
        open(spec = Moving)
        rule.onAllNodes(hasScrollToKeyAction())[0].performTouchInput { swipeLeft() }
        rule.waitForIdle()
        rule.onNodeWithText("Desk lamp").assertIsDisplayed()
    }

    @Test fun emptyDayOffersToAdd() {
        open()
        describe("Wednesday, 30 December, 0 reminders").performClick()
        await("Nothing on this day")
        shoot("reminders_empty_day")
        rule.onNodeWithText("Add").performClick()
        await("Wed, 30 Dec")
    }

    @Test fun codeIsCopiedExactly() {
        open()
        describe("Copy delivery code 6 0 7 1").performClick()
        await("Copied delivery code 6 0 7 1")
        val clip = ApplicationProvider.getApplicationContext<Context>().getSystemService(ClipboardManager::class.java).primaryClip
        assertEquals("6071", clip!!.getItemAt(0).text.toString())
        shoot("reminders_copied")
    }

    @Test @Config(qualifiers = TALL) fun editsAmountAndAlerts() {
        val graph = open(spec = Moving)
        rule.onNodeWithText("Tata Power").performClick()
        await("Save")
        describe("Amount").performTextReplacement("2100.50")
        rule.onNodeWithText("3 days before").performClick()
        rule.onNodeWithText("Yearly").performClick()
        describe("One day later").performClick()
        rule.onNodeWithText("Save").performClick()
        awaitGone("Save")
        val saved = graph.get("r1")!!
        assertEquals(Money(210050), saved.amount)
        assertEquals(listOf(1, 3), saved.alerts.map { it.daysBefore })
        assertEquals("YEARLY", saved.repeat.name)
        assertEquals(com.dhananjaytech.messages.fake.FakeData.dec(29), saved.at)
    }

    @Test @Config(qualifiers = TALL) fun snoozeIsNotAnEdit() {
        val graph = open(spec = Moving)
        rule.onNodeWithText("Tata Power").performClick()
        await("Save")
        rule.onNodeWithText("Tonight").performClick()
        rule.onNodeWithText("Save").performClick()
        awaitGone("Save")
        assertEquals(com.dhananjaytech.messages.fake.FakeData.dec(25, 19), graph.get("r1")!!.snoozedUntil)
        assertFalse(graph.get("r1")!!.edited)
    }

    @Test fun addsAReminder() {
        val graph = open(spec = Moving)
        describe("New reminder").performClick()
        await("Save")
        rule.onNodeWithText("Save").assertIsNotEnabled()
        describe("Title").performTextInput("Water the plants")
        rule.onNodeWithText("Save").assertIsEnabled().performClick()
        awaitGone("Save")
        assertTrue(runBlocking { graph.reminders.reminders(ReminderFilter.UPCOMING).first() }.any { it.title == "Water the plants" && it.at == com.dhananjaytech.messages.fake.FakeData.dec(26) })
    }

    @Test @Config(qualifiers = TALL) fun theFirstReminderWithATimeAsksForAlarmsOnce() {
        val graph = graph()
        graph.system.current.value = graph.system.current.value.copy(granted = AppPermission.entries.toSet() - AppPermission.EXACT_ALARMS)
        open(graph)
        val question = "Allow alarms, so that your reminders ring on time?"
        fun save(title: String, id: String) {
            rule.onNodeWithText(title).performTouchInput { click(androidx.compose.ui.geometry.Offset(20f, 20f)) }
            await("Save")
            describe("Title").performTextReplacement("$title $id")
            rule.onNodeWithText("Save").performClick()
        }
        // A bill has a day and no time.
        save("Tata Power", "x")
        awaitGone("Save")
        assertFalse(question in spoken())
        save("Desk lamp", "y")
        await(question)
        shoot("edit_ask_alarms")
        rule.assertSizes()
        // It is saved already, whatever the answer is.
        rule.onNodeWithText("Not now").performClick()
        awaitGone("Save")
        save("Dr Mehta, Apollo Clinic", "z")
        awaitGone("Save")
        assertFalse(question in spoken())
    }

    @Test fun ignoreCanBeUndone() {
        val graph = open(spec = Moving) as FakeAppGraph
        openLamp()
        await("Ignore")
        rule.onNodeWithText("Ignore").performClick()
        awaitGone("Desk lamp")
        assertEquals(null, graph.get("r6"))
        runBlocking { graph.undo.undo(graph.undo.pending.value!!.id) }
        await("Desk lamp")
    }

    @Test fun talkBackCanDoEverything() {
        val graph = open()
        val card = rule.onNode(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions) and (hasText("Desk lamp") or hasAnyDescendant(hasText("Desk lamp"))))
        val actions = card.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Mark as delivered", "Open message", "Send to…", "Snooze 1 hour", "Snooze until tomorrow", "Ignore"), actions.map { it.label })
        rule.runOnUiThread { actions[3].action() }
        rule.waitForIdle()
        assertEquals(graph.clock.now() + 3_600_000, graph.get("r6")!!.snoozedUntil)
    }

    @Test fun doneCanGoBack() {
        val graph = open(waitFor = "Done 1")
        rule.onNodeWithText("Done 1").performClick()
        await("Paid 23 Dec")
        rule.onNodeWithText("Airtel").performClick()
        assertEquals(listOf<Any>(message("m15")), opened)
        describe("Move Airtel back to Upcoming").performClick()
        await("Nothing done yet")
        assertFalse(graph.get("r8")!!.done)
    }

    @Test fun lastOneDoneShowsTheEmptyPage() {
        val graph = graph()
        runBlocking { graph.reminders.reminders(ReminderFilter.UPCOMING).first().filter { it.id.value != "r6" }.forEach { graph.reminders.delete(it.id) } }
        open(graph, Moving)
        describe("Mark as delivered, Desk lamp").performClick()
        await("No reminders")
        shoot("reminders_empty")
    }

    @Test fun notTheSmsApp() {
        val graph = graph()
        graph.system.current.value = graph.system.current.value.copy(isDefaultSmsApp = false)
        open(graph)
        await("Not your default SMS app")
        shoot("reminders_not_default")
        graph.system.current.value = graph.system.current.value.copy(isDefaultSmsApp = true, granted = AppPermission.entries.toSet() - AppPermission.NOTIFICATIONS)
        await("Notifications are off")
        shoot("reminders_notifications_off")
        graph.system.current.value = graph.system.current.value.copy(granted = AppPermission.entries.toSet() - AppPermission.EXACT_ALARMS)
        awaitGone("Notifications are off")
        assertFalse("larms" in spoken())
    }

    @Test fun brokenDataCanBeRetried() {
        var broken = true
        val fake = graph()
        val graph = object : AppGraph by fake {
            override val reminders = object : ReminderRepository by fake.reminders {
                override fun reminders(filter: ReminderFilter): Flow<List<Reminder>> = flow {
                    if (broken) error("no data")
                    emit(fake.reminders.reminders(filter).first())
                }
            }
        }
        open(graph, waitFor = "Could not open this page")
        shoot("reminders_failed")
        broken = false
        rule.onNodeWithText("Try again").performClick()
        await("Desk lamp")
    }

    @Test @Config(qualifiers = TALL) fun longAndIndianText() {
        val graph = graph()
        val base = graph.get("r1")!!
        runBlocking {
            graph.reminders.save(base.copy(id = ReminderId("h"), title = "महाराष्ट्र राज्य विद्युत वितरण कंपनी का दिसंबर का बिजली बिल", amount = Money(123456789000), at = com.dhananjaytech.messages.fake.FakeData.dec(26)))
            graph.reminders.save(base.copy(id = ReminderId("t"), title = "தமிழ்நாடு மின்சார வாரியம்", at = com.dhananjaytech.messages.fake.FakeData.dec(24)))
        }
        open(graph)
        await("1 day late")
        shoot("reminders_indian")
    }
}
