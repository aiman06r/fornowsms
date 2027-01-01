package com.dhananjaytech.messages.chat

import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import com.dhananjaytech.messages.model.settings.MoneySettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/** A message that only tells a balance, and the order number and the amount of a parcel. Every name and number is invented. */
class BalanceTest : Stage() {
    private val bank = company("i1", "Sample Bank", "JD-SAMPLE-S", CategoryId.MONEY)
    private val shop = company("i2", "Sample Shop", "JD-SHOPPY-S", CategoryId.ORDERS)

    /** The engine does not call it a payment: only the facts say that it is about money. */
    private fun balance(money: Money, words: String = "INR 48,210.00", ending: String? = "2468", named: Long? = at(24, 16, 12)) =
        companyMessage("b1", bank, "Avl bal in A/c XX2468 is $words as on 24-12-2026 16:12. Sample Bank", Detail.Balance(money, ending, named)).copy(at = at(25, 9, 0))
    private val plain = balance(rupees(48210))
    private val long = balance(Money(127_314_450), "INR 12,73,144.50")
    private val spoken = "Balance, ₹48,210, Sample Bank, Account 2 4 6 8, 24 Dec, 4:12 PM"
    private val hidden = Proto.copy(money = MoneySettings(hideAmounts = true))

    private fun parcel(order: String? = "OD-55120-7", tracking: String? = null, amount: Money? = rupees(1249), stage: Detail.Parcel.Stage = Detail.Parcel.Stage.SHIPPED) = companyMessage(
        "o1", shop, "Order OD-55120-7 of Rs 1,249 is on its way.", Detail.Parcel("Steel bottle", "Sample Shop", tracking, stage, at(27, 23, 59), null, dayOnly = true, orderId = order, amount = amount), MessageKind.ORDER,
    ).copy(at = at(25, 9, 0))

    private fun page(message: Message = plain, spec: DesignSpec = Light, graph: FakeAppGraph = graph()) =
        detail(message.id.value, OneChat(graph, if (message.conversationId == shop.id) shop else bank, listOf(message)), spec)
    private fun list(message: Message = plain, spec: DesignSpec = Light, graph: FakeAppGraph = graph()) =
        if (message.conversationId == shop.id) chat("i2", OneChat(graph, shop, listOf(message)), spec) else chat("i1", OneChat(graph, bank, listOf(message)), spec)
    private fun locked() = graph(Proto.copy(lock = LockSettings(chats = setOf(ConversationId("none"))).with(LockScope.MONEY, true))).also { it.lock.lockNow() }

    private fun isThere(vararg words: String) = everything().let { all -> words.forEach { assertTrue("\"$it\" is missing", it in all) } }
    private fun isNotThere(vararg words: String) = everything().let { all -> words.forEach { assertFalse("\"$it\" is there", it in all) } }

    // ---- The page

    private fun shot(name: String, message: Message = plain, spec: DesignSpec = Light) {
        page(message, spec)
        await("Balance, ₹")
        shoot(name)
    }
    @Test fun light() = shot("balance")
    @Test fun dark() = shot("balance_dark", spec = Dark)
    @Test fun big() = shot("balance_big", spec = Big)
    @Test fun longNumber() = shot("balance_long", long)
    @Test fun longNumberBig() = shot("balance_long_big", long, Big)
    @Test @Config(qualifiers = "en-rIN-w360dp-h800dp-xhdpi") fun longNumberUsual() = shot("balance_long_360", long)
    @Test @Config(qualifiers = "en-rIN-w320dp-h640dp-xhdpi") fun croresSmallBig() = shot("balance_crores_320_big", balance(Money(12_731_445_050), "INR 12,73,14,450.50"), Big)
    @Test @Config(qualifiers = "en-rIN-w320dp-h640dp-xhdpi") fun longNumberSmall() = shot("balance_long_320", long)
    @Test @Config(qualifiers = "en-rIN-w320dp-h640dp-xhdpi") fun longNumberSmallBig() = shot("balance_long_320_big", long, Big)

    @Test fun itIsReadAsMoneyWithTheAccount() {
        page()
        await(spoken, part = false)
    }

