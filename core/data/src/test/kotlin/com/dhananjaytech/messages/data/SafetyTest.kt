package com.dhananjaytech.messages.data

import android.Manifest
import android.app.Application
import androidx.room.withTransaction
import androidx.work.ListenableWorker.Result
import androidx.work.testing.TestListenableWorkerBuilder
import com.dhananjaytech.messages.data.db.Source
import com.dhananjaytech.messages.data.provider.AndroidSmsAccess
import com.dhananjaytech.messages.data.provider.StoreRef
import com.dhananjaytech.messages.data.provider.TelephonyStore
import com.dhananjaytech.messages.data.work.CleanUpWorker
import com.dhananjaytech.messages.data.work.ImportWorker
import com.dhananjaytech.messages.model.BlockKind
import com.dhananjaytech.messages.model.BlockRule
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.SearchQuery
import com.dhananjaytech.messages.model.settings.CleanUpRule
import com.dhananjaytech.messages.model.settings.LockScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowTelephony
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Nothing of the user may be lost or change by itself: review 3, report 10. */
@Config(sdk = [34], application = OwnerApp::class)
class SafetyTest : DataTest() {
    private fun own() { (context as OwnerApp).data = data }
    private suspend fun mark(body: String, action: MessageAction) = data.messages.apply(setOf(inbox().flatMap { texts(it) }.first { it.body == body }.id), action)
    private suspend fun starred() = data.messages.starred().all().map { it.body }
    private suspend fun binned() = data.db.messages().allBinned().map { data.db.messages().byRow(it.row)!!.body }

    // ---- 10.1

    @Test fun aShortAnswerAfterARestartRemovesNothing() = test {
        repeat(60) { phone.sms("+9198765000${10 + it % 5}", "text $it", NOW - it * MIN, sim = 1) }
        phone.sms("+919876500099", "without a SIM", NOW - DAY, sim = -1)
        data.syncer.sync()
        mark("text 1", MessageAction.STAR)
        mark("text 2", MessageAction.DELETE)
        phone.simsUnknown = true
        data.syncer.sync()
        assertEquals(61, total())
        // The observer names one of them.
        data.syncer.syncIds(Source.SMS, listOf(5))
        assertEquals(61, total())
        phone.simsUnknown = false
        data.syncer.sync()
        assertEquals(61, total())
        assertEquals(listOf("text 1"), starred())
        assertEquals(listOf("text 2"), binned())
    }

    @Test fun aBigLossIsBelievedAfterThreeLooks() = test {
        repeat(100) { phone.sms("+919876500001", "text $it", NOW - it * MIN) }
        data.syncer.sync()
        phone.db.execSQL("DELETE FROM sms WHERE _id > 40")
        data.syncer.sync()
        assertEquals(100, total(), "first look")
        data.syncer.sync()
        clock.time += 31_000
        data.syncer.sync()
        assertEquals(100, total(), "second look")
        clock.time += 60_000
        data.syncer.sync()
        assertEquals(100, total(), "too early for the third")
        clock.time += 300_000
        data.syncer.sync()
        assertEquals(40, total())
        assertEquals(40, texts(inbox().single()).size)
    }

    @Test fun aSmallLossIsBelievedAtOnce() = test {
        repeat(100) { phone.sms("+919876500001", "text $it", NOW - it * MIN) }
        data.syncer.sync()
        phone.db.execSQL("DELETE FROM sms WHERE _id > 80")
        data.syncer.sync()
        assertEquals(80, total())
    }

    /** A restored store gives every message another id. Until the loss is sure, nothing may be there twice. */
    @Test fun aStoreWithNewIdsShowsEachMessageOnce() = test {
        repeat(50) { phone.sms("+919876500001", "text $it", NOW - it * MIN) }
        data.syncer.sync()
        mark("text 7", MessageAction.STAR)
        phone.db.execSQL("UPDATE sms SET _id = _id + 1000")
        data.syncer.sync()
        assertEquals(50, total())
        assertEquals(listOf("text 7"), starred())
        assertEquals(50, texts(inbox().single()).distinctBy { it.body }.size)
    }

