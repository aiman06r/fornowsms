package com.dhananjaytech.messages.data

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import org.robolectric.Robolectric

/**
 * Android's SMS store for tests, with the real behaviour that matters: ids without AUTOINCREMENT, so the id of a
 * deleted newest message is given to the next one.
 */
class FakeTelephony : ContentProvider() {
    lateinit var db: SQLiteDatabase
    /** The app is not allowed: like a phone that answers with nothing. */
    var answersNull = false
    /** Runs before each query of message text; tests stop the "process" here. */
    var beforeRead: ((Uri) -> Unit)? = null
    /** Runs before a change of read marks. */
    var beforeUpdate: (() -> Unit)? = null
    /** The connection breaks after this many rows: the cursor still knows its size, but gives no more. */
    var cutAfter: Int? = null
    var queries = 0
    /** How often the whole list of messages was asked for: two for one comparison, SMS and MMS. */
    var lists = 0
    /** Android 14 and later, just after a restart: the SIM list is empty, and only messages without a SIM are shown. */
    var simsUnknown = false
    /** These messages throw when their text is read. */
    val broken = HashSet<Long>()
    var mmsBroken = false
    /** Android answers "0 deleted". */
    var deletesNothing = false
    /** A column that the phone maker left out. */
    var without: String? = null
    /** Android throws at such a question: columns and condition. */
    @Volatile var refuses: ((Uri, List<String>, String) -> Boolean)? = null

    /** Only rows like this can be changed; the others are left out without an error. */
    var updatesOnly: String? = null
    /** The bytes of a file, by the id of its part. */
    val files = HashMap<Long, ByteArray>()

