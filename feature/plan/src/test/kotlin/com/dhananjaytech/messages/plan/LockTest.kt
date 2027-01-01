package com.dhananjaytech.messages.plan

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.fake.FakeData
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockScope.CHOSEN_CHATS
import com.dhananjaytech.messages.model.settings.LockScope.MONEY
import com.dhananjaytech.messages.model.settings.LockScope.WHOLE_APP
import com.dhananjaytech.messages.model.settings.LockSettings
import com.dhananjaytech.messages.plan.common.Load
import com.dhananjaytech.messages.plan.money.MoneyModel
import com.dhananjaytech.messages.plan.money.MoneyUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/** While Money is locked no page of this module gives a figure away, whatever other lock is on or open. */
@Config(qualifiers = "en-rIN-w390dp-h1500dp-xhdpi")
class LockTest : Stage() {
    /** A page, a text that is there with and without the lock, and its figures. */
    private class Case(val name: String, val ready: String, val figures: List<String>)

    private val cases = listOf(
        Case("reminders", "Tata Power", listOf("18,044", "2,084", "14,320", "716", "1,640")),
        Case("edit", "Save", listOf("2084")),
        Case("money", "Money", listOf("1,73,144", "14,320", "1,856", "640")),
        Case("account", "HDFC Bank", listOf("1,73,144", "1,856")),
        Case("unread", "Not recognised", listOf("640")),
    )

    /** Closed from the start, as the real locks are. */
    private fun locked(vararg parts: LockScope, seconds: Int = 0): LockedGraph =
        LockedGraph(graph(AppSettings(startDone = true, lock = parts.fold(LockSettings(afterSeconds = seconds)) { all, part -> all.with(part, true) })))

    @Composable
    private fun Case.Page(graph: AppGraph) = when (name) {
        "reminders" -> RemindersScreen(graph, reminders, contentPadding = bars)
        "edit" -> ReminderEditScreen(graph, {}, reminderId = ReminderId("r1"))
        "money" -> MoneyScreen(graph, money, contentPadding = bars)
        "account" -> AccountScreen(graph, FakeData.accounts.first().id, {}, {})
        else -> NotRecognisedScreen(graph, {}, {})
    }

    private fun Case.shown() = spoken().let { said -> figures.filter { it in said } }

    private fun check(vararg parts: LockScope) {
        val graph = locked(*parts)
        var page by mutableStateOf(cases.first())
        show { page.Page(graph) }
        fun look(covered: Boolean, step: String) = cases.forEach { case ->
            rule.runOnUiThread { page = case }
            if (covered) {
                await(if (case.name in listOf("reminders", "edit")) case.ready else "Unlock Money")
                rule.waitForIdle()
                assertEquals("$step: ${case.name}", emptyList<String>(), case.shown())
            } else {
                rule.waitUntil(10_000) { case.shown() == case.figures }
            }
        }
        val money = MONEY in parts
        look(money, "locked")
        graph.lock.unlock(WHOLE_APP)
        graph.lock.unlock(CHOSEN_CHATS)
        look(money, "the other locks are open")
        graph.lock.unlock(MONEY)
        look(false, "open")
        graph.lock.lockNow()
        look(money, "locked again")
    }

    @Test fun wholeApp() = check(WHOLE_APP)
    @Test fun moneyAlone() = check(MONEY)
    @Test fun chosenChats() = check(CHOSEN_CHATS)
    @Test fun wholeAppAndMoney() = check(WHOLE_APP, MONEY)
    @Test fun moneyAndChosenChats() = check(MONEY, CHOSEN_CHATS)
    @Test fun wholeAppAndChosenChats() = check(WHOLE_APP, CHOSEN_CHATS)
    @Test fun allThree() = check(WHOLE_APP, MONEY, CHOSEN_CHATS)

    // ---- One switch per part

    @Test fun eachSwitchMovesOnlyItsPart() {
        val graph = LockedGraph(graph())
        val page = cases[2]
        show { page.Page(graph) }
        fun switch(part: LockScope, on: Boolean) = runBlocking { graph.settings.update { it.copy(lock = it.lock.with(part, on)) } }
        fun open(step: String) { await("₹1,73,144"); rule.waitForIdle(); assertEquals(step, page.figures, page.shown()) }
        fun closed(step: String) { await("Unlock Money"); rule.waitForIdle(); assertEquals(step, emptyList<String>(), page.shown()) }
        open("no lock")
        switch(WHOLE_APP, true); switch(CHOSEN_CHATS, true)
        open("the other two are on")
        switch(MONEY, true)
        closed("Money closes at once, with the user on the page")
        switch(WHOLE_APP, false)
        closed("without the lock of the app")
        graph.lock.unlock(CHOSEN_CHATS)
        closed("the chats are open")
        graph.lock.unlock(MONEY)
        open("opened")
        switch(CHOSEN_CHATS, false); switch(WHOLE_APP, true)
        open("still open")
        graph.lock.lockNow()
        closed("closed again")
        switch(MONEY, false)
        open("switched off, although the app's lock is on")
    }

