package com.dhananjaytech.messages.telephony

import android.app.RemoteInput
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.SendRequest
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.telephony.Phone.Companion.ASHA
import com.dhananjaytech.messages.telephony.db.TelephonyDb
import com.dhananjaytech.messages.telephony.notify.ButtonPress
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A message and its draft end together, also when the page closes or the process is killed in between. */
@RunWith(RobolectricTestRunner::class)
class DraftTest {
    private val phone = Phone()
    private val ports get() = phone.ports
    private val radio get() = phone.radio
    private val composer get() = phone.telephony.composer!!
    private val chat = phone.ports.person(ASHA)
    private val hour = 3_600_000L
    private val draft get() = ports.drafts.value[chat.id]

    @After fun stop() = phone.stop()

    private fun written(body: String) { ports.drafts.value += chat.id to Draft(body) }
    private fun delaySeconds(seconds: Int) { ports.settingsState.value = ports.settingsState.value.let { it.copy(sending = it.sending.copy(delaySeconds = seconds)) } }
    private fun request(body: String = "On my way", at: Long? = null) = SendRequest(chat.id, body, SimId(1), sendAt = at)
    private fun waiting() = phone.telephony.outbox.waitingOrRefused()

    /** The page asks for [work] and closes while the message is on its way through the outbox. */
    private fun closing(work: suspend () -> Unit) {
        val inside = CompletableDeferred<Unit>()
        val goOn = CompletableDeferred<Unit>()
        ports.hearing = { inside.complete(Unit); goOn.await() }
        runBlocking {
            val page: Job = CoroutineScope(Dispatchers.IO).launch { work() }
            inside.await()
            page.cancelAndJoin()
            ports.hearing = {}
            goOn.complete(Unit)
        }
    }

    /** The process is killed in [work]; then the app starts again. */
    private fun killed(work: suspend () -> Unit) {
        phone.launch(work)
        phone.awaitKill()
        ports.beforeDraft = {}; ports.afterDraft = {}
        phone.start()
    }

    @Test fun `a text from New message - the older draft of the chat stays, and Undo gives both`() {
        delaySeconds(5)
        written("Half a sentence")
        val id = runBlocking { composer.send(request("Dinner on Sunday?").copy(fromDraft = false)) }
        assertEquals("Half a sentence", draft?.body)
        phone.start()
        runBlocking { composer.draft(chat.id).first() }
        assertEquals("Half a sentence", draft?.body, "also after a restart")
        runBlocking { composer.cancel(id) }
        assertEquals("Dinner on Sunday?\nHalf a sentence", draft?.body)
    }

    // ---- The page closes

    @Test fun `the page closes after Send - no draft stays, and Undo is there`() {
        delaySeconds(5)
        written("On my way")
        closing { composer.send(request()) }
        eventually("no draft") { draft == null }
        eventually("Undo") { ports.undo != null }
        runBlocking { ports.undo!!.invoke() }
        assertEquals("On my way", draft!!.body)
        assertTrue(waiting().isEmpty())
    }

    @Test fun `the page closes after Send without a delay`() {
        written("On my way")
        closing { composer.send(request()) }
        eventually("no draft") { draft == null }
        assertEquals(1, radio.sent.size)
    }

    @Test fun `the page closes, and Send comes a second time at once`() {
        closing { composer.send(request()) }
        runBlocking { composer.send(request()) }
        assertEquals(1, radio.sent.size)
    }

    @Test fun `the page closes after a scheduled message was cancelled - its text is in the chat`() {
        val id = runBlocking { composer.send(request("Happy birthday", at = phone.time + hour)) }
        closing { composer.cancel(id) }
        eventually("the text is back") { draft?.body == "Happy birthday" }
        assertTrue(waiting().isEmpty())
    }

    @Test fun `words typed while the message goes out are kept`() {
        written("On my way")
        val inside = CompletableDeferred<Unit>()
        val goOn = CompletableDeferred<Unit>()
        ports.hearing = { inside.complete(Unit); goOn.await() }
        runBlocking {
            val sending = launch(Dispatchers.IO) { composer.send(request()) }
            inside.await()
            composer.saveDraft(chat.id, Draft("Shall I bring"))
            ports.hearing = {}; goOn.complete(Unit)
            sending.join()
        }
        assertEquals("Shall I bring", draft?.body)
    }

