package com.dhananjaytech.messages.model

import com.dhananjaytech.messages.intel.SmsInsight

data class Message(
    val id: MessageId,
    val conversationId: ConversationId,
    /** Raw sender ID or number of the other side, exactly as Android stored it. */
    val address: String,
    val body: String,
    /** Received or sent time, epoch milliseconds. For HELD and SCHEDULED see [sendAt]. */
    val at: Long,
    /** True when the user wrote it. */
    val outgoing: Boolean = false,
    /** Group chats: who wrote an incoming message. */
    val senderName: String? = null,
    val state: DeliveryState = DeliveryState.NONE,
    /** HELD: when the send delay ends. SCHEDULED: the chosen time. Otherwise null. */
    val sendAt: Long? = null,
    val error: SendError? = null,
    /** Null = "Unknown SIM" (old or restored messages). */
    val simId: SimId? = null,
    val read: Boolean = true,
    val starred: Boolean = false,
    /** MMS only. Empty for SMS. */
    val parts: List<MessagePart> = emptyList(),
    val subject: String? = null,
    /** What the reading engine found. Null for outgoing messages and while the index is still reading. */
    val insight: SmsInsight? = null,
    /** Not null while the message is in the bin. */
    val binnedAt: Long? = null,
    /** Not null = a picture message that is still at the network: show "Download" ([MessageRepository.download]). */
    val waiting: MmsWaiting? = null,
)

/** A picture message that has not been fetched yet. */
data class MmsWaiting(
    val sizeBytes: Long? = null,
    /** After this time the network drops it. */
    val expiresAt: Long? = null,
    val downloading: Boolean = false,
    /** The last try did not work. */
    val failed: Boolean = false,
    /** All parts are on this phone. Saving them can be retried after the network copy expires. */
    val local: Boolean = false,
)

enum class DeliveryState {
    /** Incoming message. */
    NONE,
    /** Waiting for the send delay; can still be stopped. */
    HELD,
    SCHEDULED, SENDING, SENT, DELIVERED, FAILED,
}

enum class SendError { NO_SERVICE, NO_SIM, AIRPLANE_MODE, TOO_MANY, TOO_LARGE, NOT_DEFAULT_APP, OTHER }

/** One part of an MMS. */
data class MessagePart(
    val id: String,
    /** For example image/jpeg, video/mp4, text/x-vcard. */
    val mime: String,
    val uri: String,
    val name: String? = null,
    val sizeBytes: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
)

/** A file the user picked and has not sent yet. */
data class Attachment(val uri: String, val mime: String, val name: String? = null, val sizeBytes: Long? = null)

data class Draft(val body: String, val attachments: List<Attachment> = emptyList(), val simId: SimId? = null)

/**
 * A reply names only the conversation and the SIM. The repository takes the recipients from the conversation,
 * so text can never go to people the screen did not show. For a new message call
 * [ConversationRepository.findOrCreate] first.
 */
data class SendRequest(
    val conversationId: ConversationId,
    val body: String,
    /** Required. Show it before sending; [SimRepository.replySim] gives the default. */
    val simId: SimId,
    val attachments: List<Attachment> = emptyList(),
    /** Null = now (after the send delay). */
    val sendAt: Long? = null,
    /** The text was written in the chat, so the draft of the chat goes with it. False for a text from another place: the draft stays. */
    val fromDraft: Boolean = true,
    /** Goes out exactly as it is, without the signature: a report that the user read before. */
    val unsigned: Boolean = false,
    /** What the page said at the tap about a message to several people: true = one group MMS, false = one SMS to each. Null = as the setting says. */
    val asGroup: Boolean? = null,
    /** The numbers as the user wrote or chose them for this message. They add a missing country and never another person. */
    val to: List<String> = emptyList(),
    /** The id of a message that was written outside a chat. The outbox remembers it in the same step, see [ComposerRepository.wasSent]. */
    val session: String? = null,
)

/** Shown under the text field while typing. */
data class SendCost(
    val smsParts: Int, val charsLeftInPart: Int, val asMms: Boolean,
    /** It goes as MMS whatever `SendingSettings.groupAsMms` says: it has a file, or this group talks by group MMS. */
    val fixedMms: Boolean = false,
)

/** DELETE goes to the bin and can be undone. DELETE_FOREVER cannot. */
enum class MessageAction { STAR, UNSTAR, MARK_READ, DELETE, RESTORE, DELETE_FOREVER }
