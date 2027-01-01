package com.dhananjaytech.messages.telephony

import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.pm.ShortcutInfoChangeListener
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import com.dhananjaytech.messages.model.Participant
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.ChatOverrides
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockScreenText
import com.dhananjaytech.messages.telephony.Phone.Companion.ASHA
import com.dhananjaytech.messages.telephony.alarm.SystemAlarms
import com.dhananjaytech.messages.telephony.notify.Notifier
import com.dhananjaytech.messages.telephony.receive.ArrivalNotifier
import com.dhananjaytech.messages.telephony.receive.Entry
import com.dhananjaytech.messages.telephony.receive.Inbound
import com.dhananjaytech.messages.telephony.receive.Recovery
import com.dhananjaytech.messages.telephony.receive.SmsDeliverReceiver
import com.dhananjaytech.messages.telephony.store.SmsStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The notification of a new SMS comes before the index, and stays as safe as after it. */
@RunWith(RobolectricTestRunner::class)
class ShownFirstTest {
    private val phone = Phone()
    private val store get() = phone.store
    private val ports get() = phone.ports
    private val otp = "Your code is 482916"

    @After fun stop() = phone.stop()

    private fun bodies() = store.rows("sms").map { it["body"] }
    private fun channel() = phone.shown.singleOrNull()?.notification?.channelId
    /** Every post has its own. */
    private fun stamp() = phone.shown.single().notification.extras.getString(Notifier.STAMP)
    private fun receive(body: String) = phone.journal.add(phone.sms(body)).let { added -> phone.launch { phone.telephony.inbound.receive(added) } }
    private fun settings(change: (AppSettings) -> AppSettings) { ports.settingsState.value = change(AppSettings()) }

    // ---- What has to happen before the notification

    @Test fun `steps before the notification - the store and one reading in memory, nothing else`() {
        fun steps(early: Boolean): List<String> {
            val steps = CopyOnWriteArrayList<String>()
            val screen = object : ArrivalNotifier {
                override suspend fun plain(entry: Entry) = true.also { steps += "plain" }
                override suspend fun sorted(entry: Entry, arrival: Arrival, improves: Boolean) = true.also { steps += "notify" }
                override suspend fun waiting(entry: Entry) = Unit
            }
            ports.sorting = { steps += "index" }
            ports.previewing = if (early) ({ steps += "read in memory" }) else null
            store.before = { steps += it }
            val inbound = Inbound(
                phone.journal, SmsStore(phone.app), screen, ports::index, Recovery(phone.journal, SystemAlarms(phone.app).recovery), CoroutineScope(Dispatchers.IO),
                preview = { entry -> ports.preview(entry.sms, entry.receivedAt)?.let { found -> { found } } },
            )
            runBlocking { inbound.receive(phone.journal.add(phone.sms("$otp $early"))) }
            store.before = {}
            assertTrue(phone.journal.open().isEmpty())
            return steps
        }
        val now = steps(early = true)
        val before = steps(early = false)
        println("STEPS now    $now")
        println("STEPS before $before")
        assertEquals(setOf("query mms-sms/threadID", "insert sms/inbox", "read in memory"), now.takeWhile { it != "notify" }.toSet())
        assertEquals(3, now.indexOf("notify"))
        assertEquals("index", now[4])
        assertEquals(1, now.count { it == "notify" })
        assertTrue(before.indexOf("index") < before.indexOf("notify"))
    }

    @Test fun `the index hangs - the sorted notification is there all the same, with its row and its links`() {
        val gate = CompletableDeferred<Unit>()
        ports.sorting = { gate.await() }
        ports.previewing = {}
        receive(otp)
        eventually("sorted at once", limitMs = 900) { channel() == "category:otp:sound" }
        val first = stamp()
        val link = shadowOf(phone.shown.single().notification.contentIntent).savedIntent
        val words = Uri.decode(link.dataString.orEmpty()) + link.extras?.keySet()?.joinToString { k -> @Suppress("DEPRECATION") link.extras!!.get(k).toString() }
        assertTrue("SMS:" + store.rows("sms").single()["_id"] in words, "the message in Android's store: $words")
        gate.complete(Unit)
        eventually("finished") { phone.journal.open().isEmpty() }
        assertEquals(first, stamp(), "not a second time")
        assertEquals(listOf<String?>(otp), bodies())
        assertNull(phone.alarm(SystemAlarms.RECOVER))
    }

    @Test fun `the start of the app finds the message first - still no search in the store and one notification`() {
        val asked = CopyOnWriteArrayList<String>()
        store.before = { asked += it }
        val added = phone.journal.add(phone.sms(otp))
        runBlocking { phone.telephony.resume(); phone.telephony.inbound.receive(added) }
        assertEquals("category:otp:sound", channel())
        assertFalse("query sms" in asked.takeWhile { it != "insert sms/inbox" }, "$asked")
        assertEquals(1, ports.previews.get())
        assertEquals(listOf<String?>(otp), bodies())
    }

