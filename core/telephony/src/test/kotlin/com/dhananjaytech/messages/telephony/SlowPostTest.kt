package com.dhananjaytech.messages.telephony

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.net.Uri
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.ChatOverrides
import com.dhananjaytech.messages.model.settings.LockScreenText
import com.dhananjaytech.messages.telephony.Phone.Companion.ASHA
import com.dhananjaytech.messages.telephony.Phone.Companion.RAVI
import com.dhananjaytech.messages.telephony.notify.Notifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowNotificationManager
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Android takes a notification over in its own time, and drops some without a word. */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [SlowPostTest.SlowAndroid::class])
class SlowPostTest {
    @Implements(NotificationManager::class)
    class SlowAndroid : ShadowNotificationManager() {
        class Given(val tag: String, val notification: Notification) { val stamp = notification.extras.getString(Notifier.STAMP) }

        @Implementation override fun notify(tag: String?, id: Int, notification: Notification) {
            val given = Given(tag.orEmpty(), notification)
            all += given
            if (drops(given)) return
            if (takes == 0L) return super.notify(tag, id, notification)
            synchronized(coming) { coming += given }
            queue.schedule({ synchronized(coming) { if (coming.remove(given)) super.notify(tag, id, notification) } }, takes, TimeUnit.MILLISECONDS)
        }

        @Implementation override fun cancel(tag: String?, id: Int) = synchronized(coming) { coming.removeAll { it.tag == tag }; super.cancel(tag, id) }

        companion object {
            val all = CopyOnWriteArrayList<Given>()
            private val coming = HashSet<Given>()
            /** One thread: Android keeps the order, so an older version never lands on a newer one. */
            private val queue = Executors.newSingleThreadScheduledExecutor { Thread(it).apply { isDaemon = true } }
            /** Milliseconds until it is on the screen. */
            @Volatile var takes = 0L
            @Volatile var drops: (Given) -> Boolean = { false }
            fun reset() { all.clear(); synchronized(coming) { coming.clear() }; takes = 0; drops = { false } }
        }
    }

    private lateinit var phone: Phone
    private val manager get() = phone.app.getSystemService(NotificationManager::class.java)
    private val shop = "VM-EXAMPL"
    private val code = "Your code is 482916"
    /** Every time a message was given to Android, without the lines of the groups. */
    private val given get() = SlowAndroid.all.filter { !it.tag.startsWith(Notifier.GROUP) }
    private val only get() = checkNotNull(phone.shown.singleOrNull()) { "not one notification: " + phone.shown.map { it.tag } }.notification
    private val journal get() = runBlocking { phone.journal.open() }

    @Before fun start() { SlowAndroid.reset(); phone = Phone() }
    @After fun stop() { phone.stop(); SlowAndroid.reset() }

    private fun settings(change: (AppSettings) -> AppSettings) { phone.ports.settingsState.value = change(phone.ports.settingsState.value) }
    private fun receive(body: String, from: String = shop) { phone.time += 60_000; runBlocking { phone.deliver(phone.sms(body, from)) } }
    private fun dropFirst(times: Int, which: (SlowAndroid.Given) -> Boolean = { !it.tag.startsWith(Notifier.GROUP) }) {
        val left = java.util.concurrent.atomic.AtomicInteger(times)
        SlowAndroid.drops = { which(it) && left.getAndDecrement() > 0 }
    }

    /** Android drops the first version, then [meanwhile] happens, and the message is finished. */
    private fun dropped(body: String = code, from: String = shop, meanwhile: () -> Unit) {
        dropFirst(1)
        val work = phone.launch { phone.deliver(phone.sms(body, from)) }
        eventually("given to Android") { given.size == 1 }
        assertTrue(phone.shown.isEmpty())
        meanwhile()
        work.join(6_000)
        assertFalse(work.isAlive)
    }

    // ---- Many at once

    @Test fun noUnconfirmedCodeCanBeEvictedAsDelivered() {
        SlowAndroid.drops = { true }
        runBlocking {
            (0 until 19).map { i -> async(Dispatchers.IO) {
                phone.deliver(phone.sms("Your code is ${482910 + i}", "VM-EXAMP$i"))
            } }.awaitAll()
        }
        assertTrue(phone.shown.isEmpty())
        assertEquals(19, journal.size)
    }

