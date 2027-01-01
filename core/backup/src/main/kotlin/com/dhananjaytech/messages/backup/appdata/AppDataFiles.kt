package com.dhananjaytech.messages.backup.appdata

import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.AccountId
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderAlert
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.Repeat
import com.dhananjaytech.messages.model.SavedCorrection
import kotlinx.serialization.Serializable

/*
 * How model classes that are not serializable look in the file. Names and enum words are part of the file format:
 * add fields with a default, never rename one.
 */

@Serializable
data class MoneyData(val minor: Long, val currency: String) { fun toModel() = Money(minor, currency) }

private fun Money.toData() = MoneyData(minor, currency)

@Serializable
data class CorrectionData(
    val amount: MoneyData? = null,
    val incoming: Boolean? = null,
    val at: Long? = null,
    val accountId: AccountId? = null,
    val counterparty: String? = null,
    val spendCategory: String? = null,
    val notMoney: Boolean = false,
    /** An older app does not know it and takes the message only out of Money. */
    val ignored: Boolean = false,
) {
    fun toModel() = Correction(amount?.toModel(), incoming, at, accountId, counterparty, spendCategory, notMoney, ignored)
}

fun Correction.toData() = CorrectionData(amount?.toData(), incoming, at, accountId, counterparty, spendCategory, notMoney, ignored)

@Serializable
internal data class SavedCorrectionData(
    val id: String,
    val senderKey: String,
    val counterparty: String? = null,
    val correction: CorrectionData,
    val madeAt: Long,
) {
    fun toModel() = SavedCorrection(id, senderKey, counterparty, correction.toModel(), madeAt)
}

internal fun SavedCorrection.toData() = SavedCorrectionData(id, senderKey, counterparty, correction.toData(), madeAt)

/** An app that does not know [minutesBefore] yet uses the other two, so they must make sense without it. */
@Serializable
internal data class AlertData(val daysBefore: Int, val minuteOfDay: Int, val minutesBefore: Int? = null, /** Null = an older file, which did not say it. */ val automatic: Boolean? = null)

/** A SIM that was in the phone when the backup was made. */
@Serializable
internal data class SimData(val id: Int, val number: String? = null)

/** [source] and [paidBy] are message keys, so the reminder finds its message again on another phone. */
@Serializable
internal data class ReminderData(
    val id: String,
    val kind: String,
    val title: String,
    val at: Long? = null,
    val allDay: Boolean = true,
    val amount: MoneyData? = null,
    val minimumDue: MoneyData? = null,
    val note: String? = null,
    val repeat: String = Repeat.NONE.name,
    val alerts: List<AlertData> = emptyList(),
    val snoozedUntil: Long? = null,
    val done: Boolean = false,
    val doneAt: Long? = null,
    val edited: Boolean = false,
    val source: Long? = null,
    val paidBy: Long? = null,
    /** Which of several equal messages it is, counted from 0. An older file does not say it. */
    val sourceCopy: Int = 0,
    val paidByCopy: Int = 0,
    /** [MessageKey.country] of an SMS: the key alone fits two people of two countries. Null = an older file, or no SMS. */
    val sourceCountry: Int? = null,
    val paidByCountry: Int? = null,
    /** An older file does not say it. */
    val doneByHand: Boolean = false,
    /** Whose bill it will be: the next round of a repeating bill has no message that says it. */
    val roundOf: String? = null,
    val ignored: Boolean = false,
    /** Whose message it came from, for the lock of that chat. An older file does not say it. */
    val sender: String? = null,
) {
    /** The app made it and nobody changed it, so its alerts are the app's too. In doubt they are the user's, which never move. */
    private val untouched get() = !edited && kind != ReminderKind.OWN.name

    fun toModel() = Reminder(
        id = ReminderId(id),
        kind = ReminderKind.entries.find { it.name == kind } ?: ReminderKind.OWN,
        title = title, at = at, allDay = allDay,
        amount = amount?.toModel(), minimumDue = minimumDue?.toModel(), note = note,
        repeat = Repeat.entries.find { it.name == repeat } ?: Repeat.NONE,
        alerts = alerts.map { ReminderAlert(it.daysBefore, it.minuteOfDay, it.minutesBefore, it.automatic ?: untouched) },
        snoozedUntil = snoozedUntil, done = done, doneAt = doneAt, edited = edited, doneByHand = doneByHand, roundOf = roundOf, ignored = ignored, sender = sender,
    )
}

internal fun Reminder.toData(source: Long?, paidBy: Long?) = ReminderData(
    id = id.value, kind = kind.name, title = title, at = at, allDay = allDay,
    amount = amount?.toData(), minimumDue = minimumDue?.toData(), note = note, repeat = repeat.name,
    alerts = alerts.map { AlertData(it.daysBefore, it.minuteOfDay, it.minutesBefore, it.automatic) },
    snoozedUntil = snoozedUntil, done = done, doneAt = doneAt, edited = edited, source = source, paidBy = paidBy, doneByHand = doneByHand, roundOf = roundOf, ignored = ignored, sender = sender,
)
