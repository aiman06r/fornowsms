package com.dhananjaytech.messages.telephony

import android.app.Activity
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.app.RemoteInput
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.Telephony.Sms
import android.provider.Telephony.Sms.Intents
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import com.dhananjaytech.messages.model.Attachment
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.HealthCheck
import com.dhananjaytech.messages.model.HealthResult
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderAlert
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.SendError
import com.dhananjaytech.messages.model.SendRequest
import com.dhananjaytech.messages.model.SimChoice
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.SimLook
import com.dhananjaytech.messages.model.SimRule
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.ChatOverrides
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockScreenText
import com.dhananjaytech.messages.model.settings.LockSettings
import com.dhananjaytech.messages.model.settings.NotificationButton
import com.dhananjaytech.messages.model.settings.NotifyMode
import com.dhananjaytech.messages.telephony.Phone.Companion.ASHA
import com.dhananjaytech.messages.telephony.Phone.Companion.RAVI
import com.dhananjaytech.messages.telephony.alarm.AlarmReceiver
import com.dhananjaytech.messages.telephony.alarm.SystemAlarms
import com.dhananjaytech.messages.telephony.db.TelephonyDb
import com.dhananjaytech.messages.telephony.mms.MmsFiles
import com.dhananjaytech.messages.telephony.mms.MmsInbound
import com.dhananjaytech.messages.telephony.mms.MmsLimits
import com.dhananjaytech.messages.telephony.mms.NotificationInd
import com.dhananjaytech.messages.telephony.mms.PduPart
import com.dhananjaytech.messages.telephony.mms.PduReader
import com.dhananjaytech.messages.telephony.mms.RetrieveConf
import com.dhananjaytech.messages.telephony.mms.Writer
import com.dhananjaytech.messages.telephony.notify.ChannelKey
import com.dhananjaytech.messages.telephony.notify.Channels
import com.dhananjaytech.messages.telephony.receive.ArrivalNotifier
import com.dhananjaytech.messages.telephony.receive.BeforeUnlock
import com.dhananjaytech.messages.telephony.receive.Entry
import com.dhananjaytech.messages.telephony.receive.Inbound
import com.dhananjaytech.messages.telephony.receive.IncomingKind
import com.dhananjaytech.messages.telephony.receive.MmsDeliverReceiver
import com.dhananjaytech.messages.telephony.receive.Recovery
import com.dhananjaytech.messages.telephony.receive.RecoveryAlarm
import com.dhananjaytech.messages.telephony.receive.SmsDeliverReceiver
import com.dhananjaytech.messages.telephony.send.Outbox
import com.dhananjaytech.messages.telephony.send.OutboxAlarm
import com.dhananjaytech.messages.telephony.send.OutboxItem
import com.dhananjaytech.messages.telephony.send.OutboxTable
import com.dhananjaytech.messages.telephony.send.Outgoing
import com.dhananjaytech.messages.telephony.send.Phase
import com.dhananjaytech.messages.telephony.send.PhoneState
import com.dhananjaytech.messages.telephony.send.ReportStatus
import com.dhananjaytech.messages.telephony.send.RespondService
import com.dhananjaytech.messages.telephony.send.TargetState
import com.dhananjaytech.messages.telephony.store.MmsStore
import com.dhananjaytech.messages.telephony.store.SmsStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowSmsManager
import org.robolectric.shadows.ShadowTelephony
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The faults that two reviews found on 25 December 2026. The letter and number are those of the
 * finding: F for the first review, N for the second.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReviewTest {
    private val phone = Phone()
    private val app get() = phone.app
    private val radio get() = phone.radio
    private val store get() = phone.store
    private val ports get() = phone.ports
    private val outbox get() = phone.telephony.outbox
    private val composer get() = phone.telephony.composer!!
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val alarms = SystemAlarms(app)
    private val db get() = TelephonyDb.of(app)
    private val minute = 60_000L
    private val only get() = checkNotNull(phone.shown.singleOrNull()) { "not one notification: " + phone.shown.map { it.tag to it.notification.title() } }.notification

    @After fun stop() = phone.stop()

    private fun broadcast(intent: Intent) { app.sendOrderedBroadcast(intent, null); shadowOf(android.os.Looper.getMainLooper()).idle() }
    private fun settings(change: (AppSettings) -> AppSettings) { ports.settingsState.value = change(ports.settingsState.value) }
    private fun chat(number: String, own: ChatOverrides) = settings { it.copy(chats = it.chats + (ports.person(number).id to own)) }
    private fun lock(locked: Boolean) = shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).setKeyguardLocked(locked)
    private fun bodies() = store.rows("sms").map { it["body"] }
    private fun receive(body: String, from: String = ASHA, sub: Int = 1) { phone.time += minute; runBlocking { phone.deliver(phone.sms(body, from, sub = sub)) } }

    private fun send(body: String = "On my way", vararg to: String = arrayOf(ASHA), change: (Outgoing) -> Outgoing = { it }): OutboxItem =
        runBlocking { outbox.submit(change(Outgoing(to.toList(), body, sub = 1, conversationId = ports.person(ASHA).id))) }
    private fun item(item: OutboxItem) = outbox.item(item.id)!!
    private fun answer(sent: FakeRadio.Sent, code: Int = Activity.RESULT_OK, part: Int = 0) = runBlocking { outbox.onSmsSent(sent.id, sent.position, part, sent.attempt, code) }
    private fun tick() = runBlocking { outbox.tick() }

    private fun tap(button: String, text: String? = null) {
        val action = only.actions.first { it.title.toString() == button }
        val intent = Intent(shadowOf(action.actionIntent).savedIntent)
        if (text != null) RemoteInput.addResultsToIntent(action.remoteInputs, intent, Bundle().apply { putCharSequence(action.remoteInputs[0].resultKey, text) })
        broadcast(intent)
    }

    // ---- MMS helpers

    private val picture = PduPart("image/jpeg", byteArrayOf(1, 2, 3), name = "beach.jpg", contentId = "p", contentLocation = "beach.jpg")
    private fun message(id: String = "M1", vararg parts: PduPart = arrayOf(picture)) = Centre.message(phone.time, id, parts = parts.toList())
    private fun announce(bytes: ByteArray = Centre.announcement()) = runBlocking { phone.announce(bytes) }
    private fun fill(bytes: ByteArray, job: FakeRadio.Download = radio.downloads.last()) = app.contentResolver.openOutputStream(job.into)!!.use { it.write(bytes) }
    private fun finish(job: FakeRadio.Download = radio.downloads.last()) = runBlocking { phone.telephony.mmsInbound.onDownloaded(job.entry, job.attempt, Activity.RESULT_OK) }
    private fun files() = File(app.filesDir, "mms").listFiles().orEmpty().map { it.name }
    private fun push(bytes: ByteArray) = broadcast(Intent(Intents.WAP_PUSH_DELIVER_ACTION).setClass(app, MmsDeliverReceiver::class.java).putExtra("data", bytes).putExtra("subscription", 1))
    private fun androidStatus(pdu: ByteArray): Int {
        val read = Class.forName("com.google.android.mms.pdu.PduParser").getConstructor(ByteArray::class.java, Boolean::class.java).newInstance(pdu, true).let { it.javaClass.getMethod("parse").invoke(it) }!!
        return read.javaClass.getMethod("getStatus").invoke(read) as Int
    }

    /** Shows into a list, or fails like Android's notification service in a restart. */
    private class Screen : ArrivalNotifier {
        @Volatile var fails = false
        val shown = java.util.concurrent.CopyOnWriteArrayList<String>()
        private fun show(what: String) { if (fails) error("Android is restarting"); shown += what }
        override suspend fun plain(entry: Entry) = true.also { show("plain") }
        override suspend fun sorted(entry: Entry, arrival: Arrival, improves: Boolean) = true.also { show(if (improves) "improved" else "sorted") }
        override suspend fun waiting(entry: Entry) = show("waiting")
    }

    // ---- Alarms

    private fun disarm(action: String) = when (action) { SystemAlarms.RECOVER -> alarms.recovery.disarm(); SystemAlarms.OUTBOX -> alarms.outbox.cancel(); else -> alarms.reminders.cancel() }

    @Test fun `N1 - killed while the app starts for an alarm - another alarm is waiting`() {
        for (action in listOf(SystemAlarms.RECOVER, SystemAlarms.OUTBOX, SystemAlarms.REMINDERS)) {
            disarm(action) // Android has taken it away when it calls us.
            (app as TestApp).make = { phone.kill(); error("dead") }
            broadcast(Intent(action, null, app, AlarmReceiver::class.java))
            phone.awaitKill()
            assertNotNull(phone.alarm(action), action)
            phone.start()
        }
    }

    @Test fun `N1 - killed between the outbox and the sending - an alarm brings it back`() {
        store.before = { if (it == "insert sms") phone.kill() }
        phone.launch { outbox.submit(Outgoing(listOf(ASHA), "On my way", 1)) }
        phone.awaitKill()
        store.before = {}
        assertNotNull(phone.alarm(SystemAlarms.OUTBOX), "nobody opens the app")
        phone.start()
        phone.time += minute + 1
        broadcast(Intent(SystemAlarms.OUTBOX, null, app, AlarmReceiver::class.java))
        eventually("sent") { radio.sent.size == 1 }
        assertEquals(1, store.rows("sms").size)
    }

    @Test fun `N1 - the reminders cannot be read - they are asked again later`() {
        ports.remindersState.value = listOf(Reminder(ReminderId("a"), ReminderKind.OWN, "Milk", phone.time + 60 * minute, alerts = listOf(ReminderAlert(0, 1_200))))
        val broken = com.dhananjaytech.messages.telephony.alarm.ReminderAlarms(null, alarms.reminders, db, {}, {}, { phone.time }, java.time.ZoneId::systemDefault)
        runBlocking { broken.tick() }
        assertNotNull(phone.alarm(SystemAlarms.REMINDERS))
    }

    @Test fun `F4 N7 - two messages settle at once - the alarm of the waiting one stays`() {
        val due = phone.time + 60 * minute
        val cancels = CountDownLatch(1)
        val planned = CountDownLatch(1)
        val at = java.util.concurrent.atomic.AtomicLong(0)
        val alarm = object : OutboxAlarm {
            override fun set(at_: Long, failures: Int, scheduled: Boolean) { at.set(at_); if (at_ == due) planned.countDown() }
            // The first message stops here until the second one has planned itself, or for a second.
            override fun cancel() { cancels.countDown(); planned.await(1, TimeUnit.SECONDS); at.set(0) }
        }
        val state = object : PhoneState { override fun isDefaultApp() = true; override fun isSimPresent(sub: Int) = true; override fun bootCount() = 1 }
        val outbox = Outbox(OutboxTable(db, { phone.time }, { 1 }), SmsStore(app), MmsStore(app), MmsFiles(app), phone.telephony.fitter, radio, state, alarm, CoroutineScope(Dispatchers.IO), { phone.time }, { _, _ -> }, {})
        val first = runBlocking { outbox.submit(Outgoing(listOf(ASHA), "First", 1)) }
        val ending = Thread { runBlocking { outbox.onSmsSent(first.id, 0, 0, 1, Activity.RESULT_OK) } }.apply { start() }
        assertTrue(cancels.await(5, TimeUnit.SECONDS))
        runBlocking { outbox.submit(Outgoing(listOf(ASHA), "Second", 1, sendAt = due)) }
        ending.join(10_000)
        assertEquals(due, at.get())
    }

    @Test fun `F4 - a new message while the last one ends - its alarm stays`() {
        val disarms = CountDownLatch(1)
        val arrived = CountDownLatch(1)
        val real = alarms.recovery
        val recovery = Recovery(phone.journal, object : RecoveryAlarm {
            override fun arm(delayMs: Long, failures: Int) = real.arm(delayMs, failures)
            override fun disarm() { disarms.countDown(); arrived.await(5, TimeUnit.SECONDS); real.disarm() }
        })
        ports.sorting = { awaitCancellation() }
        val ending = Thread { recovery.settle() }.apply { start() }
        assertTrue(disarms.await(5, TimeUnit.SECONDS))
        broadcast(Pdus.intent(Pdus.deliver(ASHA, "Dinner at 8?", System.currentTimeMillis())).setClass(app, SmsDeliverReceiver::class.java))
        // The broadcast returns before the append now. Force the old disarm to happen *after* the new alarm.
        try { eventually("the new delivery armed its alarm", 3_000) { phone.alarm(SystemAlarms.RECOVER) != null } }
        finally { arrived.countDown() }
        ending.join(10_000)
        assertNotNull(phone.alarm(SystemAlarms.RECOVER))
    }

    @Test fun `F9 - the journal cannot be read - the alarm comes less and less often`() {
        val pauses = mutableListOf<Long>()
        val recovery = Recovery(phone.journal, object : RecoveryAlarm { override fun arm(delayMs: Long, failures: Int) { pauses += delayMs }; override fun disarm() = Unit })
        db.writableDatabase.execSQL("ALTER TABLE incoming RENAME TO away")
        repeat(5) { recovery.settle() }
        assertEquals(listOf(10_000L, minute, 10 * minute, 60 * minute, 60 * minute), pauses)
        db.writableDatabase.execSQL("ALTER TABLE away RENAME TO incoming")
    }

    // ---- Try again

    @Test fun `F1 - a second tap on Try again sends nothing more`() = runBlocking {
        val item = send("Hi", ASHA, RAVI) { it.copy(asMms = false) }
        answer(radio.sent[0]); answer(radio.sent[1], SmsManager.RESULT_ERROR_GENERIC_FAILURE)
        val id = ports.messageId(item(item).ref)
        composer.retry(id); composer.retry(id)
        phone.telephony.buttons.press(com.dhananjaytech.messages.telephony.notify.ButtonPress(com.dhananjaytech.messages.telephony.notify.Button.RETRY, "failed:${item.id}", refs = listOf(StoredRef(Store.OUTBOX, item.id))))
        assertEquals(listOf(ASHA, RAVI, RAVI), radio.sent.map { it.address })
        answer(radio.sent[2])
        composer.retry(id)
        assertEquals(3, radio.sent.size, "it was sent")
    }

    @Test fun `F1 - only a message that failed is sent again`() = runBlocking {
        for (type in listOf(Sms.MESSAGE_TYPE_INBOX, Sms.MESSAGE_TYPE_SENT, Sms.MESSAGE_TYPE_OUTBOX, Sms.MESSAGE_TYPE_DRAFT, Sms.MESSAGE_TYPE_QUEUED)) {
            store.change("INSERT INTO sms(address, body, date, type, sub_id, thread_id) VALUES('$ASHA', 'Old', ${phone.time - type}, $type, 1, 9)")
            composer.retry(ports.messageId(StoredRef(Store.SMS, store.rows("sms").size.toLong())))
        }
        assertEquals(0, radio.sent.size)
    }

    @Test fun `N20 - killed while a foreign message is taken over - Try again still works`() = runBlocking {
        val at = phone.time - 1_000
        store.change("INSERT INTO sms(address, body, date, type, sub_id, thread_id) VALUES('$ASHA', 'Old', $at, 5, 1, 9)")
        OutboxTable(db, { phone.time }, { 1 }).add(Outgoing(listOf(ASHA), "Old", 1, operation = "adopt:1:$at"), Phase.CLOSED, null, listOf(ASHA), null)
        composer.retry(ports.messageId(StoredRef(Store.SMS, 1)))
        assertEquals("Old", radio.sent.single().parts.single())
        assertEquals(at, phone.telephony.outbox.item(StoredRef(Store.SMS, 1))?.createdAt)
    }

    // ---- Results

    @Test fun `N3 - one part is unclear and the last one certainly not sent - not repeated by itself`() {
        val item = send("x".repeat(200))
        answer(radio.sent[0], SmsManager.RESULT_ERROR_GENERIC_FAILURE, part = 0)
        answer(radio.sent[0], SmsManager.RESULT_ERROR_NO_SERVICE, part = 1)
        phone.time += minute; tick()
        assertEquals(1, radio.sent.size)
        assertEquals(DeliveryState.FAILED, item(item).state)
    }

    @Test fun `N3 - the reason is the one of the part that failed`() {
        val item = send("x".repeat(200))
        answer(radio.sent[0], RIL_SIM_ABSENT, part = 0)
        answer(radio.sent[0], part = 1)
        assertEquals(SendError.NO_SIM, item(item).error)
    }

    @Test fun `N3 - no network, told very late - it stays Not sent and can be sent again`() {
        val item = send()
        phone.time += 11 * minute; tick()
        assertEquals(DeliveryState.FAILED, item(item).state)
        answer(radio.sent[0], SmsManager.RESULT_ERROR_NO_SERVICE)
        phone.time += 60 * minute; tick()
        assertEquals(DeliveryState.FAILED, item(item).state)
        assertEquals(1, radio.sent.size)
        runBlocking { composer.retry(ports.messageId(item(item).ref)) }
        assertEquals(2, radio.sent.size)
    }

    @Test fun `N18 - a message that is deleted in this moment is no message`() {
        val item = send()
        db.writableDatabase.execSQL("DELETE FROM target WHERE outbox=${item.id}")
        assertNull(outbox.item(item.id), "without recipients it must not count as delivered")
    }

    @Test fun `N19 - Android's store refuses the result - written later, by an alarm`() {
        val item = send()
        store.before = { if (it == "update sms/#") throw IllegalStateException("disk") }
        answer(radio.sent[0])
        store.before = {}
        assertEquals(Sms.MESSAGE_TYPE_OUTBOX.toString(), store.rows("sms").single()["type"])
        assertNotNull(phone.alarm(SystemAlarms.OUTBOX))
        phone.time += minute + 1; tick()
        assertEquals(Sms.MESSAGE_TYPE_SENT.toString(), store.rows("sms").single()["type"])
        assertEquals(Phase.CLOSED, item(item).phase)
        assertNull(phone.alarm(SystemAlarms.OUTBOX))
    }

    @Test fun `F11 - the role is lost before the result - the row is right when it comes back`() {
        send()
        ShadowTelephony.ShadowSms.setDefaultSmsPackage("com.other"); store.refuses = true
        answer(radio.sent[0])
        ShadowTelephony.ShadowSms.setDefaultSmsPackage(app.packageName); store.refuses = false
        tick()
        assertEquals(Sms.MESSAGE_TYPE_SENT.toString(), store.rows("sms").single()["type"])
    }

    @Test fun `F11 - the user deleted the message before the result - it is finished`() {
        val item = send()
        store.change("DELETE FROM sms")
        answer(radio.sent[0])
        assertEquals(Phase.CLOSED, item(item).phase)
        assertNull(phone.alarm(SystemAlarms.OUTBOX))
    }

    @Test fun `F17 - a delivery report proves that it was sent`() {
        val item = send()
        phone.time += 11 * minute; tick()
        assertEquals(DeliveryState.FAILED, item(item).state)
        runBlocking { outbox.onDelivered(item.id, 0, 0, 1, ReportStatus.DELIVERED) }
        assertEquals(DeliveryState.DELIVERED, item(item).state)
        assertTrue(phone.shown.isEmpty(), "the warning goes")
    }

    @Test fun `F17 - killed in the middle of Send now - sent after the start, not at the old time`() {
        val item = send { it.copy(sendAt = phone.time + 600 * minute) }
        assertTrue(OutboxTable(db, { phone.time }, { 1 }).activate(item.id))
        phone.start(); tick()
        assertEquals(1, radio.sent.size)
    }

    @Test fun `F10 - a scheduled message waits for the list of SIMs`() {
        val item = send { it.copy(sendAt = phone.time + minute) }
        phone.sims()
        phone.bootCount++; phone.time += minute + 1
        phone.start(); tick()
        assertEquals(DeliveryState.SENDING, item(item).state)
        assertNotNull(phone.alarm(SystemAlarms.OUTBOX))
        phone.sims(1 to "Airtel", 2 to "Jio")
        phone.time += minute + 1; tick()
        assertEquals(1, radio.sent.single().sub)
    }

    @Test fun `F10 - the SIM never comes - told after some hours, never on the other one`() {
        val item = send { it.copy(sendAt = phone.time + minute) }
        phone.sims(2 to "Jio")
        repeat(12) { phone.time += 61 * minute; tick() }
        assertEquals(SendError.NO_SIM, item(item).error)
        assertEquals(0, radio.sent.size)
    }

    @Test fun `F15 - a name with letters is not a number`() {
        val item = send(to = arrayOf("VM-611115"))
        assertEquals(DeliveryState.FAILED, item(item).state)
        assertEquals(0, radio.sent.size)
        send(to = arrayOf("a@b.example"))
        assertEquals("a@b.example", radio.sent.single().address)
    }

    @Test fun `N6 - the index does not know the message yet - undo, cancel and another time still work`() = runBlocking {
        ports.behind = true
        settings { it.copy(sending = it.sending.copy(delaySeconds = 5)) }
        val chat = ports.person(ASHA)
        composer.send(SendRequest(chat.id, "Too fast", SimId(1)))
        ports.undo!!.invoke()
        val scheduled = composer.send(SendRequest(chat.id, "Happy birthday", SimId(1), sendAt = phone.time + 60 * minute))
        composer.reschedule(scheduled, phone.time + 120 * minute)
        assertEquals(phone.time + 120 * minute, phone.alarm(SystemAlarms.OUTBOX)?.triggerAtMs)
        composer.cancel(scheduled)
        phone.time += 200 * minute; tick()
        assertEquals(0, radio.sent.size)
    }

    // ---- The start of the app by a message

    @Test fun `F5 N4 - a cold start by a message - it is sorted before it is shown`() {
        val added = phone.journal.add(phone.sms("Big sale", from = "AD-SHOPPY-P"))
        val gate = CompletableDeferred<Unit>()
        ports.sorting = { gate.await() }
        phone.time += 5
        phone.start(); phone.telephony.start()
        Thread.sleep(500)
        assertTrue(phone.shown.isEmpty(), "it would ring for an offer")
        phone.launch { phone.telephony.inbound.receive(added) }
        gate.complete(Unit)
        eventually("sorted") { only.channelId == "category:offers:silent" }
        assertEquals(1, bodies().size)
    }

    @Test fun `F5 N4 - not sorted yet - blocked, silent and hidden chats are respected`() {
        ports.person(ASHA).let { ports.chats.value += it.id to it.copy(blocked = true) }
        chat(RAVI, ChatOverrides(hideText = true))
        ports.person("AD-SHOPPY-P").let { ports.chats.value += it.id to it.copy(category = CategoryId.OFFERS) }
        ports.person("+919000000003").let { chat -> settings { it.copy(lock = LockSettings(LockScope.MONEY, setOf(chat.id), also = setOf(LockScope.CHOSEN_CHATS))) } }
        ports.sorting = { error("the index is broken") }
        for (from in listOf(ASHA, RAVI, "AD-SHOPPY-P", "+919000000003")) receive("Secret plan", from)
        val shown = phone.shown.associate { it.notification.title() to it.notification }
        assertEquals(setOf<String?>(RAVI, "AD-SHOPPY-P", "+919000000003"), shown.keys, "a blocked sender is not shown")
        assertEquals("New message", shown[RAVI]!!.text())
        assertEquals("New message", shown["+919000000003"]!!.text())
        assertTrue(shown["AD-SHOPPY-P"]!!.let { it.isSilent() || manager.getNotificationChannel(it.channelId).importance <= NotificationManager.IMPORTANCE_LOW }, "offers make no sound")
        assertEquals(4, bodies().size)
    }

    @Test fun `F5 N4 - nobody knows whether the chat is hidden - its text is not shown`() {
        chat(RAVI, ChatOverrides(hideText = true))
        ports.knows = { error("the index is broken") }
        ports.sorting = { error("the index is broken") }
        receive("Secret plan", RAVI)
        assertEquals("New message", only.text())
    }

    @Test fun `F5 N4 - shown quietly at first, and then it is a code - it rings`() {
        ports.person("JD-SWIGGY-T").let { ports.chats.value += it.id to it.copy(category = CategoryId.OFFERS) }
        val gate = CompletableDeferred<Unit>()
        ports.sorting = { gate.await() }
        val added = phone.journal.add(phone.sms("Your code is 482916", from = "JD-SWIGGY-T"))
        phone.launch { phone.telephony.inbound.receive(added) }
        eventually("quiet") { only.isSilent() || manager.getNotificationChannel(only.channelId).importance <= NotificationManager.IMPORTANCE_LOW }
        gate.complete(Unit)
        eventually("the code") { only.channelId == "category:otp:sound" }
        assertFalse(only.isSilent())
    }

    @Test fun `N13 - kept before the unlock - finished at the start of the app, without the alarm`() {
        BeforeUnlock.keep(app, phone.sms("Dinner at 8?"), IncomingKind.SMS, null) { phone.time }
        phone.start(); phone.telephony.start()
        eventually("shown") { phone.shown.singleOrNull()?.notification?.lines() == listOf("Dinner at 8?") }
        assertEquals(listOf<String?>("Dinner at 8?"), bodies())
    }

    // ---- Shown, or not finished

    private fun inbound(screen: Screen, index: suspend (StoredRef) -> Arrival?) = Inbound(phone.journal, SmsStore(app), screen, index, Recovery(phone.journal, alarms.recovery), CoroutineScope(Dispatchers.IO))

    @Test fun `N5 - nothing can be sorted or shown - an SMS is never finished without a notification`() = runBlocking {
        val screen = Screen().apply { fails = true }
        val inbound = inbound(screen) { error("the index is broken") }
        inbound.receive(phone.journal.add(phone.sms("Dinner at 8?")))
        repeat(6) { inbound.resume() }
        assertEquals(1, phone.journal.open().size)
        assertNotNull(phone.alarm(SystemAlarms.RECOVER))
        screen.fails = false
        inbound.resume()
        assertEquals("plain", screen.shown.first())
        assertTrue(phone.journal.open().isEmpty())
        assertEquals(1, bodies().size)
    }

    private fun mmsInbound(screen: ArrivalNotifier, index: suspend (StoredRef) -> Arrival? = ports::index) = MmsInbound(
        phone.journal, MmsStore(app), MmsFiles(app), radio, screen, index, {}, {}, mayDownload = { true }, ownNumber = { null },
        sameNumber = { a, b, _ -> a == b }, recovery = Recovery(phone.journal, alarms.recovery), scope = CoroutineScope(Dispatchers.IO), now = { phone.time }, bootCount = { 1 },
    )

    @Test fun `N5 - nothing can be shown - a picture message is never finished without a notification`() = runBlocking {
        val screen = Screen().apply { fails = true }
        val inbound = mmsInbound(screen) { error("the index is broken") }
        val push = Centre.announcement()
        inbound.receive(phone.journal.add(MmsInbound.announcement(push, 1, phone.time, Phone.UNKNOWN)!!, IncomingKind.MMS, push))
        val job = radio.downloads.single()
        fill(message())
        inbound.onDownloaded(job.entry, job.attempt, Activity.RESULT_OK)
        repeat(10) { phone.journal.open().forEach { inbound.resume(it) } }
        assertEquals(1, phone.journal.open().size)
        screen.fails = false
        phone.journal.open().forEach { inbound.resume(it) }
        assertTrue(screen.shown.isNotEmpty())
        assertTrue(phone.journal.open().isEmpty())
    }

    @Test fun `N5 - read in the app before it was sorted - the first notice of a picture message goes`() {
        ports.sorting = { error("the index is broken") }
        announce()
        assertEquals(1, phone.shown.size)
        store.change("UPDATE mms SET read=1")
        phone.telephony.start()
        app.contentResolver.notifyChange(Uri.parse("content://mms-sms/"), null)
        eventually("gone") { phone.shown.isEmpty() }
    }

    @Test fun `N16 - sorted in the moment when it is shown plain - one sound`() = runBlocking {
        val screen = object : ArrivalNotifier {
            val shown = java.util.concurrent.CopyOnWriteArrayList<String>()
            override suspend fun plain(entry: Entry): Boolean { shown += "plain"; delay(500); return true }
            override suspend fun sorted(entry: Entry, arrival: Arrival, improves: Boolean) = true.also { shown += if (improves) "improved" else "sorted" }
            override suspend fun waiting(entry: Entry) = Unit
        }
        val inbound = Inbound(phone.journal, SmsStore(app), screen, { delay(1_200); ports.index(it) }, Recovery(phone.journal, alarms.recovery), CoroutineScope(Dispatchers.IO))
        inbound.receive(phone.journal.add(phone.sms("Dinner at 8?")))
        assertEquals(listOf("plain", "improved"), screen.shown.toList())
    }

    @Test fun `F17 - two halves of the app work on one message - one row`() {
        val other = Telephony(app, ports, CoroutineScope(Dispatchers.IO), { phone.time }, radio)
        for (round in 1..8) {
            phone.time += minute
            val added = phone.journal.add(phone.sms("Dinner at $round?"))
            val both = CyclicBarrier(2)
            store.before = { if (it == "insert sms/inbox") runCatching { both.await(2, TimeUnit.SECONDS) } }
            listOf(phone.telephony, other).map { phone.launch { it.inbound.receive(added) } }.forEach { it.join(15_000) }
            assertEquals(round, bodies().size)
            assertEquals(1, phone.shown.size, "round $round: ${phone.shown.map { it.tag }}")
        }
    }

    // ---- Settings that come late, role, channels

    @Test fun `F14 - the settings come too late - no download while roaming`() {
        ports.settingsLate = true
        val network = app.getSystemService(TelephonyManager::class.java)
        shadowOf(network).setTelephonyManagerForSubscriptionId(1, network)
        shadowOf(network).setIsNetworkRoaming(true)
        announce()
        assertEquals(0, radio.downloads.size)
        assertEquals(1, store.rows("mms").size)
    }

    @Test fun `F14 - the settings come too late - no text`() {
        ports.settingsLate = true
        receive("Secret plan")
        assertFalse("Secret" in only.text().orEmpty() + only.lines(), only.text())
    }

    @Test fun `F12 - the role is lost - reminders and Not sent stay`() {
        runBlocking { phone.telephony.reminders.run { (Telephony::class.java.getDeclaredField("notifier").apply { isAccessible = true }.get(phone.telephony) as com.dhananjaytech.messages.telephony.notify.Notifier).reminder(Reminder(ReminderId("a"), ReminderKind.OWN, "Milk", phone.time)) } }
        receive("Hello")
        assertEquals(2, phone.shown.size)
        ShadowTelephony.ShadowSms.setDefaultSmsPackage("com.other")
        phone.telephony.refresh()
        assertEquals("Milk", only.title())
        assertEquals(1, phone.all.size, "no empty group stays")
    }

    @Test fun `F13 N12 - a group of channels that is switched off is off`() {
        val channels = Channels(app)
        val id = channels.ensure(ChannelKey.New, null, true)
        assertFalse(channels.isOff(id))
        val group = manager.getNotificationChannelGroup(manager.getNotificationChannel(id).group)
        NotificationChannelGroup::class.java.getMethod("setBlocked", Boolean::class.java).invoke(group, true)
        assertTrue(channels.isOff(id))
    }

    @Test fun `N12 - many categories - Android's limit holds with the group entries`() {
        val categories = listOf(CategoryId.PERSONAL, CategoryId.MONEY, CategoryId.BILLS, CategoryId.TRAVEL, CategoryId.ORDERS, CategoryId.OFFERS, CategoryId("other"), CategoryId("own1"), CategoryId("own2"), CategoryId("own3"))
        for (i in 0 until 40) {
            ports.change = { it.copy(category = categories[i % categories.size]) }
            receive("Hello", from = "+9190000000${10 + i}")
            assertTrue(phone.all.size < 25, "${phone.all.size} after ${i + 1}")
        }
        assertTrue(phone.shown.any { it.notification.title() == "+919000000049" }, "the newest is there")
    }

    // ---- SIM

    private fun twoSims(rule: SimChoice) = settings { it.copy(sims = it.sims.copy(replyWith = rule)) }
    private fun hasReply() = "Reply" in only.buttons()

    @Test fun `F16 N8 - Ask - the answer goes out on the SIM of the message`() {
        twoSims(SimChoice(SimRule.ASK))
        receive("Dinner at 8?", sub = 2)
        tap("Reply", "Yes")
        eventually("sent") { radio.sent.size == 1 }
        assertEquals(2, radio.sent.single().sub)
    }

    @Test fun `F16 N8 - Ask, and the SIM of the message is gone - the app asks`() {
        twoSims(SimChoice(SimRule.ASK))
        phone.sims(1 to "Airtel", 4 to "Vi"); phone.start()
        receive("Dinner at 8?", sub = 2)
        assertFalse(hasReply())
    }

    @Test fun `F16 N8 - the fixed SIM is gone - not the other one`() {
        chat(ASHA, ChatOverrides(simId = SimId(3)))
        receive("Dinner at 8?", sub = 2)
        assertFalse(hasReply())
    }

    @Test fun `N8 - an answer to a call uses the SIM of the chat, not Android's default`() {
        ShadowSmsManager.setDefaultSmsSubscriptionId(1)
        chat(ASHA, ChatOverrides(simId = SimId(2)))
        val call = Intent(TelephonyManager.ACTION_RESPOND_VIA_MESSAGE, Uri.parse("smsto:$ASHA")).putExtra(Intent.EXTRA_TEXT, "Call you later")
        Robolectric.buildService(RespondService::class.java, call).create().startCommand(0, 1)
        eventually("sent") { radio.sent.size == 1 }
        assertEquals(2, radio.sent.single().sub)
    }

    @Test fun `N8 - an answer to a call when the app has just started - the rule is not skipped`() = runBlocking {
        chat(ASHA, ChatOverrides(simId = SimId(2)))
        repeat(5) { round ->
            phone.start().respond(listOf(ASHA), "Call you later", sub = null)
            assertEquals(2, radio.sent.getOrNull(round)?.sub, "start $round")
        }
    }

    @Test fun `N11 - the phone permission is given while the app runs - both SIMs are there`() {
        shadowOf(app).denyPermissions(android.Manifest.permission.READ_PHONE_STATE)
        ShadowSmsManager.setDefaultSmsSubscriptionId(1)
        phone.start()
        eventually("only the default SIM") { phone.telephony.sims.sims.value.size == 1 }
        // Now the app listens for changes; giving a permission is none.
        shadowOf(android.os.Looper.getMainLooper()).idle()
        Thread.sleep(200)
        shadowOf(app).grantPermissions(android.Manifest.permission.READ_PHONE_STATE)
        phone.telephony.refresh()
        eventually("both") { phone.telephony.sims.sims.value.map { it.carrier } == listOf("Airtel", "Jio") }
        phone.sims(2 to "Jio")
        eventually("and it follows changes") { phone.telephony.sims.sims.value.size == 1 }
    }

    @Test fun `F6 - my own number from the settings - a group answer does not come back to me`() {
        settings { it.copy(sims = it.sims.copy(looks = mapOf(1 to SimLook(number = "090000 00010")))) }
        announce()
        fill(Centre.message(phone.time, to = listOf("+919000000010", RAVI), parts = listOf(picture)))
        finish()
        val thread = SmsStore(app).threadId(setOf(ASHA, RAVI))
        assertEquals(thread.toString(), store.rows("mms").single()["thread_id"])
        eventually("the screens see it") { phone.telephony.sims.sims.value.firstOrNull()?.number == "090000 00010" }
    }

    // ---- Picture messages

    @Test fun `F2 - an announcement that cannot be read leaves a message`() {
        push(byteArrayOf(0x8C.toByte(), 0x82.toByte(), 0x98.toByte(), 'T'.code.toByte(), 0, 0x8D.toByte(), 0x92.toByte())) // without an address
        eventually("stored") { bodies() == listOf<String?>("A picture message could not be read") }
        eventually("shown") { phone.shown.size == 1 }
        push(Writer().apply { start(MessageTypes.READ_REPORT, null); header(0x8B).text("x") }.bytes())
        Thread.sleep(300)
        assertEquals(1, bodies().size, "another kind of push is no message")
    }

    @Test fun `N2 F17 - our disk is full - a picture message is no empty SMS, and can still be fetched`() {
        db.writableDatabase.execSQL("CREATE TRIGGER full BEFORE INSERT ON incoming BEGIN SELECT RAISE(ABORT, 'disk full'); END")
        push(Centre.announcement(subject = null))
        eventually("stored") { store.rows("mms").size == 1 }
        assertEquals(0, store.rows("sms").size)
        assertEquals("130", store.rows("mms").single()["m_type"])
        eventually("shown") { only.buttons() == listOf("Download") }
        db.writableDatabase.execSQL("DROP TRIGGER full")
        assertTrue(runBlocking { phone.telephony.download(StoredRef(Store.MMS, 1)) })
        assertEquals("http://mms.example/T1", radio.downloads.single().url)
        fill(message()); finish()
        assertEquals("132", store.rows("mms").single()["m_type"])
    }

    @Test fun `F3 - names from the network are made harmless`() {
        val bad = "../../" + "x".repeat(300) + "\u0001.jpg"
        announce()
        fill(message(parts = arrayOf(PduPart("image/jpeg", byteArrayOf(1), name = bad, contentId = "p", contentLocation = "http://a/b/$bad"))))
        finish()
        val row = store.rows("part").last()
        for (column in listOf("cl", "name", "fn")) {
            val name = row[column]!!
            assertTrue(name.length <= 60 && '/' !in name && name.none { it.isISOControl() } && name.endsWith(".jpg"), "$column: $name")
        }
    }

    @Test fun `F3 - Android's store never takes the picture - it ends, the user sees it, and the file is kept`() {
        store.before = { if (it == "insert mms/#/part") throw IllegalStateException("no such file") }
        announce()
        fill(message()); finish()
        repeat(12) { phone.time += 11 * minute; runBlocking { phone.telephony.resume() } }
        assertNull(phone.alarm(SystemAlarms.RECOVER), "the phone is not woken for ever")
        assertEquals(listOf(false, true), phone.telephony.waitingMms.value.values.single().run { listOf(downloading, failed) })
        store.before = {}
        assertTrue(runBlocking { phone.telephony.download(StoredRef(Store.MMS, 1)) })
        assertEquals("132", store.rows("mms").single()["m_type"], "from the file that is here already")
        assertEquals(1, radio.downloads.size)
    }

    @Test fun `F7 - a repeated announcement keeps one waiting row unless the sender changes`() {
        settings { it.copy(sending = it.sending.copy(autoDownloadMms = false)) }
        announce()
        announce()
        assertEquals(131, androidStatus(radio.answers.single()))
        val location = "http://mms.example/T1"
        announce(Centre.announcement("T2", location = location))
        assertEquals(1, store.rows("mms").size)
        assertEquals(1, phone.shown.size)
        announce(Centre.announcement("T1", from = RAVI, location = location))
        assertEquals(2, store.rows("mms").size)
        assertEquals(2, phone.shown.size)
        assertEquals(2, phone.journal.open().size)
        val note = PduReader.read(Centre.announcement("T1", from = RAVI)) as NotificationInd
        assertEquals(2L, MmsStore(app).findWaiting(note, 1, phone.time, RAVI))
    }

    @Test fun `F8 N9 - an envelope in an envelope, 5,000 times - no memory storm`() {
        var inner = byteArrayOf(1)
        repeat(5_000) {
            inner = Writer().apply {
                uintvar(1); uintvar(1); uintvar(inner.size.toLong()); octet(0x80 or 12) // multipart/mixed
                raw(inner)
            }.bytes()
        }
        val bytes = Centre.head(phone.time, "M1", ASHA, listOf(RAVI)).octet(0x80 or 12).raw(inner).bytes()
        val threads = java.lang.management.ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        PduReader.read(message())
        val before = threads.getThreadAllocatedBytes(Thread.currentThread().id)
        PduReader.read(bytes)
        val used = threads.getThreadAllocatedBytes(Thread.currentThread().id) - before
        assertTrue(used < 5_000_000, "$used bytes for a message of ${bytes.size}")
    }

    @Test fun `N9 - a hundred thousand parts are not a message`() {
        val bytes = Centre.head(phone.time, "M1", ASHA, listOf(RAVI)).octet(0x80 or 12).uintvar(100_000).apply { repeat(100_000) { octet(1); octet(0); octet(0x9E) } }.bytes()
        assertTrue(((PduReader.read(bytes) as? RetrieveConf)?.parts?.size ?: 0) <= 500)
    }

    @Test fun `N9 - a length above 32 bits is wrong, not zero`() {
        val bytes = Centre.head(phone.time, "M1", ASHA, listOf(RAVI)).octet(0x80 or 12).uintvar(1).octet(1).uintvar(0x1_0000_0000L).octet(0x9E).raw(byteArrayOf(1, 2, 3)).bytes()
        assertNull(PduReader.read(bytes))
    }

    @Test fun `N10 - a contact card is a file that can be opened`() {
        val card = "BEGIN:VCARD\nFN:Asha\nEND:VCARD".toByteArray()
        announce()
        fill(message(parts = arrayOf(PduPart("text/x-vCard", card, name = "asha.vcf", contentId = "c", contentLocation = "asha.vcf"))))
        finish()
        val row = store.rows("part").last()
        assertNull(row["text"])
        assertContentEquals(card, store.partFile(row["_id"]!!.toLong()).readBytes())
    }

    @Test fun `N14 - sorting takes long - the message centre is answered and other messages go on`() {
        ports.sorting = { if (it.id == 1L) awaitCancellation() }
        announce()
        fill(message())
        val job = radio.downloads.single()
        phone.launch { phone.telephony.mmsInbound.onDownloaded(job.entry, job.attempt, Activity.RESULT_OK) }
        eventually("answered") { radio.answers.size == 1 }
        eventually("no file stays") { files().none { it.startsWith("in-") } }
        phone.launch { phone.announce(Centre.announcement("T2")) }
        eventually("the next one is fetched") { radio.downloads.size == 2 }
    }

    @Test fun `N14 - killed before the answer to the message centre - answered after the restart`() {
        announce()
        fill(message())
        val job = radio.downloads.single()
        // The store has it and the journal knows; the next thing is the answer.
        phone.journal.stored(job.entry, 1)
        store.change("UPDATE mms SET m_type=132, m_id='M1'")
        phone.start(); runBlocking { phone.telephony.resume() }
        assertEquals(1, radio.answers.size)
        assertTrue(files().none { it.startsWith("in-") })
        assertTrue(phone.journal.open().isEmpty())
    }

    @Test fun `N15 - a single picture needs confirmation from the matching download even after a long pause`() {
        announce()
        val first = radio.downloads.single()
        fill(Centre.single(phone.time, byteArrayOf(1, 2, 3)))
        phone.start(); runBlocking { phone.telephony.resume() }
        assertEquals("130", store.rows("mms").single()["m_type"], "written a moment ago, it may still grow")
        File(app.filesDir, "mms").listFiles()!!.single { it.name.startsWith("in-") }.setLastModified(System.currentTimeMillis() - minute)
        phone.time += 16 * minute
        runBlocking { phone.telephony.resume() }
        assertEquals("130", store.rows("mms").single()["m_type"])
        assertEquals(2, radio.downloads.size)
        fill(Centre.single(phone.time, byteArrayOf(1, 2, 3, 4)))
        finish(first)
        assertTrue(radio.answers.isEmpty())
        assertTrue(store.rows("part").isEmpty())
        finish()
        assertEquals("132", store.rows("mms").single()["m_type"])
        assertEquals(1, radio.answers.size)
        assertEquals(4L, store.partFile(1).length())
    }

    // ---- Pictures that go out

    private fun chunk(type: String, data: ByteArray): ByteArray {
        val body = type.toByteArray() + data
        fun number(value: Long) = ByteArray(4) { (value shr (24 - it * 8)).toByte() }
        return number(data.size.toLong()) + body + number(CRC32().apply { update(body) }.value)
    }

    private fun fitted(bytes: ByteArray, mime: String): PduPart = phone.telephony.fitter.fit(listOf(phone.picked(bytes, mime, "picked")), 0, MmsLimits()).single()

    private fun png(): ByteArray = ByteArrayOutputStream().also { Bitmap.createBitmap(20, 10, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

    @Test fun `N22 - a drawing goes out without place and camera`() {
        val plain = png()
        val header = 8 + 25 // signature and IHDR
        val marked = plain.copyOf(header) + chunk("eXIf", "SECRET-GPS".toByteArray()) + chunk("tEXt", "Camera\u0000SECRET-CAMERA".toByteArray()) + chunk("iTXt", "XML:com.adobe.xmp\u0000SECRET".toByteArray()) + plain.copyOfRange(header, plain.size)
        val sent = fitted(marked, "image/png")
        assertEquals("image/png", sent.mime)
        assertFalse("SECRET" in String(sent.data, Charsets.ISO_8859_1))
        assertEquals(20, BitmapFactory.decodeByteArray(sent.data, 0, sent.data.size).width)
    }

    @Test fun `N22 - a moving picture goes out without comments and still moves`() {
        fun gif(extra: ByteArray): ByteArray {
            val frame = byteArrayOf(0x21, 0xF9.toByte(), 4, 0, 10, 0, 0, 0) + byteArrayOf(0x2C, 0, 0, 0, 0, 1, 0, 1, 0, 0) + byteArrayOf(2, 2, 0x44, 1, 0)
            val loop = byteArrayOf(0x21, 0xFF.toByte(), 11) + "NETSCAPE2.0".toByteArray() + byteArrayOf(3, 1, 0, 0, 0)
            return "GIF89a".toByteArray() + byteArrayOf(1, 0, 1, 0, 0x80.toByte(), 0, 0) + byteArrayOf(0, 0, 0, -1, -1, -1) + loop + extra + frame + frame + byteArrayOf(0x3B)
        }
        val comment = byteArrayOf(0x21, 0xFE.toByte(), 6) + "SECRET".toByteArray() + byteArrayOf(0)
        val xmp = byteArrayOf(0x21, 0xFF.toByte(), 11) + "XMP DataXMP".toByteArray() + byteArrayOf(6) + "SECRET".toByteArray() + byteArrayOf(0)
        val sent = fitted(gif(comment + xmp), "image/gif")
        assertEquals("image/gif", sent.mime)
        assertContentEquals(gif(ByteArray(0)), sent.data)
    }

    @Test fun `N22 - a photo with the name of a drawing is written again`() {
        val photo = ByteArrayOutputStream().also { Bitmap.createBitmap(20, 10, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
        val marked = photo.copyOf(2) + byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0, 8) + "SECRET".toByteArray() + photo.copyOfRange(2, photo.size)
        val sent = fitted(marked, "image/png")
        assertEquals("image/jpeg", sent.mime)
        assertFalse("SECRET" in String(sent.data, Charsets.ISO_8859_1))
    }

    // ---- Notifications

    @Config(sdk = [28])
    @Test fun `N17 - Android 9 cannot ask for the unlock - no Copy on the locked phone`() {
        // The manifest of androidx.core gives it to every app; Robolectric does not.
        shadowOf(app).grantPermissions(app.packageName + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        settings { it.copy(notifications = it.notifications.copy(lockScreen = LockScreenText.HIDE_CODES)) }
        lock(true)
        receive("Your code is 482916", from = "JD-SWIGGY-T")
        assertEquals("Code from JD-SWIGGY-T", only.title())
        assertEquals(emptyList(), only.buttons())
    }

    @Implements(ClipboardManager::class)
    class BrokenClipboard { @Suppress("unused") @Implementation protected fun setPrimaryClip(clip: ClipData) { throw SecurityException("not in the background: ${clip.itemCount}") } }

    @Config(shadows = [BrokenClipboard::class])
    @Test fun `N17 - the copy failed - the notification stays, and the message is unread`() {
        receive("Your code is 482916", from = "JD-SWIGGY-T")
        tap("Copy")
        Thread.sleep(400)
        assertEquals("Copy", only.buttons().first())
        assertEquals("0", store.rows("sms").single()["read"])
    }

    @Test fun `N23 - after an answer the talk is shown, not the bill`() {
        settings { it.copy(notifications = it.notifications.copy(buttons = listOf(NotificationButton.REPLY))) }
        receive("bill of 699")
        assertNotNull(only.bigContentView)
        tap("Reply", "Paid it")
        eventually("the answer") { "Paid it" in only.lines() }
        assertNull(only.bigContentView)
        assertNull(only.contentView)
    }

    @Test fun `N23 - the own sound of a person is switched off - the health check sees it`() {
        chat(ASHA, ChatOverrides(notify = NotifyMode.SOUND, sound = "content://media/bell"))
        receive("Hello")
        manager.getNotificationChannel(only.channelId).importance = NotificationManager.IMPORTANCE_NONE
        assertEquals(HealthResult.PROBLEM, runBlocking { phone.telephony.health.check() }.single { it.check == HealthCheck.NOTIFICATION_SOUND }.result)
    }

    // ---- Health and the database

    @Test fun `N21 - the self-test is never a message`() {
        db.writableDatabase.execSQL("CREATE TRIGGER seen BEFORE INSERT ON incoming BEGIN INSERT OR REPLACE INTO note(name, value) VALUES('seen', '1'); END")
        assertTrue(runBlocking { phone.telephony.health.selfTest() }.journal)
        assertNull(db.note("seen"))
    }

    @Test fun `F17 - the database is damaged - it starts again and the user is told`() {
        val file = app.getDatabasePath(TelephonyDb.FILE)
        db.close()
        File(file.path + "-wal").delete(); File(file.path + "-shm").delete()
        file.writeBytes(ByteArray(20_000) { 7 })
        val fresh = TelephonyDb(app)
        assertNull(fresh.note("x"))
        assertEquals("Scheduled messages may be missing", only.title())
        fresh.close()
    }

    private companion object { const val RIL_SIM_ABSENT = 120 }
    private object MessageTypes { const val READ_REPORT = 136 }
}
