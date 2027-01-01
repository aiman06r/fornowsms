package com.dhananjaytech.messages.telephony

import android.content.Intent
import android.provider.Telephony.Sms.Intents
import com.dhananjaytech.messages.telephony.Phone.Companion.ASHA
import com.dhananjaytech.messages.telephony.Phone.Companion.RAVI
import com.dhananjaytech.messages.telephony.alarm.SystemAlarms
import com.dhananjaytech.messages.telephony.db.TelephonyDb
import com.dhananjaytech.messages.telephony.receive.ArrivalNotifier
import com.dhananjaytech.messages.telephony.receive.BeforeUnlock
import com.dhananjaytech.messages.telephony.receive.Entry
import com.dhananjaytech.messages.telephony.receive.Inbound
import com.dhananjaytech.messages.telephony.receive.IncomingKind
import com.dhananjaytech.messages.telephony.receive.ReceivedTime
import com.dhananjaytech.messages.telephony.receive.Recovery
import com.dhananjaytech.messages.telephony.receive.SmsDeliverReceiver
import com.dhananjaytech.messages.telephony.receive.SmsIntentReader
import com.dhananjaytech.messages.telephony.receive.Step
import com.dhananjaytech.messages.telephony.store.SmsStore
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A received message is never lost and never doubled, whatever happens on the way. */
@RunWith(RobolectricTestRunner::class)
class ReceiveTest {
    private val phone = Phone()
    private val store get() = phone.store

    @After fun stop() = phone.stop()

    private fun bodies() = store.rows("sms").map { it["body"] }

    /** Exactly one row, one notification, nothing left to do. */
    private fun assertDone(body: String) {
        eventually("stored once: ${bodies()}") { bodies() == listOf(body) }
        eventually("finished") { phone.journal.open().isEmpty() }
        assertEquals(1, phone.shown.size, "one notification")
        assertTrue(phone.shown.single().notification.let { body in it.lines() || it.text() == body })
        assertEquals(listOf(body), bodies())
    }

    @Test fun `stored, sorted and shown`() = runBlocking {
        phone.deliver(phone.sms("Dinner at 8?"))
        assertDone("Dinner at 8?")
        val row = store.rows("sms").single()
        assertEquals(ASHA, row["address"])
        assertEquals("1", row["type"])
        assertEquals("0", row["read"])
        assertEquals("1", row["sub_id"])
        assertEquals(phone.time.toString(), row["date"])
        assertEquals("category:personal:sound", phone.shown.single().notification.channelId)
        assertNull(phone.alarm(SystemAlarms.RECOVER), "no alarm stays behind")
    }

    // ---- The process dies at each step

    private fun dieAt(hook: (die: () -> Unit) -> Unit, restore: () -> Unit) {
        hook { phone.kill() }
        val added = phone.journal.add(phone.sms("Dinner at 8?"))
        phone.launch { phone.telephony.inbound.receive(added) }
        phone.awaitKill()
        restore()
        phone.start()
        runBlocking { phone.telephony.resume() }
        assertDone("Dinner at 8?")
    }

    @Test fun `killed right after the journal`() {
        phone.journal.add(phone.sms("Dinner at 8?"))
        phone.start()
        runBlocking { phone.telephony.resume() }
        assertDone("Dinner at 8?")
    }

    @Test fun `killed before Android stores it`() = dieAt({ die -> store.before = { if (it == "insert sms/inbox") die() } }) { store.before = {} }

    @Test fun `killed after Android stored it and before we know`() = dieAt({ die -> store.after = { if (it == "insert sms/inbox") die() } }) { store.after = {} }

    @Test fun `killed while sorting`() = dieAt({ die -> phone.ports.sorting = { die() } }) { phone.ports.sorting = {} }

    @Test fun `killed again and again while sorting still shows it once and stops trying`() {
        phone.journal.add(phone.sms("Dinner at 8?"))
        phone.ports.sorting = { phone.kill() }
        repeat(4) { round ->
            phone.start()
            phone.launch { phone.telephony.resume() }
            phone.awaitKill()
            // The first time it is sorted before it is shown; the alarm comes back after ten seconds.
            assertEquals(if (round == 0) 0 else 1, phone.shown.size, "shown although the sorting kills the app")
        }
        phone.start()
        runBlocking { phone.telephony.resume() }
        assertDone("Dinner at 8?")
    }

    @Test fun `a kill leaves an alarm that starts the app again`() {
        phone.ports.sorting = { phone.kill() }
        broadcast(deliverIntent("Dinner at 8?"))
        phone.awaitKill()
        assertNotNull(phone.alarm(SystemAlarms.RECOVER))
    }

