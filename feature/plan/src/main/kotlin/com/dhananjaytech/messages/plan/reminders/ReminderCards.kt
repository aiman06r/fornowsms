package com.dhananjaytech.messages.plan.reminders

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppMenu
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.IconTile
import com.dhananjaytech.messages.design.component.MenuItem
import com.dhananjaytech.messages.design.component.SmallButton
import com.dhananjaytech.messages.design.component.reach
import com.dhananjaytech.messages.design.component.smallTap
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.StrikeText
import com.dhananjaytech.messages.design.motion.underStamp
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.Repeat
import com.dhananjaytech.messages.plan.R
import com.dhananjaytech.messages.plan.common.AmountText
import com.dhananjaytech.messages.plan.common.KindColours
import com.dhananjaytech.messages.plan.common.WholeWords
import com.dhananjaytech.messages.plan.common.icon
import com.dhananjaytech.messages.plan.text.Dates
import com.dhananjaytech.messages.plan.text.text
import java.time.LocalDate

/** What every card of the agenda needs to know. */
@Immutable
internal class CardWorld(
    val now: Long, val today: LocalDate, val dates: Dates, val colours: KindColours, val hideAmounts: Boolean,
    val onEdit: (Reminder) -> Unit, val onFinish: (Reminder) -> Unit, val onNotPaid: (Reminder) -> Unit, val openMessage: (MessageId) -> Unit,
    /** The time at this moment; [now] is when the page last changed. */
    val clock: () -> Long,
    val onSnooze: (Reminder, until: Long) -> Unit,
    /** Ignores what the app made of an SMS, deletes what the user made. */
    val onRemove: (Reminder) -> Unit,
    /** Opens a new SMS with this text. Null = the app cannot. */
    val sendText: ((String) -> Unit)?,
)

@Composable
internal fun Modifier.cardInset() = padding(horizontal = 12.dp, vertical = AppTheme.sizes.rowPadding)

internal val Reminder.payable: Boolean get() = amount != null && kind != ReminderKind.PARCEL

/** The next round of a bill that comes by SMS. Its amount is not known before that SMS, so there is nothing to pay yet. */
internal val Reminder.awaited: Boolean
    get() = sourceMessageId == null && amount == null && repeat != Repeat.NONE && (kind == ReminderKind.BILL || kind == ReminderKind.CARD || kind == ReminderKind.INSURANCE)

internal val Reminder.returned: Boolean get() = (detail as? Detail.Parcel)?.stage == Detail.Parcel.Stage.RETURNED
internal val Reminder.cancelled: Boolean get() = (detail as? Detail.Trip)?.status == "Cancelled"

/** The stamp of a finished card. Null = a check is enough. */
@Composable
internal fun Reminder.stamp(): String? = when {
    payable -> stringResource(R.string.plan_paid)
    kind == ReminderKind.PARCEL && !returned -> stringResource(R.string.plan_parcel_received)
    else -> null
}

/** What finishing the reminder is called on its button. */
@Composable
internal fun Reminder.finishWord(): String = stringResource(
    when {
        payable -> DesignR.string.common_mark_paid
        kind == ReminderKind.PARCEL && !returned -> DesignR.string.common_mark_delivered
        else -> R.string.plan_mark_done
    },
)

/**
 * One reminder: a ticket for a trip, steps and a code for a parcel, a plain row for the rest. The card itself is one
 * button that opens the reminder; a long press opens its menu.
 */
@Composable
internal fun ReminderCard(reminder: Reminder, world: CardWorld, struck: () -> Float, enabled: Boolean, modifier: Modifier = Modifier) {
    val detail = reminder.detail
    var menu by remember { mutableStateOf(false) }
    val actions = cardActions(reminder, world)
    val finish = reminder.finishWord()
    val opens = Modifier.tap(stringResource(R.string.plan_edit), enabled = enabled, haptic = false, onLongClick = { menu = true }, longLabel = stringResource(DesignR.string.common_more)) { world.onEdit(reminder) }
        .semantics {
            if (enabled) customActions = buildList {
                if (!reminder.awaited) add(CustomAccessibilityAction(finish) { world.onFinish(reminder); true })
                actions.forEach { add(CustomAccessibilityAction(it.text) { it.run(); true }) }
            }
        }
    Box(modifier) {
        when {
            detail is Detail.Trip && detail.departsAt != null && detail.from != null && detail.to != null -> TripCard(reminder, detail, world, struck, opens)
            detail is Detail.Parcel -> ParcelCard(reminder, detail, world, struck, enabled, opens)
            else -> PlainCard(reminder, world, struck, enabled, opens)
        }
        AppMenu(menu && enabled, { menu = false }, actions.map { MenuItem(it.text, it.icon, it.danger, it.run) })
    }
}