    // ---- The process is killed

    @Test fun `killed after Send, before the draft went - it does not come back`() {
        for (at in listOf(null, phone.time + hour)) {
            written("On my way")
            ports.beforeDraft = { phone.kill() }
            killed { composer.send(request(at = at)) }
            assertNotNull(draft, "the kill came in between")
            assertNull(runBlocking { composer.draft(chat.id).first() }, "the chat opens without it")
            assertNull(draft)
        }
        runBlocking { phone.telephony.outbox.tick() }
        assertEquals(1, radio.sent.size, "the other one")
        assertEquals(1, waiting().size, "the scheduled one waits")
    }

    @Test fun `killed after Send - the draft goes at the start, also when nobody opens the chat`() {
        written("On my way")
        ports.beforeDraft = { phone.kill() }
        killed { composer.send(request()) }
        phone.telephony.start()
        eventually("no draft in the inbox") { draft == null }
    }

    @Test fun `killed after Send - a newer draft stays`() {
        written("On my way")
        ports.beforeDraft = { phone.kill() }
        killed { composer.send(request()) }
        runBlocking { composer.saveDraft(chat.id, Draft("Something new")) }
        phone.start()
        assertEquals("Something new", runBlocking { composer.draft(chat.id).first() }?.body)
    }

    @Test fun `killed while a scheduled message is cancelled - the text and the picture come back once`() {
        for (after in listOf(false, true)) {
            ports.drafts.value = emptyMap()
            val picture = phone.picked(byteArrayOf(1, 2, 3), "application/pdf", "ticket.pdf")
            val id = runBlocking { composer.send(request("The ticket", at = phone.time + hour).copy(attachments = listOf(picture))) }
            written("Bye")
            if (after) ports.afterDraft = { phone.kill() } else ports.beforeDraft = { phone.kill() }
            killed { composer.cancel(id) }
            val back = runBlocking { composer.draft(chat.id).first() }
            assertEquals("The ticket\nBye", back?.body, "after = $after")
            assertEquals(1, back!!.attachments.size)
            assertTrue(waiting().isEmpty())
            assertEquals(back, runBlocking { phone.start().composer!!.draft(chat.id).first() }, "not a second time")
        }
    }

    // ---- The draft cannot be written

    @Test fun `the draft cannot be removed - the message is still sent, and nobody says that it failed`() {
        written("On my way")
        ports.beforeDraft = { error("the disk is full") }
        val id: MessageId = runBlocking { composer.send(request()) }
        assertEquals("On my way", phone.telephony.outbox.item(id.value.substringAfter(':').toLong())!!.body)
        assertEquals(1, radio.sent.size)
        ports.beforeDraft = {}
        phone.telephony.start()
        eventually("later") { draft == null }
    }

    @Test fun `a cancelled message keeps its text until the draft can be written`() {
        val id = runBlocking { composer.send(request("Happy birthday", at = phone.time + hour)) }
        ports.beforeDraft = { error("the disk is full") }
        runBlocking { runCatching { composer.cancel(id) } }
        ports.beforeDraft = {}
        assertEquals("Happy birthday", runBlocking { composer.draft(chat.id).first() }?.body)
    }

    // ---- The disk is so full that nothing can be written, or our database cannot even be opened

    private val file get() = phone.app.getDatabasePath(TelephonyDb.FILE)

    /** What a full disk does after the start of the app: `SQLiteDiskIOException` or `SQLiteCantOpenDatabaseException`. */
    private fun <T> closed(work: () -> T): T {
        TelephonyDb.of(phone.app).run { writableDatabase; close() }
        val kept = File(file.path + ".kept")
        listOf("-wal", "-shm").forEach { File(file.path + it).delete() }
        assertTrue(file.renameTo(kept) && file.mkdir())
        try { return work() } finally { file.delete(); kept.renameTo(file) }
    }

