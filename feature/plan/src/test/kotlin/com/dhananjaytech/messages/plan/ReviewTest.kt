package com.dhananjaytech.messages.plan

import android.database.sqlite.SQLiteFullException
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import com.dhananjaytech.messages.design.phone.LocalOwnerCheck
import com.dhananjaytech.messages.design.phone.OwnerCheck
import com.dhananjaytech.messages.fake.FakeData
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Detail.Transaction.Status
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.AccountId
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MoneyRepository
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderRepository
import com.dhananjaytech.messages.model.SettingsRepository
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.plan.money.lowBalance
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

private const val FULL = "The phone is full, so nothing was changed"

/** What review 3 asked for. */
@Config(qualifiers = "en-rIN-w390dp-h1500dp-xhdpi")
class ReviewTest : Stage() {
    private fun dec(day: Int, hour: Int = 0, minute: Int = 0) = FakeData.dec(day, hour, minute)
    private fun fake(id: String) = FakeData.reminders.first { it.id.value == id }
    private fun AppGraph.get(id: String): Reminder? = runBlocking { reminders.reminder(ReminderId(id)).first() }
    private fun describe(text: String) = rule.onNodeWithContentDescription(text)
    private fun openReminders(graph: AppGraph = graph(), waitFor: String = "Desk lamp") = graph.also { show(waitFor = waitFor, tab = 1) { RemindersScreen(it, reminders, contentPadding = bars) } }
    private fun openMoney(graph: AppGraph = graph(), waitFor: String = "HDFC Bank") = graph.also { show(waitFor = waitFor, tab = 2) { MoneyScreen(it, money, contentPadding = bars) } }
    private fun hold(text: String) = rule.onNodeWithText(text).performTouchInput { longClick(Offset(20f, 20f)) }

    // The phone is full.

    private fun full(graph: AppGraph): AppGraph = object : AppGraph by graph {
        override val settings = object : SettingsRepository by graph.settings {
            override suspend fun update(change: (AppSettings) -> AppSettings) = throw IOException("No space left on device")
        }
        override val reminders = object : ReminderRepository by graph.reminders {
            override suspend fun setDone(id: ReminderId, done: Boolean) = throw SQLiteFullException("database or disk is full")
            override suspend fun save(reminder: Reminder): ReminderId = throw SQLiteFullException("database or disk is full")
        }
        override val money = object : MoneyRepository by graph.money {
            override suspend fun correct(messageId: MessageId, correction: Correction, remember: Boolean) = throw SQLiteFullException("database or disk is full")
        }
    }

    @Test fun aFullPhoneDoesNotPayABill() {
        val graph = graph()
        openReminders(full(graph))
        describe("Mark Tata Power as paid").performClick()
        await(FULL)
        shoot("phone_full")
        assertFalse(graph.get("r1")!!.done)
        describe("Mark Tata Power as paid").assertIsDisplayed()
    }

    @Test fun aFullPhoneKeepsTheEditSheetOpen() {
        openReminders(full(graph()))
        rule.onNodeWithText("Tata Power").performClick()
        await("Save")
        describe("Amount").performTextReplacement("99")
        rule.onNodeWithText("Save").performClick()
        await(FULL)
        rule.onNodeWithText("Save").assertIsDisplayed()
    }

    @Test fun aFullPhoneHidesNoAmounts() {
        openMoney(full(graph()))
        describe("Hide amounts").performClick()
        await(FULL)
        rule.onNodeWithText("₹1,73,144").assertIsDisplayed()
    }

    // The lock on Money.

    private fun lockedMoney(ready: Boolean, answer: Boolean): List<String> {
        val asked = mutableListOf<String>()
        val check = object : OwnerCheck {
            override val ready = ready
            override fun ask(title: String, onResult: (passed: Boolean) -> Unit) { asked += title; onResult(answer) }
        }
        val graph = graph(AppSettings(startDone = true).let { it.copy(lock = it.lock.copy(scope = LockScope.MONEY)) })
        graph.lock.lockNow()
        show(tab = 2) { CompositionLocalProvider(LocalOwnerCheck provides check) { MoneyScreen(graph, money, contentPadding = bars) } }
        await(if (ready && answer) "HDFC Bank" else "Unlock Money")
        rule.waitForIdle()
        return asked
    }

    @Test fun moneyAsksByItself() = assertEquals(listOf("Unlock Money"), lockedMoney(ready = true, answer = true))
    @Test fun moneyAsksOnlyOnce() = assertEquals(listOf("Unlock Money"), lockedMoney(ready = true, answer = false))
    @Test fun withoutAScreenLockMoneyWaitsForATap() = assertEquals(emptyList<String>(), lockedMoney(ready = false, answer = true))

