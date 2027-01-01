package com.dhananjaytech.messages.plan.reminders

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.plan.R
import com.dhananjaytech.messages.plan.text.Dates
import java.time.LocalTime

/** One line of the menu of a card. TalkBack offers the same as an action. */
internal class CardAction(val text: String, val icon: ImageVector, val danger: Boolean = false, val run: () -> Unit)

/** What a long press on the card offers. */
@Composable
internal fun cardActions(reminder: Reminder, world: CardWorld): List<CardAction> {
    val context = LocalContext.current
    val send = world.sendText?.let { send -> reminder.toSend(context, world.dates)?.let { text -> { send(text) } } }
    val source = reminder.sourceMessageId
    return buildList {
        if (source != null) add(CardAction(stringResource(R.string.plan_open_message), LineIcons.Message) { world.openMessage(source) })
        if (send != null) add(CardAction(stringResource(if (reminder.detail is Detail.Parcel) R.string.plan_send_to else R.string.plan_send_ticket), LineIcons.Send, run = send))
        add(CardAction(stringResource(R.string.plan_snooze_hour), LineIcons.Clock) { world.onSnooze(reminder, world.clock() + 3_600_000) })
        add(CardAction(stringResource(R.string.plan_snooze_tomorrow), LineIcons.Clock) { world.onSnooze(reminder, tomorrowMorning(world.clock(), world.dates)) })
        if (reminder.byApp) add(CardAction(stringResource(DesignR.string.common_ignore), LineIcons.Close) { world.onRemove(reminder) })
        else add(CardAction(stringResource(DesignR.string.common_delete), LineIcons.Trash, danger = true) { world.onRemove(reminder) })
    }
}

/** Tomorrow at 9. */
internal fun tomorrowMorning(now: Long, dates: Dates): Long = dates.date(now).plusDays(1).atTime(LocalTime.of(9, 0)).atZone(dates.zone).toInstant().toEpochMilli()

/** The SMS that tells somebody about a trip, or gives them the code for a parcel. Null = nothing to send. The day is written out, because the SMS may be read later. */
internal fun Reminder.toSend(context: Context, dates: Dates): String? = when (val facts = detail) {
    is Detail.Trip -> ticketText(facts, context, dates)
    is Detail.Parcel -> parcelText(facts, context, dates)
    else -> null
}

/** Without the PNR: whoever has it can cancel the ticket. */
private fun ticketText(trip: Detail.Trip, context: Context, dates: Dates): String? {
    val at = trip.departsAt ?: return null
    if (trip.status == "Cancelled") return null
    val day = dates.weekdayAndDay(dates.date(at))
    val (coach, seat) = coachAndSeat(trip)
    val from = trip.from
    val to = trip.to
    return listOfNotNull(
        listOfNotNull(trip.name, trip.number).distinct().joinToString(" ").ifEmpty { null },
        if (from != null && to != null) context.getString(DesignR.string.common_route, from, to) else null,
        if (dates.localTime(at) == LocalTime.MIDNIGHT) day else context.getString(DesignR.string.common_pair, day, dates.time(at)),
        listOfNotNull(
            coach?.let { context.getString(R.string.plan_fact, context.getString(R.string.plan_coach), it) },
            seat?.let { context.getString(R.string.plan_fact, context.getString(if (trip.seats.size > 1) DesignR.string.common_seats else DesignR.string.common_seat), it) },
        ).joinToString(", ").ifEmpty { null },
    ).joinToString("\n")
}

private fun Reminder.parcelText(parcel: Detail.Parcel, context: Context, dates: Dates): String? {
    val code = parcel.deliveryCode ?: return null
    val time = at?.let { at ->
        val day = dates.weekdayAndDay(dates.date(at))
        if (allDay) day else context.getString(DesignR.string.common_pair, day, dates.byTime(at).inside())
    }
    return listOfNotNull(parcel.item ?: title, time, context.getString(DesignR.string.common_delivery_code_number, code)).joinToString("\n")
}

/** "By 7 PM" inside a line: "by 7 PM". */
internal fun String.inside(): String = replaceFirstChar { it.lowercase() }
