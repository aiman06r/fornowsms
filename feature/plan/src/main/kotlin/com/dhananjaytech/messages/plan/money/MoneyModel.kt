package com.dhananjaytech.messages.plan.money

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Detail.Transaction.Status
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.AccountId
import com.dhananjaytech.messages.model.AccountKind
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.IndexPhase
import com.dhananjaytech.messages.model.IndexState
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MoneyAccount
import com.dhananjaytech.messages.model.MoneyEntry
import com.dhananjaytech.messages.model.NotRecognised
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.SavedCorrection
import com.dhananjaytech.messages.model.Sim
import com.dhananjaytech.messages.model.SimFilter
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.SystemState
import com.dhananjaytech.messages.model.settings.MoneySection
import com.dhananjaytech.messages.model.settings.MoneySettings
import com.dhananjaytech.messages.plan.common.Load
import com.dhananjaytech.messages.plan.common.Problems
import com.dhananjaytech.messages.plan.common.days
import com.dhananjaytech.messages.plan.common.loadFlow
import com.dhananjaytech.messages.plan.common.whileMoneyOpen
import com.dhananjaytech.messages.plan.reminders.billsToPay
import com.dhananjaytech.messages.plan.reminders.sums
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** When a card bill is due, from its reminder. */
@Immutable
data class CardDue(val at: Long?, val paid: Boolean)

@Immutable
data class Recent(val entries: List<MoneyEntry>, val more: Boolean)

@Immutable
data class MoneyUi(
    val today: LocalDate,
    /** Not hidden, by section, those with a figure first. */
    val accounts: Map<MoneySection, List<MoneyAccount>>,
    /** The parts of the page that are switched on, in the user's order. */
    val sections: List<MoneySection>,
    val hidden: List<MoneyAccount>,
    val dues: Map<AccountId, CardDue>,
    /** What is still to pay in Reminders, one sum per currency. */
    val toPay: List<Money>,
    val low: LowBalance?,
    val notRecognised: List<NotRecognised>,
    val corrections: List<SavedCorrection>,
    val recent: Recent,
    val hideAmounts: Boolean,
    val balances: Boolean,
    val use24Hour: Boolean?,
    val sims: List<Sim>,
    val filter: SimFilter,
    val system: SystemState,
    val reading: IndexState?,
) {
    val all: List<MoneyAccount> get() = accounts.values.flatten()
    val empty: Boolean get() = accounts.isEmpty() && recent.entries.isEmpty()
}

private const val PAGE = 20
/** Days after which a balance says nothing about today. */
private const val OLD = 7L

@OptIn(ExperimentalCoroutinesApi::class)
class MoneyModel(private val graph: AppGraph) : ViewModel() {
    private val retries = MutableStateFlow(0)
    private val wanted = MutableStateFlow(PAGE)
    val problems = Problems(viewModelScope)

    val state: StateFlow<Load<MoneyUi>> = graph.whileMoneyOpen(Load.Loading) { loadFlow(retries, ::content) }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Load.Loading)

    private data class Look(val filter: SimFilter, val sims: List<Sim>, val hideAmounts: Boolean, val balances: Boolean, val use24Hour: Boolean?, val sections: List<MoneySection>)

    private fun content(): Flow<MoneyUi> {
        val look = combine(graph.settings.settings, graph.sims.sims) { s, sims -> Look(usable(s.sims.filter, sims), sims, s.money.hideAmounts, s.money.balances, s.language.use24Hour, s.money.order - s.money.sectionsOff) }.distinctUntilChanged()
        val recent = combine(look.map { it.filter }.distinctUntilChanged(), wanted, ::Pair).flatMapLatest { (filter, count) ->
            // One more than the page shows, to know whether there are more.
            graph.money.recent(count + 1, filter).map { Recent(it.take(count), it.size > count) }
        }
        val problems = combine(graph.money.notRecognised, graph.money.corrections, ::Pair)
        val system = combine(graph.system.state, graph.system.index, graph.clock.days(), ::Triple)
        // The next round of a bill counts from a day on, so what is to pay changes at midnight too.
        val accounts = combine(graph.money.accounts, graph.reminders.reminders(ReminderFilter.ALL), graph.clock.days()) { all, reminders, _ ->
            val (done, open) = reminders.partition { it.done }
            Triple(all, dues(all, reminders), billsToPay(open, done, graph.clock.now()).sums())
        }
        // Not from the page: it shows only the newest ones, and one that it does not show may have changed the balance.
        val near = graph.clock.days().flatMapLatest { (today, zone) -> graph.money.since(today.minusDays(OLD).atStartOfDay(zone).toInstant().toEpochMilli()) }
        return combine(look, accounts, combine(recent, near, ::Pair), problems, system) { l, (all, dues, toPay), (last, near), (unread, fixes), (state, index, day) ->
            val (today, zone) = day
            val mine = all.filter { it.simId.matches(l.filter) }
            val shown = mine.filter { !it.hidden }
            MoneyUi(
                today, shown.sortedByDescending { it.balance != null || it.due != null || it.available != null }.groupBy { it.section }, l.sections, mine.filter { it.hidden }, dues, toPay, lowBalance(shown, near, today, zone),
                unread.filter { it.message.simId.matches(l.filter) }.sortedByDescending { it.message.at }, fixes, last,
                l.hideAmounts, l.balances, l.use24Hour, l.sims, l.filter, state, index.takeIf { it.phase == IndexPhase.FIRST_READ },
            )
        }.distinctUntilChanged()
    }

    fun more() { wanted.value += 50 }
    val ignores = graph.ignored.ignored.map { it.isNotEmpty() }.catch { emit(false) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
    fun retry() { retries.value++ }
    fun hideAmounts(hide: Boolean) = act { graph.settings.update { it.copy(money = it.money.copy(hideAmounts = hide)) } }
    fun show(filter: SimFilter) = act { graph.settings.update { it.copy(sims = it.sims.copy(filter = filter)) } }
    fun hide(id: AccountId, hidden: Boolean) = act { graph.money.setHidden(id, hidden) }
    fun kind(id: AccountId, kind: AccountKind?) = act { graph.money.setKind(id, kind) }
    fun arrange(change: (MoneySettings) -> MoneySettings) = act { graph.settings.update { it.copy(money = change(it.money)) } }
    fun correct(id: MessageId, correction: Correction, remember: Boolean) = act { graph.money.correct(id, correction, remember) }

    private fun act(block: suspend () -> Unit) = problems.run(block)
}

