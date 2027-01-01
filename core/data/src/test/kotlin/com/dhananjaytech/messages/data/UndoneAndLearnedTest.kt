package com.dhananjaytech.messages.data

import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.AccountId
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.Repeat
import com.dhananjaytech.messages.model.SavedCorrection
import kotlinx.coroutines.flow.first
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** "Not done" leaves one open reminder, and one correction never changes what was read with certainty. */
class UndoneAndLearnedTest : DataTest() {
    private fun at(day: Int, hour: Int = 0) = LocalDate.of(2026, 12, day).atTime(hour, 0).atZone(ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()
    private suspend fun upcoming() = data.reminders.reminders(ReminderFilter.UPCOMING).first()
    private suspend fun undo() { data.undo.undo(assertNotNull(data.undo.pending.value).id) }
    private suspend fun arrive(sender: String, body: String): Message { clock.time += MIN; return data.arrival(Ref(0, phone.sms(sender, body, clock.time)))!!.message }
    private suspend fun entry(message: Message) = data.money.entry(message.id).first()!!

    // ---- "Not done" for a reminder that repeats

    private suspend fun daily(): ReminderId = data.reminders.save(Reminder(ReminderId(""), ReminderKind.OWN, "Water the plants", NOW + 60 * MIN, allDay = false, repeat = Repeat.DAILY))

    @Test fun notDoneTakesTheNextRoundBack() = test {
        val id = daily()
        data.reminders.setDone(id, true)
        val next = upcoming().single().id
        later(60_000)
        data.reminders.setDone(id, false)
        assertEquals(listOf(id), upcoming().map { it.id })
        undo()
        assertEquals(listOf(next), upcoming().map { it.id }, "the undo of \"not done\" brings it back")
    }

    /** A day begins at another moment there. The round of a time can even have another day in its name. */
    @Test fun notDoneTakesTheNextRoundBackAfterAJourney() = test {
        val wholeDay = data.reminders.save(Reminder(ReminderId(""), ReminderKind.OWN, "Water the plants", at(26), repeat = Repeat.DAILY))
        val lateAtNight = data.reminders.save(Reminder(ReminderId(""), ReminderKind.OWN, "Lock the gate", at(27, 1), allDay = false, repeat = Repeat.DAILY))
        for (id in listOf(wholeDay, lateAtNight)) {
            clock.zone = "Asia/Kolkata"
            data.reminders.setDone(id, true)
            assertEquals(2, upcoming().size)
            clock.zone = "Europe/Berlin"
            data.reminders.setDone(id, false)
            assertEquals(setOf(wholeDay, lateAtNight), upcoming().map { it.id }.toSet())
        }
    }

    @Test fun aNextRoundThatTheUserChangedStays() = test {
        val id = daily()
        data.reminders.setDone(id, true)
        val next = upcoming().single()
        data.reminders.save(next.copy(title = "Water the plants and the lawn"))
        data.reminders.setDone(id, false)
        assertEquals(setOf(id, next.id), upcoming().map { it.id }.toSet())
    }

    @Test fun aNextRoundThatIsSnoozedOrDoneStays() = test {
        val id = daily()
        data.reminders.setDone(id, true)
        val next = upcoming().single().id
        data.reminders.snooze(next, NOW + 2 * DAY)
        data.reminders.setDone(id, false)
        assertEquals(setOf(id, next), upcoming().map { it.id }.toSet())
    }

    @Test fun anUnpaidBillHasNoNextRoundEither() = test {
        arrive("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-28")
        val bill = upcoming().single()
        data.reminders.save(bill.copy(repeat = Repeat.MONTHLY))
        data.reminders.setDone(bill.id, true)
        assertEquals(1, upcoming().size)
        later(60_000)
        data.reminders.setDone(bill.id, false)
        assertEquals(listOf(bill.id to Money(799_00)), upcoming().map { it.id to it.amount })
    }

    // ---- What a correction teaches

    private fun unread(vararg texts: String) { intel.facts = { b -> if (b in texts) MessageKind.TRANSACTION to null else null } }

    @Test fun fixingAnUnreadTextTeachesNothing() = test {
        unread("Txn alert amt 75 dr")
        val before = arrive("VM-HDFCBK-S", "Rs.500 credited XX1234")
        val strange = arrive("VM-HDFCBK-S", "Txn alert amt 75 dr")
        data.money.correct(strange.id, Correction(amount = Money(75_00), incoming = false), remember = true)
        val after = arrive("VM-HDFCBK-S", "Rs.900 credited XX1234")
        assertEquals(listOf(true, false, true), listOf(before, strange, after).map { entry(it).incoming })
        assertEquals(Money(1_400_00) to Money(75_00), data.money.summary(0, Long.MAX_VALUE).first().let { it.income to it.spent })
        assertEquals(emptyList(), data.money.corrections.first())
    }

    /** From an older version, where the switch of an unread text was on. It stays, and helps where the text does not say the way. */
    @Test fun anOldLearnedDirectionCountsOnlyWhereNobodyKnows() = test {
        data.money.keep(SavedCorrection("fix:hdr:HDFCBK:", "hdr:HDFCBK", null, Correction(incoming = false), NOW))
        val sure = arrive("VM-HDFCBK-S", "Rs.500 credited XX1234")
        intel.names = { it.copy(directionSure = false) }
        val unsure = arrive("VM-HDFCBK-S", "Rs.600 credited XX1234")
        assertEquals(listOf(true to true, false to true), listOf(sure, unsure).map { message -> entry(message).let { it.incoming to it.directionSure } })
        assertEquals(1, data.money.corrections.first().size)
    }

    /** The category is learned for the way that the user saw, not for the way of an older correction. */
    @Test fun aCategoryIsLearnedForTheWayThatIsShown() = test {
        data.money.keep(SavedCorrection("fix:hdr:HDFCBK:corner", "hdr:HDFCBK", "Corner", Correction(incoming = false), NOW))
        val refund = arrive("VM-HDFCBK-S", "Rs.500 credited XX1234 to Corner")
        assertEquals(true, entry(refund).incoming)
        data.money.correct(refund.id, Correction(spendCategory = "salary"), remember = true)
        val spent = arrive("VM-HDFCBK-S", "Rs.200 debited XX1234 to Corner")
        val back = arrive("VM-HDFCBK-S", "Rs.300 credited XX1234 to Corner")
        assertEquals(listOf(false to "other", true to "salary"), listOf(spent, back).map { message -> entry(message).let { it.incoming to it.spendCategory } })
    }

    @Test fun aLearnedNameStaysWithoutTurningAPaymentRound() = test {
        data.money.keep(SavedCorrection("fix:hdr:HDFCBK:ravi", "hdr:HDFCBK", "Ravi", Correction(incoming = false, counterparty = "Ravi, flat"), NOW))
        val payment = arrive("VM-HDFCBK-S", "Rs.500 credited XX1234 to Ravi")
        assertEquals("Ravi, flat" to true, entry(payment).let { it.counterparty to it.incoming })
    }

    @Test fun alwaysForTheSameCategoryReachesTheOtherPayments() = test {
        val first = arrive("VM-HDFCBK-S", "Rs.100 debited XX1234 to Corner")
        val second = arrive("VM-HDFCBK-S", "Rs.200 debited XX1234 to Corner")
        data.money.correct(first.id, Correction(spendCategory = "groceries"), remember = false)
        data.money.correct(first.id, Correction(spendCategory = "groceries"), remember = true)
        assertEquals("groceries", entry(second).spendCategory)
        assertEquals(1, data.money.corrections.first().size)
    }

    // ---- Whose bill it is

    @Test fun theBillOfACardNamesItsAccount() = test {
        arrive("VM-HDFCBK-S", "Your bill of Rs.5,000 minimum Rs.250 XX7702 is due on 2026-12-28")
        arrive("VM-PAYTMB-S", "Your bill of Rs.900 minimum Rs.90 XX7702 is due on 2027-01-03")
        val cards = data.money.accounts.first().map { it.id }.toSet()
        assertEquals(setOf(AccountId("hdr:HDFCBK:7702"), AccountId("hdr:PAYTMB:7702")), cards)
        assertEquals(cards, upcoming().map { it.accountId }.toSet())
    }
}
