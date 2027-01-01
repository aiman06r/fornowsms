package com.dhananjaytech.messages.data

import com.dhananjaytech.messages.data.db.Source
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.SavedCorrection
import kotlinx.coroutines.flow.first
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** "Always for this shop": the category of a payment reaches every payment to the same shop, through any bank. */
class ShopRuleTest : DataTest() {
    private suspend fun arrive(sender: String, body: String) = data.arrival(Ref(Source.SMS, phone.sms(sender, body, ++clock.time)))!!.message
    private suspend fun undo() { data.undo.undo(assertNotNull(data.undo.pending.value).id) }
    private suspend fun spend(message: Message) = data.money.entry(message.id).first()!!.spendCategory
    private suspend fun always(message: Message, key: String) = data.money.correct(message.id, Correction(spendCategory = key), remember = true)
    /** The engine writes the names of shops in many ways; the test sentences know only one word. */
    private fun named(vararg names: Pair<String, String>) { val all = names.toMap(); intel.names = { t -> t.copy(counterparty = all[t.counterparty] ?: t.counterparty) } }

    @Test fun oneShopAtTwoBanksBeforeAndAfter() = test {
        named("CornerA" to "Corner Store", "CornerB" to "CORNER-STORE PVT. LTD.", "CornerC" to "corner store private limited", "CornerD" to "Corner Store Two")
        val before = arrive("VM-ICICIB-S", "Rs.100 debited XX9999 to CornerB")
        val other = arrive("VM-ICICIB-S", "Rs.150 debited XX9999 to CornerD")
        val this1 = arrive("VM-HDFCBK-S", "Rs.200 debited XX1234 to CornerA")
        always(this1, "groceries")
        val after = arrive("VM-PAYTMB-S", "Rs.300 debited to CornerC")
        val expected = listOf("groceries", "other", "groceries", "groceries")
        assertEquals(expected, listOf(before, other, this1, after).map { spend(it) })
        assertEquals(listOf("Corner Store" to Correction(spendCategory = "groceries")), data.money.corrections.first().map { it.counterparty to it.correction })
        data.rebuildIndex()
        assertEquals(expected, data.money.recent(10).first().sortedBy { it.at }.map { it.spendCategory })
    }

    @Test fun undoAndDeleteReachEveryBankToo() = test {
        val first = arrive("VM-HDFCBK-S", "Rs.100 debited XX1234 to Corner")
        val second = arrive("VM-ICICIB-S", "Rs.200 debited XX9999 to Corner")
        suspend fun both() = listOf(first, second).map { spend(it) }
        always(first, "groceries")
        assertEquals(listOf("groceries", "groceries"), both())
        undo()
        assertEquals(listOf("other", "other"), both())
        assertEquals(emptyList(), data.money.corrections.first())
        always(first, "groceries")
        always(second, "health")
        assertEquals(listOf("groceries", "health"), both(), "what the user said of one payment stays")
        val third = arrive("VM-HDFCBK-S", "Rs.300 debited XX1234 to Corner")
        assertEquals("health", spend(third))
        undo()
        assertEquals(listOf("groceries", "groceries", "groceries"), both() + spend(third))
        data.money.forget(data.money.corrections.first().single().id)
        assertEquals(listOf("groceries", "other", "other"), both() + spend(third))
        undo()
        assertEquals("groceries", spend(second))
    }

    @Test fun moneyFromAShopIsNotMoneyToIt() = test {
        val paid = arrive("VM-HDFCBK-S", "Rs.100 debited XX1234 to Corner")
        val back = arrive("VM-ICICIB-S", "Rs.100 credited XX9999 to Corner")
        always(paid, "groceries")
        assertEquals(listOf("groceries", "other"), listOf(paid, back).map { spend(it) })
        always(back, "salary")
        assertEquals(listOf("groceries", "salary"), listOf(paid, back).map { spend(it) })
        assertEquals(2, data.money.corrections.first().size)
    }

    @Test fun nothingIsLearnedFromAPersonNorUsedThere() = test {
        val friend = arrive("+919000000001", "Rs.100 debited to Corner")
        val bank = arrive("VM-HDFCBK-S", "Rs.200 debited XX1234 to Corner")
        assertEquals(listOf(false, true), listOf(friend, bank).map { data.money.entry(it.id).first()!!.teaches })
        always(friend, "health")
        assertEquals(listOf("health", "other"), listOf(friend, bank).map { spend(it) })
        assertEquals(emptyList(), data.money.corrections.first())
        always(bank, "groceries")
        assertEquals("other", spend(arrive("+919000000002", "Rs.300 debited to Corner")))
    }

