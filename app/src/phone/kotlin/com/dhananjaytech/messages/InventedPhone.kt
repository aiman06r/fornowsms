package com.dhananjaytech.messages

import android.app.Application
import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.database.Cursor
import android.database.MatrixCursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.work.Configuration
import com.dhananjaytech.messages.data.provider.SmsAccess
import com.dhananjaytech.messages.data.work.DataOwner
import com.dhananjaytech.messages.model.AppPermission
import com.dhananjaytech.messages.model.SettingsRepository
import com.dhananjaytech.messages.model.SystemRepository
import com.dhananjaytech.messages.model.SystemState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/*
 * The build type "phone": the app with the application id com.dhananjaytech.messages.speed, to measure speed on a real
 * phone. It never reads the messages or the contacts of the phone: its manifest has no
 * permission for them, and `:core:data` gets this store in place of Android's. The store is a database in the app's own
 * files, filled once from assets/seed.tsv (invented messages), so every later start finds
 * it as a phone finds Android's store. Receiving and sending do nothing here.
 */
internal fun standIn(app: Application): StandIn? = InventedPhone(app as HostApplication)

private class InventedPhone(app: HostApplication) : StandIn {
    init { check(Build.VERSION.SDK_INT >= 29) { "The phone build needs Android 10" } }
    override val context: Context = Phone(app, ContentResolver.wrap(InventedStore(app)))
    override val access = object : SmsAccess {
        override fun isDefaultApp() = true
        override fun canRead() = true
    }

    override fun system(real: SystemRepository): SystemRepository = object : SystemRepository by real {
        override val state: StateFlow<SystemState> = MutableStateFlow(SystemState(isDefaultSmsApp = true, granted = AppPermission.entries.toSet(), batteryUnrestricted = true))
        override suspend fun refresh() {}
    }

    // No first-start pages: they ask for the SMS role.
    override suspend fun settled(settings: SettingsRepository) {
        if (!settings.settings.value.startDone) settings.update { it.copy(startDone = true) }
    }
}

/** What `:core:data` takes for the application: the workers still find the data, WorkManager its configuration. */
private class Phone(app: HostApplication, private val resolver: ContentResolver) : ContextWrapper(app), DataOwner by app, Configuration.Provider by app {
    override fun getApplicationContext(): Context = this
    override fun getContentResolver(): ContentResolver = resolver
}

/** Answers as Android's SMS and MMS store does, with the columns that `TelephonyStore` of `:core:data` asks for. No MMS, no contacts. */
private class InventedStore(private val app: Context) : ContentProvider() {
    private val db: SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(app.getDatabasePath("invented-store.db").also { it.parentFile?.mkdirs() }, null)

    // Filled at the first start of all, before anybody asks: the first read is measured without it.
    init { if (db.version == 0) fill() }

    private fun fill() {
        val from = System.nanoTime()
        var stored = 0
        db.beginTransaction()
        try {
            for (table in listOf("sms", "mms", "part", "addr", "threads", "canonical")) db.execSQL("DROP TABLE IF EXISTS $table")
            db.execSQL("CREATE TABLE sms(_id INTEGER PRIMARY KEY, thread_id INTEGER, address TEXT, body TEXT, date INTEGER, date_sent INTEGER DEFAULT 0, read INTEGER DEFAULT 0, seen INTEGER DEFAULT 0, type INTEGER, status INTEGER DEFAULT -1, subject TEXT, sub_id INTEGER DEFAULT -1)")
            db.execSQL("CREATE TABLE mms(_id INTEGER PRIMARY KEY, thread_id INTEGER, date INTEGER, date_sent INTEGER DEFAULT 0, read INTEGER DEFAULT 0, seen INTEGER DEFAULT 0, msg_box INTEGER, m_type INTEGER, m_size INTEGER, exp INTEGER, sub TEXT, sub_cs INTEGER, sub_id INTEGER DEFAULT -1, tr_id TEXT)")
            db.execSQL("CREATE TABLE part(_id INTEGER PRIMARY KEY, mid INTEGER, ct TEXT, text TEXT, name TEXT, cl TEXT)")
            db.execSQL("CREATE TABLE addr(mid INTEGER, address TEXT, type INTEGER)")
            db.execSQL("CREATE TABLE threads(_id INTEGER PRIMARY KEY, recipient_ids TEXT)")
            db.execSQL("CREATE TABLE canonical(_id INTEGER PRIMARY KEY, address TEXT UNIQUE)")
            val threads = HashMap<String, Long>()
            val insert = db.compileStatement("INSERT INTO sms(thread_id, address, body, date, date_sent, read, seen, type, sub_id) VALUES(?, ?, ?, ?, ?, ?, 1, 1, ?)")
            // One line: address, time in ms, read 0 or 1, SIM id, body ("\n" for a new line), separated by tabs.
            app.assets.open("seed.tsv").bufferedReader().useLines { lines ->
                for (line in lines) {
                    val part = line.split('\t', limit = 5).takeIf { it.size == 5 } ?: continue
                    val thread = threads.getOrPut(part[0]) {
                        val id = threads.size + 1L
                        db.execSQL("INSERT INTO canonical(_id, address) VALUES(?, ?)", arrayOf<Any>(id, part[0]))
                        db.execSQL("INSERT INTO threads(_id, recipient_ids) VALUES(?, ?)", arrayOf<Any>(id, id.toString()))
                        id
                    }
                    insert.bindLong(1, thread); insert.bindString(2, part[0]); insert.bindString(3, part[4].replace("\\n", "\n").replace("\\\\", "\\"))
                    insert.bindLong(4, part[1].toLong()); insert.bindLong(5, part[1].toLong()); insert.bindLong(6, part[2].toLong()); insert.bindLong(7, part[3].toLong())
                    insert.executeInsert()
                    stored++
                }
            }
            db.version = 1
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        Log.i("MessagesSeed", "stored $stored in ${(System.nanoTime() - from) / 1_000_000} ms")
    }

    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): Cursor {
        val path = uri.pathSegments
        return when {
            uri.authority == "sms" -> db.query("sms", projection, selection, args, null, null, order)
            uri.authority == "mms" && path.isEmpty() -> db.query("mms", projection, selection, args, null, null, order)
            uri.authority == "mms" && path[0] == "part" -> db.query("part", projection, selection, args, null, null, order)
            uri.authority == "mms" && path.getOrNull(1) == "addr" -> db.query("addr", projection, "mid = ?", arrayOf(path[0]), null, null, null)
            uri.authority == "mms-sms" && path.getOrNull(0) == "canonical-addresses" -> db.query("canonical", projection, null, null, null, null, null)
            uri.authority == "mms-sms" -> db.query("threads", projection, null, null, null, null, null)
            else -> MatrixCursor(projection ?: emptyArray()) // the contacts and everything else: nothing
        }
    }

    private fun table(uri: Uri) = uri.authority.takeIf { it == "sms" || it == "mms" }
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?): Int = table(uri)?.let { db.update(it, values, selection, args) } ?: 0
    override fun delete(uri: Uri, selection: String?, args: Array<String>?): Int = table(uri)?.let { db.delete(it, selection, args) } ?: 0
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun getType(uri: Uri): String? = null
}
