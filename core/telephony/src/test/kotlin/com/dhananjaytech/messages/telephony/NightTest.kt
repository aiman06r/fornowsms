package com.dhananjaytech.messages.telephony

import android.app.Notification
import android.app.NotificationManager
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockScreenText
import com.dhananjaytech.messages.model.settings.LockSettings
import com.dhananjaytech.messages.telephony.Phone.Companion.ASHA
import com.dhananjaytech.messages.telephony.Phone.Companion.RAVI
import com.dhananjaytech.messages.telephony.send.Outgoing
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** "Quiet at night": from 10 PM to 7 AM only codes, Personal and scam warnings make their sound. */
@RunWith(RobolectricTestRunner::class)
class NightTest {
    private val phone = Phone()
    private val ports get() = phone.ports
    private val manager = phone.app.getSystemService(NotificationManager::class.java)
    private val home = TimeZone.getDefault()
    private val only get() = checkNotNull(phone.shown.singleOrNull()) { "not one notification: " + phone.shown.map { it.tag to it.notification.title() } }.notification

    init { settings { it.copy(notifications = it.notifications.copy(quietAtNight = true)) } }

    @After fun stop() { TimeZone.setDefault(home); phone.stop() }

    private fun settings(change: (AppSettings) -> AppSettings) { ports.settingsState.value = change(ports.settingsState.value) }
    private fun at(day: Int, hour: Int, minute: Int = 0, month: Int = 12) = LocalDate.of(2026, month, day).atTime(hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun Notification.rings() = !isSilent() && manager.getNotificationChannel(channelId).importance >= NotificationManager.IMPORTANCE_DEFAULT

    /** A message at [time] in a new process, alone on the screen, so that no other sound was just before it. */
    private fun rings(body: String, from: String, time: Long): Boolean {
        phone.stop(); phone.start(); manager.cancelAll()
        phone.time = time
        runBlocking { phone.deliver(phone.sms(body, from)) }
        return only.rings()
    }

    private val shop = "JD-SHOPPY-T"
    private val quietKinds = listOf("Rs 459 debited" to "JD-HDFCBK-S", "bill of 699" to "JD-AIRTEL-T", "delivery today" to shop)
    private val loudKinds = listOf("Dinner at 8?" to ASHA, "Your code is 482916" to shop)

    @Test fun `from 10 PM over midnight to 7 AM only codes and people ring`() {
        val day = listOf(at(25, 12), at(25, 21, 59), at(26, 7), at(26, 7, 1))
        val night = listOf(at(25, 22), at(25, 23, 59), at(26, 0), at(26, 3), at(26, 6, 59))
        val wrong = mutableListOf<String>()
        for (time in day + night) {
            for ((body, from) in loudKinds) if (!rings(body, from, time)) wrong += "no sound: $body, ${java.time.Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())}"
            for ((body, from) in quietKinds) if (rings(body, from, time) != (time in day)) wrong += "wrong: $body, ${java.time.Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())}"
        }
        assertEquals(emptyList(), wrong)
    }

    @Test fun `off, as it is at first - everything rings at 3 at night`() {
        settings { it.copy(notifications = AppSettings().notifications) }
        for ((body, from) in loudKinds + quietKinds) assertTrue(rings(body, from, at(26, 3)), body)
    }

    @Test fun `it is quiet, not hidden`() {
        assertFalse(rings("bill of 699", "JD-AIRTEL-T", at(26, 3)))
        assertEquals("Airtel · ₹699", only.title())
        assertEquals(listOf("Paid", "Remind me", "Mark read"), only.buttons())
    }

    @Test fun `a scam warning is the same by day and by night`() {
        val seen = listOf(at(25, 12), at(26, 3)).map { time -> rings("scam", shop, time); only.let { Triple(it.channelId, it.isSilent(), it.title()) } }
        assertEquals(seen[0], seen[1])
        assertEquals("scam" to false, seen[1].let { it.first to it.second })
    }

    @Test fun `the category counts, not the sender`() {
        ports.change = { it.copy(category = CategoryId.PERSONAL) }
        assertTrue(rings("Parents meeting tomorrow", "JD-SCHOOL-S", at(26, 3)), "the user moved the school to Personal")
        ports.change = { it.copy(category = CategoryId.SERVICES) }
        assertFalse(rings("Your car is ready", ASHA, at(26, 3)))
    }

    @Test fun `behind a lock and on the locked phone the same ones ring`() {
        shadowOf(phone.app.getSystemService(android.app.KeyguardManager::class.java)).setKeyguardLocked(true)
        settings { it.copy(lock = LockSettings(LockScope.WHOLE_APP), notifications = it.notifications.copy(lockScreen = LockScreenText.HIDE_ALL)) }
        for ((body, from) in loudKinds) assertTrue(rings(body, from, at(26, 3)), body)
        for ((body, from) in quietKinds) assertFalse(rings(body, from, at(26, 3)), body)
    }

    // ---- The clock

    @Test fun `on a journey the hours of the present place count`() {
        val moment = java.time.Instant.parse("2026-12-25T17:00:00Z").toEpochMilli()
        fun ringsIn(zone: String, time: Long): Boolean {
            TimeZone.setDefault(TimeZone.getTimeZone(zone))
            manager.cancelAll(); phone.time = time
            runBlocking { phone.deliver(phone.sms("bill of 699", "JD-AIRTEL-T")) }
            return only.rings()
        }
        // One process: nothing about the zone is remembered.
        assertFalse(ringsIn("Asia/Kolkata", moment), "10:30 PM")
        assertTrue(ringsIn("Europe/London", moment + 60_000), "5 PM")
        assertFalse(ringsIn("Asia/Kolkata", moment + 120_000), "back again")
        assertFalse(ringsIn("America/New_York", moment + 10 * 3_600_000), "10 PM there")
        assertTrue(ringsIn("Asia/Kolkata", moment + 10 * 3_600_000 + 60_000), "8:31 AM in India at that moment")
    }

    @Test fun `the user sets the clock`() {
        fun ringsAt(time: Long): Boolean {
            manager.cancelAll(); phone.time = time
            runBlocking { phone.deliver(phone.sms("bill of 699", "JD-AIRTEL-T")) }
            return only.rings()
        }
        assertFalse(ringsAt(at(25, 23)))
        assertTrue(ringsAt(at(25, 20)), "set back to the evening")
        assertFalse(ringsAt(at(27, 2)), "set forward into another night")
        assertTrue(ringsAt(at(20, 9)), "set back by a week")
    }

    @Test fun `the nights when the clock changes end at 7 too`() {
        TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
        for ((month, day) in listOf(3 to 8, 11 to 1)) {
            assertFalse(rings("bill of 699", "JD-AIRTEL-T", at(day, 6, 59, month)), "$day.$month")
            assertTrue(rings("bill of 699", "JD-AIRTEL-T", at(day, 7, 0, month)), "$day.$month")
        }
    }

    // ---- Before the sorting

    private fun slowly(body: String, from: String, time: Long, check: (sort: () -> Unit) -> Unit) {
        val gate = CompletableDeferred<Unit>()
        ports.sorting = { gate.await() }
        phone.stop(); phone.start(); manager.cancelAll()
        phone.time = time
        val added = phone.journal.add(phone.sms(body, from))
        phone.launch { phone.telephony.inbound.receive(added) }
        eventually("shown without sorting") { only.channelId == "new" }
        check { gate.complete(Unit); eventually("sorted") { only.channelId != "new" } }
    }

    @Test fun `not sorted yet - a company is quiet, and rings when it is a code`() {
        slowly("Your code is 482916", shop, at(26, 3)) { sort ->
            assertFalse(only.rings())
            sort()
            assertTrue(only.rings(), "somebody waits for it")
        }
        slowly("bill of 699", "JD-AIRTEL-T", at(26, 4)) { sort ->
            assertFalse(only.rings())
            sort()
            assertFalse(only.rings())
        }
    }

    @Test fun `not sorted yet - a person rings at once, and only once`() = slowly("Dinner at 8?", RAVI, at(26, 3)) { sort ->
        assertTrue(only.rings())
        sort()
        assertFalse(only.rings())
    }

    @Test fun `a picture that waits for a tap - a person rings, a company does not`() {
        settings { it.copy(sending = it.sending.copy(autoDownloadMms = false)) }
        phone.time = at(26, 3)
        // It is posted two times, and the second one is always silent. So look at the first one, just before the second.
        val first = mutableListOf<Boolean>()
        ports.knows = { address -> if (phone.shown.isNotEmpty()) first += only.rings(); ports.chats.value.values.firstOrNull { it.participants.singleOrNull()?.address == address } }
        runBlocking { phone.announce(Centre.announcement("T1", ASHA)) }
        assertEquals(listOf(true), first)
        manager.cancelAll(); phone.time += 60_000; first.clear()
        runBlocking { phone.announce(Centre.announcement("T2", "56789")) }
        assertEquals(listOf(false), first)
    }

    // ---- What the user asked for

    @Test fun `a reminder and Not sent are no messages - they ring`() {
        phone.time = at(26, 3)
        runBlocking { phone.telephony.reminders.tick() }
        phone.time = at(26, 5, 30)
        ports.remindersState.value = listOf(Reminder(ReminderId("train"), ReminderKind.TRAIN, "Deccan Queen", at(26, 7, 15), allDay = false, snoozedUntil = at(26, 5, 30)))
        runBlocking { phone.telephony.reminders.tick() }
        assertTrue(only.rings())
        manager.cancelAll()
        runBlocking {
            val item = phone.telephony.outbox.submit(Outgoing(listOf(ASHA), "On my way", 1, ports.person(ASHA).id))
            phone.telephony.outbox.onSmsSent(item.id, 0, 0, phone.radio.sent.single().attempt, android.telephony.SmsManager.RESULT_ERROR_NULL_PDU)
        }
        assertTrue(only.rings())
    }
}
