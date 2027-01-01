package com.dhananjaytech.messages.inbox

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performTextReplacement
import androidx.paging.LoadState
import androidx.paging.LoadStates
import androidx.paging.PagingData
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.SearchHit
import com.dhananjaytech.messages.model.SearchQuery
import com.dhananjaytech.messages.model.SearchRepository
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import com.dhananjaytech.messages.model.settings.MoneySettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The row of a message that only tells a balance. The number is invented. */
class BalanceTest : Stage() {
    private val secrets = listOf("48,210", "2468", "2 4 6 8", "Avl bal")

    /** Only the facts say that it is about money; the kind does not. */
    private fun Message.balance() = copy(body = "Avl bal in A/c XX2468 is INR 48,210.00", insight = insight!!.copy(kind = MessageKind.SERVICE, detail = Detail.Balance(Money(4_821_000), "2468"), confidence = 0.96f))
    private fun AppGraph.told(): AppGraph = with(OwnChats(conversations) { c -> if (c.id.value == "t3") c.copy(last = c.last!!.balance()) else c })
    private val moneyLocked: AppSettings = Proto.copy(lock = LockSettings().with(LockScope.MONEY, true))

    private fun words(): String = rule.onAllNodes(SemanticsMatcher("any") { true }, useUnmergedTree = true).fetchSemanticsNodes().flatMap { node ->
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    }.joinToString("\n")
    private fun quiet(on: String) = words().let { all -> secrets.forEach { assertFalse("\"$it\" is shown $on", it in all) } }

    private fun row(name: String, spec: DesignSpec = Light) {
        home(graph().told(), spec, waitFor = "HDFC Bank")
        await("Balance, ₹48,210, Account 2 4 6 8", true)
        assertFalse("+₹48,210" in words() || "−₹48,210" in words())
        shoot(name)
    }
    @Test fun light() = row("row_balance")
    @Test fun dark() = row("row_balance_dark", Dark)
    @Test fun big() = row("row_balance_big", Big)

    @Test fun hiddenAmounts() {
        home(graph(Proto.copy(money = MoneySettings(hideAmounts = true))).told())
        await("Balance, Amount hidden, Account 2 4 6 8", true)
        assertFalse("48,210" in words())
    }

    @Test fun theLockOnMoneyCoversTheRow() {
        val graph: FakeAppGraph = graph(moneyLocked)
        graph.lock.lockNow()
        home(graph.told())
        await("HDFC Bank, Locked", true)
        quiet("in the row")
        graph.lock.unlock(LockScope.MONEY)
        await("Balance, ₹48,210", true)
    }

    /** The search itself leaves a balance out; if an old answer still has one, its row says nothing. */
    @Test fun theLockOnMoneyCoversTheHit() {
        val base = graph(moneyLocked)
        val hit = SearchHit(base.chat("t3")!!.last!!.balance(), "HDFC Bank")
        val ended = LoadState.NotLoading(endOfPaginationReached = true).let { LoadStates(it, it, it) }
        val graph = object : AppGraph by base {
            override val search = object : SearchRepository by base.search {
                override fun search(query: SearchQuery): Flow<PagingData<SearchHit>> = flowOf(PagingData.from(listOf(hit), ended))
                override fun count(query: SearchQuery): Flow<Int> = flowOf(1)
            }
        }
        show { SearchScreen(graph, list) }
        rule.onNode(hasSetTextAction()).performTextReplacement("bal")
        await("48,210", true)
        base.lock.lockNow()
        rule.waitForIdle()
        quiet("in the search")
        assertTrue(words().isNotEmpty())
    }

    /** The rows can show the message itself, and it can leave out the currency. */
    @Test fun anAmountWithoutItsCurrencyIsHidden() {
        val settings = Proto.copy(money = MoneySettings(hideAmounts = true), screens = Proto.screens.copy(inbox = Proto.screens.inbox.copy(rowFacts = false)))
        val base = graph(settings)
        home(base.with(OwnChats(base.conversations) { c -> if (c.id.value == "t3") c.copy(last = c.last!!.balance().copy(body = "Avl bal in A/c XX2468: 48,210.00")) else c }))
        await("Avl bal in A/c XX2468", true)
        assertFalse("48,210" in words())
    }
}
