package com.dhananjaytech.messages.data

import com.dhananjaytech.messages.data.db.Source
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationKind
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.IndexPhase
import com.dhananjaytech.messages.model.MessageAction
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withTimeout
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ImportTest : DataTest() {

    @Test fun firstImportReadsEverythingOnceAndNewestFirst() = test {
        repeat(1_000) { i -> phone.sms(if (i % 3 == 0) "VM-HDFCBK-T" else "+9198765${(10_000 + i % 40)}", "hello $i", NOW - i * MIN) }
        var seenDuringImport = 0
        phone.beforeRead = { if (phone.queries > 6 && seenDuringImport == 0) seenDuringImport = kotlinx.coroutines.runBlocking { total() } }
        assertTrue(data.syncer.sync())
        assertEquals(1_000, total())
        assertTrue(seenDuringImport in 1..999, "a part must be usable before the end: $seenDuringImport")
        assertEquals("hello 0", inbox().first().last!!.body)
        assertEquals(IndexPhase.IDLE, data.index.value.phase)
        data.syncer.sync()
        assertEquals(1_000, total())
    }

    @Test fun importContinuesAfterTheProcessDies() = test {
        repeat(900) { phone.sms("+919876500001", "text $it", NOW - it * MIN) }
        var reads = 0
        phone.beforeRead = { if (++reads == 2) phone.answersNull = true }
        runCatching { data.syncer.sync() }
        val before = total()
        assertTrue(before in 1..899)
        phone.beforeRead = null
        phone.answersNull = false
        restart()
        data.syncer.sync()
        assertEquals(900, total())
        assertEquals(900, data.conversations.conversation(inbox().single().id).first()!!.unreadCount)
    }

    @Test fun changesOfAnotherAppAreFound() = test {
        val a = phone.sms("+919876500001", "one", NOW - 3 * MIN)
        phone.sms("+919876500001", "two", NOW - 2 * MIN)
        data.syncer.sync()
        assertEquals(2, inbox().single().unreadCount)
        phone.db.execSQL("UPDATE sms SET read = 1")
        phone.remove(a)
        phone.sms("+919876500001", "three", NOW - MIN)
        data.syncer.sync()
        val chat = inbox().single()
        assertEquals(listOf("three", "two"), bodies(chat))
        assertEquals(1, chat.unreadCount)
    }

    @Test fun reusedIdIsANewMessage() = test {
        phone.sms("+919876500001", "old", NOW - 5 * MIN)
        val id = phone.sms("+919876500002", "deleted later", NOW - 4 * MIN)
        data.syncer.sync()
        val old = chat("+919876500002").last!!
        data.messages.apply(setOf(old.id), MessageAction.STAR)
        phone.remove(id)
        assertEquals(id, phone.sms("VM-HDFCBK-S", "OTP 123456", NOW - MIN))
        data.syncer.sync()
        assertEquals(2, total())
        val new = chat("HDFC Bank").last!!
        assertEquals("OTP 123456", new.body)
        assertFalse(new.starred)
        assertFalse(inbox().any { it.title == "+919876500002" })
    }

    @Test fun reusedIdOfASentMessageIsANewMessageButALaterSendTimeIsNot() = test {
        val id = phone.sms("+919876500001", "sent", NOW - 5 * MIN, incoming = false)
        data.syncer.sync()
        phone.db.execSQL("UPDATE sms SET date = ${NOW - 4 * MIN}")
        data.syncer.sync()
        assertEquals(NOW - 4 * MIN, inbox().single().last!!.at)
        phone.remove(id)
        assertEquals(id, phone.sms("+919876500001", "another", NOW - 3 * MIN, incoming = false))
        data.syncer.sync()
        assertEquals(listOf("another"), bodies(inbox().single()))
    }

    @Test fun eraseNeverRemovesTheMessageThatTookTheId() = test {
        val id = phone.sms("+919876500001", "old", NOW - 5 * MIN)
        data.syncer.sync()
        data.conversations.apply(setOf(inbox().single().id), ConversationAction.DELETE)
        phone.remove(id)
        assertEquals(id, phone.sms("+919876500009", "important", NOW))
        clock.time += 31 * DAY
        data.cleanUp.purge()
        assertEquals(1, phone.count("body = 'important'"))
        data.syncer.sync()
        assertEquals("important", inbox().single().last!!.body)
    }

    /** "Delete" on a notification that was there before the first import came to its message. */
    @Test fun deletedBeforeTheImportStaysInTheBin() = test {
        val id = phone.sms("+919000000001", "dinner?", NOW - MIN)
        val arrived = data.arrival(Ref(Source.SMS, id))!!
        data.messages.apply(setOf(arrived.message.id), MessageAction.DELETE)
        data.syncer.sync()
        assertEquals(emptyList(), inbox())
        assertEquals(NOW, data.messages.message(arrived.message.id).first()?.binnedAt)
    }

    @Test fun marksFollowAMessageToItsNewId() = test {
        phone.sms("+919876500001", "keep me", NOW - 5 * MIN)
        phone.sms("+919876500001", "other", NOW - 4 * MIN)
        data.syncer.sync()
        val star = texts(inbox().single()).first { it.body == "keep me" }
        data.messages.apply(setOf(star.id), MessageAction.STAR)
        // A backup tool wiped and restored Android's store: same messages, other ids.
        phone.db.execSQL("DELETE FROM sms")
        phone.sms("+919876500001", "other", NOW - 4 * MIN)
        repeat(3) { phone.sms("+919876500001", "new $it", NOW - it) }
        phone.sms("+919876500001", "keep me", NOW - 5 * MIN)
        data.syncer.sync()
        assertEquals(5, total())
        assertEquals(listOf("keep me"), data.messages.starred().all().map { it.body })
        assertNotEquals(star.id, data.messages.starred().all().single().id)
    }

    @Test fun losingTheRoleKeepsTheIndexAndGettingItBackCatchesUp() = test {
        phone.sms("+919876500001", "one", NOW - 3 * MIN)
        data.syncer.sync()
        data.conversations.apply(setOf(inbox().single().id), ConversationAction.PIN)
        access.default = false
        assertFalse(data.syncer.sync())
        assertEquals(1, total())
        phone.db.execSQL("DELETE FROM sms")
        phone.sms("+919876500002", "while away", NOW - MIN)
        access.default = true
        assertTrue(data.syncer.sync())
        assertEquals(listOf("while away"), inbox().map { it.last!!.body })
    }

    @Test fun noAnswerFromAndroidIsNotAnEmptyStore() = test {
        phone.sms("+919876500001", "one", NOW)
        data.syncer.sync()
        phone.answersNull = true
        assertFalse(data.syncer.sync())
        assertEquals(1, total())
    }

    @Test fun rebuildKeepsPinsAndStars() = test {
        phone.sms("+919876500001", "one", NOW - 3 * MIN)
        phone.sms("+919876500002", "two", NOW - 2 * MIN)
        data.syncer.sync()
        val chat = chat("+919876500001")
        data.conversations.apply(setOf(chat.id), ConversationAction.PIN)
        data.messages.apply(setOf(chat.last!!.id), MessageAction.STAR)
        data.rebuildIndex()
        assertEquals(2, total())
        assertTrue(chat("+919876500001").pinned)
        assertEquals(chat.last!!.id, data.messages.starred().all().single().id)
        assertEquals(1, data.search.search(com.dhananjaytech.messages.model.SearchQuery("one")).all().size)
    }

    @Test fun aNewEngineReadsEverythingAgain() = test {
        phone.sms("VM-HDFCBK-S", "OTP 123456", NOW)
        data.syncer.sync()
        intel.version = 2
        restart()
        data.syncer.sync()
        assertEquals(2, inbox().single().last!!.insight!!.engineVersion)
    }

    @Test fun oneMessageGoesInDuringALongImport() = test {
        repeat(400) { phone.sms("+919876500001", "text $it", NOW - DAY - it * MIN) }
        val reached = CompletableDeferred<Unit>()
        val go = CompletableDeferred<Unit>()
        var reads = 0
        phone.beforeRead = { if (++reads == 2) { reached.complete(Unit); kotlinx.coroutines.runBlocking { go.await() } } }
        coroutineScope {
            val import = async(Dispatchers.IO) { data.syncer.sync() }
            withTimeout(20_000) { reached.await() }
            val id = phone.sms("VM-HDFCBK-S", "OTP 445566", NOW)
            val arrived = withTimeout(5_000) { data.arrival(Ref(Source.SMS, id)) }
            assertEquals("OTP 445566", arrived!!.message.body)
            assertEquals(CategoryId.OTP, arrived.conversation.category)
            assertEquals(arrived.message, data.arrival(Ref(Source.SMS, id))!!.message)
            go.complete(Unit)
            import.await()
        }
        assertEquals(401, total())
    }

    @Test fun groupChatAndPictures() = test {
        val group = phone.thread("+919876500001", "+919876500002")
        phone.mms("+919876500001", "look at this", NOW / 1000 - 60, group)
        phone.mms("+919876500002", "nice", NOW / 1000, group, picture = false)
        phone.sms("+919876500001", "only to you", NOW - DAY)
        data.syncer.sync()
        val chats = inbox()
        assertEquals(2, chats.size)
        val chat = chats.first { it.kind == ConversationKind.GROUP }
        assertEquals(setOf("+919876500001", "+919876500002"), chat.participants.map { it.address }.toSet())
        val messages = texts(chat)
        assertEquals(listOf("nice", "look at this"), messages.map { it.body })
        assertEquals("image/jpeg", messages[1].parts.single().mime)
        assertEquals("+919876500001", messages[1].address)
    }

    @Test fun oneTextToAGroupAsSingleSmsIsOneBubble() = test {
        val group = phone.thread("+919876500001", "+919876500002")
        phone.sms("+919876500001", "party at 8", NOW, incoming = false, thread = group)
        phone.sms("+919876500002", "party at 8", NOW, incoming = false, thread = group)
        data.syncer.sync()
        assertEquals(1, inbox().size)
        assertEquals(1, texts(inbox().single()).size)
        data.syncer.sync()
        assertEquals(1, texts(inbox().single()).size)
    }

    @Test fun anOutboxMessageKeepsItsIdUntilItIsDelivered() = test {
        phone.sms("+919876500001", "hi", NOW - MIN)
        data.syncer.sync()
        val chat = inbox().single()
        outbox[7] = OutboxMessage(7, chat.id, "+919876500001", "answer", NOW, NOW + 5_000, DeliveryState.HELD)
        data.changed(Ref(Source.OUTBOX, 7))
        val id = data.messageId(Ref(Source.OUTBOX, 7))
        assertEquals(DeliveryState.HELD, data.messages.message(id).first()!!.state)
        val stored = phone.sms("+919876500001", "answer", NOW, incoming = false)
        // The observer is faster than telephony's own call.
        data.syncer.syncIds(Source.SMS, listOf(stored))
        data.changed(Ref(Source.SMS, stored), was = Ref(Source.OUTBOX, 7))
        outbox.clear()
        assertEquals(DeliveryState.SENT, data.messages.message(id).first()!!.state)
        assertEquals(listOf("answer", "hi"), bodies(inbox().single()))
        assertEquals(Ref(Source.SMS, stored), data.place(id))
        phone.db.execSQL("UPDATE sms SET status = 0 WHERE _id = $stored")
        data.syncer.sync()
        assertEquals(DeliveryState.DELIVERED, data.messages.message(id).first()!!.state)
        assertEquals(2, total())
    }

    @Test fun aMessageThatGoesOutAtOnceCountsAsSending() = test {
        phone.sms("+919000000011", "stuck for ever", NOW - DAY, type = 4)
        data.syncer.sync()
        assertFalse(data.messages.isSending().first())
        val stored = phone.sms("+919000000011", "goes out now", NOW, type = 4)
        data.changed(Ref(Source.SMS, stored))
        phone.sms("+919000000011", "a newer one", NOW + 1_000)
        data.syncer.sync()
        assertTrue(data.messages.isSending().first())
        phone.db.execSQL("UPDATE sms SET type = 2 WHERE _id = $stored")
        data.changed(Ref(Source.SMS, stored))
        assertFalse(data.messages.isSending().first())
    }

    @Test fun aMessageThatStaysOnItsWayHoldsNobodyUpForLong() = test {
        phone.sms("+919000000011", "stuck for ever", NOW, type = 4)
        data.syncer.sync()
        data.messages.lookAgain = 20
        // Somebody asks once and waits, as the prompt for an update does.
        val answers = data.messages.isSending().onEach { if (it) clock.time = NOW + 11 * MIN }
        assertEquals(listOf(true, false), withTimeout(10_000) { answers.take(2).toList() })
    }

    @Test fun aCancelledOutboxMessageDisappears() = test {
        val chat = data.conversations.findOrCreate(listOf("98765 00001"))
        assertEquals("98765 00001", data.conversations.conversation(chat).first()!!.title)
        outbox[1] = OutboxMessage(1, chat, "98765 00001", "later", NOW, NOW + DAY, DeliveryState.SCHEDULED)
        data.changed(Ref(Source.OUTBOX, 1))
        assertEquals("later", inbox().single().last!!.body)
        outbox.clear()
        data.changed(Ref(Source.OUTBOX, 1))
        assertEquals(0, inbox().size)
        assertNotNull(data.conversations.conversation(chat).first())
        assertNull(data.messages.message(data.messageId(Ref(Source.OUTBOX, 1))).first())
    }

    @Test fun theObserverNoticesANewMessage() = test {
        data.start()
        withTimeout(20_000) { while (data.db.user().meta("imported") == null) delay(50) }
        val values = android.content.ContentValues().apply { put("address", "+919876500001"); put("body", "ping"); put("date", NOW); put("type", 1); put("thread_id", phone.thread("+919876500001")) }
        context.contentResolver.insert(android.net.Uri.parse("content://sms"), values)
        withTimeout(20_000) { while (total() == 0) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); delay(50) } }
        assertEquals("ping", inbox().single().last!!.body)
    }

    /** The rows of the chat list say what the messages say. */
    private suspend fun checkCounts(people: Int) {
        val chats = inbox()
        assertEquals(people, chats.size)
        for (c in chats) {
            val all = data.messages.paged(c.id).all()
            assertEquals(all.count { !it.read }, c.unreadCount, c.title)
            assertEquals(all.first().id, c.last!!.id, c.title)
        }
        val totals = data.db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM conversation c WHERE c.sim = -2 AND c.total != (SELECT COUNT(*) FROM message m WHERE m.conversation = c.id AND m.binned = c.binned)")
        assertEquals(0, totals.use { it.moveToFirst(); it.getInt(0) })
    }

    private fun manyMessages() = repeat(2_600) { i -> phone.sms("+9198765000" + (if (i % 3 == 0) 10 else 11 + i % 17), "text $i", NOW - i * MIN, read = i % 5 == 0, incoming = i % 7 != 0) }

    @Test fun aLongReadEndsWithTheRightNumbers() = test {
        manyMessages()
        data.syncer.sync()
        assertEquals(2_600, total())
        checkCounts(18)
        assertNull(data.db.user().meta("behind"))
    }

    @Test fun aLongReadThatStopsLeavesTheRightNumbers() = test {
        manyMessages()
        var reads = 0
        phone.beforeRead = { if (++reads == 4) phone.answersNull = true }
        assertEquals(false, data.syncer.sync())
        assertTrue(total() in 500..2_599, "${total()}")
        checkCounts(18)
    }

    @Test fun aDeadProcessLeavesNoChatBehind() = test {
        manyMessages()
        data.syncer.sync()
        // As the process left it: messages stored, and some chats not counted.
        data.db.openHelper.writableDatabase.apply {
            execSQL("UPDATE conversation SET total = 1, unread = 0 WHERE id LIKE '%1'")
            execSQL("INSERT INTO meta VALUES('behind', '1')")
        }
        restart()
        data.syncer.sync()
        checkCounts(18)
    }

    @Test fun messagesWithoutAThreadDoNotAskForAllThreadsEachTime() = test {
        repeat(300) { phone.sms("+919876500001", "text $it", NOW - it * MIN, thread = 900 + it.toLong()) }
        data.syncer.sync()
        assertEquals(300, total())
        assertTrue(phone.queries < 40, "${phone.queries} questions to Android's store")
    }

    /** Screens read again after every signal, and making the row of a chat reads all its messages. */
    @Test fun aLongReadChangesTheListsFewTimes() = test {
        manyMessages()
        val signals = java.util.concurrent.atomic.AtomicInteger()
        data.db.invalidationTracker.addObserver(object : androidx.room.InvalidationTracker.Observer("message") {
            override fun onInvalidated(tables: Set<String>) { signals.incrementAndGet() }
        })
        val seen = java.util.concurrent.ConcurrentLinkedQueue<String>()
        statements = seen
        data.syncer.sync()
        statements = null
        kotlinx.coroutines.delay(200)
        assertTrue(signals.get() in 1..12, "${signals.get()} signals for 2,600 messages")
        // 18 chats, and each has two rows: for all SIMs and for its own.
        val rows = seen.count { Regex("^(INSERT.* INTO|UPDATE( OR [A-Z]+)?) `conversation`").containsMatchIn(it) }
        assertTrue(rows in 36..200, "$rows chat rows written")
        assertEquals(0, seen.count { it.startsWith("DELETE FROM") && "conversation" in it }, "nothing is made twice")
    }
}
