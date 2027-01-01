package com.dhananjaytech.messages.data.provider

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.Telephony
import com.dhananjaytech.messages.data.db.SimKey
import com.dhananjaytech.messages.data.WaitingJson
import com.dhananjaytech.messages.data.db.Numbers
import com.dhananjaytech.messages.data.db.Source
import com.dhananjaytech.messages.data.waitingText
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.MessagePart
import java.nio.charset.Charset
import java.security.MessageDigest

/** The facts that show whether our copy of a message is still right. */
class Head(val id: Long, val at: Long, val sentAt: Long, val threadId: Long, val read: Boolean, val outgoing: Boolean, val state: DeliveryState, val waiting: String? = null, val sim: Int = SimKey.UNKNOWN)

/** One message as Android stores it. */
class RawMessage(
    val source: Int, val id: Long, val threadId: Long, val address: String, val body: String, val subject: String?,
    val at: Long, val sentAt: Long, val outgoing: Boolean, val state: DeliveryState, val sim: Int, val read: Boolean,
    val parts: List<MessagePart>,
    /** Not null = only the announcement of a picture message is here. */
    val waiting: String? = null,
    /** To and Cc can include the phone itself. */
    val recipients: List<String> = emptyList(),
)

/** Names one stored message. The time is part of it: Android gives the id of a deleted message to a new one. */
class StoreRef(val source: Int, val id: Long, val at: Long)

/** Android could not be asked. Never treat this as "there are no messages". */
class StoreUnavailable(cause: Throwable? = null) : Exception("Android's SMS store cannot be read", cause)

/** Reads and writes Android's SMS and MMS store. Every function blocks: call it on a background thread. */
class TelephonyStore(context: Context, val access: SmsAccess) {
    private val resolver = context.contentResolver

    /** All messages without their text, or the ones with these [ids], or of these [threads]. Drafts are left out. */
    fun heads(source: Int, ids: List<Long>? = null, threads: List<Long>? = null): List<Head> {
        val out = ArrayList<Head>()
        val groups = (ids ?: threads)?.chunked(CHUNK)?.map { "${if (ids != null) "_id" else "thread_id"} IN (${it.joinToString(",")})" } ?: listOf(null)
        for (group in groups) {
            out += if (source == Source.SMS) query(SMS, SMS_HEAD + "sub_id", and("type != 3", group)).all { c ->
                val type = c.getInt(5)
                Head(c.getLong(0), c.getLong(1), c.getLong(2), c.getLong(3), c.getInt(4) != 0, type != 1, smsState(type, c.getIntOr(6, -1)), sim = sim(c, 7))
            } else query(MMS, MMS_HEAD + "sub_id", and(MMS_SHOWN, group)).all { c ->
                val box = c.getInt(5)
                Head(c.getLong(0), c.getLong(1) * 1000, c.getLong(2) * 1000, c.getLong(3), c.getInt(4) != 0, box != 1, mmsState(box, c.getInt(9)), waiting(c), sim(c, 10))
            }
        }
        return out
    }

    /** The same numbers as `MessageDao.numbers`, without reading a list. A phone that cannot count must not look like one with other numbers. */
    fun numbers(source: Int): Numbers {
        val sms = source == Source.SMS
        val unread = if (sms) "read = 0 AND type = 1" else "read = 0 AND msg_box = 1"
        val columns = arrayOf("COUNT(*)", "MAX(_id)", "GROUP_CONCAT(CASE WHEN $unread THEN _id END)")
        return query(if (sms) SMS else MMS, columns, if (sms) "type != 3" else MMS_SHOWN, counts = true)
            .all { if (it.cursor.columnCount == columns.size) Numbers(it.getInt(0), it.getLong(1), it.getString(2).orEmpty()) else throw StoreUnavailable() }
            .singleOrNull() ?: throw StoreUnavailable()
    }

    /** One message that cannot be read must not hide the others: its id goes to [unreadable] and the rest is read. */
    fun read(source: Int, ids: List<Long>, unreadable: (Long) -> Unit = {}): List<RawMessage> = ids.chunked(CHUNK).flatMap { group(source, it, unreadable) }

    private fun group(source: Int, ids: List<Long>, unreadable: (Long) -> Unit): List<RawMessage> = try {
        if (source == Source.SMS) readSms(ids) else readMms(ids)
    } catch (_: StoreUnavailable) {
        // Throws when it is the whole store that does not answer, and not one of these messages.
        heads(source, ids.take(1))
        if (ids.size == 1) { unreadable(ids.single()); emptyList() } else ids.chunked((ids.size + 1) / 2).flatMap { group(source, it, unreadable) }
    }

