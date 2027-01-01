package com.dhananjaytech.messages.telephony

import android.app.Activity
import android.app.AlarmManager
import android.provider.Telephony.Sms
import android.telephony.SmsManager
import com.dhananjaytech.messages.fake.FakeData
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.SendError
import com.dhananjaytech.messages.model.SendRequest
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.TimePassedException
import com.dhananjaytech.messages.telephony.Phone.Companion.ASHA
import com.dhananjaytech.messages.telephony.Phone.Companion.RAVI
import com.dhananjaytech.messages.telephony.alarm.SystemAlarms
import com.dhananjaytech.messages.telephony.send.Outbox
import com.dhananjaytech.messages.telephony.send.OutboxItem
import com.dhananjaytech.messages.telephony.send.Outgoing
import com.dhananjaytech.messages.telephony.send.Phase
import com.dhananjaytech.messages.telephony.send.ReportStatus
import com.dhananjaytech.messages.telephony.send.RespondService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowAlarmManager
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A message goes to exactly the chosen people on exactly the chosen SIM, once. */
@RunWith(RobolectricTestRunner::class)
class SendTest {
    private val phone = Phone()
    private val radio get() = phone.radio
    private val outbox get() = phone.telephony.outbox
    private val composer get() = phone.telephony.composer!!
    private val minute = 60_000L

    @After fun stop() = phone.stop()

    private fun send(body: String = "On my way", vararg to: String = arrayOf(ASHA), change: (Outgoing) -> Outgoing = { it }): OutboxItem =
        runBlocking { outbox.submit(change(Outgoing(to.toList(), body, sub = 1, conversationId = phone.ports.person(ASHA).id))) }

    private fun item(item: OutboxItem) = outbox.item(item.id)!!
    private fun row() = phone.store.rows("sms").single()
    private fun answer(sent: FakeRadio.Sent, code: Int = Activity.RESULT_OK, part: Int = 0) = runBlocking { outbox.onSmsSent(sent.id, sent.position, part, sent.attempt, code) }
    private fun settings(change: (com.dhananjaytech.messages.model.settings.SendSettings) -> com.dhananjaytech.messages.model.settings.SendSettings) {
        phone.ports.settingsState.value = phone.ports.settingsState.value.let { it.copy(sending = change(it.sending)) }
    }

    @Test fun `sent and delivered`() {
        val item = send()
        assertEquals(FakeRadio.Sent(1, ASHA, listOf("On my way"), item.id, 0, 1), radio.sent.single())
        assertEquals(Sms.MESSAGE_TYPE_OUTBOX.toString(), row()["type"])
        assertEquals(DeliveryState.SENDING, item(item).state)
        answer(radio.sent.single())
        assertEquals(Sms.MESSAGE_TYPE_SENT.toString(), row()["type"])
        assertEquals(DeliveryState.SENT, item(item).state)
        runBlocking { outbox.onDelivered(item.id, 0, 0, 1, ReportStatus.DELIVERED) }
        assertEquals(DeliveryState.DELIVERED, item(item).state)
        assertEquals(Sms.STATUS_COMPLETE.toString(), row()["status"])
        assertNull(phone.alarm(SystemAlarms.OUTBOX), "nothing is open")
        assertTrue(phone.shown.isEmpty())
    }

    @Test fun `a long message is delivered only when every part is`() {
        val item = send("x".repeat(400))
        assertEquals(3, radio.sent.single().parts.size)
        answer(radio.sent.single(), part = 0); answer(radio.sent.single(), part = 1)
        assertEquals(DeliveryState.SENDING, item(item).state)
        answer(radio.sent.single(), part = 2)
        assertEquals(DeliveryState.SENT, item(item).state)
        runBlocking { outbox.onDelivered(item.id, 0, 0, 1, ReportStatus.DELIVERED); outbox.onDelivered(item.id, 0, 1, 1, ReportStatus.DELIVERED) }
        assertEquals(DeliveryState.SENT, item(item).state)
        runBlocking { outbox.onDelivered(item.id, 0, 2, 1, ReportStatus.DELIVERED) }
        assertEquals(DeliveryState.DELIVERED, item(item).state)
    }

