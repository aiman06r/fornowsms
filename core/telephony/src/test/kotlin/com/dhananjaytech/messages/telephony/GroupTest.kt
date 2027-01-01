package com.dhananjaytech.messages.telephony

import android.app.Activity
import android.app.RemoteInput
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.telephony.TelephonyManager
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.SendRequest
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.SimLook
import com.dhananjaytech.messages.telephony.Phone.Companion.ASHA
import com.dhananjaytech.messages.telephony.Phone.Companion.RAVI
import com.dhananjaytech.messages.telephony.alarm.SystemAlarms
import com.dhananjaytech.messages.telephony.mms.PduPart
import com.dhananjaytech.messages.telephony.mms.PduReader
import com.dhananjaytech.messages.telephony.mms.SendReq
import com.dhananjaytech.messages.telephony.send.RespondService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Several people: one group MMS to all, or one SMS to each. The screen must say before what then happens. */
@RunWith(RobolectricTestRunner::class)
class GroupTest {
    private val phone = Phone()
    private val radio get() = phone.radio
    private val ports get() = phone.ports
    private val composer get() = phone.telephony.composer!!
    private val own = "+919000000010"

    init { ports.settingsState.value = ports.settingsState.value.let { it.copy(sims = it.sims.copy(looks = mapOf(1 to SimLook(number = own)))) } }

    @After fun stop() = phone.stop()

    private fun setting(on: Boolean) { ports.settingsState.value = ports.settingsState.value.let { it.copy(sending = it.sending.copy(groupAsMms = on)) } }

    /** Asha writes a picture message to [to]. The index of the tests puts it into the chat of all of them. */
    private fun pictureTo(vararg to: String): Conversation {
        val others = to.filter { it != own }
        if (others.isNotEmpty()) ports.change = { ports.group(ASHA, *others.toTypedArray()) }
        runBlocking { phone.announce(Centre.announcement()) }
        val job = radio.downloads.last()
        val bytes = Centre.message(phone.time, to = to.toList(), parts = listOf(PduPart("text/plain", "Who comes?".toByteArray(), 106, contentId = "t", contentLocation = "t.txt")))
        phone.app.contentResolver.openOutputStream(job.into)!!.use { it.write(bytes) }
        runBlocking { phone.telephony.mmsInbound.onDownloaded(job.entry, job.attempt, Activity.RESULT_OK) }
        eventually("the message is in Android's store") { phone.store.rows("mms", "msg_box=1 AND m_type=132").size == 1 }
        return if (others.isEmpty()) ports.person(ASHA) else ports.group(ASHA, *others.toTypedArray())
    }

    private fun send(chat: Conversation, at: Long? = null): MessageId = runBlocking { composer.send(SendRequest(chat.id, "Me", SimId(1), sendAt = at)) }
    private fun cost(chat: Conversation?, files: Int = 0) = composer.cost("Me", files, chat?.participants?.size ?: 2, chat?.id).asMms

    private fun oneMms() {
        eventually("one MMS") { radio.mms.size == 1 }
        assertEquals(setOf(ASHA, RAVI), assertIs<SendReq>(PduReader.read(radio.mms.single().pdu)).to.toSet())
        assertTrue(radio.sent.isEmpty(), "nobody gets a private SMS")
    }

    private fun smsToEach() {
        eventually("two SMS") { radio.sent.size == 2 }
        assertEquals(listOf(ASHA, RAVI), radio.sent.map { it.address })
        assertTrue(radio.mms.isEmpty())
    }

    // ---- A new message to two people

    @Test fun `a new message goes as one SMS to each`() {
        val chat = ports.group(ASHA, RAVI)
        assertFalse(cost(null)); assertFalse(cost(chat))
        send(chat); smsToEach()
    }

    @Test fun `a new message with the setting on is one group MMS`() {
        setting(true)
        val chat = ports.group(ASHA, RAVI)
        eventually("said before") { cost(null) && cost(chat) }
        send(chat); oneMms()
    }

    @Test fun `the screen said separate messages - the setting that arrives after the tap makes no group`() {
        val chat = ports.group(ASHA, RAVI)
        setting(true)
        runBlocking { composer.send(SendRequest(chat.id, "Me", SimId(1), asGroup = false)) }
        smsToEach()
    }

    @Test fun `the user chose one group message on the page - the setting stays off`() {
        val chat = ports.group(ASHA, RAVI)
        runBlocking { composer.send(SendRequest(chat.id, "Me", SimId(1), asGroup = true)) }
        oneMms()
        assertFalse(ports.settingsState.value.sending.groupAsMms)
    }

    @Test fun `with a file it is always one MMS`() {
        assertTrue(cost(null, files = 1)); assertTrue(composer.cost("", 1, 1).asMms)
    }

    @Test fun `the screen said separate messages - a group that talks by MMS gets nothing before the user knows`() {
        val chat = pictureTo(own, RAVI)
        assertTrue(runCatching { runBlocking { composer.send(SendRequest(chat.id, "Me", SimId(1), asGroup = false)) } }.isFailure)
        assertTrue(radio.sent.isEmpty() && radio.mms.isEmpty())
        assertTrue(cost(chat), "the next look says so")
        send(chat); oneMms()
    }

    // ---- An answer in a group MMS