    /** The other side of a message that cannot be read, where Android still tells it. */
    fun senderOf(source: Int, id: Long): String? = try {
        (if (source == Source.SMS) query(SMS, arrayOf("address"), "_id = $id").all { it.getString(0) }.firstOrNull() else addresses(id)[ADDR_FROM]?.firstOrNull())?.takeIf { it.isNotBlank() }
    } catch (_: StoreUnavailable) { null }

    private fun readSms(ids: List<Long>): List<RawMessage> = query(SMS, SMS_ALL, "type != 3 AND _id IN (${ids.joinToString(",")})").all { c ->
        val type = c.getInt(5)
        RawMessage(
            Source.SMS, c.getLong(0), c.getLong(3), c.getString(7).orEmpty(), c.getString(8).orEmpty(), c.getString(9)?.takeIf { it.isNotBlank() },
            c.getLong(1), c.getLong(2), type != 1, smsState(type, c.getIntOr(6, -1)), sim(c, 10), c.getInt(4) != 0 || type != 1, emptyList(),
        )
    }

    private fun readMms(ids: List<Long>, retry: Boolean = true): List<RawMessage> {
        val list = ids.joinToString(",")
        // Completion publishes the new envelope last. Never pair it with parts read before that change.
        val before = heads(Source.MMS, ids).associateBy { it.id }
        val parts = query(MMS_PART, PART, "mid IN ($list)").all { c -> c.getLong(1) to part(c) }.groupBy({ it.first }, { it.second })
        val changed = ArrayList<Long>()
        val rows = query(MMS, MMS_ALL, "$MMS_SHOWN AND _id IN ($list)").all { c ->
            val id = c.getLong(0)
            val box = c.getInt(5)
            val earlier = before[id]
            val waiting = waiting(c)
            if (earlier == null || earlier.at != c.getLong(1) * 1000 || earlier.threadId != c.getLong(3) || earlier.waiting != waiting) {
                changed += id
                return@all null
            }
            val addresses = addresses(id)
            val own = if (waiting == null || c.getInt(9) == DEFERRED) parts[id].orEmpty() else emptyList()
            RawMessage(
                Source.MMS, id, c.getLong(3), addresses[if (box == 1) ADDR_FROM else ADDR_TO]?.firstOrNull().orEmpty(),
                own.mapNotNull { it.text }.joinToString("\n"), if (waiting == null) subject(c.getString(10), c.getIntOr(11, 0)) else null,
                c.getLong(1) * 1000, c.getLong(2) * 1000, box != 1, mmsState(box, c.getInt(9)), sim(c, 12), c.getInt(4) != 0 || box != 1, own.mapNotNull { it.file }, waiting,
                addresses[ADDR_TO].orEmpty() + addresses[ADDR_CC].orEmpty(),
            )
        }.filterNotNull()
        return if (retry && changed.isNotEmpty()) rows + readMms(changed, retry = false) else rows
    }

    private fun waiting(c: Rows): String? {
        if (c.getIntOr(6, 0) != ANNOUNCED) return null
        return waitingText(WaitingJson(c.getLong(7).takeIf { it > 0 }, c.getLong(8).takeIf { it > 0 }?.let { it * 1000 }))
    }

    private class Part(val text: String?, val file: MessagePart?)

    private fun part(c: Rows): Part {
        val id = c.getLong(0)
        val mime = c.getString(2).orEmpty()
        val uri = Uri.withAppendedPath(MMS_PART, id.toString())
        return when {
            mime == "application/smil" -> Part(null, null)
            mime == "text/plain" -> Part(c.getString(3) ?: textFile(uri), null)
            else -> Part(null, MessagePart(id.toString(), mime, uri.toString(), c.getString(4) ?: c.getString(5)))
        }
    }