    @Test fun `passed on or replaced is no proof of a delivery, but it was sent`() {
        val item = send("x".repeat(200))
        answer(radio.sent.single(), part = 0)
        fun report(part: Int, status: Int) = runBlocking { outbox.onDelivered(item.id, 0, part, 1, ReportStatus.of(status)) }
        report(0, 0); report(1, 1)
        assertEquals(DeliveryState.SENT, item(item).state, "the centre has the last part")
        report(1, 2)
        assertEquals(DeliveryState.SENT, item(item).state)
        report(1, 0)
        assertEquals(DeliveryState.DELIVERED, item(item).state)
    }

    // ---- The process dies at each step

    /** Dies in [hook], starts again after [later], and says how often Android got the message. */
    private fun dieAndCount(hook: (() -> Unit) -> Unit, later: Long, reboot: Boolean = false): OutboxItem {
        hook { phone.kill() }
        phone.launch { outbox.submit(Outgoing(listOf(ASHA), "On my way", 1)) }
        phone.awaitKill()
        phone.store.before = {}; phone.store.after = {}; radio.before = {}; radio.after = {}
        phone.time += later
        if (reboot) phone.bootCount++
        phone.start()
        runBlocking { outbox.tick(); outbox.tick() }
        return outbox.item(1)!!
    }

    @Test fun `killed before the hand-over to Android - it is sent once after the restart`() {
        dieAndCount({ die -> phone.store.after = { if (it == "insert sms") die() } }, later = 1_000)
        assertEquals(1, radio.sent.size)
        assertEquals(1, phone.store.rows("sms").size, "no second row")
    }

    @Test fun `killed in the hand-over, before Android took it - never sent by itself, shown as not sent`() {
        val item = dieAndCount({ die -> radio.before = { die() } }, later = 2 * minute)
        assertEquals(0, radio.sent.size)
        assertEquals(DeliveryState.FAILED, item.state)
        assertEquals(Sms.MESSAGE_TYPE_FAILED.toString(), row()["type"])
        assertEquals("Not sent to $ASHA", phone.shown.single().notification.title())
    }

    @Test fun `killed after Android took it - never a second time, and the late answer counts`() {
        val item = dieAndCount({ die -> radio.after = { die() } }, later = 1_000)
        assertEquals(1, radio.sent.size)
        assertEquals(DeliveryState.SENDING, item.state)
        answer(radio.sent.single())
        assertEquals(DeliveryState.SENT, item(item).state)
    }

    @Test fun `the phone restarts while sending - the user decides, no second message`() {
        val item = dieAndCount({ die -> radio.after = { die() } }, later = 1_000, reboot = true)
        assertEquals(1, radio.sent.size)
        assertEquals(DeliveryState.FAILED, item.state)
    }

    @Test fun `an answer that never comes ends as not sent after ten minutes`() {
        val item = send()
        phone.time += 9 * minute
        runBlocking { outbox.tick() }
        assertEquals(DeliveryState.SENDING, item(item).state)
        phone.time += 2 * minute
        runBlocking { outbox.tick() }
        assertEquals(DeliveryState.FAILED, item(item).state)
        assertEquals(1, radio.sent.size)
        answer(radio.sent.single())
        assertEquals(DeliveryState.SENT, item(item).state, "a very late yes is still a yes")
        assertTrue(phone.shown.isEmpty(), "and the warning goes")
    }

    @Test fun `ten restarts send once`() {
        send()
        repeat(10) { phone.start(); runBlocking { outbox.tick() } }
        assertEquals(1, radio.sent.size)
    }

    // ---- Failures and retry

    @Test fun `no network - told at once, and nothing goes out again without a tap`() {
        val item = send()
        answer(radio.sent[0], SmsManager.RESULT_ERROR_NO_SERVICE)
        assertEquals(DeliveryState.FAILED to SendError.NO_SERVICE, item(item).state to item(item).error)
        assertEquals("Not sent to $ASHA", phone.shown.single().notification.title())
        assertNull(phone.alarm(SystemAlarms.OUTBOX), "nothing is planned")
        repeat(5) { phone.time += 30 * minute; phone.start(); runBlocking { outbox.tick() } }
        assertEquals(1, radio.sent.size)
        runBlocking { composer.retry(phone.ports.messageId(item(item).ref)) }
        assertEquals(listOf(1, 2), radio.sent.map { it.attempt })
    }

