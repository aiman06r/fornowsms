package com.dhananjaytech.messages.plan.reminders

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.plan.R
import com.dhananjaytech.messages.plan.money.masked
import java.time.ZoneId
import kotlinx.coroutines.flow.first

/** What the message behind a reminder adds, when the reminder alone does not say what it is. */
@Immutable
data class Origin(val chat: ConversationId, val sender: String, val words: String)

/** "AD-MYAPPS", "AK-SCHOOL-S": the sender ID of a company, as the network writes it. */
private val senderId = Regex("[A-Z0-9]{2}-([A-Z0-9]{3,11})(-[A-Z])?")
private val number = Regex("[+\\d][\\d ()-]{2,}")
private val greeting = Regex("^(dear|hi|hello|hey)\\b[^,.!:\\n]{0,30}[,.!:]\\s*", RegexOption.IGNORE_CASE)

/** "AD-MYAPPS-S" is "MYAPPS". Every other name stays as it is. */
internal fun cleanSender(name: String): String = senderId.matchEntire(name.trim())?.groupValues?.get(1) ?: name.trim()

private fun isAddress(title: String) = title.trim().let { senderId.matches(it) || number.matches(it) }

/** The beginning of a message, without its greeting, up to a whole word. */
internal fun firstWords(body: String, most: Int = 48): String {
    val text = body.trim().replaceFirst(greeting, "").ifBlank { body }.replace(Regex("\\s+"), " ").trim().replaceFirstChar { it.titlecase() }
    if (text.length <= most) return text
    return text.take(most + 1).substringBeforeLast(' ', text.take(most)).trimEnd(',', '.', ':', ';', '-', ' ') + "…"
}

/** The title is only a sender, or the message named neither the event nor the trip. */
internal fun Reminder.nameless(): Boolean {
    if (sourceMessageId == null || kind == ReminderKind.OWN) return false
    if (isAddress(title)) return true
    val facts = detail
    return !edited && when (facts) {
        is Detail.Event -> facts.title == null && (facts.place == null || facts.place == title)
        is Detail.Trip -> facts.from == null && facts.to == null && facts.name == null && facts.number == null
        else -> false
    }
}

/** Null when the message is gone. */
internal suspend fun AppGraph.originOf(reminder: Reminder): Origin? {
    val message = messages.message(reminder.sourceMessageId ?: return null).first() ?: return null
    val sender = conversations.conversation(message.conversationId).first()?.title?.takeIf { it.isNotBlank() && !isAddress(it) }
        ?: message.insight?.sender?.name ?: message.address
    return Origin(message.conversationId, cleanSender(sender), firstWords(message.body))
}

/**
 * The reminder as the page shows it: it says what it is ("Flight", "Appointment", the event), and then who wrote. When
 * nothing is known it begins like its message; [covered] hides the digits of that, and a [closed] chat gives no words.
 */
internal fun Reminder.named(origin: Origin?, context: Context, covered: Boolean, closed: Boolean): Reminder {
    if (!nameless()) return this
    val sender = origin?.sender ?: cleanSender(title)
    val facts = detail
    val place = (facts as? Detail.Event)?.place?.takeIf { it != sender && !isAddress(it) }
    // A place is a good name already: "Apollo Clinic".
    if (place != null && place == title) return this
    val thing = when (facts) {
        is Detail.Trip -> facts.name ?: facts.number
        is Detail.Event -> facts.title ?: place
        is Detail.Bill -> facts.biller
        is Detail.Parcel -> facts.item ?: return copy(title = context.getString(R.string.plan_parcel_from, sender))
        else -> null
    }?.takeIf { it != sender && !isAddress(it) } ?: when (kind) {
        ReminderKind.TRAIN -> DesignR.string.common_train
        ReminderKind.FLIGHT -> DesignR.string.common_flight
        ReminderKind.BUS -> DesignR.string.common_bus
        ReminderKind.DOCTOR -> DesignR.string.common_appointment
        ReminderKind.FILM -> DesignR.string.common_film
        // The sender is in the name already, so it does not stand below as well.
        ReminderKind.BILL -> return copy(title = context.getString(R.string.plan_bill_from, sender), note = note?.takeIf { it.isNotBlank() && it != sender })
        ReminderKind.CARD -> R.string.plan_card_bill
        ReminderKind.INSURANCE -> DesignR.string.common_category_insurance
        ReminderKind.CALL_BACK -> R.string.plan_call_back
        ReminderKind.PARCEL -> return copy(title = context.getString(R.string.plan_parcel_from, sender))
        ReminderKind.EVENT, ReminderKind.OWN -> null
    }?.let { context.getString(it) } ?: origin?.words?.takeIf { it.isNotBlank() && !closed }?.let { if (covered) masked(it) else it } ?: context.getString(DesignR.string.common_event)
    val behind = listOfNotNull(sender, note?.takeIf { it.isNotBlank() && it != sender })
    return copy(title = thing, note = behind.joinToString(", "))
}

/**
 * The message named a day and no time. The engine then writes a time of its own: the last minute of the day for a
 * parcel, midnight for a trip. What the user set stays.
 */
fun Reminder.dayOnly(zone: ZoneId): Boolean {
    val time = at?.let { java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalTime() } ?: return true
    if (allDay || edited) return allDay
    return when (val facts = detail) {
        is Detail.Bill -> facts.dueDayOnly
        is Detail.Event -> facts.dayOnly
        // The index does not keep the flag of a parcel yet, so its last minute counts too.
        is Detail.Parcel -> facts.dayOnly || time.hour == 23 && time.minute == 59
        is Detail.Trip -> time == java.time.LocalTime.MIDNIGHT
        else -> false
    }
}

/** Gives a row its name when the row is drawn, so a long list costs nothing. */
@Stable
internal class Naming(private val model: RemindersModel, private val context: Context, private val covered: Boolean, private val closed: Set<ConversationId>) {
    fun of(reminder: Reminder): Reminder = model.origins[reminder.id].let { reminder.named(it, context, covered, closed = it?.chat in closed) }

    @Composable
    fun named(reminder: Reminder): Reminder {
        if (!remember(reminder) { reminder.nameless() }) return reminder
        val origin = model.origins[reminder.id]
        LaunchedEffect(reminder.id) { model.learn(listOf(reminder)) }
        return remember(reminder, origin, this) { of(reminder) }
    }
}
