package com.dhananjaytech.messages.telephony

import android.app.Notification
import android.app.NotificationManager
import android.app.RemoteInput
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.UserManager
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationKind
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.telephony.Phone.Companion.ASHA
import com.dhananjaytech.messages.telephony.Phone.Companion.RAVI
import com.dhananjaytech.messages.telephony.alarm.AlarmReceiver
import com.dhananjaytech.messages.telephony.alarm.SystemAlarms
import com.dhananjaytech.messages.telephony.db.TelephonyDb
import com.dhananjaytech.messages.telephony.notify.ButtonPress
import com.dhananjaytech.messages.telephony.notify.Notifier
import com.dhananjaytech.messages.telephony.receive.BeforeUnlock
import com.dhananjaytech.messages.telephony.receive.IncomingKind
import com.dhananjaytech.messages.telephony.receive.SmsDeliverReceiver
import com.dhananjaytech.messages.telephony.receive.SmsIntentReader
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLog
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The findings of the third review, by their numbers. */
@RunWith(RobolectricTestRunner::class)
class ThirdReviewTest {
    private val phone = Phone()
    private val app get() = phone.app
    private val store get() = phone.store
    private val ports get() = phone.ports
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val otp = "Your code is 482916"

    @After fun stop() { trigger(null); phone.stop() }

    private val only get() = phone.shown.single().notification
    private fun bodies() = store.rows("sms").map { it["body"] }
    private fun Notification.refs() = ButtonPress.refs(extras.getStringArray(Notifier.REFS)).map { it.id }
    private fun ref(body: String) = store.rows("sms").single { it["body"] == body }["_id"]!!.toLong()
    private fun hold() = CompletableDeferred<Unit>()
    private fun receive(body: String, from: String = ASHA, sub: Int = 1) = phone.journal.add(phone.sms(body, from, sub = sub)).let { added -> phone.launch { phone.telephony.inbound.receive(added) } }
    private fun deliver(body: String, from: String = ASHA, sub: Int = 1) = runBlocking { phone.time += 60_000; phone.deliver(phone.sms(body, from, sub = sub)) }
    private fun broadcast(intent: Intent) { app.sendOrderedBroadcast(intent, null); shadowOf(android.os.Looper.getMainLooper()).idle() }
    private fun tap(button: String, text: String? = null, on: Notification = only) {
        val action = on.actions.first { it.title.startsWith(button) }
        val intent = Intent(shadowOf(action.actionIntent).savedIntent)
        if (text != null) RemoteInput.addResultsToIntent(action.remoteInputs, intent, Bundle().apply { putCharSequence(action.remoteInputs[0].resultKey, text) })
        broadcast(intent)
    }

    /** Our small database refuses this, as a full disk does. Null = it takes everything again. */
    private fun trigger(event: String?) = TelephonyDb.of(app).writableDatabase.run {
        execSQL("DROP TRIGGER IF EXISTS full")
        if (event != null) execSQL("CREATE TRIGGER full BEFORE $event ON incoming BEGIN SELECT RAISE(ABORT, 'full'); END")
    }

    private fun lockChat(id: ConversationId) { ports.settingsState.value = AppSettings().let { it.copy(lock = it.lock.copy(scope = LockScope.CHOSEN_CHATS, chats = setOf(id))) } }

    // ---- 1 A message that is shown before it is sorted

    @Test fun `1 - the index does not have the locked chat - its text is not shown`() {
        lockChat(ConversationId("chat:$ASHA"))
        ports.knows = { null }
        ports.sorting = { hold().await() }
        receive("Secret plan")
        eventually("something") { phone.shown.size == 1 }
        assertFalse("Secret" in only.readable(), only.readable())
    }

    @Test fun `1 - a company with several chats - an open one says nothing about the locked one`() {
        val bank = "JD-HDFCBK-T"
        lockChat(ConversationId("chat:$bank:money"))
        val open: Conversation = ports.person(bank).copy(id = ConversationId("chat:$bank:offers"), kind = ConversationKind.COMPANY)
        ports.knows = { open }
        ports.sorting = { hold().await() }
        receive("Your loan was refused", bank)
        eventually("something") { phone.shown.size == 1 }
        assertFalse("loan" in only.readable(), only.readable())
    }