    @Test fun theMarksComeBackWithTheMessage() = test {
        for (text in listOf("star", "bin", "kept")) phone.sms("+919876500001", text, NOW - MIN)
        phone.sms("VM-HDFCBK-S", "moved", NOW - MIN)
        phone.sms("VM-HDFCBK-S", "plain", NOW - 2 * MIN)
        data.syncer.sync()
        mark("star", MessageAction.STAR)
        mark("kept", MessageAction.DELETE)
        data.messages.emptyBinUndo()
        mark("bin", MessageAction.DELETE)
        val moved = data.db.messages().byProvider(Source.SMS, 4)!!
        data.db.messages().setMoved(listOf(moved.row), "offers")
        val before = marks()
        phone.db.execSQL("CREATE TABLE away AS SELECT * FROM sms")
        phone.db.execSQL("DELETE FROM sms")
        data.syncer.sync()
        assertEquals(0, total())
        phone.db.execSQL("INSERT INTO sms SELECT * FROM away")
        phone.db.execSQL("UPDATE sms SET _id = _id + 100")
        data.syncer.sync()
        assertEquals(5, total())
        assertEquals(before, marks())
        assertEquals(listOf("star"), starred())
        assertEquals(CategoryId.OFFERS.value, data.db.messages().byProvider(Source.SMS, 104)!!.category)
        // Deleting for good forgets them.
        data.messages.emptyBin()
        phone.sms("+919876500001", "bin", NOW - MIN)
        data.syncer.sync()
        assertEquals(emptyList(), binned())
    }

    private suspend fun com.dhananjaytech.messages.data.repo.RealMessages.emptyBinUndo() = data.undo.undo(data.undo.pending.value!!.id)
    private suspend fun marks() = data.db.messages().rows(androidx.sqlite.db.SimpleSQLiteQuery("SELECT * FROM message ORDER BY body")).map { listOf(it.body, it.starred, it.binned, it.binnedAt, it.kept, it.moved) }

    // ---- 10.2

    @Test fun oneMessageThatCannotBeReadDoesNotHideTheOthers() = test {
        repeat(900) { phone.sms("+919876500001", "text $it", NOW - it * MIN) }
        phone.broken += 300
        assertTrue(data.syncer.sync())
        assertEquals(899, total())
        assertNotNull(data.db.user().meta("imported"))
        assertTrue(data.index.value.failed)
        phone.queries = 0
        data.syncer.sync()
        assertTrue(phone.queries < 10, "${phone.queries} questions: it is not tried again each time")
        phone.broken.clear()
        own()
        TestListenableWorkerBuilder<CleanUpWorker>(context).build().doWork()
        assertEquals(900, total())
        assertFalse(data.index.value.failed)
    }

    @Test fun picturesThatCannotBeReadDoNotStopTheTexts() = test {
        phone.sms("+919876500001", "text", NOW)
        phone.mms("+919876500002", "look", NOW / 1000, phone.thread("+919876500002"))
        phone.mmsBroken = true
        assertFalse(data.syncer.sync())
        assertEquals(1, total())
        assertTrue(data.index.value.failed)
        phone.mmsBroken = false
        assertTrue(data.syncer.sync())
        assertEquals(2, total())
        phone.mmsBroken = true
        assertFalse(data.syncer.sync())
        assertEquals(2, total(), "no answer is not an empty list")
    }

    @Test fun aColumnThatThisPhoneDoesNotHaveIsEmpty() = test {
        repeat(3) { phone.sms("+919876500001", "text $it", NOW - it * MIN) }
        phone.without = "sub_id"
        assertTrue(data.syncer.sync())
        assertEquals(3, total())
    }

    @Test fun theImportWorkerTriesAgainWhenTheStoreDoesNotAnswer() = test {
        own()
        phone.sms("+919876500001", "text", NOW)
        phone.answersNull = true
        assertEquals(Result.retry(), TestListenableWorkerBuilder<ImportWorker>(context).build().doWork())
        assertFalse(data.index.value.complete)
        phone.answersNull = false
        assertEquals(Result.success(), TestListenableWorkerBuilder<ImportWorker>(context).build().doWork())
        assertTrue(data.index.value.complete)
        access.default = false
        assertEquals(Result.success(), TestListenableWorkerBuilder<ImportWorker>(context).build().doWork(), "nothing to read without the role")
    }