    @Test fun `airplane mode - told at once, sent after the retry`() {
        radio.airplane = true
        val item = send()
        answer(radio.sent[0], SmsManager.RESULT_ERROR_RADIO_OFF)
        assertEquals(SendError.AIRPLANE_MODE, item(item).error)
        assertEquals("Airplane mode is on. On my way", phone.shown.single().notification.text())
        radio.airplane = false
        runBlocking { composer.retry(phone.ports.messageId(StoredRef(Store.OUTBOX, item.id))) }
        assertEquals(2, radio.sent.size)
        assertEquals(1, radio.sent[1].sub)
        answer(radio.sent[1])
        assertEquals(DeliveryState.SENT, item(item).state)
        assertEquals(1, phone.store.rows("sms").size, "the same row")
        assertTrue(phone.shown.isEmpty(), "the warning goes")
    }

    @Test fun `an unclear failure is not repeated by itself`() {
        val item = send()
        answer(radio.sent[0], SmsManager.RESULT_ERROR_GENERIC_FAILURE)
        phone.time += 10 * minute; runBlocking { outbox.tick() }
        assertEquals(1, radio.sent.size)
        assertEquals(DeliveryState.FAILED, item(item).state)
    }

    @Test fun `one part went out - the rest is not repeated by itself`() {
        val item = send("x".repeat(200))
        answer(radio.sent[0], part = 0)
        answer(radio.sent[0], SmsManager.RESULT_ERROR_NO_SERVICE, part = 1)
        assertEquals(DeliveryState.FAILED, item(item).state)
        assertEquals(1, radio.sent.size)
    }

    @Test fun `a late answer of the first try does not touch the second`() {
        val item = send()
        answer(radio.sent[0], SmsManager.RESULT_ERROR_NO_SERVICE)
        runBlocking { outbox.retry(item(item).ref) }
        answer(radio.sent[0], SmsManager.RESULT_ERROR_GENERIC_FAILURE)
        assertEquals(DeliveryState.SENDING, item(item).state)
    }

    @Test fun `Android refuses the call`() {
        radio.before = { throw SecurityException() }
        assertEquals(DeliveryState.FAILED, item(send()).state)
    }

    @Test fun `Android's store refuses - nothing is sent without a trace`() {
        phone.store.refuses = true
        val item = send()
        assertEquals(0, radio.sent.size)
        assertEquals(DeliveryState.FAILED, item(item).state)
        phone.store.refuses = false
        runBlocking { outbox.retry(StoredRef(Store.OUTBOX, item.id)) }
        assertEquals(1, radio.sent.size)
    }

    @Test fun `not the default app`() {
        org.robolectric.shadows.ShadowTelephony.ShadowSms.setDefaultSmsPackage("com.other")
        assertEquals(SendError.NOT_DEFAULT_APP, item(send()).error)
        assertEquals(0, radio.sent.size)
    }

    // ---- SIM

    @Test fun `the SIM is gone - it never goes out on the other one`() {
        phone.sims(2 to "Jio")
        val item = send()
        assertEquals(SendError.NO_SIM, item(item).error)
        assertEquals(0, radio.sent.size)
        assertEquals("1", row()["sub_id"])
    }

    @Test fun `the SIM leaves between two tries`() {
        val item = send()
        answer(radio.sent[0], SmsManager.RESULT_ERROR_NO_SERVICE)
        phone.sims(2 to "Jio")
        runBlocking { outbox.retry(item(item).ref) }
        assertEquals(1, radio.sent.size)
        assertEquals(SendError.NO_SIM, item(item).error)
    }

    // ---- Several people

    @Test fun `separate SMS - each person has an own result, and a retry reaches only who missed it`() {
        val item = send("Hi", ASHA, RAVI) { it.copy(asMms = false) }
        assertEquals(listOf(ASHA, RAVI), radio.sent.map { it.address })
        assertEquals("$ASHA;$RAVI", row()["address"], "one row in the group's chat")
        answer(radio.sent[0])
        answer(radio.sent[1], SmsManager.RESULT_ERROR_GENERIC_FAILURE)
        assertEquals(DeliveryState.FAILED, item(item).state)
        runBlocking { outbox.retry(item(item).ref) }
        assertEquals(listOf(ASHA, RAVI, RAVI), radio.sent.map { it.address })
    }

