package com.dhananjaytech.messages.plan

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.fake.FakeData
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Detail.Parcel.Stage as Step
import com.dhananjaytech.messages.intel.Detail.Trip.Mode
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.AccountId
import com.dhananjaytech.messages.model.AccountKind
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.IndexPhase
import com.dhananjaytech.messages.model.IndexState
import com.dhananjaytech.messages.model.MoneyAccount
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.ReminderRepository
import com.dhananjaytech.messages.model.Repeat
import com.dhananjaytech.messages.model.SystemRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/** The states that review 3 found without a picture. Each picture also checks the words that matter in it. */
@Config(qualifiers = "en-rIN-w390dp-h1100dp-xhdpi")
class StateShots : Stage() {
    private fun dec(day: Int, hour: Int = 0, minute: Int = 0) = FakeData.dec(day, hour, minute)
    private fun fake(id: String) = FakeData.reminders.first { it.id.value == id }
    private val bill = fake("r1")
    private val lamp = fake("r6")
    private val box = lamp.detail as Detail.Parcel
    private val train = fake("r3")
    private val ride = train.detail as Detail.Trip
    private val airtel = fake("r8")

    private fun parcel(id: String, item: String, stage: Step, day: Int, code: String? = null) =
        lamp.copy(id = ReminderId(id), title = item, at = dec(day, 19), detail = box.copy(item = item, stage = stage, deliveryCode = code, expectedAt = dec(day, 19)))

    private fun trip(id: String, kind: ReminderKind, trip: Detail.Trip, allDay: Boolean = false) = train.copy(id = ReminderId(id), kind = kind, at = trip.departsAt, allDay = allDay, note = null, detail = trip)

    private fun upcoming(name: String, vararg open: Reminder, spec: DesignSpec = Light, waitFor: String, graph: AppGraph = graph()) {
        val all = graph.with(open = open.toList(), done = emptyList())
        show(spec, waitFor, tab = 1) { RemindersScreen(all, reminders, contentPadding = bars) }
        shoot(name)
    }

    private fun says(vararg words: String) = spoken().replace('\u202f', ' ').replace('\u00a0', ' ').let { said -> words.forEach { assertTrue("$it is missing in $said", it in said) } }

    @Test fun lateBillAlone() {
        upcoming("state_late_bill", bill.copy(at = dec(23)), waitFor = "Tata Power")
        says("2 days late", "1 bill to pay")
    }

    @Test fun snoozedCards() {
        upcoming("state_snoozed", bill.copy(snoozedUntil = dec(26, 9)), lamp.copy(snoozedUntil = dec(25, 21)), train.copy(snoozedUntil = dec(26, 6)), waitFor = "Desk lamp")
        says("Snoozed until tomorrow, 9:00 AM", "Snoozed until today, 9:00 PM")
    }

    @Test fun parcelsInTrouble() {
        upcoming(
            "state_parcels", parcel("a", "Kettle", Step.DELAYED, 25), parcel("b", "Shoes", Step.RETURNED, 25), parcel("c", "Lamp shade", Step.SHIPPED, 27), parcel("d", "Books", Step.OUT_FOR_DELIVERY, 24, "4410"),
            waitFor = "Kettle",
        )
        says("Delayed", "Returned", "By yesterday", "By 27 Dec, 7 PM", "Mark Shoes done", "Mark as delivered, Kettle")
    }

    @Test fun trackingOpensTheSourceOnlyWhenThereIsNoDeliveryCode() {
        upcoming("state_track", lamp, parcel("way", "Books", Step.SHIPPED, 25), waitFor = "Books")
        rule.onNodeWithText("Track").performClick()
        assertEquals(listOf(lamp.sourceMessageId), opened)
    }

    @Test fun twoParcelsOnOneDay() = upcoming("state_two_parcels", lamp, parcel("b", "Shoes", Step.OUT_FOR_DELIVERY, 25, "4410"), waitFor = "Shoes")

