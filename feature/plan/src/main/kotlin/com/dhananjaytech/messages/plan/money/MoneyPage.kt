package com.dhananjaytech.messages.plan.money

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppMenu
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.AppToggle
import com.dhananjaytech.messages.design.component.EmptyState
import com.dhananjaytech.messages.design.component.MenuItem
import com.dhananjaytech.messages.design.component.Page
import com.dhananjaytech.messages.design.component.PageHeader
import com.dhananjaytech.messages.design.component.ReorderGrip
import com.dhananjaytech.messages.design.component.ReorderList
import com.dhananjaytech.messages.design.component.RoundButton
import com.dhananjaytech.messages.design.component.SectionBand
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.SimStyle
import com.dhananjaytech.messages.design.component.SimSwitch
import com.dhananjaytech.messages.design.component.TextAction
import com.dhananjaytech.messages.design.component.ToastHost
import com.dhananjaytech.messages.design.component.cardSlice
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.rememberToastState
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MoneyAccount
import com.dhananjaytech.messages.model.MoneyEntry
import com.dhananjaytech.messages.model.SimFilter
import com.dhananjaytech.messages.model.settings.MoneySection
import com.dhananjaytech.messages.plan.MoneyNav
import com.dhananjaytech.messages.plan.R
import com.dhananjaytech.messages.plan.common.AccessCard
import com.dhananjaytech.messages.plan.common.AmountText
import com.dhananjaytech.messages.plan.common.DockLink
import com.dhananjaytech.messages.plan.common.FailedState
import com.dhananjaytech.messages.plan.common.Load
import com.dhananjaytech.messages.plan.common.LockedMoney
import com.dhananjaytech.messages.plan.common.TellProblems
import com.dhananjaytech.messages.plan.common.clearOfBars
import com.dhananjaytech.messages.plan.common.missing
import com.dhananjaytech.messages.plan.common.moneyLocked
import com.dhananjaytech.messages.plan.ignored.IgnoredSheet
import com.dhananjaytech.messages.plan.reminders.PageWidth
import com.dhananjaytech.messages.plan.reminders.Reading
import com.dhananjaytech.messages.plan.text.Dates
import com.dhananjaytech.messages.plan.text.homeCurrency
import com.dhananjaytech.messages.plan.text.main
import com.dhananjaytech.messages.plan.text.rememberDates
import com.dhananjaytech.messages.plan.text.text

