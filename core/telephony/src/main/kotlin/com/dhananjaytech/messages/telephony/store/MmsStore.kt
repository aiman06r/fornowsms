package com.dhananjaytech.messages.telephony.store

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.Telephony.Mms
import android.provider.Telephony.Threads
import com.dhananjaytech.messages.design.phone.isDefaultSmsApp
import com.dhananjaytech.messages.telephony.R
import com.dhananjaytech.messages.telephony.mms.Charsets
import com.dhananjaytech.messages.telephony.mms.DeliveryInd
import com.dhananjaytech.messages.telephony.mms.MULTIPART_RELATED
import com.dhananjaytech.messages.telephony.mms.MessageType
import com.dhananjaytech.messages.telephony.mms.NotificationInd
import com.dhananjaytech.messages.telephony.mms.PduPart
import com.dhananjaytech.messages.telephony.mms.RetrieveConf
import com.dhananjaytech.messages.telephony.mms.SMIL
import com.dhananjaytech.messages.telephony.mms.SendReq
import com.dhananjaytech.messages.telephony.mms.identity
import com.dhananjaytech.messages.telephony.receive.IncomingSms

/**
 * Android's MMS tables. A message gets its row first, then its people and parts, and one last update makes it valid.
 * After a crash the parts are written again into the same row, so there is never a second copy.
 */
class MmsStore(private val context: Context) {
    private val resolver get() = context.messageStore()

    /** Without the role nothing is fetched from the network: Android would not let us keep it. */
    fun isOurs(): Boolean = context.isDefaultSmsApp()

    /** "A picture message is waiting." Shown in the chat until the content is there. */
    fun insertWaiting(note: NotificationInd, from: String, at: Long, sub: Int): Long {
        val id = insert(
            Mms.Inbox.CONTENT_URI,
            base(at, sub, threadId(setOf(from)), MessageType.NOTIFICATION_IND).apply {
                put(Mms.READ, 0)
                put(Mms.SEEN, 0)
                put(Mms.TRANSACTION_ID, note.transactionId)
                put(Mms.CONTENT_LOCATION, note.contentLocation)
                put(Mms.MESSAGE_CLASS, note.messageClass)
                put(Mms.MESSAGE_SIZE, note.sizeBytes)
                note.expiry?.let { put(Mms.EXPIRY, if (note.expiryIsRelative) at / 1000 + it else it) }
                // The subject may belong to a locked group. Only the download names the group.
            },
        )
        addAddresses(id, listOf(from to FROM))
        return id
    }

    // A provider can drop optional headers. Two known values must still agree.
    private fun announcements(note: NotificationInd, sub: Int, at: Long, type: Int, id: Long? = null): List<Long> {
        val where = "msg_box=${Mms.MESSAGE_BOX_INBOX} AND m_type=$type AND date=${at / 1000} AND ct_l=?" +
            " AND (tr_id IS NULL OR tr_id='' OR tr_id=? OR ?='')" +
            (if (sub < 0) "" else " AND (sub_id IS NULL OR sub_id='' OR sub_id<0 OR sub_id=$sub)") +
            (if (id == null) "" else " AND _id=$id")
        return findAll(where, note.contentLocation, note.transactionId, note.transactionId)
    }

