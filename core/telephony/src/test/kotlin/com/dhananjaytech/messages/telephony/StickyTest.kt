package com.dhananjaytech.messages.telephony

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.CodeBlock
import com.dhananjaytech.messages.model.CodeBlocked
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.LockScreenText
import com.dhananjaytech.messages.model.settings.NotifyMode
import com.dhananjaytech.messages.telephony.notify.Notifier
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Copy takes the notification of a code away, and "Sticky OTPs" keeps it until then. */
@RunWith(RobolectricTestRunner::class)
class StickyTest {
    private val phone = Phone()
    private val app get() = phone.app
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val clipboard = app.getSystemService(ClipboardManager::class.java)
    private val shop = "JD-SWIGGY-T"
    private val only get() = checkNotNull(phone.shown.singleOrNull()) { "not one notification: " + phone.shown.map { it.tag } }.notification

    @After fun stop() = phone.stop()

    private fun settings(change: (AppSettings) -> AppSettings) { phone.ports.settingsState.value = change(phone.ports.settingsState.value) }
    private fun sticky(on: Boolean = true) = settings { it.copy(otp = it.otp.copy(sticky = on)) }
    private fun receive(body: String, from: String = shop, after: Long = 60_000) { phone.time += after; runBlocking { phone.deliver(phone.sms(body, from)) } }
    private fun tap(button: String) = tap(only, button)
    private fun tap(shown: Notification, button: String) {
        app.sendOrderedBroadcast(Intent(shadowOf(shown.actions.first { it.title.toString() == button }.actionIntent).savedIntent), null)
        shadowOf(Looper.getMainLooper()).idle()
    }
    private fun awake() = shadowOf(app.getSystemService(android.os.PowerManager::class.java)).setIsInteractive(true)
    private fun lock(locked: Boolean) = shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(locked)
    private fun hold() = runBlocking { phone.telephony.holdBanner() }
    /** Until nothing is left to do. Only after the minute of the banner. */
    private fun settle() { var looks = 0; while (hold()) check(++looks < 5) { "it has no end" } }
    private fun ongoing() = only.flags and Notification.FLAG_ONGOING_EVENT != 0
    private fun storeChanged() { app.contentResolver.notifyChange(android.net.Uri.parse("content://mms-sms/"), null); Thread.sleep(900) }
    private fun view(shown: Notification = only) = shown.bigContentView.apply(app, FrameLayout(app))
    private fun View.words(id: Int) = findViewById<TextView>(id).takeIf { it.visibility == View.VISIBLE }?.text?.toString()

    // ---- Copy

    @Test fun `copy takes only its own code away, and the group line with the last one`() {
        receive("Your code is 482916"); receive("Your code is 733104")
        tap(phone.shown.first { it.notification.title() == "482 916" }.notification, "Copy")
        eventually("one left") { phone.shown.singleOrNull()?.notification?.title() == "733 104" }
        assertTrue(manager.activeNotifications.any { it.tag.startsWith(Notifier.GROUP) })
        tap("Copy")
        eventually("nothing, also no group line") { manager.activeNotifications.isEmpty() }
    }

    @Test fun `a code copied in the app - its notification goes, the others stay`() {
        phone.telephony.start()
        receive("Your code is 482916"); receive("Your code is 733104"); receive("Dinner at 8?", from = Phone.ASHA)
        clipboard.setPrimaryClip(ClipData.newPlainText("", "482916"))
        eventually("gone") { phone.shown.none { it.notification.title() == "482 916" } }
        assertEquals(2, phone.shown.size)
        clipboard.setPrimaryClip(ClipData.newPlainText("", "Dinner at 8?"))
        Thread.sleep(300)
        assertEquals(2, phone.shown.size)
    }

    // ---- Sticky

    @Test fun `off, as it is at first - as before`() {
        assertFalse(AppSettings().otp.sticky)
        receive("Your code is 482916")
        assertFalse(ongoing())
        assertTrue(only.flags and Notification.FLAG_AUTO_CANCEL != 0)
        assertTrue(app.getSystemService(JobScheduler::class.java).allPendingJobs.isEmpty())
        assertFalse(hold())
        assertEquals("category:otp:sound", only.channelId)
    }

