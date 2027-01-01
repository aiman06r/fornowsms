package com.dhananjaytech.messages.plan

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.glass.glassBarTop
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.fake.FakeData
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.AccountId
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.MoneyAccount
import com.dhananjaytech.messages.model.MoneyEntry
import com.dhananjaytech.messages.model.MoneyRepository
import com.dhananjaytech.messages.model.NotRecognised
import com.dhananjaytech.messages.model.SimFilter
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.SimSettings
import com.dhananjaytech.messages.plan.money.matches
import com.dhananjaytech.messages.testing.intoView
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

private const val TALL = "en-rIN-w390dp-h1500dp-xhdpi"
private const val NARROW = "en-rIN-w320dp-h640dp-xhdpi"

@Config(qualifiers = TALL)
class MoneyTest : Stage() {
    private fun open(graph: AppGraph = graph(), spec: DesignSpec = Light, waitFor: String = "HDFC Bank") = graph.also { show(spec, waitFor, tab = 2) { MoneyScreen(it, money, contentPadding = bars) } }
    private fun describe(text: String) = rule.onNodeWithContentDescription(text)
    private fun AppGraph.entry(id: String): MoneyEntry? = runBlocking { money.entry(message(id)).first() }

    @Test fun completedPaymentsSayWhichWayTheMoneyWent() {
        open()
        assertEquals("Paid", rule.onNodeWithText("−₹1,856").fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        assertEquals("Received", rule.onNodeWithText("+₹92,500").fetchSemanticsNode().config[SemanticsProperties.StateDescription])
    }

    @Test fun hidingLeavesNoFigureAnywhere() {
        val graph = open()
        assertTrue("1,73,144" in spoken())
        describe("Hide amounts").performClick()
        await("Show amounts")
        val said = spoken()
        listOf("1,73,144", "1,18,240", "14,320", "1,50,000", "1,856", "92,500", "640").forEach { assertTrue("$it is still there", it !in said) }
        assertTrue(graph.settings.settings.value.money.hideAmounts)
        describe("Show amounts").performClick()
        await("₹1,73,144")
    }

    @Test fun lockShowsNothingBeforeTheCheck() {
        val graph = graph(AppSettings(startDone = true).let { it.copy(lock = it.lock.copy(scope = LockScope.MONEY)) })
        graph.lock.lockNow()
        open(graph, waitFor = "Unlock Money")
        assertTrue("HDFC" !in spoken())
        // The test phone has no screen lock, so there is nothing to check against.
        rule.onNodeWithText("Unlock Money").performClick()
        await("₹1,73,144")
        graph.lock.lockNow()
        awaitGone("₹1,73,144")
    }

    @Test fun simSwitchFiltersAndIsRemembered() {
        val graph = open()
        rule.onNodeWithText("Work").performClick()
        awaitGone("HDFC Bank")
        awaitGone("DMart")
        rule.onNodeWithText("ICICI Bank").assertExists()
        rule.onNodeWithText("+₹92,500").assertExists()
        assertEquals(SimFilter.One(FakeData.JIO), graph.settings.settings.value.sims.filter)
    }

    @Test fun changesTheCategory() {
        val graph = open()
        describe("Change category of DMart, now Groceries").performClick()
        await("Always for DMart")
        rule.onNodeWithText("Always for DMart").performClick()
        rule.onNodeWithText("Shopping").performClick()
        await("Change category of DMart, now Shopping")
        assertEquals("shopping", graph.entry("m3")!!.spendCategory)
        assertEquals(1, runBlocking { graph.money.corrections.first() }.size)
    }

    @Test fun correctsTheDetails() {
        val graph = open(spec = Moving)
        describe("Change category of DMart, now Groceries").performClick()
        await("Correct the details")
        rule.onNodeWithText("Correct the details").performClick()
        await("Direction")
        shoot("correct")
        describe("Amount").performTextReplacement("")
        rule.onNodeWithText("Save").assertIsNotEnabled()
        describe("Amount").performTextReplacement("1900")
        rule.onNodeWithText("Received").performClick()
        rule.onNodeWithText("Save").performClick()
        await("+₹1,900")
        assertEquals(Money(190000), graph.entry("m3")!!.amount)
        undo(graph)
        await("−₹1,856")
    }

    @Test fun aPaymentWithoutATimeShowsTheDayOnly() {
        val graph = graph()
        runBlocking { graph.money.correct(message("m3"), com.dhananjaytech.messages.model.Correction(at = FakeData.dec(25)), false) }
        open(graph)
        await("Groceries")
        assertTrue("12:00" !in spoken())
    }

    @Test fun oneTapAnswersTheObviousMessage() {
        val graph = open()
        rule.onNodeWithText("Yes, paid ₹640").performClick()
        awaitGone("Not recognised")
        assertEquals(Money(64000), graph.entry("x3")!!.amount)
        undo(graph)
        await("Not recognised")
        assertEquals(null, graph.entry("x3"))
    }

    /** The answer keeps all its words and the other two buttons stay, also in large text. */
    private fun answers(name: String, spec: DesignSpec, body: String, answer: String) {
        val fake = graph()
        val item = runBlocking { fake.money.notRecognised.first() }.first().let { it.copy(message = it.message.copy(body = body)) }
        val graph = object : AppGraph by fake {
            override val money = object : MoneyRepository by fake.money { override val notRecognised: Flow<List<NotRecognised>> = flowOf(listOf(item)) }
        }
        show(spec, answer) { NotRecognisedScreen(graph, {}, {}) }
        shoot(name)
        listOf(answer, "Fix", "Not money").forEach { rule.onNodeWithText(it).assertIsDisplayed() }
        assertEquals(emptyList<String>(), cutTexts())
        assertEquals(emptyList<String>(), brokenWords())
    }

    @Test @Config(qualifiers = NARROW) fun answersAt130() = answers("not_recognised_130", Light.copy(textScale = 1.3f), "Txn alert ref 0091 amt 640 dr sb/33", "Yes, paid ₹640")
    @Test @Config(qualifiers = NARROW) fun answersInAt130() = answers("not_recognised_in_130", Light.copy(textScale = 1.3f), "Txn alert ref 0091 amt 123456.50 cr sb/33", "Yes, received ₹1,23,456.50")
    @Test @Config(qualifiers = NARROW) fun answersInLargeText() = answers("not_recognised_big", Big, "Txn alert ref 0091 amt 123456.50 cr sb/33", "Yes, received ₹1,23,456.50")

    /** The last row stands right above the bar: nothing under the bar, and no empty place for a round button. */
    private fun lastRow(name: String, spec: DesignSpec) {
        val graph = graph()
        show(spec, "HDFC Bank", tab = 2) { MoneyScreen(graph, money, contentPadding = PaddingValues(bottom = glassBarTop())) }
        rule.onNodeWithContentDescription("New message").assertDoesNotExist()
        val list = rule.onNode(hasScrollToKeyAction())
        list.performScrollToNode(hasText("Try our expense tracker"))
        rule.onNodeWithText("Try our expense tracker").intoView()
        repeat(3) { list.performTouchInput { swipeUp() } }
        shoot(name)
        val bar = rule.onNodeWithText("Messages").getUnclippedBoundsInRoot().top
        val gap = bar - rule.onNodeWithText("Try our expense tracker").getUnclippedBoundsInRoot().bottom
        assertTrue("$gap", gap in 8.dp..48.dp)
    }

    @Test @Config(qualifiers = "en-rIN-w390dp-h844dp-xhdpi") fun lastRowStandsAboveTheBar() = lastRow("money_end", Light)
    @Test @Config(qualifiers = NARROW) fun lastRowStandsAboveTheBarAt130() = lastRow("money_end_130", Light.copy(textScale = 1.3f))

    /** What a tap on Undo in the app's bar does. */
    private fun undo(graph: AppGraph) = runBlocking { graph.undo.undo(graph.undo.pending.value!!.id) }

    @Test fun notMoneyCanBeUndone() {
        val graph = open()
        rule.onNodeWithText("Not money").performClick()
        awaitGone("Not recognised")
        undo(graph)
        await("Not recognised")
    }

    @Test fun fixUsesTheNumberTheUserTaps() {
        val graph = open()
        rule.onNodeWithText("Fix").performClick()
        await("Direction")
        rule.onNodeWithText("0091").performClick()
        rule.onNodeWithText("Received").performClick()
        rule.onNodeWithText("Save").performClick()
        await("+₹91")
        // One text that the app cannot read says nothing about the next one.
        assertEquals(0, runBlocking { graph.money.corrections.first() }.size)
    }

    @Test fun theMenuLeadsToTheCorrections() {
        val graph = graph()
        runBlocking { graph.money.correct(message("m3"), com.dhananjaytech.messages.model.Correction(spendCategory = "food"), true) }
        open(graph)
        describe("More").performClick()
        await("Corrections")
    }

    @Test fun correctionsCanBeForgotten() {
        val graph = graph()
        runBlocking { graph.money.correct(message("m3"), com.dhananjaytech.messages.model.Correction(spendCategory = "food"), true) }
        show(waitFor = "Forget the correction for DMart") { NotRecognisedScreen(graph, {}, {}) }
        shoot("corrections")
        describe("Forget the correction for DMart").performClick()
        awaitGone("Corrections")
    }

    @Test fun everythingOpens() {
        open()
        rule.onNodeWithText("HDFC Bank").performClick()
        rule.onNodeWithText("DMart").performClick()
        rule.onNode(hasScrollToKeyAction()).performScrollToNode(hasText("Try our expense tracker"))
        rule.onNodeWithText("Try our expense tracker").performClick()
        assertEquals(listOf(FakeData.accounts.first().id, message("m3"), "spendsense"), opened)
    }

    @Test fun hidesAndRenamesAnAccount() {
        val graph = graph()
        var left = false
        show(waitFor = "DMart") { AccountScreen(graph, FakeData.accounts.first().id, { left = true }, {}) }
        describe("More").performClick()
        await("Rename")
        rule.onNodeWithText("Rename").performClick()
        await("Name")
        describe("Name").performTextReplacement("House money")
        rule.onNodeWithText("Save").performClick()
        await("House money")
        describe("More").performClick()
        await("Hide account")
        rule.onNodeWithText("Hide account").performClick()
        rule.waitForIdle()
        assertTrue(left)
        assertTrue(runBlocking { graph.money.accounts.first() }.first().hidden)
    }

    private fun with(fake: FakeAppGraph, accounts: List<MoneyAccount>, entries: List<MoneyEntry>) = object : AppGraph by fake {
        override val money = object : MoneyRepository by fake.money {
            override val accounts: Flow<List<MoneyAccount>> = flowOf(accounts)
            override val notRecognised: Flow<List<NotRecognised>> = flowOf(emptyList())
            override fun recent(limit: Int): Flow<List<MoneyEntry>> = flowOf(entries.take(limit))
            override fun recent(limit: Int, sim: SimFilter): Flow<List<MoneyEntry>> = super<MoneyRepository>.recent(limit, sim)
        }
    }

    /** The data gives what the page shows and one more, also when the payments of the chosen SIM are far back. */
    @Test fun askedForOnlyWhatIsShown() {
        val sims = FakeData.sims.map { it.id }
        val mine = listOf(FakeData.accounts[0].copy(id = AccountId("a"), simId = sims[0]), FakeData.accounts[0].copy(id = AccountId("b"), simId = sims[1]), FakeData.accounts[0].copy(id = AccountId("c"), simId = sims[1], hidden = true))
        val first = FakeData.entries.first()
        val entries = List(10_000) { i ->
            val of = if (i % 400 == 0) "b" else if (i % 3 == 0) "c" else "a"
            first.copy(messageId = message("e$i"), accountId = AccountId(of), counterparty = "Shop $i", at = FakeData.NOW - i * 60_000L)
        }
        val fake = graph(AppSettings(startDone = true, sims = SimSettings(filter = SimFilter.One(sims[1]))))
        val given = java.util.concurrent.atomic.AtomicInteger()
        val graph = object : AppGraph by fake {
            override val money = object : MoneyRepository by fake.money {
                override val accounts: Flow<List<MoneyAccount>> = flowOf(mine)
                override val notRecognised: Flow<List<NotRecognised>> = flowOf(emptyList())
                private fun counted(list: List<MoneyEntry>) = flowOf(list).onEach { given.addAndGet(it.size) }
                override fun recent(limit: Int): Flow<List<MoneyEntry>> = counted(entries.take(limit))
                override fun recent(limit: Int, sim: SimFilter): Flow<List<MoneyEntry>> =
                    counted(entries.filter { entry -> mine.first { it.id == entry.accountId }.let { !it.hidden && it.simId.matches(sim) } }.take(limit))
            }
        }
        open(graph, waitFor = "Shop 0")
        println("MONEY 10000: ${given.get()} entries were given to the page")
        assertEquals("the newest payment of SIM 2, not one of SIM 1 or of a hidden account", 0, rule.onAllNodesWithText("Shop 1").fetchSemanticsNodes().size)
        assertEquals(21, given.getAndSet(0))
        runBlocking { graph.settings.update { it.copy(sims = it.sims.copy(filter = SimFilter.One(sims[0]))) } }
        await("Shop 1")
        assertEquals(21, given.getAndSet(0))
        runBlocking { graph.settings.update { it.copy(sims = it.sims.copy(filter = SimFilter.All)) } }
        await("Shop 0")
        assertEquals("a hidden account stays out", 0, rule.onAllNodesWithText("Shop 3").fetchSemanticsNodes().size)
        assertEquals(21, given.get())
    }

    @Test fun noBankMessages() {
        open(with(graph(), emptyList(), emptyList()), waitFor = "No payments found")
        rule.onNodeWithText("Review messages").assertDoesNotExist()
        rule.onNodeWithText("Try our expense tracker").assertDoesNotExist()
        shoot("money_empty")
    }

    private fun reviewMessages(name: String, spec: DesignSpec) {
        val g = graph().with(accounts = emptyList(), entries = emptyList())
        val action = rule.activity.getString(R.string.plan_review_messages)
        open(g, spec, action)
        shoot("money_review_$name")
        rule.onNodeWithText(action).performClick()
        assertEquals(listOf("unread"), opened)
    }

    @Test fun reviewLight() = reviewMessages("light", Light)
    @Test fun reviewDark() = reviewMessages("dark", Dark)
    @Test fun reviewBig() = reviewMessages("big", Big)
    @Test @Config(qualifiers = "hi-rIN-w390dp-h844dp-xhdpi") fun reviewHindi() = reviewMessages("hindi", Light)

    @Test fun longNamesHugeAmountsAndFailedPayments() {
        val accounts = FakeData.accounts.map { it.copy(name = "भारतीय स्टेट बैंक सहकारी मर्यादित", balance = Money(1234567890123), due = it.due?.let { Money(1234567890123) }) }
        val first = FakeData.entries.first()
        val entries = listOf(
            first.copy(counterparty = "ஸ்ரீ கிருஷ்ணா ஸ்வீட்ஸ் அண்ட் பேக்கரி கோயம்புத்தூர் கிளை", amount = Money(1234567890123)),
            first.copy(messageId = message("f"), status = Detail.Transaction.Status.FAILED, counterparty = null), first.copy(messageId = message("p"), status = Detail.Transaction.Status.PENDING),
        )
        open(with(graph(), accounts, entries), waitFor = "Savings accounts")
        shoot("money_long")
    }

    @Test fun longHistoryLoadsInSteps() {
        val many = (0 until 300).map { FakeData.entries.first().copy(messageId = message("n$it"), counterparty = "Shop $it", accountId = if (it % 3 == 0) FakeData.accounts[1].id else FakeData.accounts[0].id) }
        val graph = graph()
        runBlocking { graph.settings.update { it.copy(sims = it.sims.copy(filter = SimFilter.One(FakeData.JIO))) } }
        open(with(graph, FakeData.accounts, many), waitFor = "Shop 0")
        val list = rule.onNode(hasScrollToKeyAction())
        list.performScrollToNode(hasText("Show more"))
        rule.onNodeWithText("Show more").performClick()
        rule.waitUntil(10_000) { runCatching { list.performScrollToNode(hasText("Shop 150")) }.isSuccess }
    }
}