/** "Snoozed until tomorrow, 9:00 AM" while a snooze runs. */
@Composable
internal fun Reminder.snoozed(world: CardWorld): String? =
    snoozedUntil?.takeIf { it > world.now }?.let { stringResource(R.string.plan_snoozed_until, world.dates.dayAndTime(it, world.today, inside = true)) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlainCard(reminder: Reminder, world: CardWorld, struck: () -> Float, enabled: Boolean, opens: Modifier) {
    val colors = AppTheme.colors
    val color = world.colours.of(reminder.kind)
    val payment = reminder.maybePaidByMessageId
    val amount = reminder.amount
    val big = AppTheme.bigText
    // Large text on a small phone: the words need the width more than the picture does.
    val tight = big && LocalConfiguration.current.screenWidthDp < 360
    // Then the name has the whole width, and the ring stands beside the line below.
    val low = tight && amount == null && !reminder.awaited
    val line = subtitle(reminder, world)
    val sub: @Composable () -> Unit = {
        if (line.isNotEmpty()) WholeWords(line, AppTheme.type.sub) { AppText(line, { colors.inkSoft }, style = it) }
        // A trip whose message named no places has no ticket, but its state matters all the same.
        (reminder.detail as? Detail.Trip)?.let { TripStatus(it, color) }
    }
    AppCard {
        Column(opens.cardInset()) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!tight) IconTile(reminder.icon(), color = color, size = 38.dp)
                Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                    WholeWords(reminder.title, AppTheme.type.cardTitle) { StrikeText(reminder.title, struck, style = it, maxLines = if (tight) 5 else 3) }
                    if (!low) sub()
                }
                if (low || reminder.awaited) Unit else if (amount == null) {
                    DoneCheck(reminder, struck, enabled) { world.onFinish(reminder) }
                } else if (!big) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.End) {
                        AmountText(amount, world.hideAmounts, style = AppTheme.type.cardFigure)
                        if (payment == null) PaidButton(reminder, world, struck, enabled)
                    }
                }
            }
            if (low) Row(Modifier.padding(top = 3.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) { sub() }
                DoneCheck(reminder, struck, enabled) { world.onFinish(reminder) }
            }
            // Large text: the amount and its button get a line of their own, or two when the amount is long. It is never cut.
            if (amount != null && big) {
                FlowRow(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
                    AmountText(amount, world.hideAmounts, style = AppTheme.type.cardFigure)
                    if (payment == null) PaidButton(reminder, world, struck, enabled)
                }
            }
            if (amount != null && payment != null) AskPaid(reminder, payment, world, struck, enabled)
        }
    }
}

@Composable
private fun PaidButton(reminder: Reminder, world: CardWorld, struck: () -> Float, enabled: Boolean) {
    val haptics = AppTheme.haptics
    val spoken = stringResource(R.string.plan_mark_paid_named, reminder.title)
    val pay = { if (enabled) { haptics.tick(); world.onFinish(reminder) } }
    // The stamp lands here.
    SmallButton(stringResource(DesignR.string.common_mark_paid), pay, Modifier.underStamp(struck), spoken = spoken)
}

/** A payment of the same amount came, but not surely for this bill. The words open that payment. */
@Composable
private fun AskPaid(reminder: Reminder, payment: MessageId, world: CardWorld, struck: () -> Float, enabled: Boolean) {
    val colors = AppTheme.colors
    val haptics = AppTheme.haptics
    val yes = stringResource(R.string.plan_mark_paid_named, reminder.title)
    val no = stringResource(R.string.plan_not_paid_named, reminder.title)
    Row(Modifier.fillMaxWidth().padding(top = 4.dp).underStamp(struck), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Box(
            Modifier.weight(1f).reach(Modifier.tap(stringResource(R.string.plan_open_message), enabled = enabled) { world.openMessage(payment) }).heightIn(min = 30.dp),
            Alignment.CenterStart,
        ) { AppText(stringResource(R.string.plan_already_paid), { colors.onAccentSoft }, style = AppTheme.type.label) }
        SmallButton(stringResource(DesignR.string.common_no), { if (enabled) world.onNotPaid(reminder) }, spoken = no)
        SmallButton(stringResource(R.string.plan_yes), { if (enabled) { haptics.tick(); world.onFinish(reminder) } }, soft = true, spoken = yes)
    }
}

