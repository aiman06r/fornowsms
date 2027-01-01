package com.dhananjaytech.messages.data

import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderAlert
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.Repeat
import kotlinx.coroutines.flow.first
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReminderMoneyTest : DataTest() {
    private suspend fun upcoming() = data.reminders.reminders(ReminderFilter.UPCOMING).first()
    private suspend fun done() = data.reminders.reminders(ReminderFilter.DONE).first()
    private suspend fun undo() { data.undo.undo(assertNotNull(data.undo.pending.value).id) }
    private suspend fun arrive(sender: String, body: String, at: Long = clock.time): Message { clock.time = maxOf(clock.time, at); return data.arrival(Ref(0, phone.sms(sender, body, at)))!!.message }

    @Test fun threeMessagesAboutOneBillAreOneReminder() = test {
        phone.sms("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-28", NOW - 5 * DAY)
        phone.sms("AD-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-28", NOW - 3 * DAY)
        val last = phone.sms("AD-AIRTEL-S", "Your bill of Rs.849 is due on 2026-12-28", NOW - DAY)
        data.syncer.sync()
        val bill = upcoming().single()
        assertEquals(ReminderKind.BILL, bill.kind)
        assertEquals("Airtel", bill.title)
        assertEquals(Money(84_900), bill.amount)
        assertEquals(data.messageId(Ref(0, last)), bill.sourceMessageId)
        assertEquals(bill.id, data.reminders.forMessage(bill.sourceMessageId!!).first()!!.id)
    }

    @Test fun aPaymentClosesTheBillInBothOrders() = test {
        arrive("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-28", NOW - 2 * DAY)
        val payment = arrive("VM-HDFCBK-S", "Rs.799 debited XX1234 to Airtel", NOW - DAY)
        assertTrue(upcoming().isEmpty())
        assertEquals(payment.id, done().single().paidByMessageId)
        // The same store read newest first by a new index: the payment comes before the bill.
        data.rebuildIndex()
        assertEquals(payment.id, done().single().paidByMessageId)
    }

    /** Two numbers of a bank transfer are two payments. The company's thanks for each of them are none of their own. */
    @Test fun twoBanksCanPayTwoEqualBills() = test {
        intel.facts = { text ->
            fun bill(number: String, paid: Boolean = false) = MessageKind.BILL to Detail.Bill("Airtel", Money(799_00), null, if (paid) null else NOW + 3 * DAY, number, "Bills", paid)
            fun paid(bank: String) = MessageKind.TRANSACTION to Detail.Transaction(Money(799_00), false, "Airtel", null, "UPI", null, null, "bills", "70001$bank", teller = Detail.Transaction.Teller.BANK)
            when (text) { "bill 1111" -> bill("1111"); "bill 2222" -> bill("2222"); "thanks 1111" -> bill("1111", true); "thanks 2222" -> bill("2222", true); "paid for 1111" -> paid("1"); "paid for 2222" -> paid("2"); else -> null }
        }
        arrive("VM-AIRTEL-S", "bill 1111", NOW - 2 * DAY); arrive("VM-AIRTEL-S", "bill 2222", NOW - 2 * DAY + MIN)
        arrive("VM-HDFCBK-S", "paid for 1111", NOW - DAY)
        arrive("VM-AIRTEL-S", "thanks 1111", NOW - DAY + MIN)
        assertEquals(listOf("2222"), upcoming().map { (it.detail as Detail.Bill).accountEnding })
        arrive("VM-ICICIB-S", "paid for 2222", NOW)
        assertEquals(emptyList(), upcoming())
        arrive("VM-AIRTEL-S", "thanks 2222", NOW + MIN)
        data.rebuildIndex()
        assertEquals(emptyList(), upcoming())
        assertEquals(2, done().size)
    }

    /** The same when the company says thanks before the bank writes. */
    @Test fun theThanksBeforeTheTransferIsOnePayment() = test {
        intel.facts = { text ->
            fun bill(number: String, paid: Boolean = false) = MessageKind.BILL to Detail.Bill("Airtel", Money(799_00), null, if (paid) null else NOW + 3 * DAY, number, "Bills", paid)
            fun paid(bank: String) = MessageKind.TRANSACTION to Detail.Transaction(Money(799_00), false, "Airtel", null, "UPI", null, null, "bills", "70001$bank", teller = Detail.Transaction.Teller.BANK)
            when (text) { "bill 1111" -> bill("1111"); "bill 2222" -> bill("2222"); "thanks 1111" -> bill("1111", true); "paid for 1111" -> paid("1"); "paid for 2222" -> paid("2"); else -> null }
        }
        arrive("VM-AIRTEL-S", "bill 1111", NOW - 2 * DAY); arrive("VM-AIRTEL-S", "bill 2222", NOW - 2 * DAY + MIN)
        arrive("VM-AIRTEL-S", "thanks 1111", NOW - DAY)
        arrive("VM-HDFCBK-S", "paid for 1111", NOW - DAY + MIN)
        assertEquals(listOf("2222"), upcoming().map { (it.detail as Detail.Bill).accountEnding })
        arrive("VM-ICICIB-S", "paid for 2222", NOW)
        assertEquals(emptyList(), upcoming())
        data.rebuildIndex()
        assertEquals(emptyList(), upcoming())
    }

    @Test fun anotherAmountOrAStrangersRoundSumPaysNothing() = test {
        arrive("VM-AIRTEL-S", "Your bill of Rs.500 is due on 2026-12-28", NOW - 2 * DAY)
        arrive("VM-HDFCBK-S", "Rs.500 debited XX1234 to Ravi", NOW - DAY)
        arrive("VM-HDFCBK-S", "Rs.499 debited XX1234 to Airtel", NOW - DAY + MIN)
        assertEquals(1, upcoming().size)
        arrive("VM-AIRTEL-S", "Rs.500 received for your bill", NOW)
        assertEquals(0, upcoming().size)
    }

    @Test fun handMadeChangesSurviveNewMessagesAndARebuild() = test {
        arrive("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-28", NOW - 2 * DAY)
        val bill = upcoming().single()
        data.reminders.save(bill.copy(title = "Phone", amount = Money(100_00), alerts = listOf(ReminderAlert(1, 600))))
        arrive("VM-AIRTEL-S", "Your bill of Rs.899 is due on 2026-12-28", NOW)
        data.rebuildIndex()
        val now = upcoming().single()
        assertEquals(listOf("Phone", Money(100_00), listOf(ReminderAlert(1, 600))), listOf(now.title, now.amount, now.alerts))
        assertTrue(now.edited)
        data.reminders.delete(now.id)
        assertTrue(upcoming().isEmpty())
        data.rebuildIndex()
        assertTrue(upcoming().isEmpty(), "a removed reminder must not come back")
        undo()
        assertEquals("Phone", upcoming().single().title)
    }

    @Test fun ownReminderRepeatsSnoozesAndCanBeUndone() = test {
        val at = NOW + 2 * DAY
        val id = data.reminders.save(Reminder(ReminderId(""), ReminderKind.OWN, "Rent", at, allDay = false, repeat = Repeat.MONTHLY, alerts = listOf(ReminderAlert(1, 540), ReminderAlert(0, 540))))
        val first = NOW - NOW.mod(MIN) + DAY - 41 * MIN
        assertEquals(first, data.reminders.nextAlertAfter(NOW))
        assertEquals(2, data.reminders.alertsBetween(NOW, NOW + 3 * DAY).size)
        data.reminders.snooze(id, NOW + 60 * MIN)
        assertEquals(NOW + 60 * MIN, data.reminders.nextAlertAfter(NOW))
        data.reminders.setDone(id, true)
        assertEquals(1, done().size)
        val next = upcoming().single()
        assertEquals(at + 31 * DAY, next.at)
        assertNull(next.snoozedUntil)
        undo()
        assertEquals(id, upcoming().single().id)
        assertEquals(NOW + 60 * MIN, upcoming().single().snoozedUntil)
        assertTrue(done().isEmpty())
    }

    /** The engine did not understand the payment, and the user did. */
    @Test fun aPaymentThatTheUserFilledInPaysItsBill() = test {
        arrive("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-28", NOW - 2 * DAY)
        val strange = arrive("VM-HDFCBK-S", "Your account was debited, details in the app", NOW - DAY)
        data.money.correct(strange.id, Correction(amount = Money(799_00), incoming = false, counterparty = "Airtel"), remember = false)
        assertEquals(strange.id, done().single().paidByMessageId)
        data.money.correct(strange.id, Correction(notMoney = true), remember = false)
        assertEquals(1, upcoming().size)
    }

    @Test fun aPaymentInTheBinPaysNothingNew() = test {
        val payment = arrive("VM-HDFCBK-S", "Rs.799 debited XX1234 to Airtel", NOW - DAY)
        val other = arrive("VM-HDFCBK-S", "Rs.640 debited XX1234", NOW - DAY + 1)
        data.messages.apply(setOf(payment.id, other.id), MessageAction.DELETE)
        arrive("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-28", NOW - 2 * DAY)
        arrive("VM-GASCO-S", "Your bill of Rs.640 is due on 2026-12-28", NOW - 2 * DAY)
        assertEquals(listOf(null, null), upcoming().map { it.maybePaidByMessageId })
        data.messages.apply(setOf(payment.id), MessageAction.RESTORE)
        arrive("VM-HDFCBK-S", "Rs.1 debited XX1234 to Ravi", NOW)
        assertEquals("Airtel", done().single().title)
    }

    /** To tidy up is not to say "I did not pay". */
    @Test fun whatWasPaidStaysPaidWhenThePaymentGoesToTheBin() = test {
        arrive("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-28", NOW - 3 * DAY)
        val payment = arrive("VM-HDFCBK-S", "Rs.799 debited XX1234 to Airtel", NOW - 2 * DAY)
        data.messages.apply(setOf(payment.id), MessageAction.DELETE)
        arrive("VM-HDFCBK-S", "Rs.1 debited XX1234 to Ravi", NOW)
        data.rebuildIndex()
        assertEquals(payment.id, done().single().paidByMessageId)
        assertTrue(upcoming().isEmpty())
    }

    /** The bill of the month before was paid. Without that knowledge the two would be one bill, and the new one would count as paid. */
    @Test fun messagesInTheBinStillTellWhichBillIsWhich() = test {
        val november = arrive("VM-AIRTEL-S", "Your bill of Rs.799", NOW - 25 * DAY)
        val payment = arrive("VM-HDFCBK-S", "Rs.799 debited XX1234 to Airtel", NOW - 20 * DAY)
        data.messages.apply(setOf(november.id, payment.id), MessageAction.DELETE)
        arrive("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-28", NOW - 10 * DAY)
        assertEquals(1, upcoming().size)
        assertEquals(payment.id, done().single().paidByMessageId)
    }

    @Test fun markedNotPaidByHandStaysOpen() = test {
        arrive("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-28", NOW - 2 * DAY)
        arrive("VM-HDFCBK-S", "Rs.799 debited XX1234 to Airtel", NOW - DAY)
        data.reminders.setDone(done().single().id, false)
        assertEquals(1, upcoming().size)
        data.rebuildIndex()
        assertEquals(1, upcoming().size)
    }

    @Test fun autoPaidCanBeSwitchedOff() = test {
        data.settings.update { it.copy(money = it.money.copy(autoMarkPaid = false)) }
        arrive("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-28", NOW - 2 * DAY)
        arrive("VM-HDFCBK-S", "Rs.799 debited XX1234 to Airtel", NOW - DAY)
        assertEquals(1, upcoming().size)
    }

    @Test fun tripsAndParcelsEndByThemselves() = test {
        arrive("VM-IRCTCI-S", "PNR 4512345678 confirmed on 2026-12-26", NOW - DAY)
        arrive("VM-DLVRY-S", "Your parcel A1234 comes on 2026-12-27", NOW - DAY)
        assertEquals(listOf("Pune → Mumbai", "Delivery"), upcoming().map { it.title })
        arrive("VM-DLVRY-S", "Your parcel is delivered", NOW)
        assertEquals(ReminderKind.TRAIN, upcoming().single().kind)
        clock.time = NOW + 2 * DAY
        restart()
        assertTrue(upcoming().isEmpty())
        assertEquals(2, done().size)
    }

    @Test fun oldBillsMakeNoReminder() = test {
        phone.sms("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2025-12-28", NOW - 370 * DAY)
        data.syncer.sync()
        assertTrue(data.reminders.reminders(ReminderFilter.ALL).first().isEmpty())
    }

    @Test fun accountsKeepTheNewestBalance() = test {
        phone.sms("VM-HDFCBK-S", "Rs.500 debited XX1234 to Ravi. Balance Rs.9,000", NOW - DAY)
        phone.sms("AD-HDFCBK-S", "Rs.2,000 credited XX1234. Balance Rs.9,500", NOW - 2 * DAY)
        phone.sms("+919876500001", "Rs.500 debited XX9999 to Ravi", NOW)
        data.syncer.sync()
        val account = data.money.accounts.first().single()
        assertEquals(Money(9_000_00), account.balance)
        assertEquals(NOW - DAY, account.asOf)
        assertEquals("1234", account.ending)
        assertEquals(2, data.money.entries(account.id).all().size)
        val sum = data.money.summary(NOW - 7 * DAY, NOW + DAY).first()
        assertEquals(Money(2_000_00), sum.income)
        data.money.rename(account.id, "Salary bank")
        data.money.setHidden(account.id, true)
        data.rebuildIndex()
        val again = data.money.accounts.first().single()
        assertEquals("Salary bank", again.name)
        assertTrue(again.hidden)
        assertEquals(Money(9_000_00), again.balance)
    }

    /** A refund or a part leaves the statement of a card open, in every order of the messages. */
    @Test fun onlyTheWholeSumPaysTheStatementOfACard() = test(seconds = 120) {
        val card = "HDFC Bank Credit Card XX4321"
        val statement = "Your $card statement is generated. Total due Rs 10,000.00, minimum due Rs 500.00. Pay by 05-01-2027." to NOW - 9 * DAY
        val refund = "Refund of Rs 10,000.00 from Amazon has been credited to your $card." to NOW - 8 * DAY
        val part = "Payment of Rs 4,000.00 received towards your $card. Thank you." to NOW - 6 * DAY
        val reminder = "Reminder: Total due of Rs 10,000.00 on your $card is payable by 05-01-2027." to NOW - 4 * DAY
        val rest = "Payment of Rs 6,000.00 received towards your $card. Thank you." to NOW - 2 * DAY
        close(); start(com.dhananjaytech.messages.intel.RuleIntel())
        suspend fun paidAt(texts: List<Pair<String, Long>>, live: Boolean): Long? {
            close(); context.deleteDatabase(dbName); phone.db.delete("sms", null, null); start(com.dhananjaytech.messages.intel.RuleIntel())
            clock.time = NOW
            for ((body, at) in texts) phone.sms("VM-HDFCBK-S", body, at).let { if (live) data.arrival(Ref(0, it)) }
            if (!live) data.syncer.sync()
            val found = data.money.accounts.first().single { it.due != null }
            assertEquals(Money(10_000_00), found.due)
            return found.paidAt
        }
        fun List<Pair<String, Long>>.turned(turn: Int) = drop(turn % size) + take(turn % size)
        for (live in listOf(true, false)) for (turn in 0..3) {
            fun List<Pair<String, Long>>.turned() = turned(turn)
            assertNull(paidAt(listOf(statement, refund).turned(), live), "refund $turn $live")
            assertNull(paidAt(listOf(statement, refund, part).turned(), live), "part $turn $live")
            assertEquals(rest.second, paidAt(listOf(statement, refund, part, rest).turned(), live), "whole $turn $live")
            assertEquals(rest.second, paidAt(listOf(statement, part, reminder, rest).turned(), live), "a reminder between the parts $turn $live")
            assertTrue((paidAt(listOf(statement, part, reminder).turned(), live) ?: 0) < reminder.second, "a reminder after a part $turn $live")
        }
        // The bank writes the number of the card shorter in one of two equal parts.
        val half = "Payment of Rs 5,000.00 received towards your HDFC Bank Credit Card XX321. Thank you." to NOW - 6 * DAY
        val other = "Payment of Rs 5,000.00 received towards your $card. Thank you." to NOW - 3 * DAY
        for (turn in 0..2) assertEquals(other.second, paidAt(listOf(statement, half, other).turned(turn), true), "two equal parts $turn")
        // The next statement names no last day, and the payment of the old one is no part of it.
        val old = "Your $card statement is generated. Total due Rs 10,000.00, minimum due Rs 500.00. Pay by 10-12-2026." to NOW - 35 * DAY
        val all = "Payment of Rs 10,000.00 received towards your $card. Thank you." to NOW - 30 * DAY
        val new = "Your $card statement is generated. Total due Rs 10,000.00, minimum due Rs 500.00." to NOW - 5 * DAY
        val little = "Payment of Rs 500.00 received towards your $card. Thank you." to NOW - 2 * DAY
        for (turn in 0..3) assertTrue((paidAt(listOf(old, all, new, little).turned(turn), true) ?: 0) < new.second, "the payment of the statement before $turn")
        // The same when a reminder of the old statement came shortly before that payment.
        val again = "Reminder: Total due of Rs 10,000.00 on your $card is payable by 10-12-2026." to NOW - 20 * DAY
        val undated = "Reminder: Total due of Rs 10,000.00 on your $card." to NOW - 20 * DAY
        val late = "Payment of Rs 10,000.00 received towards your $card. Thank you." to NOW - 19 * DAY
        val here = "Your $card statement is here. Total due Rs 10,000.00, minimum due Rs 500.00." to NOW - 5 * DAY
        for (reminded in listOf(again, undated)) for (begins in listOf(new, here)) for (turn in 0..4) assertTrue((paidAt(listOf(old, reminded, late, begins, little).turned(turn), true) ?: 0) < new.second, "a late payment of the statement before $turn")
        // The bill before it was paid early, and its last day has not passed when the next one comes.
        val early = "Payment of Rs 10,000.00 received towards your $card. Thank you." to NOW - 7 * DAY
        for (turn in 0..3) assertTrue((paidAt(listOf(statement, early, new, little).turned(turn), true) ?: 0) < new.second, "paid before its last day $turn")
        // The last day to pay is over at midnight, not a day after the hour that is stored for it. NOW is 25 December, 9:41.
        val first = "Your $card statement is generated. Total due Rs 10,000.00, minimum due Rs 500.00. Pay by 22-12-2026." to NOW - 12 * DAY
        val asked = "Reminder: Total due of Rs 10,000.00 on your $card is payable by 22-12-2026."
        val nextDay = asked to NOW - 2 * DAY - 100 * MIN
        val lastDay = asked to NOW - 3 * DAY + 600 * MIN
        val end = "Payment of Rs 6,000.00 received towards your $card. Thank you." to NOW - DAY
        for (turn in 0..3) {
            assertTrue((paidAt(listOf(first, part, nextDay, end).turned(turn), true) ?: 0) < nextDay.second, "a reminder on the day after the last day $turn")
            assertEquals(end.second, paidAt(listOf(first, part, lastDay, end).turned(turn), true), "a reminder on the evening of the last day $turn")
        }
        assertEquals(rest.second, paidAt(listOf(statement, part, rest), true))
        val payment = data.money.recent(10).first().first { it.amount == Money(6_000_00) }
        data.money.correct(payment.messageId, Correction(amount = Money(1_000_00)), remember = false)
        assertNull(data.money.accounts.first().single().paidAt, "the user made the payment smaller")
    }

    /** The bank of the card says that the money is there. That closes the reminder too, but a refund or a part of the sum does not. */
    @Test fun theCardsOwnReceiptClosesItsReminder() = test {
        close(); start(com.dhananjaytech.messages.intel.RuleIntel())
        val card = "HDFC Bank Credit Card XX4321"
        arrive("VM-HDFCBK-S", "Your $card statement is generated. Total due Rs 10,000.00, minimum due Rs 500.00. Pay by 05-01-2027.", NOW - 9 * DAY)
        arrive("VM-HDFCBK-S", "Refund of Rs 10,000.00 from Amazon has been credited to your $card.", NOW - 8 * DAY)
        arrive("VM-HDFCBK-S", "Payment of Rs 10,000.00 received towards your HDFC Bank Credit Card XX9876. Thank you.", NOW - 7 * DAY)
        arrive("VM-HDFCBK-S", "Payment of Rs 4,000.00 received towards your $card. Thank you.", NOW - 6 * DAY)
        assertEquals(Money(10_000_00), upcoming().single().amount)
        val rest = arrive("VM-HDFCBK-S", "Thank you. Your payment of Rs. 6,000.00 for Credit Card XX4321 has been credited.", NOW - 2 * DAY)
        assertEquals(rest.id, done().single().paidByMessageId)
        data.rebuildIndex()
        assertEquals(rest.id, done().single().paidByMessageId)
        data.reminders.setDone(done().single().id, false)
        arrive("VM-HDFCBK-S", "Payment of Rs 6,000.00 received towards your $card. Thank you.", NOW - DAY)
        assertEquals(1, upcoming().size, "the user said not paid")
    }

    /** The bank writes twice about one half of the sum. Then the other half is still open. */
    @Test fun aHalfThatIsToldTwiceIsNotTheWhole() = test {
        close(); start(com.dhananjaytech.messages.intel.RuleIntel())
        val card = "HDFC Bank Credit Card XX4321"
        arrive("VM-HDFCBK-S", "Your $card statement is generated. Total due Rs 10,000.00, minimum due Rs 500.00. Pay by 05-01-2027.", NOW - 9 * DAY)
        arrive("VM-HDFCBK-S", "Payment of Rs 5,000.00 received towards your $card. Thank you.", NOW - 6 * DAY)
        arrive("VM-HDFCBK-S", "Thank you. Your payment of Rs. 5,000.00 for Credit Card XX4321 has been credited.", NOW - 6 * DAY + MIN)
        assertEquals(1, upcoming().size, "one half")
        data.rebuildIndex()
        assertEquals(1, upcoming().size, "one half, read again")
        // The bank writes the number of the card shorter this time.
        val rest = arrive("VM-HDFCBK-S", "Payment of Rs 5,000.00 received towards your HDFC Bank Credit Card XX321. Thank you.", NOW - 3 * DAY)
        assertEquals(rest.id, done().single().paidByMessageId)
        data.rebuildIndex()
        assertEquals(rest.id, done().single().paidByMessageId)
    }

    /** Two equal bills, and the account that pays ends like the number of the wrong one. */
    @Test fun theAccountThatPaysIsNotTheOneOfTheBill() = test {
        intel.facts = { text ->
            fun bill(number: String, paid: Boolean = false) = MessageKind.BILL to Detail.Bill("Airtel", Money(799_00), null, if (paid) null else NOW + 3 * DAY, number, "Bills", paid)
            when (text) {
                "bill 1111" -> bill("1111"); "bill 2222" -> bill("2222"); "thanks 2222" -> bill("2222", true)
                "Rs 799 debited from A/c XX1111 to Airtel. UPI Ref 70001111." -> MessageKind.TRANSACTION to Detail.Transaction(Money(799_00), false, "Airtel", "1111", "UPI", null, null, "bills", "70001111", teller = Detail.Transaction.Teller.BANK)
                else -> null
            }
        }
        arrive("VM-AIRTEL-S", "bill 1111", NOW - 2 * DAY); arrive("VM-AIRTEL-S", "bill 2222", NOW - 2 * DAY + MIN)
        arrive("VM-HDFCBK-S", "Rs 799 debited from A/c XX1111 to Airtel. UPI Ref 70001111.", NOW - DAY)
        assertEquals(2, upcoming().size, "nobody knows which one")
        arrive("VM-AIRTEL-S", "thanks 2222", NOW - DAY + MIN)
        repeat(2) {
            assertEquals(listOf("1111"), upcoming().map { (it.detail as Detail.Bill).accountEnding })
            assertEquals(listOf("2222"), done().map { (it.detail as Detail.Bill).accountEnding })
            data.rebuildIndex()
        }
    }

    /** The sum and the day have digits too. */
    @Test fun theSumIsNotTheNumberOfTheBill() = test {
        intel.facts = { text ->
            fun bill(number: String) = MessageKind.BILL to Detail.Bill("Airtel", Money(1499_00), null, NOW + 3 * DAY, number, "Bills", false)
            when {
                text == "bill 1499" -> bill("1499"); text == "bill 2026" -> bill("2026"); text == "bill 2222" -> bill("2222")
                "debited" in text -> MessageKind.TRANSACTION to Detail.Transaction(Money(1499_00), false, "Airtel", "5678", "UPI", null, null, "bills", if ("Airtel 2222" in text) "700000000012" else "700000000011", teller = Detail.Transaction.Teller.BANK)
                else -> null
            }
        }
        arrive("VM-AIRTEL-S", "bill 1499", NOW - 2 * DAY); arrive("VM-AIRTEL-S", "bill 2026", NOW - 2 * DAY + MIN); arrive("VM-AIRTEL-S", "bill 2222", NOW - 2 * DAY + 2 * MIN)
        arrive("VM-HDFCBK-S", "Rs 1499 debited from A/c XX5678 to Airtel on 27-12-2026. UPI Ref 700000000011. Not you? Call 1800 000 2222", NOW - DAY)
        assertEquals(3, upcoming().size)
        for ((i, day) in listOf("2026-12-27", "27Dec2026", "27 Dec 2026", "2026/12/27").withIndex())
            arrive("VM-HDFCBK-S", "Rs 1499 debited from A/c XX5678 to Airtel on $day. UPI Ref 700000000011", NOW - DAY + i)
        assertEquals(3, upcoming().size)
        arrive("VM-ICICIB-S", "Rs 1499 debited from A/c XX5678 to Airtel 2222 on 27-12-2026", NOW - DAY + MIN)
        assertEquals(setOf<String?>("1499", "2026"), upcoming().map { (it.detail as Detail.Bill).accountEnding }.toSet())
    }

    /** Two banks, two cards, the same digits. */
    @Test fun aCorrectedPaymentPaysOneOfTwoCardsWithTheSameDigits() = test {
        close(); start(com.dhananjaytech.messages.intel.RuleIntel())
        for ((sender, bank, day) in listOf(Triple("VM-HDFCBK-S", "HDFC", 5), Triple("VM-ICICIB-S", "ICICI", 7)))
            arrive(sender, "Your $bank Bank Credit Card XX4321 statement is generated. Total due Rs 10,000.00, minimum due Rs 500.00. Pay by 0$day-01-2027.", NOW - 9 * DAY)
        assertEquals(2, upcoming().size)
        val paid = arrive("VM-HDFCBK-S", "Payment of Rs 10,000.00 received towards your HDFC Bank Credit Card XX4321. Thank you.", NOW - 6 * DAY)
        assertEquals(listOf(true), upcoming().map { "ICICI" in it.title })
        data.money.correct(paid.id, Correction(accountId = data.money.accounts.first().single { "icici" in it.id.value }.id), remember = false)
        repeat(2) {
            assertEquals(listOf(true), upcoming().map { "HDFC" in it.title })
            data.rebuildIndex()
        }
    }

    /** The user says that the money was for another card: the first one is open again. */
    @Test fun aPaymentGoesToTheCardThatTheUserNames() = test {
        close(); start(com.dhananjaytech.messages.intel.RuleIntel())
        for ((i, card) in listOf("4321", "9876").withIndex())
            arrive("VM-HDFCBK-S", "Your HDFC Bank Credit Card XX$card statement is generated. Total due Rs 10,000.00, minimum due Rs 500.00. Pay by 05-01-2027.", NOW - 9 * DAY + i * MIN)
        val paid = arrive("VM-HDFCBK-S", "Payment of Rs 10,000.00 received towards your HDFC Bank Credit Card XX4321. Thank you.", NOW - 6 * DAY)
        suspend fun open() = upcoming().map { (it.detail as Detail.Bill).accountEnding }
        assertEquals(listOf<String?>("9876"), open())
        data.money.correct(paid.id, Correction(accountId = data.money.accounts.first().single { it.ending == "9876" }.id), remember = false)
        repeat(2) {
            assertEquals(listOf<String?>("4321"), open())
            assertNull(data.money.accounts.first().single { it.ending == "4321" }.paidAt)
            data.rebuildIndex()
        }
    }

    /** The bank writes the number of a card in two lengths, and the statement of last month is paid. */
    @Test fun twoStatementsOfOneCardCanHaveTwoLengthsOfItsNumber() = test {
        close(); start(com.dhananjaytech.messages.intel.RuleIntel())
        arrive("VM-HDFCBK-S", "Your HDFC Bank Credit Card XX4321 statement is generated. Total due Rs 8,000.00, minimum due Rs 400.00. Pay by 05-12-2026.", NOW - 38 * DAY)
        arrive("VM-HDFCBK-S", "Payment of Rs 8,000.00 received towards your HDFC Bank Credit Card XX4321. Thank you.", NOW - 30 * DAY)
        assertEquals(1, done().size)
        arrive("VM-HDFCBK-S", "Your HDFC Bank Credit Card XX321 statement is generated. Total due Rs 10,000.00, minimum due Rs 500.00. Pay by 05-01-2027.", NOW - 8 * DAY)
        assertEquals(1, upcoming().size)
        arrive("VM-HDFCBK-S", "Payment of Rs 10,000.00 received towards your HDFC Bank Credit Card XX4321. Thank you.", NOW - 3 * DAY)
        repeat(2) {
            assertEquals(emptyList(), upcoming())
            assertEquals(2, done().size)
            data.rebuildIndex()
        }
    }

    /** Each half is told by the card bank without a number and by the bank that paid with one, in any order. */
    @Test fun fourMessagesAboutTwoHalvesAreTheWhole() = test {
        fun got() = "VM-HDFCBK-S" to "Payment of Rs 5,000.00 received towards your HDFC Bank Credit Card XX4321. Thank you."
        fun sent(number: Int) = "VM-ICICIB-S" to "ICICI Bank Acct XX5678 debited for Rs 5,000.00; HDFC Bank credited. UPI:70000000001$number."
        for (order in listOf(listOf(got(), sent(1), got(), sent(2)), listOf(got(), got(), sent(1), sent(2)), listOf(sent(1), got(), sent(2), got()), listOf(sent(1), sent(2), got(), got()))) {
            close(); context.deleteDatabase(dbName); phone.db.execSQL("DELETE FROM sms"); start(com.dhananjaytech.messages.intel.RuleIntel())
            arrive("VM-HDFCBK-S", "Your HDFC Bank Credit Card XX4321 statement is generated. Total due Rs 10,000.00, minimum due Rs 500.00. Pay by 05-01-2027.", NOW - 9 * DAY)
            order.forEachIndexed { i, (sender, text) -> arrive(sender, text, NOW - 6 * DAY + i * 180 * MIN); if (i == 0) assertEquals(1, upcoming().size) }
            repeat(2) {
                assertEquals(emptyList(), upcoming(), order.joinToString { it.first })
                data.rebuildIndex()
            }
        }
    }

    /** The thanks for the first half has no number of the payment, and its transfer has one. So the next transfer is the second half. */
    @Test fun twoHalvesWithinADayAreTheWhole() = test {
        close(); start(com.dhananjaytech.messages.intel.RuleIntel())
        arrive("VM-HDFCBK-S", "Your HDFC Bank Credit Card XX4321 statement is generated. Total due Rs 10,000.00, minimum due Rs 500.00. Pay by 05-01-2027.", NOW - 9 * DAY)
        arrive("VM-HDFCBK-S", "Payment of Rs 5,000.00 received towards your HDFC Bank Credit Card XX4321. Thank you.", NOW - 6 * DAY)
        arrive("VM-ICICIB-S", "ICICI Bank Acct XX5678 debited for Rs 5,000.00; HDFC Bank credited. UPI:700000000011.", NOW - 6 * DAY + MIN)
        assertEquals(1, upcoming().size, "one half")
        arrive("VM-ICICIB-S", "ICICI Bank Acct XX5678 debited for Rs 5,000.00; HDFC Bank credited. UPI:700000000012.", NOW - 6 * DAY + 720 * MIN)
        repeat(2) {
            assertEquals(emptyList(), upcoming())
            data.rebuildIndex()
        }
    }

    @Test fun correctionsAreRememberedAndCanBeForgotten() = test {
        arrive("VM-HDFCBK-S", "Rs.100 debited XX1234 to Ravi", NOW - 3 * DAY)
        val second = arrive("VM-HDFCBK-S", "Rs.200 debited XX1234 to Ravi", NOW - 2 * DAY)
        arrive("VM-HDFCBK-S", "Rs.300 debited XX1234 to Asha", NOW - DAY)
        data.money.correct(second.id, Correction(spendCategory = "rent", amount = Money(250_00)), remember = true)
        suspend fun spends() = data.money.recent(10).first().map { it.amount.minor / 100 to it.spendCategory }
        val expected = listOf(300L to "other", 250L to "rent", 100L to "rent")
        assertEquals(expected, spends())
        data.rebuildIndex()
        assertEquals(expected, spends())
        val third = arrive("VM-HDFCBK-S", "Rs.400 debited XX1234 to Ravi", NOW)
        assertEquals("rent", data.money.entry(third.id).first()!!.spendCategory)
        data.money.forget(data.money.corrections.first().single().id)
        assertEquals("other", data.money.entry(third.id).first()!!.spendCategory)
        assertEquals("rent", data.money.entry(second.id).first()!!.spendCategory)
    }

    @Test fun notMoneyAndNotRecognised() = test {
        val strange = arrive("VM-HDFCBK-S", "Your account was debited, details in the app", NOW - DAY)
        assertEquals(strange.id, data.money.notRecognised.first().single().message.id)
        data.money.correct(strange.id, Correction(amount = Money(75_00), incoming = false), remember = false)
        assertTrue(data.money.notRecognised.first().isEmpty())
        assertEquals(Money(75_00), data.money.entry(strange.id).first()!!.amount)
        data.money.correct(strange.id, Correction(notMoney = true), remember = false)
        assertNull(data.money.entry(strange.id).first())
        undo()
        assertEquals(Money(75_00), data.money.entry(strange.id).first()!!.amount)
        assertFalse(data.money.corrections.first().isNotEmpty())
    }

    @Test fun aPaymentWithOnlyADayHasTheTimeItsTextCame() = test {
        val today = java.time.LocalDate.of(2026, 12, 25).atStartOfDay(java.time.ZoneId.of(clock.zone)).toInstant().toEpochMilli()
        suspend fun paidAt(written: Long?, body: String): Long {
            intel.names = { it.copy(at = written, dayOnly = written != null && "eight" !in body && "midnight" !in body) }
            return data.money.entry(arrive("VM-HDFCBK-S", "Rs.100 debited XX1234 $body", NOW).id).first()!!.at
        }
        assertEquals(NOW, paidAt(today, "on this day"))
        assertEquals(NOW, paidAt(null, "no day"))
        assertEquals(today - DAY, paidAt(today - DAY, "on the day before"))
        assertEquals(today + 8 * 60 * MIN, paidAt(today + 8 * 60 * MIN, "this day at eight"))
        assertEquals(today, paidAt(today, "this day at midnight"))
    }

    @Test fun aPaymentWithoutADirectionIsInNoSumAndPaysNoBill() = test {
        arrive("VM-AIRTEL-S", "Your bill of Rs.100 on 2026-12-28", NOW - DAY)
        intel.names = { it.copy(directionSure = false) }
        val payment = arrive("VM-HDFCBK-S", "Rs.100 debited XX1234 to Airtel", NOW)
        assertEquals(Detail.Transaction.Status.DONE, data.money.recent(5).first().single().status)
        assertFalse((data.messages.message(payment.id).first()!!.insight!!.detail as Detail.Transaction).directionSure)
        assertEquals(0, data.money.summary(0, Long.MAX_VALUE).first().entryCount)
        assertFalse(upcoming().single().done)
        data.money.correct(payment.id, Correction(incoming = false), remember = false)
        assertEquals(Money(100_00), data.money.summary(0, Long.MAX_VALUE).first().spent)
    }

    @Test fun onlyAWalletCompanyHasAWallet() = test {
        intel.names = { it.copy(instrument = "Wallet") }
        arrive("VM-PAYTMB-S", "Rs.50 debited to Ravi", NOW - MIN)
        arrive("VM-HDFCBK-S", "Rs.60 debited to Ravi", NOW)
        assertEquals("Paytm", data.money.accounts.first().single().name)
        // As an older version of the app left it.
        val old = com.dhananjaytech.messages.data.db.AccountRow("hdr:HDFCBK:wallet", "HDFC Bank", "WALLET", null)
        data.db.money().put(old)
        data.db.money().put(old.copy(id = "hdr:AIRTEL:wallet", brand = "Airtel", userName = "Mine"))
        assertEquals(3, data.money.accounts.first().size)
        intel.version++
        restart()
        data.syncer.sync()
        // The one with a name waits, unseen, until a message speaks of it again.
        assertEquals(listOf("Paytm"), data.money.accounts.first().map { it.name })
        assertEquals("Mine", data.db.money().account("hdr:AIRTEL:wallet")?.userName)
    }

    @Test fun aSenderWithoutABrandHasACleanName() = test {
        arrive("AK-SCHOOL-S", "Your bill of Rs.100 on 2026-12-28", NOW - MIN)
        assertEquals("School", upcoming().single().title)
        assertEquals("School", inbox().single().title)
        val sender = inbox().single().last!!.insight!!.sender
        assertEquals("School" to null, sender.name to sender.brand)
    }

    @Test fun onlyADayAndMidnightAreNotTheSame() = test {
        arrive("VM-IRCTCI-S", "PNR 11 on 2026-12-28", NOW - 2 * MIN)
        arrive("VM-IRCTCI-S", "PNR 22 on 2026-12-29 at midnight", NOW - MIN)
        arrive("VM-DLVRY-S", "parcel A1 on 2026-12-27", NOW)
        assertEquals(listOf(true, true, false), upcoming().map { it.allDay })
        assertEquals(listOf(true, false), upcoming().mapNotNull { (it.detail as? Detail.Trip)?.dayOnly })
        // The flags are still there when the message is read from the index.
        assertTrue((inbox().first { it.title == "Delivery" }.last!!.insight!!.detail as Detail.Parcel).dayOnly)
    }
}
