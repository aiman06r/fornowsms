package com.dhananjaytech.messages.telephony

import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.SendRequest
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.telephony.Phone.Companion.ASHA
import com.dhananjaytech.messages.telephony.alarm.SystemAlarms
import com.dhananjaytech.messages.telephony.send.Outgoing
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowAlarmManager
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** How late Android's alarms can be, with and without the right to exact alarms. */
@RunWith(RobolectricTestRunner::class)
class OnTimeTest {
    private val phone = Phone()
    private val second = 1_000L
    private val minute = 60 * second
    private val hour = 60 * minute
    private val day = 24 * hour
    private val alarm get() = phone.alarm(SystemAlarms.OUTBOX)

    @After fun stop() { ShadowAlarmManager.setCanScheduleExactAlarms(true); phone.stop() }

    private fun exact(allowed: Boolean) = ShadowAlarmManager.setCanScheduleExactAlarms(allowed)

    /**
     * When Android delivers this alarm, set at the present time: first and last moment. From `AlarmManagerService` of
     * Android 12, 14 and 16 (`setImpl`, `maxTriggerTime`): not in the next 5 seconds; without the right up to 75% of the lead
     * time later, at most one hour, and not later at all under 10 seconds. The minimum window of 10 minutes is only for `setWindow`.
     */
    private fun ShadowAlarmManager.ScheduledAlarm.delivery(): LongRange {
        val first = maxOf(triggerAtMs, phone.time + 5 * second)
        val lead = first - phone.time
        val window = if (windowLengthMs == 0L || lead < 10 * second) 0 else minOf(lead * 3 / 4, hour)
        return first..first + window
    }

    private class Run(val wakeUps: Int, val late: Long)

    /** A new process for each alarm, until the message is with Android. [pick] = when in the window the alarm comes. */
    private fun run(lead: Long, pick: (LongRange) -> Long): Run {
        val before = phone.radio.sent.size
        val due = phone.time + lead
        runBlocking { phone.telephony.outbox.submit(Outgoing(listOf(ASHA), "Happy birthday", 1, sendAt = due)) }
        var wakeUps = 0
        while (phone.radio.sent.size == before) {
            val window = assertNotNull(alarm, "nothing would send it").delivery()
            if (due - phone.time >= 30 * second) assertTrue(window.last <= due + 1, "lead $lead, ${due - phone.time} before: up to ${window.last - due} late")
            phone.time = pick(window)
            phone.start()
            runBlocking { phone.telephony.outbox.tick() }
            assertTrue(++wakeUps < 50, "no end")
            assertTrue(phone.time >= due || phone.radio.sent.size == before, "it left ${due - phone.time} too early")
        }
        runBlocking { phone.telephony.outbox.tick() }
        assertEquals(before + 1, phone.radio.sent.size)
        val sent = phone.radio.sent.last()
        runBlocking { phone.telephony.outbox.onSmsSent(sent.id, sent.position, 0, sent.attempt, android.app.Activity.RESULT_OK) }
        return Run(wakeUps, phone.time - due)
    }

    @Test fun `a scheduled SMS without the right - never early, at its time, few wake-ups`() {
        exact(false)
        //                     lead          the most wake-ups
        val table = listOf(2 * minute to 3, 10 * minute to 5, hour to 7, day to 11, 30 * day to 15)
        for ((lead, most) in table) {
            val last = run(lead) { it.last }
            assertTrue(last.late <= 1, "lead $lead, Android waits as long as it may: ${last.late} late")
            val first = run(lead) { it.first }
            assertTrue(first.wakeUps <= most, "lead $lead: ${first.wakeUps} wake-ups")
            assertTrue(first.late <= 5 * second, "lead $lead, Android is quick: ${first.late} late")
            val dice = Random(lead)
            repeat(10) {
                val any = run(lead) { window -> dice.nextLong(window.first, window.last + 1) }
                assertTrue(any.late <= 23 * second, "lead $lead: ${any.late} late")
                assertTrue(any.wakeUps <= most, "lead $lead: ${any.wakeUps} wake-ups")
            }
        }
    }

