package com.dhananjaytech.messages.plan.reminders

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppMenu
import com.dhananjaytech.messages.design.component.MenuItem
import com.dhananjaytech.messages.design.component.Page
import com.dhananjaytech.messages.design.component.PageHeader
import com.dhananjaytech.messages.design.component.RoundButton
import com.dhananjaytech.messages.design.component.SegmentedSwitch
import com.dhananjaytech.messages.design.component.ToastHost
import com.dhananjaytech.messages.design.component.rememberScrollToStart
import com.dhananjaytech.messages.design.component.rememberToastState
import com.dhananjaytech.messages.design.glass.DockButton
import com.dhananjaytech.messages.design.glass.DockContent
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.switchTravel
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.plan.R
import com.dhananjaytech.messages.plan.RemindersNav
import com.dhananjaytech.messages.plan.common.DockLink
import com.dhananjaytech.messages.plan.common.FailedState
import com.dhananjaytech.messages.plan.common.Load
import com.dhananjaytech.messages.plan.common.TellProblems
import com.dhananjaytech.messages.plan.common.clearOfBars
import com.dhananjaytech.messages.plan.common.closedChats
import com.dhananjaytech.messages.plan.common.isLow
import com.dhananjaytech.messages.plan.common.kindColours
import com.dhananjaytech.messages.plan.common.moneyLocked
import com.dhananjaytech.messages.plan.ignored.IgnoredSheet
import com.dhananjaytech.messages.plan.edit.EditSheet
import com.dhananjaytech.messages.plan.text.rememberDates
import java.time.LocalDate

/** What the edit sheet shows. */
private const val NEW = "\u0000new"

@Composable
internal fun RemindersPage(graph: AppGraph, nav: RemindersNav, modifier: Modifier, contentPadding: PaddingValues, onScrolled: (Boolean) -> Unit) {
    val model = viewModel { RemindersModel(graph) }
    val state by model.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var newDay by rememberSaveable { mutableStateOf<Long?>(null) }
    var menu by rememberSaveable { mutableStateOf(false) }
    var ignoredOpen by rememberSaveable { mutableStateOf(false) }
    val ignores by model.ignores.collectAsStateWithLifecycle()
    val toast = rememberToastState()
    TellProblems(model.problems, toast)
    val ready = (state as? Load.Ready)?.value
    // Money is locked: its figures do not stand on the reminders either.
    val covered = moneyLocked(graph) || ready?.hideAmounts != false
    val closed = closedChats(graph)
    val context = LocalContext.current
    val naming = remember(model, covered, closed, context, LocalConfiguration.current) { Naming(model, context, covered, closed) }
    val add: (LocalDate?) -> Unit = { newDay = it?.toEpochDay(); editing = NEW }
    val newReminder = stringResource(DesignR.string.common_new_reminder)
    // The plus is there before the reminders are.
    if (ready == null) DockContent(DockButton(LineIcons.Plus, newReminder) { add(null) })
    val bottom = contentPadding.calculateBottomPadding()
    Page(modifier) {
        Column(
            Modifier.fillMaxSize().clearOfBars(contentPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val doneCount = ready?.done?.count ?: 0
            val tabs = listOf(
                stringResource(R.string.plan_upcoming),
                if (doneCount > 0) stringResource(R.string.plan_done_count, doneCount) else stringResource(R.string.plan_done),
            )
            val choose: (Int) -> Unit = { if (it != tab) { model.stopFarewells(); tab = it } }
            // On a phone on its side the switch moves into the header.
            val low = isLow()
            PageHeader(stringResource(DesignR.string.common_reminders), Modifier.widthIn(max = PageWidth), actions = {
                if (low) SegmentedSwitch(tabs, tab, choose, Modifier.width(280.dp))
                if (ignores) Box {
                    RoundButton(LineIcons.More, stringResource(DesignR.string.common_more), { menu = true })
                    AppMenu(menu, { menu = false }, listOf(MenuItem(stringResource(DesignR.string.common_ignored), LineIcons.Close) { ignoredOpen = true }))
                }
            })
            if (!low) SegmentedSwitch(tabs, tab, choose, Modifier.widthIn(max = PageWidth).fillMaxWidth().padding(horizontal = 12.dp))
            when (val load = state) {
                Load.Loading -> Unit
                Load.Failed -> FailedState(model::retry)
                is Load.Ready -> {
                    val ui = remember(load.value, covered) { load.value.copy(hideAmounts = covered) }
                    val dates = rememberDates(graph.clock, ui.use24Hour)
                    val colours = kindColours(ui.categories)
                    val doneList = rememberLazyListState()
                    val agenda = rememberAgendaState(ui, dates.zone, model.leaving)
                    val current = if (tab == 0) agenda.sync.list else doneList
                    val scrollHome = rememberScrollToStart(current)
                    DockLink(
                        current, onScrolled,
                        if (tab == 0 && agenda.agenda.isEmpty && ui.reading == null) null
                        else DockButton(LineIcons.Plus, newReminder) { add(agenda.sync.selected.takeIf { tab == 0 && it != ui.today }) },
                    ) { motion ->
                        if (tab == 0) agenda.sync.top(ui.today, agenda.map, motion, scrollHome) else scrollHome(motion)
                    }
                    Box(Modifier.fillMaxSize()) {
                        val motion = AppTheme.motion
                        AnimatedContent(tab, transitionSpec = { motion.switchTravel(targetState > initialState) }, contentAlignment = Alignment.TopCenter, label = "reminders") { shown ->
                            if (shown == 0) {
                                Upcoming(graph, model, ui, naming, agenda, dates, colours, bottom, onEdit = { editing = it.id.value }, onAdd = add, openMessage = nav.openMessage, sendText = nav.sendText)
                            } else {
                                DoneList(ui, naming, doneList, dates, colours, bottom, open = nav.openMessage, reopen = model::reopen, pay = model::settle, away = model::remove)
                            }
                        }
                    }
                }
            }
        }
        editing?.let { id ->
            EditSheet(graph, if (id == NEW) null else ReminderId(id), newDay?.let(LocalDate::ofEpochDay), ready?.agenda?.find(ReminderId(id))?.let(naming::of)?.title, nav.openMessage) { editing = null }
        }
        if (ignoredOpen) IgnoredSheet(graph, nav.openMessage) { ignoredOpen = false }
        ToastHost(toast, Modifier.align(Alignment.BottomCenter).padding(bottom = bottom + 12.dp))
    }
}

/** Lists stay readable on a tablet and on a phone on its side. */
internal val PageWidth = 640.dp
