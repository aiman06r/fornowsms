package com.dhananjaytech.messages.data

import com.dhananjaytech.messages.data.db.Source
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.AccountId
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.Folder
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MoneyFacts
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.SearchQuery
import com.dhananjaytech.messages.model.SimFilter
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.isMoney
import java.util.Collections
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.junit.Test

/** The calls that ask for a whole screen at once say what the calls for one thing say. */
class OneQuestionTest : DataTest() {
    private fun many(count: Int) = repeat(count) { i ->
        val at = NOW - i * 61 * MIN
        when (i % 9) {
            0 -> phone.sms("VM-HDFCBK-S", "Rs.${i + 1} debited XX1234 to ${listOf("Ravi", "Zomato", "Amit")[i % 3]}. Rs.${9_000 + i}", at)
            1 -> phone.sms("AD-MYNTRA-P", "big sale number $i", at)
            2 -> phone.sms("VM-DLVRY-S", "Your parcel A${1_000 + i / 40} is sent", at)
            3 -> phone.sms("VM-HDFCBK-S", "OTP ${100_000 + i}", at)
            4 -> phone.sms("VM-AIRTEL-S", "Your bill of Rs.${100 + i} is due on 2026-12-28 for XX5678", at)
            else -> phone.sms("+91987650000${i % 4}", "text $i", at, incoming = i % 3 != 0)
        }
    }

    private suspend fun ready(): List<Message> {
        many(400)
        data.syncer.sync()
        data.conversations.apply(setOf(inbox(CategoryId.OFFERS).first().id), ConversationAction.PIN)
        data.conversations.apply(setOf(chat("+919876500001").id), ConversationAction.MUTE)
        data.drafts.save(data.conversations.findOrCreate(listOf("+919000041004")), Draft("hello"))
        return inbox().filter { it.last != null }.flatMap { texts(it) }
    }

    @Test fun oneQuestionForTheWholeScreenSaysTheSame() = test {
        val all = ready()
        val bank = all.filter { "debited" in it.body }
        data.money.correct(bank[2].id, Correction(notMoney = true), remember = false)
        data.money.correct(bank[4].id, Correction(counterparty = "Rent"), remember = false)
        val parcel = all.first { "parcel" in it.body }
        data.money.setSpendCategory(parcel.id, "food")
        val ids = all.take(60).map { it.id }.toSet() + bank.take(10).map { it.id } + all.filter { "parcel" in it.body || "bill" in it.body }.map { it.id }
        val reminders = data.reminders.forMessages(ids).first()
        val money = data.money.forMessages(ids).first()
        assertTrue(reminders.size > 5 && money.size > 5)
        for (id in ids) {
            assertEquals(data.reminders.forMessage(id).first(), reminders[id])
            val facts = MoneyFacts(data.money.entry(id).first(), data.money.correction(id).first(), data.money.spendCategory(id).first())
            assertEquals(facts, money[id] ?: MoneyFacts())
        }
        assertEquals(emptyMap(), data.reminders.forMessages(emptySet()).first())
        assertEquals(emptyMap(), data.money.forMessages(emptySet()).first())
    }

    @Test fun theShortListForPickingIsTheListOfHome() = test {
        ready()
        for (filter in listOf(ConversationFilter(), ConversationFilter(category = CategoryId.OTP), ConversationFilter(unreadOnly = true), ConversationFilter(sim = SimFilter.One(SimId(1))), ConversationFilter(folder = Folder.BIN))) {
            val list = data.conversations.top(filter, Int.MAX_VALUE).first()
            val marks = data.conversations.marks(filter).first()
            assertEquals(list.map { listOf(it.id, it.last?.at, it.unreadCount, it.category, it.pinned, it.muted, it.last?.insight?.detail is Detail.Otp) }, marks.map { listOf(it.id, it.at, it.unread, it.category, it.pinned, it.muted, it.code) })
        }
    }

    @Test fun theNewestPaymentsWithoutHiddenAccounts() = test {
        repeat(40) { phone.sms("VM-HDFCBK-S", "Rs.${it + 1} debited XX${if (it % 4 == 0) 1111 else 2222} to Ravi", NOW - it * MIN, sim = if (it % 4 == 0) 1 else 2) }
        repeat(5) { phone.sms("AD-MYNTRA-P", "Rs.${it + 100} debited", NOW - it * MIN) }
        data.syncer.sync()
        val all = data.money.recent(Int.MAX_VALUE).first()
        assertEquals(45, all.size)
        fun of(account: String) = all.filter { it.accountId == AccountId("hdr:HDFCBK:$account") }
        assertEquals(all.take(7), data.money.recent(7, SimFilter.All).first())
        assertEquals(of("1111").take(5), data.money.recent(5, SimFilter.One(SimId(1))).first())
        assertEquals(all.filter { it.accountId == null }, data.money.recent(50, SimFilter.Unknown).first())
        data.money.setHidden(AccountId("hdr:HDFCBK:2222"), true)
        assertEquals((all - of("2222").toSet()).take(20), data.money.recent(20, SimFilter.All).first())
        assertEquals(emptyList(), data.money.recent(20, SimFilter.One(SimId(2))).first())
    }