    /** Another app is the SMS app: Android's store is not asked at all, also when this app may read it and knows its messages. */
    @Test fun withoutTheRoleNothingAsksTheStore() = test {
        own()
        phone.sms("+919000000001", "text", NOW)
        phone.sms("VM-HDFCBK-S", "bill Rs.900 on 2027-01-05", NOW - MIN)
        assertTrue(data.syncer.sync())
        // The real check on a phone that still lets this app read SMS: only the role counts.
        shadowOf(context as Application).grantPermissions(Manifest.permission.READ_SMS)
        ShadowTelephony.ShadowSms.setDefaultSmsPackage(context.packageName)
        assertTrue(AndroidSmsAccess(context).canRead())
        ShadowTelephony.ShadowSms.setDefaultSmsPackage("com.example.other")
        assertFalse(AndroidSmsAccess(context).canRead())
        access.default = false
        phone.sms("+919000000001", "later", NOW + MIN)
        val before = phone.queries
        restart(); own()
        data.start()
        data.onAccessChanged()
        data.syncer.sync(); data.syncer.sync(again = true)
        TestListenableWorkerBuilder<ImportWorker>(context).build().doWork()
        inbox().forEach { texts(it) }
        data.search.search(SearchQuery("text")).all()
        delay(500)
        assertEquals(before, phone.queries)
        assertEquals(2, total())
        access.default = true
        assertTrue(data.syncer.sync())
        assertEquals(3, total())
        assertTrue(phone.queries > before, "the count sees a real look")
    }

    // ---- 10.3

    @Test fun aDamagedDatabaseLosesNothingOfTheUser() = test {
        own()
        phone.sms("+919876500001", "star", NOW - MIN)
        phone.sms("+919876500001", "bin", NOW - 2 * MIN)
        phone.sms("VM-SHOPPY-P", "sale", NOW - 3 * MIN)
        phone.sms("VM-CASINO-P", "win", NOW - 3 * MIN)
        phone.sms("VM-HDFCBK-S", "bill Rs.900 on 2027-01-05", NOW - 4 * MIN)
        data.syncer.sync()
        mark("star", MessageAction.STAR)
        mark("bin", MessageAction.DELETE)
        data.conversations.apply(setOf(chat("+919876500001").id), ConversationAction.PIN)
        data.spam.save(BlockRule("b", BlockKind.WORD, "win"))
        data.reminders.setDone(openReminders().single().id, true)
        TestListenableWorkerBuilder<CleanUpWorker>(context).build().doWork()
        close()
        val file = context.getDatabasePath(dbName)
        File(file.path + "-wal").delete(); File(file.path + "-shm").delete()
        file.writeBytes(ByteArray(8_192) { 'x'.code.toByte() })
        start(); own()
        data.syncer.sync()
        assertEquals(5, total())
        assertEquals(listOf("star"), starred())
        assertEquals(listOf("bin"), binned())
        assertTrue(chat("+919876500001").pinned)
        assertEquals("win", data.spam.blockRules.first().single().value)
        assertEquals(CategoryId.SPAM.value, data.db.messages().byProvider(Source.SMS, 4)!!.category)
        assertEquals(0, openReminders().size, "a paid bill stays paid")
    }

    private val copy by lazy { File(context.noBackupFilesDir, "organising.json") }

    /** The database gets [pages] more pages of 4 KB; null = as many as it wants. A new connection has no such limit. */
    private suspend fun space(pages: Int?) = data.db.withTransaction {
        val db = data.db.openHelper.writableDatabase
        val used = db.query("PRAGMA page_count").use { it.moveToFirst(); it.getInt(0) }
        db.query("PRAGMA max_page_count = ${if (pages == null) 1_000_000 else used + pages}").use { it.moveToFirst() }
    }

    private suspend fun newDatabase() { close(); context.deleteDatabase(dbName); start() }

