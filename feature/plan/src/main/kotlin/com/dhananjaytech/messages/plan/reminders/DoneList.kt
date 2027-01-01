package com.dhananjaytech.messages.plan.reminders

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.EmptyState
import com.dhananjaytech.messages.design.component.IconTile
import com.dhananjaytech.messages.design.component.SectionBand
import com.dhananjaytech.messages.design.component.SmallButton
import com.dhananjaytech.messages.design.component.cardSlice
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.rowDivider
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.plan.R
import com.dhananjaytech.messages.plan.common.AmountText
import com.dhananjaytech.messages.plan.common.KindColours
import com.dhananjaytech.messages.plan.common.WholeWords
import com.dhananjaytech.messages.plan.common.icon
import com.dhananjaytech.messages.plan.text.Dates
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/** How a reminder came to its end, as the messages and the user said it. Nothing is called paid or received without one of them. */
internal enum class Ending(val words: Int) {
    PAID(R.string.plan_paid_on), DUE(DesignR.string.common_due_on), RECEIVED(R.string.plan_received_on), EXPECTED(R.string.plan_expected_on),
    CANCELLED(R.string.plan_cancelled_on), RETURNED(R.string.plan_returned_on), DONE(R.string.plan_done_on),
}

internal fun Reminder.ending(): Ending = when {
    cancelled -> Ending.CANCELLED
    returned -> Ending.RETURNED
    kind == ReminderKind.PARCEL -> if (over) Ending.EXPECTED else Ending.RECEIVED
    payable || kind == ReminderKind.BILL || kind == ReminderKind.CARD || kind == ReminderKind.INSURANCE -> if (over) Ending.DUE else Ending.PAID
    else -> Ending.DONE
}

/** The day that the row names: when it was done, or when it was due. */
private val Reminder.closedAt: Long? get() = if (over) at else doneAt ?: at

/** In the order of the list, with a new group whenever the month changes. */
internal fun List<Reminder>.byMonth(zone: ZoneId): List<Pair<YearMonth?, List<Reminder>>> =
    groupBy { one -> one.closedAt?.let { YearMonth.from(Instant.ofEpochMilli(it).atZone(zone)) } }.toList().sortedWith(compareByDescending(nullsFirst()) { it.first })

/** What is behind you: newest first, each with a way back. */
@Composable
internal fun DoneList(
    ui: RemindersUi, naming: Naming, list: LazyListState, dates: Dates, colours: KindColours, bottom: Dp,
    open: (MessageId) -> Unit, reopen: (ReminderId) -> Unit, pay: (ReminderId) -> Unit, away: (Reminder) -> Unit,
) {
    val motion = AppTheme.motion
    LazyColumn(
        Modifier.widthIn(max = PageWidth).fillMaxSize(), state = list,
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = bottom + 16.dp),
    ) {
        if (ui.done.count == 0) item("empty") { EmptyState(stringResource(R.string.plan_nothing_done), LineIcons.Check.ref) }
        ui.done.months.forEachIndexed { m, (month, reminders) ->
            // A band for each month. What has no date at all needs none.
            val band = month != null
            if (month != null) item("month-$month", "band") {
                SectionBand(dates.monthAndYear(month.atDay(1)), Modifier.padding(top = if (m == 0) 0.dp else 12.dp).cardSlice(first = true, last = false, band = true))
            }
            itemsIndexed(reminders, key = { _, it -> it.id.value }, contentType = { _, _ -> "done" }) { i, reminder ->
                DoneRow(
                    naming.named(reminder), ui, dates, colours, divider = i > 0, { open(it) }, { reopen(reminder.id) }, { pay(reminder.id) }, { away(reminder) },
                    Modifier.animateItem(
                        if (motion.off) null else motion.fade(), if (motion.full) motion.spring(Springs.Card) else null, if (motion.off) null else motion.fade(),
                    ).padding(top = if (!band && m > 0 && i == 0) 12.dp else 0.dp).cardSlice(first = !band && i == 0, last = i == reminders.lastIndex),
                )
            }
        }
    }
}

@Composable
private fun DoneRow(
    reminder: Reminder, ui: RemindersUi, dates: Dates, colours: KindColours, divider: Boolean,
    open: (MessageId) -> Unit, reopen: () -> Unit, pay: () -> Unit, away: () -> Unit, modifier: Modifier,
) {
    val source = reminder.sourceMessageId ?: reminder.paidByMessageId
    val day = reminder.closedAt?.let { dates.day(dates.date(it), ui.today) }.orEmpty()
    val ending = reminder.ending()
    val state = stringResource(ending.words, day)
    val back = stringResource(R.string.plan_move_back, reminder.title)
    val remove = stringResource(if (reminder.byApp) DesignR.string.common_ignore else DesignR.string.common_delete)
    val big = AppTheme.bigText
    val button: @Composable () -> Unit = {
        if (ending == Ending.DUE) SmallButton(stringResource(DesignR.string.common_mark_paid), pay, soft = true, spoken = stringResource(R.string.plan_mark_paid_named, reminder.title))
        else SmallButton(stringResource(DesignR.string.common_undo), reopen, spoken = back)
    }
    val colors = AppTheme.colors
    Column(
        modifier.fillMaxWidth().rowDivider(divider)
            .then(if (source != null) Modifier.tap(stringResource(R.string.plan_open_message)) { open(source) } else Modifier)
            .semantics { customActions = listOf(CustomAccessibilityAction(remove) { away(); true }) }
            .heightIn(min = 60.dp).cardInset(),
        Arrangement.Center,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconTile(reminder.icon(), color = if (ending == Ending.DUE) colours.of(reminder.kind) else colors.inkSoft, size = 38.dp)
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                WholeWords(reminder.title, AppTheme.type.body) { AppText(reminder.title, style = it, maxLines = 3) }
                AppText(state, { if (ending == Ending.DUE) colors.warn else colors.inkSoft }, style = AppTheme.type.sub)
            }
            if (!big) {
                reminder.amount?.let { AmountText(it, ui.hideAmounts, color = { if (ending == Ending.DUE) colors.ink else colors.inkSoft }) }
                button()
            }
        }
        if (big) Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Row { reminder.amount?.let { AmountText(it, ui.hideAmounts, color = { if (ending == Ending.DUE) colors.ink else colors.inkSoft }) } }
            button()
        }
    }
}
