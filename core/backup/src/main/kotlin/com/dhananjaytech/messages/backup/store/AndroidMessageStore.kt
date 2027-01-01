package com.dhananjaytech.messages.backup.store

import android.Manifest
import android.app.AppOpsManager
import android.app.role.RoleManager
import android.content.ContentProviderOperation
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.OperationApplicationException
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteFullException
import android.net.Uri
import android.os.Build
import android.os.Process
import android.os.RemoteException
import android.provider.Telephony.Mms
import android.provider.Telephony.Sms
import android.provider.Telephony.Threads
import com.dhananjaytech.messages.backup.BackupException
import com.dhananjaytech.messages.backup.BackupProblem
import com.dhananjaytech.messages.backup.toProblem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream

/** The real store of the phone. It reads and writes only while the app is the default SMS app, also in a planned backup. */
internal class AndroidMessageStore(private val context: Context) : MessageStore {
    /** Each single call to Android's store goes through here, see [mustHaveAccess]. */
    private val resolver: ContentResolver get() { mustHaveAccess(); return context.contentResolver }

    override fun counts() = StoreCounts(count(Sms.CONTENT_URI, SMS_FILTER), count(Mms.CONTENT_URI, MMS_FILTER))

    override suspend fun readSms(onGroup: suspend (List<StoredSms>) -> Unit) =
        inIdRanges(Sms.CONTENT_URI, 500) { range ->
            val group = query(Sms.CONTENT_URI, null, "$SMS_FILTER AND $range", "_id ASC") { StoredSms(MessageRef(MessageRef.Kind.SMS, it.long("_id")!!), it.toSms()) }
            if (group.isNotEmpty()) onGroup(group)
        }

    override suspend fun readMms(onEach: suspend (StoredMms) -> Unit) {
        val chats = ChatPeople()
        inIdRanges(Mms.CONTENT_URI, 50) { range ->
            query(Mms.CONTENT_URI, null, "$MMS_FILTER AND $range", "_id ASC") { it.toMms(chats) }.forEach { onEach(it) }
        }
    }

    override fun sms(id: Long): SmsRecord? = query(Sms.CONTENT_URI, null, "_id=$id", null) { it.toSms() }.firstOrNull()
    override fun mms(id: Long): MmsRecord? = query(Mms.CONTENT_URI, null, "_id=$id", null) { it.toMms(ChatPeople()).mms }.firstOrNull()

    override fun copyNumber(ref: MessageRef): Int {
        val isSms = ref.kind == MessageRef.Kind.SMS
        val uri = if (isSms) Sms.CONTENT_URI else Mms.CONTENT_URI
        val (thread, date) = query(uri, arrayOf("thread_id", "date"), "_id=${ref.id}", null) { it.long("thread_id") to it.long("date") }.firstOrNull() ?: return 0
        if (thread == null || date == null) return 0
        // Inside the chat, for which Android has an index.
        val before = "thread_id=$thread AND _id<${ref.id} AND " + if (isSms) "date>=${date / 1000 * 1000} AND date<${date / 1000 * 1000 + 1000} AND $SMS_FILTER" else "date=$date AND $MMS_FILTER"
        val others = query(uri, arrayOf("_id"), before, null) { it.getLong(0) }
        if (others.isEmpty()) return 0
        fun key(id: Long) = if (isSms) sms(id)?.let(MessageKey::of) else mms(id)?.let(MessageKey::of)
        val key = key(ref.id)
        return others.count { key(it) == key }
    }

    override fun openPart(partId: Long): InputStream? = try {
        if (partId == NO_PART) null else (resolver.openInputStream(ContentUris.withAppendedId(PARTS, partId)) ?: throw IOException("Android did not open the file")).notEmpty()
    } catch (e: IllegalStateException) { // some phones, when the file is gone
        throw IOException("The file cannot be opened", e)
    } catch (e: IOException) {
        if (isWithoutFile(partId)) null else throw e
    }

    /** Android keeps a text and the layout of the slides in the row itself, also when they are empty. */
    private fun isWithoutFile(partId: Long) = runCatching {
        query(ContentUris.withAppendedId(PARTS, partId), arrayOf(Mms.Part.CONTENT_TYPE, Mms.Part._DATA), null, null) {
            it.text(Mms.Part.CONTENT_TYPE) in ROW_ONLY && it.text(Mms.Part._DATA) == null
        }.singleOrNull()
    }.getOrNull() == true

    /** The same check as `DefaultApp` in :core:telephony, which this module does not see. The role first: see [holdsRole]. */
    override fun canWrite(): Boolean = holdsRole() || runCatching { Sms.getDefaultSmsPackage(context) }.getOrNull() == context.packageName

