package com.dhananjaytech.messages.telephony

import android.app.Activity
import android.app.AlarmManager
import android.provider.Telephony.Sms
import android.telephony.SmsManager
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.SendError
import com.dhananjaytech.messages.model.SendRequest
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.settings.ChatOverrides
import com.dhananjaytech.messages.model.settings.NotificationButton
import com.dhananjaytech.messages.telephony.Phone.Companion.ASHA
import com.dhananjaytech.messages.telephony.Phone.Companion.RAVI
import com.dhananjaytech.messages.telephony.alarm.AlarmReceiver
import com.dhananjaytech.messages.telephony.alarm.SystemAlarms
import com.dhananjaytech.messages.telephony.db.TelephonyDb
import com.dhananjaytech.messages.telephony.mms.MmsFiles
import com.dhananjaytech.messages.telephony.notify.Button
import com.dhananjaytech.messages.telephony.notify.ButtonPress
import com.dhananjaytech.messages.telephony.send.Outbox
import com.dhananjaytech.messages.telephony.send.OutboxAlarm
import com.dhananjaytech.messages.telephony.send.OutboxItem
import com.dhananjaytech.messages.telephony.send.OutboxTable
import com.dhananjaytech.messages.telephony.send.Outgoing
import com.dhananjaytech.messages.telephony.send.Phase
import com.dhananjaytech.messages.telephony.send.PhoneState
import com.dhananjaytech.messages.telephony.store.MmsStore
import com.dhananjaytech.messages.telephony.store.SmsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The findings of the review of sending in December 2026. The numbers are those of the review. */
@RunWith(RobolectricTestRunner::class)
class SendingReviewTest {
    private val phone = Phone()
    private val outbox get() = phone.telephony.outbox
    private val composer get() = phone.telephony.composer!!
    private val radio get() = phone.radio
    private val ports get() = phone.ports
    private val store get() = phone.store
    private val db = TelephonyDb.of(phone.app)
    private val table = OutboxTable(db, { phone.time }, { phone.bootCount })
    private val minute = 60_000L
    private val hour = 60 * minute

    @After fun stop() { ShadowAlarmManager.setCanScheduleExactAlarms(true); phone.stop() }

    private fun send(vararg to: String = arrayOf(ASHA), body: String = "On my way", change: (Outgoing) -> Outgoing = { it }): OutboxItem =
        runBlocking { outbox.submit(change(Outgoing(to.toList(), body, 1, ports.person(to[0]).id, asMms = false))) }
    private fun answer(sent: FakeRadio.Sent, code: Int = Activity.RESULT_OK) = runBlocking { outbox.onSmsSent(sent.id, sent.position, 0, sent.attempt, code) }
    private fun tick() = runBlocking { outbox.tick() }
    private fun state(item: OutboxItem) = outbox.item(item.id)?.state
    private fun undoTime(seconds: Int) { ports.settingsState.value = ports.settingsState.value.let { it.copy(sending = it.sending.copy(delaySeconds = seconds)) } }
    private fun failed(id: Long) = runBlocking { phone.telephony.buttons.press(ButtonPress(Button.RETRY, "failed:$id", refs = listOf(StoredRef(Store.OUTBOX, id)))) }

    // ---- 3, 4: nothing goes out a second time without a tap

    @Test fun `4 - waiting for a new try since the last version - not sent, and the user decides`() {
        val item = send()
        db.writableDatabase.execSQL("UPDATE target SET state='PENDING', sent='R', retries=1, due_at=${phone.time + 15_000}")
        phone.time += 16_000
        phone.start(); tick()
        assertEquals(1, radio.sent.size)
        assertEquals(DeliveryState.FAILED to SendError.NO_SERVICE, state(item) to outbox.item(item.id)!!.error)
        assertEquals("Not sent to $ASHA", phone.shown.single().notification.title())
        failed(item.id)
        assertEquals(2, radio.sent.size)
    }

