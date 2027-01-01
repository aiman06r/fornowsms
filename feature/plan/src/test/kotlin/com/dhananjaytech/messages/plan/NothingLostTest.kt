package com.dhananjaytech.messages.plan

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.dhananjaytech.messages.fake.FakeData
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.AccountId
import com.dhananjaytech.messages.model.AccountKind
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.MoneyAccount
import com.dhananjaytech.messages.model.MoneyRepository
import com.dhananjaytech.messages.model.NotRecognised
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderAlert
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.ReminderRepository
import com.dhananjaytech.messages.model.Repeat
import com.dhananjaytech.messages.model.SimFilter
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.SimSettings
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.plan.money.CardDue
import com.dhananjaytech.messages.plan.money.dues
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

private const val TALL = "en-rIN-w390dp-h1500dp-xhdpi"

/** Faults of the Money and Reminders pages that lost something of the user, or said something that is not so. */
class NothingLostTest : Stage() {
    private fun describe(text: String) = rule.onNodeWithContentDescription(text)
    private fun AppGraph.reminder(id: String): Reminder = runBlocking { reminders.reminder(ReminderId(id)).first() }!!

    // ---- Two banks, one card number

    private fun card(id: String) = MoneyAccount(AccountId(id), id, AccountKind.CREDIT_CARD, "7702", due = Money(500_00), asOf = time(10))
    private fun bill(id: String, day: Int, account: String? = null, paid: Boolean = false) = Reminder(
        ReminderId(id), ReminderKind.CARD, id, time(day), done = paid, doneAt = if (paid) time(12) else null,
        detail = Detail.Bill(id, Money(500_00), Money(50_00), time(day), "7702", "bills"), accountId = account?.let(::AccountId),
    )

    @Test fun payingOneCardLeavesTheOtherBanksCardUnpaid() {
        val cards = listOf(card("a:7702"), card("b:7702"))
        val found = dues(cards, listOf(bill("one", 20, "a:7702", paid = true), bill("two", 28, "b:7702")))
        assertEquals(CardDue(null, true), found[AccountId("a:7702")])
        assertEquals(CardDue(time(28), false), found[AccountId("b:7702")])
    }

    @Test fun aBillThatNamesNoCardBelongsToTheOnlyOneWithItsNumber() {
        assertEquals(CardDue(null, true), dues(listOf(card("a:7702")), listOf(bill("one", 20, paid = true)))[AccountId("a:7702")])
        assertEquals("nobody knows which", emptyMap<AccountId, CardDue>(), dues(listOf(card("a:7702"), card("b:7702")), listOf(bill("one", 20, paid = true))))
        // "XX702" and "XX7702" of one bank are one card.
        val both = card("a:7702").copy(also = setOf(AccountId("a:702")))
        assertEquals(CardDue(time(28), false), dues(listOf(both, card("b:7702")), listOf(bill("one", 28, "a:702")))[both.id])
    }

    /** The older bill was paid after the new statement came. That one is still open, as the user said. */
    @Test fun anOlderPaidBillDoesNotPayTheNewStatement() {
        val older = bill("one", 20, "a:7702", paid = true).copy(byApp = true)
        val newer = bill("two", 28, "a:7702").copy(byApp = true, doneByHand = true)
        assertEquals(CardDue(time(28), false), dues(listOf(card("a:7702")), listOf(older, newer))[AccountId("a:7702")])
        // The next round of a paid bill is no statement.
        assertEquals(CardDue(null, true), dues(listOf(card("a:7702")), listOf(older, newer.copy(byApp = false)))[AccountId("a:7702")])
    }

    // ---- "Always" on the category that is chosen already

    @Test fun alwaysCanBeAddedToTheChosenCategory() {
        val graph = graph()
        show(waitFor = "DMart", tab = 2) { MoneyScreen(graph, money, contentPadding = bars) }
        describe("Change category of DMart, now Groceries").performClick()
        await("Always for DMart")
        rule.onNodeWithText("Always for DMart").performClick()
        rule.onAllNodes(hasText("Groceries")).onLast().performClick()
        rule.waitForIdle()
        assertEquals("groceries", runBlocking { graph.money.corrections.first() }.single().correction.spendCategory)
    }

    // ---- "1 hour" counts from the tap

    @Test @Config(qualifiers = TALL) fun anHourIsAnHourFromNow() {
        val graph = graph()
        show(waitFor = "Tata Power", tab = 1) { RemindersScreen(graph, reminders, contentPadding = bars) }
        rule.onNodeWithText("Tata Power").performClick()
        await("Save")
        graph.clock.time += 45 * 60_000
        rule.onNodeWithText("1 hour").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("1 hour").assertIsOn()
        rule.onNodeWithText("Save").performClick()
        awaitGone("Save")
        assertEquals(FakeData.NOW + 105 * 60_000, graph.reminder("r1").snoozedUntil)
    }

    // ---- The SIM filter