@Composable
internal fun MoneyPage(graph: AppGraph, nav: MoneyNav, modifier: Modifier, contentPadding: PaddingValues, onScrolled: (Boolean) -> Unit) {
    val bottom = contentPadding.calculateBottomPadding()
    Page(modifier) {
        Column(
            Modifier.fillMaxSize().clearOfBars(contentPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (moneyLocked(graph)) {
                // Nothing of the content is composed or loaded while it is locked.
                PageHeader(stringResource(DesignR.string.common_money), Modifier.widthIn(max = PageWidth))
                LockedMoney(graph, Modifier.padding(bottom = bottom))
            } else {
                Unlocked(graph, nav, bottom, onScrolled)
            }
        }
    }
}

@Composable
private fun Unlocked(graph: AppGraph, nav: MoneyNav, bottom: Dp, onScrolled: (Boolean) -> Unit) {
    val model = viewModel { MoneyModel(graph) }
    val state by model.state.collectAsStateWithLifecycle()
    val toast = rememberToastState()
    TellProblems(model.problems, toast)
    val list = rememberLazyListState()
    DockLink(list, onScrolled)
    val ui = (state as? Load.Ready)?.value
    val haptics = AppTheme.haptics
    var menu by rememberSaveable { mutableStateOf(false) }
    var arranging by rememberSaveable { mutableStateOf(false) }
    var hiddenOpen by rememberSaveable { mutableStateOf(false) }
    var ignoredOpen by rememberSaveable { mutableStateOf(false) }
    val ignores by model.ignores.collectAsStateWithLifecycle()
    PageHeader(stringResource(DesignR.string.common_money), Modifier.widthIn(max = PageWidth), actions = {
        if (ui != null) RoundButton(
            if (ui.hideAmounts) LineIcons.EyeOff else LineIcons.Eye, stringResource(if (ui.hideAmounts) R.string.plan_show_amounts else R.string.plan_hide_amounts),
            { haptics.tick(); model.hideAmounts(!ui.hideAmounts) },
        )
        if (ui != null) Box {
            RoundButton(LineIcons.More, stringResource(DesignR.string.common_more), { menu = true })
            AppMenu(menu, { menu = false }, listOfNotNull(
                MenuItem(stringResource(R.string.plan_arrange), LineIcons.Grip) { arranging = true },
                if (ui.hidden.isEmpty()) null else MenuItem(stringResource(R.string.plan_hidden), LineIcons.EyeOff) { hiddenOpen = true },
                if (ui.corrections.isEmpty()) null else MenuItem(stringResource(R.string.plan_corrections), LineIcons.Pencil, onClick = nav.openNotRecognised),
                if (ignores) MenuItem(stringResource(DesignR.string.common_ignored), LineIcons.Close) { ignoredOpen = true } else null,
            ))
        }
    })
    if (ui != null && ui.sims.size > 1) SimSwitch(
        stringResource(R.string.plan_all), ui.sims.map { SimStyle(it.label ?: it.carrier, Color(it.colour), it.shortName) },
        (ui.filter as? SimFilter.One)?.let { one -> ui.sims.indexOfFirst { it.id == one.simId } + 1 } ?: 0,
        { model.show(if (it == 0) SimFilter.All else SimFilter.One(ui.sims[it - 1].id)) }, Modifier.widthIn(max = PageWidth).fillMaxWidth().padding(horizontal = 12.dp).wrapContentWidth(Alignment.Start),
    )
    Box(Modifier.fillMaxSize(), Alignment.TopCenter) {
        when (val load = state) {
            Load.Loading -> Unit
            Load.Failed -> FailedState(model::retry)
            is Load.Ready -> Content(graph, model, load.value, nav, list, bottom)
        }
        ToastHost(toast, Modifier.align(Alignment.BottomCenter).padding(bottom = bottom + 12.dp))
    }
    if (ignoredOpen) IgnoredSheet(graph, nav.openMessage) { ignoredOpen = false }
    if (arranging) ArrangeSheet(graph, model) { arranging = false }
    if (hiddenOpen && ui != null) AppSheet({ hiddenOpen = false }, title = stringResource(R.string.plan_hidden)) {
        ui.hidden.forEachIndexed { i, account ->
            SettingRow(
                account.name, value = account.kindAndEnding(), leading = { BankMark(account.name) }, divider = i > 0,
                trailing = { TextAction(stringResource(DesignR.string.common_show), { model.hide(account.id, false); if (ui.hidden.size == 1) hiddenOpen = false }) },
            )
        }
    }
}

internal val MoneySection.label: Int
    get() = when (this) {
        MoneySection.SAVINGS -> R.string.plan_savings_accounts
        MoneySection.CURRENT -> R.string.plan_current_accounts
        MoneySection.BANK -> R.string.plan_other_accounts
        MoneySection.CREDIT_CARDS -> R.string.plan_credit_cards
        MoneySection.DEBIT_CARDS -> R.string.plan_debit_cards
        MoneySection.WALLETS -> R.string.plan_wallets
        MoneySection.LOANS -> R.string.plan_loans
        MoneySection.TO_PAY -> DesignR.string.common_to_pay
        MoneySection.UNREAD -> R.string.plan_not_recognised
        MoneySection.RECENT -> R.string.plan_recent
        MoneySection.CLOSED -> R.string.plan_closed_accounts
    }

/** The parts of the page: drag one to its place, or switch it off. */
@Composable
private fun ArrangeSheet(graph: AppGraph, model: MoneyModel, onDismiss: () -> Unit) {
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val money = settings.money
    AppSheet(onDismiss, title = stringResource(R.string.plan_arrange)) {
        ReorderList(money.order, { it }, { order -> model.arrange { it.copy(sections = order) } }) { section, handle, _ ->
            val name = stringResource(section.label)
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                ReorderGrip(handle)
                AppText(name, Modifier.weight(1f).padding(start = 4.dp), AppTheme.type.bodyMedium)
                AppToggle(section !in money.sectionsOff, { on -> model.arrange { it.copy(sectionsOff = if (on) it.sectionsOff - section else it.sectionsOff + section) } }, Modifier.semantics { contentDescription = name })
            }
        }
    }
}

