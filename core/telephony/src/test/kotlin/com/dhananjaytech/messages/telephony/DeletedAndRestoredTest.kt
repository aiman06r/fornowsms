package com.dhananjaytech.messages.telephony

import android.app.Activity
import android.app.NotificationManager
import android.net.Uri
import android.provider.Telephony.Sms
import android.telephony.SmsManager
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessagePart
import com.dhananjaytech.messages.model.SendRequest
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.settings.LockScreenText
import com.dhananjaytech.messages.telephony.Phone.Companion.ASHA
import com.dhananjaytech.messages.telephony.Phone.Companion.RAVI
import com.dhananjaytech.messages.telephony.mms.PduPart
import com.dhananjaytech.messages.telephony.notify.ButtonPress
import com.dhananjaytech.messages.telephony.receive.Step
import com.dhananjaytech.messages.telephony.send.Outgoing
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the user deleted stays away, everywhere. What came back from a backup can still be sent. */
@RunWith(RobolectricTestRunner::class)
class DeletedAndRestoredTest {
    private val phone = Phone()
    private val ports get() = phone.ports
    private val store get() = phone.store
    private val radio get() = phone.radio
    private val outbox get() = phone.telephony.outbox
    private val composer get() = phone.telephony.composer!!
    private val only get() = checkNotNull(phone.shown.singleOrNull()) { "not one notification: " + phone.shown.map { it.tag to it.notification.title() } }.notification
    private val day = 86_400_000L

    @After fun stop() = phone.stop()

    private fun receive(body: String, sub: Int, from: String = ASHA) { phone.time += 60_000; runBlocking { phone.deliver(phone.sms(body, from, sub = sub)) } }
    private fun lock(locked: Boolean) = shadowOf(phone.app.getSystemService(android.app.KeyguardManager::class.java)).setKeyguardLocked(locked)
    private fun hideAll() { ports.settingsState.value = ports.settingsState.value.let { it.copy(notifications = it.notifications.copy(lockScreen = LockScreenText.HIDE_ALL)) } }
    private fun storeChanged() = phone.app.contentResolver.notifyChange(Uri.parse("content://mms-sms/"), null)

    /** The index put it into the bin and says so. */
    private fun bin(ref: StoredRef) = runBlocking {
        ports.binned.subscriptionCount.first { it > 0 }
        ports.binned.emit(listOf(ref))
    }
    private fun sms(id: Long) = StoredRef(Store.SMS, id)
    private fun mms(id: Long) = StoredRef(Store.MMS, id)

    // ---- One message of a chat that has more on the screen

    @Test fun `one of two is deleted - its words and its SIM go, the other one stays`() {
        phone.telephony.start()
        receive("Dinner at 8?", 1); receive("The gate is open", 2)
        assertEquals(2, ButtonPress.read(only.intentOf("Reply"))!!.sub)
        bin(sms(2))
        eventually("only the first one") { only.lines() == listOf("Dinner at 8?") }
        assertFalse("gate" in only.readable(), only.readable())
        assertTrue(only.isSilent())
        val reply = assertNotNull(ButtonPress.read(only.intentOf("Reply")))
        assertEquals(1 to listOf(sms(1)), reply.sub to reply.refs)

        receive("Or 9?", 1)
        bin(sms(1))
        eventually("only the last one") { only.lines() == listOf("Or 9?") }
        bin(sms(3))
        eventually("nothing is left") { phone.shown.isEmpty() }
    }

    @Test fun `one is deleted, and the row of the newest one is a message of another chat now - its words and its answer stay out`() {
        phone.telephony.start()
        receive("Dinner at 8?", 1); receive("The gate is open", 1); receive("Come now", 2)
        store.change("UPDATE sms SET address='$RAVI', body='For Asha not' WHERE _id=3")
        bin(sms(1))
        eventually("only the one that is left") { only.lines() == listOf("The gate is open") }
        assertFalse("For Asha not" in only.readable(), only.readable())
        val reply = assertNotNull(ButtonPress.read(only.intentOf("Reply")))
        assertEquals(Triple(listOf(ASHA), 1, listOf(sms(2))), Triple(reply.recipients, reply.sub, reply.refs))
    }

    @Test fun `one of two is deleted by another app`() {
        phone.telephony.start()
        receive("Dinner at 8?", 1); receive("The gate is open", 2)
        store.change("DELETE FROM sms WHERE _id=2"); storeChanged()
        eventually("only the first one") { only.lines() == listOf("Dinner at 8?") }
    }

