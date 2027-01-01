package com.dhananjaytech.messages.telephony

import android.app.Activity
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.provider.Telephony.Sms
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderAlert
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.LockScreenText
import com.dhananjaytech.messages.telephony.Phone.Companion.ASHA
import com.dhananjaytech.messages.telephony.Phone.Companion.RAVI
import com.dhananjaytech.messages.telephony.alarm.SystemAlarms
import com.dhananjaytech.messages.telephony.db.TelephonyDb
import com.dhananjaytech.messages.telephony.mms.PduPart
import com.dhananjaytech.messages.telephony.notify.ButtonPress
import com.dhananjaytech.messages.telephony.receive.SmsDeliverReceiver
import com.dhananjaytech.messages.telephony.send.Outgoing
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The claims of the second review, T1 to T8. */
@RunWith(RobolectricTestRunner::class)
class SecondReviewTest {
    private val phone = Phone()
    private val app get() = phone.app
    private val store get() = phone.store
    private val ports get() = phone.ports
    private val outbox get() = phone.telephony.outbox
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val alarms = SystemAlarms(app)
    private val db get() = TelephonyDb.of(app)
    private val minute = 60_000L
    private val only get() = checkNotNull(phone.shown.singleOrNull()) { "not one notification: " + phone.shown.map { it.tag to it.notification.title() } }.notification

    @After fun stop() = phone.stop()