    @Test fun `many people - not more than Android allows in a minute`() {
        val people = (10..49).map { "+9190000000$it" }
        val item = send("Hi", *people.toTypedArray()) { it.copy(asMms = false) }
        assertEquals(Outbox.PARTS_PER_MINUTE, radio.sent.size)
        phone.time += minute + 1; runBlocking { outbox.tick() }
        assertEquals(people, radio.sent.map { it.address })
        assertEquals(DeliveryState.SENDING, item(item).state)
    }

    // ---- Send delay

    @Test fun `the undo stops it and gives the text back`() = runBlocking {
        settings { it.copy(delaySeconds = 5, signature = "Tara") }
        val chat = phone.ports.person(ASHA)
        phone.ports.saveDraft(chat.id, Draft("On my way"))
        val id = composer.send(SendRequest(chat.id, "On my way", SimId(1)))
        assertEquals(0, radio.sent.size)
        assertEquals(DeliveryState.HELD, phone.telephony.unsent().single().state)
        assertNull(phone.ports.drafts.value[chat.id])
        phone.ports.undo!!.invoke()
        assertEquals("On my way", phone.ports.drafts.value[chat.id]!!.body, "without the signature")
        phone.time += 10_000; outbox.tick()
        assertEquals(0, radio.sent.size)
        assertTrue(phone.telephony.unsent().isEmpty())
        composer.cancel(id) // Again is harmless.
    }

    @Test fun `the undo comes too late`() = runBlocking {
        settings { it.copy(delaySeconds = 5) }
        val chat = phone.ports.person(ASHA)
        composer.send(SendRequest(chat.id, "On my way", SimId(1)))
        phone.time += 5_001; outbox.tick()
        assertEquals(1, radio.sent.size)
        phone.ports.undo!!.invoke()
        assertNull(phone.ports.drafts.value[chat.id])
        assertEquals(1, phone.store.rows("sms").size)
    }

    @Test fun `undo and the end of the delay in the same moment - one of them wins`() {
        repeat(20) { round ->
            val item = send("Round $round") { it.copy(holdMs = 5_000) }
            phone.time += 5_001
            val before = radio.sent.size
            var stopped = false
            runBlocking(kotlinx.coroutines.Dispatchers.IO) { launch { outbox.tick() }; launch { stopped = outbox.cancel(item.id) != null } }
            assertEquals(if (stopped) 0 else 1, radio.sent.size - before)
        }
    }

    @Test fun `a new text written during the delay is kept with the old one`() = runBlocking {
        settings { it.copy(delaySeconds = 5) }
        val chat = phone.ports.person(ASHA)
        composer.send(SendRequest(chat.id, "First", SimId(1)))
        phone.ports.saveDraft(chat.id, Draft("Second"))
        phone.ports.undo!!.invoke()
        assertEquals("First\nSecond", phone.ports.drafts.value[chat.id]!!.body)
    }

    @Test fun `killed during the delay - sent soon after, but not hours later`() {
        val soon = send("Soon") { it.copy(holdMs = 5_000) }
        phone.time += 20_000
        phone.start(); runBlocking { outbox.tick() }
        assertEquals(1, radio.sent.size)
        assertEquals(DeliveryState.SENDING, item(soon).state)

        val late = send("I am at the door") { it.copy(holdMs = 5_000) }
        phone.time += 3 * 60 * minute
        phone.start(); runBlocking { outbox.tick() }
        assertEquals(1, radio.sent.size)
        assertEquals(DeliveryState.FAILED, item(late).state)
    }

    @Test fun `a double tap sends once`() = runBlocking {
        val chat = phone.ports.person(ASHA)
        val request = SendRequest(chat.id, "On my way", SimId(1))
        assertEquals(composer.send(request), composer.send(request))
        assertEquals(1, radio.sent.size)
        phone.time += 5_000
        composer.send(request)
        assertEquals(2, radio.sent.size, "the same text a little later is meant")
    }