    @Test fun aRestoreOnAFullDiskIsTriedAgainAndLosesNothing() = test {
        phone.sms("+919876500001", "star", NOW - MIN)
        phone.sms("+919876500001", "bin", NOW - 2 * MIN)
        phone.sms("+919876500002", "later", NOW - 3 * MIN)
        phone.sms("VM-HDFCBK-S", "bill Rs.900 on 2027-01-05", NOW - 4 * MIN)
        data.syncer.sync()
        mark("star", MessageAction.STAR)
        mark("bin", MessageAction.DELETE)
        data.conversations.apply(setOf(chat("+919876500001").id), ConversationAction.PIN)
        data.reminders.save(openReminders().single().copy(title = "Rent"))
        repeat(300) { data.spam.save(BlockRule("b$it", BlockKind.WORD, "casino$it " + "x".repeat(300))) }
        assertTrue(data.ownCopy.write())
        val whole = copy.readText()

        newDatabase()
        space(8)
        runCatching { data.syncer.sync() }
        assertNull(data.ownCopy.restoredFrom.first(), "a part of the copy is not the copy")
        assertEquals(0, data.spam.blockRules.first().size)
        assertFalse(data.ownCopy.write())
        // There is room again, and the messages are read. The copy waits for the next start.
        space(null)
        data.syncer.sync()
        assertEquals(4, total())
        assertFalse(data.ownCopy.write(), "an empty table must not replace the copy")
        assertEquals(whole, copy.readText())
        mark("later", MessageAction.STAR)
        data.conversations.apply(setOf(chat("+919876500002").id), ConversationAction.MUTE)

        restart()
        data.syncer.sync()
        assertEquals(NOW, data.ownCopy.restoredFrom.first())
        assertEquals(listOf("star", "later"), starred(), "from the copy, and from the time without it")
        assertEquals(listOf("bin"), binned())
        assertTrue(chat("+919876500001").pinned)
        assertTrue(chat("+919876500002").muted)
        assertEquals("Rent", openReminders().single().title)
        assertEquals(300, data.spam.blockRules.first().size)
        assertEquals(4, total())
        assertTrue(data.ownCopy.write())
    }

    private val kept by lazy { File(context.noBackupFilesDir, "organising-old.json") }

    /** One bad row must not cost the user everything else, now or later. */
    @Test fun aRowThatTheDatabaseRefusesIsLeftOutAlone() = test {
        phone.sms("+919876500001", "star", NOW - MIN)
        phone.sms("+919876500001", "star too", NOW - 2 * MIN)
        data.syncer.sync()
        mark("star", MessageAction.STAR)
        mark("star too", MessageAction.STAR)
        data.conversations.apply(setOf(chat("+919876500001").id), ConversationAction.PIN)
        for (id in listOf("good", "none", "short")) data.spam.save(BlockRule(id, BlockKind.WORD, "casino $id"))
        assertTrue(data.ownCopy.write())
        val second = data.db.messages().byProvider(Source.SMS, 2)!!.fingerprint
        // A missing value, a wrong type for a key, and a row that is too short.
        val bad = copy.readText().replace("[\"none\",\"WORD\"", "[\"none\",null").replace("[$second,", "[\"abc\",").replace(Regex("""\["short"[^]]*]"""), """["short"]""")
        assertEquals(listOf(true, true, true), listOf("[\"none\",null", "[\"abc\",", "[\"short\"]").map { it in bad })
        copy.writeText(bad)

        newDatabase()
        data.syncer.sync()
        assertEquals(NOW, data.ownCopy.restoredFrom.first())
        assertEquals(listOf("star"), starred())
        assertTrue(chat("+919876500001").pinned)
        assertEquals(listOf("good"), data.spam.blockRules.first().map { it.id })
        assertEquals(bad, kept.readText())
        // Daily copies go on, and the next damage finds a good one.
        mark("star too", MessageAction.STAR)
        assertTrue(data.ownCopy.write())
        assertFalse("[\"none\"" in copy.readText())
        newDatabase()
        data.syncer.sync()
        assertEquals(listOf("star", "star too"), starred())
        assertEquals(bad, kept.readText(), "a good copy is not kept twice")
    }

    @Test fun aCopyThatIsNoCopyIsKeptAndTheDailyCopiesGoOn() = test {
        phone.sms("+919876500001", "star", NOW - MIN)
        data.syncer.sync()
        kept.writeText("from an earlier time")
        for (broken in listOf("{\"at\":1,\"tables\":{\"mark\"", "")) {
            copy.writeText(broken)
            newDatabase()
            data.syncer.sync()
            assertEquals(broken, kept.readText(), "only the last one stays")
            assertNull(data.ownCopy.restoredFrom.first(), "nothing came back")
            mark("star", MessageAction.STAR)
            assertTrue(data.ownCopy.write())
            newDatabase()
            data.syncer.sync()
            assertEquals(listOf("star"), starred())
        }
    }

    /** SQLite can find the damage and start an empty file while the app runs. */
    @Test fun aDatabaseThatIsNewInTheMiddleDoesNotReplaceTheCopy() = test {
        phone.sms("+919876500001", "star", NOW - MIN)
        data.syncer.sync()
        mark("star", MessageAction.STAR)
        assertTrue(data.ownCopy.write())
        withContext(Dispatchers.IO) { data.db.clearAllTables() }
        data.ownCopy.write()
        data.syncer.sync()
        assertEquals(listOf("star"), starred())
        newDatabase()
        data.syncer.sync()
        assertEquals(listOf("star"), starred())
    }