    @Test fun seeAllKeepsTheChosenSim() {
        val real = graph(AppSettings(startDone = true, sims = SimSettings(filter = SimFilter.One(FakeData.JIO))))
        fun one(id: String, sim: SimId) = NotRecognised(sms(id, "Alert $id", time(22)).copy(simId = sim), "Co-op Bank")
        val list = listOf(one("first", FakeData.JIO), one("second", FakeData.JIO), one("third", FakeData.AIRTEL))
        val graph = object : AppGraph by real {
            override val money = object : MoneyRepository by real.money { override val notRecognised: Flow<List<NotRecognised>> = flowOf(list) }
        }
        show(waitFor = "Alert first") { NotRecognisedScreen(graph, {}, {}) }
        assertTrue("Alert second" in spoken())
        assertFalse("Alert third" in spoken())
    }

    // ---- The SMS behind a reminder

    @Test @Config(qualifiers = TALL) fun whatWasTypedIsThereAfterALookAtTheSms() {
        val graph = graph()
        var page by mutableStateOf("list")
        val nav = RemindersNav({}, { page = "message" }, {})
        show(waitFor = "Tata Power", tab = 1) {
            val pages = rememberSaveableStateHolder()
            pages.SaveableStateProvider(page) { if (page == "list") RemindersScreen(graph, nav, contentPadding = bars) else Box(Modifier) }
        }
        rule.onNodeWithText("Tata Power").performClick()
        await("Save")
        describe("Title").performTextReplacement("Electricity of the shop")
        rule.onNode(hasText("3310", substring = true) and hasClickAction()).performClick()
        rule.waitUntil(10_000) { page == "message" }
        rule.waitForIdle()
        page = "list"
        await("Electricity of the shop")
        rule.onNodeWithText("Save").performClick()
        awaitGone("Save")
        assertEquals("Electricity of the shop", graph.reminder("r1").title)
    }

    /** The user changed the title only. What the page of the SMS corrected meanwhile stays. */
    @Test @Config(qualifiers = TALL) fun whatWasCorrectedAtTheSmsStays() {
        val graph = graph()
        var page by mutableStateOf("list")
        val nav = RemindersNav({}, { page = "message" }, {})
        show(waitFor = "Tata Power", tab = 1) {
            val pages = rememberSaveableStateHolder()
            pages.SaveableStateProvider(page) { if (page == "list") RemindersScreen(graph, nav, contentPadding = bars) else Box(Modifier) }
        }
        rule.onNodeWithText("Tata Power").performClick()
        await("Save")
        describe("Title").performTextReplacement("Electricity of the shop")
        rule.onNode(hasText("3310", substring = true) and hasClickAction()).performClick()
        rule.waitUntil(10_000) { page == "message" }
        rule.waitForIdle()
        val corrected = graph.reminder("r1").copy(amount = Money(700_00), at = time(30), repeat = Repeat.YEARLY, alerts = listOf(ReminderAlert(2, 600)))
        runBlocking { graph.reminders.save(corrected) }
        page = "list"
        await("Electricity of the shop")
        rule.onNodeWithText("Save").performClick()
        awaitGone("Save")
        assertEquals(corrected.copy(title = "Electricity of the shop", edited = true), graph.reminder("r1"))
    }

    /** Then nothing would be lost, and the message page may have changed the reminder. */
    @Test @Config(qualifiers = TALL) fun anUntouchedFormDoesNotComeBack() {
        val graph = graph()
        var page by mutableStateOf("list")
        val nav = RemindersNav({}, { page = "message" }, {})
        show(waitFor = "Tata Power", tab = 1) {
            val pages = rememberSaveableStateHolder()
            pages.SaveableStateProvider(page) { if (page == "list") RemindersScreen(graph, nav, contentPadding = bars) else Box(Modifier) }
        }
        rule.onNodeWithText("Tata Power").performClick()
        await("Save")
        rule.onNode(hasText("3310", substring = true) and hasClickAction()).performClick()
        rule.waitUntil(10_000) { page == "message" }
        rule.waitForIdle()
        page = "list"
        await("Tata Power")
        rule.waitForIdle()
        rule.onNodeWithText("Save").assertDoesNotExist()
    }

    // ---- Nothing goes on behind a finished card

    @Test @Config(qualifiers = TALL) fun aFinishedCardIsNoLongerWatched() {
        val real = graph()
        val watched = AtomicInteger()
        val began = AtomicInteger()
        val graph = object : AppGraph by real {
            override val reminders = object : ReminderRepository by real.reminders {
                override fun reminder(id: ReminderId): Flow<Reminder?> = real.reminders.reminder(id).onStart { began.incrementAndGet(); watched.incrementAndGet() }.onCompletion { watched.decrementAndGet() }
                override fun reminders(filter: ReminderFilter) = real.reminders.reminders(filter)
            }
        }
        show(Moving, "Tata Power", tab = 1) { RemindersScreen(graph, reminders, contentPadding = bars) }
        describe("Mark Tata Power as paid").performClick()
        await("Done 2")
        rule.waitForIdle()
        describe("Mark as delivered, Desk lamp").performClick()
        await("Done 3")
        rule.waitForIdle()
        rule.waitUntil(10_000) { began.get() == 2 }
        rule.waitUntil(10_000) { watched.get() == 0 }
    }
}