    @Test @Config(qualifiers = "en-rIN-w390dp-h1500dp-xhdpi") fun racSeatsFlightAndBus() {
        upcoming(
            "state_trips",
            trip("rac", ReminderKind.TRAIN, ride.copy(status = "RAC")),
            trip("many", ReminderKind.TRAIN, ride.copy(seats = listOf("C2 41", "C2 42", "C2 43"), status = "Confirmed")),
            trip("fly", ReminderKind.FLIGHT, Detail.Trip(Mode.FLIGHT, "6E 2043", "IndiGo", "Mumbai", "Bengaluru", dec(27, 6, 10), dec(27, 8, 0), listOf("14C"), "X7QK2P", "Rescheduled")),
            trip("bus", ReminderKind.BUS, Detail.Trip(Mode.BUS, null, "Neeta Travels", "Pune", "Goa", dec(28, 22, 30), null, listOf("L7"), null, "Confirmed")),
            waitFor = "IndiGo",
        )
        says("RAC", "Coach C2", "Seats 41, 42, 43", "PNR ${ride.reference}", "PNR X7QK2P", "New time")
    }

    @Test fun tripsThatSayLess() {
        upcoming(
            "state_trips_less",
            trip("day", ReminderKind.TRAIN, ride.copy(departsAt = dec(26), arrivesAt = null, seats = emptyList(), reference = null, dayOnly = true), allDay = true),
            trip("bare", ReminderKind.TRAIN, ride.copy(from = null, to = null, name = null, number = null, departsAt = dec(27), arrivesAt = null, seats = emptyList(), status = "Waitlist 12", dayOnly = true), allDay = true).copy(title = "Train"),
            waitFor = "Mumbai CSMT",
        )
        says("Waiting list", "12")
        assertFalse("12:00" in spoken())
    }

    @Test @Config(qualifiers = "en-rIN-w320dp-h2200dp-xhdpi") fun tripsAndParcelsInLargeText() {
        upcoming(
            "state_big", parcel("a", "Kettle", Step.SHIPPED, 27), parcel("d", "Books", Step.OUT_FOR_DELIVERY, 25, "4410"), trip("rac", ReminderKind.TRAIN, ride.copy(status = "Waitlist 12")),
            spec = Big, waitFor = "Kettle",
        )
        says("Out for delivery, by 7 PM", "On the way, by 27 Dec, 7 PM", ride.reference!!)
        assertEquals(emptyList<String>(), cutTexts())
        assertEquals(emptyList<String>(), brokenWords())
    }

    @Test fun nextRoundHasNoAmount() {
        upcoming("state_next_round", bill.copy(id = ReminderId("n"), at = FakeData.time(2027, 1, 28), amount = null, sourceMessageId = null, detail = null), waitFor = "Tata Power")
        says("In 34 days")
        listOf("Mark as paid", "₹").forEach { assertFalse(it, it in spoken()) }
    }

    @Test fun longDoneList() {
        val done = (0 until 24).map { i -> airtel.copy(id = ReminderId("d$i"), title = "Bill $i", doneAt = FakeData.time(2026, 12 - i / 6, 20 - i % 6)) } +
            train.copy(id = ReminderId("off"), done = true, detail = ride.copy(status = "Cancelled")) +
            parcel("back", "Shoes", Step.RETURNED, 24).copy(done = true, doneAt = dec(24, 12))
        val all = graph().with(open = emptyList(), done = done.sortedByDescending { it.doneAt ?: it.at })
        show(waitFor = "Done 26", tab = 1) { RemindersScreen(all, reminders, contentPadding = bars) }
        rule.onNodeWithText("Done 26").performClick()
        await("Bill 0")
        shoot("state_done_long")
        says("December 2026", "November 2026", "Cancelled 26 Dec", "Returned 24 Dec")
    }

    @Test fun firstReading() {
        val fake = graph()
        val graph = object : AppGraph by fake {
            override val system = object : SystemRepository by fake.system {
                override val index = MutableStateFlow(IndexState(IndexPhase.FIRST_READ, 41_200, 100_000))
            }
        }
        upcoming("state_reading", bill, waitFor = "Tata Power", graph = graph)
        says("Sorting 41,200 of 1,00,000 SMS")
    }

