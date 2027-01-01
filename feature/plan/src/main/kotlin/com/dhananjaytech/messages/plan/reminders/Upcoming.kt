package com.dhananjaytech.messages.plan.reminders

import android.icu.text.NumberFormat
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.WholeWords
import com.dhananjaytech.messages.design.component.EmptyState
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.component.capped
import com.dhananjaytech.messages.design.component.reach
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.component.withText
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.FileAway
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.IndexState
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.plan.R
import com.dhananjaytech.messages.plan.common.AccessCard
import com.dhananjaytech.messages.plan.common.AmountText
import com.dhananjaytech.messages.plan.common.KindColours
import com.dhananjaytech.messages.plan.common.missing
import com.dhananjaytech.messages.plan.common.moneyLocked
import com.dhananjaytech.messages.plan.common.rememberMoneyKey
import com.dhananjaytech.messages.plan.text.Dates
import com.dhananjaytech.messages.plan.text.homeCurrency
import com.dhananjaytech.messages.plan.text.main
import com.dhananjaytech.messages.plan.text.text
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.max

/** The days on show, and the strip and list that follow each other. */
@Stable
internal class AgendaState(val agenda: Agenda, val map: StripMap, val sync: AgendaSync)

@Composable
internal fun rememberAgendaState(ui: RemindersUi, zone: ZoneId, leaving: Map<ReminderId, Reminder>): AgendaState {
    val parting = leaving.values.toList()
    val agenda = remember(ui.agenda, parting, zone) { ui.agenda.keeping(parting, zone) }
    val length = max(366, agenda.days.lastOrNull()?.let { (it.date.toEpochDay() - ui.today.toEpochDay()).toInt() + 1 } ?: 0)
    val map = rememberStripMap(ui.today, length)
    val sync = rememberAgendaSync(ui.today, map)
    return AgendaState(agenda, map, sync)
}

@Composable
internal fun Upcoming(
    graph: AppGraph, model: RemindersModel, ui: RemindersUi, naming: Naming, state: AgendaState, dates: Dates, colours: KindColours,
    bottom: Dp, onEdit: (Reminder) -> Unit, onAdd: (LocalDate?) -> Unit, openMessage: (MessageId) -> Unit, sendText: ((String) -> Unit)?,
) {
    val motion = AppTheme.motion
    val sync = state.sync
    val world = remember(ui, dates, colours, onEdit, sendText) {
        CardWorld(
            ui.now, ui.today, dates, colours, ui.hideAmounts, onEdit, { model.finish(it.id) }, { model.reopen(it.id) }, openMessage,
            model::now, { it, until -> model.snooze(it.id, until) }, model::remove, sendText,
        )
    }
    val agenda = remember(state.agenda, sync.empty) { state.agenda.showing(sync.empty) }
    val missing = ui.system.missing(alerts = true)
    val head = listOfNotNull("access".takeIf { missing != null }, "reading".takeIf { ui.reading != null }, "pay".takeIf { ui.toPay.isNotEmpty() })
    SideEffect { sync.show(agenda, head.size) }
    DisposableEffect(model) { onDispose { model.stopFarewells() } }
    LaunchedEffect(sync) {
        sync.list.interactionSource.interactions.collect {
            if (it is DragInteraction.Start) {
                sync.release()
                model.stopFarewells()
            }
        }
    }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (ui.dateStrip) {
            val dots = remember(state.agenda) { state.agenda.days.associate { day -> day.date to day.items.map { it.kind } } }
            DateStrip(
                state.map, sync.strip, sync.selected, ui.today, dots, colours, dates,
                { day -> sync.go(day, day in dots, state.map, motion) },
                Modifier.widthIn(max = PageWidth).padding(top = 10.dp),
            )
        }
        LazyColumn(
            Modifier.widthIn(max = PageWidth).fillMaxSize().padding(top = 6.dp).graphicsLayer { alpha = if (motion.off) 1f else sync.opacity },
            state = sync.list, contentPadding = PaddingValues(bottom = bottom + 16.dp),
        ) {
            items(head.size, key = { head[it] }, contentType = { head[it] }) { i ->
                val place = Modifier.agendaItem(this)
                when (head[i]) {
                    "access" -> AccessCard(missing!!, graph.system, place.padding(horizontal = 12.dp, vertical = 6.dp))
                    "reading" -> ui.reading?.let { Reading(it, place) }
                    else -> {
                        val locked = moneyLocked(graph)
                        val key = rememberMoneyKey(graph)
                        val first = { ui.bills.minBy { it.at ?: Long.MAX_VALUE }.day(dates.zone)?.let { sync.go(maxOf(it, ui.today), true, state.map, motion) } ?: sync.goUndated(motion) }
                        ToPay(ui, if (locked) key else ({ model.showAmounts(true) }), first, locked, place)
                    }
                }
            }
            items(agenda.rows.size, key = { agenda.rows[it].key }, contentType = { if (agenda.rows[it].reminder == null) "nothing" else "card" }) { i ->
                val row = agenda.rows[i]
                val place = Modifier.agendaItem(this)
                if (row.day == null) AgendaCard(row.reminder!!, naming, model, world, sync.list, place.padding(start = 12.dp + 46.dp.withText(1.35f), end = 12.dp))
                else Row(place.fillMaxWidth().padding(horizontal = 12.dp)) {
                    DayLabel(row, row.day, head.size + i, head.size + row.last, ui.today, dates, sync.list, model.leaving)
                    if (row.reminder == null) EmptyDay({ onAdd(row.day.date) }, Modifier.padding(bottom = 12.dp))
                    else AgendaCard(row.reminder, naming, model, world, sync.list, Modifier.weight(1f))
                }
            }
            if (agenda.isEmpty && ui.reading == null) item("empty", "empty") {
                EmptyState(
                    stringResource(R.string.plan_no_reminders), LineIcons.Bell.ref, Modifier.agendaItem(this), action = stringResource(R.string.plan_add_reminder),
                    onAction = { onAdd(null) }, celebration = model.cleared,
                )
            }
        }
    }
}

