package com.dhananjaytech.messages.data

import com.dhananjaytech.messages.data.db.Source
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.intel.SmsInput
import com.dhananjaytech.messages.intel.SmsIntel
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.ReminderKind
import kotlinx.coroutines.flow.first
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Collections
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReplayTest : DataTest() {
    private val bank = "VM-HDFCBK-S"

    /** Fail the transaction after the first checkpoint. The trigger goes away with the connection. */
    private suspend fun stopAfterOne() {
        data.db.openHelper.writableDatabase.execSQL("CREATE TEMP TRIGGER stop BEFORE INSERT ON meta WHEN NEW.key = 'readUntil' AND EXISTS (SELECT 1 FROM meta WHERE key = 'readUntil') BEGIN SELECT RAISE(ABORT, 'stop'); END")
        assertFalse(data.syncer.sync())
        assertNotNull(data.db.user().meta("readUntil"))
    }

    @Test fun newAccountsSurviveAnInterruptedUpdate() = test {
        phone.sms(bank, "Rs.50 debited XX4321 to Ravi. Balance Rs.123", NOW - DAY)
        repeat(1001) { phone.sms("9000000001", "text $it", NOW - MIN - it) }
        data.syncer.sync()
        val id = data.money.accounts.first().single().id
        data.money.rename(id, "Mine")
        data.money.setHidden(id, true)
        phone.sms(bank, "Rs.33 debited XX4321 to Amit. Balance Rs.90", NOW)
        phone.sms(bank, "Rs.10 debited XX6543 to Amit. Balance Rs.60", NOW - 1)
        intel.version++
        restart()
        stopAfterOne()
        val first = rows("SELECT ending,balance FROM account ORDER BY ending")
        restart()
        assertTrue(data.syncer.sync())
        val updated = data.db.money().accountsNow().sortedBy { it.id }
        dbName = "fresh-$dbName"
        restart()
        data.syncer.sync()
        data.money.rename(id, "Mine")
        data.money.setHidden(id, true)
        assertEquals(data.db.money().accountsNow().sortedBy { it.id }, updated)
        assertEquals(listOf("4321|9000", "6543|6000"), first)
    }

    @Test fun aMarkedAccountIsPartOfTheNewIndex() = test {
        phone.sms(bank, "Rs.50 debited XX4321 to Ravi. Balance Rs.123", NOW - DAY)
        data.syncer.sync()
        data.db.messages().markAllStale()
        intel.version++
        restart()
        data.syncer.sync()
        assertEquals(listOf("12300"), rows("SELECT balance FROM account"))
    }

    private suspend fun move(gap: Int, unmute: Boolean = false, muteAgain: Boolean = false) {
        phone.sms("VM-CLINIC-S", "service notice clinic 1", NOW)
        repeat(gap) { phone.sms("9000000001", "text $it", NOW - it - 1) }
        phone.sms("VM-CLINIC-S", "service notice clinic 2", NOW - DAY)
        data.syncer.sync()
        val id = inbox(CategoryId.SERVICES).single().id
        for (action in listOf(ConversationAction.MUTE, ConversationAction.PIN, ConversationAction.ARCHIVE)) data.conversations.apply(setOf(id), action)
        intel.topics = { if ("clinic" in it) "Health" else null }
        intel.version++
        restart()
        if (gap >= 999) {
            stopAfterOne()
            if (unmute) {
                val destination = setOf(inbox(CategoryId("spend-health")).single().id)
                data.conversations.apply(destination, ConversationAction.UNMUTE)
                if (muteAgain) data.conversations.apply(destination, ConversationAction.MUTE)
            }
            restart()
        }
        assertTrue(data.syncer.sync())
        assertEquals(listOf(if (muteAgain) "1|0|0" else if (unmute) "0|0|0" else "1|1|1"), rows("SELECT DISTINCT muted,pinned,archived FROM conversation WHERE category = 'spend-health'"))
    }

    @Test fun samePage() = test { move(1) }
    @Test fun justAcrossPages() = test { move(999) }
    @Test fun afterARestart() = test { move(1001) }
    @Test fun theUsersOwnDestinationWins() = test { move(1001, unmute = true) }

    @Test fun anExplicitMuteIsNotAnInheritedMute() = test { move(999, unmute = true, muteAgain = true) }

    @Test fun aPaymentCountsOnceAtTheCheckpoint() = test {
        phone.sms(bank, "Rs.50 debited XX4321", NOW)
        phone.sms("VM-MYNTRA-S", "shop", NOW - MIN)
        repeat(1001) { phone.sms("9000000001", "text $it", NOW - DAY - it) }
        data.syncer.sync()
        intel.facts = { if (it == "shop") MessageKind.TRANSACTION to Detail.Transaction(Money(5000), false, "Shop", null, null, null, null, "other", null, teller = Detail.Transaction.Teller.OTHER) else null }
        intel.version++
        restart()
        stopAfterOne()
        assertEquals(2, data.money.recent(5).first().size)
        assertEquals(Money(5000), data.money.summary(0, Long.MAX_VALUE).first().spent)
    }

    @Test fun aLargePageOfChangedPaymentsLooksUpOnlyItsAmounts() = test {
        repeat(1100) { phone.sms(bank, "Rs.${it + 1} debited XX4321", NOW - it * MIN) }
        data.syncer.sync()
        intel.names = { it.copy(counterparty = "Store") }
        intel.version++
        restart()
        val log = Collections.synchronizedList(ArrayList<String>())
        statements = log
        stopAfterOne()
        statements = null
        val reads = log.filter { "FROM money_entry e CROSS JOIN message" in it }
        assertTrue(reads.isNotEmpty() && reads.all { "e.amount IN" in it || "e.amount =" in it })
    }

    private val local = object : SmsIntel by intel {
        override fun analyze(input: SmsInput) = intel.analyze(input).let { original ->
            val day = LocalDate.parse("2026-12-28").atStartOfDay(ZoneId.of(input.zone))
            val time = day.plusHours(9).toInstant().toEpochMilli()
            when (input.body) {
                "visit" -> original.copy(kind = MessageKind.APPOINTMENT, detail = Detail.Event("Visit", null, time, emptyList(), null))
                "loan" -> original.copy(kind = MessageKind.BILL, sender = original.sender.copy(sector = "insurance"), detail = Detail.Bill("Insurer", Money(1000), null, time, null, "EMI/Loan"))
                else -> when (val detail = original.detail) {
                    is Detail.Trip -> original.copy(detail = detail.copy(departsAt = time, dayOnly = false))
                    is Detail.Bill -> original.copy(detail = detail.copy(dueAt = day.toInstant().toEpochMilli()))
                    else -> original
                }
            }
        }
    }

    @Test fun timedTicketsAndVisitsKeepTheirZoneAndBillsFollowTheCalendar() = test {
        close(); start(local)
        phone.sms("VM-CLINIC-S", "visit", NOW)
        phone.sms("VM-IRCTCI-S", "PNR 12345678", NOW - MIN)
        phone.sms("VM-AIRTEL-S", "bill Rs.45", NOW - DAY)
        data.syncer.sync()
        fun times() = rows("SELECT kind,at,zone FROM reminder WHERE allDay = 0 ORDER BY kind")
        val before = times()
        assertEquals(2, before.size)
        intel.version++
        clock.zone = "America/New_York"
        close(); start(local)
        data.syncer.sync()
        assertEquals(before, times())
        val bill = data.reminders.reminders(ReminderFilter.ALL).first().single { it.kind == ReminderKind.BILL }
        assertEquals("2026-12-28", Instant.ofEpochMilli(bill.at!!).atZone(ZoneId.of(clock.zone)).toLocalDate().toString())
    }

    @Test fun anInsurersLoanIsABill() = test {
        close(); start(local)
        phone.sms("VM-INSURE-S", "loan", NOW)
        data.syncer.sync()
        assertEquals(listOf("BILL"), rows("SELECT kind FROM reminder"))
    }

    @Test fun aStrangerInAPictureDoesNotBringBackTheWholeInbox() = test {
        phone.sms(bank, "service notice", NOW - MIN)
        val thread = phone.thread("9000000002", "9000000003")
        val id = phone.mms("9000000001", "photo", NOW / 1000, thread, picture = false)
        assertTrue(data.syncer.sync())
        assertEquals(1, total())
        val lists = phone.lists
        var reads = 0
        phone.refuses = { uri, _, _ -> if ("addr" in uri.pathSegments) reads++; false }
        repeat(4) { assertTrue(data.syncer.sync(onlyIfChanged = true)) }
        assertEquals(lists, phone.lists)
        assertEquals(0, reads)
        later(MIN)
        data.syncer.sync(onlyIfChanged = true)
        assertEquals(1, reads)
        restart()
        later(6 * MIN)
        data.syncer.sync(onlyIfChanged = true)
        assertEquals(2, reads)
        later(60 * MIN)
        data.syncer.sync(onlyIfChanged = true)
        assertEquals(2, reads)
        assertNull(data.arrival(Ref(Source.MMS, id)))
        val right = phone.thread("9000000001", "9000000003")
        phone.db.execSQL("UPDATE threads SET recipient_ids = (SELECT recipient_ids FROM threads WHERE _id = $right) WHERE _id = $thread")
        data.syncer.sync(onlyIfChanged = true)
        assertEquals(2, total())
        assertEquals(lists, phone.lists)
    }

    @Test fun aBulkSettleReadsBookingsAndParcelNumbersTogether() = test {
        repeat(15) {
            phone.sms("VM-IRCTCI-S", "PNR 1234$it on 2026-12-29", NOW - it)
            phone.sms("VM-DLVRY-S", "parcel A$it delivered", NOW - MIN - it)
        }
        data.syncer.sync()
        val before = everything()["reminder"]
        intel.version++
        restart()
        val log = Collections.synchronizedList(ArrayList<String>())
        statements = log
        data.syncer.sync()
        statements = null
        assertEquals(before, everything()["reminder"])
        assertTrue(log.count { "FROM reminder" in it && ("substr(id" in it || "upper(parts)" in it) } <= 2)
    }
}