    // ---- 2: the SIM of an answer to a call

    @Test fun `2 - the chat is found late - its own SIM still counts`() = runBlocking {
        ports.settingsState.value = ports.settingsState.value.copy(chats = mapOf(ports.person(ASHA).id to ChatOverrides(simId = SimId(2))))
        ports.finding = { delay(4_000) }
        phone.telephony.respond(listOf(ASHA), "Call later", 1)
        assertEquals(2, radio.sent.single().sub)
    }

    @Test fun `2 - nobody knows the SIM of the chat - not sent, and the user is told`() = runBlocking {
        ports.finding = { error("the index is broken") }
        phone.telephony.respond(listOf(ASHA), "Call later", 1)
        assertTrue(radio.sent.isEmpty())
        assertEquals("Not sent to $ASHA", phone.shown.single().notification.title())
    }

    @Test fun `2 - the settings do not come - not sent, and the user is told`() = runBlocking {
        ports.settingsLate = true
        phone.telephony.respond(listOf(ASHA), "Call later", 1)
        assertTrue(radio.sent.isEmpty())
        assertEquals(1, phone.shown.size)
    }

    // ---- 5: a deleted message

    @Test fun `5 - deleted while the rest of a long list waits - nobody else gets it`() {
        val people = (10..49).map { "+9190000000$it" }
        send(*people.toTypedArray())
        val first = radio.sent.toList()
        store.change("DELETE FROM sms")
        phone.time += minute + 1; tick()
        assertEquals(first.size, radio.sent.size)
        first.forEach(::answer)
        assertTrue(phone.shown.isEmpty(), "the user has deleted it")
        assertNull(phone.alarm(SystemAlarms.OUTBOX))
    }

    @Test fun `5 - Try again for a message in the bin sends nothing, and its notification goes`() {
        val item = send()
        answer(radio.sent[0], SmsManager.RESULT_ERROR_GENERIC_FAILURE)
        assertEquals(1, phone.shown.size)
        val id = ports.messageId(StoredRef(Store.SMS, 1))
        ports.indexed[id] = Message(id, item.conversationId!!, ASHA, "On my way", phone.time, outgoing = true, binnedAt = phone.time)
        failed(item.id)
        assertEquals(1, radio.sent.size)
        assertTrue(phone.shown.isEmpty())
        ports.indexed[id] = ports.indexed[id]!!.copy(binnedAt = null)
        runBlocking { composer.retry(id) }
        assertEquals(2, radio.sent.size, "taken out of the bin")
    }

    // ---- 6: who already got it

    @Test fun `6 - months later nobody knows who missed a text to several people - it goes to none of them`() {
        send(ASHA, RAVI)
        answer(radio.sent[0]); answer(radio.sent[1], SmsManager.RESULT_ERROR_GENERIC_FAILURE)
        phone.time += 61 * 24 * hour; tick()
        val tapped = runCatching { runBlocking { composer.retry(ports.messageId(StoredRef(Store.SMS, 1))) } }
        assertEquals(2, radio.sent.size)
        assertNotNull(tapped.exceptionOrNull(), "the page says that it did not work")
    }

    // ---- 13: Undo

    @Test fun `13 - a slow picture takes nothing of the time for Undo`() = runBlocking {
        undoTime(5)
        val photo = phone.picked(byteArrayOf(1, 2, 3), "application/pdf", "ticket.pdf")
        val opens = phone.telephony.fitter.opens
        phone.telephony.fitter.opens = { uri, stop -> phone.time += 4_000; opens(uri, stop) }
        composer.send(SendRequest(ports.person(ASHA).id, "The ticket", SimId(1), listOf(photo)))
        assertEquals(phone.time + 5_000, outbox.waitingOrRefused().single().sendAt)
        assertEquals(5_000, ports.undoMs)
    }