    override fun openFile(uri: Uri, mode: String): android.os.ParcelFileDescriptor {
        val bytes = files[uri.lastPathSegment!!.toLong()] ?: throw java.io.FileNotFoundException(uri.toString())
        val copy = java.io.File.createTempFile("part", null, context!!.cacheDir).apply { writeBytes(bytes) }
        return android.os.ParcelFileDescriptor.open(copy, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun onCreate(): Boolean {
        db = SQLiteDatabase.create(null)
        db.execSQL("CREATE TABLE sms(_id INTEGER PRIMARY KEY, thread_id INTEGER, address TEXT, body TEXT, date INTEGER, date_sent INTEGER DEFAULT 0, read INTEGER DEFAULT 0, seen INTEGER DEFAULT 0, type INTEGER, status INTEGER DEFAULT -1, sub_id INTEGER DEFAULT -1, subject TEXT)")
        db.execSQL("CREATE TABLE mms(_id INTEGER PRIMARY KEY, thread_id INTEGER, date INTEGER, date_sent INTEGER DEFAULT 0, read INTEGER DEFAULT 0, seen INTEGER DEFAULT 0, msg_box INTEGER, m_type INTEGER, sub TEXT, sub_cs INTEGER, sub_id INTEGER DEFAULT -1, tr_id TEXT, st INTEGER, m_size INTEGER, exp INTEGER)")
        db.execSQL("CREATE TABLE part(_id INTEGER PRIMARY KEY, mid INTEGER, ct TEXT, text TEXT, name TEXT, cl TEXT)")
        db.execSQL("CREATE TABLE addr(mid INTEGER, address TEXT, type INTEGER)")
        db.execSQL("CREATE TABLE threads(_id INTEGER PRIMARY KEY, recipient_ids TEXT)")
        db.execSQL("CREATE TABLE canonical(_id INTEGER PRIMARY KEY, address TEXT UNIQUE)")
        return true
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): Cursor? {
        if (answersNull) return null
        queries++
        if (projection?.contains("body") == true) beforeRead?.invoke(uri)
        val path = uri.pathSegments
        if (path.isEmpty() && projection?.contains("date") == true && selection?.contains("_id IN") != true) lists++
        require(without == null || projection?.contains(without) != true) { "Invalid column $without" }
        require(refuses?.invoke(uri, projection.orEmpty().toList(), selection.orEmpty()) != true) { "Refused" }
        check(!mmsBroken || uri.authority != "mms") { "mms" }
        return when {
            uri.authority == "sms" -> db.query("sms", projection ?: columns(), seen(selection), args, null, null, order).let { c -> cutAfter?.let { Cut(c, it) } ?: if (broken.isEmpty()) c else Broken(c) }
            uri.authority == "mms" && path.isEmpty() -> db.query("mms", projection, seen(selection), args, null, null, order)
            uri.authority == "mms" && path[0] == "part" -> db.query("part", projection, selection, args, null, null, order)
            uri.authority == "mms" && path.getOrNull(1) == "addr" -> db.query("addr", projection, "mid = ${path[0]}", null, null, null, null)
            uri.authority == "mms-sms" && path[0] == "canonical-addresses" -> db.query("canonical", projection, null, null, null, null, null)
            uri.authority == "mms-sms" -> db.query("threads", projection, null, null, null, null, null)
            else -> MatrixCursor(projection ?: emptyArray())
        }
    }

    private class Cut(c: Cursor, private val after: Int) : android.database.CursorWrapper(c) { override fun moveToNext() = position + 1 < after && super.moveToNext() }

    private inner class Broken(c: Cursor) : android.database.CursorWrapper(c) {
        override fun getString(column: Int): String? = if (getColumnName(column) == "body" && getLong(0) in broken) error("Row too big to fit into CursorWindow") else super.getString(column)
    }
    private fun seen(selection: String?) = if (simsUnknown) listOfNotNull(selection?.let { "($it)" }, "sub_id = -1").joinToString(" AND ") else selection
    private fun columns() = db.rawQuery("SELECT * FROM sms LIMIT 0", null).use { c -> c.columnNames.filter { it != without }.toTypedArray() }

    override fun insert(uri: Uri, values: ContentValues?): Uri = ContentUris.withAppendedId(uri, db.insertOrThrow(uri.authority!!, null, values)).also { context!!.contentResolver.notifyChange(it, null) }
    override fun delete(uri: Uri, selection: String?, args: Array<String>?): Int = if (deletesNothing) 0 else db.delete(uri.authority!!, seen(selection), args)
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?): Int { beforeUpdate?.invoke(); return db.update(uri.authority!!, values, listOfNotNull(selection?.let { "($it)" }, updatesOnly).joinToString(" AND "), args) }
    override fun getType(uri: Uri): String? = null

    // ---- What another app or the network does

    fun thread(vararg people: String): Long {
        val ids = people.map { p ->
            db.execSQL("INSERT OR IGNORE INTO canonical(address) VALUES(?)", arrayOf(p))
            db.rawQuery("SELECT _id FROM canonical WHERE address = ?", arrayOf(p)).use { it.moveToFirst(); it.getLong(0) }
        }.sorted().joinToString(" ")
        db.rawQuery("SELECT _id FROM threads WHERE recipient_ids = ?", arrayOf(ids)).use { if (it.moveToFirst()) return it.getLong(0) }
        return db.insertOrThrow("threads", null, ContentValues().apply { put("recipient_ids", ids) })
    }

    fun sms(address: String, body: String, at: Long, incoming: Boolean = true, read: Boolean = false, sim: Int = 1, thread: Long = thread(address), type: Int = if (incoming) 1 else 2): Long =
        db.insertOrThrow("sms", null, ContentValues().apply {
            put("thread_id", thread); put("address", address); put("body", body); put("date", at); put("date_sent", at - 500)
            put("read", if (read || !incoming) 1 else 0); put("type", type); put("sub_id", sim)
        })

    fun mms(from: String, text: String, atSeconds: Long, thread: Long, picture: Boolean = true, bytes: String = "a photo"): Long {
        val id = db.insertOrThrow("mms", null, ContentValues().apply { put("thread_id", thread); put("date", atSeconds); put("msg_box", 1); put("m_type", 132); put("sub_id", 1) })
        db.execSQL("INSERT INTO addr VALUES(?, ?, 137)", arrayOf<Any>(id, from))
        db.execSQL("INSERT INTO part(mid, ct, text) VALUES(?, 'text/plain', ?)", arrayOf<Any>(id, text))
        if (picture) files[db.insertOrThrow("part", null, ContentValues().apply { put("mid", id); put("ct", "image/jpeg"); put("name", "photo.jpg") })] = bytes.encodeToByteArray()
        return id
    }

    /** The announcement of a picture message: a row without a text and a picture. */
    fun mmsWaiting(from: String, atSeconds: Long, sizeBytes: Long = 300_000, expires: Long = atSeconds + 86_400): Long {
        val id = db.insertOrThrow("mms", null, ContentValues().apply { put("thread_id", thread(from)); put("date", atSeconds); put("msg_box", 1); put("m_type", 130); put("sub_id", 1); put("m_size", sizeBytes); put("exp", expires) })
        db.execSQL("INSERT INTO addr VALUES(?, ?, 137)", arrayOf<Any>(id, from))
        return id
    }

    /** Telephony turns the waiting row into the full message: same id, same time. */
    fun mmsArrived(id: Long, text: String, thread: Long? = null) {
        db.execSQL("INSERT INTO part(mid, ct, text) VALUES(?, 'text/plain', ?)", arrayOf<Any>(id, text))
        db.execSQL("INSERT INTO part(mid, ct, name) VALUES(?, 'image/jpeg', 'photo.jpg')", arrayOf<Any>(id))
        db.execSQL("UPDATE mms SET m_type = 132, st = NULL, thread_id = COALESCE(?, thread_id) WHERE _id = ?", arrayOf<Any?>(thread, id))
    }

    fun remove(id: Long) = db.delete("sms", "_id = $id", null)
    fun count(where: String = "1"): Int = db.rawQuery("SELECT COUNT(*) FROM sms WHERE $where", null).use { it.moveToFirst(); it.getInt(0) }

    companion object {
        fun install(): FakeTelephony = Robolectric.buildContentProvider(FakeTelephony::class.java).create(ProviderInfo().apply { authority = "sms;mms;mms-sms"; grantUriPermissions = true }).get()
    }
}