    @Test fun `1 - the lookup is too slow - a blocked sender makes no sound and goes`() {
        val gate = hold()
        ports.change = { it.copy(blocked = true) }
        ports.knows = { gate.await(); null }
        ports.sorting = { gate.await() }
        receive("Buy now")
        eventually("something") { phone.shown.size == 1 }
        assertTrue(only.isSilent())
        gate.complete(Unit)
        eventually("gone") { phone.shown.isEmpty() }
    }

    @Test fun `1 - the lookup is too slow - an allowed sender rings when that is known`() {
        val gate = hold()
        ports.knows = { gate.await(); null }
        ports.sorting = { gate.await() }
        receive("Dinner at 8?")
        eventually("something") { phone.shown.size == 1 }
        gate.complete(Unit)
        eventually("sorted, with its sound") { only.lines() == listOf("Dinner at 8?") && !only.isSilent() }
    }

    @Test fun `1 - nobody ever answers - it rings all the same`() {
        ports.knows = { hold().await(); null }
        ports.sorting = { hold().await() }
        receive("Dinner at 8?")
        eventually("a sound", limitMs = 12_000) { !only.isSilent() }
    }

    @Test fun `1 - a picture message from somebody whom nobody can name - it rings, downloaded or waiting`() {
        for (auto in listOf(true, false)) {
            manager.cancelAll()
            phone.time += 60_000
            ports.settingsState.value = AppSettings().let { it.copy(sending = it.sending.copy(autoDownloadMms = auto)) }
            ports.knows = { hold().await(); null }
            phone.launch { phone.announce(Centre.announcement("T$auto", ASHA, "Beach")) }
            eventually("a sound, $auto", limitMs = 12_000) { phone.shown.singleOrNull()?.notification?.isSilent() == false }
            if (!auto) eventually("waits for the tap") { "Download" in only.buttons() }
            assertFalse(only.isSilent())
        }
    }

    // ---- 2 Our disk is full

    @Test fun `2 - the same words at the same moment on two SIMs - two messages`() {
        runBlocking { phone.telephony.inbound.receiveWithoutJournal(phone.sms("Dinner at 8?", sub = 1), phone.time) }
        val first = AtomicBoolean(true)
        store.before = { if (it == "insert sms/inbox" && first.getAndSet(false)) error("full") }
        runBlocking { phone.telephony.inbound.receiveWithoutJournal(phone.sms("Dinner at 8?", sub = 2), phone.time) }
        assertEquals(listOf<String?>("1", "2"), store.rows("sms").map { it["sub_id"] })
    }

    @Test fun `2 - stored at a later try - sorted, in the index, and gone when it is read`() {
        val first = AtomicBoolean(true)
        store.before = { if (it == "insert sms/inbox" && first.getAndSet(false)) error("full") }
        runBlocking { phone.telephony.inbound.receiveWithoutJournal(phone.sms(otp), phone.time) }
        assertEquals(listOf<String?>(otp), bodies())
        assertEquals("category:otp:sound", only.channelId)
        assertTrue(only.isSilent(), "it has rung")
        assertEquals(listOf(ref(otp)), only.refs())
        assertEquals(1, ports.indexed.size)
    }

    @Test fun `2 - two messages in one moment that nobody can store - two notifications`() {
        store.refuses = true
        val all = listOf("Dinner at 8?", "Lunch?").map { phone.launch { phone.telephony.inbound.receiveWithoutJournal(phone.sms(it), phone.time) } }
        eventually("both") { phone.shown.map { it.notification.text() }.toSet() == setOf("Dinner at 8?", "Lunch?") }
        all.forEach { it.join(15_000) }
        assertEquals(2, phone.shown.size)
    }

    // ---- 3 Before the first unlock

    private fun unlocked(open: Boolean) = shadowOf(app.getSystemService(UserManager::class.java)).setUserUnlocked(open)