    @Test fun `resume two times at once stores one row`() = runBlocking {
        phone.journal.add(phone.sms("Dinner at 8?"))
        phone.start()
        val first = launch { phone.telephony.resume() }
        val second = launch { phone.telephony.resume() }
        first.join(); second.join()
        assertDone("Dinner at 8?")
    }

    // ---- The notification fails

    @Test fun `showing fails - the alarm tries again and does not give up at once`() = runBlocking {
        var fails = true
        val shown = mutableListOf<String>()
        val notifier = object : ArrivalNotifier {
            private fun show(entry: Entry) { if (fails) error("Android is restarting"); shown += entry.sms.body }
            override suspend fun plain(entry: Entry) = true.also { show(entry) }
            override suspend fun sorted(entry: Entry, arrival: Arrival, improves: Boolean) = true.also { show(entry) }
            override suspend fun waiting(entry: Entry) = show(entry)
        }
        val recovery = Recovery(phone.journal, SystemAlarms(phone.app).recovery)
        val inbound = Inbound(phone.journal, SmsStore(phone.app), notifier, phone.ports::index, recovery, this)
        inbound.receive(phone.journal.add(phone.sms("Dinner at 8?")))
        assertEquals(1, phone.journal.open().size, "stored but not shown is not finished")
        assertNotNull(phone.alarm(SystemAlarms.RECOVER))

        fails = false
        inbound.resume()
        assertEquals("Dinner at 8?", shown.first())
        assertEquals(listOf("Dinner at 8?"), bodies())
        assertTrue(phone.journal.open().isEmpty())
    }

    @Test fun `the settings cannot be read - shown all the same, without the text`() = runBlocking {
        phone.ports.settingsBroken = true
        phone.start()
        phone.deliver(phone.sms("Dinner at 8?"))
        assertEquals(listOf<String?>("Dinner at 8?"), bodies())
        assertEquals("New message", phone.shown.single().notification.text())
        assertTrue(phone.journal.open().isEmpty())
    }

    // ---- Sorting fails or is slow

    @Test fun `sorting fails - shown plain, sorted later without a second row`() = runBlocking {
        phone.ports.sorting = { error("index is broken") }
        phone.deliver(phone.sms("Dinner at 8?"))
        assertEquals("Dinner at 8?", phone.shown.single().notification.text())
        assertEquals("new", phone.shown.single().notification.channelId)
        assertEquals(1, bodies().size)
        assertNotNull(phone.alarm(SystemAlarms.RECOVER), "it is tried again")

        phone.ports.sorting = {}
        phone.telephony.resume()
        assertDone("Dinner at 8?")
        assertEquals("category:personal:sound", phone.shown.single().notification.channelId)
    }

