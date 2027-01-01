package com.dhananjaytech.messages.plan

import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.fake.FakeData
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.AccountId
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.ReminderAlert
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.SimFilter
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.plan.edit.EditForm
import com.dhananjaytech.messages.plan.edit.EditStart
import com.dhananjaytech.messages.plan.edit.draftFrom
import com.dhananjaytech.messages.plan.edit.keep
import com.dhananjaytech.messages.plan.money.CardDue
import com.dhananjaytech.messages.plan.money.dues
import com.dhananjaytech.messages.plan.money.matches
import com.dhananjaytech.messages.plan.money.usable
import com.dhananjaytech.messages.plan.reminders.Agenda
import com.dhananjaytech.messages.plan.reminders.StripMap
import com.dhananjaytech.messages.plan.reminders.agenda
import com.dhananjaytech.messages.plan.reminders.billsToPay
import com.dhananjaytech.messages.plan.reminders.nextChange
import com.dhananjaytech.messages.plan.reminders.sums
import com.dhananjaytech.messages.plan.text.cleanAmountInput
import com.dhananjaytech.messages.plan.text.guess
import com.dhananjaytech.messages.plan.text.parseAmount
import com.dhananjaytech.messages.plan.text.plain
import com.dhananjaytech.messages.plan.text.signed
import com.dhananjaytech.messages.plan.text.text
import com.dhananjaytech.messages.plan.text.totals
import com.dhananjaytech.messages.plan.text.words
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules behind the pages, without a screen. */
class LogicTest {
    private val zone = ZoneId.of(FakeData.ZONE)
    private val today = LocalDate.of(2026, 12, 25)
    private val open = FakeData.reminders.filter { !it.done }

    private fun message(id: String) = runBlocking { FakeAppGraph().messages.message(MessageId(id)).first()!! }

    @Test fun amounts() {
        assertEquals("₹1,73,144", Money(17314400).text())
        assertEquals("₹12,34,56,789.05", Money(12345678905).text())
        assertEquals("₹999", Money(99900).text())
        assertEquals("\$1,234,567", Money(123456700, "USD").text())
        assertEquals("−₹1,856", Money(185600).signed(false))
        assertEquals("+₹0.50", Money(50).signed(true))
        assertEquals("2084", Money(208400).plain())
        assertEquals("2084.50", Money(208450).plain())
    }

    @Test fun typedAmounts() {
        assertEquals(Money(208450), parseAmount("2,084.50"))
        assertEquals(Money(200), parseAmount("2."))
        listOf("", "0", "abc", "1.2.3", "-5").forEach { assertNull(it, parseAmount(it)) }
        assertEquals("12.34", cleanAmountInput("1a2.3.45"))
        assertEquals("1234", cleanAmountInput("₹1,234"))
    }

    @Test fun sumsAreKeptPerCurrency() {
        assertEquals(listOf(Money(300), Money(500, "USD")), listOf(Money(100), Money(500, "USD"), Money(200)).totals())
        assertTrue(emptyList<Money>().totals().isEmpty())
    }

    @Test fun guessesOnlyWhatIsClear() {
        assertEquals(Money(64000), guess("Txn alert ref 0091 amt 640 dr sb/33")?.amount)
        assertFalse(guess("Txn alert ref 0091 amt 640 dr sb/33")!!.incoming)
        assertTrue(guess("Rs.500 credited to a/c 12")!!.incoming)
        assertNull("two amounts", guess("Rs 500 debited. Bal Rs 900"))
        assertNull("no direction", guess("Rs 500 for you"))
        assertNull("both directions", guess("Rs 500 debited, credited to Asha"))
        assertNull("no marked amount", guess("Call 1800 paid"))
        assertEquals(listOf("0091", "640"), words("ref 0091 amt 640 dr sb/33").filter { it.amount != null }.map { it.text })
    }

