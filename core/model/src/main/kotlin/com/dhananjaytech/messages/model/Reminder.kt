package com.dhananjaytech.messages.model

import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Money
import java.time.Instant
import java.time.ZoneId

enum class ReminderKind { BILL, CARD, TRAIN, FLIGHT, BUS, FILM, EVENT, DOCTOR, PARCEL, CALL_BACK, INSURANCE, OWN }

/** 28 and 84 days are the usual lengths of a prepaid recharge. */
enum class Repeat { NONE, DAILY, WEEKLY, EVERY_28_DAYS, MONTHLY, EVERY_84_DAYS, YEARLY }

/**
 * One alert of a reminder: [daysBefore] days before, at [minuteOfDay] (540 = 9:00 AM). 0 days = on the day.
 * With [minutesBefore] it rings that long before `at` instead, and the other two do not count.
 */
data class ReminderAlert(
    val daysBefore: Int, val minuteOfDay: Int, val minutesBefore: Int? = null,
    /** The app chose it, not the user. Only such an alert may be moved, see [alertTimes]. */
    val automatic: Boolean = false,
)

data class Reminder(
    val id: ReminderId,
    val kind: ReminderKind,
    val title: String,
    /** Due or start time. Null = no date found yet. */
    val at: Long?,
    /** True when only the day is known ("28 Dec"), false for a time ("7:15 AM"). */
    val allDay: Boolean = true,
    val amount: Money? = null,
    val minimumDue: Money? = null,
    /** Short second line: "12124, C2 41". */
    val note: String? = null,
    val repeat: Repeat = Repeat.NONE,
    val alerts: List<ReminderAlert> = emptyList(),
    val snoozedUntil: Long? = null,
    /** Done, paid, travelled or delivered. Listed under "Done". */
    val done: Boolean = false,
    val doneAt: Long? = null,
    /** The message it came from; null for the user's own reminders. */
    val sourceMessageId: MessageId? = null,
    /** The payment message that marked it paid automatically. */
    val paidByMessageId: MessageId? = null,
    /** A payment of the same amount that may be this bill: ask "Paid?". `setDone(id, true)` says yes and links it, `setDone(id, false)` says no. */
    val maybePaidByMessageId: MessageId? = null,
    /** Ticket, parcel or bill facts for the card. Null for own reminders. */
    val detail: Detail? = null,
    /** True after the user changed it: new messages must not overwrite the user's values. */
    val edited: Boolean = false,
    /** Its day passed, and neither the user nor a message said that it was paid, received or done. */
    val over: Boolean = false,
    /** The places a waiting list had, oldest first (24, 12, 3). They stay when the ticket is confirmed. */
    val waitlist: List<Int> = emptyList(),
    /** The user said "paid" or "not paid", "done" or "not done". This is final: no message changes [done] any more. */
    val doneByHand: Boolean = false,
    /** Whose bill this will be, while it is only the next round of a repeating bill. For the backup; a screen passes it on. */
    val roundOf: String? = null,
    /** The app made it from a message, so it can be wrong: the user ignores it ([IgnoredRepository]). One of the user's own is deleted. */
    val byApp: Boolean = false,
    /** For backup and restore only. Ignored reminders keep the user's edits until brought back. */
    val ignored: Boolean = false,
    /** For backup and restore only. Whose message it came from: when that message is gone, only this tells that its chat is locked. */
    val sender: String? = null,
    /** The card or loan whose bill this is, as in [MoneyAccount.id]. Two banks can have cards with the same last digits. */
    val accountId: AccountId? = null,
    /** Its chat is locked now: only from whom it is and when can be shown. Also known when the message is gone. */
    val covered: Boolean = false,
) {
    /** The user or a message said that it is paid, received or done. A day that passed says nothing. */
    val settled: Boolean get() = done && !over
}

/**
 * All moments at which this reminder rings, also past ones, soonest first. The one rule for the alarm and the screens.
 * "9:00" is 9:00 in [zone]. An [ReminderAlert.automatic] alert that is late (a train leaves at 8:30, the alert is at 7:00)
 * rings two hours before the start; an alert of the user is never moved. A snooze replaces the alerts before it.
 */
fun Reminder.alertTimes(zone: ZoneId): List<Long> {
    val snoozed = snoozedUntil
    val start = at ?: return listOfNotNull(snoozed)
    val day = Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
    val times = alerts.map { alert ->
        val before = alert.minutesBefore?.takeIf { !allDay }
        val time = if (before != null) start - before * 60_000L
        else day.minusDays(alert.daysBefore.toLong()).atTime(alert.minuteOfDay / 60 % 24, alert.minuteOfDay % 60).atZone(zone).toInstant().toEpochMilli()
        if (alert.automatic && !allDay) minOf(time, start - LEAD_TIME) else time
    }
    return (times.filter { snoozed == null || it > snoozed } + listOfNotNull(snoozed)).distinct().sorted()
}

private const val LEAD_TIME = 2 * 3_600_000L

enum class ReminderFilter { UPCOMING, DONE, ALL }