    @Test fun `13 - Undo is not offered longer than it works`() = runBlocking {
        undoTime(5)
        ports.hearing = { phone.time += 2_000 }
        composer.send(SendRequest(ports.person(ASHA).id, "First", SimId(1)))
        assertEquals(outbox.waitingOrRefused().single().sendAt!! - phone.time, ports.undoMs)
        ports.undo = null
        ports.hearing = { phone.time += 6_000 }
        composer.send(SendRequest(ports.person(ASHA).id, "Second", SimId(1)))
        assertNull(ports.undo, "it is too late")
    }

    // ---- 14, 15: the right time

    @Test fun `14 - moved to tomorrow in the moment when it is due - not sent today`() = runBlocking {
        val item = send { it.copy(sendAt = phone.time + 10 * minute) }
        phone.stop()
        val tomorrow = phone.time + 24 * hour
        phone.time += 10 * minute
        var moved = false
        val now = {
            val steps = Throwable().stackTrace.map { it.methodName }
            // The timer has read the old time, and the user is quicker than its next step.
            if (!moved && "advance" in steps && steps.any { it.startsWith("isDue") }) { moved = true; assertTrue(table.reschedule(item.id, tomorrow)) }
            phone.time
        }
        val alarm = object : OutboxAlarm { override fun set(at: Long, failures: Int, scheduled: Boolean) = Unit; override fun cancel() = Unit }
        val state = object : PhoneState { override fun isDefaultApp() = true; override fun isSimPresent(sub: Int) = true; override fun bootCount() = 1 }
        Outbox(OutboxTable(db, now, { 1 }), SmsStore(phone.app), MmsStore(phone.app), MmsFiles(phone.app), phone.telephony.fitter, radio, state, alarm, CoroutineScope(Dispatchers.IO), now, { _, _ -> }, {}).tick()
        assertTrue(moved)
        assertTrue(radio.sent.isEmpty())
        assertEquals(Phase.SCHEDULED to tomorrow, table.item(item.id)!!.let { it.phase to it.sendAt })
    }

    @Test fun `15 - killed when a scheduled message was due, and the phone is off for days - not sent, the user is told`() {
        val item = send { it.copy(sendAt = phone.time + minute) }
        phone.time += 2 * minute
        assertTrue(table.activate(item.id))
        phone.time += 49 * hour
        phone.start(); tick()
        assertTrue(radio.sent.isEmpty())
        assertEquals(DeliveryState.FAILED, state(item))
        assertEquals(1, phone.shown.size)
    }

    @Test fun `15 - killed before the hand-over, and the phone is off for days - not sent, the user is told`() {
        store.after = { if (it == "insert sms") phone.kill() }
        phone.launch { outbox.submit(Outgoing(listOf(ASHA), "I am at the door", 1)) }
        phone.awaitKill()
        store.after = {}
        phone.time += 48 * hour
        phone.start(); tick()
        assertTrue(radio.sent.isEmpty())
        assertEquals(Sms.MESSAGE_TYPE_FAILED.toString(), store.rows("sms").single()["type"])
    }

    // ---- 16: the right to exact alarms

    private val outboxAlarms get() = phone.alarms.filter { "OUTBOX" in shadowOf(it.operation).savedIntent.action.orEmpty() }

    @Test fun `16 - the user takes the right to exact alarms away - the message still goes out`() {
        val at = phone.time + 2 * hour
        send { it.copy(sendAt = at) }
        // What Android does then: the app ends, and its exact alarms are gone.
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val manager = phone.app.getSystemService(AlarmManager::class.java)
        outboxAlarms.filter { it.windowLengthMs == 0L }.forEach { manager.cancel(it.operation!!) }
        val left = assertNotNull(outboxAlarms.singleOrNull(), "nothing would send it")
        assertTrue(left.triggerAtMs in at..at + hour)
        phone.time = left.triggerAtMs
        val intent = shadowOf(left.operation).savedIntent
        phone.start()
        AlarmReceiver().onReceive(phone.app, intent)
        eventually("sent") { radio.sent.size == 1 }
        eventually("answered") { answer(radio.sent.single()); outboxAlarms.isEmpty() }
    }