    private fun people(id: Long): List<Pair<String, Int>> =
        resolver.query(Uri.withAppendedPath(uri(id), "addr"), arrayOf("address", "type"), null, null, null)?.use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0) to c.getInt(1)) }
        } ?: throw StoreException("no answer from the MMS address store")

    /**
     * A kill can leave no addresses, the announcement sender, or the actual sender from the download. [isTaken] = the row belongs
     * to another announcement: a store without a SIM number does not tell apart what came to two SIMs in one second.
     */
    fun findWaiting(note: NotificationInd, sub: Int, at: Long, from: String, downloaded: String? = null, id: Long? = null, isTaken: (Long) -> Boolean = { false }): Long? {
        val unknown = context.getString(R.string.tel_unknown_sender)
        val candidates = announcements(note, sub, at, MessageType.NOTIFICATION_IND, id).filterNot(isTaken)
        val (row, addresses) = candidates.map { it to people(it) }.firstOrNull { (_, people) ->
            people.isEmpty() || people.filter { it.second == FROM }.singleOrNull()?.first in listOfNotNull(from, unknown, downloaded)
        } ?: return null
        if (addresses.isEmpty()) addAddresses(row, listOf(from to FROM))
        return row
    }

    /** A kill after the final update left the complete picture in place. Never clear a finished row. */
    fun isFinished(id: Long, note: NotificationInd, sub: Int, at: Long, message: RetrieveConf, from: String, subject: String?): Boolean =
        announcements(note, sub, at, MessageType.RETRIEVE_CONF, id).isNotEmpty() &&
            sameContent(id, message, from, subject, note)

    /** The announcement that stands in row [id], or null when the row is gone or has its content already. */
    fun waiting(id: Long): Pair<NotificationInd, IncomingSms>? = context.guarded("read") {
        val from = resolver.query(Uri.withAppendedPath(uri(id), "addr"), arrayOf(Mms.Addr.ADDRESS), "${Mms.Addr.TYPE}=$FROM", null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
        val columns = arrayOf(Mms.MESSAGE_TYPE, Mms.TRANSACTION_ID, Mms.CONTENT_LOCATION, Mms.DATE, Mms.SUBSCRIPTION_ID, Mms.MESSAGE_SIZE, Mms.EXPIRY)
        resolver.query(uri(id), columns, null, null, null)?.use {
            if (!it.moveToFirst() || it.getInt(0) != MessageType.NOTIFICATION_IND) return@use null
            val note = NotificationInd(it.getString(1) ?: return@use null, it.getString(2) ?: return@use null, from, null, "personal", it.getLong(5), it.getLong(6).takeIf { at -> at > 0 }, false)
            val sub = if (it.isNull(4)) -1 else it.getInt(4)
            note to IncomingSms(identity(note, sub), from ?: context.getString(R.string.tel_unknown_sender), "", it.getLong(3) * 1000, sub)
        }
    }

    /** A centre can reuse an id. Drop only a proven repeat on the same line, including the actual attachment bytes. */
    fun isRepeat(message: RetrieveConf, except: Long, sub: Int, subject: String?): Boolean {
        val id = message.messageId ?: return false
        val date = message.date ?: return false
        val from = message.from ?: return false
        if (sub < 0) return false
        val matches = findAll("m_id=? AND m_type=${MessageType.RETRIEVE_CONF} AND _id<>? AND sub_id=$sub AND date_sent=?", id, except, date)
        return matches.any { row -> sameContent(row, message, from, subject) }
    }

    private fun sameContent(row: Long, message: RetrieveConf, from: String, subject: String?, note: NotificationInd? = null): Boolean {
        val addresses = people(row)
        val sender = addresses.firstOrNull()?.first ?: return false
        if (sender != from && (note == null || sender != note.from && sender != context.getString(R.string.tel_unknown_sender))) return false
        if (addresses != listOf(sender to FROM) + message.to.map { it to TO } + message.cc.map { it to CC }) return false
        val encoded = subject?.takeUnless { it.isBlank() }?.toByteArray()?.toString(kotlin.text.Charsets.ISO_8859_1)
        val headers = arrayOf(Mms.SUBJECT, Mms.MESSAGE_ID, Mms.DATE_SENT)
        val same = resolver.query(uri(row), headers, null, null, null)?.use {
            it.moveToFirst() && it.getString(0) == encoded && it.getString(1) == message.messageId && it.getLong(2) == (message.date ?: 0L)
        } ?: throw StoreException("no answer from the MMS store")
        if (!same) return false
        return resolver.query(Uri.withAppendedPath(uri(row), "part"), arrayOf("_id", "ct", "text"), null, null, "seq")?.use { c ->
            // addParts stores the layout first (seq = -1), regardless of its wire position.
            c.count == message.parts.size && message.parts.sortedBy { it.mime.lowercase() != SMIL }.all { part ->
                c.moveToNext() && c.getString(1) == part.mime.lowercase() && when (c.getString(1)) {
                    "text/plain", SMIL -> c.getString(2) == part.text
                    else -> resolver.openInputStream(Uri.parse("content://mms/part/${c.getLong(0)}"))?.use { input ->
                        val buffer = ByteArray(8192)
                        var offset = 0
                        while (offset < part.data.size) {
                            val n = input.read(buffer)
                            if (n <= 0 || offset + n > part.data.size || (0 until n).any { buffer[it] != part.data[offset + it] }) return@all false
                            offset += n
                        }
                        input.read() == -1
                    } == true
                }
            }
        } == true
    }

    /** Turns the waiting row of [note] into the full message. */
    fun complete(id: Long, note: NotificationInd, message: RetrieveConf, from: String, others: List<String>, thread: Long, incomplete: Boolean = false, subject: String? = message.subject) = context.guarded("complete") {
        fun check() { if (find("$WAITING AND _id=$id", note.contentLocation) == null) throw StoreException("complete was refused") }
        val people = ArrayList<Long>()
        val parts = ArrayList<Uri>()
        // What stands in the row while it is ours, and only that, goes: a moment later the number can belong to another message.
        // Without an answer nothing changes: the new content would stand beside the old. The file stays for the next try.
        val oldParts = contentIds(id, "part")
        val oldPeople = contentIds(id, "addr")
        check()
        clear(id, "part", oldParts)
        clear(id, "addr", oldPeople)
        // In one step with the last look: the row can be deleted while we write, and Android gives its number to another message.
        val done = try {
            check()
            addAddresses(id, listOf(from to FROM) + message.to.map { it to TO } + message.cc.map { it to CC }, people)
            addParts(id, message.parts, parts, ::check)
            update(id, WAITING, note.contentLocation) {
                put(Mms.MESSAGE_TYPE, if (incomplete) MessageType.NOTIFICATION_IND else MessageType.RETRIEVE_CONF)
                put(Mms.CONTENT_TYPE, message.contentType)
                put(Mms.THREAD_ID, thread)
                message.messageId?.let { put(Mms.MESSAGE_ID, it) }
                message.date?.let { put(Mms.DATE_SENT, it) }
                put(Mms.MESSAGE_SIZE, message.parts.sumOf { it.data.size })
                putNull(Mms.STATUS)
                subject(subject)
            }
        } catch (e: Exception) {
            takeBack(id, people, parts)
            throw e
        }
        // Do not acknowledge a picture until a row really holds it.
        if (!done) {
            takeBack(id, people, parts)
            throw StoreException("complete was refused")
        }
        // The first row stood in the chat of the sender alone; that chat may now be empty.
        if (others.isNotEmpty()) runCatching { resolver.delete(Threads.OBSOLETE_THREADS_URI, null, null) }
    }

    fun insertOutgoing(message: SendReq, at: Long, sub: Int, thread: Long): Long = insert(
        Mms.Outbox.CONTENT_URI,
        base(at, sub, thread, MessageType.SEND_REQ).apply {
            put(Mms.READ, 1)
            put(Mms.SEEN, 1)
            put(Mms.TRANSACTION_ID, message.transactionId)
            put(Mms.CONTENT_TYPE, MULTIPART_RELATED)
            put(Mms.MESSAGE_CLASS, "personal")
            put(Mms.DELIVERY_REPORT, if (message.deliveryReport) YES else NO)
            put(Mms.MESSAGE_SIZE, message.parts.sumOf { it.data.size })
            subject(message.subject)
        },
    )

    fun fillOutgoing(id: Long, message: SendReq) = context.guarded("fill") {
        clearContent(id)
        addAddresses(id, listOf(OWN to FROM) + message.to.map { it to TO })
        addParts(id, message.parts)
    }

    /** Another SMS app can have sent our failed message meanwhile. Then it must not go out again: [allowSent] = false leaves it out. */
    fun findOutgoing(transactionId: String, allowSent: Boolean = true): Long? =
        find("${Mms.TRANSACTION_ID}=? AND ${Mms.MESSAGE_TYPE}=${MessageType.SEND_REQ}" + (if (allowSent) "" else " AND ${Mms.MESSAGE_BOX}<>${Mms.MESSAGE_BOX_SENT}"), transactionId)

    /** [transactionId] = our name for the message. False also when the row has another message by now. */
    fun setOutgoing(id: Long, transactionId: String?, box: Int, messageId: String?, responseStatus: Int?, delivered: Boolean) = update(id, transactionId?.let { "${Mms.TRANSACTION_ID}=?" }, transactionId) {
        put(Mms.MESSAGE_BOX, box)
        // A new try: what the message centre said about the one before does not count any more.
        if (box == Mms.MESSAGE_BOX_OUTBOX) { putNull(Mms.MESSAGE_ID); putNull(Mms.RESPONSE_STATUS) }
        // `:core:data` reads it for the chat.
        if (delivered) put(Mms.STATUS, DeliveryInd.RETRIEVED)
        messageId?.let { put(Mms.MESSAGE_ID, it) }
        responseStatus?.let { put(Mms.RESPONSE_STATUS, it) }
    }

    /** Rows that say "sending" since before [before]. */
    fun stillSending(before: Long): List<Long> = findAll("$ON_ITS_WAY AND ${Mms.DATE}<?", before / 1000).take(AT_ONCE)

    /** Ends a row that nobody sends. False = it is not there any more, or it has another state. */
    fun giveUp(id: Long): Boolean = context.guarded("give up") {
        resolver.update(uri(id), ContentValues().apply { put(Mms.MESSAGE_BOX, Mms.MESSAGE_BOX_FAILED) }, ON_ITS_WAY, null) > 0
    }

    /** It says "not sent" at this moment. */
    fun isFailed(id: Long): Boolean = find("_id=$id AND ${Mms.MESSAGE_BOX}=${Mms.MESSAGE_BOX_FAILED}") != null

    /** Rows of the messages that a message centre calls [messageId]. */
    fun findSent(messageId: String): List<Long> = findAll("${Mms.MESSAGE_ID}=? AND ${Mms.MESSAGE_TYPE}=${MessageType.SEND_REQ}", messageId)

    /** For the waiting row of [note]. */
    fun setStatus(id: Long, note: NotificationInd, status: Int) = update(id, WAITING, note.contentLocation) { put(Mms.STATUS, status) }

    fun markRead(id: Long) = update(id) { put(Mms.READ, 1); put(Mms.SEEN, 1) }

    fun isRead(id: Long): Boolean? = context.guarded("read") {
        val found = resolver.query(uri(id), arrayOf(Mms.READ), null, null, null) ?: throw StoreException("no answer from the MMS store")
        found.use { if (it.moveToFirst()) it.getInt(0) != 0 else null }
    }

    /** Deletes the waiting row of [note], and no other message that has its number now. */
    fun deleteWaiting(id: Long, note: NotificationInd): Boolean = context.guarded("delete") { resolver.delete(uri(id), WAITING, arrayOf(note.contentLocation)) > 0 }

    /** Did one of these people write to all of them? Android puts only such a message into the chat of several people. */
    fun hasGroupMms(people: Set<String>): Boolean =
        find("${Mms.THREAD_ID}=${threadId(people)} AND ${Mms.MESSAGE_BOX}=${Mms.MESSAGE_BOX_INBOX} AND ${Mms.MESSAGE_TYPE}=${MessageType.RETRIEVE_CONF}") != null

    fun threadId(addresses: Set<String>): Long = context.guarded("thread") { Threads.getOrCreateThreadId(context, addresses) }

    private fun base(at: Long, sub: Int, thread: Long, type: Int) = ContentValues().apply {
        put(Mms.THREAD_ID, thread)
        put(Mms.DATE, at / 1000)
        put(Mms.MESSAGE_TYPE, type)
        put(Mms.MMS_VERSION, MMS_1_2)
        put(Mms.PRIORITY, NORMAL)
        put(Mms.READ_REPORT, NO)
        if (sub >= 0) put(Mms.SUBSCRIPTION_ID, sub)
    }

    /** Android's table keeps the bytes of a subject as Latin-1 characters and the real character set beside it. */
    private fun ContentValues.subject(text: String?) {
        if (text.isNullOrBlank()) return
        put(Mms.SUBJECT, String(text.toByteArray(kotlin.text.Charsets.UTF_8), kotlin.text.Charsets.ISO_8859_1))
        put(Mms.SUBJECT_CHARSET, Charsets.UTF8)
    }

    private fun clearContent(id: Long) {
        resolver.delete(Uri.withAppendedPath(uri(id), "part"), null, null)
        resolver.delete(Uri.withAppendedPath(uri(id), "addr"), null, null)
    }

    /** What [complete] wrote into a row that is another message now, or that could not be finished. */
    private fun takeBack(id: Long, people: List<Long>, parts: List<Uri>) {
        parts.forEach { runCatching { resolver.delete(it, null, null) } }
        runCatching { clear(id, "addr", people) }
    }

    private fun contentIds(id: Long, what: String): List<Long> =
        resolver.query(Uri.withAppendedPath(uri(id), what), arrayOf("_id"), null, null, null)?.use { buildList { while (it.moveToNext()) add(it.getLong(0)) } }
            ?: throw StoreException("no answer from the MMS store")

    private fun clear(id: Long, what: String, ids: List<Long>) {
        if (ids.isNotEmpty()) resolver.delete(Uri.withAppendedPath(uri(id), what), ids.joinToString(",", "_id IN (", ")"), null)
    }

    /** [added] gets their numbers. */
    private fun addAddresses(id: Long, people: List<Pair<String, Int>>, added: MutableList<Long> = ArrayList()) = people.forEach { (address, type) ->
        val values = ContentValues().apply {
            put(Mms.Addr.ADDRESS, address)
            put(Mms.Addr.TYPE, type)
            put(Mms.Addr.CHARSET, Charsets.UTF8)
        }
        (resolver.insert(Uri.withAppendedPath(uri(id), "addr"), values) ?: throw StoreException("address was refused")).lastPathSegment?.toLongOrNull()?.let(added::add)
    }

    /** [added] gets their addresses. [check] throws when the row is another message now. */
    private fun addParts(id: Long, parts: List<PduPart>, added: MutableList<Uri> = ArrayList(), check: () -> Unit = {}) = parts.forEachIndexed { i, part ->
        check()
        val mime = part.mime.lowercase()
        // Android keeps these two in the row. Anything else, also a contact card, is a file that other apps can open.
        val inline = mime == "text/plain" || mime == SMIL
        val values = ContentValues().apply {
            put(Mms.Part.MSG_ID, id)
            put(Mms.Part.CONTENT_TYPE, mime)
            put(Mms.Part.SEQ, if (mime == SMIL) -1 else i)
            part.name?.let(::safeName)?.let { put(Mms.Part.NAME, it); put(Mms.Part.FILENAME, it) }
            part.contentId?.let { put(Mms.Part.CONTENT_ID, "<$it>") }
            part.contentLocation?.let(::safeName)?.let { put(Mms.Part.CONTENT_LOCATION, it) }
            if (inline) {
                put(Mms.Part.CHARSET, Charsets.UTF8)
                put(Mms.Part.TEXT, part.text)
            }
        }
        val uri = resolver.insert(Uri.withAppendedPath(uri(id), "part"), values) ?: throw StoreException("part was refused")
        added += uri
        if (!inline) {
            val out = resolver.openOutputStream(uri) ?: throw StoreException("part cannot be written")
            out.use { it.write(part.data) }
        }
    }

    private fun find(where: String, vararg args: Any): Long? = findAll(where, *args).firstOrNull()

    private fun findAll(where: String, vararg args: Any): List<Long> = context.guarded("query") {
        val found = resolver.query(Mms.CONTENT_URI, arrayOf(Mms._ID), where, Array(args.size) { args[it].toString() }, null)
            ?: throw StoreException("no answer from the MMS store")
        found.use { buildList { while (it.moveToNext()) add(it.getLong(0)) } }
    }

    private fun insert(box: Uri, values: ContentValues): Long = context.guarded("insert") {
        val uri = resolver.insert(box, values) ?: throw StoreException("insert gave no row")
        ContentUris.parseId(uri).also { if (it <= 0) throw StoreException("insert was refused") }
    }

    private fun update(id: Long, where: String? = null, arg: String? = null, values: ContentValues.() -> Unit): Boolean =
        context.guarded("update") { resolver.update(uri(id), ContentValues().apply(values), where, arg?.let { arrayOf(it) }) > 0 }

    private fun uri(id: Long) = ContentUris.withAppendedId(Mms.CONTENT_URI, id)

    companion object {
        private const val LONGEST_NAME = 60
        private const val WAITING = "${Mms.MESSAGE_TYPE}=${MessageType.NOTIFICATION_IND} AND ${Mms.CONTENT_LOCATION}=?"
        private const val ON_ITS_WAY = "${Mms.MESSAGE_BOX}=${Mms.MESSAGE_BOX_OUTBOX} AND ${Mms.MESSAGE_TYPE}=${MessageType.SEND_REQ}"
        private const val AT_ONCE = 50

        /** Android makes a file name of it, so a path, a control character or a very long name from the network could stop the message. */
        private fun safeName(name: String): String? {
            val last = name.substringAfterLast('/').substringAfterLast('\\').filterNot { it.isISOControl() }.trim()
            if (last.length <= LONGEST_NAME) return last.ifEmpty { null }
            val end = last.substringAfterLast('.', "").take(8).let { if (it.isEmpty()) "" else ".$it" }
            return last.take(LONGEST_NAME - end.length) + end
        }

        /** Address types, the numbers of the MMS headers. */
        const val FROM = 137
        const val TO = 151
        const val CC = 130
        /** Android's mark for "this phone". */
        const val OWN = "insert-address-token"
        private const val YES = 128
        private const val NO = 129
        private const val NORMAL = 129
        private const val MMS_1_2 = 18
    }
}
