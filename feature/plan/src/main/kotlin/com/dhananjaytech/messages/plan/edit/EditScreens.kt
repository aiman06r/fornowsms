package com.dhananjaytech.messages.plan.edit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.component.Page
import com.dhananjaytech.messages.design.component.PageHeader
import com.dhananjaytech.messages.design.component.smallTap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.phone.rememberOwnerKey
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.plan.common.AskForAlarms
import com.dhananjaytech.messages.plan.common.FailedState
import com.dhananjaytech.messages.plan.common.Load
import com.dhananjaytech.messages.plan.common.LockedMoney
import com.dhananjaytech.messages.plan.common.attempt
import com.dhananjaytech.messages.plan.common.failure
import com.dhananjaytech.messages.plan.common.moneyLocked
import com.dhananjaytech.messages.plan.common.shouldAskForAlarms
import com.dhananjaytech.messages.plan.reminders.PageWidth
import com.dhananjaytech.messages.plan.text.Dates
import com.dhananjaytech.messages.plan.text.homeCurrency
import com.dhananjaytech.messages.plan.text.rememberDates
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
private fun graphDates(graph: AppGraph): Dates {
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    return rememberDates(graph.clock, settings.language.use24Hour)
}

@Composable
private fun rememberForm(start: EditStart, zone: ZoneId, shown: String? = null): EditForm {
    val context = LocalContext.current
    val home = remember(context) { homeCurrency(context) }
    return rememberSaveable(saver = EditForm.saver(start, zone, home, shown)) { EditForm(start, zone, home, shown) }
}

@Composable
private fun UnlockSource(graph: AppGraph) {
    val unlock = stringResource(DesignR.string.common_unlock)
    AppButton(unlock, rememberOwnerKey(unlock) { graph.lock.unlock(LockScope.CHOSEN_CHATS) }, icon = LineIcons.Lock)
}

/** Editing in place, over the list. [name] is what the card calls the reminder. */
@Composable
internal fun EditSheet(graph: AppGraph, id: ReminderId?, day: LocalDate?, name: String?, openMessage: (MessageId) -> Unit, onDismiss: () -> Unit) {
    val dates = graphDates(graph)
    var retry by remember { mutableIntStateOf(0) }
    // The SMS opens over this page. The sheet goes down then, and comes back with what was typed.
    var reading by rememberSaveable { mutableStateOf(false) }
    var down by rememberSaveable { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) { reading = false; down = false; onPauseOrDispose { } }
    val draft = rememberSaveableStateHolder()
    // The sheet opens with its content, so it does not grow while it rises.
    when (val load = rememberEditStart(graph, id, null, day, dates.zone, retry)) {
        null -> if (!down) AppSheet(onDismiss, title = stringResource(DesignR.string.common_locked)) { UnlockSource(graph) }
        Load.Loading -> Unit
        Load.Failed -> {
            // Ignored or deleted meanwhile, for example on the page of its SMS: nothing is left to edit.
            val gone by produceState<Boolean?>(null, retry) { attempt({ value = false }) { value = id != null && graph.reminders.reminder(id).first() == null } }
            if (gone == true) LaunchedEffect(Unit) { onDismiss() } else if (gone == false) AppSheet(onDismiss) { FailedState({ retry++ }) }
        }
        is Load.Ready -> draft.SaveableStateProvider("form") {
            val form = rememberForm(load.value, dates.zone, name)
            if (!down) AppSheet({ if (reading) down = true else onDismiss() }, title = if (load.value.isNew) stringResource(DesignR.string.common_new_reminder) else name ?: load.value.reminder.title, scrolls = false) { closer ->
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    EditFields(graph, form, remember { graph.clock.now() }, graph.clock::now, dates) { reading = form.changed; closer.act { openMessage(it) } }
                }
                EditButtons(graph, form, Modifier.padding(top = 12.dp)) { then -> closer.close(then) }
            }
        }
    }
}