    @Test fun nothingIsDeletedWhileTheCopyCannotBeRead() = test {
        own()
        phone.sms("VM-SHOPPY-P", "old sale", NOW - 40 * DAY)
        data.syncer.sync()
        data.messages.apply(setOf(inbox(CategoryId.OFFERS).single().last!!.id), MessageAction.STAR)
        data.settings.update { it.copy(cleanUp = it.cleanUp.copy(rules = listOf(CleanUpRule("c", CategoryId.OFFERS, 30)))) }
        assertTrue(data.ownCopy.write())
        val whole = copy.readText()
        newDatabase(); own()
        copy.delete(); copy.mkdir() // It is there, and cannot be read as a file.
        TestListenableWorkerBuilder<CleanUpWorker>(context).build().doWork()
        assertEquals(1, total(), "the messages are read all the same")
        assertEquals(0, binned().size, "nobody knows now that it had a star")
        assertTrue(copy.isDirectory)
        copy.delete(); copy.writeText(whole)
        restart(); own()
        TestListenableWorkerBuilder<CleanUpWorker>(context).build().doWork()
        assertEquals(listOf("old sale"), starred())
        assertEquals(0, binned().size)
    }

    private suspend fun openReminders() = data.reminders.reminders(ReminderFilter.UPCOMING).first()

    // ---- 10.8

    @Test fun settingsThatCannotBeReadStopNothingAndAreNotReplaced() = test {
        data.settings.update { it.copy(startDone = true, bin = it.bin.copy(keepDays = 7), lock = it.lock.copy(scope = LockScope.MONEY)) }
        close()
        val text = settingsFile.readText()
        settingsFile.delete()
        settingsFile.mkdir() // Exists, and cannot be read as a file.
        start()
        assertNotNull(withTimeoutOrNull(5_000) { data.settings.loaded() }, "the start waits for ever")
        assertFalse(data.lock.unlocked(LockScope.MONEY).value, "a lock never opens because the file could not be read")
        settingsFile.delete()
        settingsFile.writeText(text)
        withTimeout(20_000) { while (data.settings.settings.value.bin.keepDays != 7) delay(50) }
        assertEquals(text, settingsFile.readText())
        assertFalse(data.lock.unlocked(LockScope.MONEY).value)
    }

    // ---- 10.9

    @Test fun whatAndroidDidNotDeleteStaysInTheBin() = test {
        phone.sms("+919876500001", "bye", NOW - MIN)
        phone.sms("+919876500001", "stays", NOW - 2 * MIN)
        data.syncer.sync()
        mark("bye", MessageAction.DELETE)
        later(31 * DAY)
        phone.deletesNothing = true
        assertEquals(0, data.cleanUp.purge())
        assertEquals(listOf("bye"), binned())
        data.messages.emptyBin()
        assertEquals(listOf("bye"), binned())
        data.syncer.sync()
        assertEquals(listOf("stays"), bodies(inbox().single()))
        phone.deletesNothing = false
        later(2 * DAY)
        assertEquals(1, data.cleanUp.purge())
        assertEquals(emptyList(), binned())
        assertEquals(1, phone.count())
    }

    @Test fun aBigChangeStopsWhenTheRoleEnds() {
        val rows = (1..250).map { StoreRef(Source.SMS, phone.sms("+919000000001", "number $it", NOW - it * MIN, thread = 1), NOW - it * MIN) }
        var writes = 0
        phone.beforeUpdate = { writes++; access.default = false }
        val store = TelephonyStore(context, access)
        assertEquals(rows.take(100), store.setRead(rows, true))
        assertEquals(1, writes)
        phone.beforeUpdate = null
        assertNull(store.delete(rows))
        assertEquals(250, phone.count())
    }

    /** The filter of 10.1 hides the message from the delete and from the question if it is still there. */
    @Test fun aHiddenMessageReturnsIntoTheBin() = test {
        phone.sms("+919876500001", "bye", NOW - MIN, sim = 1)
        data.syncer.sync()
        mark("bye", MessageAction.DELETE)
        phone.simsUnknown = true
        data.messages.emptyBin()
        phone.simsUnknown = false
        data.syncer.sync()
        assertEquals(listOf("bye"), binned())
        assertEquals(0, inbox().size)
    }
}