    @Test fun `the outbox cannot be opened - Send says that the phone is full, the draft stays, and later it goes once`() {
        written("On my way")
        closed {
            val error = runCatching { runBlocking { composer.send(request()) } }.exceptionOrNull()
            assertTrue(error is java.io.IOException, "the page knows this one as a full phone: $error")
        }
        assertEquals("On my way", draft?.body)
        assertTrue(radio.sent.isEmpty() && phone.store.rows("sms").isEmpty())
        assertEquals("On my way", runBlocking { composer.draft(chat.id).first() }?.body, "it was not sent, so it is offered")
        runBlocking { composer.send(request()) }
        assertEquals(1, radio.sent.size)
        assertNull(draft)
    }

    /** Where the finished picture messages go. A file in the place of the folder refuses every write, as a full disk does. */
    private fun <T> noRoomForPictures(work: () -> T): T {
        val folder = File(phone.app.filesDir, "mms").apply { deleteRecursively(); writeText("") }
        try { return work() } finally { folder.delete() }
    }

    @Test fun `there is no room for the pictures - Send says that the phone is full, and text and pictures stay`() {
        val picture = phone.picked(byteArrayOf(1, 2, 3), "application/pdf", "ticket.pdf")
        val ticket = request("The ticket").copy(attachments = listOf(picture))
        ports.drafts.value += chat.id to Draft("The ticket", listOf(picture))
        val error = noRoomForPictures { runCatching { runBlocking { composer.send(ticket) } }.exceptionOrNull() }
        assertTrue(error is java.io.IOException, "the page knows this one as a full phone: $error")
        assertEquals(Draft("The ticket", listOf(picture)), draft)
        assertTrue(waiting().isEmpty() && radio.mms.isEmpty())
        runBlocking { composer.send(ticket) }
        assertEquals(1, radio.mms.size)
        assertNull(draft)
    }

    @Test fun `a cloud does not give the picture - Send ends, text and picture stay, and what comes late is not sent`() {
        for (opens in listOf(true, false)) {
            val goOn = CountDownLatch(1)
            val closed = CountDownLatch(1)
            val picture = phone.picked(byteArrayOf(1, 2, 3), "application/pdf", "ticket.pdf")
            val slow = object : ByteArrayInputStream(byteArrayOf(1, 2, 3)) {
                override fun read(b: ByteArray, off: Int, len: Int): Int { if (opens) goOn.await(); return super.read(b, off, len) }
                override fun close() = closed.countDown()
            }
            shadowOf(phone.app.contentResolver).registerInputStreamSupplier(Uri.parse(picture.uri)) { if (!opens) goOn.await(); slow }
            val ticket = request("The ticket $opens").copy(attachments = listOf(picture))
            ports.drafts.value += chat.id to Draft(ticket.body, listOf(picture))
            phone.telephony.fitter.patience = 300
            val error = runCatching { runBlocking { composer.send(ticket) } }.exceptionOrNull()
            assertTrue(error != null && error !is java.io.IOException, "not sent, and the phone is not full: $error")
            if (opens) assertTrue(closed.await(5, TimeUnit.SECONDS), "nobody holds the file any more")
            goOn.countDown()
            assertTrue(closed.await(5, TimeUnit.SECONDS))
            Thread.sleep(200)
            assertEquals(Draft(ticket.body, listOf(picture)), draft)
            assertTrue(waiting().isEmpty())
            assertEquals(if (opens) 0 else 1, radio.mms.size)
            phone.telephony.fitter.patience = 60_000
            phone.picked(byteArrayOf(1, 2, 3), "application/pdf", "ticket.pdf")
            runBlocking { composer.send(ticket) }
            assertEquals(if (opens) 1 else 2, radio.mms.size)
            assertNull(draft)
        }
    }

    @Test fun `a picture that cannot be read - nothing is sent, and the draft stays with its picture`() {
        val gone = phone.picked(byteArrayOf(1), "application/pdf", "ticket.pdf").copy(uri = "content://gone.example/1")
        val request = request("The ticket").copy(attachments = listOf(gone))
        val draft = Draft("The ticket", listOf(gone))
        ports.drafts.value += request.conversationId to draft
        assertTrue(runCatching { runBlocking { composer.send(request) } }.isFailure)
        assertTrue(phone.telephony.outbox.waitingOrRefused().isEmpty())
        assertEquals(draft, runBlocking { composer.draft(request.conversationId).first() })
    }

