package com.dhananjaytech.messages.telephony.store

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.Telephony.Mms
import android.provider.Telephony.Sms
import android.provider.Telephony.Threads
import com.dhananjaytech.messages.design.phone.isDefaultSmsApp
import com.dhananjaytech.messages.telephony.Store
import com.dhananjaytech.messages.telephony.StoredRef
import com.dhananjaytech.messages.telephony.db.int
import com.dhananjaytech.messages.telephony.db.long
import com.dhananjaytech.messages.telephony.db.longOrNull
import com.dhananjaytech.messages.telephony.db.text
import com.dhananjaytech.messages.telephony.receive.IncomingSms
import com.dhananjaytech.messages.telephony.sameNumber

/** Android's store refused a write: we are not the default SMS app, the phone is locked, or the disk is full. */
class StoreException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Reads and writes Android's own SMS table, the master copy of every message. */
class SmsStore(private val context: Context) {
    private val resolver get() = context.messageStore()

    /**
     * The row of a message that an earlier, interrupted attempt already stored. Our received time is unique, but not when our
     * disk is full: then the same words on the other SIM are another message.
     */
    fun findIncoming(sms: IncomingSms, receivedAt: Long): Long? {
        val same = "${Sms.DATE}=? AND ${Sms.ADDRESS}=? AND ${Sms.BODY}=? AND ${Sms.TYPE}=${Sms.MESSAGE_TYPE_INBOX}"
        return find(same + onSim(sms.sub), receivedAt, sms.address, sms.body)
    }

    fun insertIncoming(sms: IncomingSms, receivedAt: Long): Long = insert(
        Sms.Inbox.CONTENT_URI,
        ContentValues().apply {
            put(Sms.ADDRESS, sms.address)
            put(Sms.BODY, sms.body)
            put(Sms.DATE, receivedAt)
            put(Sms.DATE_SENT, if (sms.sentAt > 0) sms.sentAt else receivedAt)
            put(Sms.READ, 0)
            put(Sms.SEEN, 0)
            put(Sms.PROTOCOL, sms.protocol)
            put(Sms.REPLY_PATH_PRESENT, if (sms.replyPath) 1 else 0)
            sms.serviceCenter?.let { put(Sms.SERVICE_CENTER, it) }
            sms.subject?.let { put(Sms.SUBJECT, it) }
            if (sms.sub >= 0) put(Sms.SUBSCRIPTION_ID, sms.sub)
            put(Sms.THREAD_ID, threadId(setOf(sms.address)))
        },
    )

    /**
     * Returns the row and whether it was inserted here. A kill between the insert and our note of its number leaves a row that
     * this finds again, also in a store that rounds the time or writes the number in another way. [isTaken] = this row belongs to
     * another message of ours. Some stores have no subscription column.
     */
    fun saveOutgoing(recipients: List<String>, body: String, at: Long, sub: Int, thread: Long, report: Boolean, country: String?, isTaken: (Long) -> Boolean): Pair<Long, Boolean> = context.guarded("save") {
        val where = "${Sms.DATE}>? AND ${Sms.DATE}<? AND ${Sms.BODY}=? AND ${Sms.TYPE}=${Sms.MESSAGE_TYPE_OUTBOX}"
        val rows = resolver.query(Sms.CONTENT_URI, null, where, arrayOf((at - ROUNDING).toString(), (at + ROUNDING).toString(), body), null)
            ?: throw StoreException("no answer from the SMS store")
        val (found, hasSim) = rows.use {
            val ours = buildList { while (it.moveToNext()) if (it.outgoing().matches(recipients, body, at, sub, allowSent = false, country)) add(it.long(Sms._ID) to it.long(Sms.DATE)) }
            ours.filterNot { (id, _) -> isTaken(id) }.minByOrNull { (_, date) -> kotlin.math.abs(date - at) }?.first to
                runCatching { it.getColumnIndex(Sms.SUBSCRIPTION_ID) >= 0 }.getOrDefault(false)
        }
        if (found != null) found to false else insertOutgoing(recipients.joinToString(";"), body, at, if (hasSim) sub else -1, thread, report) to true
    }

    /** Rows that say "sending" since before [before]. */
    fun stillSending(before: Long): List<Long> = context.guarded("query") {
        val found = resolver.query(Sms.CONTENT_URI, arrayOf(Sms._ID), "$ON_ITS_WAY AND ${Sms.DATE}<?", arrayOf(before.toString()), "${Sms.DATE} DESC")
            ?: throw StoreException("no answer from the SMS store")
        found.use { buildList { while (size < AT_ONCE && it.moveToNext()) add(it.getLong(0)) } }
    }