/** "In 3 days", late or near in colour, then the time, the note and a running snooze. */
@Composable
private fun subtitle(reminder: Reminder, world: CardWorld): AnnotatedString {
    val dates = world.dates
    val at = reminder.at
    val colors = AppTheme.colors
    val day = at?.let(dates::date)
    val days = day?.let { it.toEpochDay() - world.today.toEpochDay() }
    val snoozed = reminder.snoozed(world)
    val rest = buildList {
        if (at != null && !reminder.allDay) add(dates.time(at))
        reminder.note?.takeIf { it.isNotBlank() }?.let(::add)
        reminder.minimumDue?.takeIf { !world.hideAmounts }?.let { add(stringResource(R.string.plan_minimum_due, it.text())) }
        if (snoozed != null) add(snoozed)
    }
    // The day stands beside the card already. Say how long it still is for payments, for late ones and when nothing else is there.
    val showDay = day != null && days != null && (reminder.payable || reminder.awaited || days < 0 || rest.isEmpty())
    return buildAnnotatedString {
        if (showDay) {
            val text = if (reminder.payable && days > 1) stringResource(DesignR.string.common_due_on, dates.day(day, world.today))
                else dates.relative(day, world.today)
            when {
                days <= 1 -> withStyle(SpanStyle(color = if (days < 0) colors.error else colors.warn, fontWeight = FontWeight(650))) { append(text) }
                reminder.payable -> withStyle(SpanStyle(color = colors.ink, fontWeight = FontWeight(650))) { append(text) }
                else -> append(text)
            }
        }
        rest.forEachIndexed { index, part ->
            if (length > 0) append(", ")
            if (index == 0 && at != null && !reminder.allDay && !reminder.payable) {
                withStyle(SpanStyle(color = colors.ink, fontWeight = FontWeight(650))) { append(part) }
            } else append(part)
        }
    }
}

/** A ring that becomes a filled check. */
@Composable
private fun DoneCheck(reminder: Reminder, done: () -> Float, enabled: Boolean, onClick: () -> Unit) {
    val colors = AppTheme.colors
    val haptics = AppTheme.haptics
    val spoken = stringResource(R.string.plan_mark_done_named, reminder.title)
    Box(
        Modifier.smallTap(enabled = enabled, press = 0.9f, haptic = false) { haptics.tick(); onClick() }.size(40.dp)
            .semantics { contentDescription = spoken }
            .drawBehind {
                val r = 13.dp.toPx()
                val line = 1.75.dp.toPx()
                val t = done()
                drawCircle(colors.inkSoft.copy(alpha = 0.7f), r - line / 2, style = Stroke(line))
                if (t > 0f) drawCircle(colors.accent, r * t.coerceAtMost(1f))
            },
        Alignment.Center,
    ) {
        AppIcon(LineIcons.Check, { colors.onAccent }, Modifier.graphicsLayer { val t = done(); alpha = t.coerceIn(0f, 1f); scaleX = t; scaleY = t }, 15.dp)
    }
}

/** "Nothing on this day", with a way to add something. */
@Composable
internal fun EmptyDay(onAdd: () -> Unit, modifier: Modifier = Modifier) {
    val colors = AppTheme.colors
    val radius = AppTheme.shapes.cardRadius
    Row(
        modifier.fillMaxWidth().heightIn(min = 60.dp).drawBehind {
            val line = 1.5.dp.toPx()
            drawRoundRect(
                colors.trackStrong, androidx.compose.ui.geometry.Offset(line / 2, line / 2), androidx.compose.ui.geometry.Size(size.width - line, size.height - line),
                androidx.compose.ui.geometry.CornerRadius(radius.toPx()),
                Stroke(line, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))),
            )
        }.padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        Arrangement.spacedBy(10.dp),
        Alignment.CenterVertically,
    ) {
        AppText(stringResource(R.string.plan_nothing_on_day), { colors.inkSoft }, Modifier.weight(1f), AppTheme.type.value)
        SmallButton(stringResource(R.string.plan_add), onAdd, icon = LineIcons.Plus)
    }
}