    @Test fun `the disk gets full after the message is in the outbox - no error, or the user sends it twice`() {
        written("On my way")
        phone.store.before = { if (it == "insert sms") throw android.database.sqlite.SQLiteFullException() }
        val db = TelephonyDb.of(phone.app).writableDatabase
        db.execSQL("CREATE TRIGGER full BEFORE UPDATE ON target BEGIN SELECT RAISE(ABORT, 'full'); END")
        val sent = runCatching { runBlocking { composer.send(request()) } }
        assertNull(sent.exceptionOrNull())
        db.execSQL("DROP TRIGGER full")
        phone.store.before = {}
        phone.time += hour
        runBlocking { phone.telephony.outbox.tick() }
        assertEquals(1, phone.telephony.outbox.item(sent.getOrThrow().value.substringAfter(':').toLong())!!.targets.size)
    }

    @Test fun `the draft cannot be removed for long - the sent text is not offered again, also after a restart`() {
        written("On my way")
        ports.beforeDraft = { throw android.database.sqlite.SQLiteFullException() }
        runBlocking { composer.send(request()) }
        assertEquals("On my way", draft?.body, "still on the disk")
        assertNull(runBlocking { composer.draft(chat.id).first() })
        phone.start()
        assertNull(runBlocking { composer.draft(chat.id).first() })
        closed { assertNull(runBlocking { composer.draft(chat.id).first() }, "Android's store knows that it was sent") }
        ports.beforeDraft = {}
        phone.telephony.refresh()
        eventually("removed when there is room again") { draft == null }
        written("On my way")
        assertEquals("On my way", runBlocking { composer.draft(chat.id).first() }?.body, "the same words, written again")
        assertEquals(1, radio.sent.size)
    }

    @Test fun `our database cannot be opened - another text is still offered`() {
        runBlocking { composer.send(request("On my way")) }
        written("Shall I bring")
        phone.start()
        closed { assertEquals("Shall I bring", runBlocking { composer.draft(chat.id).first() }?.body) }
    }

    @Test fun `the draft cannot be read at Send - it goes all the same`() {
        written("On my way")
        ports.readingDraft = { throw android.database.sqlite.SQLiteDiskIOException() }
        runBlocking { composer.send(request("On my way\nAsha K.")) }
        ports.readingDraft = {}
        phone.start()
        assertNull(runBlocking { composer.draft(chat.id).first() })
    }

    @Test fun `an answer in a notification that the full phone cannot keep - its words stay on the screen`() {
        runBlocking { phone.deliver(phone.sms("Dinner at 8?")) }
        val reply = phone.shown.single().notification
        closed {
            val intent = reply.intentOf("Reply")
            RemoteInput.addResultsToIntent(reply.actions.first { it.title.toString() == "Reply" }.remoteInputs, intent, Bundle().apply { putCharSequence(ButtonPress.REPLY_TEXT, "Yes, at 8") })
            phone.app.sendBroadcast(intent)
            eventually("Not sent") { phone.shown.any { "Yes, at 8" in it.notification.text().orEmpty() } }
        }
        assertTrue(radio.sent.isEmpty())
        assertEquals(listOf("Dinner at 8?"), phone.shown.first { it.tag.startsWith("chat:") }.notification.lines())
    }

    // ---- Messages that were not written in the chat

    @Test fun `the answer in a notification and to a call leave the draft alone`() {
        written("Half a sen")
        runBlocking { phone.deliver(phone.sms("Dinner at 8?")) }
        val action = phone.shown.single().notification.actions.first { it.title.toString() == "Reply" }
        val intent = Intent(shadowOf(action.actionIntent).savedIntent)
        RemoteInput.addResultsToIntent(action.remoteInputs, intent, Bundle().apply { putCharSequence(action.remoteInputs[0].resultKey, "Yes") })
        // Killed in the middle: Android or the user may do it again.
        repeat(2) {
            phone.app.sendOrderedBroadcast(intent, null)
            shadowOf(android.os.Looper.getMainLooper()).idle()
            eventually("sent") { radio.sent.size == 1 }
            phone.start()
        }
        runBlocking { phone.telephony.respond(listOf(ASHA), "Call you later", sub = 1) }
        assertEquals(listOf("Yes", "Call you later"), radio.sent.map { it.parts.single() })
        assertEquals("Half a sen", draft?.body)
    }
}