    @Test fun `one of two is deleted while the phone is locked - it does not come with the unlock`() {
        hideAll(); lock(true)
        phone.telephony.start()
        receive("Dinner at 8?", 1); receive("The gate is open", 2)
        val before = phone.shown.single().postTime to only.extras.getString("messages.stamp")
        bin(sms(2))
        eventually("made anew") { only.extras.getString("messages.stamp") != before.second }
        assertFalse("Dinner" in only.readable() || "gate" in only.readable(), only.readable())
        lock(false)
        phone.app.sendBroadcast(android.content.Intent(android.content.Intent.ACTION_USER_PRESENT))
        eventually("only the first one") { only.lines() == listOf("Dinner at 8?") }
        assertFalse("gate" in only.readable())
    }

    @Test fun `nobody knows the rest - the deleted words go all the same`() {
        phone.telephony.start()
        receive("Dinner at 8?", 1); receive("The gate is open", 2)
        ports.sorting = { error("the index is broken") }
        bin(sms(2))
        eventually("no deleted words") { phone.shown.isEmpty() }
    }

    // ---- After the unlock

    @Test fun `hidden, and the process was gone - both messages are there after the unlock`() {
        hideAll(); lock(true)
        receive("Dinner at 8?", 1); receive("The gate is open", 2)
        lock(false)
        phone.start().start()
        eventually("both") { only.lines() == listOf("Dinner at 8?", "The gate is open") }
        assertTrue(only.isSilent())
        val reply = assertNotNull(ButtonPress.read(only.intentOf("Reply")))
        assertEquals(2 to listOf(sms(1), sms(2)), reply.sub to reply.refs)
    }

    @Test fun `hidden, the process was gone, and the user swiped it away - it does not come back`() {
        hideAll(); lock(true)
        receive("Dinner at 8?", 1); receive("The gate is open", 2)
        lock(false)
        ports.sorting = { phone.app.getSystemService(NotificationManager::class.java).cancelAll() }
        phone.start().start()
        Thread.sleep(500)
        assertTrue(phone.shown.isEmpty())
    }

    // ---- "Not sent"

    private fun notSent(to: String) = runBlocking {
        val item = outbox.submit(Outgoing(listOf(to), "On my way", 1, ports.person(to).id, asMms = false))
        val sent = radio.sent.last()
        outbox.onSmsSent(sent.id, sent.position, 0, sent.attempt, SmsManager.RESULT_ERROR_GENERIC_FAILURE)
        outbox.item(item.id)!!
    }

    @Test fun `a message that was not sent is deleted - its notification goes, another one stays`() {
        phone.telephony.start()
        notSent(ASHA); notSent(RAVI)
        assertEquals(2, phone.shown.size)
        bin(sms(1))
        eventually("only the other one") { only.title() == "Not sent to $RAVI" }
        store.change("INSERT INTO sms(address, body, date, type, read, sub_id) VALUES('$ASHA', 'Other', 1, 1, 0, 1)")
        storeChanged()
        Thread.sleep(700)
        assertEquals("Not sent to $RAVI", only.title())
        store.change("DELETE FROM sms WHERE _id=2"); storeChanged()
        eventually("deleted by another app") { phone.shown.isEmpty() }
    }

    @Test fun `it is deleted on a locked phone - it does not come with the unlock`() {
        hideAll(); lock(true)
        phone.telephony.start()
        notSent(ASHA)
        assertEquals(1, phone.shown.size)
        bin(sms(1))
        eventually("gone") { phone.shown.isEmpty() }
        lock(false)
        phone.app.sendBroadcast(android.content.Intent(android.content.Intent.ACTION_USER_PRESENT))
        Thread.sleep(300)
        assertTrue(phone.shown.isEmpty())
    }

    // ---- A picture message that still loads