    /** The app can end right after the outbox has a new message. The page's own copy must then not come back and be sent again. */
    @Test fun `a new message that was accepted is known, whatever happens to it since`() {
        val chat = phone.ports.person(ASHA)
        val request = SendRequest(chat.id, "On my way", SimId(1), fromDraft = false, session = "a")
        runBlocking {
            assertFalse(composer.wasSent("a"))
            assertFailsWith<TimePassedException> { composer.send(request.copy(sendAt = phone.time - 1)) }
            assertFalse(composer.wasSent("a"), "it was refused")
        }
        phone.store.after = { if (it == "insert sms") phone.kill() }
        phone.launch { composer.send(request) }
        phone.awaitKill()
        phone.store.after = {}
        phone.start()
        assertTrue(runBlocking { composer.wasSent("a") }, "the end of the app")
        settings { it.copy(delaySeconds = 5) }
        runBlocking {
            val id = composer.send(request.copy(body = "Later", session = "b"))
            composer.cancel(id)
            assertTrue(composer.wasSent("b"), "stopped: its text is a draft of the chat now")
            assertFalse(composer.wasSent("c"))
        }
        phone.time += 100L * 86_400_000
        runBlocking { outbox.tick() }
        assertTrue(runBlocking { composer.wasSent("a") }, "the outbox was cleaned")
    }

    @Test fun `the same operation sends once, also after a restart`() {
        send { it.copy(operation = "reply:7") }
        phone.start()
        send { it.copy(operation = "reply:7") }
        assertEquals(1, radio.sent.size)
    }

    // ---- Scheduled

    private fun schedule(at: Long) = send("Happy birthday") { it.copy(sendAt = at) }

    @Test fun `scheduled - exact alarm, survives the restart, sent once at its time`() {
        val at = phone.time + 8 * 60 * minute
        val item = schedule(at)
        assertEquals(Phase.SCHEDULED, item.phase)
        val alarm = phone.alarm(SystemAlarms.OUTBOX)!!
        assertEquals(at, alarm.triggerAtMs)
        assertTrue(alarm.isAllowWhileIdle)
        assertEquals(0L, alarm.windowLengthMs)
        assertEquals(0, phone.store.rows("sms").size, "not in Android's store before it is sent")

        phone.bootCount++
        phone.time = at - minute
        phone.start(); runBlocking { phone.telephony.onSystemEvent() }
        assertEquals(0, radio.sent.size)
        assertEquals(at, phone.alarm(SystemAlarms.OUTBOX)!!.triggerAtMs)

        phone.time = at + 1
        runBlocking { outbox.tick(); outbox.tick() }
        assertEquals(1, radio.sent.size)
        assertEquals((at + 1).toString(), row()["date"], "the chat shows when it was sent")
    }

    @Test fun `without the right to exact alarms it is still planned`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        schedule(phone.time + 60 * minute)
        val alarm = phone.alarm(SystemAlarms.OUTBOX)!!
        assertEquals(AlarmManager.RTC_WAKEUP, alarm.type)
        assertTrue(alarm.isAllowWhileIdle)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    @Test fun `the clock is set forward past the time - sent once`() {
        val item = schedule(phone.time + 60 * minute)
        phone.time += 61 * minute
        runBlocking { phone.telephony.onSystemEvent() }
        assertEquals(1, radio.sent.size)
        phone.time -= 61 * minute
        runBlocking { phone.telephony.onSystemEvent() }
        assertEquals(1, radio.sent.size)
        assertEquals(DeliveryState.SENDING, item(item).state)
    }

    @Test fun `the phone was off for two days - not sent, the user is told`() {
        val item = schedule(phone.time + 60 * minute)
        phone.time += 48 * 60 * minute
        phone.start(); runBlocking { outbox.tick() }
        assertEquals(0, radio.sent.size)
        assertEquals(DeliveryState.FAILED, item(item).state)
        assertEquals(1, phone.shown.size)
    }

    @Test fun `scheduled without network - not sent, the user is told and decides`() {
        val item = schedule(phone.time + minute)
        phone.time += minute + 1
        runBlocking { outbox.tick() }
        answer(radio.sent[0], SmsManager.RESULT_ERROR_NO_SERVICE)
        assertEquals(SendError.NO_SERVICE, item(item).error)
        assertEquals(1, phone.shown.size)
        phone.time += 61 * minute
        runBlocking { outbox.tick() }
        assertEquals(1, radio.sent.size)
    }