    @Test fun changingVibrationCannotBypassADisabledChannelOrEvictAnotherMessage() {
        val id = "category:otp:sound"
        manager.createNotificationChannel(android.app.NotificationChannel(id, "Codes", NotificationManager.IMPORTANCE_NONE))
        settings { it.copy(notifications = it.notifications.copy(vibrate = false)) }
        repeat(Notifier.MAX_SHOWN) { receive("Hello", "+9190000000${10 + it}") }
        val before = phone.shown.map { it.tag }.toSet()
        receive(code)
        assertEquals(before, phone.shown.map { it.tag }.toSet())
        assertTrue(given.none { it.tag.startsWith("message:") })
    }

    @Test fun unknownClassificationCannotRingPastADisabledCodeChannel() {
        manager.createNotificationChannel(android.app.NotificationChannel("category:otp:sound", "Codes", NotificationManager.IMPORTANCE_NONE))
        phone.ports.sorting = { error("busy") }
        receive(code)
        assertTrue(given.all { it.notification.isSilent() })
    }

    @Test fun codesThatAreOffAreNotOnTheLockScreenBeforeTheyAreSorted() {
        manager.createNotificationChannel(android.app.NotificationChannel("category:otp:sound", "Codes", NotificationManager.IMPORTANCE_NONE))
        phone.ports.sorting = { error("busy") }
        shadowOf(phone.app.getSystemService(android.app.KeyguardManager::class.java)).setKeyguardLocked(true)
        for (body in listOf("Your code is 482916", "Your code is 482  916", "Tell the guard 482  916")) {
            SlowAndroid.all.clear(); receive(body)
            assertTrue(given.any { it.tag.startsWith("message:") || it.tag.startsWith("new:") }, given.map { it.tag }.toString())
            assertTrue(given.none { "482" in it.notification.readable() }, body)
        }
    }

    @Config(sdk = [36], shadows = [SlowAndroid::class])
    @Test fun aCodeThatIsHiddenNowNeverComesUpOnTheOtherChannel() {
        settings { it.copy(otp = it.otp.copy(sticky = true)) }
        shadowOf(phone.app.getSystemService(android.os.PowerManager::class.java)).setIsInteractive(true)
        receive("Your code is 482916")
        fun hold() = runBlocking { phone.telephony.holdBanner() }
        hold(); assertEquals("sticky", phone.shown.single().notification.channelId)
        manager.getNotificationChannel("category:otp:sound").lockscreenVisibility = Notification.VISIBILITY_SECRET
        shadowOf(phone.app.getSystemService(android.app.KeyguardManager::class.java)).setKeyguardLocked(true)
        val before = given.size
        SlowAndroid.drops = { "482" in it.notification.readable() }
        repeat(12) { phone.time += 3_000; hold() }
        val later = given.drop(before).filter { it.tag.startsWith("message:") }
        assertTrue(later.size > 6); assertEquals(setOf("category:otp:sound"), later.map { it.notification.channelId }.toSet())
        SlowAndroid.drops = { false }
        phone.time += 3_000; hold()
        assertEquals("category:otp:sound", phone.shown.single().notification.channelId)
    }