    // ---- The first frame after the app comes back

    /** Money is open, [away] seconds pass outside of the app, and then one single frame is made. */
    private fun comeBack(case: Case, seconds: Int, away: Int, vararg parts: LockScope = arrayOf(MONEY), spec: DesignSpec = Moving, before: () -> Unit = {}, look: (List<String>) -> Unit) {
        val graph = locked(*parts, seconds = seconds)
        rule.activity.application.registerActivityLifecycleCallbacks(graph.lock.watch)
        parts.forEach(graph.lock::unlock)
        show(spec) { case.Page(graph) }
        rule.waitUntil(10_000) { case.shown() == case.figures }
        before()
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        val phone = rule.activityRule.scenario
        phone.moveToState(Lifecycle.State.CREATED)
        graph.lock.uptime += away * 1000L
        phone.moveToState(Lifecycle.State.RESUMED)
        rule.mainClock.advanceTimeByFrame()
        look(case.shown())
        rule.activity.application.unregisterActivityLifecycleCallbacks(graph.lock.watch)
    }

    private fun closedInTheFirstFrame(name: String) = comeBack(cases.first { it.name == name }, seconds = 60, away = 60) { assertEquals(emptyList<String>(), it) }

    @Test fun firstFrameOfReminders() = closedInTheFirstFrame("reminders")
    @Test fun firstFrameOfTheForm() = closedInTheFirstFrame("edit")
    @Test fun firstFrameOfMoney() = closedInTheFirstFrame("money")
    @Test fun firstFrameOfAnAccount() = closedInTheFirstFrame("account")
    @Test fun firstFrameOfNotRecognised() = closedInTheFirstFrame("unread")
    @Test fun firstFrameWithAllThreeLocks() = comeBack(cases[2], 0, 0, WHOLE_APP, MONEY, CHOSEN_CHATS) { assertEquals(emptyList<String>(), it) }

    /** The sheet is a window of its own. */
    @Test fun firstFrameWithASheetOverThePage() = comeBack(cases[4], 60, 60, before = { rule.onNodeWithText("Fix").performClick(); await("Direction") }) {
        assertEquals(emptyList<String>(), it)
        assertFalse("Direction" in spoken())
    }

    @Test fun aShortAbsenceKeepsMoneyOpen() = comeBack(cases[2], 60, 59) { assertEquals(cases[2].figures, it) }

    /** The real lock empties the lists. That must not look like "no money" after it opens. */
    @Test fun noEmptyPageAfterOpening() {
        val graph = locked(MONEY)
        graph.lock.unlock(MONEY)
        val seen = mutableListOf<Load<MoneyUi>>()
        show { cases[0].Page(graph) }
        val model = MoneyModel(graph)
        val job = CoroutineScope(Dispatchers.Main.immediate).launch { model.state.collect { seen += it } }
        // The answers come through the main thread, which runs only while the rule waits for it.
        fun last(): Load<MoneyUi>? { rule.waitForIdle(); return seen.lastOrNull() }
        rule.waitUntil(10_000) { (last() as? Load.Ready)?.value?.accounts?.isNotEmpty() == true }
        graph.lock.lockNow()
        rule.waitUntil(10_000) { last() == Load.Loading }
        seen.clear()
        graph.lock.unlock(MONEY)
        rule.waitUntil(10_000) { last() is Load.Ready }
        job.cancel()
        assertTrue(seen.filterIsInstance<Load.Ready<MoneyUi>>().none { it.value.empty || it.value.accounts.isEmpty() })
    }

    /** The phone of the test has no PIN, so its check passes at once. */
    @Test fun toPayOpensMoneyOnly() {
        val graph = locked(WHOLE_APP, MONEY, CHOSEN_CHATS)
        show(waitFor = "Tata Power", tab = 1) { RemindersScreen(graph, reminders, contentPadding = bars) }
        shoot("reminders_locked")
        rule.onNodeWithText("To pay").performClick()
        await("₹18,044")
        assertTrue(graph.lock.unlocked(MONEY).value)
        assertFalse(graph.lock.unlocked(WHOLE_APP).value || graph.lock.unlocked(CHOSEN_CHATS).value)
    }

    @Test fun finishedRemindersAreCoveredToo() {
        val graph = locked(MONEY)
        show(waitFor = "Done 1", tab = 1) { RemindersScreen(graph, reminders, contentPadding = bars) }
        rule.onNodeWithText("Done 1").performClick()
        await("Paid 23 Dec")
        assertFalse("799" in spoken())
        graph.lock.unlock(MONEY)
        rule.waitUntil(10_000) { "799" in spoken() }
    }

    @Test fun theCoveredAmountOpensInTheSheet() {
        val graph = locked(MONEY)
        show(waitFor = "Tata Power", tab = 1) { RemindersScreen(graph, reminders, contentPadding = bars) }
        rule.onNodeWithText("Tata Power").performClick()
        await("Save")
        shoot("edit_locked")
        rule.onNodeWithContentDescription("Unlock Money").performClick()
        rule.waitUntil(10_000) { "2084" in spoken() }
    }
}