    @Test fun `3 - the storage before the unlock refuses for a moment - the message is kept`() {
        unlocked(false)
        // A folder in the place of the file.
        val place = app.createDeviceProtectedStorageContext().getDatabasePath(TelephonyDb.FILE)
        place.parentFile!!.mkdirs()
        assertTrue(place.mkdir())
        broadcast(Pdus.intent(Pdus.deliver(ASHA, "Dinner at 8?", phone.time - 2_000)).setClass(app, SmsDeliverReceiver::class.java))
        Thread.sleep(500)
        place.delete()
        eventually("kept", limitMs = 9_000) { place.isFile }
        Thread.sleep(500)
        unlocked(true)
        runBlocking { phone.telephony.resume() }
        eventually("there") { bodies() == listOf<String?>("Dinner at 8?") }
    }

    @Test fun `3 - the storage before the unlock never takes it - the user learns of it`() {
        unlocked(false)
        val place = app.createDeviceProtectedStorageContext().getDatabasePath(TelephonyDb.FILE)
        place.parentFile!!.mkdirs()
        assertTrue(place.mkdir())
        broadcast(Pdus.intent(Pdus.deliver(ASHA, "Dinner at 8?", phone.time - 2_000)).setClass(app, SmsDeliverReceiver::class.java))
        fun told() = phone.shown.any { it.notification.title() == "This message could not be read" }
        eventually("told", limitMs = 9_000) { told() }
        place.delete()
        unlocked(true)
        runBlocking { phone.telephony.resume() }
        assertTrue(told(), "also after the unlock")
    }

    @Test fun `3 - our disk refuses at the unlock - an alarm tries it again until it is there`() {
        BeforeUnlock.keep(app, phone.sms("Dinner at 8?"), IncomingKind.SMS, null) { phone.time }
        trigger("INSERT")
        runBlocking { phone.telephony.resume() }
        assertTrue(bodies().isEmpty())
        assertNotNull(phone.alarm(SystemAlarms.RECOVER))
        var ended = false
        val end = object : android.content.BroadcastReceiver() { override fun onReceive(context: android.content.Context, intent: Intent) { ended = true } }
        app.sendOrderedBroadcast(Intent(SystemAlarms.RECOVER, null, app, AlarmReceiver::class.java), null, end, null, 0, null, null)
        // It works in the background. Still at it when the disk is good again, it would take the message in.
        eventually("the alarm has tried it") { shadowOf(android.os.Looper.getMainLooper()).idle(); ended }
        assertNotNull(phone.alarm(SystemAlarms.RECOVER))
        trigger(null)
        // Another message in between must not switch it off.
        deliver("Hello", RAVI)
        assertNotNull(phone.alarm(SystemAlarms.RECOVER))
        broadcast(Intent(SystemAlarms.RECOVER, null, app, AlarmReceiver::class.java))
        eventually("there") { bodies().toSet() == setOf<String?>("Hello", "Dinner at 8?") }
        eventually("nothing is left to do") { phone.alarm(SystemAlarms.RECOVER) == null }
    }

    // ---- 4 Two messages, and the older one is ready last

    @Test fun `4 - the older message is ready last - the reply still goes to the SIM of the newest`() {
        val gate = hold()
        val calls = AtomicInteger()
        ports.previewing = { if (calls.getAndIncrement() == 0) gate.await() }
        ports.change = { it.copy(unreadCount = 1) }
        val a = receive("First", sub = 1)
        eventually("A is read") { calls.get() == 1 }
        phone.time += 1
        receive("Second", sub = 2).join(5_000)
        assertEquals(listOf("Second"), only.lines())
        gate.complete(Unit)
        a.join(5_000)
        eventually("both") { only.lines().size == 2 }
        assertEquals(listOf("First", "Second"), only.lines())
        assertEquals(phone.time, only.`when`)
        assertEquals(2, only.number)
        assertEquals(setOf(ref("First"), ref("Second")), only.refs().toSet())
        assertTrue("Jio" in only.extras.getCharSequence(Notification.EXTRA_SUB_TEXT).toString())
        tap("Reply", "Yes")
        eventually("sent") { phone.radio.sent.size == 1 }
        assertEquals(2, phone.radio.sent.single().sub)
    }