    private fun textFile(uri: Uri): String? {
        if (!access.canRead()) throw StoreUnavailable()
        return runCatching { resolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } }.getOrNull()
    }

    private fun addresses(id: Long) = query(Uri.parse("content://mms/$id/addr"), arrayOf("address", "type"), null)
        .all { c -> c.getInt(1) to c.getString(0).orEmpty() }.filter { it.second.isNotBlank() && it.second != OWN_NUMBER }
        .groupBy({ it.first }, { it.second })

    /** Recipients of every thread, by thread id. */
    fun threads(): Map<Long, List<String>> {
        val addresses = query(Uri.parse("content://mms-sms/canonical-addresses"), arrayOf("_id", "address"), null).all { c -> c.getString(0) to c.getString(1).orEmpty() }.toMap()
        return query(Uri.parse("content://mms-sms/conversations?simple=true"), arrayOf("_id", "recipient_ids"), null)
            .all { c ->
                val people = c.getString(1).orEmpty().split(' ').filter { it.isNotBlank() }.map { addresses[it].orEmpty() }
                c.getLong(0) to people.takeIf { it.none(String::isBlank) }.orEmpty()
            }.toMap()
    }

    /**
     * What these files are, byte for byte: type, size and hash of each. [UNREAD] and its id stand for one that cannot be
     * read; such a file can be compared with itself only.
     */
    fun seal(files: List<MessagePart>): String = files.map { file ->
        val bytes = runCatching {
            check(access.canRead())
            resolver.openInputStream(Uri.parse(file.uri))!!.use { input ->
                val hash = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(64 * 1024)
                var size = 0L
                while (true) { val n = input.read(buffer); if (n < 0) break; hash.update(buffer, 0, n); size += n }
                "$size " + hash.digest().joinToString("") { "%02x".format(it) }
            }
        }
        "${file.mime} " + bytes.getOrElse { UNREAD + file.id }
    }.sorted().joinToString("\n")

    /** Gives the ones that Android took, or has like this already. Of the others our index must stay as it is. */
    fun setRead(refs: List<StoreRef>, read: Boolean): List<StoreRef> {
        if (!access.isDefaultApp()) return emptyList()
        val values = ContentValues().apply { put("read", if (read) 1 else 0); if (read) put("seen", 1) }
        val done = refs.filterTo(ArrayList()) { !isStored(it) }
        each(refs) { uri, where, group ->
            if (!access.isDefaultApp()) return done
            if (runCatching { resolver.update(uri, values, where, null) }.getOrNull() == group.size) { done += group; return@each }
            // Not all of them, or no answer: only what is there now counts.
            val now = try { heads(group.first().source, group.map { it.id }) } catch (_: StoreUnavailable) { emptyList() }.associateBy { it.id }
            done += group.filter { ref -> now[ref.id].let { it != null && it.at == ref.at && it.read == read } }
        }
        return done
    }

    /** Deletes for good, and only when id and time both fit. Returns how many Android deleted; null = it is not allowed. */
    fun delete(refs: List<StoreRef>): Int? {
        if (refs.isEmpty()) return 0
        if (!access.isDefaultApp()) return null
        var deleted = 0
        return runCatching {
            each(refs) { uri, where, _ ->
                if (!access.isDefaultApp()) return null
                deleted += resolver.delete(uri, where, null)
            }
        }.fold({ deleted }, { null })
    }

    private fun isStored(ref: StoreRef) = ref.source != Source.OUTBOX && ref.id > 0

    private inline fun each(refs: List<StoreRef>, change: (Uri, String, List<StoreRef>) -> Unit) {
        for ((source, own) in refs.filter(::isStored).groupBy { it.source }) {
            for (group in own.chunked(WRITE_CHUNK)) {
                change(if (source == Source.SMS) SMS else MMS, group.joinToString(" OR ") { "(_id = ${it.id} AND date = ${if (source == Source.SMS) it.at else it.at / 1000})" }, group)
            }
        }
    }

    /** A row by the places in the list of columns we asked for. A column that this phone does not have is empty. */
    private class Rows(val cursor: Cursor, private val places: IntArray?) {
        private fun place(i: Int) = if (places == null) i else places[i]
        fun isNull(i: Int) = place(i).let { it < 0 || cursor.isNull(it) }
        fun getLong(i: Int) = place(i).let { if (it < 0) 0 else cursor.getLong(it) }
        fun getInt(i: Int) = place(i).let { if (it < 0) 0 else cursor.getInt(it) }
        fun getString(i: Int): String? = place(i).let { if (it < 0) null else cursor.getString(it) }
        fun getIntOr(i: Int, other: Int) = if (isNull(i)) other else getInt(i)
    }

    /** [counts] = the columns are sums, and no phone has them under a name. */
    private fun query(uri: Uri, columns: Array<String>, where: String?, counts: Boolean = false): Rows {
        if (!access.canRead()) throw StoreUnavailable()
        return try {
            Rows(resolver.query(uri, columns, where, null, null) ?: throw StoreUnavailable(), null)
        } catch (e: RuntimeException) {
            (if (counts) null else fewer(uri, columns, where, e.message?.contains("sub_id") == true)) ?: throw StoreUnavailable(e)
        }
    }

    /** Some phone makers leave columns out. Null when that was not the reason. */
    private fun fewer(uri: Uri, columns: Array<String>, where: String?, rejectedSim: Boolean): Rows? {
        if (uri != SMS && uri != MMS || !access.canRead()) return null
        return try {
            val there = resolver.query(uri, null, "_id = -1", null, null)?.use { it.columnNames.toSet() } ?: return null
            // A provider may list sub_id in SELECT * but reject it in an explicit projection.
            val asked = columns.filter { it in there && !(it == "sub_id" && rejectedSim) }
            if (asked.size == columns.size || NEEDED.any { it in columns && it !in there }) return null
            if (!access.canRead()) return null
            val cursor = resolver.query(uri, asked.toTypedArray(), where, null, null) ?: return null
            Rows(cursor, IntArray(columns.size) { asked.indexOf(columns[it]) })
        } catch (_: RuntimeException) { null }
    }

    /** Reads every row. A list that ends before its own count was cut off: it must never look like deleted messages. */
    private inline fun <T> Rows.all(row: (Rows) -> T): List<T> = cursor.use { c ->
        try {
            val out = ArrayList<T>(c.count)
            while (c.moveToNext()) out += row(this)
            if (out.size < c.count) throw StoreUnavailable()
            out
        } catch (e: RuntimeException) {
            throw StoreUnavailable(e)
        }
    }

    private fun and(a: String, b: String?) = if (b == null) a else "$a AND $b"
    private fun sim(c: Rows, column: Int) = c.getIntOr(column, SimKey.UNKNOWN).takeIf { it >= 0 } ?: SimKey.UNKNOWN

    private fun smsState(type: Int, status: Int) = when (type) {
        1 -> DeliveryState.NONE
        2 -> if (status == Telephony.Sms.STATUS_COMPLETE) DeliveryState.DELIVERED else DeliveryState.SENT
        5 -> DeliveryState.FAILED
        else -> DeliveryState.SENDING
    }

    private fun mmsState(box: Int, status: Int) = when (box) {
        1 -> DeliveryState.NONE
        2 -> if (status == RETRIEVED) DeliveryState.DELIVERED else DeliveryState.SENT
        5 -> DeliveryState.FAILED
        else -> DeliveryState.SENDING
    }

    /** Android keeps the bytes of a subject as Latin-1 text; 106 is UTF-8. */
    private fun subject(raw: String?, charset: Int): String? {
        if (raw.isNullOrBlank()) return null
        val name = if (charset == 106 || charset == 0) Charsets.UTF_8 else CHARSETS[charset]?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: return raw
        val decoded = String(raw.toByteArray(Charsets.ISO_8859_1), name)
        return if ('\uFFFD' in decoded) raw else decoded
    }

    companion object {
        val SMS: Uri = Uri.parse("content://sms")
        val MMS: Uri = Uri.parse("content://mms")
        val MMS_SMS: Uri = Uri.parse("content://mms-sms")
        val MMS_PART: Uri = Uri.parse("content://mms/part")
        private val SMS_HEAD = arrayOf("_id", "date", "date_sent", "thread_id", "read", "type", "status")
        private val SMS_ALL = SMS_HEAD + arrayOf("address", "body", "subject", "sub_id")
        private val MMS_HEAD = arrayOf("_id", "date", "date_sent", "thread_id", "read", "msg_box", "m_type", "m_size", "exp", "st")
        private val MMS_ALL = MMS_HEAD + arrayOf("sub", "sub_cs", "sub_id")
        private val PART = arrayOf("_id", "mid", "ct", "text", "name", "cl")
        /** `:core:backup` writes this into a message until its text and pictures are stored too. */
        private const val RESTORING = "restoring-not-finished"
        /** Sent, received, and "waiting on the network": a message that is not downloaded yet must be visible too. */
        private const val MMS_SHOWN = "m_type IN (128, 130, 132) AND msg_box != 3 AND (tr_id IS NULL OR tr_id != '$RESTORING')"
        private const val ANNOUNCED = 130
        /** `:core:telephony` writes it into a sent message when its delivery report has come. */
        private const val RETRIEVED = 129
        private const val ADDR_FROM = 137
        private const val ADDR_TO = 151
        private const val ADDR_CC = 130
        private const val DEFERRED = 131
        private const val OWN_NUMBER = "insert-address-token"
        private val CHARSETS = mapOf(3 to "US-ASCII", 4 to "ISO-8859-1", 1000 to "UTF-16", 1013 to "UTF-16BE", 1014 to "UTF-16LE")
        /** In a [seal]: this file could not be read. */
        const val UNREAD = "?"
        /** Without these there is no message to show. */
        private val NEEDED = listOf("_id", "date", "address", "body", "type", "msg_box")
        private const val CHUNK = 400
        private const val WRITE_CHUNK = 100
    }
}