    // ---- The process dies

    private fun killedIn(hook: () -> Unit) {
        hook()
        receive(otp)
        phone.awaitKill()
        store.before = {}; store.after = {}; ports.sorting = {}; ports.previewing = {}
    }

    private fun assertFinished() {
        phone.start()
        runBlocking { phone.telephony.resume() }
        eventually("finished") { phone.journal.open().isEmpty() }
        assertEquals(listOf<String?>(otp), bodies())
        assertEquals("category:otp:sound", channel())
    }

    @Test fun `killed while the message is read for the notification`() { killedIn { ports.previewing = { phone.kill() } }; assertFinished() }

    @Test fun `killed while Android stores it`() { killedIn { store.before = { if (it == "insert sms/inbox") phone.kill() } }; assertFinished() }

    @Test fun `killed after Android stored it and before we know`() { killedIn { store.after = { if (it == "insert sms/inbox") phone.kill() } }; assertFinished() }

    @Test fun `killed after the notification - the index gets it later, and it does not ring again`() {
        killedIn { ports.sorting = { phone.kill() }; ports.previewing = {} }
        val first = stamp()
        assertFinished()
        assertEquals(first, stamp())
        assertEquals(1, ports.indexed.size)
    }

    @Test fun `killed after the notification and swiped away - it does not come back`() {
        killedIn { ports.sorting = { phone.kill() }; ports.previewing = {} }
        phone.app.getSystemService(android.app.NotificationManager::class.java).cancelAll()
        phone.start()
        runBlocking { phone.telephony.resume() }
        eventually("finished") { phone.journal.open().isEmpty() }
        assertTrue(phone.shown.isEmpty())
        assertEquals(1, ports.indexed.size)
    }

    @Test fun `the index kills the app again and again - one notification, and it stops trying`() {
        ports.sorting = { phone.kill() }
        ports.previewing = {}
        receive(otp)
        phone.awaitKill()
        val first = stamp()
        repeat(3) { phone.start(); phone.launch { phone.telephony.resume() }; phone.awaitKill() }
        phone.start()
        runBlocking { phone.telephony.resume() }
        eventually("finished") { phone.journal.open().isEmpty() }
        assertEquals(first, stamp())
    }

    // ---- The reading fails

    @Test fun `the reading breaks - the long way over the index`() = runBlocking {
        ports.previewing = { error("the engine is broken") }
        phone.deliver(phone.sms(otp))
        assertEquals("category:otp:sound", channel())
        assertTrue(phone.journal.open().isEmpty())
    }

    @Test fun `the reading hangs - shown plain after a moment, and the receiver ends in time`() {
        ports.previewing = { awaitCancellation() }
        val begin = System.currentTimeMillis()
        runBlocking { phone.deliver(phone.sms("Dinner at 8?")) }
        assertTrue(System.currentTimeMillis() - begin < 9_500)
        assertEquals("Dinner at 8?", phone.shown.single().notification.text())
        assertNotNull(phone.alarm(SystemAlarms.RECOVER))
    }

    @Test fun `the reading is slow - plain, then improved without a second sound`() {
        val gate = CompletableDeferred<Unit>()
        ports.previewing = { gate.await() }
        receive(otp)
        eventually("plain") { channel() == "new" }
        gate.complete(Unit)
        eventually("improved") { channel() == "category:otp:sound" }
        assertTrue(phone.shown.single().notification.isSilent())
    }

    // ---- A full disk

    @Test fun `Android's store refuses - shown plain and kept, sorted when there is room`() {
        store.refuses = true
        runBlocking { phone.deliver(phone.sms(otp)) }
        assertEquals("new", channel())
        assertEquals(1, phone.journal.open().size)
        store.refuses = false
        assertFinished()
    }

    @Test fun `our disk is full - stored before anything else, then sorted at once, then the index`() = runBlocking {
        val steps = CopyOnWriteArrayList<String>()
        store.after = { if (it.startsWith("insert")) steps += "stored" }
        ports.sorting = { steps += if (phone.shown.isEmpty()) "index before it is shown" else "index" }
        ports.previewing = { steps += "read" }
        phone.telephony.inbound.receiveWithoutJournal(phone.sms(otp), phone.time)
        assertEquals(listOf("stored", "read", "index"), steps.toList())
        assertEquals("category:otp:sound", channel())
        assertEquals(listOf<String?>(otp), bodies())
    }

    // ---- The same notification as after the index

