package com.dhananjaytech.messages.data

import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Detail.Transaction.Teller
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.settings.LockScope
import kotlinx.coroutines.flow.first
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** One payment told by two messages counts once, and both messages stay. */
class OnePaymentTest : DataTest() {
    private val facts = HashMap<String, Detail>()
    private var texts = 0
    private val bank = "VM-HDFCBK-S"
    private val app = "VM-PAYTMB-S"
    private val shop = "AD-MYNTRA-S"

    /** A message about Rs. 100 that went out, unless told otherwise. */
    private suspend fun pay(from: String, at: Long, ending: String? = null, ref: String? = null, rupees: Long = 100, incoming: Boolean = false, sure: Boolean = true, status: Detail.Transaction.Status = Detail.Transaction.Status.DONE): Message {
        val id = put(from, at, ending, ref, rupees, incoming, sure, status)
        clock.time = maxOf(clock.time, at)
        return data.arrival(Ref(0, id))!!.message
    }
    private fun put(from: String, at: Long, ending: String? = null, ref: String? = null, rupees: Long = 100, incoming: Boolean = false, sure: Boolean = true, status: Detail.Transaction.Status = Detail.Transaction.Status.DONE): Long {
        val text = "payment ${++texts}"
        facts[text] = Detail.Transaction(Money(rupees * 100), incoming, "Ravi", ending, null, null, null, "other", ref, status, directionSure = sure, teller = if (from == shop || from == "VM-AIRTEL-S") Teller.OTHER else Teller.BANK)
        intel.facts = { b -> facts[b]?.let { MessageKind.TRANSACTION to it } }
        return phone.sms(from, text, at)
    }
    private suspend fun sums() = data.money.summary(0, Long.MAX_VALUE).first().let { it.spent.minor / 100 to it.entryCount }
    private suspend fun entry(m: Message) = data.money.entry(m.id).first()!!

    @Test fun bankAndAppNameTheSameReference() = test {
        val one = pay(bank, NOW, ending = "1234", ref = "4567 8901")
        val two = pay(app, NOW + 3 * 60 * MIN, ref = "UPI45678901".removePrefix("UPI"))
        assertEquals(100L to 1, sums())
        assertEquals(one.id, entry(two).sameAs)
        assertNull(entry(one).sameAs)
        assertEquals(2, data.money.recent(5).first().size, "both stay in the list")
        assertEquals(one.id, data.money.entries(null).all().first { it.messageId == two.id }.sameAs)
        assertEquals(one.id, data.money.forMessages(setOf(two.id)).first().values.single().entry!!.sameAs)
    }

    @Test fun bankAndShopNameTheSameAccount() = test {
        pay(shop, NOW, ending = "1234", ref = "ORD-77")
        val two = pay(bank, NOW + MIN, ending = "1234")
        assertEquals(100L to 1, sums())
        assertNull(entry(two).sameAs, "the one whose account the app knows counts")
    }

    @Test fun aWalletThatNamesNothingMustBeNear() = test {
        pay(bank, NOW, ending = "1234", ref = "1")
        pay(app, NOW + 9 * MIN)
        assertEquals(100L to 1, sums())
        pay(app, NOW + 60 * MIN)
        assertEquals(200L to 2, sums(), "an hour later it is another payment")
    }

