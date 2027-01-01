package com.dhananjaytech.messages.plan.money

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.EmptyState
import com.dhananjaytech.messages.design.component.Page
import com.dhananjaytech.messages.design.component.PageHeader
import com.dhananjaytech.messages.design.component.SectionBand
import com.dhananjaytech.messages.design.component.SmallButton
import com.dhananjaytech.messages.design.component.TextAction
import com.dhananjaytech.messages.design.component.ToastHost
import com.dhananjaytech.messages.design.component.cardSlice
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.rememberToastState
import com.dhananjaytech.messages.design.component.rowDivider
import com.dhananjaytech.messages.design.component.smallTap
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.text.rememberTextSize
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MoneyAccount
import com.dhananjaytech.messages.model.NotRecognised
import com.dhananjaytech.messages.model.SavedCorrection
import com.dhananjaytech.messages.plan.R
import com.dhananjaytech.messages.plan.common.FailedState
import com.dhananjaytech.messages.plan.common.Load
import com.dhananjaytech.messages.plan.common.LockedMoney
import com.dhananjaytech.messages.plan.common.Problems
import com.dhananjaytech.messages.plan.common.TellProblems
import com.dhananjaytech.messages.plan.common.loadFlow
import com.dhananjaytech.messages.plan.common.moneyLocked
import com.dhananjaytech.messages.plan.common.spendPicture
import com.dhananjaytech.messages.plan.common.whileMoneyOpen
import com.dhananjaytech.messages.plan.edit.Chips
import com.dhananjaytech.messages.plan.reminders.PageWidth
import com.dhananjaytech.messages.plan.text.Dates
import com.dhananjaytech.messages.plan.text.guess
import com.dhananjaytech.messages.plan.text.rememberDates
import com.dhananjaytech.messages.plan.text.text
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn

/** A bank message the app could not read, with the most likely answer one tap away. */
@Composable
internal fun NotRecognisedCard(
    item: NotRecognised, hidden: Boolean, dates: Dates, today: LocalDate, count: Int, onOpen: () -> Unit, onAll: (() -> Unit)?,
    onFix: () -> Unit, onCorrect: (Correction, Boolean) -> Unit, modifier: Modifier = Modifier,
) {
    val colors = AppTheme.colors
    val from = stringResource(DesignR.string.common_pair, item.senderTitle, dates.day(dates.date(item.message.at), today))
    val guess = remember(item.message.body) { guess(item.message.body) }
    AppCard(modifier) {
        Column(Modifier.fillMaxWidth().tap(stringResource(R.string.plan_open_message), onClick = onOpen).padding(14.dp), Arrangement.spacedBy(12.dp)) {
            if (onAll == null) AppText(from, style = AppTheme.type.cardTitle)
            else Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                AppIcon(LineIcons.Help, size = 22.dp, tint = colors.warn)
                AppText(stringResource(R.string.plan_not_recognised), Modifier.weight(1f), AppTheme.type.cardTitle)
                if (!AppTheme.bigText) AppText(from, Modifier.widthIn(max = 160.dp), AppTheme.type.meta, colors.inkSoft, align = TextAlign.End)
            }
            if (onAll != null && AppTheme.bigText) AppText(from, style = AppTheme.type.meta, color = colors.inkSoft)
            // The message holds the amount too.
            AppText(if (hidden) masked(item.message.body) else item.message.body, style = AppTheme.type.words, maxLines = 6)
            Chips {
                if (guess != null && !hidden) AnswerButton(stringResource(if (guess.incoming) R.string.plan_yes_received else R.string.plan_yes_paid, guess.amount.text())) {
                    onCorrect(Correction(amount = guess.amount, incoming = guess.incoming), false)
                }
                SmallButton(stringResource(DesignR.string.common_fix), onFix)
                SmallButton(stringResource(R.string.plan_not_money), { onCorrect(Correction(notMoney = true), false) })
            }
            if (onAll != null && count > 1) TextAction(stringResource(R.string.plan_see_all, count), onAll)
        }
    }
}

/** "Yes, received ₹1,23,456": at 200% text on a small phone the words get smaller, so that none is cut. */
@Composable
private fun AnswerButton(text: String, onClick: () -> Unit) {
    if (!AppTheme.bigText) return SmallButton(text, onClick, soft = true)
    val words = rememberTextSize(remember(text) { AnnotatedString(text) }, AppTheme.type.buttonSmall, maxLines = 1).width
    BoxWithConstraints {
        // 12 dp on both sides of the words, and a little for rounding.
        val part = ((maxWidth - 26.dp) / words).coerceIn(0.4f, 1f)
        val now = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides if (part < 1f) Density(now.density, now.fontScale * part) else now) { SmallButton(text, onClick, soft = true) }
    }
}

internal fun masked(body: String): String = body.replace(Regex("\\d"), "•")

internal data class UnreadUi(val items: List<NotRecognised>, val corrections: List<SavedCorrection>, val accounts: List<MoneyAccount>)