    /** Somebody who chose a time did not mean "now". */
    @Test fun `a time that has passed - nothing goes out, now or when the clock moves on`() = runBlocking {
        val chat = phone.ports.person(ASHA)
        for (at in listOf(phone.time, phone.time - 1, phone.time - 90 * minute))
            assertFailsWith<TimePassedException> { composer.send(SendRequest(chat.id, "Happy birthday", SimId(1), sendAt = at)) }
        phone.time += minute
        outbox.tick()
        assertEquals(0, radio.sent.size)
        assertTrue(outbox.waitingOrRefused().isEmpty())
    }

    @Test fun `change the time, delete`() = runBlocking {
        val chat = phone.ports.person(ASHA)
        val id = composer.send(SendRequest(chat.id, "Happy birthday", SimId(2), sendAt = phone.time + 60 * minute))
        assertEquals(listOf("Happy birthday"), composer.scheduled().first().map { it.body })
        composer.reschedule(id, phone.time + 120 * minute)
        assertEquals(phone.time + 120 * minute, phone.alarm(SystemAlarms.OUTBOX)!!.triggerAtMs)
        composer.reschedule(id, phone.time)
        assertEquals(0, radio.sent.size, "a time that has passed does not send it now")
        assertEquals(phone.time + 120 * minute, composer.scheduled().first().single().sendAt, "it keeps its time")
        phone.time += 120 * minute
        outbox.tick()
        assertEquals(2, radio.sent.single().sub)
        assertTrue(composer.scheduled().first().isEmpty())

        val other = composer.send(SendRequest(chat.id, "Another", SimId(2), sendAt = phone.time + 60 * minute))
        composer.cancel(other)
        assertEquals("Another", phone.ports.drafts.value[chat.id]!!.body)
        phone.time += 200 * minute; outbox.tick()
        assertEquals(1, radio.sent.size)
    }

    // ---- The rest

    @Test fun `the recipients come from the chat`() = runBlocking {
        settings { it.copy(groupAsMms = false, signature = "Tara") }
        val group = phone.ports.group(ASHA, RAVI)
        composer.send(SendRequest(group.id, "Hi", SimId(2)))
        assertEquals(listOf(ASHA to 2, RAVI to 2), radio.sent.map { it.address to it.sub })
        assertEquals(listOf("Hi\nTara"), radio.sent[0].parts)
    }

    @Test fun `a failed message of another app is sent again in its own row`() = runBlocking {
        phone.store.change("INSERT INTO sms(address, body, date, type, sub_id, thread_id) VALUES('$ASHA', 'Old', ${FakeData.NOW - 1000}, 5, 1, 9)")
        composer.retry(phone.ports.messageId(StoredRef(Store.SMS, 1)))
        assertEquals("Old", radio.sent.single().parts.single())
        answer(radio.sent.single())
        assertEquals(Sms.MESSAGE_TYPE_SENT.toString(), row()["type"])
    }

    @Test fun `the index hears about each new place of a message`() {
        val item = send { it.copy(holdMs = 1_000) }
        assertTrue(StoredRef(Store.OUTBOX, item.id) to null in phone.ports.changes)
        phone.time += 1_001; runBlocking { outbox.tick() }
        assertTrue(StoredRef(Store.SMS, 1) to StoredRef(Store.OUTBOX, item.id) in phone.ports.changes)
    }

    @Test fun `an answer to a call`() = runBlocking {
        phone.telephony.respond(listOf(ASHA), "Call you later", sub = 2)
        assertEquals(2, radio.sent.single().sub)
        phone.telephony.respond(listOf(RAVI), "Call you later", sub = null)
        assertEquals(1, radio.sent.size, "two SIMs and no rule: not guessed")
        assertEquals(1, phone.shown.size, "the user is told")
        assertEquals(listOf("+911", "+912"), RespondService.recipients(android.net.Uri.parse("smsto:+911,+912?body=x")))
    }

    @Test fun `results through the real broadcast`() {
        val item = send()
        val intent = android.content.Intent(com.dhananjaytech.messages.telephony.send.ResultReceiver.SMS_SENT, android.net.Uri.parse("messages-result:${item.id}/0/0/1"), phone.app, com.dhananjaytech.messages.telephony.send.ResultReceiver::class.java)
        phone.app.sendOrderedBroadcast(intent, null, null, null, Activity.RESULT_OK, null, null)
        eventually("sent") { item(item).state == DeliveryState.SENT }
        assertFalse(phone.alarms.any { it.triggerAtMs < 0 })
        assertNotNull(row())
    }
}