    @Test fun nothingToPayAndNoSign() {
        page()
        await(spoken)
        isNotThere("+₹", "−₹", "Mark as paid", "Expense", "Income", "Spending", "Correct the details", "Similar", "Category")
        isThere("Remind me")
    }

    @Test fun withoutAnAccount() {
        page(balance(rupees(48210), ending = null, named = null))
        await("Balance, ₹48,210, Sample Bank, 25 Dec, 9:00 AM", part = false)
    }

    @Test @Config(qualifiers = "hi-rIN-w390dp-h844dp-xhdpi") fun theDigitsOfAnotherLanguageAreAsInAPayment() {
        page(long)
        await("₹12,73,144.50")
    }

    @Test fun aHiddenBalanceOpensWithATap() {
        page(graph = graph(hidden))
        await("Balance, Amount hidden, Sample Bank")
        isNotThere("48,210")
        shoot("balance_hidden")
        tap("Balance, Amount hidden", part = true)
        await(spoken)
    }

    @Test fun aLockedBalanceIsNotOnThePage() {
        val graph = locked()
        page(graph = graph)
        await("Money is locked")
        isNotThere("48,210", "2468")
        graph.lock.unlock(LockScope.MONEY)
        await(spoken)
    }

    // ---- The card in the chat

    private fun card(name: String, message: Message = plain, spec: DesignSpec = Light, wait: String = "A/c ••2468") {
        list(message, spec)
        await(wait)
        shoot(name)
    }
    @Test fun cardLight() { card("chat_balance"); isThere("Balance", "₹48,210"); isNotThere("+₹", "−₹", "Mark as paid") }
    @Test fun cardDark() = card("chat_balance_dark", spec = Dark)
    @Test fun cardBig() = card("chat_balance_big", long, Big)
    @Test @Config(qualifiers = "en-rIN-w320dp-h640dp-xhdpi") fun cardSmall() = card("chat_balance_320", long)

    @Test fun aHiddenBalanceInTheChat() {
        list(graph = graph(hidden))
        await("A/c ••2468")
        isNotThere("48,210")
    }

    @Test fun aLockedBalanceInTheChatAndInItsSearch() {
        val graph = locked()
        list(graph = graph)
        await("Locked")
        isNotThere("48,210", "2468", "Avl bal")
        tap("More")
        await("Search in this chat")
        tap("Search in this chat")
        type("Avl")
        await("No match")
        graph.lock.unlock(LockScope.MONEY)
        await("1 of 1")
    }

    // ---- The parcel

    private fun order(name: String, message: Message, spec: DesignSpec = Light) {
        page(message, spec)
        await("Order number")
        shoot(name)
    }
    @Test fun orderLight() = order("parcel_order", parcel(tracking = "SX8841207IN"))
    @Test fun orderDark() = order("parcel_order_dark", parcel(tracking = "SX8841207IN"), Dark)
    @Test fun orderBig() = order("parcel_order_big", parcel(tracking = "SX8841207IN"), Big)

    @Test fun bothNumbersAreCopiedAlone() {
        page(parcel(tracking = "SX8841207IN"))
        await("Order number")
        isThere("₹1,249", "Amount")
        tap("Order number", part = true)
        assertEquals("OD-55120-7", clip())
        tap("Tracking number", part = true)
        assertEquals("SX8841207IN", clip())
    }

    @Test fun onlyTheNumberOfTheShop() {
        page(parcel())
        await("Order number")
        isNotThere("Track")
    }

    @Test fun withoutTheNewFactsNothingIsAdded() {
        page(parcel(order = null, tracking = "SX8841207IN", amount = null))
        await("Tracking number")
        isNotThere("Order number", "Amount")
    }

    @Test fun theAmountOfAnOrderIsNoPayment() {
        page(parcel(), graph = locked())
        await("₹1,249")
    }

    @Test fun theAmountOfAnOrderHidesWithTheOthers() {
        page(parcel(), graph = graph(hidden))
        await("Order number")
        isNotThere("1,249")
        tap("Amount", part = true)
        await("₹1,249")
    }
}