    @Test fun aShopGivesWayToTheBankWithinThreeDays() = test {
        val first = pay(shop, NOW - 3 * DAY, ref = "ORD-1", ending = "7777")
        val late = pay(shop, NOW + 3 * DAY, ref = "ORD-2")
        val far = pay(shop, NOW + 3 * DAY + MIN, ref = "ORD-3")
        assertEquals(300L to 3, sums(), "no bank wrote yet")
        val paid = pay(bank, NOW, ending = "1234", ref = "99")
        assertEquals(200L to 2, sums())
        assertEquals(listOf(paid.id, paid.id, null), listOf(first, late, far).map { entry(it).sameAs })
        pay(bank, NOW, incoming = true, ending = "1234", ref = "98"); pay(bank, NOW, rupees = 101, ending = "1234", ref = "97")
        assertEquals(301L to 4, sums(), "another way, another amount")
        // The bank's entry is corrected, and then it goes.
        data.money.correct(paid.id, Correction(incoming = true), remember = false)
        assertNull(entry(first).sameAs)
        assertEquals(401L to 6, sums())
        data.undo.undo(data.undo.pending.value!!.id)
        assertEquals(paid.id, entry(first).sameAs)
        phone.remove(data.ref(paid.id)!!.id)
        data.syncer.sync()
        assertEquals(listOf(null, null, null), listOf(first, late, far).map { entry(it).sameAs })
        assertEquals(401L to 5, sums())
    }

    @Test fun twoOthersFollowTheRuleOfTwoBanks() = test {
        val one = pay(shop, NOW, ref = "ORD-1")
        val two = pay("VM-AIRTEL-S", NOW + 5 * MIN)
        assertEquals(one.id, entry(two).sameAs)
        pay(shop, NOW + 20 * MIN, ref = "ORD-2")
        assertEquals(200L to 2, sums())
    }

    @Test fun whatIsNotOnePayment() = test {
        pay(bank, NOW, ending = "1234", ref = "111")
        pay(app, NOW + MIN, ref = "222")
        assertEquals(200L to 2, sums(), "two references")
        pay(bank, NOW + MIN, ending = "1234", rupees = 7); pay(bank, NOW + 2 * MIN, ending = "1234", rupees = 7)
        assertEquals(214L to 4, sums(), "one sender writes twice about two payments")
        pay(bank, NOW, ending = "1234", rupees = 8); pay(app, NOW, ending = "9999", rupees = 8)
        assertEquals(230L to 6, sums(), "two accounts")
        pay(bank, NOW, ending = "1234", rupees = 9); pay(app, NOW, rupees = 9, incoming = true)
        assertEquals(239L to 8, sums(), "in and out")
        pay(bank, NOW, ending = "1234", rupees = 5); pay(app, NOW, rupees = 5, status = Detail.Transaction.Status.FAILED); pay(shop, NOW, rupees = 5, sure = false)
        assertEquals(244L to 9, sums(), "failed, and not sure")
        assertEquals(emptyList(), data.money.entries(null).all().filter { it.sameAs != null })
    }

    @Test fun twoEqualPaymentsWithTwoMessagesEachAreTwo() = test {
        val a = pay(bank, NOW, ending = "1234", ref = "111"); val b = pay(bank, NOW + 2 * MIN, ending = "1234", ref = "222")
        val c = pay(shop, NOW + 2 * MIN + 1); val d = pay(app, NOW + 5 * MIN, ref = "111")
        assertEquals(200L to 2, sums())
        assertEquals(listOf(null, null, b.id, a.id), listOf(a, b, c, d).map { entry(it).sameAs })
    }

    /** Whatever comes first, and also when all are read in one go. */
    @Test fun theOrderPlaysNoRole() = test(120) {
        val all = listOf<Pair<String, (Long) -> Long>>("bank" to { put(bank, it, ending = "1234", ref = "1") }, "shop" to { put(shop, it + MIN) }, "app" to { put(app, it + 40 * MIN, ref = "1") }, "again" to { put(bank, it + 2 * MIN, ending = "1234", ref = "2") })
        val seen = HashSet<Any>()
        for ((n, order) in listOf(listOf(0, 1, 2, 3), listOf(3, 2, 1, 0), listOf(1, 3, 0, 2), listOf(2, 0, 3, 1), emptyList()).withIndex()) {
            val at = NOW - (n + 1) * 10 * DAY
            val ids = if (order.isEmpty()) all.map { it.second(at) }.also { data.syncer.sync() }
            else { val ids = LongArray(4); for (i in order) { ids[i] = all[i].second(at); data.arrival(Ref(0, ids[i])) }; ids.toList() }
            seen += ids.map { id -> data.money.entry(MessageIds.of(Ref(0, id))).first()!!.sameAs?.let { same -> ids.indexOf(MessageIds.parse(same)!!.id) } }
        }
        assertEquals(setOf<Any>(listOf(null, 0, 0, null)), seen)
        assertEquals(1000L to 10, sums())
    }