    @Test fun `a five minute schedule keeps a fallback during a shorter send`() {
        val planned = send { it.copy(sendAt = phone.time + 5 * minute) }
        assertTrue(outboxAlarms.any { it.windowLengthMs != 0L })
        send()
        assertTrue(outboxAlarms.any { it.windowLengthMs != 0L })
        answer(radio.sent.single())
        assertTrue(outboxAlarms.any { it.windowLengthMs != 0L })
        runBlocking { outbox.cancel(planned.id) }
        assertTrue(outboxAlarms.isEmpty())
    }

    @Test fun `16 - a message that goes out now needs one alarm`() {
        send()
        assertEquals(1, outboxAlarms.size)
    }

    // ---- 26: a file that cannot be read

    @Test fun `26 - a file cannot be read - no error of the disk, and text and file stay`() = runBlocking {
        val gone = phone.picked(byteArrayOf(1), "application/pdf", "ticket.pdf")
        phone.telephony.fitter.opens = { _, _ -> throw java.io.FileNotFoundException() }
        val draft = Draft("The ticket", listOf(gone))
        ports.saveDraft(ports.person(ASHA).id, draft)
        val failed = assertNotNull(runCatching { composer.send(SendRequest(ports.person(ASHA).id, "The ticket", SimId(1), listOf(gone))) }.exceptionOrNull())
        assertFalse(failed is IOException, "the page would say that the phone is full")
        assertTrue(outbox.waitingOrRefused().isEmpty())
        assertEquals(draft, ports.drafts.value[ports.person(ASHA).id])
    }

    // ---- 27: Android gives a number again

    @Test fun `27 - stale Try again refreshes the replaced row without sending either message`() {
        send()
        answer(radio.sent[0], SmsManager.RESULT_ERROR_GENERIC_FAILURE)
        store.change("DELETE FROM sms")
        store.change("INSERT INTO sms(_id, address, body, date, type, sub_id, thread_id) VALUES(1, '$RAVI', 'Lunch?', ${phone.time}, 5, 2, 9)")
        val ref = StoredRef(Store.SMS, 1)
        ports.changes.clear()
        val before = store.rows("sms")
        runBlocking { composer.retry(ports.messageId(ref)) }
        assertEquals(listOf(ASHA), radio.sent.map { it.address })
        assertEquals(before, store.rows("sms"))
        assertTrue(ref to null in ports.changes)
    }

    @Test fun `27 - a late answer does not change the message that has the number now`() {
        val item = send()
        store.change("DELETE FROM sms")
        store.change("INSERT INTO sms(_id, address, body, date, type, sub_id, thread_id) VALUES(1, '$RAVI', 'Lunch?', ${phone.time}, 5, 2, 9)")
        answer(radio.sent[0])
        assertEquals("5", store.rows("sms").single()["type"])
        assertEquals(DeliveryState.SENT to Phase.CLOSED, outbox.item(item.id)!!.let { it.state to it.phase })
    }

    @Test fun `27 - the number goes to another message between our look and our answer - that one stays as it is`() {
        val item = send()
        store.before = { if (it == "update sms/#") { store.before = {}; store.change("UPDATE sms SET body='Dinner?', type=1 WHERE _id=${item.storeId}") } }
        answer(radio.sent.single())
        assertEquals("Dinner?" to "1", store.rows("sms").single().let { it["body"] to it["type"] })
        tick()
        assertEquals(DeliveryState.SENT, state(item))
    }

