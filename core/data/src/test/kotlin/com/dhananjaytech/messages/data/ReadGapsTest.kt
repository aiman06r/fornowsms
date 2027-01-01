package com.dhananjaytech.messages.data

import android.net.Uri
import androidx.room.withTransaction
import androidx.work.ListenableWorker.Result
import androidx.work.testing.TestListenableWorkerBuilder
import com.dhananjaytech.messages.data.db.Source
import com.dhananjaytech.messages.data.work.ImportWorker
import com.dhananjaytech.messages.data.work.ModelWorker
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.ModelAnswer
import com.dhananjaytech.messages.intel.ModelDirection
import com.dhananjaytech.messages.intel.ModelInput
import com.dhananjaytech.messages.intel.ModelMoney
import com.dhananjaytech.messages.intel.ModelReader
import com.dhananjaytech.messages.intel.ModelReading
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.MessageAction
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What can go wrong between two looks at Android's store: the findings of two code reviews, the second from "r4" on. The number in a name is the finding. */
@Config(sdk = [34], application = OwnerApp::class)
class ReadGapsTest : DataTest() {
    private val asha = "+919876500001"
    private val ravi = "+919876500002"
    private val carol = "+919876500003"
    private fun own() { (context as OwnerApp).data = data }
    private suspend fun until(what: String, test: suspend () -> Boolean) { repeat(1_000) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); if (test()) return; delay(20) }; throw AssertionError(what) }

    /** Stops the work at one place, does something else, and lets the work go on. */
    private class Stop { val reached = CompletableDeferred<Unit>(); val go = CompletableDeferred<Unit>(); fun here() { reached.complete(Unit); runBlocking { go.await() } } }
    private suspend fun during(stop: Stop, work: suspend CoroutineScope.() -> Unit, then: suspend () -> Unit) = coroutineScope {
        val job = async(Dispatchers.IO) { work() }
        withTimeout(20_000) { stop.reached.await() }
        try { then() } finally { stop.go.complete(Unit) }
        job.await()
    }
    /** Holds the first read when the newest 80 messages are in the index. */
    private fun holdFirstRead() = Stop().also { stop -> var reads = 0; phone.beforeRead = { if (++reads == 2) stop.here() } }

    private fun change(uri: String) = context.contentResolver.notifyChange(Uri.parse(uri), null)

    // ---- 5

    private suspend fun lateSms() {
        repeat(600) { phone.sms(asha, "text $it", NOW - it * MIN) }
        var reads = 0
        phone.beforeRead = { if (++reads == 2) phone.sms(ravi, "late", NOW) }
        assertTrue(data.syncer.sync())
        phone.beforeRead = null
    }

    @Test fun f05_anSmsThatComesDuringTheFirstReadIsFound() = test {
        lateSms()
        assertTrue(data.syncer.sync(onlyIfChanged = true))
        assertEquals(601, total())
        phone.lists = 0
        assertTrue(data.syncer.sync(onlyIfChanged = true))
        assertEquals(0, phone.lists, "and then all is equal")
    }

    @Test fun f05_alsoByTheNextProcess() = test {
        lateSms()
        restart()
        assertTrue(data.syncer.sync(onlyIfChanged = true))
        assertEquals(601, total())
    }

    @Test fun f05_aMessageThatGoesDuringTheFirstReadDoesNotStay() = test {
        val ids = (0 until 600).map { phone.sms(asha, "text $it", NOW - it * MIN) }
        var reads = 0
        // It was read with the first ones already.
        phone.beforeRead = { if (++reads == 2) phone.remove(ids[3]) }
        assertTrue(data.syncer.sync())
        phone.beforeRead = null
        assertTrue(data.syncer.sync(onlyIfChanged = true))
        assertEquals(599, total())
    }

    // ---- 6

    @Test fun f06_otherMessagesAreUnreadButAsManyAsBefore() = test {
        val a = phone.sms(asha, "one", NOW - 2 * MIN, sim = 1)
        val b = phone.sms(ravi, "two", NOW - MIN, sim = 2, read = true)
        data.syncer.sync()
        close()
        phone.db.execSQL("UPDATE sms SET read = CASE WHEN _id = $a THEN 1 ELSE 0 END")
        start()
        data.syncer.sync(onlyIfChanged = true)
        assertEquals(listOf("$a|1", "$b|0"), rows("SELECT providerId, read FROM message ORDER BY providerId"))
        assertEquals(1, chat(ravi).unreadCount)
        assertEquals(0, chat(asha).unreadCount)
    }

    @Test fun f06_aPictureThatWasDownloadedWhileTheAppWasDeadIsThere() = test {
        val id = phone.mmsWaiting(asha, NOW / 1000)
        data.syncer.sync()
        close()
        phone.mmsArrived(id, "our garden")
        start()
        data.syncer.sync(onlyIfChanged = true)
        assertEquals("our garden", texts(chat(asha)).single().body)
        assertEquals(1, texts(chat(asha)).single().parts.size)
    }

    @Test fun f06_aMessageInAnotherThreadIsInAnotherChat() = test {
        val id = phone.sms(asha, "hello all", NOW - MIN)
        data.syncer.sync()
        phone.db.execSQL("UPDATE sms SET thread_id = ${phone.thread(asha, ravi)} WHERE _id = $id")
        data.syncer.sync()
        assertEquals(2, inbox().single().participants.size)
        phone.lists = 0
        data.syncer.sync()
        assertEquals(1, total())
    }

    @Test fun f06_theSameWordToAnotherPersonIsAnotherMessage() = test {
        val id = phone.sms(asha, "OK", NOW - 5 * MIN, incoming = false)
        data.syncer.sync()
        phone.remove(id)
        assertEquals(id, phone.sms(ravi, "OK", NOW - MIN, incoming = false))
        data.syncer.sync()
        assertEquals(listOf(ravi), inbox().map { it.title })
        assertEquals("OK", texts(chat(ravi)).single().body)
    }

    // ---- 7

    @Test fun f07_aReusedThreadIsNotTheOldGroup() = test {
        val group = phone.thread(asha, ravi)
        phone.mms(asha, "to both", NOW / 1000 - 600, group)
        data.syncer.sync()
        assertEquals(2, inbox().single().participants.size)
        for (table in listOf("sms", "mms", "threads", "canonical")) phone.db.execSQL("DELETE FROM $table")
        assertEquals(group, phone.thread(carol))
        val id = phone.sms(carol, "only for you", NOW)
        val arrived = data.arrival(Ref(Source.SMS, id))!!
        assertEquals(carol, arrived.conversation.title)
        assertEquals(listOf(carol), data.recipients(arrived.conversation.id))
        data.syncer.sync()
        assertEquals(listOf(carol), inbox().map { it.title })
    }

    // ---- 8

    private fun twoCopies(): Long {
        val group = phone.thread(asha, ravi)
        phone.sms(asha, "party at 8", NOW, incoming = false, thread = group)
        phone.sms(ravi, "party at 8", NOW, incoming = false, thread = group)
        return group
    }

    @Test fun aDeliveredPictureMessageSaysSoAlsoAfterTheAppWasOpenedAgain() = test {
        val chat = phone.thread(asha)
        phone.db.execSQL("INSERT INTO mms(_id, thread_id, date, msg_box, m_type, read, sub_id) VALUES(50, $chat, ${NOW / 1000}, 2, 128, 1, 1)")
        phone.db.execSQL("INSERT INTO addr VALUES(50, '$asha', 151)")
        phone.db.execSQL("INSERT INTO part(mid, ct, text) VALUES(50, 'text/plain', 'our garden')")
        suspend fun state() = texts(inbox().single()).single().state
        data.syncer.sync()
        assertEquals(DeliveryState.SENT, state())
        // What :core:telephony writes when the report comes.
        phone.db.execSQL("UPDATE mms SET st = 129 WHERE _id = 50")
        data.syncer.sync()
        assertEquals(DeliveryState.DELIVERED, state())
        data.syncer.syncIds(Source.MMS, listOf(50))
        data.syncer.sync()
        assertEquals(DeliveryState.DELIVERED, state())
        // A message that could not be sent stays that, whatever the column says.
        phone.db.execSQL("UPDATE mms SET msg_box = 5 WHERE _id = 50")
        data.syncer.sync()
        assertEquals(DeliveryState.FAILED, state())
    }

    @Test fun f08_whenTheVisibleCopyGoesAnotherIsShown() = test {
        twoCopies()
        data.syncer.sync()
        val seen = rows("SELECT providerId FROM message WHERE conversation NOT LIKE '~%'").single().toLong()
        phone.remove(seen)
        data.syncer.sync()
        assertEquals(1, total())
        assertEquals("party at 8", inbox().single().last!!.body)
        assertEquals(1, texts(inbox().single()).size)
        assertEquals(1, inbox().single().let { data.conversations.conversation(it.id).first()!! }.participants.size - 1)
    }

    @Test fun f08_anotherMessageWithTheSameWordsIsNoCopy() = test {
        val group = twoCopies()
        phone.db.execSQL("INSERT INTO mms(_id, thread_id, date, msg_box, m_type, read, sub_id) VALUES(50, $group, ${NOW / 1000}, 2, 128, 1, 1)")
        phone.db.execSQL("INSERT INTO addr VALUES(50, '$asha', 151)")
        phone.db.execSQL("INSERT INTO part(mid, ct, text) VALUES(50, 'text/plain', 'party at 8')")
        data.syncer.sync()
        val chat = inbox().single()
        assertEquals(2, texts(chat).size)
        val sms = texts(chat).first { data.ref(it.id)!!.source == Source.SMS }
        data.messages.apply(setOf(sms.id), MessageAction.DELETE)
        assertEquals(listOf(Source.MMS), texts(chat).map { data.ref(it.id)!!.source })
    }

    // ---- 9

    @Test fun f09_aChatThatIsDeletedDuringTheFirstReadIsGoneWhole() = test {
        repeat(400) { phone.sms(asha, "text $it", NOW - it * MIN) }
        phone.sms(ravi, "stays", NOW - DAY)
        val stop = holdFirstRead()
        during(stop, { data.syncer.sync() }) {
            assertEquals(80, total())
            data.conversations.apply(setOf(chat(asha).id), ConversationAction.DELETE)
        }
        assertEquals(401, total())
        assertEquals(listOf(ravi), inbox().map { it.title })
        data.undo.undo(data.undo.pending.value!!.id)
        assertEquals(400, chat(asha).unreadCount)
        assertEquals(400, texts(chat(asha)).size)
    }

    @Test fun f09_aChatThatIsReadDuringTheFirstReadStaysRead() = test {
        repeat(400) { phone.sms(asha, "text $it", NOW - it * MIN) }
        val stop = holdFirstRead()
        during(stop, { data.syncer.sync() }) { data.conversations.apply(setOf(chat(asha).id), ConversationAction.MARK_READ) }
        assertEquals(400, total())
        assertEquals(0, chat(asha).unreadCount)
        assertEquals(0, phone.count("read = 0"))
    }

    // ---- 10

    /** The database gets [pages] more pages of 4 KB; null = as many as it wants. */
    private suspend fun space(pages: Int?) = data.db.withTransaction {
        val db = data.db.openHelper.writableDatabase
        val used = db.query("PRAGMA page_count").use { it.moveToFirst(); it.getInt(0) }
        db.query("PRAGMA max_page_count = ${if (pages == null) 1_000_000 else used + pages}").use { it.moveToFirst() }
    }

    @Test fun f10_theListenerSurvivesAFullDiskAndTriesAgainByItself() = test {
        data.syncer.pause = 300
        data.start()
        until("first read") { data.db.user().meta("imported") != null }
        space(0)
        phone.lists = 0
        change("content://sms/" + phone.sms(asha, "long " + "x".repeat(40_000), NOW - MIN))
        until("a try") { phone.lists > 0 && data.index.value.failed }
        assertEquals(0, total())
        space(null)
        until("a second try") { total() == 1 }
        change("content://sms/" + phone.sms(ravi, "short", NOW))
        until("the next message") { total() == 2 }
        until("all is well") { !data.index.value.failed }
    }

    @Test fun f10_theImportWorkerTriesAgainAfterAFullDisk() = test {
        own()
        repeat(600) { phone.sms(asha, "text $it " + "x".repeat(2_000), NOW - it * MIN) }
        space(120)
        assertEquals(Result.retry(), TestListenableWorkerBuilder<ImportWorker>(context).build().doWork())
        assertTrue(data.index.value.failed)
        space(null)
        assertEquals(Result.success(), TestListenableWorkerBuilder<ImportWorker>(context).build().doWork())
        assertEquals(600, total())
    }

    @Test fun f10_aFirstLookThatFailedIsDoneAgain() = test {
        val id = phone.sms(asha, "hi", NOW - MIN, incoming = false)
        data.syncer.sync()
        close()
        phone.db.execSQL("UPDATE sms SET type = 5 WHERE _id = $id")
        start()
        phone.refuses = { _, _, where -> "_id IN" in where }
        assertFalse(data.syncer.sync(onlyIfChanged = true))
        phone.refuses = null
        assertTrue(data.syncer.sync(onlyIfChanged = true))
        assertEquals(DeliveryState.FAILED, texts(chat(asha)).single().state)
    }

    // ---- 11

    @Test fun f11_anEmptyPictureStoreDoesNotEndAnUpdate() = test {
        repeat(3) { phone.sms(asha, "text $it", NOW - it * MIN) }
        data.syncer.sync()
        intel.version = 2
        intel.facts = { MessageKind.OTP to Detail.Otp("4455", null, null, null) }
        restart()
        phone.refuses = { uri, _, _ -> uri.authority == "sms" }
        assertFalse(data.syncer.sync())
        phone.refuses = null
        assertTrue(data.syncer.sync())
        assertEquals(listOf("2|OTP"), rows("SELECT DISTINCT engine, kind FROM message"))
    }

    // ---- 12

    @Test fun f12_anOldReadingDoesNotReplaceTheOneOfTheNewText() = test {
        val id = phone.mmsWaiting("VM-HDFCBK-S", NOW / 1000)
        phone.sms(asha, "hold", NOW - MIN)
        data.syncer.sync()
        intel.version = 2
        restart()
        val stop = Stop()
        // The picture message is newer, so it was read before this one.
        intel.facts = { if (it == "hold") stop.here(); null }
        during(stop, { data.syncer.sync() }) {
            phone.mmsArrived(id, "OTP 445566")
            assertEquals(CategoryId.OTP, data.arrival(Ref(Source.MMS, id))!!.conversation.category)
        }
        assertEquals(listOf("OTP|1|otp"), rows("SELECT kind, hasCode, category FROM message WHERE source = 1"))
    }

    // ---- 16

    /** SQLite of Android 11 and older takes no more values in one statement. */
    private suspend fun longest(work: suspend () -> Unit): Int {
        val seen = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        statements = seen
        work()
        statements = null
        return seen.maxOf { sql -> sql.count { it == '?' } }
    }

    @Test fun f16_aThousandSentTextsFitIntoTheirStatements() = test {
        repeat(1_100) { phone.sms(asha, "sent $it", NOW - it * MIN, incoming = false) }
        assertTrue(longest { data.syncer.sync() } <= 999)
        restart()
        val most = longest { data.syncer.sync(onlyIfChanged = true) }
        assertTrue(most <= 999, "$most")
    }

    @Test fun f16_aThousandBillsFitIntoTheirStatements() = test {
        repeat(1_100) { phone.sms("VM-B${(it + 1_000).toString().map { d -> 'A' + (d - '0') }.joinToString("")}-S", "Your bill of Rs.${it + 1} on 2027-01-05", NOW - it * MIN) }
        val most = longest { data.syncer.sync() }
        val open = rows("SELECT COUNT(*) FROM reminder WHERE kind = 'BILL'").single().toInt()
        assertTrue(open > 999, "$open bills")
        assertTrue(most <= 999, "$most")
    }

    // ---- 17

    @Test fun f17_theModelReadsAPictureThatGotItsWordsWhileItRead() = test {
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
        var each: () -> Unit = {}
        model = object : ModelReader {
            override val version = "v10-a"
            override fun read(sender: String, body: String) = readAll(listOf(ModelInput(sender, body)), 1).single()
            override fun readAll(messages: List<ModelInput>, workers: Int): List<ModelReading?> = messages.map {
                asked += it.body
                each()
                ModelReading(ModelAnswer(MessageKind.SERVICE, 0.9f, true, true), ModelAnswer(ModelMoney.NONE, 0.8f, true, false), ModelAnswer(ModelDirection.NONE, 0.7f, false, false), emptyList(), veto = false, cut = false)
            }
        }
        restart(); own()
        val id = phone.mmsWaiting("VM-SHOPPY-P", (NOW - DAY) / 1000)
        data.syncer.sync()
        repeat(30) { phone.sms("VM-SHOPPY-P", "sale $it", NOW - DAY - it * MIN) }
        data.syncer.sync()
        each = { if (asked.size == 1) { phone.mmsArrived(id, "big picture"); runBlocking { data.syncer.syncIds(Source.MMS, listOf(id)) } } }
        val worker = TestListenableWorkerBuilder<ModelWorker>(context).build()
        repeat(3) { worker.doWork() }
        assertTrue("big picture" in asked, asked.toString())
        assertEquals(31, asked.size)
    }

    @Test fun f17_aContactThatIsSavedDuringAnUpdateIsReadAgain() = test {
        repeat(5) { phone.sms(asha, "text $it", NOW - it * MIN) }
        val people = FakeContacts.install()
        org.robolectric.Shadows.shadowOf(context as android.app.Application).grantPermissions(android.Manifest.permission.READ_CONTACTS)
        data.syncer.sync()
        data.syncer.refreshContacts()
        intel.version = 2
        restart()
        val stop = Stop()
        intel.facts = { if (it == "text 0") stop.here(); null }
        coroutineScope {
            val sync = async(Dispatchers.IO) { data.syncer.sync() }
            withTimeout(20_000) { stop.reached.await() }
            people.people[asha] = "Asha"
            val contacts = async(Dispatchers.IO) { data.syncer.refreshContacts() }
            until("the contact") { rows("SELECT COUNT(*) FROM contact") == listOf("1") }
            stop.go.complete(Unit)
            sync.await(); contacts.await()
        }
        data.syncer.sync(onlyIfChanged = true)
        assertEquals("0", rows("SELECT COUNT(*) FROM message WHERE engine = -1").single())
    }

    // ---- 18

    @Test fun f18_newSearchWordsAreWrittenForAllMessages() = test {
        repeat(5) { phone.sms(asha, "garden $it", NOW - it * MIN) }
        outbox[7] = OutboxMessage(7, ConversationId("tel:$asha"), asha, "garden later", NOW, NOW + DAY, DeliveryState.SCHEDULED)
        data.syncer.sync()
        data.changed(Ref(Source.OUTBOX, 7))
        val words = everything()["words"]
        assertEquals(6, words!!.size)
        val now = data.db.user().meta("readBy")!!
        data.db.openHelper.writableDatabase.apply {
            execSQL("UPDATE message_fts SET body = 'old'")
            execSQL("UPDATE meta SET value = '${now.substringBefore('.')}.0' WHERE `key` = 'readBy'")
        }
        restart()
        val calls = intel.calls
        data.syncer.sync(onlyIfChanged = true)
        assertEquals(words, everything()["words"])
        assertEquals(now, data.db.user().meta("readBy"))
        assertTrue(intel.calls - calls <= 2, "the engine has nothing to read")
    }

    // ---- 24

    @Test fun f24_aForgottenShopIsForgottenAlsoWithoutItsPayments() = test {
        val first = data.arrival(Ref(Source.SMS, phone.sms("VM-HDFCBK-S", "Rs.100 debited XX1234 to Ravi", NOW - MIN)))!!.message
        data.money.correct(first.id, Correction(spendCategory = "rent"), remember = true)
        phone.db.execSQL("DELETE FROM sms")
        data.syncer.sync()
        assertEquals(0, total())
        data.money.forget(data.money.corrections.first().single().id)
        suspend fun next(id: Int) = data.arrival(Ref(Source.SMS, phone.sms("VM-HDFCBK-S", "Rs.30$id debited XX1234 to Ravi", NOW + id)))!!.message.let { data.money.entry(it.id).first()!!.spendCategory }
        assertEquals("other", next(1))
        phone.db.execSQL("DELETE FROM sms")
        data.syncer.sync()
        data.undo.undo(data.undo.pending.value!!.id)
        assertEquals("rent", next(2))
    }

    // ---- 25

    @Test fun f25_aPhoneThatCannotCountIsComparedWhole() = test {
        repeat(3) { phone.sms(asha, "text $it", NOW - it * MIN) }
        phone.refuses = { _, columns, _ -> columns.any { "COUNT(" in it } }
        assertTrue(data.syncer.sync())
        phone.sms(asha, "one more", NOW)
        assertTrue(data.syncer.sync(onlyIfChanged = true))
        assertEquals(4, total())
        phone.db.execSQL("DELETE FROM sms WHERE _id > 1")
        assertTrue(data.syncer.sync(onlyIfChanged = true))
        assertEquals(1, total())
    }

    // ---- What the second review found in the repairs. The number after "r4" is the finding there.

    /** A phone without room for a new file: the database cannot be opened at all. */
    private fun noDatabase() = context.getDatabasePath(dbName).also { assertTrue(it.mkdirs()) }

    @Test fun r4_10_theListenerSurvivesADatabaseThatCannotBeOpened() = test {
        val blocked = noDatabase()
        data.syncer.pause = 300
        phone.sms(asha, "hi", NOW - MIN)
        data.start()
        until("a try") { data.index.value.failed }
        until("the first read is planned") { androidx.work.WorkManager.getInstance(context).getWorkInfosForUniqueWork("import").get().isNotEmpty() }
        assertTrue(blocked.delete())
        until("the first read") { runCatching { total() }.getOrNull() == 1 }
        change("content://sms/" + phone.sms(ravi, "later", NOW))
        until("the next message") { total() == 2 }
        until("all is well") { !data.index.value.failed }
    }

    @Test fun r4_10_theImportWorkerTriesAgainWhenTheDatabaseCannotBeOpened() = test {
        own()
        phone.sms(asha, "hi", NOW - MIN)
        val blocked = noDatabase()
        assertEquals(Result.retry(), TestListenableWorkerBuilder<ImportWorker>(context).build().doWork())
        assertTrue(data.index.value.failed)
        assertTrue(blocked.delete())
        assertEquals(Result.success(), TestListenableWorkerBuilder<ImportWorker>(context).build().doWork())
        assertEquals(1, total())
    }

    // ---- 8

    /** Android does not answer when it is asked for the messages of one chat. */
    private fun noThreads() { phone.refuses = { _, _, where -> "thread_id IN" in where } }
    private suspend fun longChat() { repeat(400) { phone.sms(asha, "text $it", NOW - it * MIN) }; phone.sms(ravi, "stays", NOW - DAY) }
    private suspend fun allDeleted() {
        until("the rest is deleted too") { inbox().map { it.title } == listOf(ravi) }
        assertEquals("400", rows("SELECT COUNT(*) FROM message WHERE binned = 1").single())
        until("and read") { phone.count("read = 0 AND address = '$asha'") == 0 }
    }

    @Test fun r4_08_aChatThatWasDeletedInPartIsGoneWholeInTheEnd() = test {
        longChat()
        val stop = holdFirstRead()
        during(stop, { data.syncer.sync() }) {
            noThreads()
            data.conversations.apply(setOf(chat(asha).id), ConversationAction.DELETE)
            phone.refuses = null
            data.undo.dismiss(data.undo.pending.value!!.id)
        }
        allDeleted()
        phone.sms(asha, "a new one", NOW + MIN)
        data.syncer.sync()
        assertEquals(listOf("a new one"), bodies(chat(asha)))
    }

    @Test fun r4_08_alsoWhenTheRestComesInTheNextProcess() = test {
        longChat()
        val stop = holdFirstRead()
        during(stop, { assertFalse(data.syncer.sync()) }) {
            phone.refuses = { _, _, _ -> true }
            data.conversations.apply(setOf(chat(asha).id), ConversationAction.DELETE)
        }
        restart()
        phone.beforeRead = null
        phone.refuses = null
        assertTrue(data.syncer.sync(onlyIfChanged = true))
        allDeleted()
    }

    @Test fun r4_08_alsoWhenAndroidDidNotSayWhoIsInWhichThread() = test {
        longChat()
        phone.refuses = { uri, _, _ -> uri.authority == "mms-sms" }
        val stop = holdFirstRead()
        during(stop, { data.syncer.sync() }) {
            data.conversations.apply(setOf(chat(asha).id), ConversationAction.DELETE)
            data.undo.dismiss(data.undo.pending.value!!.id)
        }
        allDeleted()
    }

    @Test fun r4_08_alsoWhenThePicturesOfTheChatComeLater() = test {
        phone.sms(asha, "hi", NOW - MIN)
        phone.sms(ravi, "stays", NOW - DAY)
        phone.mms(asha, "a picture", NOW / 1000 - 600, phone.thread(asha))
        phone.mmsBroken = true
        assertFalse(data.syncer.sync())
        data.conversations.apply(setOf(chat(asha).id), ConversationAction.DELETE)
        data.undo.dismiss(data.undo.pending.value!!.id)
        phone.mmsBroken = false
        assertTrue(data.syncer.sync())
        until("the picture is deleted too") { rows("SELECT COUNT(*) FROM message WHERE binned = 1").single() == "2" }
        assertEquals(listOf(ravi), inbox().map { it.title })
    }

    @Test fun r4_08_undoBringsTheWholeChatBack() = test {
        longChat()
        val stop = holdFirstRead()
        during(stop, { data.syncer.sync() }) {
            noThreads()
            data.conversations.apply(setOf(chat(asha).id), ConversationAction.DELETE)
            phone.refuses = null
        }
        data.undo.undo(data.undo.pending.value!!.id)
        delay(700)
        assertEquals(400, texts(chat(asha)).size)
        assertEquals(400, chat(asha).unreadCount)
        restart()
        data.syncer.sync()
        delay(700)
        assertEquals(400, chat(asha).unreadCount)
    }

    @Test fun r4_08_aChatThatWasReadInPartIsReadInTheEnd() = test {
        longChat()
        val stop = holdFirstRead()
        during(stop, { data.syncer.sync() }) {
            noThreads()
            data.conversations.markRead(chat(asha).id)
            phone.refuses = null
        }
        until("the rest is read too") { chat(asha).unreadCount == 0 && phone.count("read = 0") == 1 }
        assertEquals(1, chat(ravi).unreadCount)
    }

    // ---- 7

    /** One of the older messages goes before its text is read, and comes back when the first read is over. */
    private suspend fun awayAndBack(between: () -> Unit) {
        val id = (0 until 600).map { phone.sms(asha, "text $it", NOW - it * MIN) }[100]
        var reads = 0
        phone.beforeRead = { if (++reads == 2) { phone.db.execSQL("CREATE TABLE away AS SELECT * FROM sms WHERE _id = $id"); phone.remove(id) } }
        assertTrue(data.syncer.sync())
        phone.beforeRead = null
        assertEquals(599, total())
        between()
        phone.db.execSQL("INSERT INTO sms SELECT * FROM away")
        assertTrue(data.syncer.sync(onlyIfChanged = true))
        assertEquals(600, total())
        phone.lists = 0
        assertTrue(data.syncer.sync(onlyIfChanged = true))
        assertEquals(0, phone.lists, "and then all is equal")
    }

    @Test fun r4_07_aMessageThatWasAwayDuringTheFirstReadIsNotLost() = test { awayAndBack {} }
    @Test fun r4_07_alsoNotForTheNextProcess() = test { awayAndBack(::restart) }

    // ---- 5

    @Test fun r4_05_theSameWordsFromTheOtherSimAreAnotherMessage() = test {
        phone.sms(asha, "hi", NOW - DAY)
        val id = phone.sms(asha, "OK", NOW - 5 * MIN, incoming = false, sim = 1)
        data.syncer.sync()
        data.messages.apply(setOf(texts(chat(asha)).first { it.body == "OK" }.id), MessageAction.DELETE)
        phone.remove(id)
        assertEquals(id, phone.sms(asha, "OK", NOW - MIN, incoming = false, sim = 2))
        data.syncer.sync()
        assertEquals(listOf("2|0"), rows("SELECT sim, binned FROM message WHERE body = 'OK'"))
        later(40 * DAY)
        data.cleanUp.purge()
        assertEquals(1, phone.count("body = 'OK'"))
    }

    @Test fun r4_05_theSameWordsInAnotherThreadAreAnotherMessage() = test {
        val id = phone.sms(asha, "OK", NOW - 5 * MIN, incoming = false)
        data.syncer.sync()
        data.messages.apply(setOf(texts(chat(asha)).single().id), MessageAction.STAR)
        phone.remove(id)
        assertEquals(id, phone.sms(asha, "OK", NOW - MIN, incoming = false, thread = phone.thread(asha, ravi)))
        data.syncer.sync()
        assertEquals(listOf(2), inbox().map { it.participants.size })
        assertEquals(listOf("0"), rows("SELECT starred FROM message"))
    }

    // ---- 6

    @Test fun r4_06_aReusedThreadOfOneFormerMemberIsNotTheOldGroup() = test {
        val group = phone.thread(asha, ravi)
        phone.mms(asha, "to both", NOW / 1000 - 600, group)
        data.syncer.sync()
        assertEquals(2, inbox().single().participants.size)
        for (table in listOf("sms", "mms", "threads", "canonical")) phone.db.execSQL("DELETE FROM $table")
        assertEquals(group, phone.thread(asha))
        val arrived = data.arrival(Ref(Source.SMS, phone.sms(asha, "only for you", NOW)))!!
        assertEquals(asha, arrived.conversation.title)
        assertEquals(listOf(asha), data.recipients(arrived.conversation.id))
        data.syncer.sync()
        assertEquals(listOf(asha), inbox().map { it.title })
    }

    @Test fun r4_06_alsoWhenTheComparisonFindsIt() = test {
        val group = phone.thread(asha, ravi)
        phone.mms(asha, "to both", NOW / 1000 - 600, group)
        data.syncer.sync()
        for (table in listOf("sms", "mms", "threads", "canonical")) phone.db.execSQL("DELETE FROM $table")
        assertEquals(group, phone.thread(asha))
        phone.sms(asha, "only for you", NOW)
        data.syncer.sync()
        assertEquals(listOf(asha), inbox().map { it.title })
        assertEquals(listOf("only for you"), bodies(chat(asha)))
    }

    @Test fun r4_06_whatIsHereMovesWhenItsThreadBelongsToOthers() = test {
        val group = phone.thread(asha, ravi)
        phone.mms(asha, "still here", NOW / 1000 - 600, group)
        data.syncer.sync()
        assertEquals(2, inbox().single().participants.size)
        for (table in listOf("threads", "canonical")) phone.db.execSQL("DELETE FROM $table")
        assertEquals(group, phone.thread(asha))
        data.arrival(Ref(Source.SMS, phone.sms(asha, "new", NOW)))
        until("the old one moves") { inbox().map { it.title } == listOf(asha) }
        assertEquals(listOf("new", "still here"), bodies(chat(asha)))
    }

    @Test fun r4_06_aListWithoutNumbersChangesNoGroup() = test {
        val group = phone.thread(asha, ravi)
        phone.mms(asha, "to both", NOW / 1000 - 600, group)
        data.syncer.sync()
        phone.db.execSQL("DELETE FROM canonical")
        data.arrival(Ref(Source.MMS, phone.mms(ravi, "more", NOW / 1000, group)))
        data.syncer.sync()
        assertEquals(listOf(2), inbox().map { it.participants.size })
        assertEquals(listOf("more", "to both"), bodies(inbox().single()))
    }

    // ---- 11

    @Test fun r4_11_otherUnreadMessagesWithTheSameSumOfIds() = test {
        val ids = listOf(1, 2, 2, 1).mapIndexed { i, sim -> phone.sms(asha, "text $i", NOW - i * MIN, sim = sim, read = sim == 2) }
        assertEquals(ids[0] + ids[3], ids[1] + ids[2])
        data.syncer.sync()
        close()
        phone.db.execSQL("UPDATE sms SET read = 1 - read")
        start()
        assertTrue(data.syncer.sync(onlyIfChanged = true))
        assertEquals(listOf("1|1", "2|0", "2|0", "1|1"), rows("SELECT sim, read FROM message ORDER BY providerId"))
        assertEquals(listOf("2|2"), rows("SELECT sim, unread FROM conversation WHERE sim > 0 AND unread > 0"))
    }

    // ---- 13

    /** An engine that reads the messages of a saved contact in another way. */
    private fun trusting() = object : com.dhananjaytech.messages.intel.SmsIntel by intel {
        override fun analyze(input: com.dhananjaytech.messages.intel.SmsInput) = intel.analyze(input).let { if (input.isSavedContact) it.copy(kind = MessageKind.SERVICE) else it }
    }
    private fun people() = FakeContacts.install().also { org.robolectric.Shadows.shadowOf(context as android.app.Application).grantPermissions(android.Manifest.permission.READ_CONTACTS) }

    @Test fun r4_13_aContactThatIsRemovedWhileItsMessagesAreReadAgain() = test {
        val people = people()
        close(); start(trusting())
        phone.sms(asha, "hello", NOW - MIN)
        data.syncer.sync()
        val stop = Stop()
        intel.facts = { stop.here(); null }
        people.people[asha] = "Asha"
        coroutineScope {
            val saved = async(Dispatchers.IO) { data.syncer.refreshContacts() }
            withTimeout(20_000) { stop.reached.await() }
            people.people.clear()
            val removed = async(Dispatchers.IO) { data.syncer.refreshContacts() }
            until("no contact") { rows("SELECT COUNT(*) FROM contact") == listOf("0") }
            stop.go.complete(Unit)
            saved.await(); removed.await()
        }
        assertEquals(listOf("PERSONAL|1"), rows("SELECT kind, engine FROM message"))
    }

    @Test fun r4_13_aContactThatIsSavedOnlyWhileANewMessageIsRead() = test {
        val people = people()
        close(); start(trusting())
        data.syncer.sync()
        phone.sms(ravi, "first", NOW)
        phone.sms(asha, "second", NOW - MIN)
        val one = Stop()
        val two = Stop()
        intel.facts = { if (it == "first") one.here() else if (it == "second") two.here(); null }
        coroutineScope {
            val sync = async(Dispatchers.IO) { data.syncer.sync() }
            withTimeout(20_000) { one.reached.await() }
            people.people[asha] = "Asha"
            val saved = async(Dispatchers.IO) { data.syncer.refreshContacts() }
            until("the contact") { rows("SELECT COUNT(*) FROM contact") == listOf("1") }
            one.go.complete(Unit)
            withTimeout(20_000) { two.reached.await() }
            people.people.clear()
            val removed = async(Dispatchers.IO) { data.syncer.refreshContacts() }
            until("no contact") { rows("SELECT COUNT(*) FROM contact") == listOf("0") }
            two.go.complete(Unit)
            sync.await(); saved.await(); removed.await()
        }
        assertEquals(listOf("PERSONAL|1", "PERSONAL|1"), rows("SELECT kind, engine FROM message"))
    }

    // ---- 9

    /** Android gives the shown one of two copies another time. Returns its id. */
    private suspend fun shownCopyMoves(): Long {
        twoCopies()
        data.syncer.sync()
        val shown = rows("SELECT providerId FROM message WHERE conversation NOT LIKE '~%'").single().toLong()
        phone.db.execSQL("UPDATE sms SET date = date + 1 WHERE _id = $shown")
        data.syncer.sync()
        assertEquals(1, texts(inbox().single()).size)
        return shown
    }

    @Test fun r4_09_whenTheShownCopyHadAnotherTimeTheOtherIsStillFound() = test {
        phone.remove(shownCopyMoves())
        data.syncer.sync()
        assertEquals(1, total())
        assertEquals("party at 8", texts(inbox().single()).single().body)
    }

    @Test fun r4_09_aCopyWithAnotherTimeIsDeletedWithTheShownOne() = test {
        shownCopyMoves()
        data.messages.apply(setOf(texts(inbox().single()).single().id), MessageAction.DELETE)
        assertEquals(listOf("1", "1"), rows("SELECT binned FROM message"))
        later(40 * DAY)
        data.cleanUp.purge()
        assertEquals(0, total())
        assertEquals(0, phone.count())
    }
}
