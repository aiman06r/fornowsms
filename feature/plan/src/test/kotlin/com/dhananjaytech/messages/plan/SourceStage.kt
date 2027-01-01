package com.dhananjaytech.messages.plan

import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.intel.SenderInfo
import com.dhananjaytech.messages.intel.SenderSuffix
import com.dhananjaytech.messages.intel.SmsInsight
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.IgnoredRepository
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MessageRepository
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.ReminderRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import java.time.LocalDateTime
import java.time.ZoneId

internal fun time(day: Int, hour: Int = 0, minute: Int = 0) = LocalDateTime.of(2026, 12, day, hour, minute).atZone(ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()

/** An invented offer that was read as a bill. */
internal const val VOUCHER = "Dear Customer, your Sample Mart voucher worth Rs 1000 expires on 28-12-2026. Shop for Rs 4999 or more and pay less. T&C apply."
private val asBill = Detail.Bill("Sample Mart", Money(100_000), null, time(28), null, "bills")

internal fun sms(id: String, body: String, at: Long, detail: Detail? = null, kind: MessageKind = MessageKind.BILL, chat: String = "s1", sender: String = "VM-SMPLMT-S", name: String = "Sample Mart") = Message(
    MessageId(id), ConversationId(chat), sender, body, at,
    insight = SmsInsight(kind, 0.9f, SenderInfo(sender, "hdr:SMPLMT", name, SenderSuffix.SERVICE, false), detail, emptyList(), emptyList(), emptyList(), null, emptyList(), emptyList(), 1),
)

internal val voucher = sms("s-1", VOUCHER, time(23, 11, 42), asBill)
internal val wrongBill = Reminder(ReminderId("wrong"), ReminderKind.BILL, "Sample Mart", time(28), amount = Money(100_000), sourceMessageId = voucher.id, detail = asBill, byApp = true)

/** The dummy data with [reminder] alone in its list, made from [messages]. */
internal fun AppGraph.withSource(reminder: Reminder, messages: List<Message>): AppGraph {
    val real = this
    return object : AppGraph by real {
        override val reminders = object : ReminderRepository by real.reminders {
            override fun reminders(filter: ReminderFilter): Flow<List<Reminder>> = flowOf(if (filter == ReminderFilter.DONE != reminder.done && filter != ReminderFilter.ALL) emptyList() else listOf(reminder))
            override fun reminder(id: ReminderId): Flow<Reminder?> = flowOf(reminder.takeIf { it.id == id })
        }
        override val ignored = object : IgnoredRepository by real.ignored {
            override fun messages(id: ReminderId): Flow<List<Message>> = flowOf(if (id == reminder.id) messages.sortedByDescending { it.at } else emptyList())
        }
        override val messages = object : MessageRepository by real.messages {
            override fun message(id: MessageId): Flow<Message?> = flowOf(messages.firstOrNull { it.id == id })
        }
    }
}