    @Test fun nothingIsCalledPaidByItself() {
        val done = listOf(
            bill.copy(at = dec(18), done = true, over = true), airtel, lamp.copy(at = dec(20, 19), done = true, over = true),
        )
        var asked = listOf<Pair<ReminderId, Boolean>>()
        val base = graph().with(open = emptyList(), done = done)
        val all = object : AppGraph by base {
            override val reminders = object : ReminderRepository by base.reminders {
                override suspend fun setDone(id: ReminderId, done: Boolean) { asked = asked + (id to done) }
            }
        }
        show(waitFor = "Done 3", tab = 1) { RemindersScreen(all, reminders, contentPadding = bars) }
        rule.onNodeWithText("Done 3").performClick()
        await("Due 18 Dec")
        shoot("state_done_over")
        says("Expected 20 Dec", "Paid 23 Dec")
        assertFalse("Paid 18 Dec" in spoken())
        rule.onNodeWithContentDescription("Mark Tata Power as paid").performClick()
        rule.waitForIdle()
        assertEquals(listOf(bill.id to true), asked)
    }

    @Test fun aWaitingListThatMoves() {
        upcoming(
            "state_waiting_list", trip("w", ReminderKind.TRAIN, ride.copy(status = "Waitlist 3", seats = emptyList())).copy(waitlist = listOf(24, 12, 3)),
            trip("c", ReminderKind.TRAIN, ride.copy(status = "Confirmed")).copy(waitlist = listOf(24, 12, 3)), waitFor = "Confirmed",
        )
        says("24 → 12 → 3", "Waiting list 24, 12, 3", "Coach C2")
    }

    @Test @Config(qualifiers = "en-rIN-w390dp-h1500dp-xhdpi") fun alertsInHours() {
        val graph = graph()
        show(waitFor = "Save") { ReminderEditScreen(graph, {}, reminderId = ReminderId("r5")) }
        rule.onNodeWithText("3 hours before").performClick()
        rule.onNodeWithText("Every 28 days").performClick()
        shoot("state_edit_hours")
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        val saved = runBlocking { graph.reminders.reminder(ReminderId("r5")).first()!! }
        assertEquals(listOf<Int?>(180), saved.alerts.mapNotNull { it.minutesBefore })
        assertEquals(Repeat.EVERY_28_DAYS, saved.repeat)
    }

    private val card = FakeData.accounts.last()
    private fun money(name: String, spec: DesignSpec = Light, waitFor: String, graph: AppGraph) {
        show(spec, waitFor, tab = 2) { MoneyScreen(graph, money, contentPadding = bars) }
        shoot(name)
    }

    @Test fun cardThatIsLate() {
        money("state_card_late", waitFor = "SBI Card", graph = graph().with(open = listOf(fake("r2").copy(at = dec(22)))))
        says("Due 22 Dec")
    }

    /** Its day passed and nobody paid. "Paid" here would cost a late fee. */
    @Test fun cardWhoseDayPassed() {
        money("state_card_over", waitFor = "SBI Card", graph = graph().with(open = emptyList(), done = listOf(fake("r2").copy(at = dec(15), done = true, over = true))))
        says("Due 15 Dec")
        assertFalse("Paid" in spoken().replace("Yes, paid ₹640", ""))
    }

    @Test fun cardThatIsPaid() {
        money("state_card_paid", waitFor = "SBI Card", graph = graph().with(open = emptyList(), done = listOf(fake("r2").copy(done = true, doneAt = dec(25, 9)))))
        says("Paid")
    }

    private fun account(name: String, account: MoneyAccount, waitFor: String, content: @Composable (AppGraph) -> Unit) {
        val graph = graph().with(accounts = listOf(account))
        show(waitFor = waitFor) { content(graph) }
        shoot(name)
    }

    @Test fun cardAccount() {
        val graph = graph()
        show(waitFor = "₹14,320") { AccountScreen(graph, card.id, {}, {}) }
        shoot("state_account_card")
    }

    @Test fun loanWithoutPayments() {
        val loan = MoneyAccount(AccountId("loan"), "HDFC Bank", AccountKind.LOAN, "5521", balance = Money(82500000), asOf = dec(5, 10))
        account("state_account_loan", loan, "No payments") { AccountScreen(it, loan.id, {}, {}) }
    }

    @Test fun renameAndHide() {
        val graph = graph()
        show(waitFor = "DMart") { AccountScreen(graph, FakeData.accounts.first().id, {}, {}) }
        rule.onNodeWithContentDescription("More").performClick()
        await("Hide account")
        shoot("state_account_menu")
        rule.onNodeWithText("Rename").performClick()
        await("Name")
        shoot("state_account_rename")
    }
}