    @Test fun `4 - killed before the older message was ready - the reply still goes to the SIM of the newest`() {
        val calls = AtomicInteger()
        ports.previewing = { if (calls.getAndIncrement() == 0) hold().await() }
        receive("First", sub = 1)
        Thread.sleep(200)
        phone.time += 1
        receive("Second", sub = 2).join(5_000)
        phone.launch { phone.kill() }
        phone.awaitKill()
        ports.previewing = {}
        again()
        assertEquals(listOf("First", "Second"), only.lines())
        tap("Reply", "Yes")
        eventually("sent") { phone.radio.sent.size == 1 }
        assertEquals(2, phone.radio.sent.single().sub)
    }

    // ---- 5 Shown, and the journal does not know it

    /** Killed after Android has the notification and before the journal has noted it. */
    private fun killedBeforeTheNote(body: String): String? {
        trigger("UPDATE OF shown")
        ports.sorting = { phone.kill() }
        ports.previewing = {}
        receive(body)
        phone.awaitKill()
        ports.sorting = {}
        ports.previewing = {}
        trigger(null)
        return only.extras.getString(Notifier.STAMP)
    }

    private fun again() {
        phone.start()
        runBlocking { phone.telephony.resume() }
        eventually("finished") { phone.journal.open().isEmpty() }
    }

    @Test fun `5 - a code is not shown a second time`() {
        val first = killedBeforeTheNote(otp)
        again()
        assertEquals(first, only.extras.getString(Notifier.STAMP), "${phone.shown.map { it.tag }}")
        assertEquals(1, ports.indexed.size)
    }

    @Test fun `5 - a line in a chat is not shown a second time`() {
        deliver("Hello")
        phone.time += 60_000
        val first = killedBeforeTheNote("Dinner at 8?")
        again()
        assertEquals(first, only.extras.getString(Notifier.STAMP), "${phone.shown.map { it.tag }}")
        assertEquals(listOf("Hello", "Dinner at 8?"), only.lines())
    }

    @Test fun `5 - read or deleted in the meantime - nothing comes back`() {
        for (change in listOf("UPDATE sms SET read=1", "DELETE FROM sms")) {
            phone.time += 60_000
            killedBeforeTheNote(otp)
            store.change(change)
            manager.cancelAll()
            again()
            assertTrue(phone.shown.isEmpty(), "$change ${phone.shown.map { it.tag }}")
        }
    }

    @Test fun `5 - our disk refuses the note and the user swipes it away - it does not come back`() {
        trigger("UPDATE")
        deliver(otp)
        assertEquals(1, phone.shown.size)
        manager.cancelAll()
        trigger(null)
        runBlocking { phone.telephony.resume() }
        eventually("finished") { phone.journal.open().isEmpty() }
        assertTrue(phone.shown.isEmpty())
    }

    // ---- 6 One message is read while the next one comes

    /** Runs [work] once, when our app does [what] in Android's store. */
    private fun during(what: String, work: () -> Unit) {
        val first = AtomicBoolean(true)
        store.before = { if (it == what && first.getAndSet(false)) work() }
    }

    @Test fun `6 - the first message is read while the second one comes - the second one stays`() {
        phone.telephony.start()
        deliver("First")
        store.change("UPDATE sms SET read=1")
        during("query sms/#") { deliver("Second") }
        app.contentResolver.notifyChange(Uri.parse("content://mms-sms/"), null)
        eventually("the second one") { bodies().size == 2 }
        Thread.sleep(700)
        assertTrue("Second" in only.lines(), "${only.lines()}")
    }

    @Test fun `6 - Mark read and Delete take only what the user saw`() {
        for (button in listOf("Mark read", "Delete")) {
            manager.cancelAll()
            ports.settingsState.value = AppSettings().let { it.copy(notifications = it.notifications.copy(buttons = listOf(com.dhananjaytech.messages.model.settings.NotificationButton.MARK_READ, com.dhananjaytech.messages.model.settings.NotificationButton.DELETE))) }
            deliver("First $button")
            val old = only
            deliver("Second $button")
            tap(button, on = old)
            Thread.sleep(700)
            assertTrue("Second $button" in only.lines(), "$button ${only.lines()}")
        }
    }