    private fun announced() = runBlocking {
        phone.telephony.start()
        phone.announce(Centre.announcement("T1", ASHA, "Beach"))
        ports.indexed[ports.messageId(mms(1))] = Message(ports.messageId(mms(1)), ConversationId("chat:$ASHA"), ASHA, "", phone.time, binnedAt = phone.time)
        bin(mms(1))
        eventually("noted") { phone.journal.isDeleted(phone.journal.open().single().id) }
    }
    private fun loaded() = runBlocking {
        val job = radio.downloads.last()
        val bytes = Centre.message(phone.time, "M1", ASHA, listOf("+919000000010"), listOf(PduPart("image/jpeg", byteArrayOf(1, 2, 3), name = "a.jpg", contentId = "p", contentLocation = "a.jpg")))
        phone.app.contentResolver.openOutputStream(job.into)!!.use { it.write(bytes) }
        phone.telephony.mmsInbound.onDownloaded(job.entry, job.attempt, Activity.RESULT_OK)
    }

    @Test fun `deleted for good while it loads - it does not come back`() {
        announced()
        store.change("DELETE FROM mms")
        phone.start(); phone.telephony.start()
        loaded()
        assertTrue(store.rows("mms").isEmpty())
        assertTrue(phone.shown.isEmpty())
        assertTrue(phone.journal.open().isEmpty())
        assertEquals(1, radio.answers.size, "the message centre may forget it")
        assertTrue(File(phone.app.filesDir, "mms").listFiles()!!.none { it.name.startsWith("in-") })
        runBlocking { phone.announce(Centre.announcement("T1", ASHA, "Beach")) }
        assertTrue(store.rows("mms").isEmpty(), "announced once more")
    }

    @Test fun `deleted for good after a failed download - nothing is loaded again`() {
        announced()
        store.change("DELETE FROM mms")
        val job = radio.downloads.single()
        runBlocking { phone.telephony.mmsInbound.onDownloaded(job.entry, job.attempt, SmsManager.MMS_ERROR_NO_DATA_NETWORK) }
        phone.time += 11 * 60_000
        runBlocking { phone.telephony.resume() }
        assertEquals(1, radio.downloads.size)
        assertTrue(store.rows("mms").isEmpty())
        assertTrue(phone.journal.open().isEmpty())
    }

    @Test fun `it loads while it is in the bin - it stays there, and its picture comes when it is taken out`() {
        announced()
        loaded()
        assertEquals("130", store.rows("mms").single()["m_type"], "the bin still has what the user deleted")
        assertTrue(phone.shown.isEmpty())
        assertEquals(Step.LOCAL, phone.journal.open().single().step)
        val id = ports.messageId(mms(1))
        ports.indexed[id] = ports.indexed.getValue(id).copy(binnedAt = null)
        phone.time += 11 * 60_000
        runBlocking { phone.telephony.resume() }
        assertEquals("132", store.rows("mms").single()["m_type"])
        assertEquals(1, radio.downloads.size)
        assertTrue(phone.journal.open().isEmpty())
    }

    @Test fun `its row went and the user deleted nothing - it comes back`() {
        runBlocking { phone.announce(Centre.announcement("T1", ASHA, "Beach")) }
        store.change("DELETE FROM mms")
        loaded()
        assertEquals("132", store.rows("mms").single()["m_type"])
        assertEquals(1, phone.shown.size)
    }

    /** The user takes it out of the bin again. */
    private fun takenOut() = runBlocking {
        val id = ports.messageId(mms(1))
        ports.indexed[id] = ports.indexed.getValue(id).copy(binnedAt = null)
        ports.restored.subscriptionCount.first { it > 0 }
        ports.restored.emit(listOf(mms(1)))
    }

    @Test fun `taken out of the bin while it loads, and then its row goes - it comes back`() {
        announced()
        takenOut()
        eventually("no note any more") { !phone.journal.isDeleted(phone.journal.open().single().id) }
        store.change("DELETE FROM mms")
        loaded()
        assertEquals("132", store.rows("mms").single()["m_type"])
    }

    @Test fun `the news of the bin comes after the news of Undo - it counts as not deleted`() {
        announced()
        takenOut()
        bin(mms(1))
        Thread.sleep(300)
        assertFalse(phone.journal.isDeleted(phone.journal.open().single().id))
    }

    // ---- The pictures of a scheduled message

