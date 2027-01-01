package com.dhananjaytech.messages.telephony

import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.telephony.SmsManager
import com.dhananjaytech.messages.model.SendRequest
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.telephony.Phone.Companion.ASHA
import com.dhananjaytech.messages.telephony.Phone.Companion.RAVI
import com.dhananjaytech.messages.telephony.mms.PduReader
import com.dhananjaytech.messages.telephony.mms.SendReq
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** The signature goes under each text of the user exactly once, whichever way the text goes out. */
@RunWith(RobolectricTestRunner::class)
class SignatureTest {
    private val phone = Phone()
    private val radio get() = phone.radio
    private val outbox get() = phone.telephony.outbox
    private val composer get() = phone.telephony.composer!!
    private val chat = phone.ports.person(ASHA)
    private val hour = 3_600_000L

    init { settings() }

    @After fun stop() = phone.stop()

    private fun settings(delay: Int = 0, asMms: Boolean = false) {
        phone.ports.settingsState.value = phone.ports.settingsState.value.let { it.copy(sending = it.sending.copy(signature = " Tara ", delaySeconds = delay, groupAsMms = asMms)) }
    }
    private fun request(body: String = "On my way", at: Long? = null) = SendRequest(chat.id, body, SimId(1), sendAt = at)
    private fun later(ms: Long) { phone.time += ms; runBlocking { outbox.tick() } }
    private val sent get() = radio.sent.map { it.parts.joinToString("") }
    private val once = listOf("On my way\nTara")

    @Test fun `at once, and again after it failed`() {
        runBlocking { composer.send(request()) }
        assertEquals(once, sent)
        val first = radio.sent.single()
        runBlocking { outbox.onSmsSent(first.id, first.position, 0, first.attempt, SmsManager.RESULT_ERROR_GENERIC_FAILURE) }
        runBlocking { composer.retry(phone.ports.messageId(outbox.item(first.id)!!.ref)) }
        assertEquals(once + once, sent)
    }

    @Test fun `a report goes out as the user read it`() {
        runBlocking { composer.send(request().copy(unsigned = true)) }
        assertEquals(listOf("On my way"), sent)
    }

    @Test fun `after the delay, and Undo gives the words without it`() {
        settings(delay = 5)
        runBlocking { composer.send(request()) }
        runBlocking { phone.ports.undo!!.invoke() }
        assertEquals("On my way", phone.ports.drafts.value[chat.id]?.body)
        phone.time += 2_000
        runBlocking { composer.send(request()) }
        later(5_001)
        assertEquals(once, sent)
    }

    @Test fun `scheduled, moved, and cancelled`() {
        val id = runBlocking { composer.send(request(at = phone.time + hour)) }
        runBlocking { composer.reschedule(id, phone.time + 2 * hour) }
        later(2 * hour + 1)
        assertEquals(once, sent)
        val other = runBlocking { composer.send(request("Happy birthday", phone.time + hour)) }
        runBlocking { composer.cancel(other) }
        assertEquals("Happy birthday", phone.ports.drafts.value[chat.id]?.body)
    }

    @Test fun `the answer in a notification, and to a call`() {
        runBlocking { phone.deliver(phone.sms("Dinner at 8?")) }
        val action = phone.shown.single().notification.actions.first { it.title.toString() == "Reply" }
        val intent = Intent(shadowOf(action.actionIntent).savedIntent)
        RemoteInput.addResultsToIntent(action.remoteInputs, intent, Bundle().apply { putCharSequence(action.remoteInputs[0].resultKey, "Yes") })
        phone.app.sendOrderedBroadcast(intent, null)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        eventually("sent") { radio.sent.size == 1 }
        runBlocking { phone.telephony.respond(listOf(ASHA), "Call you later", sub = 1) }
        assertEquals(listOf("Yes\nTara", "Call you later\nTara"), sent)
    }

    @Test fun `a group, one by one and as one message`() {
        val group = phone.ports.group(ASHA, RAVI)
        runBlocking { composer.send(request().copy(conversationId = group.id)) }
        assertEquals(once + once, sent)
        settings(asMms = true)
        phone.time += 2_000
        runBlocking { composer.send(request().copy(conversationId = group.id)) }
        assertEquals(once, words())
    }

    @Test fun `a picture with words, and without`() {
        val picture = phone.picked(byteArrayOf(1, 2, 3), "application/pdf", "ticket.pdf")
        runBlocking { composer.send(request().copy(attachments = listOf(picture))) }
        assertEquals(once, words())
        runBlocking { composer.send(request("").copy(attachments = listOf(picture))) }
        assertEquals(once, words())
    }

    private fun words() = radio.mms.flatMap { mms -> assertIs<SendReq>(PduReader.read(mms.pdu)).parts.filter { it.mime == "text/plain" }.map { it.text } }

    @Test fun `the counter counts it once`() {
        eventually("the settings are read") { composer.cost("x".repeat(20), 0, 1).charsLeftInPart == 160 - 20 - "\nTara".length }
        assertEquals(1, composer.cost("x".repeat(155), 0, 1).smsParts)
        assertEquals(2, composer.cost("x".repeat(156), 0, 1).smsParts)
    }
}