    @Test fun agendaPutsLateItemsFirstToday() {
        val late = open.first { it.id.value == "r1" }.copy(id = ReminderId("late"), at = FakeData.dec(20))
        val loose = late.copy(id = ReminderId("loose"), at = null)
        val (days, undated) = agenda(open + late + loose, today, zone)
        assertEquals(today, days.first().date)
        assertEquals(listOf("late", "r6"), days.first().items.map { it.id.value })
        assertEquals(listOf(25, 26, 27, 28, 29, 2, 10), days.map { it.date.dayOfMonth })
        assertEquals(listOf("loose"), undated.map { it.id.value })
    }

    @Test fun everyCardHasARowAndEveryDayABeginning() {
        val late = List(3) { open.first().copy(id = ReminderId("late$it"), at = FakeData.dec(20) + it) }
        val loose = late[0].copy(id = ReminderId("loose"), at = null)
        val (days, undated) = agenda(open + late + loose, today, zone)
        val all = Agenda(today, days, undated)
        assertEquals("each card once, and no card twice", (open + late + loose).map { it.id.value }.toSet(), all.rows.map { it.key }.toSet())
        assertEquals(open.size + 4, all.rows.size)
        days.forEach { day ->
            val start = all.start(day.date)
            assertEquals(day.items, (start..all.rows[start].last).map { all.rows[it].reminder })
            assertEquals(listOf(start), all.rows.indices.filter { all.rows[it].day === day && all.rows[it].first })
        }
        assertEquals(loose, all.rows.last().reminder)
        assertEquals(-1, all.start(today.plusDays(100)))

        // A day with nothing on it that the user asked for.
        val asked = all.showing(today.plusDays(100))
        assertEquals("day-${today.plusDays(100).toEpochDay()}", asked.rows[asked.start(today.plusDays(100))].key)
        assertEquals(all.rows.size + 1, asked.rows.size)
        assertSame(all, all.showing(today))

        // A finished card is gone from the data, but it keeps its place until its farewell is over.
        for (one in open + late + loose) {
            val (left, undatedLeft) = agenda((open + late + loose).filter { it.id != one.id }, today, zone)
            assertEquals(all.rows.map { it.key }, Agenda(today, left, undatedLeft).keeping(listOf(one), zone).rows.map { it.key })
            assertEquals(all.rows.map { it.key }, all.keeping(listOf(one), zone).rows.map { it.key })
        }
        assertSame(all, all.keeping(emptyList(), zone))
    }

    @Test fun nextRoundOfAPaidBillCountsAWeekBefore() {
        val bill = open.first { it.id.value == "r1" }
        val next = bill.copy(id = ReminderId("next"), at = FakeData.time(2027, 1, 28), sourceMessageId = null)
        val paid = listOf(bill.copy(done = true))
        assertEquals(listOf(Money(208400)), billsToPay(listOf(next), emptyList(), FakeData.NOW).sums())
        assertTrue(billsToPay(listOf(next), paid, FakeData.NOW).isEmpty())
        assertEquals(listOf(Money(208400)), billsToPay(listOf(next), paid, FakeData.time(2027, 1, 22)).sums())
        assertEquals("a new bill message", listOf(Money(208400)), billsToPay(listOf(next.copy(sourceMessageId = MessageId("m4"))), paid, FakeData.NOW).sums())
    }

    @Test fun wakesForTheTrainOnly() {
        assertEquals(FakeData.dec(26), nextChange(open, FakeData.NOW, zone))
        assertEquals(FakeData.dec(26, 7, 15), nextChange(open, FakeData.dec(26, 1, 0), zone))
        assertEquals(FakeData.dec(26, 8, 1), nextChange(open, FakeData.dec(26, 8, 0) + 20_000, zone))
    }

    @Test fun stripKnowsEveryDay() {
        val map = StripMap(today, 366, day = 100f, gap = 4f, month = 90f)
        val jan1 = map.index(LocalDate.of(2027, 1, 1))
        assertEquals(7, jan1)
        assertEquals(7 * 104f, map.slot(jan1))
        assertEquals(7 * 104f + 90f, map.dayStart(jan1))
        assertEquals(8 * 104f + 90f, map.slot(jan1 + 1))
        for (i in 0 until map.days) assertEquals(i, map.nearest(map.slot(i)))
    }

