package com.dhananjaytech.messages.backup.exchange

import com.dhananjaytech.messages.backup.format.isHalfCharacter
import com.dhananjaytech.messages.backup.format.isMedia
import com.dhananjaytech.messages.backup.store.MMS_FETCHED
import com.dhananjaytech.messages.backup.store.MessageStore
import com.dhananjaytech.messages.backup.store.SmsRecord
import com.dhananjaytech.messages.backup.store.StoredMms
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.FilterOutputStream
import java.io.OutputStream
import java.util.Base64

/** Writes the open format of "SMS Backup & Restore", which many apps can read. Not encrypted. Closes [out]. */
internal class XmlExport(private val store: MessageStore, private val pictures: Boolean, private val onProgress: (Int) -> Unit = {}) {
    private lateinit var out: OutputStream
    private var done = 0

    suspend fun write(target: OutputStream): Int = target.buffered(64 * 1024).use {
        out = it
        text("<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>\n<smses count=\"${store.counts().total}\">\n")
        store.readSms { group ->
            currentCoroutineContext().ensureActive()
            group.forEach { stored -> write(stored.sms) }
            done += group.size
            onProgress(done)
        }
        store.readMms { stored -> write(stored); onProgress(++done) }
        text("</smses>\n")
        done
    }

    private fun write(sms: SmsRecord) {
        tag(
            "sms",
            "protocol" to (sms.protocol ?: 0), "address" to sms.address, "date" to sms.date, "type" to sms.type, "subject" to sms.subject,
            "body" to sms.body, "toa" to null, "sc_toa" to null, "service_center" to sms.serviceCenter, "read" to flag(sms.read),
            "status" to sms.status, "locked" to flag(sms.locked), "date_sent" to sms.dateSent, "sub_id" to (sms.subId ?: -1),
        )
        text(" />\n")
    }

    private suspend fun write(stored: StoredMms) {
        currentCoroutineContext().ensureActive()
        val mms = stored.mms
        tag(
            "mms",
            "date" to mms.date, "ct_t" to mms.contentType, "msg_box" to mms.box, "address" to mms.recipients.joinToString("~"),
            "sub" to mms.subject, "sub_cs" to mms.subjectCharset, "read" to flag(mms.read), "seen" to 1, "m_id" to mms.messageId,
            "m_type" to mms.messageType, "m_size" to mms.size, "m_cls" to mms.messageClass, "tr_id" to mms.transactionId, "v" to mms.version,
            "pri" to mms.priority, "text_only" to flag(mms.textOnly), "locked" to flag(mms.locked), "date_sent" to mms.dateSent, "sub_id" to (mms.subId ?: -1),
            "st" to MMS_FETCHED.takeIf { mms.delivered },
        )
        text(">\n<parts>\n")
        mms.parts.forEachIndexed { index, part ->
            tag(
                "part",
                "seq" to part.seq, "ct" to part.contentType, "name" to part.name, "chset" to part.charset, "cd" to part.disposition,
                "fn" to part.fileName, "cid" to part.contentId, "cl" to part.contentLocation, "text" to part.text,
            )
            if (part.text == null && (pictures || !part.contentType.isMedia())) {
                store.openPartOrNull(stored.partIds[index])?.use { bytes ->
                    text(" data=\"")
                    // Closing the encoder writes the last letters; the file itself must stay open.
                    Base64.getEncoder().wrap(object : FilterOutputStream(out) {
                        override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
                        override fun close() = Unit
                    }).use { bytes.copyTo(it) }
                    text("\"")
                }
            }
            text(" />\n")
        }
        text("</parts>\n<addrs>\n")
        mms.addresses.forEach { tag("addr", "address" to it.address, "type" to it.type, "charset" to it.charset); text(" />\n") }
        text("</addrs>\n</mms>\n")
    }

    private fun flag(on: Boolean) = if (on) 1 else 0

    private fun tag(name: String, vararg attributes: Pair<String, Any?>) =
        text(attributes.joinToString(" ", "<$name ") { (key, value) -> "$key=\"${if (value == null) "null" else escape(value.toString())}\"" })

    private fun text(text: String) = out.write(text.toByteArray())
}

/**
 * Control characters, which XML forbids, are left out. Half an emoji is written as a number, the way
 * "SMS Backup & Restore" writes emoji: strict XML programs refuse it, but nothing is lost.
 */
internal fun escape(text: String): String = buildString(text.length + 16) {
    text.forEachIndexed { i, c ->
        when {
            c == '&' -> append("&amp;")
            c == '<' -> append("&lt;")
            c == '>' -> append("&gt;")
            c == '"' -> append("&quot;")
            c == '\n' || c == '\r' || c == '\t' || text.isHalfCharacter(i) -> append("&#").append(c.code).append(';')
            c < ' ' || c == '\uFFFE' || c == '\uFFFF' -> Unit
            else -> append(c)
        }
    }
}
