package com.dhananjaytech.messages.data.repo

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatatypeMismatchException
import android.util.AtomicFile
import android.util.Log
import com.dhananjaytech.messages.data.dataJson
import com.dhananjaytech.messages.data.db.MetaRow
import com.dhananjaytech.messages.data.db.Source
import com.dhananjaytech.messages.data.index.Indexer
import com.dhananjaytech.messages.data.index.Syncer
import com.dhananjaytech.messages.model.AppClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/**
 * A copy of the user's own work (marks, pins, tabs, rules, blocks, reminders, corrections) in one private file, made once
 * a day. SQLite deletes a damaged database and starts an empty one: Android gives the messages back, and this file the rest.
 *
 * No room or a disk error: nothing is put back, and the next start tries again. Until then the messages are read as usual,
 * but nothing is deleted automatically and the copy is not replaced. A row that the database refuses for what it is would
 * fail for ever: it alone is left out, and the old file stays beside the new daily copies under another name.
 */
class OwnCopy(private val indexer: Indexer, private val categories: CategoryStore, private val clock: AppClock, file: File) {
    @Serializable private class Table(val columns: List<String>, val rows: List<JsonElement>)
    @Serializable private class Copy(val at: Long, val tables: Map<String, Table>)

    private val file = AtomicFile(file)
    /** The last copy that could not be put back as a whole. */
    private val old = AtomicFile(File(file.parentFile, file.nameWithoutExtension + "-old.json"))
    private val user = indexer.db.user()
    private val one = Mutex()
    /** It did not work in this process. */
    @Volatile private var failed = false

    /** The time of the copy that was put back, until the user has seen it. */
    val restoredFrom: Flow<Long?> = user.watchMeta(RESTORED).map { it?.toLongOrNull() }
    suspend fun seen() = user.removeMeta(RESTORED)

    /** False while a new database still waits for the copy. */
    suspend fun isBack(): Boolean = user.meta(OPENED) != null