    @Test fun `every choice of the user gives the same notification on both ways`() {
        val texts = listOf("Dinner at 8?", otp, "Rs 459 debited", "Your bill of Rs 699", "Big sale today", "scam: your account is closed http://x.example")
        val chat = ports.person(ASHA).id
        val choices = mapOf<String, () -> Unit>(
            "nothing special" to { settings { it } },
            "locked phone shows nothing" to { settings { it.copy(notifications = it.notifications.copy(lockScreen = LockScreenText.HIDE_ALL)) }; lock(true) },
            "locked phone hides codes" to { settings { it.copy(notifications = it.notifications.copy(lockScreen = LockScreenText.HIDE_CODES)) }; lock(true) },
            "no preview" to { settings { it.copy(notifications = it.notifications.copy(preview = false)) } },
            "Money is locked" to { settings { it.copy(lock = it.lock.copy(scope = LockScope.MONEY)) } },
            "the chat is locked" to { settings { it.copy(lock = it.lock.copy(scope = LockScope.CHOSEN_CHATS, chats = setOf(chat))) } },
            "the app is locked" to { settings { it.copy(lock = it.lock.copy(scope = LockScope.WHOLE_APP)) } },
            "muted" to { ports.change = { it.copy(muted = true) } },
            "blocked" to { ports.change = { it.copy(blocked = true) } },
        )
        val different = mutableListOf<String>()
        for ((name, choose) in choices) for (text in texts) {
            fun look(early: Boolean): String {
                lock(false); settings { it }; ports.change = { it }
                choose()
                phone.app.getSystemService(android.app.NotificationManager::class.java).cancelAll()
                phone.time += 3_600_000
                ports.previewing = if (early) ({}) else null
                val count = ports.previews.get()
                runBlocking { phone.deliver(phone.sms(text)) }
                assertEquals(if (early) count + 1 else count, ports.previews.get())
                return phone.shown.joinToString { "${it.tag.replace(Regex("\\d{3,}"), "n")} ${it.notification.channelId} silent=${it.notification.isSilent()} ${it.notification.readable()}".replace(Regex("SMS:\\d+|\\d+ min.*? ago"), "#") }
            }
            val before = look(early = false)
            val now = look(early = true)
            if (before != now) different += "$name / $text\n  before $before\n  now    $now"
            if (name == "the chat is locked" || name == "the app is locked") assertFalse(text in now, "$name: $now")
            if (name == "blocked") assertEquals("", now)
        }
        assertEquals("", different.joinToString("\n"))
    }

    @Test fun `one notification reads the photo and tells Android the person once`() {
        val opened = AtomicInteger()
        val png = ByteArrayOutputStream().also { Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        shadowOf(phone.app.contentResolver).registerInputStreamSupplier(Uri.parse("content://photo/asha")) { opened.incrementAndGet(); png.inputStream() }
        ports.change = { it.copy(participants = listOf(Participant(ASHA, "Asha", "content://photo/asha", isSavedContact = true))) }
        val pushed = AtomicInteger()
        listen(object : ShortcutInfoChangeListener() { override fun onShortcutAdded(shortcuts: List<ShortcutInfoCompat>) { pushed.incrementAndGet() } })
        try {
            // Her own tone: her channel, the shortcut and the version for the locked phone all name her.
            settings { it.copy(chats = mapOf(ports.person(ASHA).id to ChatOverrides(sound = "content://media/tone/1"))) }
            for (round in 1..2) {
                phone.time += 3_600_000
                runBlocking { phone.deliver(phone.sms("Dinner at $round?")) }
                assertEquals(round, pushed.get(), "shortcuts")
                assertEquals(1, opened.get(), "photos read")
            }
        } finally { listen(null) }
        assertNotNull(phone.shown.single().notification.shortcutId)
    }

    private fun listen(to: ShortcutInfoChangeListener?) =
        ShortcutManagerCompat::class.java.declaredMethods.first { it.name == "setShortcutInfoChangeListeners" }.apply { isAccessible = true }.invoke(null, listOfNotNull(to))

    private fun lock(locked: Boolean) = shadowOf(phone.app.getSystemService(android.app.KeyguardManager::class.java)).run { setKeyguardLocked(locked); setIsDeviceLocked(locked) }

    @Test fun `through the real receiver`() {
        ports.sorting = { awaitCancellation() }
        ports.previewing = {}
        phone.app.sendOrderedBroadcast(Pdus.intent(Pdus.deliver(ASHA, otp, System.currentTimeMillis(), false)).setClass(phone.app, SmsDeliverReceiver::class.java), null)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        eventually("sorted") { channel() == "category:otp:sound" }
        assertNotNull(phone.alarm(SystemAlarms.RECOVER), "a kill before the index is noticed")
    }
}