    /**
     * Ends a row that nobody sends. "Sent" only when it is surely the second copy of a message that went out: "Not sent" would
     * make the user send that once more. The proof is the time: no two messages of our outbox have the same millisecond, and
     * [isOurs] says that the one that was sent at this time is ours. A whole second proves nothing, because some stores round.
     * Without the proof it says "Not sent", and the user sees both. False = it is not there any more, or it has another state.
     */
    fun giveUp(id: Long, country: (Int) -> String?, isOurs: (id: Long, at: Long) -> Boolean): Boolean = context.guarded("give up") {
        val row = outgoing(id) ?: return@guarded false
        val twin = "${Sms.TYPE}=${Sms.MESSAGE_TYPE_SENT} AND ${Sms.BODY}=? AND ${Sms.DATE}=?"
        val wentOut = row.at % 1000 != 0L && resolver.query(Sms.CONTENT_URI, null, twin, arrayOf(row.body, row.at.toString()), null)?.use {
            generateSequence { if (it.moveToNext()) it.long(Sms._ID) to it.outgoing() else null }
                .any { (other, sent) -> sent.matches(row.address.split(';'), row.body, row.at, row.sub, allowSent = true, country(row.sub)) && isOurs(other, row.at) }
        } == true
        val values = ContentValues().apply { put(Sms.TYPE, if (wentOut) Sms.MESSAGE_TYPE_SENT else Sms.MESSAGE_TYPE_FAILED); put(Sms.STATUS, Sms.STATUS_NONE) }
        resolver.update(uri(id), values, ON_ITS_WAY, null) > 0
    }

    private fun insertOutgoing(address: String, body: String, at: Long, sub: Int, thread: Long, report: Boolean): Long = insert(
        Sms.CONTENT_URI,
        ContentValues().apply {
            put(Sms.ADDRESS, address)
            put(Sms.BODY, body)
            put(Sms.DATE, at)
            put(Sms.READ, 1)
            put(Sms.SEEN, 1)
            put(Sms.TYPE, Sms.MESSAGE_TYPE_OUTBOX)
            put(Sms.STATUS, if (report) Sms.STATUS_PENDING else Sms.STATUS_NONE)
            if (sub >= 0) put(Sms.SUBSCRIPTION_ID, sub)
            put(Sms.THREAD_ID, thread)
        },
    )

    /** [report] = what the delivery reports say, if anything. In one write: Android takes both or refuses both. False also when the row has other words by now. */
    fun setOutgoing(id: Long, body: String, type: Int, report: Int?) = update(id, "${Sms.BODY}=? AND ${Sms.TYPE}<>${Sms.MESSAGE_TYPE_INBOX}", body) {
        put(Sms.TYPE, type)
        put(Sms.ERROR_CODE, 0)
        report?.let { put(Sms.STATUS, it) }
    }

    fun markRead(id: Long) = update(id) { put(Sms.READ, 1); put(Sms.SEEN, 1) }

    /** The texts that went, or were to go, to [address] after [since]. */
    fun sentTo(address: String, since: Long): List<String> = context.guarded("read") {
        val where = "${Sms.ADDRESS}=? AND ${Sms.DATE}>? AND ${Sms.TYPE} NOT IN (${Sms.MESSAGE_TYPE_INBOX},${Sms.MESSAGE_TYPE_DRAFT})"
        resolver.query(Sms.CONTENT_URI, arrayOf(Sms.BODY), where, arrayOf(address, since.toString()), null)?.use { buildList { while (it.moveToNext()) add(it.getString(0).orEmpty()) } }.orEmpty()
    }

    /** Null when the row is gone. */
    fun isRead(id: Long): Boolean? = context.guarded("read") {
        val found = resolver.query(uri(id), arrayOf(Sms.READ), null, null, null) ?: throw StoreException("no answer from the SMS store")
        found.use { if (it.moveToFirst()) it.getInt(0) != 0 else null }
    }

    private fun Cursor.sub() = runCatching { longOrNull(Sms.SUBSCRIPTION_ID)?.toInt() }.getOrNull() ?: -1

    class Outgoing(val address: String, val body: String, val at: Long, val sub: Int, val thread: Long, val type: Int) {
        fun matches(recipients: List<String>, text: String, date: Long, sim: Int, allowSent: Boolean, country: String?): Boolean {
            if (body != text || !sameSim(sub, sim)) return false
            // Older adoptions used the time of the retry. Some stores also round our date.
            when (type) {
                Sms.MESSAGE_TYPE_FAILED, Sms.MESSAGE_TYPE_OUTBOX -> Unit
                Sms.MESSAGE_TYPE_SENT -> if (!allowSent || at != date) return false
                Sms.MESSAGE_TYPE_QUEUED -> if (at != date) return false
                else -> return false
            }
            val stored = address.split(';')
            return stored.size == recipients.size && stored.indices.all { i ->
                val a = stored[i]
                val b = recipients[i]
                a == b || a.count(Char::isDigit) >= 10 && b.count(Char::isDigit) >= 10 &&
                    a.none(Char::isLetter) && b.none(Char::isLetter) && sameNumber(a, b, country)
            }
        }
    }

