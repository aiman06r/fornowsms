package com.dhananjaytech.messages.plan.money

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.paging.LoadState
import androidx.paging.LoadStates
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemContentType
import androidx.paging.compose.itemKey
import androidx.paging.insertSeparators
import androidx.paging.map
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppDialog
import com.dhananjaytech.messages.design.component.AppMenu
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.AppTextField
import com.dhananjaytech.messages.design.component.EmptyState
import com.dhananjaytech.messages.design.component.MenuItem
import com.dhananjaytech.messages.design.component.Page
import com.dhananjaytech.messages.design.component.PageHeader
import com.dhananjaytech.messages.design.component.RoundButton
import com.dhananjaytech.messages.design.component.SectionBand
import com.dhananjaytech.messages.design.component.SmallButton
import com.dhananjaytech.messages.design.component.ToastHost
import com.dhananjaytech.messages.design.component.cardSlice
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.rememberToastState
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AccountId
import com.dhananjaytech.messages.model.About
import com.dhananjaytech.messages.model.AccountKind
import com.dhananjaytech.messages.model.Figure
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MoneyAccount
import com.dhananjaytech.messages.model.MoneyEntry
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.plan.R
import com.dhananjaytech.messages.plan.common.AmountText
import com.dhananjaytech.messages.plan.common.FailedState
import com.dhananjaytech.messages.plan.common.Load
import com.dhananjaytech.messages.plan.common.LockedMoney
import com.dhananjaytech.messages.plan.common.Problems
import com.dhananjaytech.messages.plan.common.TellProblems
import com.dhananjaytech.messages.plan.common.loadFlow
import com.dhananjaytech.messages.plan.common.moneyLocked
import com.dhananjaytech.messages.plan.common.rememberDay
import com.dhananjaytech.messages.plan.common.whileMoneyOpen
import com.dhananjaytech.messages.plan.reminders.PageWidth
import com.dhananjaytech.messages.plan.text.Dates
import com.dhananjaytech.messages.plan.text.rememberDates
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** A line of the statement. */
internal sealed interface Line {
    data class Month(val month: YearMonth) : Line

    data class Payment(val entry: MoneyEntry) : Line
}

internal data class AccountUi(val account: MoneyAccount?, val all: List<MoneyAccount>, val due: CardDue?)

private val Waiting = LoadStates(LoadState.Loading, LoadState.NotLoading(false), LoadState.NotLoading(false))

internal class AccountModel(private val graph: AppGraph, private val id: AccountId, private val zone: ZoneId) : ViewModel() {
    private val retries = MutableStateFlow(0)
    val problems = Problems(viewModelScope)

    val state = graph.whileMoneyOpen(Load.Loading) {
        loadFlow(retries) {
            combine(graph.money.accounts, graph.reminders.reminders(ReminderFilter.ALL)) { all, reminders ->
                AccountUi(all.firstOrNull { it.owns(id) }, all.filter { !it.hidden || it.owns(id) }, dues(all, reminders).let { due -> all.firstOrNull { it.owns(id) }?.let { due[it.id] } })
            }
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Load.Loading)

    private fun month(entry: MoneyEntry) = YearMonth.from(Instant.ofEpochMilli(entry.at).atZone(zone))

    val lines: Flow<PagingData<Line>> = graph.whileMoneyOpen(PagingData.empty(Waiting)) { graph.money.entries(id) }.map { page ->
        page.map { Line.Payment(it) }.insertSeparators { before: Line.Payment?, after: Line.Payment? ->
            if (after != null && (before == null || month(before.entry) != month(after.entry))) Line.Month(month(after.entry)) else null
        }
    }.catch { emit(PagingData.empty(LoadStates(LoadState.Error(it), LoadState.NotLoading(true), LoadState.NotLoading(true)))) }.cachedIn(viewModelScope)

    fun retry() { retries.value++ }
    fun rename(name: String) = act { graph.money.rename(id, name) }
    fun kind(kind: AccountKind?) = act { graph.money.setKind(id, kind) }
    fun hide(hidden: Boolean) = act { graph.money.setHidden(id, hidden) }
    fun hideAmounts(hide: Boolean) = act { graph.settings.update { it.copy(money = it.money.copy(hideAmounts = hide)) } }
    fun correct(message: MessageId, fix: Correction, keep: Boolean) = act { graph.money.correct(message, fix, keep) }
    private fun act(block: suspend () -> Unit) = problems.run(block)
}

/** One account: its balance and every payment found in messages, month by month. */
@Composable
internal fun AccountPage(graph: AppGraph, id: AccountId, back: () -> Unit, openMessage: (MessageId) -> Unit, modifier: Modifier) {
    Page(modifier) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)), horizontalAlignment = Alignment.CenterHorizontally) {
            if (moneyLocked(graph)) {
                PageHeader(stringResource(DesignR.string.common_account), Modifier.widthIn(max = PageWidth), onBack = back)
                LockedMoney(graph)
            } else {
                Unlocked(graph, id, back, openMessage)
            }
        }
    }
}