    @Test fun `it stays when it is read and when its chat is opened, and goes with Copy`() {
        sticky(); phone.telephony.start()
        receive("Your code is 482916")
        assertTrue(ongoing())
        assertEquals(0, only.flags and Notification.FLAG_AUTO_CANCEL)
        assertEquals(0, only.timeoutAfter)
        phone.telephony.conversationOnScreen = phone.ports.person(shop).id
        phone.store.rows("sms").single().let { SmsStoreRow(it["_id"]!!.toLong()).read() }
        storeChanged()
        assertEquals("482 916", only.title())
        tap("Copy")
        eventually("gone") { manager.activeNotifications.isEmpty() }
    }

    private inner class SmsStoreRow(val id: Long) {
        private val uri = android.net.Uri.parse("content://sms/$id")
        fun read() { app.contentResolver.update(uri, android.content.ContentValues().apply { put("read", 1) }, null, null) }
        fun delete() { app.contentResolver.delete(uri, null, null) }
    }

    @Test fun `covering a sticky code keeps it separate and sticky without its digits`() {
        sticky()
        phone.telephony.start()
        receive("Your code is 482916")
        settings { it.copy(notifications = it.notifications.copy(preview = false)) }
        eventually("covered") { "482" !in only.readable() }
        assertTrue(ongoing())
        assertEquals(0, only.flags and Notification.FLAG_AUTO_CANCEL)
        assertTrue(only.buttons().isEmpty())
        receive("Another message")
        assertEquals(2, phone.shown.size)
        phone.telephony.conversationOnScreen = phone.ports.person(shop).id
        eventually("only the code stays") { phone.shown.size == 1 && ongoing() }
        assertFalse("482" in only.readable())
    }

    @Test fun `it goes when the message is deleted or in the bin`() {
        sticky(); phone.telephony.start()
        receive("Your code is 482916")
        SmsStoreRow(1).delete(); storeChanged()
        eventually("deleted") { phone.shown.isEmpty() }

        receive("Your code is 733104")
        val row = phone.store.rows("sms").single()["_id"]!!.toLong()
        val id = phone.ports.messageId(StoredRef(Store.SMS, row))
        phone.ports.indexed[id] = phone.ports.indexed.getValue(id).copy(binnedAt = phone.time)
        SmsStoreRow(row).read(); storeChanged()
        eventually("in the bin") { phone.shown.isEmpty() }
    }

    @Test fun `only codes are sticky`() {
        sticky()
        for ((body, from) in listOf("Dinner at 8?" to Phone.ASHA, "bill of 699" to "JD-AIRTEL-T", "delivery at noon" to "JD-EKARTL-S")) {
            receive(body, from)
            assertFalse(ongoing(), body); assertFalse(hold(), body)
            manager.cancelAll()
        }
    }

    @Config(sdk = [33])
    @Test fun `Android 13 - not ongoing, or nobody could swipe it away`() { sticky(); receive("Your code is 482916"); assertFalse(ongoing()); assertTrue(hold()) }

    @Test fun `the banner is held for a minute without a sound, and never after a swipe`() {
        sticky(); shadowOf(app.getSystemService(android.os.PowerManager::class.java)).setIsInteractive(true)
        receive("Your code is 482916")
        assertEquals(1, app.getSystemService(JobScheduler::class.java).allPendingJobs.size)
        assertEquals("category:otp:sound", only.channelId, "the first one rings")
        assertTrue(hold())
        val quiet = manager.getNotificationChannel(only.channelId)
        assertEquals("sticky", quiet.id)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, quiet.importance, "else there is no banner")
        assertNull(quiet.sound); assertFalse(quiet.shouldVibrate())
        assertFalse(only.isSilent(), "Android shows no banner for a silent one")
        assertEquals("482 916", only.title()); assertEquals("Copy", only.buttons().first()); assertNotNull(only.bigContentView); assertTrue(ongoing())
        phone.time += Notifier.BANNER_STAYS
        settle(); assertEquals(1, phone.shown.size, "it is still in the shade")
        assertEquals("category:otp:sound", only.channelId, "only a banner needs the other channel"); assertTrue(only.isSilent()); assertTrue(ongoing())