    @Test fun `20 messages at once and Android is slow - none lost, none twice, none waits for another`() {
        SlowAndroid.takes = 500
        val codes = (0 until 10).map { "Your code is ${482910 + it}" to "VM-EXAMP$it" }
        val texts = (0 until 5).flatMap { chat -> listOf("First of $chat", "Second of $chat").map { it to "+9190000000${10 + chat}" } }
        val begin = System.nanoTime()
        runBlocking { (codes + texts).map { (body, from) -> async(Dispatchers.IO) { phone.deliver(phone.sms(body, from)) } }.awaitAll() }
        val took = (System.nanoTime() - begin) / 1_000_000
        assertTrue(took < 5_000, "one after the other takes at least 10 s: $took ms")

        val (shownCodes, chats) = phone.shown.partition { it.tag.startsWith("message:") }
        assertEquals(codes.map { it.first.takeLast(6) }.toSet(), shownCodes.map { it.notification.title()!!.replace(" ", "") }.toSet())
        assertEquals(10, shownCodes.size)
        assertEquals((0 until 5).map { setOf("First of $it", "Second of $it") }.toSet(), chats.map { it.notification.lines().toSet() }.toSet())
        assertTrue(chats.all { it.notification.lines().size == 2 })
        assertEquals(given.size, given.map { it.stamp }.toSet().size, "nothing is given again: it would ring twice")
        // A busy computer may also need the unsorted version.
        assertEquals(20, given.count { !it.tag.startsWith(Notifier.NEW) }, given.map { it.tag }.toString())
        assertTrue(SlowAndroid.all.filter { it.tag.startsWith(Notifier.GROUP) }.groupBy { it.tag }.values.all { it.size == 1 })
        assertEquals(emptyList(), journal)
    }

    @Test fun `a dropped code comes again, and the message after it does not wait`() {
        dropFirst(2) { it.tag.startsWith("message:") }
        val first = phone.launch { phone.deliver(phone.sms(code, shop)) }
        eventually("given to Android") { given.size == 1 }
        receive("Dinner at 8?", ASHA)
        assertEquals(listOf("Dinner at 8?"), only.lines(), "while the code is still on its way")
        first.join(6_000)
        eventually("the code") { phone.shown.any { it.notification.title() == "482 916" } }
        assertEquals(3, given.count { it.tag.startsWith("message:") })
        assertEquals(2, phone.shown.size)
        assertEquals(emptyList(), journal)
    }

    @Test fun `Android takes nothing - the message stays open for the alarm`() {
        SlowAndroid.drops = { true }
        receive(code)
        assertEquals(1, journal.size)
        SlowAndroid.drops = { false }
        runBlocking { phone.start().inbound.resume() }
        eventually("the code") { only.title() == "482 916" }
        assertEquals(emptyList(), journal)
    }

    @Test fun `two messages of a chat, the first one dropped - both lines, once`() {
        dropped("First", ASHA) { receive("Second", ASHA) }
        assertEquals(listOf("First", "Second"), only.lines())
        assertEquals(2, given.size)
        assertEquals(emptyList(), journal)
    }

    // ---- Not wanted any more

    @Test fun `read in the meantime - it does not come again`() {
        dropped { phone.app.contentResolver.update(Uri.parse("content://sms/1"), ContentValues().apply { put("read", 1) }, null, null) }
        assertEquals(emptyList(), journal)
        assertEquals(1, given.size)
        assertTrue(phone.all.isEmpty())
    }

    @Test fun `deleted in the meantime - it does not come again, also when it is sticky`() {
        settings { it.copy(otp = it.otp.copy(sticky = true)) }
        dropped { phone.app.contentResolver.delete(Uri.parse("content://sms/1"), null, null) }
        // The index did not find it, so the alarm looks some more times.
        runBlocking { phone.start().inbound.resume() }
        assertEquals(1, given.size)
        assertTrue(phone.all.isEmpty())
    }

    @Config(sdk = [36])
    @Test fun `a sticky code that Android has not shown yet is not posted again without its sound`() {
        settings { it.copy(otp = it.otp.copy(sticky = true)) }
        SlowAndroid.takes = 60_000
        phone.time += 60_000
        val sent = Thread { runCatching { runBlocking { phone.deliver(phone.sms(code, shop)) } } }.apply { isDaemon = true; start() }
        eventually("given") { given.isNotEmpty() }
        val before = given.size
        shadowOf(phone.app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true)
        runBlocking { phone.telephony.holdBanner() }
        assertTrue(given.drop(before).none { it.notification.channelId == "sticky" || it.notification.groupAlertBehavior == Notification.GROUP_ALERT_SUMMARY })
        sent.interrupt()
    }