    /** Android 16 gives no default package while one app-op of the default app is not allowed, though the app holds the role and may write. */
    private fun holdsRole(): Boolean {
        if (Build.VERSION.SDK_INT < 29) return false
        val roles = context.getSystemService(RoleManager::class.java) ?: return false
        return roles.isRoleAvailable(RoleManager.ROLE_SMS) && roles.isRoleHeld(RoleManager.ROLE_SMS)
    }

    override suspend fun insertSms(messages: List<SmsRecord>): List<Long?> {
        currentCoroutineContext().ensureActive()
        val operations = messages.mapTo(ArrayList()) { ContentProviderOperation.newInsert(Sms.CONTENT_URI).withValues(it.toValues(groupOf(it))).build() }
        val before = newestSms()
        return try {
            resolver.applyBatch("sms", operations).map { it.uri?.let(::idOf) }.also { if (null in it) mustHaveAccess() }
        } catch (e: Exception) {
            if (e !is RemoteException && e !is OperationApplicationException && e !is SQLiteException && e !is IllegalArgumentException && e !is IllegalStateException) throw e
            stopWhenFull(e)
            // The batch stopped somewhere. What was written already must not be written twice.
            val written = mutableSetOf<Long>()
            messages.map { sms -> (written(sms, before, written) ?: insertOne(sms))?.also(written::add) }
        }
    }

    private var newest = 0L
    /** Reads only the rows since the last time. When those were deleted, Android may use their ids again. */
    private fun newestSms(): Long {
        fun last(filter: String?) = (resolver.query(Sms.CONTENT_URI, arrayOf("_id"), filter, null, "_id DESC") ?: throw IOException("Messages cannot be read"))
            .use { if (it.moveToFirst()) it.getLong(0) else null }
        return (last("_id>=$newest") ?: last(null) ?: 0).also { newest = it }
    }

    private fun insertOne(sms: SmsRecord): Long? = try {
        resolver.insert(Sms.CONTENT_URI, sms.toValues(groupOf(sms)))?.let(::idOf)
    } catch (e: SQLiteException) {
        stopWhenFull(e)
        null
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: IllegalStateException) {
        null
    }

    /** The chat of an SMS to several people ("a;b"). Null for one person. */
    private fun groupOf(sms: SmsRecord): Long? {
        val people = sms.address.split(MessageKey.SEVERAL).map(String::trim).filterTo(mutableSetOf(), String::isNotEmpty)
        if (people.size < 2) return null
        mustHaveAccess()
        return try {
            Threads.getOrCreateThreadId(context, people)
        } catch (e: SQLiteException) {
            stopWhenFull(e)
            null
        } catch (_: IllegalArgumentException) { // Android found no chat; the message is worth more than its place
            null
        }
    }

    /** The row of this message from the batch that began after [before]. [others] are the rows of equal messages of it. */
    private fun written(sms: SmsRecord, before: Long, others: Set<Long>): Long? {
        val key = MessageKey.of(sms)
        val country = MessageKey.country(sms.address)
        return query(Sms.CONTENT_URI, null, "date=${sms.date} AND _id>$before", "_id ASC") { it.long("_id") to it.toSms() }
            .firstOrNull { (id, row) -> id !in others && MessageKey.of(row) == key && MessageKey.mayBeOne(MessageKey.country(row.address), country) }?.first
    }

    override suspend fun insertMms(mms: MmsRecord, parts: PartSource): Long? {
        val message = try {
            resolver.insert(Mms.CONTENT_URI, mms.toValues(threadOf(mms)))
        } catch (e: SQLiteException) {
            stopWhenFull(e)
            null
        } catch (_: IllegalArgumentException) {
            null
        } ?: return null
        val id = idOf(message) ?: return null
        return try {
            writeContent(message, mms, parts)
            id
        } catch (e: Exception) {
            if (e is CancellationException || e is BackupException) throw e
            if (e.toProblem() == BackupProblem.NO_SPACE) throw BackupException(BackupProblem.NO_SPACE, cause = e)
            // One MMS that Android refuses must not stop the rest. Its half-written row is ours to remove.
            resolver.delete(message, null, null)
            null
        }
    }