    @Test fun `an old scheduled message is cancelled - its picture stays as long as the draft`() {
        val chat = ports.person(ASHA).id
        val bytes = byteArrayOf(1, 2, 3)
        val picture = phone.picked(bytes, "application/pdf", "ticket.pdf")
        val id = runBlocking { composer.send(SendRequest(chat, "The ticket", SimId(1), attachments = listOf(picture), sendAt = phone.time + 40 * day)) }
        // The picture has a name of ours: that of the message, a dash and its place.
        fun pictures() = File(phone.app.filesDir, "mms").listFiles()!!.filter { it.name.startsWith("M") && '-' in it.name }
        assertEquals(1, pictures().size)
        fun age() = pictures().onEach { it.setLastModified(phone.time - 31 * day) }
        fun tick() = runBlocking { outbox.tick() }
        age(); tick()
        runBlocking { composer.cancel(id) }
        val file = ports.drafts.value.getValue(chat).attachments.single()
        ports.drafts.value = emptyMap(); tick()
        assertEquals(1, pictures().size, "its time starts again")
        ports.drafts.value = mapOf(chat to Draft("The ticket", listOf(file)))
        age(); tick()
        assertContentEquals(bytes, phone.app.contentResolver.openInputStream(Uri.parse(file.uri))!!.use { it.readBytes() })
        ports.drafts.value = emptyMap()
        tick()
        assertTrue(pictures().isEmpty(), "nobody needs it any more")
    }

    // ---- "Try again" for a message from a backup

    private fun restored(ref: StoredRef, body: String, vararg parts: MessagePart) {
        val id = ports.messageId(ref)
        ports.indexed[id] = Message(id, ports.person(ASHA).id, ASHA, body, phone.time, outgoing = true, state = DeliveryState.FAILED, parts = parts.toList())
    }
    private val draft get() = ports.drafts.value[ports.person(ASHA).id]

    @Test fun `Try again without a known SIM - the words go into the box, and nothing is sent`() {
        store.change("INSERT INTO sms(address, body, date, type, sub_id, thread_id) VALUES('$ASHA', 'Old', ${phone.time}, 5, -1, 9)")
        restored(sms(1), "Old")
        ports.drafts.value = mapOf(ports.person(ASHA).id to Draft("Bye", simId = SimId(2)))
        repeat(2) { runBlocking { composer.retry(ports.messageId(sms(1))) } }
        assertEquals(Draft("Old\nBye", simId = SimId(2)), draft)
        assertTrue(radio.sent.isEmpty())
        assertNull(outbox.item(sms(1)))
        assertEquals(Sms.MESSAGE_TYPE_FAILED.toString(), store.rows("sms").single()["type"])
    }

    @Test fun `Try again for a picture message from a backup - words and picture go into the box`() {
        store.change("INSERT INTO mms(date, msg_box, m_type, read) VALUES(${phone.time / 1000}, 5, 128, 1)")
        ports.readingMessage = { assertTrue(Thread.currentThread() != phone.app.mainLooper.thread, "the outbox is read on the main thread") }
        restored(mms(1), "Look", MessagePart("1", "application/smil", "content://mms/part/1"), MessagePart("2", "image/jpeg", "content://mms/part/2", "a.jpg", 3), MessagePart("3", "text/plain", "content://mms/part/3"))
        runBlocking { composer.retry(ports.messageId(mms(1))) }
        assertEquals("Look" to listOf("content://mms/part/2"), draft!!.body to draft!!.attachments.map { it.uri })
        assertTrue(radio.mms.isEmpty())
    }

    @Test fun `Try again for a message that went out, and the index does not know it yet - nothing goes into the box`() {
        store.change("INSERT INTO sms(address, body, date, type, sub_id, thread_id) VALUES('$ASHA', 'Old', ${phone.time}, 2, -1, 9)")
        store.change("INSERT INTO mms(date, msg_box, m_type, read) VALUES(${phone.time / 1000}, 2, 128, 1)")
        for (ref in listOf(sms(1), mms(1))) {
            restored(ref, "Old")
            runBlocking { composer.retry(ports.messageId(ref)) }
            assertNull(draft, "$ref")
        }
    }

    @Test fun `Try again for a message that went out puts nothing into the box`() {
        store.change("INSERT INTO sms(address, body, date, type, sub_id, thread_id) VALUES('$ASHA', 'Old', ${phone.time}, 2, -1, 9)")
        restored(sms(1), "Old")
        ports.indexed[ports.messageId(sms(1))] = ports.indexed.getValue(ports.messageId(sms(1))).copy(state = DeliveryState.SENT)
        runBlocking { composer.retry(ports.messageId(sms(1))) }
        assertNull(draft)
        assertTrue(radio.sent.isEmpty())
    }
}