    @Config(sdk = [36])
    @Test fun `Android drops the code or the line of its group on the lock screen - it comes again`() {
        settings { it.copy(otp = it.otp.copy(sticky = true)) }
        val keyguard = shadowOf(phone.app.getSystemService(KeyguardManager::class.java))
        fun hold() = runBlocking { phone.telephony.holdBanner() }
        for (line in listOf(false, true)) {
            keyguard.setKeyguardLocked(false)
            receive(code); hold()
            phone.time += Notifier.BANNER_STAYS; hold(); hold()
            keyguard.setKeyguardLocked(true)
            val locked = phone.time
            dropFirst(1) { it.tag.startsWith(Notifier.GROUP) == line }
            hold(); phone.time += 3_000; hold()
            val tag = phone.shown.maxBy { it.notification.`when` }
            assertTrue(tag.notification.`when` >= locked)
            assertTrue(manager.activeNotifications.single { it.tag == Notifier.GROUP + tag.notification.group }.notification.`when` >= locked)
            val sent = SlowAndroid.all.size
            hold(); assertEquals(sent, SlowAndroid.all.size, "once it is there, nothing more")
            manager.cancelAll()
        }
    }

    @Test fun `Android never takes a code back to its own channel - it has an end`() {
        settings { it.copy(otp = it.otp.copy(sticky = true)) }
        shadowOf(phone.app.getSystemService(android.os.PowerManager::class.java)).setIsInteractive(true)
        fun hold() = runBlocking { phone.telephony.holdBanner() }
        receive(code); assertTrue(hold()); assertEquals("sticky", only.channelId)
        SlowAndroid.drops = { true }
        phone.time += Notifier.BANNER_STAYS + Notifier.CODE_FRESH
        var looks = 0
        while (hold()) assertTrue(++looks < 10)
        assertTrue(looks > 1)
    }

    @Test fun `a sticky code that is only read comes again`() {
        settings { it.copy(otp = it.otp.copy(sticky = true)) }
        dropped { phone.app.contentResolver.update(Uri.parse("content://sms/1"), ContentValues().apply { put("read", 1) }, null, null) }
        assertEquals("482 916", only.title())
    }

    @Test fun `copied in the app in the meantime - it does not come again`() {
        phone.telephony.start()
        dropped { phone.app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", "482916")) }
        assertEquals(1, given.size)
        assertTrue(phone.all.isEmpty())
    }

    @Test fun `its chat is locked in the meantime - it comes without its words`() {
        dropped("Dinner at 8?", ASHA) { settings { it.copy(chats = mapOf(phone.ports.person(ASHA, keep = false).id to ChatOverrides(hideText = true))) } }
        assertFalse("Dinner" in only.readable(), only.readable())
    }

    // ---- What is remembered

    private fun remembered(name: String): Set<*> {
        val notifier = Telephony::class.java.getDeclaredField("notifier").apply { isAccessible = true }.get(phone.telephony)
        return (Notifier::class.java.getDeclaredField(name).apply { isAccessible = true }.get(notifier) as Map<*, *>).keys.toSet()
    }

    @Test fun `what is swiped away is forgotten with the next message`() {
        receive("Hello", ASHA)
        shadowOf(phone.app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true)
        settings { it.copy(notifications = it.notifications.copy(lockScreen = LockScreenText.HIDE_CODES)) }
        receive(code)
        assertEquals(setOf<Any?>("chat:chat:$ASHA"), remembered("latest"))
        assertEquals(1, remembered("waitingForUnlock").size)
        // As a swipe: nobody tells the app.
        phone.shown.forEach { manager.cancel(it.tag, it.id) }
        receive("Hi", RAVI)
        assertEquals(setOf<Any?>("chat:chat:$RAVI"), remembered("latest"))
        assertEquals(emptySet<Any?>(), remembered("waitingForUnlock"))
    }

    @Test fun `nothing is remembered - an older message still finds its place under the newer one`() {
        val older = phone.journal.add(phone.sms("First", ASHA))
        receive("Second", ASHA)
        val time = only.`when`
        phone.start()
        assertEquals(emptySet<Any?>(), remembered("latest"))
        runBlocking { phone.telephony.inbound.receive(older) }
        assertEquals(listOf("First", "Second"), only.lines())
        assertEquals(time, only.`when`)
    }
}