@Composable
private fun Content(graph: AppGraph, model: MoneyModel, ui: MoneyUi, nav: MoneyNav, list: LazyListState, bottom: Dp) {
    val dates = rememberDates(graph.clock, ui.use24Hour)
    var fixing by rememberSaveable { mutableStateOf<String?>(null) }
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    var correcting by rememberSaveable { mutableStateOf<String?>(null) }
    var typing by rememberSaveable { mutableStateOf<String?>(null) }
    val missing = ui.system.missing(alerts = false)
    val motion = AppTheme.motion
    val gap = Modifier.padding(top = 10.dp)
    LazyColumn(
        Modifier.widthIn(max = PageWidth).fillMaxSize(), list, PaddingValues(start = 12.dp, end = 12.dp, bottom = bottom + 20.dp),
    ) {
        if (missing != null) item("access") { AccessCard(missing, graph.system, gap) }
        if (ui.reading != null) item("reading") { Reading(ui.reading, Modifier) }
        if (ui.low != null && ui.balances && !ui.hideAmounts) item("low") { LowBalanceCard(ui.low, dates, ui.today, { nav.openMessage(ui.low.entry.messageId) }, gap) }
        for (section in ui.sections) when (section) {
            MoneySection.TO_PAY -> if (ui.toPay.isNotEmpty()) item("pay") {
                val context = LocalContext.current
                val sum = ui.toPay.main(remember(context) { homeCurrency(context) })
                AppCard(gap) { SettingRow(stringResource(DesignR.string.common_to_pay), onClick = nav.openReminders, trailing = {
                    if (sum != null) Column(horizontalAlignment = Alignment.End) {
                        AmountText(sum, ui.hideAmounts)
                        // Bills in other money, small, as on Reminders.
                        if (!ui.hideAmounts) ui.toPay.forEach { if (it !== sum) AppText(it.text(), color = AppTheme.colors.inkSoft, style = AppTheme.type.meta, maxLines = 1) }
                    }
                }) }
            }
            MoneySection.UNREAD -> if (!ui.empty && ui.notRecognised.isNotEmpty()) item("unread") {
                val first = ui.notRecognised.first()
                NotRecognisedCard(
                    first, ui.hideAmounts, dates, ui.today, ui.notRecognised.size, { nav.openMessage(first.message.id) }, nav.openNotRecognised,
                    onFix = { fixing = first.message.id.value }, onCorrect = { fix, keep -> model.correct(first.message.id, fix, keep) },
                    Modifier.animateItem(if (motion.off) null else motion.fade(), null, if (motion.off) null else motion.fade()).then(gap),
                )
            }
            MoneySection.RECENT -> recent(ui, dates, nav, { category = it.messageId.value }, { entry, incoming -> model.correct(entry.messageId, Correction(incoming = incoming), false) }, model::more)
            else -> {
                val accounts = ui.accounts[section].orEmpty()
                if (accounts.isNotEmpty()) item("band-$section", "band") { SectionBand(stringResource(section.label), Modifier.then(gap).cardSlice(first = true, last = false, band = true)) }
                itemsIndexed(accounts, key = { _, it -> "account-" + it.id.value }, contentType = { _, _ -> "account" }) { i, account ->
                    AccountRow(
                        account, ui.dues[account.id], ui.hideAmounts, ui.balances, dates, ui.today, i > 0, { nav.openAccount(account.id) }, { typing = account.id.value },
                        Modifier.cardSlice(first = false, last = i == accounts.lastIndex),
                    )
                }
            }
        }
        if (ui.empty && ui.reading == null && missing == null) item("empty") {
            EmptyState(
                stringResource(R.string.plan_no_money), LineIcons.Wallet.ref,
                action = if (ui.notRecognised.isNotEmpty()) stringResource(R.string.plan_review_messages) else null,
                onAction = nav.openNotRecognised,
            )
        }
        if (!ui.empty) item("foot") { Box(Modifier.fillMaxWidth().padding(top = 6.dp), Alignment.Center) { SpendSenseLine(nav.openSpendSense) } }
    }
    ui.notRecognised.firstOrNull { it.message.id.value == fixing }?.let { item ->
        FixSheet(item, { fixing = null }) { fix -> model.correct(item.message.id, fix, false) }
    }
    EntrySheets(ui.recent.entries, ui.all, category, correcting, { category = it }, { correcting = it }, model::correct)
    ui.all.firstOrNull { it.id.value == typing }?.let { account -> KindSheet(account, { typing = null }) { model.kind(account.id, it) } }
}