/** Neighbours move together when something goes and a new day fades in. */
@Composable
private fun Modifier.agendaItem(scope: LazyItemScope): Modifier {
    val motion = AppTheme.motion
    return with(scope) {
        this@agendaItem.animateItem(
            fadeInSpec = if (motion.off) null else motion.fade(),
            placementSpec = if (motion.full) motion.spring(Springs.Card, IntOffset.VisibilityThreshold) else null,
            fadeOutSpec = if (motion.off) null else motion.fade(),
        )
    }
}

@Composable
private fun AgendaCard(reminder: Reminder, naming: Naming, model: RemindersModel, world: CardWorld, list: LazyListState, modifier: Modifier) {
    val leaving = reminder.id in model.leaving
    FileAway(
        leaving, { model.gone(reminder.id) }, modifier, reminder.stamp(), if (reminder.payable) TileTint.Green else world.colours.of(reminder.kind),
        hurry = { list.isScrollInProgress },
    ) { struck ->
        ReminderCard(naming.named(reminder), world, struck, !leaving, Modifier.padding(bottom = 12.dp).fillMaxWidth())
    }
}

/**
 * The date beside the cards of its day. The first card carries it; when that one has left the screen, the card on top
 * does. So it stays in view while the cards of its day pass, and the end of the day takes it along. [index] is the row
 * of this card in the list, [last] the last one of the day.
 */