    @Test fun `an answer in a group MMS stays a group MMS`() {
        val chat = pictureTo(own, RAVI)
        send(chat); oneMms()
        assertEquals(1, phone.store.rows("mms", "thread_id=${phone.store.rows("mms", "msg_box=1").single()["thread_id"]} AND msg_box<>1").size, "in the same chat")
    }

    @Test fun `the same with the setting on`() {
        setting(true)
        send(pictureTo(own, RAVI)); oneMms()
    }

    @Test fun `the screen knows it as soon as the chat is open - also after a new start of the app`() {
        val chat = pictureTo(own, RAVI)
        assertTrue(cost(chat), "it came while the app was running")
        phone.start()
        runBlocking { composer.draft(chat.id).first() }
        assertTrue(cost(chat))
        assertFalse(cost(null), "a new message to others is not touched")
    }

    @Test fun `fixed - the setting changes nothing here`() {
        fun fixed(chat: Conversation?, files: Int = 0) = composer.cost("Me", files, 2, chat?.id).fixedMms
        val open = ports.group(ASHA, "+919000000003")
        assertTrue(fixed(null, files = 1), "a file")
        val chat = pictureTo(own, RAVI)
        send(chat); oneMms()
        for (on in listOf(true, false)) {
            setting(on)
            eventually("the setting is read") { cost(open) == on }
            assertTrue(fixed(chat), "also when the user wrote last")
            assertFalse(fixed(open)); assertFalse(fixed(null))
        }
        phone.start()
        assertFalse(composer.cost("Me", 0, 1, chat.id).fixedMms, "one person")
        runBlocking { composer.draft(chat.id).first() }
        assertTrue(fixed(chat))
    }

    @Test fun `a scheduled answer in a group MMS`() {
        val chat = pictureTo(own, RAVI)
        send(chat, at = phone.time + 3_600_000)
        assertTrue(radio.mms.isEmpty())
        phone.start()
        phone.time += 3_600_000
        runBlocking { phone.telephony.outbox.tick() }
        oneMms()
    }

    @Test fun `the answer in the notification of a group MMS`() {
        pictureTo(own, RAVI)
        eventually("shown") { phone.shown.singleOrNull()?.notification?.buttons()?.contains("Reply") == true }
        val action = phone.shown.single().notification.actions.first { it.title.toString() == "Reply" }
        val intent = Intent(shadowOf(action.actionIntent).savedIntent)
        RemoteInput.addResultsToIntent(action.remoteInputs, intent, Bundle().apply { putCharSequence(action.remoteInputs[0].resultKey, "Me") })
        phone.app.sendOrderedBroadcast(intent, null)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        oneMms()
    }

    @Test fun `an answer to a call from a group MMS`() {
        pictureTo(own, RAVI)
        val call = Intent(TelephonyManager.ACTION_RESPOND_VIA_MESSAGE, Uri.parse("smsto:$ASHA,$RAVI")).putExtra(Intent.EXTRA_TEXT, "Later").putExtra("subscription", 1)
        Robolectric.buildService(RespondService::class.java, call).create().startCommand(0, 1)
        oneMms()
    }

    // ---- An answer in a chat that the user began as "SMS to each"

    @Test fun `a chat that began as SMS to each stays so`() {
        val chat = ports.group(ASHA, RAVI)
        send(chat)
        radio.sent.clear(); phone.time += 60_000
        // Asha answers, to the user alone. That is no group MMS.
        runBlocking { phone.deliver(phone.sms("Yes")) }
        assertFalse(cost(chat))
        send(chat); smsToEach()
    }

    @Test fun `a chat that began as SMS to each, with the setting on`() {
        val chat = ports.group(ASHA, RAVI)
        send(chat); smsToEach()
        radio.sent.clear(); phone.time += 60_000
        setting(true)
        eventually("said before") { cost(chat) }
        send(chat); oneMms()
    }

    @Test fun `a picture to the user alone makes no group`() {
        val asha = pictureTo(own)
        assertFalse(cost(asha))
        send(asha)
        eventually("an SMS") { radio.sent.map { it.address } == listOf(ASHA) }
        send(ports.group(ASHA, RAVI))
        eventually("SMS to each") { radio.sent.size == 3 }
        assertTrue(radio.mms.isEmpty())
    }

    @Test fun `our own group MMS alone does not decide`() {
        setting(true)
        val chat = ports.group(ASHA, RAVI)
        send(chat); oneMms()
        setting(false); phone.time += 60_000
        eventually("said before") { !cost(chat) }
        send(chat)
        eventually("nobody wrote back yet: the setting counts") { radio.sent.size == 2 }
    }

    @Test fun `Android's store does not answer - the setting counts, and the message is not lost`() {
        val chat = pictureTo(own, RAVI)
        phone.start()
        phone.store.before = { if (it == "query mms") error("busy") }
        val id = send(chat)
        phone.store.before = {}
        assertEquals("Me", phone.telephony.outbox.item(id.value.substringAfter(':').toLong())!!.body)
    }

    @Test fun `the scheduled message keeps its alarm`() {
        send(pictureTo(own, RAVI), at = phone.time + 3_600_000)
        assertEquals(phone.time + 3_600_000, phone.alarm(SystemAlarms.OUTBOX)!!.triggerAtMs)
    }
}