    private fun broadcast(intent: Intent) { app.sendOrderedBroadcast(intent, null); shadowOf(android.os.Looper.getMainLooper()).idle() }
    private fun settings(change: (AppSettings) -> AppSettings) { ports.settingsState.value = change(ports.settingsState.value) }
    private fun lockScreen(text: LockScreenText) = settings { it.copy(notifications = it.notifications.copy(lockScreen = text)) }
    private fun lock(locked: Boolean) = shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).run { setKeyguardLocked(locked); setIsDeviceLocked(locked) }
    private fun unlock() { lock(false); app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT)) }
    private fun receive(body: String, from: String = ASHA) { phone.time += minute; runBlocking { phone.deliver(phone.sms(body, from)) } }
    private fun send(body: String) = runBlocking { outbox.submit(Outgoing(listOf(ASHA), body, 1, conversationId = ports.person(ASHA).id)) }
    private fun answer(code: Int) = phone.radio.sent.last().let { runBlocking { outbox.onSmsSent(it.id, it.position, 0, it.attempt, code) } }
    private fun tick() = runBlocking { outbox.tick() }

    /** Every word in it, also those for a watch, a car and TalkBack. */
    private fun Notification.everything(): String = extras.keySet().filterNot { it.startsWith("messages.") }.joinToString(" ") { key ->
        @Suppress("DEPRECATION") val value = extras.get(key)
        if (value is Array<*>) value.filterIsInstance<CharSequence>().joinToString() else if (value is CharSequence) value.toString() else ""
    } + tickerText + lines() + buttons()

    // ---- T1: what another app can put into a tap

    private fun attacked(button: String) {
        receive("Dinner at 8?")
        val ours = only.intentOf(button)
        val evil = Intent("evil").setData(Uri.parse("messages-button:evil")).setClassName("com.evil", "Evil").setPackage("com.evil")
            .putExtra("button", "DELETE").putExtra("tag", "chat:x").putExtra("conversation", "chat:x").putExtra("refs", arrayOf("SMS:99")).putExtra("recipients", arrayOf(RAVI))
            .putExtra("sub", 2).putExtra("code", "1").putExtra("reminder", "r").putExtra("nonce", "n").putExtra("copied", true)
        // Android's own code, as in PendingIntent.send(context, 0, evil).
        val sent = Intent(ours).apply { fillIn(evil, 0) }
        assertEquals(ButtonPress.read(ours), ButtonPress.read(sent))
        assertEquals(listOf(ASHA), ButtonPress.read(sent)!!.recipients)
        assertEquals(ours.component, sent.component)
        assertEquals(ours.data, sent.data)
    }

    @Test fun `T1 - another app cannot change who gets the answer`() = attacked("Reply")
    @Config(sdk = [28]) @Test fun `T1 - Android 9`() = attacked("Reply")
    @Config(sdk = [36]) @Test fun `T1 - Android 16`() = attacked("Reply")

    // ---- T2: alarms without end

    /** Android wakes a dead app with [action] again and again. Returns the pauses that the app asks for. */
    private fun pauses(action: String, rounds: Int = 5): List<Long> {
        // The receiver takes the phone's real clock.
        phone.time = System.currentTimeMillis()
        var intent = Intent(action, null, app, com.dhananjaytech.messages.telephony.alarm.AlarmReceiver::class.java)
        return List(rounds) {
            when (action) { SystemAlarms.RECOVER -> alarms.recovery.disarm(); SystemAlarms.OUTBOX -> alarms.outbox.cancel(); else -> alarms.reminders.cancel() }
            phone.start()
            phone.time = System.currentTimeMillis()
            broadcast(intent)
            Thread.sleep(250)
            val next = assertNotNull(phone.alarm(action), "round $it")
            intent = Intent(shadowOf(next.operation).savedIntent)
            next.triggerAtMs - if (action == SystemAlarms.RECOVER) android.os.SystemClock.elapsedRealtime() else phone.time
        }
    }

    private fun lessAndLess(action: String) {
        val pauses = pauses(action)
        assertTrue(pauses.last() > 50 * minute && pauses.zipWithNext().all { (a, b) -> b > a - minute }, "$action $pauses")
    }

    @Test fun `T2 - the outbox cannot be read, and the app dies each time - woken less and less often`() {
        db.writableDatabase.execSQL("ALTER TABLE outbox RENAME TO away")
        lessAndLess(SystemAlarms.OUTBOX)
        db.writableDatabase.execSQL("ALTER TABLE away RENAME TO outbox")
        tick()
        assertEquals(null, phone.alarm(SystemAlarms.OUTBOX), "all is well again")
    }

    @Test fun `T2 - the reminders cannot be noted`() {
        db.writableDatabase.execSQL("ALTER TABLE note RENAME TO away")
        lessAndLess(SystemAlarms.REMINDERS)
    }

    @Test fun `T2 - the journal cannot be read`() {
        db.writableDatabase.execSQL("ALTER TABLE incoming RENAME TO away")
        lessAndLess(SystemAlarms.RECOVER)
    }

    @Test fun `T2 - the app itself cannot start`() {
        for (action in listOf(SystemAlarms.RECOVER, SystemAlarms.OUTBOX, SystemAlarms.REMINDERS)) {
            var intent = Intent(action, null, app, com.dhananjaytech.messages.telephony.alarm.AlarmReceiver::class.java)
            val pauses = List(4) {
                (app as TestApp).make = { phone.kill(); error("dead") }
                val begin = if (action == SystemAlarms.RECOVER) android.os.SystemClock.elapsedRealtime() else System.currentTimeMillis()
                broadcast(intent)
                phone.awaitKill()
                val next = phone.alarm(action)!!
                intent = Intent(shadowOf(next.operation).savedIntent)
                phone.start()
                next.triggerAtMs - begin
            }
            assertTrue(pauses.first() < 2 * minute && pauses.last() > 50 * minute, "$action $pauses")
        }
    }

    @Test fun `T2 - the disk is full - a message that is due does not keep the phone busy`() {
        runBlocking { outbox.submit(Outgoing(listOf(ASHA), "Hi", 1, sendAt = phone.time + minute)) }
        db.writableDatabase.execSQL("CREATE TRIGGER full BEFORE UPDATE ON outbox BEGIN SELECT RAISE(ABORT, 'disk full'); END")
        phone.time += 2 * minute
        runCatching { tick() }
        Thread.sleep(300)
        val next = phone.alarm(SystemAlarms.OUTBOX)!!.triggerAtMs - phone.time
        assertTrue(next >= minute, "$next ms")
        db.writableDatabase.execSQL("DROP TRIGGER full")
        tick()
        assertEquals(1, phone.radio.sent.size, "and it goes out when there is room again")
    }

    @Test fun `T2 - the disk is full - a message on its way in does not wake the phone every 10 seconds`() {
        phone.journal.add(phone.sms("Dinner at 8?"))
        db.writableDatabase.execSQL("CREATE TRIGGER full BEFORE UPDATE ON incoming BEGIN SELECT RAISE(ABORT, 'disk full'); END")
        lessAndLess(SystemAlarms.RECOVER)
        assertEquals(1, store.rows("sms").size)
        db.writableDatabase.execSQL("DROP TRIGGER full")
        runBlocking { phone.telephony.resume() }
        assertTrue(phone.journal.open().isEmpty())
    }

    // ---- T3: the lock screen

    private fun nothing(vararg secrets: String) {
        for (shown in phone.all.map { it.notification }) for (version in listOfNotNull(shown, shown.publicVersion))
            for (secret in secrets) assertFalse(secret in version.everything(), "$secret in " + version.everything())
        assertEquals(emptyList(), only.buttons())
    }

    @Test fun `T3 - a waiting picture on the locked phone`() {
        settings { it.copy(sending = it.sending.copy(autoDownloadMms = false)) }
        lockScreen(LockScreenText.HIDE_ALL); lock(true)
        runBlocking { phone.announce(Centre.announcement()) }
        nothing(ASHA, "Beach")
        unlock()
        eventually("after the unlock") { only.title() == ASHA && only.buttons() == listOf("Download") }
        assertEquals(Notification.VISIBILITY_SECRET, only.visibility)
        assertTrue(only.actions.single().isAuthenticationRequired)
    }

    @Test fun `T3 - Not sent on the locked phone`() {
        lockScreen(LockScreenText.HIDE_ALL); lock(true)
        send("The key is under the mat"); answer(Activity.RESULT_CANCELED)
        nothing(ASHA, "mat")
        assertFalse(only.isSilent())
        unlock()
        eventually("after the unlock") { ASHA in only.title()!! && "mat" in only.text()!! && only.buttons() == listOf("Try again") }
        assertEquals(Notification.VISIBILITY_SECRET, only.visibility)
        assertTrue(only.actions.single().isAuthenticationRequired)
    }

    @Test fun `T3 - a code that was not sent`() {
        lockScreen(LockScreenText.HIDE_CODES); lock(true)
        send("Use 482916"); answer(Activity.RESULT_CANCELED)
        nothing("482916")
    }

    @Test fun `T3 - a reminder on the locked phone`() {
        lockScreen(LockScreenText.HIDE_ALL); lock(true)
        ports.remindersState.value = listOf(Reminder(ReminderId("r"), ReminderKind.BILL, "Airtel", phone.time, amount = Money(69_900), note = "Flat 12", snoozedUntil = phone.time + minute))
        runBlocking { phone.telephony.reminders.tick(); phone.time += minute; phone.telephony.reminders.tick() }
        nothing("Airtel", "699", "Flat")
        unlock()
        eventually("after the unlock") { only.title() == "Airtel · ₹699" && only.buttons() == listOf("Paid", "Remind me") }
        assertEquals(Notification.VISIBILITY_SECRET, only.visibility)
    }

    @Test fun `a reminder with a code in its title or note hides like the code`() {
        lockScreen(LockScreenText.HIDE_CODES); lock(true)
        fun remind(title: String, note: String? = null) {
            manager.cancelAll()
            ports.remindersState.value = emptyList()
            runBlocking { phone.telephony.reminders.tick() }
            ports.remindersState.value = listOf(Reminder(ReminderId("r"), ReminderKind.OWN, title, phone.time, note = note, snoozedUntil = phone.time + minute))
            runBlocking { phone.telephony.reminders.tick(); phone.time += minute; phone.telephony.reminders.tick() }
        }
        remind("Use 482916 to sign in")
        nothing("482916")
        unlock()
        eventually("after the unlock") { only.title() == "Use 482916 to sign in" }
        lock(true)
        remind("Sign in", note = "482 916")
        nothing("482 916")
        for (note in listOf("OTP 48-29-16", "OTP ४८२९१६")) { remind("Sign in", note); nothing(note.drop(4)) }
        remind("Give Ravi ₹1500")
        assertEquals("Give Ravi ₹1500", only.title(), "an amount is no code")
    }

    @Test fun `T3 - the entry of the group, and every kind of message`() {
        lockScreen(LockScreenText.HIDE_ALL); lock(true)
        val senders = listOf("Dinner at 8?" to ASHA, "Your code is 482916" to "JD-SWIGGY-T", "bill of 699" to "JD-AIRTEL-T", "delivery at noon" to "JD-EKARTL-S", "scam: pay now" to RAVI)
        for ((body, from) in senders) receive(body, from)
        assertEquals(senders.size, phone.shown.size)
        val words = phone.all.joinToString("\n") { it.notification.everything() + it.notification.publicVersion?.everything() }
        for (secret in listOf(ASHA, RAVI, "Dinner", "482", "SWIGGY", "Airtel", "AIRTEL", "699", "4821", "EKART", "Shoes", "scam:")) assertFalse(secret in words, "$secret in $words")
    }

    @Config(sdk = [28])
    @Test fun `T3 - Android 9 cannot ask for the unlock - Try again does nothing on the locked phone`() {
        shadowOf(app).grantPermissions(app.packageName + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        send("On my way"); answer(Activity.RESULT_CANCELED)
        val again = only.intentOf("Try again")
        lock(true)
        broadcast(Intent(again)); Thread.sleep(300)
        assertEquals(1, phone.radio.sent.size)
        lock(false)
        broadcast(Intent(again))
        eventually("sent") { phone.radio.sent.size == 2 }
    }

    // ---- T4: the app cannot start

    @Test fun `T4 - the rest of the app is broken - nobody knows what is hidden, so no text`() {
        (app as TestApp).make = { error("database is damaged") }
        broadcast(Pdus.intent(Pdus.deliver(ASHA, "Your code is 482916", System.currentTimeMillis())).setClass(app, SmsDeliverReceiver::class.java))
        eventually("shown") { phone.shown.size == 1 }
        assertFalse("482" in only.everything(), only.everything())
        assertEquals("Your code is 482916", store.rows("sms").single()["body"])
    }

    @Test fun `T4 - the settings do not come - nothing on the locked phone`() {
        ports.settingsLate = true
        lock(true)
        receive("Dinner at 8?")
        assertFalse(ASHA in only.everything(), only.everything())
    }

    // ---- T5: a code in a burst

    private fun late(body: String, from: String) {
        ports.names[RAVI] = "Ravi"
        receive("First", RAVI)
        val gate = CompletableDeferred<Unit>()
        ports.sorting = { gate.await() }
        val added = phone.journal.add(phone.sms(body, from = from))
        phone.launch { phone.telephony.inbound.receive(added) }
        eventually("plain and quiet") { phone.shown.first { it.tag.startsWith("new:") }.notification.isSilent() }
        phone.time += 5_000
        gate.complete(Unit)
        eventually("sorted") { phone.shown.first { it.tag.startsWith("new:") || it.notification.title() != "Ravi" }.notification.channelId.startsWith("category:") }
    }

    @Test fun `T5 - a code comes right after another message, and sorting is slow - it rings`() {
        late("Your code is 482916", "JD-SWIGGY-T")
        assertFalse(phone.shown.first { it.notification.channelId == "category:otp:sound" }.notification.isSilent())
    }

    @Test fun `T5 - another message in a burst stays quiet when it is sorted late`() {
        late("Dinner at 8?", ASHA)
        assertTrue(phone.shown.first { it.notification.title() == ASHA }.notification.isSilent())
    }

    // ---- T6, T7, T8

    @Test fun `T6 - a picture that needed many tries is sorted again when the first time fails`() {
        runBlocking { phone.announce(Centre.announcement()) }
        db.writableDatabase.execSQL("UPDATE incoming SET attempts=8")
        val job = phone.radio.downloads.single()
        app.contentResolver.openOutputStream(job.into)!!.use { it.write(Centre.message(phone.time, parts = listOf(PduPart("image/jpeg", byteArrayOf(1, 2, 3), name = "beach.jpg", contentId = "p", contentLocation = "beach.jpg")))) }
        ports.sorting = { error("the index is busy") }
        runBlocking { phone.telephony.mmsInbound.onDownloaded(job.entry, job.attempt, Activity.RESULT_OK) }
        assertEquals("132", store.rows("mms").single()["m_type"])
        ports.sorting = {}
        runBlocking { phone.telephony.resume() }
        assertTrue("Reply" in only.buttons(), only.buttons().toString())
        assertTrue(phone.journal.open().isEmpty())
    }

    @Test fun `T7 - a very late yes, and Android's store refuses once - the chat says sent in the end`() {
        val item = send("On my way")
        phone.time += 11 * minute; tick()
        assertEquals(Sms.MESSAGE_TYPE_FAILED.toString(), store.rows("sms").single()["type"])
        store.before = { if (it == "update sms/#") throw IllegalStateException("disk") }
        answer(Activity.RESULT_OK)
        store.before = {}
        assertEquals(DeliveryState.SENT, outbox.item(item.id)!!.state)
        phone.time += 2 * minute; tick()
        assertEquals(Sms.MESSAGE_TYPE_SENT.toString(), store.rows("sms").single()["type"])
        assertEquals(1, phone.radio.sent.size)
    }

    @Test fun `T8 - killed early, and never sorted - the notification goes when the message is read`() {
        val added = phone.journal.add(phone.sms("Dinner at 8?"))
        phone.journal.attempt(added.entry.id)
        ports.sorting = { error("the index is broken") }
        repeat(5) { runBlocking { phone.telephony.resume() } }
        assertTrue(phone.journal.open().isEmpty())
        assertEquals("Dinner at 8?", only.text())
        phone.telephony.start()
        store.change("UPDATE sms SET read=1")
        app.contentResolver.notifyChange(Uri.parse("content://mms-sms/"), null)
        eventually("gone") { phone.shown.isEmpty() }
    }
}