/** A payment that the bank takes today or tomorrow, from an account that last had less. */
@Immutable
data class LowBalance(val entry: MoneyEntry, val account: MoneyAccount, val balance: Money, val asOf: Long)

/**
 * Only when nothing is guessed: the message names the account, the day and the amount, and no payment since the last
 * balance may have changed it. A payment without an account could be from this one, so it counts too.
 */
internal fun lowBalance(accounts: List<MoneyAccount>, entries: List<MoneyEntry>, today: LocalDate, zone: ZoneId): LowBalance? = entries
    .filter { it.status == Status.UPCOMING && !it.incoming && it.directionSure }
    .filter { val day = Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate(); day == today || day == today.plusDays(1) }
    .sortedBy { it.at }.firstNotNullOfOrNull { entry ->
        val account = accounts.firstOrNull { it.owns(entry.accountId) && it.kind != AccountKind.CREDIT_CARD && it.kind != AccountKind.LOAN }
        val balance = account?.balance
        val asOf = account?.asOf
        if (balance == null || asOf == null || balance.currency != entry.amount.currency || balance.minor >= entry.amount.minor) return@firstNotNullOfOrNull null
        val old = Instant.ofEpochMilli(asOf).atZone(zone).toLocalDate() < today.minusDays(OLD)
        val moved = entries.any { (it.accountId == null || account.owns(it.accountId)) && it.status == Status.DONE && it.at > asOf }
        if (old || moved) null else LowBalance(entry, account, balance, asOf)
    }

/** Where the Money tab shows it. */
internal val MoneyAccount.section: MoneySection
    get() = if (closed) MoneySection.CLOSED else when (kind) {
        AccountKind.SAVINGS, AccountKind.SALARY -> MoneySection.SAVINGS
        AccountKind.CURRENT -> MoneySection.CURRENT
        AccountKind.OTHER -> MoneySection.BANK
        AccountKind.CREDIT_CARD -> MoneySection.CREDIT_CARDS
        AccountKind.DEBIT_CARD -> MoneySection.DEBIT_CARDS
        AccountKind.WALLET -> MoneySection.WALLETS
        AccountKind.LOAN -> MoneySection.LOANS
    }

/** A filter for a SIM that is no longer in the phone, or on a phone with one SIM, must not hide everything. */
internal fun usable(filter: SimFilter, sims: List<Sim>): SimFilter =
    if (sims.size < 2 || (filter is SimFilter.One && sims.none { it.id == filter.simId })) SimFilter.All else filter

internal fun SimId?.matches(filter: SimFilter): Boolean = when (filter) {
    SimFilter.All -> true
    is SimFilter.One -> this == filter.simId
    SimFilter.Unknown -> this == null
}

/**
 * Finds the bill of each credit card: the next open one, or the one paid since the last statement. The digits alone name a
 * card only when no other one has them: a payment to one bank must not hide what another bank waits for.
 */
internal fun dues(accounts: List<MoneyAccount>, reminders: List<Reminder>): Map<AccountId, CardDue> = buildMap {
    val cards = accounts.filter { it.kind == AccountKind.CREDIT_CARD && it.ending != null }
    val cardBills = reminders.filter { it.kind == ReminderKind.CARD }.groupBy { bill ->
        if (bill.accountId != null) accounts.firstOrNull { it.owns(bill.accountId) }?.id
        else (bill.detail as? Detail.Bill)?.accountEnding?.let { digits -> cards.singleOrNull { it.ending == digits } }?.id
    }
    for (card in cards) {
        val bills = cardBills[card.id].orEmpty()
        // A repeat makes the next bill at once, so a payment since the statement decides first. A day that passed is no payment.
        // The older bill of two is not the one that the statement asks for.
        val paid = bills.any { bill -> bill.settled && (bill.doneAt ?: 0) >= (card.asOf ?: Long.MAX_VALUE) && bills.none { it.byApp && !it.settled && (it.at ?: 0) > (bill.at ?: Long.MAX_VALUE) } }
        val open = bills.filter { !it.done }.minByOrNull { it.at ?: Long.MAX_VALUE } ?: bills.filter { it.over }.maxByOrNull { it.at ?: 0 }
        if (paid) put(card.id, CardDue(null, true)) else if (open != null) put(card.id, CardDue(open.at, false))
    }
}
