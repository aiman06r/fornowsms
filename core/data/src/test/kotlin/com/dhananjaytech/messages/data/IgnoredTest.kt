package com.dhananjaytech.messages.data

import com.dhananjaytech.messages.intel.AccountHint
import com.dhananjaytech.messages.data.repo.UserData
import com.dhananjaytech.messages.intel.AccountType
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Detail.Parcel.Stage
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.intel.SmsInput
import com.dhananjaytech.messages.intel.SmsIntel
import com.dhananjaytech.messages.model.AccountId
import com.dhananjaytech.messages.model.AccountKind
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderAlert
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.Repeat
import com.dhananjaytech.messages.model.UndoKind
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the user ignored stays ignored, and nothing else goes with it. */
class IgnoredTest : DataTest() {
    private fun day(day: Int, month: Int = 12, year: Int = 2026) = LocalDate.of(year, month, day).atStartOfDay(ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()
    private suspend fun all() = data.reminders.reminders(ReminderFilter.ALL).first()
    private suspend fun ignored() = data.ignored.ignored.first()
    private suspend fun undo() { data.undo.undo(assertNotNull(data.undo.pending.value).id) }
    private suspend fun arrive(sender: String, body: String, at: Long = clock.time): Message { clock.time = maxOf(clock.time, at); return data.arrival(Ref(0, phone.sms(sender, body, at)))!!.message }

    private suspend fun until(what: String, test: suspend () -> Boolean) = try { withTimeout(10_000) { while (!test()) delay(20) } } catch (e: TimeoutCancellationException) { throw AssertionError(what) }

    private val facts = HashMap<String, Pair<MessageKind, Detail?>>()
    private fun says(text: String, detail: Detail?, kind: MessageKind = when (detail) { is Detail.Trip -> MessageKind.TRAVEL; is Detail.Parcel -> MessageKind.ORDER; is Detail.Bill -> MessageKind.BILL; is Detail.Transaction -> MessageKind.TRANSACTION; is Detail.Event -> MessageKind.APPOINTMENT; else -> MessageKind.OFFER }) {
        facts[text] = kind to detail
        intel.facts = facts::get
    }
    private fun bill(amount: Long?, due: Long?, ending: String? = null, minimum: Long? = null, biller: String = "Myntra") = Detail.Bill(biller, amount?.let(::Money), minimum?.let(::Money), due, ending, "bills")
    private fun parcel(stage: Stage, tracking: String? = null) = Detail.Parcel(null, null, tracking, stage, null, null, dayOnly = true)
    private fun train(pnr: String?, departs: Long, status: String? = null, number: String = "12124") = Detail.Trip(Detail.Trip.Mode.TRAIN, number, null, "Pune", "Mumbai", departs, null, emptyList(), pnr, status, dayOnly = true)

    private val voucher = "Your voucher worth Rs 1000 expires on 28 Dec"
    private suspend fun wrongBill(): Message { says(voucher, bill(100_000, day(28))); return arrive("VM-MYNTRA-S", voucher, NOW - DAY) }

    // ---- Out of every list, and back

    @Test fun ignoreTakesTheReminderAwayAndLeavesTheMessage() = test {
        val sms = wrongBill()
        val wrong = all().single()
        assertTrue(wrong.byApp)
        assertTrue(data.reminders.alertsBetween(NOW, NOW + 10 * DAY).isNotEmpty())
        data.ignored.ignore(wrong.id)
        assertTrue(all().isEmpty())
        assertNull(data.reminders.reminder(wrong.id).first())
        assertNull(data.reminders.forMessage(sms.id).first())
        assertTrue(data.reminders.alertsBetween(NOW, NOW + 10 * DAY).isEmpty())
        assertEquals(voucher, data.messages.message(sms.id).first()!!.body)
        assertTrue(data.ignored.isIgnored(sms.id).first())
        assertEquals(listOf(sms.id), ignored().map { it.message?.id })
        assertEquals(UndoKind.IGNORE, data.undo.pending.value!!.kind)
        undo()
        assertEquals(wrong, all().single())
        assertFalse(data.ignored.isIgnored(sms.id).first())
        assertTrue(ignored().isEmpty())
        assertEquals("0", rows("SELECT COUNT(*) FROM correction").single())
    }

    @Test fun checkingOneBillOnlyReadsRemovedRemindersThatCanMatch() = test {
        val bill = wrongBill()
        val log = java.util.concurrent.CopyOnWriteArrayList<String>()
        statements = log
        assertFalse(data.ignored.isIgnored(bill.id).first())
        statements = null
        val reads = log.filter { it.contains("FROM reminder WHERE", ignoreCase = true) }
        assertTrue(reads.isNotEmpty() && reads.all { "sourceFingerprint" in it && "parts" in it }, reads.toString())
        data.reminders.delete(all().single().id)
        assertTrue(data.ignored.isIgnored(bill.id).first())
    }

    @Test fun itComesBackFromTheListAndFromTheMessage() = test {
        val sms = wrongBill()
        val wrong = all().single()
        data.ignored.ignore(sms.id)
        assertTrue(all().isEmpty())
        data.ignored.bringBack(ignored().single())
        assertEquals(wrong, all().single())
        data.ignored.ignore(wrong.id)
        data.ignored.bringBack(sms.id)
        assertEquals(wrong, all().single())
        assertTrue(ignored().isEmpty())
    }

    /** One mechanism with "Not a payment". */
    @Test fun anIgnoredPaymentIsInNoSum() = test {
        val sms = arrive("VM-HDFCBK-S", "Rs.500 debited XX1234 to Zomato", NOW - DAY)
        data.money.correct(sms.id, Correction(spendCategory = "bills"), remember = false)
        suspend fun spent() = data.money.summary(NOW - 9 * DAY, NOW + DAY).first().spent.minor
        assertEquals(50_000, spent())
        data.ignored.ignore(sms.id)
        assertEquals(0, spent())
        assertTrue(data.money.recent(9).first().isEmpty())
        assertTrue(data.money.correction(sms.id).first()!!.notMoney)
        undo()
        assertEquals(50_000L to "bills", spent() to data.money.entry(sms.id).first()!!.spendCategory)
        data.money.correct(sms.id, Correction(notMoney = true), remember = false)
        assertTrue(data.ignored.isIgnored(sms.id).first())
        data.ignored.bringBack(ignored().single())
        assertEquals(50_000, spent())
    }

    /** The payment fits the wrong bill as well as the real one, so it closed neither. */
    @Test fun thePaymentGoesToTheRealBill() = test {
        says("offer", bill(79_900, day(26), biller = "Airtel"))
        says("bill", bill(79_900, day(28), biller = "Airtel"))
        val offer = arrive("VM-AIRTEL-S", "offer", NOW - 3 * DAY)
        val real = arrive("VM-AIRTEL-S", "bill", NOW - 3 * DAY + MIN)
        arrive("VM-HDFCBK-S", "Rs.799 debited XX1234 to Airtel", NOW - DAY)
        assertEquals(listOf(false, false), all().map { it.done })
        data.ignored.ignore(offer.id)
        assertEquals(listOf(real.id to true), all().map { it.sourceMessageId to it.done })
    }

    /** A card says what is due from its newest bill. */
    @Test fun aWrongBillLeavesNothingDueOnTheCard() = test {
        says("statement", bill(5_000_00, day(30), "1234", 250_00, "HDFC Bank"))
        says("offer", bill(9_000_00, day(29), "1234", 1_00, "HDFC Bank"))
        arrive("VM-HDFCBK-S", "statement", NOW - 3 * DAY)
        val wrong = arrive("VM-HDFCBK-S", "offer", NOW - DAY)
        suspend fun due() = data.money.accounts.first().single { it.id == AccountId("hdr:HDFCBK:1234") }.due
        assertEquals(Money(9_000_00), due())
        data.ignored.ignore(wrong.id)
        assertEquals(Money(5_000_00), due())
        undo()
        assertEquals(Money(9_000_00), due())
    }

    @Test fun ignoredConfirmationNoLongerPaysTheStatement() = test {
        says("statement", bill(50_000, day(30), "1234", 500, "HDFC Bank"))
        says("confirmation", bill(50_000, null, "1234", 500, "HDFC Bank").copy(paid = true))
        arrive("VM-HDFCBK-S", "statement", NOW - 2 * DAY)
        val receipt = arrive("VM-HDFCBK-S", "confirmation", NOW - DAY)
        assertTrue(all().single().done)
        assertEquals(NOW - DAY, data.money.accounts.first().single().paidAt)
        data.ignored.ignore(receipt.id)
        assertFalse(all().single().done)
        assertNull(data.money.accounts.first().single().paidAt)
        data.ignored.bringBack(receipt.id)
        assertEquals(NOW - DAY, data.money.accounts.first().single().paidAt)
        assertTrue(all().single().done)
    }

    /** "Not paid" in Reminders counts in Money too, until the next statement. */
    @Test fun theUsersNotPaidCountsForTheCardToo() = test {
        says("statement", bill(50_000, day(30), "1234", 500, "HDFC Bank"))
        says("confirmation", bill(50_000, null, "1234", 500, "HDFC Bank").copy(paid = true))
        says("next statement", bill(70_000, day(30, 1, 2027), "1234", 700, "HDFC Bank"))
        says("next confirmation", bill(70_000, null, "1234", 700, "HDFC Bank").copy(paid = true))
        suspend fun paidAt() = data.money.accounts.first().single().paidAt
        arrive("VM-HDFCBK-S", "statement", NOW - 2 * DAY); arrive("VM-HDFCBK-S", "confirmation", NOW - DAY)
        assertEquals(NOW - DAY, paidAt())
        data.reminders.setDone(all().single().id, false)
        assertNull(paidAt())
        data.reminders.setDone(all().single().id, true)
        assertEquals(NOW - DAY, paidAt())
        data.reminders.setDone(all().single().id, false)
        arrive("VM-HDFCBK-S", "next statement", day(10, 1, 2027)); arrive("VM-HDFCBK-S", "next confirmation", day(20, 1, 2027))
        assertEquals(day(20, 1, 2027), paidAt())
    }

    /** The day to pay by is not always in the statement, and the next one can come before that day. */
    @Test fun theNotPaidOfOneStatementIsNotForTheNextOne() = test {
        says("statement", bill(50_000, null, "1234", 500, "HDFC Bank"))
        says("confirmation", bill(50_000, null, "1234", 500, "HDFC Bank").copy(paid = true))
        says("next statement", bill(70_000, day(15, 2, 2027), "1234", 700, "HDFC Bank"))
        says("another statement", bill(60_000, day(5, 2, 2027), "1234", 600, "HDFC Bank"))
        says("another confirmation", bill(70_000, null, "1234", 700, "HDFC Bank").copy(paid = true))
        suspend fun paidAt() = data.money.accounts.first().single().paidAt
        arrive("VM-HDFCBK-S", "statement", NOW - 2 * DAY); arrive("VM-HDFCBK-S", "confirmation", NOW - DAY)
        assertEquals(NOW - DAY, paidAt())
        data.reminders.setDone(all().single().id, false)
        assertNull(paidAt(), "without a day to pay by")
        arrive("VM-HDFCBK-S", "another statement", day(10, 1, 2027))
        data.reminders.setDone(all().single { it.amount == Money(60_000) }.id, false)
        arrive("VM-HDFCBK-S", "next statement", day(20, 1, 2027)); arrive("VM-HDFCBK-S", "another confirmation", day(25, 1, 2027))
        assertEquals(day(25, 1, 2027), paidAt(), "the next statement came before the day of the one before")
    }

    @Test fun ignoredPaymentFallsBackToThePreviousBalanceAndCreditAndKeepsChoices() = test {
        close()
        start(object : SmsIntel by intel {
            override fun analyze(input: SmsInput) = intel.analyze(input).let { read ->
                val payment = read.detail as? Detail.Transaction
                if (payment?.accountEnding != "1234") read else read.copy(account = AccountHint("1234", AccountType.CREDIT_CARD,
                    available = if (payment.incoming) Money(700_00) else Money(200_00)))
            }
        })
        val bank = "VM-HDFCBK-S"
        val other = arrive(bank, "Rs.50 debited XX4321 Balance Rs.123", NOW - 3 * DAY)
        val earlier = arrive(bank, "Rs.100 debited XX1234 Balance Rs.400", NOW - 2 * DAY)
        val id = AccountId("hdr:HDFCBK:1234")
        suspend fun card() = data.money.accounts.first().single { it.id == id }
        data.money.rename(id, "House")
        data.money.setKind(id, AccountKind.LOAN)
        data.money.setHidden(id, true)
        val previous = card()
        val latest = arrive(bank, "Rs.500 credited XX1234 Balance Rs.900", NOW - DAY)
        val before = card()
        assertEquals(Money(700_00), before.available)
        assertEquals(NOW - DAY, before.paidAt)
        data.ignored.ignore(latest.id)
        assertEquals(previous, card())
        undo()
        assertEquals(before, card())
        data.ignored.ignore(latest.id)
        data.ignored.ignore(earlier.id)
        assertEquals(listOf(other.id), data.money.recent(5).first().map { it.messageId })
        assertEquals(Money(123_00), data.money.accounts.first().single().balance)
        data.ignored.bringBack(earlier.id)
        assertEquals(previous, card())
    }

    @Test fun alwaysNotAPaymentRecountsTheOtherAccountAndUndoRestoresIt() = test {
        val bank = "VM-HDFCBK-S"
        arrive(bank, "Rs.50 debited XX4321 to Amit. Balance Rs.123", NOW - 3 * DAY)
        val first = arrive(bank, "Rs.100 debited XX1234 to Ravi. Balance Rs.400", NOW - 2 * DAY)
        val other = arrive(bank, "Rs.33 debited XX4321 to Ravi. Balance Rs.90", NOW - DAY)
        suspend fun balance() = data.money.accounts.first().single { it.id == AccountId("hdr:HDFCBK:4321") }.balance
        assertEquals(Money(90_00), balance())
        data.money.correct(first.id, Correction(notMoney = true), remember = true)
        assertNull(data.money.entry(other.id).first())
        assertEquals(Money(123_00), balance())
        undo()
        assertNotNull(data.money.entry(other.id).first())
        assertEquals(Money(90_00), balance())
    }

    /** The restore stopped after the Ignore of the first message was here. The user corrects the second one, and the restore goes on. */
    @Test fun aCorrectionMadeWhileARestoreIsStoppedIsJoinedWithTheOneOfTheBackup() = test {
        val first = wrongBill()
        says("follow up", bill(100_000, day(28)))
        val last = arrive("VM-MYNTRA-S", "follow up", NOW)
        val (a, b) = listOf(first, last).map { data.ref(it.id)!! }
        data.money.correct(last.id, Correction(amount = Money(90_00), counterparty = "Shoes"), remember = false)
        data.ignored.ignore(first.id)
        val saved = data.userData.marks(listOf(a, b))
        close()
        dbName = "other-${UUID.randomUUID()}.db"
        start()
        data.syncer.sync()
        data.userData.keepMarks(mapOf(a to saved.getValue(a)))
        data.money.setSpendCategory(last.id, "food")
        restart()
        repeat(2) { data.userData.keepMarks(mapOf(b to saved.getValue(b))) }
        assertTrue(data.ignored.isIgnored(last.id).first())
        data.ignored.bringBack(last.id)
        assertEquals(Correction(amount = Money(90_00), counterparty = "Shoes", spendCategory = "food"), data.money.correction(last.id).first())
    }

    /** What the user said here is never turned round by a backup. */
    @Test fun aBackupOnlyFillsWhatACorrectionLeftOpen() = test {
        val pay = arrive("VM-HDFCBK-S", "Rs.500 debited XX1234 to Zomato", NOW)
        val ref = data.ref(pay.id)!!
        suspend fun keep(fix: Correction) = data.userData.keepMarks(mapOf(ref to UserData.Mark(correction = fix)))
        data.money.setSpendCategory(pay.id, "food")
        keep(Correction(spendCategory = "travel", counterparty = "Dinner"))
        assertEquals(Correction(spendCategory = "food", counterparty = "Dinner"), data.money.correction(pay.id).first())
        keep(Correction(notMoney = true, ignored = true))
        assertEquals(Correction(spendCategory = "food", counterparty = "Dinner"), data.money.correction(pay.id).first())
        data.ignored.ignore(pay.id)
        keep(Correction(amount = Money(90_00)))
        assertTrue(data.ignored.isIgnored(pay.id).first())
    }

    @Test fun aLaterBackupBatchFillsAnInheritedIgnoreButKeepsLocalChoices() = test {
        val first = wrongBill()
        says("follow up", bill(100_000, day(28)))
        val last = arrive("VM-MYNTRA-S", "follow up", NOW)
        val a = data.ref(first.id)!!
        val b = data.ref(last.id)!!
        data.money.setSpendCategory(last.id, "bills")
        data.ignored.ignore(first.id)
        val saved = data.userData.marks(listOf(a, b))
        for (local in listOf(null, "food")) {
            close()
            dbName = "other-${UUID.randomUUID()}.db"
            start()
            data.syncer.sync()
            if (local != null) data.money.setSpendCategory(last.id, local)
            data.userData.keepMarks(mapOf(a to saved.getValue(a)))
            assertTrue(data.ignored.isIgnored(last.id).first())
            restart()
            data.userData.keepMarks(mapOf(b to saved.getValue(b)))
            data.ignored.bringBack(last.id)
            assertEquals(Correction(spendCategory = local ?: "bills"), data.money.correction(last.id).first())
        }
    }

    @Test fun aRestoredMarkAndAnInheritedMarkBothRemoveAccountFacts() = test {
        val bank = "VM-HDFCBK-S"
        says("real", bill(50_000, day(30), "1234", 500, "HDFC Bank"))
        says("offer", bill(90_000, day(29), "1234", 100, "HDFC Bank"))
        says("offer again", bill(90_000, day(29), "1234", 100, "HDFC Bank"))
        arrive(bank, "real", NOW - 3 * DAY)
        val offer = arrive(bank, "offer", NOW - 2 * DAY)
        data.ignored.ignore(offer.id)
        val marks = data.userData.marks(listOf(data.ref(offer.id)!!))
        close()
        dbName = "other-${UUID.randomUUID()}.db"
        start()
        data.syncer.sync()
        suspend fun due() = data.money.accounts.first().single().due
        assertEquals(Money(90_000), due())
        data.userData.keepMarks(marks)
        assertEquals(Money(50_000), due())
        val more = arrive(bank, "offer again", NOW - DAY)
        assertTrue(data.ignored.isIgnored(more.id).first())
        assertEquals(Money(50_000), due())
        data.money.setSpendCategory(more.id, "bills")
        val refs = listOf(data.ref(offer.id)!!, data.ref(more.id)!!)
        val saved = data.userData.marks(refs)
        for (order in listOf(refs, refs.reversed())) {
            close()
            dbName = "other-${UUID.randomUUID()}.db"
            start()
            data.syncer.sync()
            data.userData.keepMarks(order.associateWith { saved.getValue(it) })
            assertEquals(Money(50_000), due())
            data.rebuildIndex()
            assertEquals(Money(50_000), due())
            data.ignored.bringBack(more.id)
            assertEquals(Money(90_000), due())
            assertEquals(Correction(spendCategory = "bills"), data.money.correction(more.id).first())
        }
    }

    // ---- It stays ignored

    @Test fun afterARestartAndARebuild() = test {
        val sms = wrongBill()
        data.ignored.ignore(sms.id)
        restart()
        assertTrue(all().isEmpty())
        assertTrue(data.ignored.isIgnored(sms.id).first())
        data.rebuildIndex()
        assertTrue(all().isEmpty())
        assertEquals(1, ignored().size)
    }

    /** Another kind, another day and another name give another id. */
    @Test fun afterANewEngineReadsItOtherwise() = test {
        val sms = wrongBill()
        val first = all().single().id
        data.ignored.ignore(first)
        val readings = listOf(
            bill(150_000, day(5, 1, 2027), biller = "Sample Mart"), bill(100_000, null, "7788"), train("4512345678", day(27)), parcel(Stage.SHIPPED, "T77"),
            Detail.Event("Voucher", null, day(28), emptyList(), null, dayOnly = true), Detail.Transaction(Money(100_000), false, "Myntra", null, null, null, null, "other", null),
        )
        readings.forEachIndexed { i, reading ->
            says(voucher, reading)
            intel.version = i + 2
            restart()
            data.syncer.sync()
            until("read again") { data.messages.message(sms.id).first()!!.insight!!.detail == reading }
            assertTrue(all().isEmpty(), "$reading")
            assertTrue(data.money.recent(9).first().isEmpty(), "$reading")
            assertEquals(1, ignored().size, "$reading")
        }
        data.ignored.bringBack(sms.id)
        assertEquals(1, data.money.recent(9).first().size)
        assertTrue(all().isEmpty() && ignored().isEmpty(), "only what it is read as now")
    }

    /** Not only the first message of a trip: the second one has another number for the next engine. */
    @Test fun afterANewEngineTakesTwoMessagesApart() = test {
        says("one", train("4512345678", day(27)))
        says("two", train("4512345678", day(27), "Confirmed"))
        arrive("VM-IRCTCI-S", "one", NOW - 2 * DAY)
        data.ignored.ignore(all().single().id)
        val two = arrive("VM-IRCTCI-S", "two", NOW - DAY)
        assertTrue(all().isEmpty())
        says("two", train(null, day(28), number = "11007"))
        intel.version = 2
        restart()
        data.syncer.sync()
        until("read again") { (data.messages.message(two.id).first()!!.insight!!.detail as Detail.Trip).number == "11007" }
        assertTrue(all().isEmpty())
    }

    @Test fun afterABackupOnAnotherPhone() = test {
        says("sent", parcel(Stage.SHIPPED, "T1"))
        says("there soon", parcel(Stage.OUT_FOR_DELIVERY, "T1"))
        val ids = listOf(wrongBill(), arrive("VM-DLVRY-S", "sent", NOW - 2 * DAY), arrive("VM-DLVRY-S", "there soon", NOW - DAY), arrive("VM-HDFCBK-S", "Rs.500 debited XX1234 to Zomato", NOW - DAY + MIN)).map { it.id }
        all().forEach { data.ignored.ignore(it.id) }
        data.ignored.ignore(ids.last())
        val marks = data.userData.marks(ids.map { data.ref(it)!! })
        val kept = data.userData.reminders()
        // The other phone has the same messages under other ids.
        close()
        dbName = "other-${UUID.randomUUID()}.db"
        val texts = listOf(Triple("VM-MYNTRA-S", voucher, NOW - DAY), Triple("VM-DLVRY-S", "sent", NOW - 2 * DAY), Triple("VM-DLVRY-S", "there soon", NOW - DAY), Triple("VM-HDFCBK-S", "Rs.500 debited XX1234 to Zomato", NOW - DAY + MIN))
        phone.db.delete("sms", null, null)
        repeat(5) { phone.sms("VM-DLVRY-S", "nothing $it", NOW - 9 * DAY) }
        val there = texts.map { (from, body, at) -> Ref(0, phone.sms(from, body, at)) }
        start()
        data.syncer.sync()
        assertEquals(2, all().size)
        val places = ids.map { data.ref(it)!! }.zip(there).toMap()
        data.userData.keepReminders(kept)
        data.userData.keepMarks(marks.mapKeys { places.getValue(it.key) })
        assertTrue(all().isEmpty())
        assertTrue(data.money.recent(9).first().isEmpty())
        assertEquals(3, ignored().size)
        // And the next message about that parcel there.
        says("late", parcel(Stage.OUT_FOR_DELIVERY, "T1"))
        arrive("VM-DLVRY-S", "late", NOW)
        assertTrue(all().isEmpty())
    }

    @Test fun editedIgnoredReminderSurvivesEitherRestoreOrder() = test {
        val sms = wrongBill()
        data.reminders.save(all().single().copy(title = "Plan", at = day(30), repeat = Repeat.MONTHLY,
            alerts = listOf(ReminderAlert(1, 600)), note = "Check this", snoozedUntil = NOW + DAY))
        val edited = all().single()
        data.ignored.ignore(edited.id)
        val marks = data.userData.marks(listOf(data.ref(sms.id)!!))
        // The reminder file carries the user's values. The engine supplies the facts again on the new phone.
        val kept = data.userData.reminders().map { it.copy(reminder = it.reminder.copy(detail = null, byApp = false)) }
        assertTrue(kept.single().reminder.ignored)
        for (marksFirst in listOf(true, false)) {
            close()
            dbName = "other-${UUID.randomUUID()}.db"
            start()
            if (marksFirst) data.userData.keepMarks(marks)
            data.userData.keepReminders(kept)
            assertTrue(all().isEmpty())
            if (!marksFirst) data.userData.keepMarks(marks)
            data.userData.keepReminders(kept)
            assertTrue(data.reminders.alertsBetween(NOW, NOW + 10 * DAY).isEmpty())
            data.ignored.bringBack(ignored().single())
            assertEquals(edited, all().single(), "marks first = $marksFirst")
            assertTrue(ignored().isEmpty())
        }
        close()
        dbName = "other-${UUID.randomUUID()}.db"
        start()
        data.userData.keepReminders(kept.map { it.copy(source = null) })
        assertTrue(all().isEmpty())
        data.ignored.bringBack(ignored().single())
        assertEquals(edited.title, all().single().title)
    }

    /** A copy of the user's work outside the database, for the day when the database is lost. */
    @Test fun afterTheDatabaseWasLost() = test {
        val sms = wrongBill()
        data.ignored.ignore(sms.id)
        assertTrue(data.ownCopy.write())
        close()
        context.deleteDatabase(dbName)
        start()
        data.syncer.sync()
        assertEquals(1, data.db.messages().total())
        assertTrue(all().isEmpty())
        assertEquals(1, ignored().size)
    }

    /** The same SMS is written into Android's store again: the same words and time, another row. */
    @Test fun whenTheSameMessageIsImportedAgain() = test {
        val sms = wrongBill()
        data.ignored.ignore(sms.id)
        phone.remove(data.ref(sms.id)!!.id)
        data.syncer.sync()
        assertEquals(0, data.db.messages().total())
        assertNull(ignored().single().message)
        phone.sms("VM-AIRTEL-S", "between", NOW - 9 * DAY)
        val again = data.messageId(Ref(0, phone.sms("VM-MYNTRA-S", voucher, NOW - DAY)))
        data.syncer.sync()
        assertTrue(all().isEmpty())
        assertTrue(data.ignored.isIgnored(again).first())
        assertEquals(again, ignored().single().message!!.id)
    }

    // ---- A later message

    /** Of the same sender, also for the same day: the real bill must be seen, in every order. */
    @Test fun aLaterMessageOfTheSenderIsNotIgnored() = test {
        val sms = wrongBill()
        data.ignored.ignore(sms.id)
        says("real, same day", bill(45_000, day(28)))
        says("next month", bill(100_000, day(28, 1, 2027)))
        val real = arrive("VM-MYNTRA-S", "real, same day", NOW - DAY + MIN)
        val next = arrive("VM-MYNTRA-S", "next month", NOW)
        assertEquals(setOf(real.id, next.id), all().map { it.sourceMessageId }.toSet())
        restart()
        data.rebuildIndex()
        assertEquals(setOf(real.id, next.id), all().map { it.sourceMessageId }.toSet())
        assertEquals(1, ignored().size)
        val pay = arrive("VM-HDFCBK-S", "Rs.500 debited XX1234 to Zomato", NOW)
        data.ignored.ignore(pay.id)
        assertEquals(arrive("VM-HDFCBK-S", "Rs.500 debited XX1234 to Zomato", NOW + MIN).id, data.money.recent(9).first().single().messageId)
    }

    @Test fun aReminderOfTheSameWrongBillDoesNotJumpBack() = test {
        val sms = wrongBill()
        data.ignored.ignore(sms.id)
        says("last chance", bill(100_000, day(28)))
        says("no sum", bill(null, day(28)))
        says("no day", bill(100_000, null))
        listOf("last chance", "no sum", "no day").forEach { arrive("VM-MYNTRA-S", it, clock.time + MIN) }
        assertTrue(all().isEmpty())
        data.rebuildIndex()
        assertTrue(all().isEmpty())
        assertEquals(1, ignored().size, "one thing is one line")
        data.ignored.bringBack(ignored().single())
        assertEquals(4, data.ignored.messages(all().single().id).first().size)
    }

    @Test fun undoAlsoBringsBackMessagesThatJoinedTheIgnoredBill() = test {
        val first = wrongBill()
        data.money.setSpendCategory(first.id, "bills")
        data.ignored.ignore(first.id)
        says("another notice", bill(100_000, day(28)))
        val later = arrive("VM-MYNTRA-S", "another notice", NOW)
        assertTrue(data.ignored.isIgnored(later.id).first())
        undo()
        assertTrue(ignored().isEmpty())
        assertEquals(Correction(spendCategory = "bills"), data.money.correction(first.id).first())
        assertNull(data.money.correction(later.id).first())
        assertEquals(later.id, all().single().sourceMessageId)
        data.rebuildIndex()
        assertEquals(listOf(later.id, first.id), data.ignored.messages(all().single().id).first().map { it.id })
    }

    @Test fun aParcelDoesNotJumpBack() = test {
        says("shipped", parcel(Stage.SHIPPED))
        says("out", parcel(Stage.OUT_FOR_DELIVERY))
        says("other", parcel(Stage.SHIPPED, "T9"))
        says("done", parcel(Stage.DELIVERED))
        arrive("VM-DLVRY-S", "shipped", NOW - 3 * DAY)
        data.ignored.ignore(all().single().id)
        arrive("VM-DLVRY-S", "out", NOW - 2 * DAY)
        assertTrue(all().isEmpty())
        // This one has its own number: another parcel.
        arrive("VM-DLVRY-S", "other", NOW - DAY)
        assertEquals("T9", (all().single().detail as Detail.Parcel).trackingId)
        // Without a number it is the parcel that the user still waits for.
        arrive("VM-DLVRY-S", "done", NOW)
        assertTrue(all().single().done)
        data.rebuildIndex()
        assertTrue(all().single().done)
        assertEquals(1, ignored().size)
    }

    @Test fun aTripDoesNotJumpBack() = test {
        says("booked", train("4512345678", day(27)))
        says("chart", train("4512345678", day(27), "Confirmed"))
        says("another", train("4599999999", day(29)))
        arrive("VM-IRCTCI-S", "booked", NOW - 2 * DAY)
        data.ignored.ignore(all().single().id)
        arrive("VM-IRCTCI-S", "chart", NOW - DAY)
        assertTrue(all().isEmpty())
        arrive("VM-IRCTCI-S", "another", NOW)
        assertEquals("4599999999", (all().single().detail as Detail.Trip).reference)
    }

    // ---- The messages behind a reminder

    @Test fun theMessagesOfAReminderNewestFirst() = test {
        val first = arrive("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-28", NOW - 2 * DAY)
        val last = arrive("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-28, last days", NOW - DAY)
        val bill = all().single()
        assertEquals(listOf(last.id, first.id), data.ignored.messages(bill.id).first().map { it.id })
        // The newest one is deleted: the other one still tells what it was.
        data.messages.apply(setOf(last.id), MessageAction.DELETE)
        assertEquals(listOf(first.id), data.ignored.messages(bill.id).first().map { it.id })
        phone.remove(data.ref(first.id)!!.id)
        data.syncer.sync()
        assertTrue(data.ignored.messages(bill.id).first().isEmpty())
        // The page works without them, and so does Ignore.
        assertTrue(all().single().byApp)
        data.ignored.ignore(bill.id)
        assertTrue(all().isEmpty())
        data.ignored.bringBack(ignored().single())
        assertEquals(1, all().size)
    }

    @Test fun aReminderOfTheUserIsNotTheAppsAndStays() = test {
        val sms = wrongBill()
        val own = data.reminders.save(Reminder(ReminderId(""), ReminderKind.OWN, "Buy shoes", NOW + DAY, sourceMessageId = sms.id))
        assertEquals(mapOf(own to false), all().filter { it.id == own }.associate { it.id to it.byApp })
        data.ignored.ignore(sms.id)
        assertEquals(own, all().single().id)
        assertEquals(sms.id, data.ignored.messages(own).first().single().id)
        data.reminders.delete(own)
        assertEquals(1, ignored().size)
    }

    // ---- Locks

    @Test fun aLockHidesTheWords() = test {
        val sms = wrongBill()
        val other = arrive("VM-HDFCBK-S", "Rs.500 debited XX1234 to Zomato", NOW)
        val id = all().single().id
        data.ignored.ignore(other.id)
        data.settings.update { it.copy(lock = LockSettings(chats = setOf(sms.conversationId)).with(LockScope.CHOSEN_CHATS, true)) }
        until("closed") { data.ignored.messages(id).first().single().body.isEmpty() }
        data.ignored.ignore(id)
        until("only the open chat") { ignored().map { it.message?.id } == listOf(other.id) }
        assertFalse(data.ignored.isIgnored(sms.id).first())
        data.settings.update { it.copy(lock = LockSettings().with(LockScope.MONEY, true)) }
        until("Money is closed") { ignored().isEmpty() }
    }
}