    @Test fun whenTheFirstGoesTheSecondCounts() = test {
        val one = pay(bank, NOW, ending = "1234", ref = "1"); val two = pay(app, NOW + MIN, ref = "1"); val three = pay(shop, NOW + MIN)
        assertEquals(100L to 1, sums())
        data.messages.apply(setOf(one.id), MessageAction.DELETE)
        assertEquals(100L to 1, sums(), "the first one is in the bin")
        assertNull(entry(two).sameAs)
        assertEquals(two.id, entry(three).sameAs)
        data.messages.apply(setOf(one.id), MessageAction.RESTORE)
        assertEquals(one.id, entry(two).sameAs)
        data.settings.update { it.copy(lock = it.lock.copy(scope = LockScope.CHOSEN_CHATS, chats = setOf(one.conversationId))) }
        assertEquals(100L to 1, sums(), "the first one is in a locked chat")
        data.settings.update { it.copy(lock = it.lock.copy(scope = LockScope.OFF, chats = emptySet<ConversationId>())) }
        phone.remove(data.ref(one.id)!!.id)
        data.syncer.sync()
        assertEquals(100L to 1, sums(), "the first one is gone")
    }

    /** The bank and the UPI app often name different things about one payment. */
    @Test fun oneNamesTheAccountAndTheOtherTheReference() = test {
        pay(bank, NOW, ending = "1234"); pay(app, NOW + 2 * MIN, ref = "555")
        assertEquals(100L to 1, sums())
        pay(app, NOW + 11 * MIN, ref = "556")
        assertEquals(200L to 2, sums())
    }

    @Test fun whatTheUserCorrectedAlwaysCounts() = test {
        pay(bank, NOW, ending = "1234"); val two = pay(shop, NOW + MIN, rupees = 90)
        data.money.correct(two.id, Correction(amount = Money(100_00)), remember = false)
        assertEquals(200L to 2, sums())
        val three = pay("VM-AIRTEL-S", NOW + 2 * MIN)
        data.money.setSpendCategory(three.id, "food")
        assertEquals(200L to 2, sums(), "a spending category says nothing about the payment")
        // Two corrected ones never hide each other.
        data.money.correct(three.id, Correction(amount = Money(100_00)), remember = false)
        assertEquals(300L to 3, sums())
    }

    @Test fun aCorrectionPartsThem() = test {
        val one = pay(bank, NOW, ending = "1234"); val two = pay(shop, NOW + MIN)
        assertEquals(one.id, entry(two).sameAs)
        data.money.correct(one.id, Correction(amount = Money(90_00)), remember = false)
        assertEquals(190L to 2, sums())
        data.undo.undo(data.undo.pending.value!!.id)
        assertEquals(100L to 1, sums())
        data.money.correct(one.id, Correction(notMoney = true), remember = false)
        assertEquals(100L to 1, sums())
        assertNull(entry(two).sameAs)
    }

    @Test fun aNewEngineKeepsThemTogetherAndWritesNothing() = test {
        repeat(30) { put(bank, NOW - it * DAY, ending = "1234"); put(shop, NOW - it * DAY + MIN) }
        data.syncer.sync()
        assertEquals(3000L to 30, sums())
        intel.version++
        restart()
        val log = java.util.Collections.synchronizedList(ArrayList<String>())
        statements = log
        data.syncer.sync()
        statements = null
        assertEquals(emptyList(), log.toList().filter { "`money_entry`" in it && !it.startsWith("SELECT") || it.startsWith("UPDATE money_entry") })
        assertEquals(3000L to 30, sums())
    }
}