    private suspend fun writeContent(message: Uri, mms: MmsRecord, parts: PartSource) {
        val partsUri = message.buildUpon().appendPath("part").build()
        while (true) {
            currentCoroutineContext().ensureActive()
            val (part, bytes) = parts.next() ?: break
            // A picture that was left out of the backup gets its row all the same: a later restore can fill it.
            // One that is only the start of a picture stays marked as half, so a good copy can still take its place.
            val half = part.cut && part.isFile
            val saved = resolver.insert(partsUri, (if (half) part.copy(disposition = HALF_WRITTEN) else part).toValues()) ?: throw IOException("A part could not be saved")
            if (bytes != null) (resolver.openOutputStream(saved) ?: throw IOException("A part could not be opened")).use { copy(bytes, it) }
        }
        val addresses = message.buildUpon().appendPath("addr").build()
        mms.addresses.forEach {
            resolver.insert(addresses, ContentValues().apply { put(Mms.Addr.ADDRESS, it.address); put(Mms.Addr.TYPE, it.type); put(Mms.Addr.CHARSET, it.charset) })
        }
        // Only now it is a finished message. Android refuses a change without an error.
        if (resolver.update(message, ContentValues().apply { put(Mms.TRANSACTION_ID, mms.transactionId) }, null, null) != 1) {
            mustHaveAccess()
            throw IOException("The message could not be finished")
        }
    }