/** The same form as a page, for a reminder made from a message. */
@Composable
internal fun EditPage(graph: AppGraph, back: () -> Unit, modifier: Modifier, id: ReminderId?, fromMessage: MessageId?, openMessage: ((MessageId) -> Unit)? = null) {
    val dates = graphDates(graph)
    var retry by remember { mutableIntStateOf(0) }
    val load = rememberEditStart(graph, id, fromMessage, null, dates.zone, retry)
    val start = (load as? Load.Ready)?.value
    val draft = rememberSaveableStateHolder()
    Page(modifier) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)), horizontalAlignment = Alignment.CenterHorizontally) {
            val title = when {
                load == null -> stringResource(DesignR.string.common_locked)
                start == null || start.isNew -> stringResource(DesignR.string.common_new_reminder)
                else -> start.reminder.title
            }
            PageHeader(title, Modifier.widthIn(max = PageWidth), onBack = back)
            when {
                load == null -> UnlockSource(graph)
                load is Load.Failed -> FailedState({ retry++ })
                start != null -> draft.SaveableStateProvider("form") {
                    val form = rememberForm(start, dates.zone)
                    val gone = { then: () -> Unit -> back(); then() }
                    // The form stays in memory behind the lock, with everything typed.
                    if (start.payment && moneyLocked(graph)) LockedMoney(graph)
                    else Column(Modifier.weight(1f).widthIn(max = PageWidth).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                        EditFields(graph, form, remember { graph.clock.now() }, graph.clock::now, dates, openMessage)
                    }
                    if (!(start.payment && moneyLocked(graph))) EditButtons(
                        graph, form,
                        Modifier.widthIn(max = PageWidth).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)).padding(horizontal = 16.dp, vertical = 12.dp), gone,
                    )
                }
            }
        }
    }
}

/** Ignore or Delete, and Save. What the app made of an SMS can only be ignored: a deleted one would leave no trace of the mistake. A problem is said here and the form stays open with everything typed. */
@Composable
private fun EditButtons(graph: AppGraph, form: EditForm, modifier: Modifier, close: (then: () -> Unit) -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf<Int?>(null) }
    var asking by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val haptics = AppTheme.haptics
    fun run(asks: Boolean, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            failed = failure(block)
            // Still busy while it asks: the reminder is saved, a second Save would make another one.
            if (failed == null && asks) asking = true
            else {
                busy = false
                if (failed == null) close { }
            }
        }
    }
    if (asking) AskForAlarms(graph.system) { asking = false; close { } }
    Column(modifier, Arrangement.spacedBy(10.dp)) {
        failed?.let { AppText(stringResource(it), Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Assertive }, AppTheme.type.label, AppTheme.colors.error) }
        val reminder = form.start.reminder
        val ignores = !form.start.isNew && reminder.byApp
        // At large text two words do not fit side by side in every language.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), maxItemsInEachRow = if (ignores && AppTheme.bigText) 1 else 2) {
            if (ignores) AppButton(stringResource(DesignR.string.common_ignore), { run(asks = false) { graph.ignored.ignore(reminder.id) } }, Modifier.weight(1f), ButtonKind.Quiet)
            else if (!form.start.isNew) DeleteButton { run(asks = false) { graph.reminders.delete(reminder.id) } }
            AppButton(stringResource(DesignR.string.common_save), { haptics.confirm(); run(asks = form.time != null && context.shouldAskForAlarms(graph.system.state.value)) { graph.keep(form) } }, Modifier.weight(1f), enabled = form.canSave)
        }
    }
}

@Composable
private fun DeleteButton(onClick: () -> Unit) {
    val colors = AppTheme.colors
    val label = stringResource(DesignR.string.common_delete)
    Box(Modifier.smallTap(label, onClick = onClick).size(56.dp, 44.dp).drawBehind { drawRect(colors.track) }.semantics { contentDescription = label }, Alignment.Center) {
        AppIcon(LineIcons.Trash, size = 21.dp)
    }
}