internal class NotRecognisedModel(private val graph: AppGraph) : ViewModel() {
    private val retries = MutableStateFlow(0)
    val problems = Problems(viewModelScope)
    val state = graph.whileMoneyOpen(Load.Loading) {
        loadFlow(retries) {
            // The same SIM as on the page of Money, whose card counts them.
            val filter = combine(graph.settings.settings, graph.sims.sims) { settings, sims -> usable(settings.sims.filter, sims) }.distinctUntilChanged()
            combine(graph.money.notRecognised, graph.money.corrections, graph.money.accounts, filter) { items, corrections, accounts, sim ->
                UnreadUi(items.filter { it.message.simId.matches(sim) }.sortedByDescending { it.message.at }, corrections.sortedByDescending { it.madeAt }, accounts)
            }
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Load.Loading)

    fun retry() { retries.value++ }
    fun correct(id: MessageId, fix: Correction, keep: Boolean) = act { graph.money.correct(id, fix, keep) }
    fun forget(id: String) = act { graph.money.forget(id) }
    private fun act(block: suspend () -> Unit) = problems.run(block)
}

/** Messages that need an answer, and the answers the app has remembered. */
@Composable
internal fun NotRecognisedPage(graph: AppGraph, back: () -> Unit, openMessage: (MessageId) -> Unit, modifier: Modifier) {
    Page(modifier) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)), horizontalAlignment = Alignment.CenterHorizontally) {
            PageHeader(stringResource(R.string.plan_not_recognised), Modifier.widthIn(max = PageWidth), onBack = back)
            if (moneyLocked(graph)) LockedMoney(graph) else Unlocked(graph, openMessage)
        }
    }
}

@Composable
private fun Unlocked(graph: AppGraph, openMessage: (MessageId) -> Unit) {
    val model = viewModel { NotRecognisedModel(graph) }
    val state by model.state.collectAsStateWithLifecycle()
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val dates = rememberDates(graph.clock, settings.language.use24Hour)
    val today = dates.date(graph.clock.now())
    val hidden = settings.money.hideAmounts
    var fixing by rememberSaveable { mutableStateOf<String?>(null) }
    val toast = rememberToastState()
    TellProblems(model.problems, toast)
    val motion = AppTheme.motion
    Box(Modifier.fillMaxSize(), Alignment.TopCenter) {
        when (val load = state) {
            Load.Loading -> Unit
            Load.Failed -> FailedState(model::retry)
            is Load.Ready -> {
                val ui = load.value
                LazyColumn(
                    Modifier.widthIn(max = PageWidth).fillMaxSize(),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 20.dp + WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()),
                ) {
                    if (ui.items.isEmpty()) item("empty") { EmptyState(stringResource(R.string.plan_all_recognised), LineIcons.Check.ref) }
                    items(ui.items, key = { "item-" + it.message.id.value }) { item ->
                        NotRecognisedCard(
                            item, hidden, dates, today, 1, { openMessage(item.message.id) }, null, { fixing = item.message.id.value },
                            { fix, keep -> model.correct(item.message.id, fix, keep) },
                            Modifier.animateItem(if (motion.off) null else motion.fade(), if (motion.full) motion.tween(200) else null, if (motion.off) null else motion.fade()).padding(bottom = 10.dp),
                        )
                    }
                    if (ui.corrections.isNotEmpty()) item("band") { SectionBand(stringResource(R.string.plan_corrections), Modifier.cardSlice(first = true, last = false, band = true)) }
                    itemsIndexed(ui.corrections, key = { _, it -> "fix-" + it.id }) { i, saved ->
                        CorrectionRow(saved, ui.accounts, hidden, i > 0, { model.forget(saved.id) }, Modifier.cardSlice(false, i == ui.corrections.lastIndex))
                    }
                }
                ui.items.firstOrNull { it.message.id.value == fixing }?.let { item ->
                    FixSheet(item, { fixing = null }) { fix -> model.correct(item.message.id, fix, false) }
                }
            }
        }
        ToastHost(toast, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)).padding(bottom = 12.dp))
    }
}

/** "DMart: Groceries", with a way to make the app forget it. */
@Composable
private fun CorrectionRow(saved: SavedCorrection, accounts: List<MoneyAccount>, hidden: Boolean, divider: Boolean, onForget: () -> Unit, modifier: Modifier) {
    val colors = AppTheme.colors
    val fix = saved.correction
    val what = buildList {
        if (fix.notMoney) add(stringResource(R.string.plan_not_money))
        fix.spendCategory?.let { add(stringResource(spendPicture(it).label)) }
        fix.incoming?.let { add(stringResource(if (it) DesignR.string.common_received else R.string.plan_paid)) }
        fix.amount?.takeIf { !hidden }?.let { add(it.text()) }
        fix.counterparty?.let(::add)
        fix.accountId?.let { id -> accounts.firstOrNull { it.id == id }?.name?.let(::add) }
    }.joinToString(", ")
    val name = saved.counterparty ?: saved.senderKey
    val forget = stringResource(R.string.plan_forget_named, name)
    Row(modifier.fillMaxWidth().rowDivider(divider, start = 14.dp).padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            AppText(name, style = AppTheme.type.bodyMedium)
            AppText(what, { colors.inkSoft }, style = AppTheme.type.sub)
        }
        Box(Modifier.smallTap(forget, onClick = onForget).size(40.dp).semantics { contentDescription = forget }, Alignment.Center) { AppIcon(LineIcons.Trash, size = 20.dp) }
    }
}