    private suspend fun copy(from: InputStream, to: OutputStream) {
        val buffer = ByteArray(32 * 1024)
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = from.read(buffer)
            if (read < 0) return
            to.write(buffer, 0, read)
        }
    }

    override fun lacksPictures(mmsId: Long): Boolean = pictures(mmsId).let { all -> all.isEmpty() || all.any { it.empty } }

    override suspend fun addPictures(mmsId: Long, parts: PartSource): Boolean {
        val here = pictures(mmsId).toMutableList()
        // An MMS that already shows one of its pictures only gets those that have an empty row.
        val mayInsert = here.all { it.empty }
        var added = false
        try {
            while (true) {
                currentCoroutineContext().ensureActive()
                val (part, bytes) = parts.next() ?: return added
                if (!part.isFile) continue
                // Also for one that brings nothing: two pictures can have one name, and then only their order tells them apart.
                val row = here.firstOrNull { it.part.label == part.label }?.also { here -= it }
                if (bytes == null || part.cut) continue
                // Marked until all bytes are there, so that a stopped restore does not leave half a picture as a whole one.
                val picture = when {
                    row == null && mayInsert -> resolver.insert(partsOf(mmsId), part.copy(disposition = HALF_WRITTEN).toValues()) ?: throw IOException("A part could not be saved")
                    row?.empty == true -> ContentUris.withAppendedId(PARTS, row.id).also { setDisposition(it, HALF_WRITTEN) }
                    else -> continue
                }
                (resolver.openOutputStream(picture) ?: throw IOException("A part could not be opened")).use { copy(bytes, it) }
                setDisposition(picture, part.disposition)
                added = true
            }
        } catch (e: Exception) {
            if (e is CancellationException || e is BackupException) throw e
            if (e.toProblem() == BackupProblem.NO_SPACE) throw BackupException(BackupProblem.NO_SPACE, cause = e)
            return added // one picture that Android refuses must not stop the rest
        }
    }

    private fun setDisposition(part: Uri, value: String?) = resolver.update(part, ContentValues().apply { put(Mms.Part.CONTENT_DISPOSITION, value) }, null, null)

    private class Picture(val id: Long, val part: MmsPart, val empty: Boolean)

    private fun pictures(mmsId: Long): List<Picture> = parts(mmsId).filter { (_, part) -> part.isFile }.map { (id, part) ->
        Picture(id, part, part.disposition == HALF_WRITTEN || !hasBytes(id))
    }

    private fun hasBytes(partId: Long) = openPartOrNull(partId)?.close() != null

    private fun partsOf(mmsId: Long): Uri = ContentUris.withAppendedId(Mms.CONTENT_URI, mmsId).buildUpon().appendPath("part").build()

    private fun parts(mmsId: Long): List<Pair<Long, MmsPart>> = query(partsOf(mmsId), null, null, null) { it.long("_id")!! to it.toPart() }.sortedBy { it.second.seq }

    override fun removeHalfWrittenMms() {
        if (canWrite()) context.contentResolver.delete(Mms.CONTENT_URI, "${Mms.TRANSACTION_ID}=?", arrayOf(HALF_WRITTEN))
    }

    private fun threadOf(mms: MmsRecord): Long {
        val people = mms.recipients.ifEmpty {
            val from = mms.addresses.filter { it.type == MMS_FROM }
            (if (mms.box == Box.INBOX && from.isNotEmpty()) from else mms.addresses.filter { it.type != MMS_FROM }).map { it.address }
        }.filterNot { it == OWN_NUMBER || it.isBlank() }.toSet()
        mustHaveAccess()
        return Threads.getOrCreateThreadId(context, people.ifEmpty { setOf(UNKNOWN_SENDER) })
    }

    /** Reads by id range, not with one long cursor: a message deleted meanwhile must not hide another one. */
    private suspend fun inIdRanges(uri: Uri, step: Int, read: suspend (String) -> Unit) {
        val ids = query(uri, arrayOf("_id"), null, "_id ASC") { it.getLong(0) }
        var at = 0
        while (at < ids.size) {
            currentCoroutineContext().ensureActive()
            val last = minOf(at + step, ids.size) - 1
            read("_id>=${ids[at]} AND _id<=${ids[last]}")
            at = last + 1
        }
    }

    private fun count(uri: Uri, filter: String): Int =
        resolver.query(uri, arrayOf("_id"), filter, null, null)?.use { it.count } ?: throw IOException("Messages cannot be read")

    /**
     * Before each call. Google Play: an app that is no longer the default SMS app stops reading messages at once, although
     * Android may still allow it. And without the permission or its app-op Android gives an empty answer instead of an
     * error: an empty backup would then take the place of a good one.
     */
    private fun mustHaveAccess() {
        if (!canWrite()) throw BackupException(BackupProblem.NOT_DEFAULT_APP)
        if (context.checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED || !isReadingAllowed()) throw BackupException(BackupProblem.SMS_ACCESS_OFF)
    }

    private fun isReadingAllowed(): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java) ?: return true
        @Suppress("DEPRECATION")
        val mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_READ_SMS, Process.myUid(), context.packageName)
        return mode == AppOpsManager.MODE_ALLOWED || mode == AppOpsManager.MODE_DEFAULT
    }

    private fun <T> query(uri: Uri, columns: Array<String>?, filter: String?, order: String?, row: (Cursor) -> T): List<T> {
        val cursor = resolver.query(uri, columns, filter, null, order) ?: throw IOException("Messages cannot be read")
        return cursor.use { buildList(it.count) { while (it.moveToNext()) add(row(it)) } }
    }

    private fun Cursor.toMms(chats: ChatPeople): StoredMms {
        val id = long("_id")!!
        // Half a picture is no picture.
        val parts = parts(id).map { (part, content) -> if (content.disposition == HALF_WRITTEN) NO_PART to content.copy(disposition = null) else part to content }
        val addresses = optional { query(ContentUris.withAppendedId(Mms.CONTENT_URI, id).buildUpon().appendPath("addr").build(), null, null, null) { it.toAddress() }.filterNotNull() }
        return StoredMms(MessageRef(MessageRef.Kind.MMS, id), toMms(chats.of(long(Mms.THREAD_ID)), addresses, parts.map { it.second }), parts.map { it.first })
    }

    /** Thread id to phone numbers. Read once, when the first MMS needs it. */
    private inner class ChatPeople {
        private val threads: Map<Long, List<String>> by lazy {
            // Without it the addresses of each MMS are used.
            optional {
                val numbers = query(Uri.parse("content://mms-sms/canonical-addresses"), null, null, null) { it.long("_id") to it.text("address") }.toMap()
                query(Threads.CONTENT_URI.buildUpon().appendQueryParameter("simple", "true").build(), arrayOf("_id", Threads.RECIPIENT_IDS), null, null) { row ->
                    row.getLong(0) to row.getString(1).orEmpty().split(' ').mapNotNull { numbers[it.toLongOrNull()] }
                }
            }.toMap()
        }

        fun of(thread: Long?): List<String> = threads[thread].orEmpty()
    }

    /** For the tables of addresses, which some phones do not give. A backup without them is better than none. */
    private fun <T> optional(read: () -> List<T>): List<T> = try {
        read()
    } catch (e: BackupException) {
        throw e
    } catch (_: IOException) {
        emptyList()
    } catch (_: SQLiteException) {
        emptyList()
    } catch (_: IllegalArgumentException) {
        emptyList()
    } catch (_: SecurityException) {
        emptyList()
    }

    private fun InputStream.notEmpty(): InputStream? {
        val stream = PushbackInputStream(this)
        val first = stream.read()
        if (first < 0) { stream.close(); return null }
        stream.unread(first)
        return stream
    }

    private fun idOf(uri: Uri): Long? = uri.lastPathSegment?.toLongOrNull()?.takeIf { it > 0 }

    private fun stopWhenFull(error: Exception) {
        if (error is SQLiteFullException) throw BackupException(BackupProblem.NO_SPACE, cause = error)
    }

    private companion object {
        val PARTS: Uri = Uri.parse("content://mms/part")
        const val SMS_FILTER = "type<>${Box.DRAFT}"
        /** Without 130, a picture message that was never downloaded, and 134, a delivery report. */
        const val MMS_FILTER = "msg_box<>${Box.DRAFT} AND m_type IN ($MMS_SEND,$MMS_RECEIVED) AND (tr_id IS NULL OR tr_id<>'$HALF_WRITTEN')"
        const val NO_PART = -1L
    }
}