    @Test fun `a reused group row cannot redirect a retry to either recipient`() {
        send(ASHA, RAVI)
        answer(radio.sent[0], SmsManager.RESULT_ERROR_GENERIC_FAILURE)
        answer(radio.sent[1])
        val at = phone.time - hour
        store.change("UPDATE sms SET address='$RAVI', date=$at, sub_id=2, type=5")
        val ref = StoredRef(Store.SMS, 1)
        runBlocking { composer.retry(ports.messageId(ref)) }
        assertEquals(listOf(ASHA, RAVI), radio.sent.map { it.address })
        assertEquals("5", store.rows("sms").single()["type"])
    }

    @Test fun `a late result checks every recipient, SIM, date and outgoing type independently`() {
        val changes = listOf("address='$RAVI'", "sub_id=2", "type=2, date=date+1", "type=3", "type=1")
        for ((i, change) in changes.withIndex()) {
            val item = send(ASHA, RAVI)
            store.change("UPDATE sms SET type=5, $change WHERE _id=${item.storeId}")
            val before = store.rows("sms")
            answer(radio.sent[i * 2])
            answer(radio.sent[i * 2 + 1])
            assertEquals(before, store.rows("sms"), change)
        }
    }

    private fun ordinaryAndRetry() {
        phone.time += 123
        val ordinary = send(body = "First")
        assertEquals(store.rows("sms").single()["date"]!!.toLong(), ordinary.createdAt)
        answer(radio.sent.single())
        assertEquals("2", store.rows("sms").single()["type"])
        val failed = send(body = "Second")
        answer(radio.sent[1], SmsManager.RESULT_ERROR_GENERIC_FAILURE)
        assertEquals("5", store.rows("sms").last()["type"])
        runBlocking { composer.retry(ports.messageId(failed.ref)) }
        assertEquals(listOf("First", "Second", "Second"), radio.sent.map { it.parts.single() })
        answer(radio.sent[2])
        assertEquals(listOf("2", "2"), store.rows("sms").map { it["type"] })
    }

    @Test fun `a provider that rounds SMS dates supports sending and retry`() {
        store.after = { if (it == "insert sms") store.change("UPDATE sms SET date=date/1000*1000") }
        ordinaryAndRetry()
    }

    @Test fun `a provider that returns formatted numbers supports sending and retry`() {
        store.after = { if (it == "insert sms") store.change("UPDATE sms SET address='+91 90000 00001'") }
        ordinaryAndRetry()
    }

    @Test fun `a provider without a subscription column supports sending and retry`() {
        store.change("ALTER TABLE sms RENAME COLUMN sub_id TO unused")
        ordinaryAndRetry()
    }

    @Test fun `an interrupted readback and a legacy timestamp do not strand the message`() {
        var first = true
        store.before = { if (it == "query sms/#" && first) { first = false; error("busy") } }
        val item = send()
        answer(radio.sent.single(), SmsManager.RESULT_ERROR_GENERIC_FAILURE)
        store.change("UPDATE sms SET date=date-10000")
        runBlocking { composer.retry(ports.messageId(item.ref)) }
        answer(radio.sent[1])
        assertEquals("2", store.rows("sms").single()["type"])
    }

    @Test fun scheduledSmsSentByAnotherAppCannotBeRetried() {
        val item = send { it.copy(sendAt = phone.time + minute) }
        phone.sims()
        phone.time += minute
        tick()
        val row = assertNotNull(outbox.item(item.id)?.storeId)
        store.change("UPDATE sms SET type=${Sms.MESSAGE_TYPE_SENT} WHERE _id=$row")
        phone.sims(1 to "Airtel")
        phone.time += 2 * minute
        phone.start()
        tick()
        val closed = assertNotNull(outbox.item(item.id))
        assertEquals(DeliveryState.SENT, closed.state)
        assertEquals(Phase.CLOSED, closed.phase)
        assertEquals(row, closed.storeId)
        assertTrue(outbox.waitingOrRefused().isEmpty())
        assertTrue(phone.shown.isEmpty())
        failed(item.id)
        assertTrue(radio.sent.isEmpty())
        assertEquals(Sms.MESSAGE_TYPE_SENT.toString(), store.rows("sms").single()["type"])
    }