    /** A bank writes the number of one account shorter or longer. */
    @Test fun aHiddenAccountStaysHiddenUnderAShorterNumber() = test {
        intel.names = { it.copy(accountEnding = if (it.amount.minor == 200_00L) "318" else "4318") }
        phone.sms("VM-HDFCBK-S", "Rs.100 debited to Ravi. Balance Rs.900", NOW - DAY)
        data.syncer.sync()
        data.money.setHidden(AccountId("hdr:HDFCBK:4318"), true)
        phone.sms("VM-HDFCBK-S", "Rs.200 debited to Ravi", NOW)
        data.syncer.sync()
        assertTrue(data.money.accounts.first().single().hidden)
        assertEquals(emptyList(), data.money.recent(9, SimFilter.All).first())
        data.rebuildIndex()
        assertEquals(emptyList(), data.money.recent(9, SimFilter.All).first())
        data.money.setHidden(AccountId("hdr:HDFCBK:4318"), false)
        assertEquals(listOf(200_00L, 100_00L), data.money.recent(9, SimFilter.All).first().map { it.amount.minor })
    }

    @Test fun aHitByItsPlaceAndWithoutPayments() = test {
        ready()
        val query = SearchQuery("text")
        val hits = data.search.search(query).all()
        assertTrue(hits.size > 100)
        for (place in listOf(0, 1, 77, hits.size - 1)) assertEquals(hits[place], data.search.hit(query, place))
        assertNull(data.search.hit(query, hits.size))
        assertNull(data.search.hit(SearchQuery(""), 0))
        val open = SearchQuery("rs", withoutPayments = true)
        assertTrue(data.search.count(SearchQuery("rs")).first() > 0)
        assertEquals(0, data.search.count(open).first())
        assertEquals(data.search.count(SearchQuery("sale")).first(), data.search.count(SearchQuery("sale", withoutPayments = true)).first())
        assertTrue(SearchQuery("", withoutPayments = true).isEmpty)
    }

    /** The rule for the lock on Money stands twice: in Kotlin for the pages, and in SQL for the search. */
    @Test fun theSearchLeavesOutWhatTheLockOnMoneyCovers() = test {
        val sum = Money(48_210_00)
        val details = listOf(
            Detail.Otp("482916", null, sum, null), Detail.Transaction(sum, false, null, "2468", null, null, null, "other", null), Detail.Bill(null, sum, null, null, null, "bills"),
            Detail.Trip(Detail.Trip.Mode.TRAIN, "12124", null, "Pune", "Mumbai", NOW + DAY, null, emptyList(), null, null), Detail.Event("Fair", null, NOW + DAY, emptyList(), null),
            Detail.Parcel(null, null, null, Detail.Parcel.Stage.SHIPPED, null, null, orderId = "OD1", amount = sum), Detail.Offer("Fair", null, null), Detail.Balance(sum, "2468"),
        )
        assertEquals(Detail::class.java.declaredClasses.filter { Detail::class.java.isAssignableFrom(it) }.toSet(), details.map { it.javaClass as Class<*> }.toSet(), "every kind of facts")
        val facts = HashMap<String, Pair<MessageKind, Detail?>>()
        for (kind in MessageKind.entries) for (detail in details + null) facts["ruled ${facts.size}"] = kind to detail
        intel.facts = facts::get
        facts.keys.forEachIndexed { i, body -> phone.sms("VM-AIRTEL-S", body, NOW - i * MIN) }
        data.syncer.sync()
        val all = data.search.search(SearchQuery("ruled")).all().map { it.message }
        assertEquals(facts.size, all.size)
        val open = data.search.search(SearchQuery("ruled", withoutPayments = true)).all().map { it.message }
        assertEquals(all.filter { it.insight?.isMoney != true }.map { it.body }, open.map { it.body })
        assertTrue(open.size in 1 until all.size)
        assertTrue(open.none { it.insight?.detail is Detail.Balance })
    }

    /** A list of reminders costs as much as they are many, so a message that is about none of them must not touch it. */
    @Test fun remindersChangeOnlyWithTheirMessages() = test {
        phone.sms("VM-IRCTCI-S", "PNR 1234567890 to Mumbai on 2026-12-30", NOW - DAY)
        phone.sms("+919876500001", "hello", NOW - DAY)
        data.syncer.sync()
        val seen = Collections.synchronizedList(ArrayList<List<Reminder>>())
        coroutineScope {
            val list = CoroutineScope(coroutineContext).launch(Dispatchers.Default) { data.reminders.reminders(ReminderFilter.ALL).collect { seen += it } }
            withTimeout(10_000) { while (seen.isEmpty()) delay(5) }
            delay(500)
            repeat(5) { data.arrival(Ref(Source.SMS, phone.sms("+919876500001", "text $it", NOW + it))) }
            data.conversations.apply(setOf(chat("+919876500001").id), ConversationAction.MARK_READ)
            delay(700)
            assertEquals(1, seen.size)
            // What is asked right after a change knows the change.
            repeat(10) { i ->
                data.arrival(Ref(Source.SMS, phone.sms("VM-IRCTCI-S", "PNR 20000000$i to Pune on 2026-12-29", NOW + 10 + i)))
                assertEquals(i + 2, data.reminders.reminders(ReminderFilter.ALL).first().size)
            }
            withTimeout(10_000) { while (seen.last().size != 11) delay(5) }
            // The message moves to the bin: its reminder leads nowhere else, but stays.
            data.conversations.apply(setOf(inbox().first { it.last!!.address == "VM-IRCTCI-S" }.id), ConversationAction.DELETE)
            assertEquals(11, data.reminders.reminders(ReminderFilter.ALL).first().size)
            list.cancelAndJoin()
        }
    }
}