    // Reminders.

    @Test fun aLongPressOpensTheMenu() {
        val graph = openReminders()
        hold("Desk lamp")
        await("Snooze until tomorrow")
        shoot("menu_parcel")
        rule.onNodeWithText("Send to…").performClick()
        rule.waitForIdle()
        assertEquals(listOf<Any>("Desk lamp\nFri, 25 Dec, by 7 PM\nDelivery code 6071"), opened)
        hold("Desk lamp")
        await("Snooze until tomorrow")
        rule.onNodeWithText("Snooze until tomorrow").performClick()
        await("Snoozed until tomorrow, 9:00 AM")
        assertEquals(dec(26, 9), graph.get("r6")!!.snoozedUntil)
        hold("Desk lamp")
        await("Ignore")
        rule.onNodeWithText("Ignore").performClick()
        awaitGone("Desk lamp")
        assertNull(graph.get("r6"))
    }

    @Test fun aTicketCanBeSentWithoutItsPnr() {
        openReminders()
        val name = (fake("r3").detail as Detail.Trip).name!!
        hold(name)
        await("Send my ticket")
        shoot("menu_ticket")
        rule.onNodeWithText("Send my ticket").performClick()
        rule.waitForIdle()
        assertEquals("Deccan Queen 12124\nPune to Mumbai CSMT\nSat, 26 Dec, 7:15 AM\nCoach C2, Seat 41", opened.single())
    }

    @Test fun withoutAWayToSendNothingIsOffered() {
        val graph = graph()
        show(waitFor = "Desk lamp", tab = 1) { RemindersScreen(graph, RemindersNav({}, {}), contentPadding = bars) }
        hold("Desk lamp")
        await("Open message")
        rule.onNodeWithText("Send to…").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "en-rIN-w390dp-h844dp-xhdpi") fun aLongPressShowsTheCodeLarge() {
        openReminders()
        describe("Copy delivery code 6 0 7 1").performTouchInput { longClick() }
        await("Delivery code 6 0 7 1")
        shoot("code_large")
        assertFalse("the long press does not copy as well", "Copied" in spoken())
        describe("Delivery code 6 0 7 1").performTouchInput { click() }
        rule.waitForIdle()
        describe("Copy delivery code 6 0 7 1").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "en-rIN-w390dp-h640dp-xhdpi") fun theSumLeadsToTheFirstBill() {
        openReminders()
        rule.onNodeWithText("3 bills to pay").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Tata Power").assertIsDisplayed()
        describe("Mark Tata Power as paid").assertIsDisplayed()
    }

    @Test fun aNameFromAMessageCanBeCorrected() {
        val graph = openReminders()
        rule.onNodeWithText("Tata Power").performClick()
        await("Save")
        describe("Title").performTextReplacement("Electricity at home")
        rule.onNodeWithText("Save").performClick()
        await("Electricity at home")
        assertEquals("Electricity at home", graph.get("r1")!!.title)
    }

    // Money.

    @Test fun theRowToPayOpensReminders() {
        openMoney()
        rule.onNodeWithText("To pay").performClick()
        assertEquals(listOf<Any>("reminders"), opened)
        assertTrue("₹18,044" in spoken())
    }

    @Test fun billsInOtherMoneyAreShownToo() {
        openMoney(graph().with(open = listOf(fake("r1").copy(amount = Money(50_000)), fake("r1").copy(id = ReminderId("us"), amount = Money(1_000, "USD")))))
        rule.onNodeWithText("To pay").assertIsDisplayed()
        assertTrue(spoken().let { "₹500" in it && "$10" in it })
    }

    @Test fun nothingToPayNeedsNoRow() {
        openMoney(graph().with(open = listOf(fake("r6"))))
        rule.onNodeWithText("To pay").assertDoesNotExist()
    }

    private val first = FakeData.entries.first()

    @Test fun anUnsureDirectionIsAsked() {
        val base = graph().with(entries = listOf(first.copy(directionSure = false)))
        var fixes = listOf<Correction>()
        val graph = object : AppGraph by base {
            override val money = object : MoneyRepository by base.money {
                override suspend fun correct(messageId: MessageId, correction: Correction, remember: Boolean) { fixes = fixes + correction }
            }
        }
        openMoney(graph, "DMart")
        shoot("money_unsure")
        assertFalse("−₹1,856" in spoken() || "+₹1,856" in spoken())
        describe("Received ₹1,856").performClick()
        describe("Paid ₹1,856").performClick()
        rule.waitForIdle()
        assertEquals(listOf(Correction(incoming = true), Correction(incoming = false)), fixes)
    }