    /** The name that the user gave stays with its sender; the category goes to every bank. */
    @Test fun onlyTheCategoryGoesToOtherBanks() = test {
        val first = arrive("VM-HDFCBK-S", "Rs.100 debited XX1234 to Corner")
        val other = arrive("VM-ICICIB-S", "Rs.200 debited XX9999 to Corner")
        data.money.correct(first.id, Correction(counterparty = "Shop below", spendCategory = "groceries"), remember = true)
        val entry = data.money.entry(other.id).first()!!
        assertEquals("Corner" to "groceries", entry.counterparty to entry.spendCategory)
        val next = data.money.entry(arrive("VM-HDFCBK-S", "Rs.300 debited XX1234 to Corner").id).first()!!
        assertEquals("Shop below" to "groceries", next.counterparty to next.spendCategory)
    }

    /** "Always for Green Shop" is about Green Shop, not about the name that the bank wrote. */
    @Test fun theRuleIsForTheNameThatTheUserSees() = test {
        named("Green" to "Green Shop")
        val renamed = arrive("VM-HDFCBK-S", "Rs.100 debited XX1234 to Corner")
        val corner = arrive("VM-HDFCBK-S", "Rs.200 debited XX1234 to Corner")
        val green = arrive("VM-ICICIB-S", "Rs.300 debited XX9999 to Green")
        data.money.correct(renamed.id, Correction(counterparty = "Green Shop"), remember = false)
        suspend fun all() = listOf(renamed, corner, green).map { spend(it) }
        always(renamed, "groceries")
        assertEquals(listOf("groceries", "other", "groceries"), all())
        assertEquals("Green Shop", data.money.corrections.first().single().counterparty)
        assertEquals("Green Shop", data.money.entry(renamed.id).first()!!.counterparty)
        assertEquals("groceries", spend(arrive("VM-PAYTMB-S", "Rs.400 debited to Green")))
        assertEquals("other", spend(arrive("VM-PAYTMB-S", "Rs.500 debited to Corner")))
        undo()
        assertEquals(listOf("other", "other", "other"), all())
        assertEquals("Green Shop", data.money.entry(renamed.id).first()!!.counterparty)
    }

    /** An app before this one kept the category with the sender. Such a row still counts, until the user says something newer. */
    @Test fun anOlderCorrectionOfASenderStillCounts() = test {
        val first = arrive("VM-HDFCBK-S", "Rs.100 debited XX1234 to Corner")
        val other = arrive("VM-ICICIB-S", "Rs.200 debited XX9999 to Corner")
        data.money.keep(SavedCorrection("fix:hdr:HDFCBK:corner", "hdr:HDFCBK", "Corner", Correction(spendCategory = "rent"), clock.time - DAY))
        assertEquals(listOf("rent", "other"), listOf(first, other).map { spend(it) })
        always(other, "groceries")
        assertEquals(listOf("groceries", "groceries"), listOf(first, other).map { spend(it) })
        always(first, "health")
        assertEquals(1, data.money.corrections.first().size, "one shop, one row")
        assertEquals("health", spend(arrive("VM-HDFCBK-S", "Rs.300 debited XX1234 to Corner")))
        undo()
        assertEquals(setOf("rent", "groceries"), data.money.corrections.first().map { it.correction.spendCategory }.toSet())
    }

    @Test fun aBackupBringsTheShopToAllBanks() = test {
        val first = arrive("VM-HDFCBK-S", "Rs.100 debited XX1234 to Corner")
        val other = arrive("VM-ICICIB-S", "Rs.200 debited XX9999 to Corner")
        always(first, "groceries")
        val saved = data.money.allCorrections().single()
        undo()
        data.money.keep(saved)
        assertEquals(listOf("groceries", "groceries"), listOf(first, other).map { spend(it) })
    }

    /** Food has a tab of its own on Home: the chats of all banks follow. */
    @Test fun thePaymentsMoveToTheirTab() = test {
        val first = arrive("VM-HDFCBK-S", "Rs.100 debited XX1234 to Corner")
        arrive("VM-ICICIB-S", "Rs.200 debited XX9999 to Corner")
        always(first, "food")
        assertEquals(2, inbox(CategoryId.FOOD).size)
        assertEquals(CategoryId.FOOD, data.conversations.conversation(arrive("VM-PAYTMB-S", "Rs.300 debited to Corner").conversationId).first()!!.category)
        assertEquals(emptyList(), inbox(CategoryId.MONEY))
    }
}