@Composable
private fun DayLabel(row: AgendaRow, day: AgendaDay, index: Int, last: Int, today: LocalDate, dates: Dates, list: LazyListState, leaving: Map<ReminderId, Reminder>) {
    val width = Modifier.width(46.dp.withText(1.35f))
    val near by remember(list, index, row.first) { derivedStateOf { row.first || index <= list.firstVisibleItemIndex + 2 } }
    if (!near) return Spacer(width)
    val colors = AppTheme.colors
    val now = day.date == today
    val going = day.items.isNotEmpty() && day.items.all { it.id in leaving }
    val shown = animateFloatAsState(if (going) 0f else 1f, AppTheme.motion.tween(if (going) 420 else 140), label = "day")
    val spoken = if (now) stringResource(DesignR.string.common_today) else dates.spoken(day.date)
    val tint = { if (now) colors.onAccentSoft else colors.inkSoft }
    Column(
        width.padding(end = 6.dp)
            // Beside more than one card it takes no height, so it never makes the first card's row higher.
            .layout { label, limits -> label.measure(limits).let { layout(it.width, if (row.first && index == last) it.height else 0) { it.place(0, 0) } } }
            .graphicsLayer {
                val seen = list.layoutInfo.visibleItemsInfo
                val offset = seen.firstOrNull { it.index == index }?.offset?.toFloat() ?: 0f
                val end = seen.lastOrNull { it.index <= last }?.let { it.offset + it.size } ?: 0
                val top = minOf(0f, end - size.height - 12.dp.toPx())
                translationY = if (offset >= 0) 0f else (if (row.first) max(top, offset) else top) - offset
                alpha = if (row.first || list.firstVisibleItemIndex == index) shown.value else 0f
            }
            .heightIn(max = 72.dp.withText(1.5f)).padding(top = 8.dp).clearAndSetSemantics { if (row.first) { heading(); contentDescription = spoken } },
        Arrangement.spacedBy(1.dp), Alignment.CenterHorizontally,
    ) {
        AppText(day.date.dayOfMonth.toString(), style = AppTheme.type.figure.capped(1.35f), color = { if (now) colors.onAccentSoft else colors.ink }, maxLines = 1)
        WholeWords(if (now) stringResource(DesignR.string.common_today) else dates.weekday(day.date), AppTheme.type.section.capped(1.2f), tint)
        if (day.date.monthValue != today.monthValue) AppText(dates.month(day.date), style = AppTheme.type.section.capped(1.2f), color = tint, maxLines = 1)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToPay(ui: RemindersUi, show: () -> Unit, first: () -> Unit, locked: Boolean, modifier: Modifier) {
    val colors = AppTheme.colors
    val hidden = ui.hideAmounts
    val label = stringResource(if (!hidden) R.string.plan_first_bill else if (locked) DesignR.string.common_unlock_money else R.string.plan_show_amounts)
    val context = LocalContext.current
    val home = remember(context) { homeCurrency(context) }
    val main = ui.toPay.main(home) ?: return
    Column(
        modifier.fillMaxWidth().padding(horizontal = 8.dp)
            .reach(Modifier.tap(label, onClick = if (hidden) show else first))
            .heightIn(min = 36.dp).padding(horizontal = 10.dp, vertical = 4.dp).semantics(mergeDescendants = true) { },
        Arrangement.Center,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            AppText(if (hidden) stringResource(DesignR.string.common_to_pay) else pluralStringResource(R.plurals.plan_bills_to_pay, ui.bills.size, ui.bills.size), { colors.inkSoft }, Modifier.weight(1f), AppTheme.type.value)
            key(main.currency) { AmountText(main, hidden, style = AppTheme.type.figureSmall, rolls = true) }
            if (hidden) AppIcon(if (locked) LineIcons.Lock else LineIcons.Eye, { colors.inkSoft }, size = 20.dp)
        }
        // Bills in other money, small. How many there are is hidden with the amounts.
        if (!hidden && ui.toPay.size > 1) FlowRow(Modifier.fillMaxWidth().padding(top = 3.dp), Arrangement.spacedBy(12.dp, Alignment.End), Arrangement.spacedBy(2.dp)) {
            ui.toPay.forEach { if (it !== main) AppText(it.text(), { colors.inkSoft }, style = AppTheme.type.meta, maxLines = 1) }
        }
    }
}

/** The first reading of the phone's messages. Reminders appear while it runs. */
@Composable
internal fun Reading(state: IndexState, modifier: Modifier) {
    val colors = AppTheme.colors
    val part = if (state.total > 0) (state.done.toFloat() / state.total).coerceIn(0f, 1f) else 0f
    val shown = animateFloatAsState(part, AppTheme.motion.tween(240), label = "reading")
    AppCard(modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
        Column(Modifier.padding(14.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(10.dp)) {
            val locale = LocalConfiguration.current.locales[0]
            val number = remember(locale) { NumberFormat.getIntegerInstance(locale) }
            val words = if (state.total > 0) stringResource(R.string.plan_reading_count, number.format(state.done), number.format(state.total)) else stringResource(DesignR.string.common_sorting_your_sms)
            AppText(words, style = AppTheme.type.cardTitle)
            Box(
                Modifier.fillMaxWidth().height(6.dp).drawBehind {
                    val r = CornerRadius(size.height / 2)
                    drawRoundRect(colors.track, cornerRadius = r)
                    drawRoundRect(colors.accent, size = Size(size.width * shown.value, size.height), cornerRadius = r)
                },
            )
        }
    }
}
