package com.dhananjaytech.messages.telephony

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.ParcelFileDescriptor
import org.robolectric.Robolectric
import java.io.File

/** Android's SMS and MMS store, as far as we use it, with a hook before and after every call. */
class FakeStore : ContentProvider() {
    private lateinit var db: SQLiteDatabase

    /** Runs before the change ("insert sms/inbox"). It may throw, or stop the process. */
    @Volatile var before: (String) -> Unit = {}
    /** Runs after the change, before the caller gets the answer. */
    @Volatile var after: (String) -> Unit = {}
    /** Android's silent refusal when another app has the SMS role: row 0. */
    @Volatile var refuses = false

    override fun onCreate(): Boolean {
        db = SQLiteDatabase.create(null)
        db.execSQL("CREATE TABLE sms(_id INTEGER PRIMARY KEY AUTOINCREMENT, thread_id, address, date INTEGER, date_sent INTEGER, protocol, read INTEGER, seen INTEGER, status, type INTEGER, reply_path_present, subject, body, service_center, error_code, sub_id)")
        db.execSQL("CREATE TABLE mms(_id INTEGER PRIMARY KEY AUTOINCREMENT, thread_id, date INTEGER, date_sent INTEGER, msg_box INTEGER, read INTEGER, seen INTEGER, m_id, sub, sub_cs, ct_t, ct_l, exp, m_cls, m_type INTEGER, v, m_size, pri, rr, st, resp_st, tr_id, d_rpt, sub_id)")
        db.execSQL("CREATE TABLE part(_id INTEGER PRIMARY KEY AUTOINCREMENT, mid INTEGER, seq INTEGER, ct, name, chset, fn, cid, cl, text)")
        db.execSQL("CREATE TABLE addr(_id INTEGER PRIMARY KEY AUTOINCREMENT, msg_id INTEGER, address, type INTEGER, charset)")
        db.execSQL("CREATE TABLE threads(_id INTEGER PRIMARY KEY AUTOINCREMENT, people TEXT UNIQUE)")
        return true
    }

    private fun place(uri: Uri) = (uri.authority + uri.path.orEmpty()).replace(Regex("/\\d+"), "/#")

    override fun insert(uri: Uri, values: ContentValues?): Uri {
        val place = place(uri)
        before("insert $place")
        // The hooks run without the lock: a stopped process must not hold up the store.
        return synchronized(this) { add(uri, place, values) }.also { after("insert $place") }
    }

    private fun add(uri: Uri, place: String, values: ContentValues?): Uri {
        val row = ContentValues(values)
        val id = when {
            refuses && !place.endsWith("part") && !place.endsWith("addr") -> 0
            uri.authority == "sms" -> { if (uri.lastPathSegment == "inbox") row.put("type", 1); db.insertOrThrow("sms", null, row) }
            place == "mms/inbox" -> { row.put("msg_box", 1); db.insertOrThrow("mms", null, row) }
            place == "mms/outbox" -> { row.put("msg_box", 4); db.insertOrThrow("mms", null, row) }
            place == "mms/#/part" -> { row.put("mid", uri.pathSegments[0]); db.insertOrThrow("part", null, row) }
            place == "mms/#/addr" -> { row.put("msg_id", uri.pathSegments[0]); db.insertOrThrow("addr", null, row) }
            else -> error(place)
        }
        return ContentUris.withAppendedId(if (place.endsWith("part")) Uri.parse("content://mms/part") else Uri.parse("content://${uri.authority}"), id)
    }

    override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, order: String?): Cursor {
        val place = place(uri)
        before("query $place")
        if (place == "mms-sms/threadID") return MatrixCursor(arrayOf("_id")).apply { addRow(arrayOf(thread(uri.getQueryParameters("recipient")))) }
        if (place == "mms/#/addr") return synchronized(this) { db.query("addr", columns, listOfNotNull(where, "msg_id=${uri.pathSegments[0]}").joinToString(" AND "), args, null, null, order).also { it.count } }
        if (place == "mms/#/part") return synchronized(this) { db.query("part", columns, "mid=${uri.pathSegments[0]}", null, null, null, order).also { it.count } }
        val id = uri.lastPathSegment?.toLongOrNull()
        val limits = listOfNotNull(where, id?.let { "_id=$it" }).joinToString(" AND ").ifEmpty { null }
        return synchronized(this) { db.query(uri.authority!!, columns, limits, args, null, null, order).also { it.count } }
    }

    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?): Int {
        val place = place(uri)
        before("update $place")
        if (refuses) return 0
        return synchronized(this) { db.update(uri.authority!!, values, listOfNotNull(where, "_id=${uri.lastPathSegment}").joinToString(" AND "), args) }.also { after("update $place") }
    }

    override fun delete(uri: Uri, where: String?, args: Array<String>?): Int {
        val place = place(uri)
        before("delete $place")
        return synchronized(this) { when (place) {
            "mms/#/part" -> db.delete("part", listOfNotNull(where, "mid=${uri.pathSegments[0]}").joinToString(" AND "), args)
            "mms/#/addr" -> db.delete("addr", listOfNotNull(where, "msg_id=${uri.pathSegments[0]}").joinToString(" AND "), args)
            "mms/part/#" -> db.delete("part", "_id=${uri.lastPathSegment}", null)
            // As in Android: a single SMS goes whatever the condition says.
            "sms/#" -> db.delete("sms", "_id=${uri.lastPathSegment}", null)
            "mms/#" -> db.delete("mms", listOfNotNull(where, "_id=${uri.lastPathSegment}").joinToString(" AND "), args)
            else -> 0
        } }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        before("write ${place(uri)}")
        return ParcelFileDescriptor.open(partFile(uri.lastPathSegment!!.toLong()), ParcelFileDescriptor.parseMode(mode))
    }

    fun partFile(id: Long) = File(context!!.cacheDir, "part-$id")

    @Synchronized private fun thread(people: List<String>): Long {
        val key = people.sorted().joinToString("|")
        db.execSQL("INSERT OR IGNORE INTO threads(people) VALUES(?)", arrayOf(key))
        return db.rawQuery("SELECT _id FROM threads WHERE people=?", arrayOf(key)).use { it.moveToFirst(); it.getLong(0) }
    }

    override fun getType(uri: Uri): String? = null

    /** One map for each row. */
    @Synchronized
    fun rows(table: String, where: String = "1"): List<Map<String, String?>> = db.rawQuery("SELECT * FROM $table WHERE $where ORDER BY _id", null).use { c ->
        buildList { while (c.moveToNext()) add(c.columnNames.indices.associate { c.getColumnName(it) to c.getString(it) }) }
    }

    @Synchronized fun change(sql: String) = db.execSQL(sql)

    companion object {
        fun install(): FakeStore = Robolectric.buildContentProvider(FakeStore::class.java)
            .create(ProviderInfo().apply { authority = "sms;mms;mms-sms"; grantUriPermissions = true }).get()
    }
}
