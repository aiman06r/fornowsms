package com.dhananjaytech.messages.telephony.db

import android.content.Context
import android.database.Cursor
import android.database.DefaultDatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.dhananjaytech.messages.telephony.notify.Notifier
import java.util.concurrent.ConcurrentHashMap

/**
 * Small journal of messages on their way in or out. It holds only what is needed to finish the work after a
 * crash; the messages themselves live in Android's store. With a device-protected context it also opens before
 * the first unlock.
 */
class TelephonyDb(context: Context) : SQLiteOpenHelper(context, FILE, null, VERSION, { damaged ->
    // Android starts an empty file. What was received is in its store; what waited to be sent is not.
    DefaultDatabaseErrorHandler().onCorruption(damaged)
    Notifier.lostScheduled(context)
}) {

    init { setWriteAheadLoggingEnabled(true) }

    /** Received by this process, and nobody has worked on them yet: Android's store cannot have them. */
    val untouched: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
        // A row must be on the disk before we tell Android that we have the message.
        db.rawQuery("PRAGMA synchronous=FULL", null).use { it.moveToFirst() }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE incoming(
            id INTEGER PRIMARY KEY AUTOINCREMENT, identity TEXT NOT NULL, kind TEXT NOT NULL, step TEXT NOT NULL,
            address TEXT NOT NULL, body TEXT, subject TEXT, sent_at INTEGER NOT NULL, received_at INTEGER NOT NULL,
            sub INTEGER NOT NULL, flash INTEGER NOT NULL DEFAULT 0, service_center TEXT, protocol INTEGER NOT NULL DEFAULT 0,
            reply_path INTEGER NOT NULL DEFAULT 0, push BLOB, store_id INTEGER, shown INTEGER NOT NULL DEFAULT 0,
            attempts INTEGER NOT NULL DEFAULT 0, boot INTEGER NOT NULL DEFAULT 0, touched_at INTEGER NOT NULL DEFAULT 0)""",
        )
        db.execSQL("CREATE INDEX incoming_identity ON incoming(identity)")
        db.execSQL("CREATE INDEX incoming_step ON incoming(step)")
        db.execSQL("CREATE INDEX incoming_received ON incoming(received_at)")
        db.execSQL(
            """CREATE TABLE outbox(
            id INTEGER PRIMARY KEY AUTOINCREMENT, operation TEXT UNIQUE, conversation TEXT, phase TEXT NOT NULL,
            kind TEXT NOT NULL, recipients TEXT NOT NULL, body TEXT NOT NULL, subject TEXT, sub INTEGER NOT NULL,
            scheduled INTEGER NOT NULL, send_at INTEGER, created_at INTEGER NOT NULL, report INTEGER NOT NULL, store_id INTEGER,
            thread INTEGER, file TEXT)""",
        )
        db.execSQL("CREATE INDEX outbox_phase ON outbox(phase)")
        db.execSQL("CREATE INDEX outbox_store ON outbox(kind, store_id)")
        db.execSQL(
            """CREATE TABLE target(
            outbox INTEGER NOT NULL REFERENCES outbox(id) ON DELETE CASCADE, position INTEGER NOT NULL, address TEXT NOT NULL,
            state TEXT NOT NULL, due_at INTEGER NOT NULL, attempt INTEGER NOT NULL DEFAULT 0, retries INTEGER NOT NULL DEFAULT 0,
            claimed_at INTEGER NOT NULL DEFAULT 0, boot INTEGER NOT NULL DEFAULT 0, handed INTEGER NOT NULL DEFAULT 0,
            sent TEXT NOT NULL DEFAULT '', delivered TEXT NOT NULL DEFAULT '', error TEXT,
            PRIMARY KEY(outbox, position))""",
        )
        db.execSQL("CREATE INDEX target_state ON target(state, due_at)")
        db.execSQL("CREATE TABLE note(name TEXT PRIMARY KEY, value TEXT NOT NULL)")
        addReports(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion >= 2) return
        addReports(db)
        // Version 1 kept one mark for a whole group, and nobody knows whose it was.
        db.execSQL("UPDATE target SET delivered='.' WHERE delivered<>'' AND outbox IN (SELECT id FROM outbox WHERE kind='MMS' AND instr(recipients, char(10))>0)")
    }

    /** Since version 2: what the message centre answered to a picture message, and its delivery reports that have no message yet. */
    private fun addReports(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE outbox ADD COLUMN message_id TEXT")
        db.execSQL("ALTER TABLE outbox ADD COLUMN response INTEGER")
        db.execSQL(
            """CREATE TABLE report(
            message_id TEXT NOT NULL, recipient TEXT NOT NULL, sub INTEGER NOT NULL, delivered INTEGER NOT NULL, at INTEGER NOT NULL,
            PRIMARY KEY(message_id, recipient, sub))""",
        )
    }

    fun note(name: String): String? = readableDatabase.rows("SELECT value FROM note WHERE name=?", name) { it.getString(0) }.firstOrNull()

    fun setNote(name: String, value: String) =
        writableDatabase.execSQL("INSERT OR REPLACE INTO note(name, value) VALUES(?, ?)", arrayOf<Any?>(name, value))

    fun dropNote(name: String) = writableDatabase.execSQL("DELETE FROM note WHERE name=?", arrayOf<Any?>(name))

    companion object {
        const val FILE = "telephony.db"
        const val VERSION = 2
        private var shared: Pair<Context, TelephonyDb>? = null

        /** The one database of this process. The receiver uses it before the rest of the app exists. */
        @Synchronized
        fun of(context: Context): TelephonyDb {
            val app = context.applicationContext
            shared?.let { (owner, db) -> if (owner === app) return db }
            return TelephonyDb(app).also { shared = app to it }
        }
    }
}

internal inline fun <T> SQLiteDatabase.rows(sql: String, vararg args: Any?, read: (Cursor) -> T): List<T> =
    rawQuery(sql, Array(args.size) { args[it].toString() }).use { c -> buildList { while (c.moveToNext()) add(read(c)) } }

internal inline fun <T> SQLiteDatabase.atomic(block: SQLiteDatabase.() -> T): T {
    beginTransaction()
    try {
        val result = block()
        setTransactionSuccessful()
        return result
    } finally {
        endTransaction()
    }
}

/** Runs one UPDATE or DELETE and returns how many rows it changed. */
internal fun SQLiteDatabase.change(sql: String, vararg args: Any?): Int =
    compileStatement(sql).use { statement ->
        args.forEachIndexed { i, value ->
            when (value) {
                null -> statement.bindNull(i + 1)
                is ByteArray -> statement.bindBlob(i + 1, value)
                is Boolean -> statement.bindLong(i + 1, if (value) 1 else 0)
                is Number -> statement.bindLong(i + 1, value.toLong())
                else -> statement.bindString(i + 1, value.toString())
            }
        }
        statement.executeUpdateDelete()
    }

internal fun Cursor.longOrNull(name: String): Long? = getColumnIndexOrThrow(name).let { if (isNull(it)) null else getLong(it) }
internal fun Cursor.long(name: String): Long = getLong(getColumnIndexOrThrow(name))
internal fun Cursor.int(name: String): Int = getInt(getColumnIndexOrThrow(name))
internal fun Cursor.text(name: String): String? = getString(getColumnIndexOrThrow(name))
internal fun Cursor.flag(name: String): Boolean = int(name) != 0