    @Test fun `with the right - one alarm, exact`() {
        for (lead in listOf(2 * minute, 10 * minute, hour, day, 30 * day)) {
            val run = run(lead) { it.last }
            assertEquals(1, run.wakeUps)
            assertEquals(0, run.late)
        }
    }

    @Test fun `the same after a restart of the phone, and when the right comes or goes`() {
        exact(false)
        val due = phone.time + day
        runBlocking { phone.telephony.outbox.submit(Outgoing(listOf(ASHA), "Happy birthday", 1, sendAt = due)) }
        phone.time += 5 * hour; phone.bootCount++
        phone.start(); runBlocking { phone.telephony.onSystemEvent() }
        assertTrue(alarm!!.delivery().last <= due + 1, "restarted")
        exact(true)
        runBlocking { phone.telephony.onSystemEvent() }
        assertEquals(due..due, alarm!!.delivery())
        exact(false)
        phone.start(); runBlocking { phone.telephony.outbox.tick() }
        assertTrue(alarm!!.delivery().last <= due + 1, "the right is gone")
        assertEquals(0, phone.radio.sent.size)
    }

    // ---- The process dies right after "Send"

    private fun send(body: String) = phone.launch { phone.telephony.composer!!.send(SendRequest(phone.ports.person(ASHA).id, body, SimId(1))) }

    private fun written(body: String) { phone.ports.drafts.value += phone.ports.person(ASHA).id to Draft(body) }

    @Test fun `killed as soon as the text is on disk - the alarm sends it within a minute, once`() {
        for (allowed in listOf(true, false)) for (step in listOf("on disk", "in Android's store")) {
            exact(allowed)
            val name = "$step, right: $allowed"
            val before = phone.radio.sent.size
            written(name)
            if (step == "on disk") phone.store.before = { phone.kill() } else phone.store.after = { if (it == "insert sms") phone.kill() }
            send(name)
            phone.awaitKill()
            phone.store.before = {}; phone.store.after = {}
            assertEquals(before, phone.radio.sent.size, "$name: not handed over yet")
            val window = assertNotNull(alarm, "$name: no alarm").delivery()
            assertTrue(window.last <= phone.time + minute + 1, "$name: up to ${window.last - phone.time} ms after Send")

            phone.time = window.last
            phone.start(); runBlocking { phone.telephony.outbox.tick(1); phone.telephony.outbox.tick(1) }
            assertEquals(before + 1, phone.radio.sent.size, "$name: once")
            val sent = phone.radio.sent.last()
            assertEquals(listOf(name), sent.parts)
            runBlocking { phone.telephony.outbox.onSmsSent(sent.id, sent.position, 0, sent.attempt, android.app.Activity.RESULT_OK) }
            assertNull(alarm, "$name: sent, so no alarm is left")
            assertEquals(DeliveryState.SENT, phone.telephony.outbox.item(sent.id)!!.state)
        }
    }

    @Test fun `killed before the text is on disk - it is still the draft, and nothing goes out`() {
        written("On my way")
        phone.ports.readingDraft = { phone.kill() }
        send("On my way")
        phone.awaitKill()
        phone.ports.readingDraft = {}
        phone.start(); runBlocking { phone.telephony.outbox.tick() }
        assertTrue(phone.telephony.outbox.waitingOrRefused().isEmpty())
        assertEquals(0, phone.radio.sent.size)
        assertEquals("On my way", phone.ports.drafts.value[phone.ports.person(ASHA).id]?.body)
    }

    @Test fun `a reminder without the right is not late either`() {
        exact(false)
        val alarms = SystemAlarms(phone.app, { phone.time })
        alarms.reminders.set(phone.time + day)
        assertTrue(phone.alarm(SystemAlarms.REMINDERS)!!.delivery().last <= phone.time + day + 1)
    }
}