/** The sheets of one payment: its category, and all its details. */
@Composable
internal fun EntrySheets(
    entries: List<MoneyEntry>, accounts: List<MoneyAccount>, category: String?, correcting: String?,
    onCategory: (String?) -> Unit, onCorrecting: (String?) -> Unit, correct: (MessageId, Correction, Boolean) -> Unit,
) {
    entries.firstOrNull { it.messageId.value == category }?.let { entry ->
        CategorySheet(entry, { onCategory(null) }, { onCorrecting(entry.messageId.value) }) { icon, always -> correct(entry.messageId, Correction(spendCategory = icon.key), always) }
    }
    entries.firstOrNull { it.messageId.value == correcting }?.let { entry ->
        CorrectSheet(entry, accounts, { onCorrecting(null) }) { fix, keep -> correct(entry.messageId, fix, keep) }
    }
}

/** Day by day, one card for each day. */
private fun LazyListScope.recent(ui: MoneyUi, dates: Dates, nav: MoneyNav, onCategory: (MoneyEntry) -> Unit, onDirection: (MoneyEntry, Boolean) -> Unit, more: () -> Unit) {
    val days = ui.recent.entries.groupBy { dates.date(it.at) }.entries.sortedByDescending { it.key }
    for ((day, entries) in days) {
        item("day-$day", "band") { SectionBand(dates.near(day, ui.today), Modifier.padding(top = 10.dp).cardSlice(first = true, last = false, band = true)) }
        itemsIndexed(entries, key = { _, it -> "entry-" + it.messageId.value }, contentType = { _, _ -> "entry" }) { i, entry ->
            val motion = AppTheme.motion
            EntryRow(
                entry, ui.hideAmounts, dates, ui.today, i > 0, { nav.openMessage(entry.messageId) }, { onCategory(entry) }, { onDirection(entry, it) },
                Modifier.animateItem(if (motion.off) null else motion.fade(), null, if (motion.off) null else motion.fade())
                    .cardSlice(first = false, last = i == entries.lastIndex),
                byDay = true,
            )
        }
    }
    if (ui.recent.more) item("more") { Box(Modifier.fillMaxWidth(), Alignment.Center) { TextAction(stringResource(R.string.plan_show_more), more) } }
}

@Composable
private fun SpendSenseLine(onClick: () -> Unit) {
    val colors = AppTheme.colors
    Row(
        Modifier.tap(stringResource(R.string.plan_open_play), onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 8.dp),
        Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
    ) {
        AppText(stringResource(DesignR.string.common_try_our_expense_tracker), { colors.onAccentSoft }, Modifier.weight(1f, fill = false), AppTheme.type.label, align = TextAlign.Center)
        AppIcon(LineIcons.OpenExternal, { colors.onAccentSoft }, size = 16.dp)
    }
}