    /** Before anything else reads or writes: a new database gets the copy, once. It can become new in the middle of a process. */
    suspend fun restoreIfNew() {
        if (failed || isBack()) return
        one.withLock {
            if (failed || isBack()) return
            withContext(Dispatchers.IO) {
                try {
                    val bytes = bytes()
                    indexer.change {
                        if (bytes != null) {
                            val leftOut = copyOf(bytes)?.let { put(it) }
                            if (leftOut != 0) {
                                Log.w("OwnCopy", if (leftOut == null) "the copy cannot be understood" else "rows left out: $leftOut")
                                old.save(bytes)
                            }
                        }
                        user.put(MetaRow(OPENED, "1"))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failed = true
                    Log.w("OwnCopy", "not put back: ${e.javaClass.name}")
                }
            }
        }
    }

    /** False when the phone is full, or when this database has not got the older copy yet; that one then stays. */
    suspend fun write(): Boolean {
        restoreIfNew()
        return withContext(Dispatchers.IO) {
            val tables = indexer.change { if (isBack()) TABLES.mapValues { (_, sql) -> read(sql) } else null } ?: return@withContext false
            val bytes = dataJson.encodeToString(Copy.serializer(), Copy(clock.now(), tables)).encodeToByteArray()
            one.withLock { try { file.save(bytes); true } catch (_: IOException) { false } }
        }
    }

    private fun AtomicFile.save(bytes: ByteArray) {
        val out = startWrite()
        try { out.write(bytes); finishWrite(out) } catch (e: IOException) { failWrite(out); throw e }
    }

    /** Null when there is no copy. One that is there and cannot be read throws: it may be readable later. */
    private fun bytes(): ByteArray? = try { file.readFully() } catch (e: FileNotFoundException) { if (file.baseFile.exists()) throw e else null }

    private fun copyOf(bytes: ByteArray): Copy? = try { dataJson.decodeFromString(Copy.serializer(), bytes.decodeToString()) } catch (_: IllegalArgumentException) { null }

    private fun read(sql: String): Table = indexer.db.openHelper.writableDatabase.query(sql).use { c ->
        Table(
            c.columnNames.toList(),
            buildList { while (c.moveToNext()) add(JsonArray(List(c.columnCount) { i -> when (c.getType(i)) { Cursor.FIELD_TYPE_NULL -> JsonNull; Cursor.FIELD_TYPE_INTEGER -> JsonPrimitive(c.getLong(i)); else -> JsonPrimitive(c.getString(i)) } })) },
        )
    }

    /** Gives the number of rows that were left out. */
    private suspend fun put(copy: Copy): Int {
        val messages = indexer.db.messages()
        val late = messages.total() > 0
        // An earlier start could not do it. What the user did since then is newer than the copy.
        val since = if (late) TABLES.mapValues { (name, sql) -> read(SINCE[name] ?: sql) } else emptyMap()
        val leftOut = put(copy.tables)
        put(since)
        user.put(MetaRow(RESTORED, copy.at.toString()))
        categories.forget()
        indexer.forgetRules()
        // The other chats get their rows with their messages.
        indexer.summarise(user.allDrafts().map { it.conversation })
        if (late) {
            // The next comparison reads all messages again, and each one finds its marks.
            indexer.remove(listOf(Source.SMS, Source.MMS).flatMap { source -> messages.light(source).map { it.row } })
            user.removeMeta(Syncer.IMPORTED)
        }
        return leftOut
    }

    private fun put(tables: Map<String, Table>): Int {
        val db = indexer.db.openHelper.writableDatabase
        var leftOut = 0
        for ((name, table) in tables) {
            if (name !in TABLES) { leftOut += table.rows.size; continue }
            // The copy may come from the app version before this one.
            val here = db.query("SELECT * FROM `$name` LIMIT 0").use { it.columnNames.toSet() }
            for (row in table.rows) {
                val values = valuesOf(table.columns, row, here)
                // A full disk and a disk error are other exceptions: they end the transaction.
                val ok = values != null && try {
                    db.insert(name, SQLiteDatabase.CONFLICT_REPLACE, values)
                    true
                } catch (_: SQLiteConstraintException) { false } catch (_: SQLiteDatatypeMismatchException) { false }
                if (!ok) leftOut++
            }
        }
        return leftOut
    }

    /** Null when this is no row of that table. */
    private fun valuesOf(columns: List<String>, row: JsonElement, here: Set<String>): ContentValues? {
        if (row !is JsonArray || row.size != columns.size) return null
        val values = ContentValues()
        for ((column, value) in columns.zip(row)) {
            if (value !is JsonPrimitive) return null
            if (column !in here) continue
            if (value is JsonNull) values.putNull(column) else if (value.isString) values.put(column, value.content) else values.put(column, value.longOrNull ?: return null)
        }
        return values
    }

    private companion object {
        const val OPENED = "opened"
        const val RESTORED = "restoredFrom"
        private const val MARKS = "fingerprint, source, sim, seal, starred, binned, binnedAt, purgeAt, kept, moved"
        val TABLES = mapOf(
            "mark" to "SELECT $MARKS FROM mark UNION ALL SELECT $MARKS FROM message WHERE starred OR binned OR kept OR moved IS NOT NULL",
            "account" to "SELECT * FROM account WHERE hidden = 1 OR userName IS NOT NULL OR userKind IS NOT NULL",
            "meta" to "SELECT * FROM meta WHERE `key` = '${RealCleanUp.KEEP}'",
        ) + listOf("chat_state", "draft", "category", "sort_rule", "block_rule", "correction", "saved_correction", "reminder").associateWith { "SELECT * FROM $it" }

        /** In these tables the app itself writes too. Only what the user chose counts as newer than the copy. */
        val SINCE = mapOf(
            "chat_state" to "SELECT * FROM chat_state WHERE pinned OR muted OR archivedAt IS NOT NULL OR movedTo IS NOT NULL",
            "reminder" to "SELECT * FROM reminder WHERE edited OR doneByUser OR deleted OR snoozedUntil IS NOT NULL OR id LIKE 'own:%'",
        )
    }
}