    @Test fun `6 - an answer to the first message does not take the second one away`() {
        deliver("First")
        val old = only
        deliver("Second")
        tap("Reply", "Yes", on = old)
        eventually("the answer") { "Yes" in only.lines() }
        assertEquals(0, only.timeoutAfter, "it would go by itself")
        assertTrue(ref("Second") in only.refs(), "it must go when it is read")
    }

    // ---- 7 Paid

    private fun bill() = Reminder(ReminderId("bill"), ReminderKind.BILL, "Airtel", null, amount = Money(69_900), sourceMessageId = ports.messageId(StoredRef(Store.SMS, store.rows("sms").last()["_id"]!!.toLong())))

    private fun delayedBill() {
        val gate = hold()
        ports.sorting = { gate.await() }
        ports.previewing = {}
        receive("bill of 699", "JD-AIRTEL-T")
        eventually("ordinary notification") { phone.shown.singleOrNull()?.notification?.extras?.containsKey(Notifier.RANG) == true }
        assertFalse("Paid" in only.buttons() || "Remind me" in only.buttons())
        assertEquals("0", store.rows("sms").single()["read"])
        assertTrue(ports.remindersState.value.isEmpty())
        ports.remindersState.value = listOf(bill())
        gate.complete(Unit)
        eventually("the bill card") { phone.shown.size == 1 && "Paid" in only.buttons() && "Remind me" in only.buttons() }
        assertTrue(only.isSilent())
        assertFalse(ports.remindersState.value.single().done)
    }

    @Test fun `7 - Paid before the index has the bill - done only when the bill is really paid`() {
        delayedBill()
        tap("Paid")
        eventually("paid") { ports.remindersState.value.single().done && only.buttons().isEmpty() }
        eventually("read") { store.rows("sms").single()["read"] == "1" }
    }

    @Test fun `7 - Remind me before the index has the bill - no second reminder`() {
        delayedBill()
        tap("Remind me")
        eventually("when") { only.buttons().any { it.startsWith("Tomorrow") } }
        tap("Tomorrow")
        eventually("the bill itself") { ports.remindersState.value.single().run { id.value == "bill" && snoozedUntil != null } }
    }

    @Test fun `Paid cannot confirm a missing or ignored reminder`() {
        deliver("bill of 699", "JD-AIRTEL-T")
        val press = assertNotNull(ButtonPress.read(only.intentOf("Paid")))
        runBlocking { phone.telephony.buttons.press(press) }
        assertTrue("Paid" in only.buttons())
        ports.remindersState.value = listOf(bill())
        ports.ignored = { true }
        runBlocking { phone.telephony.buttons.press(press) }
        assertFalse(ports.remindersState.value.single().done)
        assertTrue("Paid" in only.buttons())
        assertEquals("0", store.rows("sms").single()["read"])
    }

    // ---- 8 A part that cannot be read

    @Test fun `8 - a broken part in the middle - its neighbours do not become one number`() {
        val at = phone.time - 2_000
        val good = listOf("OTP 12", " is your number ", "3456 for the shop").mapIndexed { i, text -> Pdus.deliver(ASHA, text, at, part = i + 1 to 3) }
        fun read(vararg pdus: ByteArray) = SmsIntentReader.read(Pdus.intent(*pdus), "unreadable", "unknown")!!
        val whole = read(*good.toTypedArray())
        assertEquals("OTP 12 is your number 3456 for the shop", whole.body)
        val broken = read(good[0], byteArrayOf(7, 1), good[2])
        println("BROKEN ${broken.body}")
        assertFalse(Regex("""12\s*3456""").containsMatchIn(broken.body), broken.body)
        assertFalse(Regex("[0-9]").containsMatchIn(broken.body), "a piece of a number is no number: ${broken.body}")
        assertTrue("OTP" in broken.body && "for the shop" in broken.body, broken.body)
        assertEquals(ASHA, broken.address)
        // Android may bring the same message again, and this time it can be read.
        assertNotEquals(SmsIntentReader.identity(listOf(good[0], byteArrayOf(7, 1), good[2]), 1), broken.identity)
        assertEquals(SmsIntentReader.identity(good, 1), whole.identity)
    }