    @Test fun `sorting is slow - plain after a second, improved in place without a second sound`() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        phone.ports.sorting = { gate.await() }
        val added = phone.journal.add(phone.sms("Your code is 482916", from = "JD-SWIGGY-T"))
        phone.launch { phone.telephony.inbound.receive(added) }
        eventually("plain") { phone.shown.singleOrNull()?.notification?.channelId == "new" }
        val tag = phone.shown.single().tag
        gate.complete(Unit)
        eventually("improved") { phone.shown.singleOrNull()?.notification?.channelId == "category:otp:sound" }
        assertEquals(tag, phone.shown.single().tag)
        assertEquals("482 916", phone.shown.single().notification.title())
        assertTrue(phone.shown.single().notification.isSilent(), "the plain one already rang")
    }

    @Test fun `sorting hangs - the receiver still ends in time and the message is shown`() {
        phone.ports.sorting = { awaitCancellation() }
        val added = phone.journal.add(phone.sms("Dinner at 8?"))
        val begin = System.currentTimeMillis()
        runBlocking { phone.telephony.inbound.receive(added) }
        assertTrue(System.currentTimeMillis() - begin < 9_500, "Android's limit is 10 seconds")
        assertEquals("Dinner at 8?", phone.shown.single().notification.text())
        assertNotNull(phone.alarm(SystemAlarms.RECOVER))
    }

    @Test fun `swiped away while plain - the sorted one does not come back`() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        phone.ports.sorting = { gate.await() }
        val added = phone.journal.add(phone.sms("Dinner at 8?"))
        phone.launch { phone.telephony.inbound.receive(added) }
        eventually("plain") { phone.shown.size == 1 }
        phone.app.getSystemService(android.app.NotificationManager::class.java).cancelAll()
        gate.complete(Unit)
        eventually("done") { phone.journal.open().isEmpty() }
        assertTrue(phone.shown.isEmpty())
    }

    // ---- Android's store refuses

    @Test fun `store throws - shown, kept, and stored later`() = runBlocking {
        store.before = { if (it.startsWith("insert")) throw IllegalStateException("disk") }
        phone.deliver(phone.sms("Dinner at 8?"))
        assertEquals("Dinner at 8?", phone.shown.single().notification.text())
        assertEquals("Dinner at 8?", phone.journal.open().single().sms.body, "the text is still on our disk")
        assertNotNull(phone.alarm(SystemAlarms.RECOVER))
        store.before = {}
        phone.telephony.resume()
        assertDone("Dinner at 8?")
    }

    @Test fun `store answers with row 0 - that is a refusal, not a success`() = runBlocking {
        store.refuses = true
        phone.deliver(phone.sms("Dinner at 8?"))
        assertEquals(Step.RECEIVED, phone.journal.open().single().step)
        assertEquals(1, phone.shown.size)
        store.refuses = false
        phone.telephony.resume()
        assertDone("Dinner at 8?")
    }

    @Test fun `our own disk is full - Android's store and the notification still work`() = runBlocking {
        phone.telephony.inbound.receiveWithoutJournal(phone.sms("Dinner at 8?"), phone.time)
        assertEquals(listOf<String?>("Dinner at 8?"), bodies())
        assertEquals(1, phone.shown.size)
    }

    @Test fun `our disk and Android's store fail for a moment - shown at once and stored after it`() = runBlocking {
        store.before = { if (it.startsWith("insert")) throw IllegalStateException("disk") }
        val job = kotlinx.coroutines.GlobalScope.launch { phone.telephony.inbound.receiveWithoutJournal(phone.sms("Dinner at 8?"), phone.time) }
        eventually("shown") { phone.shown.singleOrNull()?.notification?.text() == "Dinner at 8?" }
        store.before = {}
        job.join()
        assertEquals(listOf<String?>("Dinner at 8?"), bodies())
    }

    // ---- Through the real receiver and Android's own parser

    private fun deliverIntent(text: String, from: String = ASHA, at: Long = System.currentTimeMillis(), flash: Boolean = false) =
        Pdus.intent(Pdus.deliver(from, text, at, flash)).setClass(phone.app, SmsDeliverReceiver::class.java)

    private fun broadcast(intent: Intent) { phone.app.sendOrderedBroadcast(intent, null); shadowOf(android.os.Looper.getMainLooper()).idle() }

    @Test fun `a real broadcast is stored and shown`() {
        broadcast(deliverIntent("नमस्ते 👋"))
        assertDone("नमस्ते 👋")
        assertEquals(ASHA, store.rows("sms").single()["address"])
    }

    @Test fun `a message in three parts becomes one`() {
        val parts = listOf("One ", "two ", "three")
        val pdus = parts.mapIndexed { i, text -> Pdus.deliver(ASHA, text, System.currentTimeMillis(), part = i + 1 to 3) }
        broadcast(Pdus.intent(*pdus.toTypedArray()).setClass(phone.app, SmsDeliverReceiver::class.java))
        assertDone("One two three")
    }

    @Test fun `class 0 is stored too and always rings`() {
        phone.ports.settingsState.value = phone.ports.settingsState.value.let { it.copy(notifications = it.notifications.copy(categories = mapOf(com.dhananjaytech.messages.model.CategoryId.PERSONAL to com.dhananjaytech.messages.model.settings.NotifyMode.SILENT))) }
        broadcast(deliverIntent("Low balance", flash = true))
        assertDone("Low balance")
        assertEquals("new", phone.shown.single().notification.channelId)
    }

    @Test fun `no sender`() {
        broadcast(deliverIntent("Hello", from = ""))
        assertDone("Hello")
        assertEquals(Phone.UNKNOWN, store.rows("sms").single()["address"])
    }

    @Test fun `a company sender keeps its exact name`() {
        broadcast(deliverIntent("Hello", from = "JD-HDFCBK-S"))
        assertDone("Hello")
        assertEquals("JD-HDFCBK-S", store.rows("sms").single()["address"])
    }

    @Test fun `bytes that nobody can read are still a message`() {
        broadcast(Pdus.intent(byteArrayOf(1, 2, 3)).setClass(phone.app, SmsDeliverReceiver::class.java))
        eventually("stored") { bodies() == listOf<String?>("This message could not be read") }
        eventually("shown") { phone.shown.size == 1 }
    }

    @Test fun `delivered two times by Android is one message`() {
        val at = System.currentTimeMillis()
        broadcast(deliverIntent("Dinner at 8?", at = at))
        assertDone("Dinner at 8?")
        broadcast(deliverIntent("Dinner at 8?", at = at))
        Thread.sleep(300)
        assertDone("Dinner at 8?")
    }

    @Test fun `the same text on the other SIM is another message`() = runBlocking {
        phone.deliver(phone.sms("Hello", sub = 1))
        phone.deliver(phone.sms("Hello", sub = 2))
        assertEquals(listOf<String?>("1", "2"), store.rows("sms").map { it["sub_id"] })
    }

    @Test fun `the rest of the app is broken - the message is stored and shown plain`() {
        (phone.app as TestApp).make = { error("database is damaged") }
        broadcast(deliverIntent("Dinner at 8?"))
        eventually("stored") { bodies() == listOf<String?>("Dinner at 8?") }
        eventually("shown, but nobody knows what the user hides") { phone.shown.singleOrNull()?.notification?.run { title() == ASHA && text() == "New message" } == true }
    }

    @Test fun `another action is ignored`() {
        SmsDeliverReceiver().onReceive(phone.app, Intent(Intents.SMS_RECEIVED_ACTION))
        assertTrue(phone.journal.open().isEmpty())
    }

    // ---- Time and order

    @Test fun `several messages in one moment keep their order and all appear`() = runBlocking {
        val texts = (1..6).map { "Message $it" }
        texts.map { phone.journal.add(phone.sms(it)) }.map { launch { phone.telephony.inbound.receive(it) } }.forEach { it.join() }
        val rows = store.rows("sms").sortedBy { it["date"]!!.toLong() }
        assertEquals(texts, rows.map { it["body"] })
        assertEquals(6, rows.map { it["date"] }.toSet().size, "each has its own time")
        assertEquals(1, phone.shown.size, "one chat, one notification")
        assertEquals(texts.toSet(), phone.shown.single().notification.lines().toSet())
    }

    @Test fun `messages of different people in one moment each get a notification`() = runBlocking {
        listOf(ASHA, RAVI, "+919000000003").map { phone.journal.add(phone.sms("Hello", from = it)) }.map { launch { phone.telephony.inbound.receive(it) } }.forEach { it.join() }
        assertEquals(3, phone.shown.size)
    }

    @Test fun `wrong clocks`() {
        val now = phone.time
        assertEquals(now, ReceivedTime.choose(now, 0), "no time from the network")
        assertEquals(now, ReceivedTime.choose(now, now - 86_400_000), "late delivery: shown at the time it came")
        assertEquals(now, ReceivedTime.choose(now, now + 10 * 86_400_000), "network clock ahead")
        assertEquals(now, ReceivedTime.choose(1_000, now), "phone clock reset to 1970")
        assertFalse(ReceivedTime.plausible(now, now + 3 * 86_400_000))
    }

    @Test fun `without a network time an old repeat is a new message`() = runBlocking {
        phone.deliver(phone.sms("Hello", sentAt = 0))
        phone.time += 5_000
        phone.deliver(phone.sms("Hello", sentAt = 0))
        assertEquals(1, bodies().size, "Android repeats within seconds")
        phone.time += 120_000
        phone.deliver(phone.sms("Hello", sentAt = 0))
        assertEquals(2, bodies().size)
    }

    // ---- Before the first unlock

    @Test fun `a message before the first unlock is kept and finished after it`() {
        shadowOf(phone.app.getSystemService(android.os.UserManager::class.java)).setUserUnlocked(false)
        broadcast(deliverIntent("Dinner at 8?"))
        assertTrue(bodies().isEmpty(), "the store is still locked")
        eventually("no text before the unlock") { phone.shown.single().notification.title() == "New message" }

        shadowOf(phone.app.getSystemService(android.os.UserManager::class.java)).setUserUnlocked(true)
        phone.start()
        runBlocking { phone.telephony.resume() }
        assertDone("Dinner at 8?")
        assertFalse(phone.app.createDeviceProtectedStorageContext().getDatabasePath(TelephonyDb.FILE).let { it.exists() && it.path != phone.app.getDatabasePath(TelephonyDb.FILE).path })
    }

    @Test fun `kept before the unlock and delivered again by Android is one message`() = runBlocking {
        val sms = phone.sms("Dinner at 8?")
        BeforeUnlock.keep(phone.app, sms, IncomingKind.SMS, null) { phone.time }
        phone.start()
        phone.telephony.resume()
        phone.deliver(sms)
        assertDone("Dinner at 8?")
    }

    // ---- The start of the app

    @Test fun `a message that arrives while the app starts is finished once, by the start or by its receiver`() = runBlocking {
        val added = phone.journal.add(phone.sms("Big sale today", from = "AD-SHOPPY-P"))
        val start = phone.launch { phone.telephony.resume() }
        phone.telephony.inbound.receive(added)
        start.join(10_000)
        assertEquals(1, phone.shown.size, phone.shown.toString())
        assertEquals("category:offers:silent", phone.shown.single().notification.channelId)
    }

    @Test fun `finished messages are forgotten after two weeks`() = runBlocking {
        phone.deliver(phone.sms("Hello"))
        val id = 1L
        assertEquals("", phone.journal.entry(id)!!.sms.body, "the journal does not keep the text")
        phone.time += 15L * 86_400_000
        phone.telephony.resume()
        assertNull(phone.journal.entry(id))
    }
}