        receive("Your code is 733104")
        manager.cancel(phone.shown.first { it.notification.title() == "733 104" }.tag, Notifier.ID)
        assertFalse(hold()); assertTrue(phone.shown.none { it.notification.title() == "733 104" })
    }

    @Config(sdk = [36])
    @Test fun `a code that was seen is put on the lock screen once more, without a sound`() {
        sticky(); shadowOf(app.getSystemService(android.os.PowerManager::class.java)).setIsInteractive(true)
        receive("Your code is 482916")
        assertEquals(Notification.PRIORITY_MAX, only.priority, "before the messages that come later")
        assertEquals(Notification.PRIORITY_MAX, manager.activeNotifications.single { it.tag.startsWith(Notifier.GROUP) }.notification.priority, "Android ranks a group by its lowest entry")
        assertTrue(hold()); assertEquals("sticky", only.channelId)
        phone.time += Notifier.BANNER_STAYS
        assertTrue(hold(), "it waits for the lock"); assertEquals("category:otp:sound", only.channelId); assertTrue(only.isSilent(), "no banner after a minute")
        val last = only
        assertTrue(hold()); assertTrue(last === only, "nothing new until the lock")
        lock(true)
        hold(); assertTrue(last !== only)
        val lifted = only
        hold(); assertTrue(lifted === only, "once")
        // Opened, looked at and locked again.
        lock(false); phone.time += 3_000; assertTrue(hold()); lock(true); hold()
        assertTrue(only.`when` > lifted.`when`)
        // The same between two looks.
        val second = only
        phone.time += 1_000; app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT)); shadowOf(Looper.getMainLooper()).idle(); phone.time += 1_000
        hold(); assertTrue(only.`when` > second.`when`)
        val third = only
        hold(); assertTrue(third === only, "once")
        assertTrue(only.isSilent()); assertEquals("482 916", only.title()); assertNotNull(only.bigContentView); assertTrue(ongoing()); assertEquals("Copy", only.buttons().first())

        manager.cancelAll(); lock(false)
        receive("Your code is 733104"); assertTrue(hold())
        manager.cancelAll(); lock(true)
        hold(); assertTrue(phone.shown.isEmpty(), "swiped away: it does not come back")

        lock(false); receive("Your code is 604175"); lock(true)
        phone.time += Notifier.BANNER_STAYS + Notifier.CODE_FRESH
        assertFalse(hold()); assertFalse(only.isSilent(), "too old")
    }

    @Config(sdk = [36])
    @Test fun `locked - a code that is still needed comes before a newer message, without a sound and once for many`() {
        sticky(); receive("Your code is 111222"); lock(true)
        receive("Your code is 482916")
        fun now(title: String) = phone.shown.single { it.notification.title() == title }.notification
        val code = now("482 916")
        for (i in 1..3) receive("Dinner at $i?", from = Phone.ASHA, after = 500)
        assertTrue(code === now("482 916"), "the messages themselves come first")
        val message = phone.shown.single { it.notification.title() !in listOf("482 916", "111 222") }.notification
        phone.time += 3_000; assertTrue(hold())
        val lifted = now("482 916")
        assertTrue(lifted.`when` > message.`when`); assertTrue(lifted.isSilent())
        val line = manager.activeNotifications.single { it.tag == Notifier.GROUP + code.group }.notification
        assertTrue(line.`when` > message.`when`); assertEquals(Notification.GROUP_ALERT_CHILDREN, line.groupAlertBehavior)
        assertTrue(now("111 222").group != code.group, "an older code does not hold it back")
        hold(); assertTrue(lifted === now("482 916"), "once")

        // Five minutes later the newest message has the place.
        phone.time += Notifier.BANNER_STAYS + Notifier.CODE_FRESH
        receive("Are you home?", from = Phone.ASHA); hold()
        assertTrue(lifted === now("482 916"))
    }

    @Test fun `the older code is sorted later - the newer one keeps the banner`() {
        sticky(); awake()
        phone.time += 60_000
        runBlocking {
            val older = phone.journal.add(phone.sms("Your code is 482916", shop))
            phone.time += 5_000
            phone.deliver(phone.sms("Your code is 733104", shop))
            phone.time += 1_000
            phone.telephony.inbound.receive(older)
        }
        hold(); hold()
        assertEquals(mapOf("482 916" to "category:otp:sound", "733 104" to "sticky"), phone.shown.associate { it.notification.title().orEmpty() to it.notification.channelId })
    }

    @Config(sdk = [36])
    @Test fun `the older code does not come up when the newer one is too old`() {
        sticky(); lock(true)
        phone.time += 60_000
        runBlocking {
            val older = phone.journal.add(phone.sms("Your code is 482916", shop))
            phone.time += 5_000
            phone.deliver(phone.sms("Your code is 733104", shop))
            phone.time += 10_000
            phone.telephony.inbound.receive(older)
        }
        phone.time += Notifier.BANNER_STAYS + Notifier.CODE_FRESH - 5_000
        val before = phone.shown.map { it.notification }
        assertFalse(hold()); assertEquals(before, phone.shown.map { it.notification })
    }

    @Config(sdk = [36])
    @Test fun `a code that came to the locked phone and was seen in a moment comes up once more`() {
        sticky(); lock(true); receive("Your code is 482916")
        val first = only
        phone.time += 1_000; app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT)); shadowOf(Looper.getMainLooper()).idle(); phone.time += 1_000
        hold(); assertTrue(only.`when` > first.`when`)
    }

    @Test fun `the clock is put back - the new code has its banner`() {
        sticky(); awake(); receive("Your code is 482916")
        phone.time -= 3_600_000
        receive("Your code is 733104")
        assertTrue(hold())
        assertEquals("sticky", phone.shown.single { it.notification.title() == "733 104" }.notification.channelId)
    }

    @Config(sdk = [36])
    @Test fun `the clock is put back - the new code comes up on the lock screen once, not at each look`() {
        sticky(); receive("Your code is 482916")
        app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT)); shadowOf(Looper.getMainLooper()).idle()
        phone.time -= 3_600_000
        receive("Your code is 733104"); lock(true)
        fun now() = phone.shown.single { it.notification.title() == "733 104" }.notification
        phone.time += 3_000; assertTrue(hold())
        val lifted = now()
        phone.time += 3_000; assertTrue(hold()); assertTrue(lifted === now(), "once")
    }

    @Test fun `codes and chats together - one message more takes one place`() {
        sticky()
        repeat(3) { receive("Hello", from = "+9190000000${10 + it}") }
        repeat(10) { receive("Your code is ${482_910 + it}") }
        assertEquals(13, phone.shown.size)
        receive("Hello", from = "+919000000020")
        assertEquals(13, phone.shown.size)
    }

    @Test fun `many sticky codes - only as many go as have to`() {
        sticky()
        repeat(12) { receive("Your code is ${482_910 + it}") }
        assertEquals(12, phone.shown.size)
        receive("Your code is 733104")
        assertEquals(12, phone.shown.size); assertTrue(phone.shown.none { it.notification.title() == "482 910" })
        assertEquals(phone.shown.map { it.notification.group }.toSet(), manager.activeNotifications.filter { it.tag.startsWith(Notifier.GROUP) }.map { it.notification.group }.toSet())
    }

    @Config(sdk = [36])
    @Test fun `locked - a setting that came in the meantime wins over the first place`() {
        for (change in listOf<(AppSettings) -> AppSettings>(
            { it.copy(notifications = it.notifications.copy(lockScreen = LockScreenText.HIDE_CODES)) }, { it.copy(notifications = it.notifications.copy(lockScreen = LockScreenText.HIDE_ALL)) },
            { it.copy(notifications = it.notifications.copy(preview = false)) },
            { it.copy(chats = it.chats + (phone.ports.person(shop).id to com.dhananjaytech.messages.model.settings.ChatOverrides(hideText = true))) },
        )) {
            val before = phone.ports.settingsState.value
            sticky(); lock(true); receive("Your code is 482916")
            val code = only
            settings(change); receive("Dinner at 8?", from = Phone.ASHA); hold()
            assertTrue(phone.shown.any { it.notification === code }, "it is not posted again")
            lock(false); manager.cancelAll(); phone.ports.settingsState.value = before
        }
    }

    @Test fun `a code that comes while the phone is locked keeps its sound`() {
        sticky(); lock(true)
        receive("Your code is 482916")
        assertTrue(hold()); assertFalse(only.isSilent())
    }

    @Test fun `a silent category gets no banner`() {
        sticky(); shadowOf(app.getSystemService(android.os.PowerManager::class.java)).setIsInteractive(true)
        settings { it.copy(notifications = it.notifications.copy(categories = mapOf(CategoryId.OTP to NotifyMode.SILENT))) }
        receive("Your code is 482916")
        assertFalse(hold()); assertEquals("category:otp:silent", only.channelId)
    }

    @Test fun `codes hidden on the lock screen stay hidden when they are sticky`() {
        sticky(); shadowOf(app.getSystemService(android.os.PowerManager::class.java)).setIsInteractive(true)
        settings { it.copy(notifications = it.notifications.copy(lockScreen = LockScreenText.HIDE_CODES)) }
        lock(true)
        receive("Your code is 482916")
        assertEquals("Code from $shop", only.title()); assertTrue(only.actions.single().isAuthenticationRequired)
        hold()
        assertEquals("Code from $shop", only.title())
        lock(false)
        app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        eventually("shown after the unlock") { only.title() == "482 916" }
        assertTrue(hold())
        assertEquals("sticky", only.channelId)
        assertEquals(Notification.VISIBILITY_SECRET, only.visibility, "hidden when it is locked again")
    }

    @Test fun `what Android's settings hide on the lock screen stays hidden on the other channel`() {
        sticky(); shadowOf(app.getSystemService(android.os.PowerManager::class.java)).setIsInteractive(true)
        receive("Your code is 482916")
        val otp = manager.getNotificationChannel("category:otp:sound")
        // Android applies it only to the channel of its own, so the code stays there.
        otp.lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        assertFalse(hold()); assertEquals("category:otp:sound", only.channelId)
        otp.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        assertTrue(hold()); assertEquals("sticky", only.channelId)
        // And goes back there when the user limits it later.
        otp.lockscreenVisibility = Notification.VISIBILITY_SECRET; lock(true)
        hold(); assertEquals("category:otp:sound", only.channelId); assertTrue(only.isSilent())
        lock(false); assertFalse(hold())
    }

    @Test fun `an older code goes back to its own channel when a newer one comes`() {
        sticky(); awake()
        receive("Your code is 482916"); assertTrue(hold())
        receive("Your code is 733104", after = 10_000)
        assertTrue(hold(), "the older one goes back"); assertTrue(hold())
        assertEquals(mapOf("482 916" to "category:otp:sound", "733 104" to "sticky"), phone.shown.associate { it.notification.title().orEmpty() to it.notification.channelId })
        lock(true); hold()
        assertEquals(setOf("category:otp:sound"), phone.shown.map { it.notification.channelId }.toSet(), "Android's own limits hold on the lock screen")
        assertTrue(phone.shown.all { it.notification.isSilent() })
    }

    @Test fun `after a restart of the app no code stays on the channel of the banners`() {
        sticky(); awake()
        receive("Your code is 482916"); assertTrue(hold()); assertEquals("sticky", only.channelId)
        phone.time += 5_000
        phone.telephony.start()
        eventually("back") { only.channelId == "category:otp:sound" && only.isSilent() }
        assertEquals("482 916", only.title())
    }

    @Test fun `a channel that the user switched off takes its code along`() {
        sticky(); awake()
        receive("Your code is 482916"); assertTrue(hold())
        manager.getNotificationChannel("category:otp:sound").importance = NotificationManager.IMPORTANCE_NONE
        hold(); assertTrue(phone.shown.isEmpty())

        // Also when the other channel is the stricter one on the lock screen.
        manager.getNotificationChannel("category:otp:sound").importance = NotificationManager.IMPORTANCE_HIGH
        receive("Your code is 733104"); assertTrue(hold()); assertEquals("sticky", only.channelId)
        manager.getNotificationChannel("sticky").lockscreenVisibility = Notification.VISIBILITY_SECRET
        manager.getNotificationChannel("category:otp:sound").importance = NotificationManager.IMPORTANCE_NONE
        hold(); assertTrue(phone.shown.isEmpty())
    }

    @Test fun `the user gave the channel of the banners a sound - it does not ring each time`() {
        sticky(); awake()
        receive("Your code is 482916"); assertTrue(hold())
        manager.getNotificationChannel("sticky").enableVibration(true)
        hold(); assertEquals("category:otp:sound", only.channelId); assertTrue(only.isSilent()); assertFalse(hold())
        assertEquals(CodeBlocked(CodeBlock.CHANNEL, "sticky"), runBlocking { phone.telephony.health.codesBlocked() }.first { it.by == CodeBlock.CHANNEL })
    }

    @Test fun `another sound does not undo what the user hides on the lock screen`() {
        for (off in listOf(false, true)) for ((first, then) in listOf(NotifyMode.SILENT to NotifyMode.SOUND, NotifyMode.SOUND to NotifyMode.SILENT)) {
            fun mode(mode: NotifyMode) = settings { it.copy(notifications = it.notifications.copy(categories = mapOf(CategoryId.OTP to mode))) }
            lock(false); mode(first); receive("Your code is 482916")
            val old = manager.getNotificationChannel(only.channelId)
            if (off) old.importance = NotificationManager.IMPORTANCE_NONE else old.lockscreenVisibility = Notification.VISIBILITY_SECRET
            manager.cancelAll()
            mode(then); sticky(); lock(true)
            receive("Your code is 733104")
            assertTrue(only.channelId != old.id); assertFalse("733" in only.readable(), only.readable())
            assertEquals(CodeBlocked(CodeBlock.CHANNEL, old.id), runBlocking { phone.telephony.health.codesBlocked() }.first { it.by == CodeBlock.CHANNEL })
            // A deleted channel comes back as the user left it.
            old.lockscreenVisibility = Notification.VISIBILITY_PUBLIC; old.importance = if (first == NotifyMode.SOUND) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_LOW
            lock(false); manager.cancelAll()
        }
    }

    @Config(sdk = [36])
    @Test fun `no banner is held - the code still comes up after the lock`() {
        sticky(); awake()
        receive("Your code is 482916"); assertTrue(hold())
        manager.getNotificationChannel("sticky").enableVibration(true)
        hold(); assertEquals("category:otp:sound", only.channelId)
        assertTrue(hold(), "it waits for the lock")
        val seen = only
        phone.time += 3_000; lock(true); hold()
        assertTrue(only.`when` > seen.`when`); assertEquals("category:otp:sound", only.channelId); assertTrue(only.isSilent())
        // What Android hides needs no wait.
        manager.cancelAll(); lock(false); receive("Your code is 733104")
        manager.getNotificationChannel("category:otp:sound").lockscreenVisibility = Notification.VISIBILITY_SECRET
        assertFalse(hold())
    }

    @Test fun `a second code has its banner at the first look`() {
        sticky(); awake()
        receive("Your code is 482916"); assertTrue(hold())
        receive("Your code is 733104", after = 5_000); assertTrue(hold())
        assertEquals(mapOf("482 916" to "category:otp:sound", "733 104" to "sticky"), phone.shown.associate { it.notification.title().orEmpty() to it.notification.channelId })
    }

    @Test fun `another vibration does not undo what the user hides on the lock screen`() {
        for ((first, then) in listOf(true to false, false to true)) for (hidden in listOf(Notification.VISIBILITY_SECRET, Notification.VISIBILITY_PRIVATE)) {
            settings { it.copy(notifications = it.notifications.copy(vibrate = first)) }
            receive("Your code is 482916")
            val used = only.channelId
            manager.getNotificationChannel(used).lockscreenVisibility = hidden
            settings { it.copy(notifications = it.notifications.copy(vibrate = then)) }
            manager.cancelAll(); receive("Your code is 733104")
            assertEquals(used, only.channelId, "$first $hidden")
            manager.cancelAll(); manager.notificationChannels.forEach { manager.deleteNotificationChannel(it.id) }
        }
    }

    @Test fun `a sticky code has a group of its own, also beside one from before and with a sound of the chat`() {
        receive("Your code is 482916")
        sticky()
        receive("Your code is 733104")
        fun group(of: String) = phone.shown.single { it.notification.title() == of }.notification.group
        assertTrue(group("482 916") != group("733 104"))
        val line = manager.activeNotifications.single { it.tag.startsWith(Notifier.GROUP) && it.notification.group == group("733 104") }
        assertEquals(Notification.PRIORITY_MAX, line.notification.priority)
        settings { it.copy(chats = it.chats + (phone.ports.person(shop).id to com.dhananjaytech.messages.model.settings.ChatOverrides(sound = "content://media/1"))) }
        receive("Your code is 604175")
        assertTrue(phone.shown.single { it.notification.title() == "604 175" }.notification.channelId.startsWith("chat:"))
        assertEquals(3, listOf("482 916", "733 104", "604 175").map(::group).toSet().size)
    }

    @Test fun `a setting that is newer than the notification - its digits are not posted again`() {
        sticky(); shadowOf(app.getSystemService(android.os.PowerManager::class.java)).setIsInteractive(true)
        // Without start() nobody covers it in the meantime: the moment before the app hears of the new setting.
        for (change in listOf<(AppSettings) -> AppSettings>(
            { it.copy(notifications = it.notifications.copy(lockScreen = LockScreenText.HIDE_CODES)) }, { it.copy(notifications = it.notifications.copy(lockScreen = LockScreenText.HIDE_ALL)) },
            { it.copy(notifications = it.notifications.copy(preview = false)) },
        )) {
            val before = phone.ports.settingsState.value
            receive("Your code is 482916")
            val first = only
            settings(change)
            hold(); assertTrue(first === only)
            lock(true); hold(); assertTrue(first === only)
            lock(false); manager.cancelAll(); phone.ports.settingsState.value = before
        }
    }

    // ---- The look of a payment code

    @Test fun `a payment code - the amount in red, the shop in its own colour, and who sent it`() {
        receive("Your code is 482916 to pay 459")
        val view = view()
        assertEquals(listOf("482 916", "₹459", "Swiggy", null, shop), listOf(R.id.tel_value, R.id.tel_amount, R.id.tel_shop, R.id.tel_what, R.id.tel_below).map { view.words(it) })
        assertEquals("₹459 · Swiggy · $shop", only.text())
        val (red, own) = listOf(R.id.tel_amount, R.id.tel_shop).map { view.findViewById<TextView>(it).currentTextColor }
        assertEquals(app.getColor(R.color.tel_warning), red); assertEquals(app.getColor(R.color.tel_accent), own)
    }

    @Test fun `an amount without room ends in dots, or it is another amount`() {
        receive("Your code is 482916 to pay 459")
        for (view in listOf(only.contentView, only.headsUpContentView, only.bigContentView)) {
            val amount = view.apply(app, FrameLayout(app)).findViewById<TextView>(R.id.tel_amount)
            assertEquals("₹459", amount.text.toString()); assertEquals(android.text.TextUtils.TruncateAt.END, amount.ellipsize)
        }
    }

    @Test fun `hidden amounts - no amount, also not in the layout`() {
        settings { it.copy(money = it.money.copy(hideAmounts = true)) }
        receive("Your code is 482916 to pay 459")
        assertNull(view().words(R.id.tel_amount)); assertEquals("Swiggy", view().words(R.id.tel_shop))
        assertFalse("459" in only.text().orEmpty())
    }

    @Test fun `a code to log in - no amount, and its purpose has no colour`() {
        receive("Your code is 482916")
        assertNull(view().words(R.id.tel_amount)); assertNull(view().words(R.id.tel_shop)); assertEquals("Swiggy", view().words(R.id.tel_what))
    }
}
