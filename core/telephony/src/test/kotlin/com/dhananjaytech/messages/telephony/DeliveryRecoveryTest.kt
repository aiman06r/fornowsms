package com.dhananjaytech.messages.telephony

import android.app.Activity
import android.content.Intent
import android.os.UserManager
import android.provider.Telephony.Sms
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.SendError
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.settings.ChatOverrides
import com.dhananjaytech.messages.telephony.Phone.Companion.ASHA
import com.dhananjaytech.messages.telephony.alarm.SystemAlarms
import com.dhananjaytech.messages.telephony.db.TelephonyDb
import com.dhananjaytech.messages.telephony.mms.MmsInbound
import com.dhananjaytech.messages.telephony.mms.MessageType
import com.dhananjaytech.messages.telephony.mms.PduPart
import com.dhananjaytech.messages.telephony.mms.PduReader
import com.dhananjaytech.messages.telephony.mms.RetrieveConf
import com.dhananjaytech.messages.telephony.mms.Writer
import com.dhananjaytech.messages.telephony.notify.Button
import com.dhananjaytech.messages.telephony.notify.ButtonPress
import com.dhananjaytech.messages.telephony.receive.IncomingKind
import com.dhananjaytech.messages.telephony.receive.MmsDeliverReceiver
import com.dhananjaytech.messages.telephony.receive.Recovery
import com.dhananjaytech.messages.telephony.receive.RecoveryAlarm
import com.dhananjaytech.messages.telephony.receive.SmsIntentReader
import com.dhananjaytech.messages.telephony.receive.Step
import com.dhananjaytech.messages.telephony.send.MmsReport
import com.dhananjaytech.messages.telephony.send.OutboxTable
import com.dhananjaytech.messages.telephony.send.Outgoing
import com.dhananjaytech.messages.telephony.send.ReportStatus
import com.dhananjaytech.messages.telephony.send.SendResult
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class DeliveryRecoveryTest {
    private val phone = Phone()
    private val outbox get() = phone.telephony.outbox
    private val radio get() = phone.radio
    private val store get() = phone.store

    @After fun stop() = phone.stop()

    @Test fun `a missing subscription index does not hide the SIM given by the phone`() {
        val intent = Pdus.intent(Pdus.deliver(ASHA, "Dinner?", phone.time), sub = 2)
            .putExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, SubscriptionManager.INVALID_SUBSCRIPTION_ID)
        assertEquals(2, SmsIntentReader.subscription(intent))
    }

    @Test fun `same words and second but distinct multipart references survive redelivery`() = runBlocking {
        fun sms(reference: Byte) = SmsIntentReader.read(Pdus.intent(*listOf("Din", "ner?").mapIndexed { i, text ->
            Pdus.deliver(ASHA, text, phone.time, part = i + 1 to 2).apply { this[23] = reference }
        }.toTypedArray()), "Unreadable", Phone.UNKNOWN)!!
        phone.deliver(sms(7))
        phone.deliver(sms(8))
        phone.deliver(sms(7))
        assertEquals(listOf("Dinner?", "Dinner?"), store.rows("sms").map { it["body"] })
    }

    @Test fun `a sorted SMS releases the broadcast even when the first import blocks the index`() {
        phone.ports.sorting = { awaitCancellation() }
        phone.ports.previewing = {}
        val receiver = phone.launch { phone.deliver(phone.sms("Dinner?")) }
        eventually("sorted") { phone.journal.open().singleOrNull()?.sorted == true }
        receiver.join(2_000)
        assertFalse(receiver.isAlive)
        assertNotNull(phone.alarm(SystemAlarms.RECOVER))
    }

    @Test fun oldRetriesKeepSmsAndMmsDeliveryReportsAfterCleanup() = runBlocking {
        val sms = outbox.submit(Outgoing(listOf(ASHA), "On my way", 1))
        val mms = outbox.submit(Outgoing(listOf(ASHA), "A picture", 1, asMms = true))
        outbox.onSmsSent(sms.id, 0, 0, 1, SmsManager.RESULT_ERROR_GENERIC_FAILURE)
        outbox.onMmsSent(mms.id, 1, SmsManager.MMS_ERROR_NO_DATA_NETWORK, null)
        phone.time += 5 * 86_400_000L
        for (item in listOf(sms, mms)) assertTrue(outbox.retry(item.ref))
        outbox.onSmsSent(sms.id, 0, 0, 2, Activity.RESULT_OK)
        val answer = Writer().apply { start(MessageType.SEND_CONF, "T1"); header(0x92).octet(128); header(0x8B).text("M1") }.bytes()
        outbox.onMmsSent(mms.id, 2, Activity.RESULT_OK, answer)
        outbox.tick()
        outbox.onDelivered(sms.id, 0, 0, 2, ReportStatus.DELIVERED)
        outbox.onMmsDelivered(MmsReport("M1", ASHA, 1, true))
        for (item in listOf(sms, mms)) {
            assertEquals(DeliveryState.DELIVERED, outbox.item(item.id)?.state, item.kind.name)
            assertEquals(item.createdAt, outbox.item(item.id)?.createdAt)
        }
        phone.time += 5 * 86_400_000L
        outbox.tick()
        assertTrue(listOf(sms, mms).all { outbox.item(it.id) == null })
    }

    @Test fun `MMS delivery report before first unlock, and the small storage refuses for a moment`() = report(refuses = true)

    @Test fun `MMS delivery report before first unlock is matched on unlock without a new message alert`() = report(refuses = false)

    @Test fun `killed when a MMS delivery report comes - it counts after the restart`() = runBlocking {
        val item = sentPicture()
        val push = deliveryReport()
        // What the receiver writes down first.
        phone.journal.add(com.dhananjaytech.messages.telephony.mms.MmsInbound.heldReport(push, 1, phone.time)!!, IncomingKind.MMS, push)
        phone.start().resume()
        assertEquals(DeliveryState.DELIVERED, outbox.item(item.id)?.state)
        assertTrue(phone.shown.isEmpty())
    }

    @Test fun `a MMS delivery report is on the disk before anything else`() = runBlocking {
        val item = sentPicture()
        MmsDeliverReceiver().onReceive(phone.app, Intent(Sms.Intents.WAP_PUSH_DELIVER_ACTION).putExtra("data", deliveryReport()).putExtra("subscription", 1))
        eventually("delivered") { outbox.item(item.id)?.state == DeliveryState.DELIVERED }
        assertEquals(1, com.dhananjaytech.messages.telephony.db.TelephonyDb.of(phone.app).readableDatabase.rawQuery("SELECT 1 FROM incoming WHERE kind='MMS'", null).use { it.count })
        eventually("nothing is left to do") { phone.journal.open().isEmpty() }
        assertTrue(phone.shown.isEmpty())
    }

    private suspend fun sentPicture() = outbox.submit(Outgoing(listOf(ASHA), "Dinner?", 1, asMms = true)).also {
        outbox.onMmsSent(it.id, 1, Activity.RESULT_OK, Writer().apply { start(MessageType.SEND_CONF, "T1"); header(0x92).octet(128); header(0x8B).text("M1") }.bytes())
    }

    private fun deliveryReport() = Writer().apply { start(MessageType.DELIVERY_IND, null); header(0x8B).text("M1"); header(0x97).encoded(ASHA); header(0x95).octet(129) }.bytes()

    private fun report(refuses: Boolean) = runBlocking {
        val item = outbox.submit(Outgoing(listOf(ASHA), "Dinner?", 1, asMms = true))
        val answer = Writer().apply {
            start(MessageType.SEND_CONF, "T1"); header(0x92).octet(128); header(0x8B).text("M1")
        }.bytes()
        outbox.onMmsSent(item.id, 1, Activity.RESULT_OK, answer)
        val report = Writer().apply {
            start(MessageType.DELIVERY_IND, null); header(0x8B).text("M1"); header(0x97).encoded(ASHA); header(0x95).octet(129)
        }.bytes()
        val user = shadowOf(phone.app.getSystemService(UserManager::class.java))
        user.setUserUnlocked(false)
        val intent = Intent(Sms.Intents.WAP_PUSH_DELIVER_ACTION).putExtra("data", report).putExtra("subscription", 1)
        // A folder in the place of the file.
        val place = phone.app.createDeviceProtectedStorageContext().getDatabasePath(com.dhananjaytech.messages.telephony.db.TelephonyDb.FILE)
        if (refuses) { place.parentFile!!.mkdirs(); assertTrue(place.mkdir()) }
        MmsDeliverReceiver().onReceive(phone.app, intent)
        if (refuses) { Thread.sleep(500); place.delete() }
        eventually("report kept", limitMs = 9_000) { place.isFile }
        Thread.sleep(300)
        assertTrue(phone.shown.isEmpty())
        user.setUserUnlocked(true)
        phone.start().resume()
        assertEquals(DeliveryState.DELIVERED, outbox.item(item.id)?.state)
        assertTrue(phone.journal.open().isEmpty())
    }

    @Test fun `the alarm service failing after the journal write does not stop delivery`() = runBlocking {
        val alarm = object : RecoveryAlarm {
            override fun arm(delayMs: Long, failures: Int) = throw IllegalStateException()
            override fun disarm() = Unit
        }
        val added = Recovery.note(alarm) { phone.journal.add(phone.sms("Dinner?")) }
        phone.telephony.inbound.receive(assertNotNull(added))
        assertEquals("Dinner?", store.rows("sms").single()["body"])
    }

    @Test fun `no network time and the first copy is still waiting for the store`() = runBlocking {
        val sms = phone.sms("Dinner?", sentAt = 0)
        store.refuses = true
        phone.deliver(sms)
        phone.time += 120_000
        store.refuses = false
        phone.deliver(sms)
        phone.telephony.resume()
        assertEquals(2, store.rows("sms").size)
    }

    @Test fun `no network time - a message from before the unlock is taken over twice`() {
        val sms = phone.sms("Dinner?", sentAt = 0)
        val at = phone.time
        phone.journal.add(sms, at = at)
        phone.time += 120_000
        assertTrue(phone.journal.add(sms, at = at).duplicate)
    }

    @Test fun `an undecodable text part must not splice two numbers into one`() {
        fun part(text: String, i: Int) = Pdus.deliver(ASHA, text, phone.time, part = i to 3)
        // Compressed user data. Android can read the headers but returns no body.
        val middle = part("a", 2).apply { this[11] = 0x28 }
        val intent = Pdus.intent(part("First 123", 1), middle, part("456 last", 3))
        val message = assertNotNull(SmsIntentReader.read(intent, "Unreadable", Phone.UNKNOWN))
        assertEquals("First […] last", message.body)
    }

    @Test fun `the journal recovers while the SMS provider still refuses writes`() = runBlocking {
        store.refuses = true
        phone.telephony.inbound.receiveWithoutJournal(phone.sms("Meet here"), phone.time)
        assertNotNull(phone.alarm(SystemAlarms.RECOVER))
        store.refuses = false
        phone.start().resume()
        assertEquals("Meet here", store.rows("sms").single()["body"])
        assertEquals(1, phone.shown.size)
    }

    @Test fun `recovery of an announcement cannot take the other SIM's waiting row`() = runBlocking {
        val push = Centre.announcement()
        phone.announce(push, 1)
        val second = MmsInbound.announcement(push, 2, phone.time, Phone.UNKNOWN)!!
        phone.journal.add(second, IncomingKind.MMS, push)
        phone.start().resume()
        assertEquals(listOf("1", "2"), store.rows("mms").map { it["sub_id"] })
    }

    private fun message(text: String) = Centre.message(phone.time, parts = listOf(PduPart("text/plain", text.toByteArray())))

    private suspend fun download(bytes: ByteArray) {
        val job = radio.downloads.last()
        phone.app.contentResolver.openOutputStream(job.into)!!.use { it.write(bytes) }
        phone.telephony.mmsInbound.onDownloaded(job.entry, job.attempt, Activity.RESULT_OK)
    }

    @Test fun `two message centres use the same MMS id`() = runBlocking {
        phone.announce(Centre.announcement(), 1)
        download(message("First"))
        phone.announce(Centre.announcement(), 2)
        download(message("Second"))
        assertEquals(listOf("First", "Second"), store.rows("part", "ct='text/plain'").map { it["text"] })
    }

    @Test fun `a successful download missing its last part is not acknowledged`() = runBlocking {
        phone.announce(Centre.announcement())
        val whole = message("Last part")
        val partial = (whole.size - 1 downTo 1).map { whole.copyOf(it) }.first { (PduReader.read(it) as? RetrieveConf)?.whole == false }
        download(partial)
        assertTrue(radio.answers.isEmpty())
        phone.telephony.resume()
        download(whole)
        assertEquals("Last part", store.rows("part", "ct='text/plain'").single()["text"])
    }

    @Test fun `an envelope that stays short is shown when the user asks for it after four tries`() = runBlocking {
        phone.announce(Centre.announcement())
        val whole = Centre.message(phone.time, parts = listOf("First", "Second").map { PduPart("text/plain", it.toByteArray()) })
        val partial = (whole.size - 1 downTo 1).map { whole.copyOf(it) }.first { (PduReader.read(it) as? RetrieveConf)?.whole == false }
        repeat(4) { download(partial); phone.time += 16 * 60_000; phone.telephony.resume() }
        assertEquals(4, radio.downloads.size)
        assertEquals(Step.ON_DEMAND, phone.journal.open().single().step)
        assertTrue(store.rows("part").isEmpty())
        assertTrue(phone.telephony.download(StoredRef(Store.MMS, 1)))
        download(partial)
        assertEquals(listOf("First"), store.rows("part", "ct='text/plain'").map { it["text"] })
        assertTrue(phone.telephony.waitingMms.value.getValue(StoredRef(Store.MMS, 1)).failed)
        assertTrue(phone.telephony.download(StoredRef(Store.MMS, 1)))
        download(whole)
        assertEquals(listOf("First", "Second"), store.rows("part", "ct='text/plain'").map { it["text"] })
        assertTrue(phone.journal.open().isEmpty())
    }

    @Test fun `an envelope that announces no parts is complete`() = runBlocking {
        phone.announce(Centre.announcement())
        download(Centre.message(phone.time, parts = emptyList(), layout = false))
        assertEquals(1, radio.downloads.size)
        assertTrue(phone.journal.open().isEmpty())
    }

    @Test fun `downloads that never call back stop after four tries`() = runBlocking {
        phone.announce(Centre.announcement())
        repeat(4) { phone.time += 16 * 60_000; phone.telephony.resume() }
        assertEquals(4, radio.downloads.size)
        assertEquals(Step.ON_DEMAND, phone.journal.open().single().step)
        assertTrue(phone.telephony.download(StoredRef(Store.MMS, 1)))
        download(message("After a tap"))
        assertTrue(phone.journal.open().isEmpty())
    }

    @Test fun `a lost download respects the new download setting at reboot`() = runBlocking {
        phone.announce(Centre.announcement())
        val all = phone.ports.settingsState.value
        phone.ports.settingsState.value = all.copy(sending = all.sending.copy(autoDownloadMms = false))
        phone.bootCount++
        phone.start().resume()
        assertEquals(1, radio.downloads.size)
        assertEquals(Step.ON_DEMAND, phone.journal.open().single().step)
    }

    @Test fun `a failed duplicate check does not store or acknowledge a second MMS`() = runBlocking {
        phone.announce(Centre.announcement())
        download(message("First"))
        phone.announce(Centre.announcement("T2"))
        store.before = { if (it == "query mms") error("busy") }
        download(message("First"))
        assertEquals(1, radio.answers.size)
        store.before = {}
        phone.start().resume()
        assertEquals(1, store.rows("mms").size)
        assertEquals(2, radio.downloads.size)
    }

    @Test fun `the journal recovers while the MMS provider still refuses writes`() = runBlocking {
        val push = Centre.announcement()
        val sms = MmsInbound.announcement(push, 2, phone.time, Phone.UNKNOWN)!!
        store.refuses = true
        phone.telephony.mmsInbound.receiveWithoutJournal(sms, push, phone.time)
        store.refuses = false
        phone.start().resume()
        assertEquals(2, radio.downloads.single().sub)
        assertEquals(1, store.rows("mms").size)
    }

    private suspend fun longSms() = outbox.submit(Outgoing(listOf(ASHA), "a".repeat(200), 1)).id

    private suspend fun noService(id: Long) {
        repeat(2) { part -> outbox.onSmsSent(id, 0, part, 1, SmsManager.RESULT_ERROR_NO_SERVICE) }
    }

    private suspend fun assertNoRepeat(id: Long) {
        phone.time += 16_000
        phone.start().outbox.tick()
        assertEquals(1, radio.sent.size)
        assertEquals(DeliveryState.FAILED, outbox.item(id)?.state)
    }

    @Test fun `a second callback cannot make a sent part be sent again`() = runBlocking {
        val id = longSms()
        outbox.onSmsSent(id, 0, 0, 1, Activity.RESULT_OK)
        noService(id)
        assertNoRepeat(id)
    }

    @Test fun `a second failure does not send an unclear part again`() = runBlocking {
        val id = longSms()
        outbox.onSmsSent(id, 0, 0, 1, SmsManager.RESULT_ERROR_GENERIC_FAILURE)
        noService(id)
        assertNoRepeat(id)
    }

    @Test fun `a late failure cannot undo confirmed delivery`() = runBlocking {
        val id = outbox.submit(Outgoing(listOf(ASHA), "Dinner?", 2)).id
        outbox.onDelivered(id, 0, 0, 1, ReportStatus.DELIVERED)
        outbox.onDelivered(id, 0, 0, 1, ReportStatus.FAILED)
        assertEquals(DeliveryState.DELIVERED, outbox.item(id)?.state)
    }

    @Test fun `a partial delivery report after no service sends nothing again`() = runBlocking {
        val id = longSms()
        noService(id)
        outbox.onDelivered(id, 0, 0, 1, ReportStatus.DELIVERED)
        assertNoRepeat(id)
    }

    @Test fun `a part delivered before the last answer sends nothing again`() = runBlocking {
        val id = longSms()
        outbox.onDelivered(id, 0, 0, 1, ReportStatus.DELIVERED)
        noService(id)
        assertNoRepeat(id)
    }

    @Test fun `a late success for one part sends nothing again`() = runBlocking {
        val id = longSms()
        noService(id)
        outbox.onSmsSent(id, 0, 0, 1, Activity.RESULT_OK)
        assertNoRepeat(id)
    }

    @Test fun `a late success of the whole message counts`() = runBlocking {
        val id = outbox.submit(Outgoing(listOf(ASHA), "Dinner?", 2)).id
        outbox.onSmsSent(id, 0, 0, 1, SmsManager.RESULT_ERROR_NO_SERVICE)
        outbox.onSmsSent(id, 0, 0, 1, Activity.RESULT_OK)
        phone.time += 16_000
        phone.start().outbox.tick()
        assertEquals(1, radio.sent.size)
        assertEquals(DeliveryState.SENT, outbox.item(id)?.state)
    }

    @Test fun `killed after a late success is on disk and before anything else`() = runBlocking {
        val id = longSms()
        noService(id)
        OutboxTable(TelephonyDb.of(phone.app), { phone.time }, { phone.bootCount }).partSent(id, 0, 0, 1, SendResult.ofSms(Activity.RESULT_OK, false))
        assertNoRepeat(id)
    }

    @Test fun `a report without a delivery sends nothing again, and the user can repeat it`() = runBlocking {
        val id = longSms()
        noService(id)
        outbox.onDelivered(id, 0, 1, 1, ReportStatus.WAITING)
        assertNoRepeat(id)
        assertTrue(outbox.retry(StoredRef(Store.SMS, 1)))
        assertEquals(2, radio.sent.size)
    }

    @Test fun `a failed report before the last answer sends nothing again`() = runBlocking {
        val id = longSms()
        outbox.onDelivered(id, 0, 0, 1, ReportStatus.FAILED)
        noService(id)
        assertNoRepeat(id)
    }

    @Test fun `killed after recording no service - not sent, and nothing goes out again`() = runBlocking {
        val id = outbox.submit(Outgoing(listOf(ASHA), "Dinner?", 2)).id
        val table = OutboxTable(TelephonyDb.of(phone.app), { phone.time }, { phone.bootCount })
        table.partSent(id, 0, 0, 1, SendResult.ofSms(SmsManager.RESULT_ERROR_NO_SERVICE, false))
        phone.start().outbox.tick()
        assertNoRepeat(id)
        assertEquals(SendError.NO_SERVICE, outbox.item(id)?.error)
    }

    @Test fun `Android refuses only the delivery status update`() = runBlocking {
        val id = outbox.submit(Outgoing(listOf(ASHA), "Dinner?", 1)).id
        outbox.onSmsSent(id, 0, 0, 1, Activity.RESULT_OK)
        var first = true
        store.before = { if (it == "update sms/#") { store.refuses = first; first = false } }
        outbox.onDelivered(id, 0, 0, 1, ReportStatus.DELIVERED)
        store.before = {}
        store.refuses = false
        phone.start().outbox.tick()
        assertEquals(Sms.STATUS_COMPLETE.toString(), store.rows("sms").single()["status"])
        assertEquals(1, radio.sent.size)
    }

    private fun fixedSimGone() {
        val chat = phone.ports.person(ASHA)
        phone.ports.settingsState.value = phone.ports.settingsState.value.copy(chats = mapOf(chat.id to ChatOverrides(simId = SimId(2))))
        phone.sims(1 to "Airtel")
    }

    @Test fun `a call reply does not fall back to the call SIM when the chat SIM was removed`() = runBlocking {
        fixedSimGone()
        phone.telephony.respond(listOf(ASHA), "Call later", 1)
        assertTrue(radio.sent.isEmpty())
    }

    @Test fun `Try again that fails at once keeps its notification`() = runBlocking {
        val id = outbox.submit(Outgoing(listOf(ASHA), "Dinner?", 2)).id
        outbox.onSmsSent(id, 0, 0, 1, SmsManager.RESULT_ERROR_GENERIC_FAILURE)
        phone.sims(1 to "Airtel")
        phone.telephony.buttons.press(ButtonPress(Button.RETRY, "failed:$id", refs = listOf(StoredRef(Store.OUTBOX, id))))
        assertEquals("failed:$id", phone.shown.single().tag)
        phone.sims(1 to "Airtel", 2 to "Jio")
        phone.telephony.buttons.press(ButtonPress(Button.RETRY, "failed:$id", refs = listOf(StoredRef(Store.OUTBOX, id))))
        assertTrue(phone.shown.isEmpty())
        assertEquals(listOf(2, 2), radio.sent.map { it.sub })
    }

    @Test fun `the sole remaining SIM cannot replace a missing SIM in a notification`() = runBlocking {
        fixedSimGone()
        phone.deliver(phone.sms("Dinner?"))
        assertFalse("Reply" in phone.shown.single().notification.buttons())
    }
}