    @Test fun throwLandsOnADayAndNeverFurtherThanAWeek() {
        val map = StripMap(today, 366, day = 100f, gap = 4f, month = 90f)
        val stops = (0 until map.days).map(map::slot).toSet()
        for (v in listOf(-90_000f, -300f, 0f, 250f, 1_000f, 90_000f)) assertTrue("$v", map.landing(1_000f, v) in stops)
        assertTrue(map.landing(0f, 90_000f) <= 7 * 104f + 90f)
        assertEquals(0f, map.landing(0f, -5_000f))
        assertEquals(104f, map.landing(80f, 0f))
    }

    @Test fun cardFindsItsBill() {
        val card = FakeData.accounts.first { it.ending == "7702" }
        assertEquals(CardDue(FakeData.time(2027, 1, 2), false), dues(FakeData.accounts, FakeData.reminders)[card.id])
        val paid = FakeData.reminders.map { if (it.kind == ReminderKind.CARD) it.copy(done = true, doneAt = FakeData.NOW) else it }
        assertEquals(CardDue(null, true), dues(FakeData.accounts, paid)[card.id])
        assertNull(dues(FakeData.accounts, emptyList())[card.id])
        assertNull(dues(FakeData.accounts, FakeData.reminders)[AccountId("hdfc")])
    }

    @Test fun simFilterNeverHidesEverything() {
        val gone = SimFilter.One(SimId(9))
        assertEquals(SimFilter.All, usable(gone, FakeData.sims))
        assertEquals(SimFilter.All, usable(SimFilter.One(FakeData.JIO), FakeData.sims.take(1)))
        assertEquals(SimFilter.One(FakeData.JIO), usable(SimFilter.One(FakeData.JIO), FakeData.sims))
        assertFalse((null as SimId?).matches(SimFilter.One(FakeData.JIO)))
        assertTrue((null as SimId?).matches(SimFilter.Unknown))
    }

    @Test fun formKeepsWhatWasNotTouched() {
        FakeData.reminders.forEach { assertEquals(it, EditForm(EditStart(it, false), zone).result()) }
    }

    /** The clinic cancelled the visit while its form was open: Save does not make it again. */
    @Test fun aReminderThatIsGoneIsNotMadeAgain() {
        val graph = FakeAppGraph()
        val visit = FakeData.reminders.first { it.id.value == "r1" }.copy(id = ReminderId("gone"), sourceMessageId = null)
        val form = EditForm(EditStart(visit, false), zone).apply { title = "Mother" }
        val titles = runBlocking { graph.keep(form); graph.reminders.reminders(ReminderFilter.ALL).first().map { it.title } }
        assertFalse("Mother" in titles)
    }

    /** The real bill came while the form of its empty round was open: what the user changed goes to the bill. */
    @Test fun anEditOfARoundGoesToItsBill() {
        val graph = FakeAppGraph()
        val bill = FakeData.reminders.first { it.id.value == "r1" }
        val round = bill.copy(id = ReminderId("bill:x#2027-01-28"), amount = null, sourceMessageId = null, roundOf = "1234@x")
        val asked = object : com.dhananjaytech.messages.model.AppGraph by graph {
            override val reminders = object : com.dhananjaytech.messages.model.ReminderRepository by graph.reminders {
                override suspend fun billOf(round: com.dhananjaytech.messages.model.Reminder) = if (round.roundOf == "1234@x") bill else null
            }
        }
        val later = FakeData.NOW + 86_400_000L
        val now = runBlocking {
            asked.keep(EditForm(EditStart(round, false), zone).apply { title = "Home broadband" })
            asked.keep(EditForm(EditStart(round, false), zone).apply { snooze = later })
            graph.reminders.reminder(bill.id).first()!!
        }
        assertEquals(listOf<Any?>("Home broadband", bill.amount, bill.at, later), listOf(now.title, now.amount, now.at, now.snoozedUntil))
    }