@Composable
private fun Unlocked(graph: AppGraph, id: AccountId, back: () -> Unit, openMessage: (MessageId) -> Unit) {
    val (today, zone) = rememberDay(graph.clock)
    // The months of the statement begin where the phone is.
    val model = viewModel(key = "account-${id.value}-$zone") { AccountModel(graph, id, zone) }
    val state by model.state.collectAsStateWithLifecycle()
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val hidden = settings.money.hideAmounts
    var menu by rememberSaveable { mutableStateOf(false) }
    var typing by rememberSaveable { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    val toast = rememberToastState()
    TellProblems(model.problems, toast)
    val ui = (state as? Load.Ready)?.value
    val account = ui?.account
    PageHeader(account?.name ?: stringResource(DesignR.string.common_account), Modifier.widthIn(max = PageWidth), onBack = back, actions = {
        if (account != null) {
            RoundButton(if (hidden) LineIcons.EyeOff else LineIcons.Eye, stringResource(if (hidden) R.string.plan_show_amounts else R.string.plan_hide_amounts), { model.hideAmounts(!hidden) }, filled = false)
            Box {
                RoundButton(LineIcons.More, stringResource(DesignR.string.common_more), { menu = true }, filled = false)
                AppMenu(
                    menu, { menu = false },
                    listOf(
                        MenuItem(stringResource(R.string.plan_rename), LineIcons.Pencil) { renaming = true },
                        MenuItem(stringResource(R.string.plan_change_type), LineIcons.Card) { typing = true },
                        if (account.hidden) MenuItem(stringResource(R.string.plan_show_account), LineIcons.Eye) { model.hide(false) }
                        else MenuItem(stringResource(R.string.plan_hide_account), LineIcons.EyeOff) { model.hide(true); back() },
                    ),
                )
            }
        }
    })
    Box(Modifier.fillMaxSize(), Alignment.TopCenter) {
        when {
            state is Load.Failed -> FailedState(model::retry)
            ui != null && account == null -> EmptyState(stringResource(R.string.plan_account_gone), LineIcons.Wallet.ref)
            account != null -> Statement(graph, model, ui, account, today, hidden, settings.language.use24Hour, settings.money.balances, openMessage) { typing = true }
        }
        ToastHost(toast, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)).padding(bottom = 12.dp))
    }
    if (renaming && account != null) RenameDialog(account.name, { renaming = false }) { model.rename(it); renaming = false }
    if (typing && account != null) KindSheet(account, { typing = false }, model::kind)
}

@Composable
private fun RenameDialog(name: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var value by rememberSaveable { mutableStateOf(name) }
    val label = stringResource(DesignR.string.common_name)
    AppDialog(
        stringResource(R.string.plan_rename), onDismiss, stringResource(DesignR.string.common_save), { value.trim().let { if (it.isEmpty()) onDismiss() else onDone(it) } }, cancel = stringResource(DesignR.string.common_cancel),
    ) { AppTextField(value, { value = it.take(40) }, label, Modifier.fillMaxWidth().semantics { contentDescription = label }) }
}

@Composable
private fun Statement(
    graph: AppGraph, model: AccountModel, ui: AccountUi, account: MoneyAccount, today: LocalDate, hidden: Boolean, use24Hour: Boolean?, balances: Boolean, openMessage: (MessageId) -> Unit, onKind: () -> Unit,
) {
    val dates = rememberDates(graph.clock, use24Hour)
    val lines = model.lines.collectAsLazyPagingItems()
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    var correcting by rememberSaveable { mutableStateOf<String?>(null) }
    LazyColumn(
        Modifier.widthIn(max = PageWidth).fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 20.dp + WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()),
    ) {
        item("top") { Top(account, if (balances) account.figure(ui.due, dates, today) else null, hidden, dates, today, onKind) }
        if (lines.loadState.refresh is LoadState.Error) item("failed") { FailedState(lines::retry) }
        else if (lines.itemCount == 0 && lines.loadState.refresh is LoadState.NotLoading) item("empty") { EmptyState(stringResource(R.string.plan_no_payments), LineIcons.Bill.ref) }
        items(
            lines.itemCount,
            lines.itemKey { if (it is Line.Payment) it.entry.messageId.value else (it as Line.Month).month.toString() },
            lines.itemContentType { it is Line.Payment },
        ) { i ->
            val next = if (i + 1 < lines.itemCount) lines.peek(i + 1) else null
            when (val line = lines[i]) {
                is Line.Month -> SectionBand(dates.monthAndYear(line.month.atDay(1)), Modifier.padding(top = if (i == 0) 0.dp else 12.dp).cardSlice(first = true, last = false, band = true))
                is Line.Payment -> EntryRow(
                    line.entry, hidden, dates, today, lines.peek(i - 1) is Line.Payment, { openMessage(line.entry.messageId) }, { category = line.entry.messageId.value },
                    { model.correct(line.entry.messageId, Correction(incoming = it), false) },
                    Modifier.cardSlice(first = false, last = next !is Line.Payment),
                )
                null -> Unit
            }
        }
    }
    val open = if (category == null && correcting == null) emptyList() else lines.itemSnapshotList.items.mapNotNull { (it as? Line.Payment)?.entry }
    EntrySheets(open, ui.all, category, correcting, { category = it }, { correcting = it }, model::correct)
}

@Composable
private fun Top(account: MoneyAccount, figure: Figure?, hidden: Boolean, dates: Dates, today: LocalDate, onKind: () -> Unit) {
    val colors = AppTheme.colors
    Column(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 18.dp), Arrangement.spacedBy(3.dp)) {
        SmallButton(account.kindAndEnding(), onKind, Modifier.padding(bottom = 6.dp), icon = LineIcons.Pencil, spoken = stringResource(R.string.plan_change_type) + ", " + account.kindAndEnding())
        if (account.closed) AppText(stringResource(R.string.plan_closed), style = AppTheme.type.label, color = { colors.inkSoft })
        if (figure == null) return@Column
        AmountText(figure.amount, hidden, style = AppTheme.type.hero, rolls = true)
        figure.words(dates, today)?.let { AppText(it, style = AppTheme.type.label, color = { if (figure.about == About.LATE) colors.error else colors.inkSoft }) }
    }
}
