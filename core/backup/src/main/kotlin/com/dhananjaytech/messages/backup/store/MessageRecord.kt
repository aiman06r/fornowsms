package com.dhananjaytech.messages.backup.store

import com.dhananjaytech.messages.backup.appdata.MessageMarks
import kotlinx.serialization.Serializable

/** Where Android keeps a message. Changes when a message is restored on another phone. */
data class MessageRef(val kind: Kind, val id: Long) { enum class Kind { SMS, MMS } }

/** Android's numbers for the message box. SMS and MMS use the same ones. */
internal object Box {
    const val INBOX = 1
    const val SENT = 2
    const val DRAFT = 3
    const val OUTBOX = 4
    const val FAILED = 5
    const val QUEUED = 6

    /** A restored message must never be sent again, so "waiting to be sent" becomes "failed". */
    fun safeForRestore(box: Int): Int = when (box) {
        INBOX, SENT, FAILED -> box
        else -> FAILED
    }
}

/** One SMS as Android stores it. Times are epoch milliseconds. Part of the file format: only add fields with a default. */
@Serializable
data class SmsRecord(
    val address: String,
    val body: String,
    val date: Long,
    val type: Int,
    val dateSent: Long = 0,
    val read: Boolean = true,
    val status: Int = -1,
    val serviceCenter: String? = null,
    val subject: String? = null,
    val protocol: Int? = null,
    val locked: Boolean = false,
    val subId: Int? = null,
    val marks: MessageMarks = MessageMarks(),
)

/** One MMS as Android stores it. [subject] keeps Android's raw text, which belongs to [subjectCharset]. */
@Serializable
data class MmsRecord(
    val date: Long,
    val box: Int,
    val dateSent: Long = 0,
    val read: Boolean = true,
    val messageType: Int? = null,
    val messageId: String? = null,
    val transactionId: String? = null,
    val subject: String? = null,
    val subjectCharset: Int? = null,
    val contentType: String? = null,
    val version: Int? = null,
    val size: Long? = null,
    val priority: Int? = null,
    val messageClass: String? = null,
    val textOnly: Boolean = false,
    val locked: Boolean = false,
    val subId: Int? = null,
    /** The people of the chat, without the user's own number. */
    val recipients: List<String> = emptyList(),
    val addresses: List<MmsAddress> = emptyList(),
    val parts: List<MmsPart> = emptyList(),
    val marks: MessageMarks = MessageMarks(),
    /** Sent, and the report of the delivery has come. */
    val delivered: Boolean = false,
)

/** [type]: 137 from, 151 to, 130 cc, 129 bcc. */
@Serializable
data class MmsAddress(val address: String, val type: Int, val charset: Int = 106)

@Serializable
data class MmsPart(
    val contentType: String,
    val seq: Int = 0,
    val name: String? = null,
    val charset: Int? = null,
    val disposition: String? = null,
    val fileName: String? = null,
    val contentId: String? = null,
    val contentLocation: String? = null,
    val text: String? = null,
    /** Name of the zip entry with the bytes. Null = text only, or the picture was left out. */
    val file: String? = null,
    /** The phone could read only the start of this picture. Another copy of the message may bring all of it. */
    val cut: Boolean = false,
) {
    /** Tells the pictures of one message apart. The same on every phone. */
    internal val label: String get() = "$contentType ${name ?: fileName ?: contentLocation ?: contentId ?: ""}"
    /** A contact card is a file even though its type starts with "text/". */
    internal val isFile: Boolean get() = text == null && contentType !in ROW_ONLY
}

/** Android can store these MMS parts in the row alone, without an attachment file. */
internal val ROW_ONLY = setOf("text/plain", "application/smil")

internal const val MMS_FROM = 137
internal const val MMS_TO = 151
internal const val MMS_SEND = 128
internal const val MMS_RECEIVED = 132
/** In the status of a sent MMS: the other phone has fetched it. In a received one the status is about our own download. */
internal const val MMS_FETCHED = 129
internal const val OWN_NUMBER = "insert-address-token"
/** Android's chat for messages without a sender. */
internal const val UNKNOWN_SENDER = "UNKNOWN_SENDER"
