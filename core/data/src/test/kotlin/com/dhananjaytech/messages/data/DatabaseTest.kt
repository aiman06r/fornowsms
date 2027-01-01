package com.dhananjaytech.messages.data

import android.database.sqlite.SQLiteDatabase
import com.dhananjaytech.messages.data.db.MessagesDb
import com.dhananjaytech.messages.model.MessageAction
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The database file over the versions of the app, and after damage. */
class DatabaseTest : DataTest() {
    private fun schema(version: Int) = Json.parseToJsonElement(File("schemas/com.dhananjaytech.messages.data.db.MessagesDb/$version.json").readText()).jsonObject.getValue("database").jsonObject

    /** Makes the file as version [version] of the app left it. [number] = the version that the file claims. */
    private fun fileOf(version: Int, number: Int = version, fill: (SQLiteDatabase) -> Unit) {
        close()
        val schema = schema(version)
        val file = context.getDatabasePath(dbName).also { it.parentFile!!.mkdirs(); it.delete() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            for (table in schema.getValue("entities").jsonArray.map { it.jsonObject }) {
                val name = table.getValue("tableName").jsonPrimitive.content
                db.execSQL(table.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", name))
                table["indices"]?.jsonArray?.forEach { db.execSQL(it.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", name)) }
            }
            schema.getValue("setupQueries").jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
            fill(db)
            db.version = number
        }
        start()
    }

    /** Add a line for each new version. */
    @Test fun everyOlderVersionOpensWithItsContent() = test {
        for (version in 1..<MessagesDb.VERSION) {
            fileOf(version) { db ->
                db.execSQL("INSERT INTO block_rule VALUES('b', 'WORD', 'casino', 0, 1)")
                db.execSQL("INSERT INTO meta VALUES('imported', '1')")
            }
            assertEquals("casino", data.spam.blockRules.first().single().value, "version $version")
            phone.sms("+919876500001", "text $version", NOW)
            assertTrue(data.syncer.sync())
            assertEquals("text $version", inbox().first { it.last!!.body == "text $version" }.last!!.body)
            assertNull(data.ownCopy.restoredFrom.first())
        }
    }

    @Test fun everyVersionHasItsSchema() =
        assertEquals((1..MessagesDb.VERSION).map { "$it.json" }, File("schemas/com.dhananjaytech.messages.data.db.MessagesDb").list()!!.sorted())

    /** Only a test build can have left a higher number. Android gives the messages back, and the daily copy the rest. */
    @Test fun aFileWithAHigherNumberIsMadeAgain() = test {
        phone.sms("+919876500001", "star", NOW)
        data.syncer.sync()
        data.messages.apply(setOf(inbox().single().last!!.id), MessageAction.STAR)
        assertTrue(data.ownCopy.write())
        fileOf(MessagesDb.VERSION, number = MessagesDb.VERSION + 3) { db -> db.execSQL("INSERT INTO meta VALUES('opened', '1')") }
        assertTrue(data.syncer.sync())
        assertEquals("star", data.messages.starred().all().single().body)
    }

    @Test fun theUserIsToldOnceThatTheOrganisingCameBack() = test {
        phone.sms("+919876500001", "star", NOW)
        data.syncer.sync()
        data.messages.apply(setOf(inbox().single().last!!.id), MessageAction.STAR)
        assertTrue(data.ownCopy.write())
        close()
        val file = context.getDatabasePath(dbName)
        File(file.path + "-wal").delete(); File(file.path + "-shm").delete(); file.delete()
        clock.time += DAY
        start()
        data.syncer.sync()
        assertEquals(NOW, data.ownCopy.restoredFrom.first())
        data.ownCopy.seen()
        restart()
        data.syncer.sync()
        assertNull(data.ownCopy.restoredFrom.first())
        assertEquals("star", data.messages.starred().all().single().body)
    }
}