    /** The bill was paid while the user wrote another title: only the title is new. */
    @Test fun savingAnOpenFormKeepsWhatHappenedMeanwhile() {
        val graph = FakeAppGraph()
        val bill = FakeData.reminders.first { it.id.value == "r1" }
        val form = EditForm(EditStart(bill, false), zone)
        form.title = "Power"
        val paid = runBlocking {
            graph.reminders.setDone(bill.id, true)
            graph.keep(form)
            graph.reminders.reminder(bill.id).first()!!
        }
        assertEquals(listOf("Power", true), listOf(paid.title, paid.done))
        // A newer message has another amount and day; the user changed the time of the alert.
        form.title = bill.title
        form.setAlertTime(8 * 60)
        val newer = bill.copy(amount = Money(99_00), at = bill.at!! + 86_400_000L, note = "new")
        assertEquals(newer.copy(alerts = form.result().alerts), form.onto(newer))
    }

    @Test fun anAlertThatWasLeftAloneStaysTheAppsOwn() {
        val own = FakeData.reminders.first().copy(alerts = listOf(ReminderAlert(0, 540, automatic = true), ReminderAlert(1, 540, automatic = true)))
        val form = EditForm(EditStart(own, false), zone)
        assertEquals(own, form.result())
        form.toggleAlert(1)
        form.toggleAlert(3)
        assertEquals(listOf(ReminderAlert(0, 540, automatic = true), ReminderAlert(3, 540)), form.result().alerts)
    }

    @Test fun alertFollowsTheTimeUntilItIsSet() {
        val form = EditForm(EditStart(draftFrom(message("m2"), FakeData.NOW, zone), true), zone)
        assertEquals("the message says 12:15", 12 * 60 + 15, form.alertMinute)
        form.chooseTime(LocalTime.of(14, 0))
        assertEquals(14 * 60, form.alertMinute)
        form.setAlertTime(8 * 60)
        form.chooseTime(LocalTime.of(16, 0))
        assertEquals(8 * 60, form.alertMinute)
    }

    @Test fun draftReadsTheMessage() {
        // A code, or an amount that is hidden, never becomes the title.
        val code = message("m2").let { it.copy(body = "Your OTP is 482916 or 730154", insight = it.insight?.copy(kind = MessageKind.OTP, detail = null)) }
        assertEquals("Sample Bank", draftFrom(code, FakeData.NOW, zone, "Sample Bank").title)
        val balance = code.copy(body = "Balance INR 2450", insight = null)
        assertEquals("Sample Bank", draftFrom(balance, FakeData.NOW, zone, "Sample Bank", hidesAmounts = true).title)
        assertEquals("Balance INR 2450", draftFrom(balance, FakeData.NOW, zone, "Sample Bank").title)
        assertEquals(ReminderKind.FILM, draftFrom(message("m16"), FakeData.NOW, zone).kind)
        assertEquals(ReminderKind.DOCTOR, draftFrom(message("m17"), FakeData.NOW, zone).kind)
        fun typed(type: Detail.Event.Type) = message("m17").let { m -> draftFrom(m.copy(insight = m.insight!!.copy(detail = (m.insight!!.detail as Detail.Event).copy(type = type))), FakeData.NOW, zone).kind }
        assertEquals("a technician is no doctor", ReminderKind.EVENT, typed(Detail.Event.Type.SERVICE))
        assertEquals(ReminderKind.FILM, typed(Detail.Event.Type.SHOW))
        val bill = draftFrom(message("m4"), FakeData.NOW, zone)
        assertEquals(listOf<Any?>(ReminderKind.BILL, "Tata Power", Money(208400), FakeData.dec(28)), listOf(bill.kind, bill.title, bill.amount, bill.at))
    }
}