    @Test fun `8 - a gap at the start or the end, and a number over two good parts`() {
        val at = phone.time - 2_000
        val bad = byteArrayOf(7, 1)
        fun body(vararg parts: String?) = SmsIntentReader.read(Pdus.intent(*parts.mapIndexed { i, text -> text?.let { Pdus.deliver(ASHA, it, at, part = i + 1 to parts.size) } ?: bad }.toTypedArray()), "unreadable", "unknown")!!.body
        assertEquals("[…] is your code", body(null, "12", "34 is your code"))
        assertEquals("Pay Rs. […]", body("Pay Rs. 1", "2,5", null))
        assertEquals("Hello […] bye", body("Hello", null, null, "bye"))
        assertEquals("unreadable", body("12", null))
        assertEquals("unreadable", body(null, null))
        assertEquals("Hello 12 34", body("Hello 12", " 34"))
    }

    // ---- 9 The start of the app finds a message in the moment when it is written

    @Test fun `9 - whoever sees the message in the journal knows that nobody has worked on it`() {
        val journal = phone.journal
        journal.add(phone.sms("warm"))
        repeat(400) { round ->
            phone.time += 1
            val fresh = CompletableDeferred<Boolean>()
            val start = java.util.concurrent.CountDownLatch(1)
            val looker = Thread {
                start.countDown()
                val end = System.nanoTime() + 5_000_000_000
                while (System.nanoTime() < end) {
                    val id = journal.lastReceivedAt()?.takeIf { it == phone.time }?.let { journal.open().last().id } ?: continue
                    fresh.complete(journal.isUntouched(id))
                    return@Thread
                }
                fresh.complete(false)
            }.apply { this.start() }
            start.await()
            journal.add(phone.sms("Message $round"))
            looker.join()
            assertTrue(runBlocking { fresh.await() }, "round $round")
        }
    }

    // ---- 18 The line in the log

    private fun lines(work: () -> Unit): List<String> {
        ShadowLog.clear()
        work()
        return ShadowLog.getLogsForTag("SmsArrival").orEmpty().map { it.msg }.also { println("LOG $it") }
    }

    private fun assertTold(line: String, vararg never: String) = never.forEach { assertFalse(Regex("\\b$it \\d").containsMatchIn(line), "\"$it\" is not true: $line") }

    @Test fun `18 - nothing could be stored - the line does not say so`() {
        store.refuses = true
        val line = lines { runBlocking { phone.telephony.inbound.receiveWithoutJournal(phone.sms("Dinner at 8?"), phone.time) } }.single()
        assertTold(line, "stored", "indexed")
        assertTrue(Regex("\\bshown \\d").containsMatchIn(line), line)
    }

    @Test fun `18 - a blocked sender, and notifications that are switched off - not shown`() {
        ports.change = { it.copy(blocked = true) }
        assertTold(lines { deliver("Buy now") }.single(), "shown")
        ports.change = { it }
        shadowOf(manager).setNotificationsEnabled(false)
        assertTold(lines { deliver("Dinner at 8?") }.single(), "shown")
    }

    @Test fun `18 - the index fails - not indexed`() {
        ports.previewing = {}
        ports.sorting = { error("the index is broken") }
        ports.previewing = {}
        val line = lines { deliver("Dinner at 8?") }.single()
        assertTold(line, "indexed")
        assertTrue(Regex("\\bshown \\d").containsMatchIn(line), line)
    }

    @Test fun `18 - all is well`() {
        val line = lines { deliver("Dinner at 8?") }.single()
        for (step in listOf("sorted", "stored", "shown", "indexed")) assertTrue(Regex("\\b$step \\d").containsMatchIn(line), "$step: $line")
    }
}