    @Test fun scheduledSmsSentRowWithADifferentDateStillBelongsToSomebodyElse() {
        val item = send { it.copy(sendAt = phone.time + minute) }
        phone.sims()
        phone.time += minute
        tick()
        store.change("UPDATE sms SET type=${Sms.MESSAGE_TYPE_SENT}, date=date+1")
        val replacement = store.rows("sms")
        phone.sims(1 to "Airtel")
        phone.time += 2 * minute
        tick()
        assertEquals(DeliveryState.FAILED, state(item))
        assertEquals(item.id, outbox.waitingOrRefused().single().id)
        assertEquals(replacement, store.rows("sms"))
        assertTrue(radio.sent.isEmpty())
    }

    @Test fun unstoredRepliesKeepSeparateNotificationsAndIgnoreRepeatDelivery() = runBlocking {
        phone.deliver(phone.sms("Dinner?"))
        val reply = assertNotNull(ButtonPress.read(phone.shown.single().notification.intentOf("Reply")))
        db.writableDatabase.execSQL("CREATE TRIGGER full BEFORE INSERT ON outbox BEGIN SELECT RAISE(ABORT, 'disk full'); END")
        for (text in listOf("At eight", "At nine", "At eight")) phone.telephony.buttons.press(reply, text)
        val errors = phone.shown.filter { it.tag.startsWith("failed:") }
        assertEquals(2, errors.size)
        for (text in listOf("At eight", "At nine")) assertEquals(1, errors.count { text in it.notification.readable() })
        assertTrue(radio.sent.isEmpty())
    }

    @Test fun `Try again refuses a message already sent by another app`() {
        val item = send()
        answer(radio.sent.single(), SmsManager.RESULT_ERROR_GENERIC_FAILURE)
        store.change("UPDATE sms SET type=2")
        runBlocking { composer.retry(ports.messageId(item.ref)) }
        failed(item.id)
        assertEquals(1, radio.sent.size)
        assertEquals("2", store.rows("sms").single()["type"])
    }

    @Test fun `a pending identity conflict keeps the failed text and leaves the replacement alone`() {
        store.before = { if (it == "query sms/#") error("busy") }
        val item = send()
        store.before = {}
        store.change("UPDATE sms SET address='$RAVI', body='Replacement'")
        val replacement = store.rows("sms")
        phone.time += minute
        tick()
        assertTrue(radio.sent.isEmpty())
        assertEquals(replacement, store.rows("sms"))
        assertEquals(DeliveryState.FAILED, state(item))
        assertEquals("On my way", outbox.waitingOrRefused().single().body)
        assertEquals("failed:${item.id}", phone.shown.single().tag)
    }

    @Test fun `an unavailable index is asked only once for a fresh group send`() {
        val reads = AtomicInteger()
        ports.readingMessage = { reads.incrementAndGet(); error("index offline") }
        send(ASHA, RAVI)
        assertEquals(listOf(ASHA, RAVI), radio.sent.map { it.address })
        assertEquals(1, reads.get())
    }

    @Test fun `a deferred retry shows Sending before the next tick`() {
        val item = send()
        answer(radio.sent.single(), SmsManager.RESULT_ERROR_GENERIC_FAILURE)
        ports.readingMessage = { error("index offline") }
        runBlocking { composer.retry(ports.messageId(item.ref)) }
        assertEquals(1, radio.sent.size)
        assertEquals(DeliveryState.SENDING, state(item))
        assertEquals("4", store.rows("sms").single()["type"])
        ports.readingMessage = {}
        phone.time += minute
        tick()
        answer(radio.sent[1])
        assertEquals("2", store.rows("sms").single()["type"])
    }

