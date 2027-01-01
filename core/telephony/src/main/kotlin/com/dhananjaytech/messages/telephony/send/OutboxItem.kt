package com.dhananjaytech.messages.telephony.send

import com.dhananjaytech.messages.model.Attachment
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.SendError
import com.dhananjaytech.messages.telephony.Store
import com.dhananjaytech.messages.telephony.StoredRef

/** A message to send. Recipients and SIM are fixed here; nothing later may replace them. */
data class Outgoing(
    val recipients: List<String>,
    val body: String,
    /** Android's subscription id. If this SIM is not in the phone the message fails; it never goes out on another one. */
    val sub: Int,
    val conversationId: ConversationId? = null,
    val attachments: List<Attachment> = emptyList(),
    /** True = one picture message to all (group chat). False = one SMS to each. */
    val asMms: Boolean = attachments.isNotEmpty(),
    val report: Boolean = true,
    /** Send delay with undo. */
    val holdMs: Long = 0,
    /** A time chosen by the user. */
    val sendAt: Long? = null,
    /** The same operation twice sends once: a double tap, or Android repeating a notification action. */
    val operation: String? = null,
    /** The draft of the chat that this message was written in. It goes when the message is in the outbox. */
    val draft: Draft? = null,
    /** See [com.dhananjaytech.messages.model.SendRequest.session]. */
    val session: String? = null,
)

enum class Phase {
    /** Send delay: can be stopped. */
    HELD,
    SCHEDULED,
    /** Being sent, or its result is not yet written to Android's store. */
    ACTIVE,
    CLOSED,
}

enum class TargetState { PENDING, SENDING, SENT, FAILED }

/** One recipient. Each one has its own result, so a retry never reaches somebody who already got the message. */
data class Target(
    val position: Int,
    val address: String,
    val state: TargetState,
    val dueAt: Long,
    /** Counts every hand-over to Android. A result carries the number, so a late one is not mistaken for a new one. */
    val attempt: Int,
    /** How often a scheduled message has waited for its SIM. */
    val retries: Int,
    val claimedAt: Long,
    val boot: Int,
    /** Android took the message. False after a crash in the middle: nobody knows then. */
    val handed: Boolean,
    /** One character for each part: '.' open, 'S' sent, 'F' not sent or unclear. Earlier versions also wrote 'R' for not sent. */
    val sent: String,
    /** The same for the delivery reports. A picture message has one character for each of its recipients. */
    val delivered: String,
    val error: SendError?,
)

/** A delivery report for a picture message. [to] = who got it, empty when it does not say; [sub] below 0 = the SIM is not known. */
data class MmsReport(val messageId: String, val to: String, val sub: Int, val delivered: Boolean)

data class OutboxItem(
    val id: Long,
    val conversationId: ConversationId?,
    val phase: Phase,
    val kind: Store,
    val recipients: List<String>,
    val body: String,
    val sub: Int,
    val scheduled: Boolean,
    val sendAt: Long?,
    val createdAt: Long,
    val report: Boolean,
    /** Row in Android's store, once sending has begun. */
    val storeId: Long?,
    val thread: Long?,
    /** The finished picture message. */
    val file: String?,
    val targets: List<Target>,
    /** The name that the message centre gave to a picture message, and its answer. Delivery reports use this name. */
    val messageId: String? = null,
    val response: Int? = null,
) {
    /** Where the rest of the app finds this message now. */
    val ref: StoredRef get() = storeId?.let { StoredRef(kind, it) } ?: StoredRef(Store.OUTBOX, id)

    val state: DeliveryState
        get() = when {
            phase == Phase.HELD -> DeliveryState.HELD
            phase == Phase.SCHEDULED -> DeliveryState.SCHEDULED
            targets.any { it.state == TargetState.PENDING || it.state == TargetState.SENDING } -> DeliveryState.SENDING
            targets.any { it.state == TargetState.FAILED } -> DeliveryState.FAILED
            report && targets.all { it.delivered.isNotEmpty() && it.delivered.all { part -> part == 'S' } } -> DeliveryState.DELIVERED
            else -> DeliveryState.SENT
        }

    val error: SendError? get() = if (state == DeliveryState.FAILED) targets.firstNotNullOfOrNull { it.error } ?: SendError.OTHER else null
}