    /** Query the provider's own columns so a missing optional sub_id cannot prevent a send. */
    fun outgoing(id: Long): Outgoing? = context.guarded("read") {
        val row = resolver.query(uri(id), null, null, null, null) ?: throw StoreException("no answer from the SMS store")
        row.use {
            if (it.moveToFirst()) it.outgoing() else null
        }
    }

    private fun Cursor.outgoing() = Outgoing(text(Sms.ADDRESS).orEmpty(), text(Sms.BODY).orEmpty(), long(Sms.DATE), sub(), long(Sms.THREAD_ID), int(Sms.TYPE))

    fun delete(id: Long): Boolean = context.guarded("delete") { resolver.delete(uri(id), null, null) > 0 }

    /** Can the store be read now? Used by the health check. */
    fun readable(): Boolean = runCatching { resolver.query(Sms.CONTENT_URI, arrayOf(Sms._ID), null, null, "${Sms.DATE} DESC LIMIT 1")?.use { true } }.getOrNull() == true

    fun threadId(addresses: Set<String>): Long = context.guarded("thread") { Threads.getOrCreateThreadId(context, addresses) }

    private fun find(where: String, vararg args: Any): Long? = context.guarded("query") {
        val found = resolver.query(Sms.CONTENT_URI, arrayOf(Sms._ID), where, Array(args.size) { args[it].toString() }, null)
            ?: throw StoreException("no answer from the SMS store")
        found.use { if (it.moveToFirst()) it.getLong(0) else null }
    }

    /** Android answers a refused insert with row 0 instead of an error, so the row number is checked. */
    private fun insert(table: Uri, values: ContentValues): Long = context.guarded("insert") {
        val uri = resolver.insert(table, values) ?: throw StoreException("insert gave no row")
        val id = ContentUris.parseId(uri)
        if (id <= 0) throw StoreException("insert was refused")
        id
    }

    private fun update(id: Long, where: String? = null, arg: String? = null, values: ContentValues.() -> Unit): Boolean =
        context.guarded("update") { resolver.update(uri(id), ContentValues().apply(values), where, arg?.let { arrayOf(it) }) > 0 }

    private fun uri(id: Long) = ContentUris.withAppendedId(Sms.CONTENT_URI, id)

    companion object {
        /** So far a store may move our time: some keep whole seconds. */
        const val ROUNDING = 1_000L
        private const val ON_ITS_WAY = "${Sms.TYPE} IN (${Sms.MESSAGE_TYPE_OUTBOX},${Sms.MESSAGE_TYPE_QUEUED})"
        private const val AT_ONCE = 50
    }
}

private fun sameSim(a: Int, b: Int) = a < 0 || b < 0 || a == b

/** Only rows of this SIM, and those that do not say which one. The column has the same name for SMS and MMS. */
internal fun onSim(sub: Int): String =
    if (sub < 0) "" else " AND (${Sms.SUBSCRIPTION_ID} IS NULL OR ${Sms.SUBSCRIPTION_ID}<0 OR ${Sms.SUBSCRIPTION_ID}=$sub)"

/** Dates for ordering a chat without indexing every message behind its buttons. SMS and MMS use the same column names. */
internal fun Context.messageTimes(refs: List<StoredRef>, unreadOnly: Boolean): Map<StoredRef, Long> = guarded("read") {
    buildMap {
        for ((store, rows) in refs.groupBy { it.store }) {
            val mms = store == Store.MMS
            val uri = if (mms) Mms.CONTENT_URI else Sms.CONTENT_URI
            for (batch in rows.chunked(500)) {
                val where = "${Sms._ID} IN (${batch.joinToString { "?" }})" + if (unreadOnly) " AND ${Sms.READ}=0" else ""
                val found = messageStore().query(uri, arrayOf(Sms._ID, Sms.DATE), where, batch.map { it.id.toString() }.toTypedArray(), null)
                    ?: throw StoreException("no answer from the message store")
                found.use {
                    while (it.moveToNext()) put(StoredRef(store, it.getLong(0)), it.getLong(1) * if (mms) 1000 else 1)
                }
            }
        }
    }
}

/** Nothing of Android's message store is read or changed without the role: see [isDefaultSmsApp]. */
internal fun Context.messageStore(): ContentResolver = if (isDefaultSmsApp()) contentResolver else throw StoreException("not the default SMS app")

internal inline fun <T> Context.guarded(what: String, block: () -> T): T = try {
    messageStore()
    block()
} catch (e: StoreException) {
    throw e
} catch (e: RuntimeException) {
    throw StoreException("$what failed", e)
}