    @Test fun aFailedPaymentHasNoSign() {
        openMoney(graph().with(entries = listOf(first.copy(status = Status.FAILED, counterparty = "groceries"))), "Savings accounts")
        shoot("money_failed")
        assertFalse("−₹1,856" in spoken())
        await("Failed")
    }

    private fun correctDMart(graph: AppGraph) {
        openMoney(graph, "DMart")
        describe("Change category of DMart, now Groceries").performClick()
        await("Correct the details")
        rule.onNodeWithText("Correct the details").performClick()
        await("Direction")
    }

    @Test fun aNewNameIsRemembered() {
        val graph = graph()
        correctDMart(graph)
        assertFalse("Remember for DMart" in spoken())
        describe("Name").performTextReplacement("Avenue Supermarts")
        await("Remember for DMart")
        shoot("correct_remember")
        rule.onNodeWithText("Save").performClick()
        await("Avenue Supermarts")
        assertEquals("Avenue Supermarts", runBlocking { graph.money.corrections.first() }.single().correction.counterparty)
    }

    @Test fun theSignIsThatOfThePayment() {
        correctDMart(graph().with(entries = listOf(first.copy(amount = Money(4200, "USD")))))
        assertTrue(rule.onAllNodes(hasText("$")).fetchSemanticsNodes().isNotEmpty())
    }

    // Too little money for tomorrow's payment.

    private val hdfc = FakeData.accounts.first()
    private val low = hdfc.copy(balance = Money(312000), asOf = dec(24, 10))
    private val emi = first.copy(messageId = MessageId("emi"), amount = Money(845000), counterparty = "EMI", at = dec(26), status = Status.UPCOMING)
    private fun warn(account: com.dhananjaytech.messages.model.MoneyAccount = low, vararg entries: com.dhananjaytech.messages.model.MoneyEntry = arrayOf(emi)) =
        lowBalance(listOf(account), entries.toList(), LocalDate.of(2026, 12, 25), ZoneId.of(FakeData.ZONE))

    @Test fun warnsBeforeTheEmi() {
        openMoney(graph().with(accounts = listOf(low), entries = listOf(emi)), "EMI ₹8,450 tomorrow. HDFC Bank had ₹3,120 on 24 Dec.")
        shoot("money_low")
        rule.onNodeWithText("EMI ₹8,450 tomorrow", substring = true).performClick()
        assertEquals(listOf<Any>(MessageId("emi")), opened)
    }

    /** The page shows twenty payments. The one that changed the balance can be further down. */
    @Test fun aPaymentBelowTheEndOfThePageStillCounts() {
        val others = List(25) { first.copy(messageId = MessageId("other$it"), accountId = AccountId("another"), at = dec(25, 9, it)) }
        openMoney(graph().with(accounts = listOf(low), entries = others + emi), "EMI ₹8,450 tomorrow. HDFC Bank had ₹3,120 on 24 Dec.")
        rule.onNodeWithText("EMI ₹8,450 tomorrow", substring = true).assertIsDisplayed()
    }

    @Test fun aPaymentBelowTheEndOfThePageEndsTheWarning() {
        val others = List(25) { first.copy(messageId = MessageId("other$it"), accountId = AccountId("another"), at = dec(25, 9, it)) }
        openMoney(graph().with(accounts = listOf(low), entries = others + emi + first.copy(at = dec(24, 11))), "HDFC Bank")
        rule.waitForIdle()
        assertFalse("EMI ₹8,450 tomorrow" in spoken())
    }

    @Test fun warnsOnlyWhenBothNumbersAreCertain() {
        assertNotNull(warn())
        assertNull("enough money", warn(low.copy(balance = Money(900000))))
        assertNull("no balance", warn(low.copy(balance = null)))
        assertNull("an old balance", warn(low.copy(asOf = dec(10))))
        assertNull("another currency", warn(low.copy(balance = Money(100, "USD"))))
        assertNull("money moved since", warn(low, emi, first.copy(at = dec(25, 9))))
        assertNull("not this week", warn(low, emi.copy(at = dec(28))))
        assertNull("money that comes in", warn(low, emi.copy(incoming = true)))
        assertNull("not sure", warn(low, emi.copy(directionSure = false)))
        assertNull("it is done", warn(low, emi.copy(status = Status.DONE)))
    }

    @Test fun hiddenAmountsStayOutOfTheWarning() {
        val hidden = AppSettings(startDone = true).let { it.copy(money = it.money.copy(hideAmounts = true)) }
        openMoney(graph(hidden).with(accounts = listOf(low), entries = listOf(emi)), "Show amounts")
        listOf("8,450", "3,120").forEach { assertFalse(it, it in spoken()) }
    }
}
