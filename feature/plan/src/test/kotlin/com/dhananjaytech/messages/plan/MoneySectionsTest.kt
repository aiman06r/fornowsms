package com.dhananjaytech.messages.plan

import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.fake.FakeData
import com.dhananjaytech.messages.fake.FakeData.dec
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.About
import com.dhananjaytech.messages.model.AccountId
import com.dhananjaytech.messages.model.AccountKind
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.MoneyAccount
import com.dhananjaytech.messages.model.MoneyRepository
import com.dhananjaytech.messages.model.figure
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.MoneySection
import com.dhananjaytech.messages.model.settings.MoneySettings
import com.dhananjaytech.messages.plan.money.CardDue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The Money tab by section, in the user's order, and the type of an account that the user can change. */
@Config(qualifiers = "en-rIN-w390dp-h1500dp-xhdpi")
class MoneySectionsTest : Stage() {
    private fun of(bank: String, kind: AccountKind, ending: String) = MoneyAccount(AccountId("$bank:$ending"), bank, kind, ending)
    private val mine = listOf(
        of("HDFC Bank", AccountKind.SAVINGS, "4821").copy(balance = Money(17314400), asOf = dec(25, 9, 18)),
        of("ICICI Bank", AccountKind.SALARY, "0093").copy(balance = Money(1234567890), asOf = dec(24, 10, 2)),
        of("State Bank of India", AccountKind.OTHER, "5522"),
        of("Kotak Mahindra Bank", AccountKind.OTHER, "6633").copy(balance = Money(482150), asOf = dec(3, 10)),
        of("SBI Card", AccountKind.CREDIT_CARD, "7702").copy(due = Money(1432000), asOf = dec(24, 14, 30)),
        of("Axis Bank", AccountKind.CREDIT_CARD, "3311").copy(due = Money(900000), asOf = dec(2), paidAt = dec(8), available = Money(48772200), availableAt = dec(20)),
        of("ICICI Bank", AccountKind.DEBIT_CARD, "1188"),
        of("HDFC Bank", AccountKind.LOAN, "5521").copy(due = Money(2814100), asOf = dec(9)),
        of("Axis Bank", AccountKind.OTHER, "7755").copy(closed = true),
    )

    private fun page(settings: AppSettings = AppSettings(startDone = true), spec: DesignSpec = Light): AppGraph {
        val fake = graph(settings)
        val rows = MutableStateFlow(mine)
        val graph = object : AppGraph by fake {
            override val money = object : MoneyRepository by fake.money {
                override val accounts: Flow<List<MoneyAccount>> = rows
                override suspend fun setKind(id: AccountId, kind: AccountKind?) = rows.update { all -> all.map { if (it.id == id) it.copy(kind = kind ?: it.foundKind, kindByUser = kind != null) else it } }
            }
        }
        show(spec, "Savings accounts", tab = 2) { MoneyScreen(graph, money, contentPadding = bars) }
        return graph
    }

    private fun top(text: String) = rule.onNodeWithText(text).getUnclippedBoundsInRoot().top

    @Test fun everyTypeHasItsPart() {
        page()
        shoot("money_sections")
        val heads = listOf("Savings accounts", "Other accounts", "Credit cards", "Debit cards", "Loans").map(::top)
        assertEquals(heads.sorted(), heads)
        assertTrue("a closed account is not in the way", "Closed accounts" !in spoken() && "7755" !in spoken())
        assertTrue("Available" in spoken())
    }

    @Test fun darkPage() { page(spec = Dark); shoot("money_sections_dark") }

    @Test fun theUsersOrder() {
        val order = listOf(MoneySection.CREDIT_CARDS, MoneySection.RECENT)
        page(AppSettings(startDone = true, money = MoneySettings(sections = order, sectionsOff = setOf(MoneySection.LOANS))))
        assertTrue(top("Credit cards") < top("Savings accounts"))
        assertTrue("Loans" !in spoken())
        assertEquals("a part that is not in the stored order stands after it", MoneySection.entries.toSet(), MoneySettings(sections = order).order.toSet())
    }

    @Test fun aPartCanBeSwitchedOff() {
        val graph = page()
        rule.onNodeWithContentDescription("More").performClick()
        await("Arrange sections")
        rule.onNodeWithText("Arrange sections").performClick()
        await("Wallets")
        shoot("money_arrange")
        rule.onNodeWithContentDescription("Closed accounts").performClick()
        rule.waitUntil(5_000) { MoneySection.CLOSED !in graph.settings.settings.value.money.sectionsOff }
        rule.onNodeWithContentDescription("Credit cards").performClick()
        rule.waitUntil(5_000) { MoneySection.CREDIT_CARDS in graph.settings.settings.value.money.sectionsOff }
    }

    @Test fun theTypeOfAnAccountCanBeChanged() {
        page()
        rule.onNodeWithText("Account 6633").performTouchInput { longClick() }
        await("Change type")
        assertTrue("Automatic: not in your messages" in spoken())
        shoot("money_type")
        rule.onNodeWithText("Credit card").performClick()
        await("Credit card 6633")
        rule.onNodeWithText("Credit card 6633").performTouchInput { longClick() }
        await("Change type")
        rule.onNodeWithText("Automatic: not in your messages").performClick()
        await("Account 6633")
    }

    /** A statement of September says nothing about December, and a paid one is no debt. */
    @Test fun theFigureOfACard() {
        val zone = ZoneId.of("Asia/Kolkata")
        val today = LocalDate.of(2026, 12, 25)
        fun about(a: MoneyAccount, due: CardDue? = null) = a.figure(due?.at, due?.paid == true, today) { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }?.about
        val card = of("SBI Card", AccountKind.CREDIT_CARD, "7702").copy(due = Money(1432000), asOf = dec(5))
        assertEquals(About.DUE, about(card))
        assertEquals(About.DUE, about(card, CardDue(dec(28), false)))
        assertEquals(About.LATE, about(card, CardDue(dec(20), false)))
        assertEquals(About.PAID, about(card.copy(paidAt = dec(10))))
        assertEquals(About.AVAILABLE, about(card.copy(paidAt = dec(10), available = Money(100))))
        val old = card.copy(asOf = dec(5) - 90L * 86_400_000)
        assertEquals(null, about(old))
        assertEquals(About.AVAILABLE, about(old.copy(available = Money(100))))
        assertEquals("nothing to pay", null, about(card.copy(due = Money(0))))
        assertEquals(About.BALANCE, about(mine.first()))
    }
}
