package com.dhananjaytech.messages.backup.store

import android.content.ContentValues
import android.database.Cursor
import android.provider.Telephony.Mms
import android.provider.Telephony.Sms

/* Android's columns to our records and back. A column can be missing on some phones. */

/** Stands in the transaction id while an MMS is being restored, and in the disposition of a picture that is being added. */
internal const val HALF_WRITTEN = "restoring-not-finished"

internal fun Cursor.text(column: String): String? = getColumnIndex(column).let { if (it < 0 || isNull(it)) null else getString(it) }
internal fun Cursor.long(column: String): Long? = getColumnIndex(column).let { if (it < 0 || isNull(it)) null else getLong(it) }
internal fun Cursor.int(column: String): Int? = long(column)?.toInt()

internal fun Cursor.toSms() = SmsRecord(
    address = text(Sms.ADDRESS).orEmpty(),
    body = text(Sms.BODY).orEmpty(),
    date = long(Sms.DATE) ?: 0,
    type = int(Sms.TYPE) ?: Box.INBOX,
    dateSent = long(Sms.DATE_SENT) ?: 0,
    read = int(Sms.READ) != 0,
    status = int(Sms.STATUS) ?: Sms.STATUS_NONE,
    serviceCenter = text(Sms.SERVICE_CENTER),
    subject = text(Sms.SUBJECT),
    protocol = int(Sms.PROTOCOL),
    locked = int(Sms.LOCKED) == 1,
    subId = int(Sms.SUBSCRIPTION_ID)?.takeIf { it >= 0 },
)

/** [thread] null = Android finds the chat by the address, which works for one person only. */
internal fun SmsRecord.toValues(thread: Long? = null) = ContentValues().apply {
    thread?.let { put(Sms.THREAD_ID, it) }
    put(Sms.ADDRESS, address)
    put(Sms.BODY, body)
    put(Sms.DATE, date)
    put(Sms.DATE_SENT, dateSent)
    put(Sms.TYPE, Box.safeForRestore(type))
    put(Sms.READ, if (read) 1 else 0)
    put(Sms.SEEN, 1) // no notification for old messages
    // Nobody will report a delivery any more.
    put(Sms.STATUS, if (status == Sms.STATUS_PENDING) Sms.STATUS_NONE else status)
    put(Sms.LOCKED, if (locked) 1 else 0)
    serviceCenter?.let { put(Sms.SERVICE_CENTER, it) }
    subject?.let { put(Sms.SUBJECT, it) }
    protocol?.let { put(Sms.PROTOCOL, it) }
    // SIM numbers differ between phones: "Unknown SIM" is right, a guess is not.
    put(Sms.SUBSCRIPTION_ID, -1)
}

internal fun Cursor.toMms(recipients: List<String>, addresses: List<MmsAddress>, parts: List<MmsPart>) = MmsRecord(
    date = (long(Mms.DATE) ?: 0) * 1000,
    box = int(Mms.MESSAGE_BOX) ?: Box.INBOX,
    dateSent = (long(Mms.DATE_SENT) ?: 0) * 1000,
    read = int(Mms.READ) != 0,
    messageType = int(Mms.MESSAGE_TYPE),
    messageId = text(Mms.MESSAGE_ID),
    transactionId = text(Mms.TRANSACTION_ID),
    subject = text(Mms.SUBJECT),
    subjectCharset = int(Mms.SUBJECT_CHARSET),
    contentType = text(Mms.CONTENT_TYPE),
    version = int(Mms.MMS_VERSION),
    size = long(Mms.MESSAGE_SIZE),
    priority = int(Mms.PRIORITY),
    messageClass = text(Mms.MESSAGE_CLASS),
    textOnly = int(Mms.TEXT_ONLY) == 1,
    locked = int(Mms.LOCKED) == 1,
    subId = int(Mms.SUBSCRIPTION_ID)?.takeIf { it >= 0 },
    recipients = recipients,
    addresses = addresses,
    parts = parts,
    delivered = int(Mms.MESSAGE_BOX) == Box.SENT && int(Mms.STATUS) == MMS_FETCHED,
)

internal fun MmsRecord.toValues(threadId: Long) = ContentValues().apply {
    put(Mms.THREAD_ID, threadId)
    put(Mms.DATE, date / 1000)
    put(Mms.DATE_SENT, dateSent / 1000)
    put(Mms.MESSAGE_BOX, Box.safeForRestore(box))
    put(Mms.READ, if (read) 1 else 0)
    put(Mms.SEEN, 1)
    put(Mms.MESSAGE_TYPE, messageType ?: if (box == Box.INBOX) MMS_RECEIVED else MMS_SEND)
    put(Mms.MMS_VERSION, version ?: 18)
    put(Mms.CONTENT_TYPE, contentType ?: "application/vnd.wap.multipart.related")
    put(Mms.TRANSACTION_ID, HALF_WRITTEN)
    messageId?.let { put(Mms.MESSAGE_ID, it) }
    subject?.let { put(Mms.SUBJECT, it) }
    subjectCharset?.let { put(Mms.SUBJECT_CHARSET, it) }
    size?.let { put(Mms.MESSAGE_SIZE, it) }
    priority?.let { put(Mms.PRIORITY, it) }
    messageClass?.let { put(Mms.MESSAGE_CLASS, it) }
    if (delivered && box == Box.SENT) put(Mms.STATUS, MMS_FETCHED)
    put(Mms.TEXT_ONLY, if (textOnly) 1 else 0)
    put(Mms.LOCKED, if (locked) 1 else 0)
    put(Mms.SUBSCRIPTION_ID, -1)
}

internal fun Cursor.toPart() = MmsPart(
    contentType = text(Mms.Part.CONTENT_TYPE) ?: "application/octet-stream",
    seq = int(Mms.Part.SEQ) ?: 0,
    name = text(Mms.Part.NAME),
    charset = int(Mms.Part.CHARSET),
    disposition = text(Mms.Part.CONTENT_DISPOSITION),
    fileName = text(Mms.Part.FILENAME),
    contentId = text(Mms.Part.CONTENT_ID),
    contentLocation = text(Mms.Part.CONTENT_LOCATION),
    text = text(Mms.Part.TEXT),
)

internal fun MmsPart.toValues() = ContentValues().apply {
    put(Mms.Part.CONTENT_TYPE, contentType)
    put(Mms.Part.SEQ, seq)
    name?.let { put(Mms.Part.NAME, it) }
    charset?.let { put(Mms.Part.CHARSET, it) }
    disposition?.let { put(Mms.Part.CONTENT_DISPOSITION, it) }
    fileName?.let { put(Mms.Part.FILENAME, it) }
    contentId?.let { put(Mms.Part.CONTENT_ID, it) }
    contentLocation?.let { put(Mms.Part.CONTENT_LOCATION, it) }
    text?.let { put(Mms.Part.TEXT, it) }
}

internal fun Cursor.toAddress(): MmsAddress? =
    text(Mms.Addr.ADDRESS)?.let { MmsAddress(it, int(Mms.Addr.TYPE) ?: MMS_TO, int(Mms.Addr.CHARSET) ?: 106) }