    @Test fun `a reformatted failed number with missing subscription still retries`() {
        val item = send()
        answer(radio.sent.single(), SmsManager.RESULT_ERROR_GENERIC_FAILURE)
        store.change("UPDATE sms SET address='0${ASHA.takeLast(10)}', sub_id=-1")
        runBlocking { composer.retry(ports.messageId(item.ref)) }
        assertEquals(ASHA to 1, radio.sent[1].let { it.address to it.sub })
    }

    @Test fun `deletion while indexing stops the first recipient and deletion after handover stops the next`() {
        ports.hearing = { store.change("DELETE FROM sms") }
        send()
        assertTrue(radio.sent.isEmpty())
        ports.hearing = {}
        radio.after = { store.change("DELETE FROM sms") }
        send(ASHA, RAVI)
        assertEquals(listOf(ASHA), radio.sent.map { it.address })
    }

    @Test fun `an unreadable row waits across a restart, then sends once when both stores answer`() {
        store.before = { if (it == "query sms/#") error("unavailable") }
        val item = send()
        assertTrue(radio.sent.isEmpty())
        assertNotNull(phone.alarm(SystemAlarms.OUTBOX))
        store.before = {}
        phone.start(null)
        phone.time += minute
        tick()
        assertTrue(radio.sent.isEmpty())
        phone.start()
        tick()
        assertEquals(item.id, radio.sent.single().id)
    }

    @Test fun `a fresh send can precede the index but a stored one cannot wait forever`() {
        phone.start(null)
        send()
        assertEquals(1, radio.sent.size)
        store.before = { if (it == "query sms/#") error("unavailable") }
        val item = send()
        store.before = {}
        phone.time += 2 * hour
        tick()
        assertEquals(1, radio.sent.size)
        assertEquals(DeliveryState.FAILED, state(item))
    }

    // ---- 28: our disk fails after Android took it

    @Test fun `28 - Android took it and our disk does not note that - it does not say Not sent`() {
        db.writableDatabase.execSQL("CREATE TRIGGER full BEFORE UPDATE ON target WHEN NEW.handed=1 BEGIN SELECT RAISE(ABORT, 'full'); END")
        val item = send()
        db.writableDatabase.execSQL("DROP TRIGGER full")
        assertEquals(1, radio.sent.size)
        assertEquals(DeliveryState.SENDING, state(item))
        assertTrue(phone.shown.isEmpty())
        answer(radio.sent[0])
        assertEquals(DeliveryState.SENT, state(item))
    }

    // ---- 30: Delete on a notification that is quicker than the index

    private fun press() = ButtonPress.read(phone.shown.single().notification.intentOf("Delete"))!!
    private fun withDelete() { ports.settingsState.value = ports.settingsState.value.let { it.copy(notifications = it.notifications.copy(buttons = listOf(NotificationButton.DELETE))) } }

    @Test fun `30 - deleted before the index has the message - first the index, then the bin`() {
        withDelete()
        val asked = AtomicInteger()
        ports.sorting = { if (asked.incrementAndGet() == 1) awaitCancellation() }
        ports.previewing = {}
        phone.launch { phone.deliver(phone.sms("Dinner?")) }
        eventually("shown") { phone.shown.size == 1 }
        runBlocking { phone.telephony.buttons.press(press()) }
        val id = ports.messageId(StoredRef(Store.SMS, 1))
        assertTrue(id in ports.indexed.keys, "Delete finds nothing in the index and says nothing")
        assertEquals(setOf(id) to MessageAction.DELETE, ports.messageActions.single())
        assertTrue(phone.shown.isEmpty())
    }

    @Test fun `30 - the message cannot go to the bin - its notification stays`() {
        withDelete()
        ports.sorting = { awaitCancellation() }
        ports.previewing = {}
        phone.launch { phone.deliver(phone.sms("Dinner?")) }
        eventually("shown") { phone.shown.size == 1 }
        ports.sorting = { error("the index is broken") }
        runCatching { runBlocking { phone.telephony.buttons.press(press()) } }
        assertEquals(1, phone.shown.size)
    }
}
