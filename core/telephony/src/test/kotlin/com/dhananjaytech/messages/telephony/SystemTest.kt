package com.dhananjaytech.messages.telephony

import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import com.dhananjaytech.messages.fake.FakeData
import com.dhananjaytech.messages.model.AppPermission
import com.dhananjaytech.messages.model.CodeBlock
import com.dhananjaytech.messages.model.CodeBlocked
import com.dhananjaytech.messages.model.HealthCheck
import com.dhananjaytech.messages.model.HealthResult
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderAlert
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.telephony.Phone.Companion.ASHA
import com.dhananjaytech.messages.telephony.alarm.AlarmReceiver
import com.dhananjaytech.messages.telephony.alarm.SystemAlarms
import com.dhananjaytech.messages.telephony.alarm.SystemEventsReceiver
import com.dhananjaytech.messages.telephony.health.PhoneMaker
import com.dhananjaytech.messages.telephony.role.DefaultApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowTelephony
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Role, SIMs, reminders, restarts and the health check. */
@RunWith(RobolectricTestRunner::class)
class SystemTest {
    private val phone = Phone()
    private val app get() = phone.app
    private val zone = ZoneId.systemDefault()
    private val hour = 3_600_000L

    @After fun stop() = phone.stop()

    private fun broadcast(intent: Intent) { app.sendOrderedBroadcast(intent, null); shadowOf(android.os.Looper.getMainLooper()).idle() }
    private fun at(day: Int, hour: Int) = LocalDate.of(2026, 12, day).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    // ---- Everything Android asks of a default SMS app

    @Test fun `the manifest has all parts of a default SMS app`() {
        val packages = app.packageManager
        fun receiver(action: String, type: String? = null) = packages.queryBroadcastReceivers(Intent(action).setPackage(app.packageName).apply { type?.let(::setType) }, 0).single().activityInfo
        receiver("android.provider.Telephony.SMS_DELIVER").let { assertEquals("android.permission.BROADCAST_SMS", it.permission); assertTrue(it.exported && it.directBootAware) }
        receiver("android.provider.Telephony.WAP_PUSH_DELIVER", "application/vnd.wap.mms-message").let { assertEquals("android.permission.BROADCAST_WAP_PUSH", it.permission); assertTrue(it.exported && it.directBootAware) }
        val respond = packages.queryIntentServices(Intent("android.intent.action.RESPOND_VIA_MESSAGE", Uri.parse("smsto:$ASHA")).setPackage(app.packageName), 0).single().serviceInfo
        assertEquals("android.permission.SEND_RESPOND_VIA_MESSAGE", respond.permission)
        for (action in listOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_MY_PACKAGE_REPLACED)) assertFalse(receiver(action).exported)
        val all = packages.getPackageInfo(app.packageName, PackageManager.GET_RECEIVERS or PackageManager.GET_ACTIVITIES or PackageManager.GET_PROVIDERS or PackageManager.GET_PERMISSIONS)
        val open = listOf(all.receivers, all.activities, all.providers).flatMap { it.orEmpty().toList() }.filter { it.exported && it.name.startsWith("com.dhananjaytech") }.map { it.name.substringAfterLast('.') }
        assertEquals(setOf("SmsDeliverReceiver", "MmsDeliverReceiver", "RoleReceiver"), open.toSet(), "nothing else is open to other apps")
        assertFalse("android.permission.INTERNET" in all.requestedPermissions.orEmpty())
    }

    @Test fun `the role dialog`() {
        assertNotNull(phone.telephony.defaultApp.request().action)
        assertTrue(phone.telephony.defaultApp.isDefault())
    }

    @Test fun `the role is lost - quiet, and everything goes on when it comes back`() = runBlocking {
        phone.deliver(phone.sms("Hello"))
        ShadowTelephony.ShadowSms.setDefaultSmsPackage("com.other")
        phone.telephony.refresh()
        assertFalse(phone.telephony.defaultApp.held.value)
        assertTrue(phone.all.isEmpty(), "no notification that the user can no longer use")
        phone.journal.add(phone.sms("Left over"))
        phone.telephony.resume()
        assertEquals(1, phone.store.rows("sms").size, "nothing is written without the role")
        assertNull(phone.alarm(SystemAlarms.RECOVER))

        ShadowTelephony.ShadowSms.setDefaultSmsPackage(app.packageName)
        phone.telephony.refresh()
        eventually("stored now") { phone.store.rows("sms").size == 2 }
    }

    @Test fun `the app becomes the default in Android's own settings while it runs - held says so`() {
        ShadowTelephony.ShadowSms.setDefaultSmsPackage("com.other")
        phone.start()
        val heard = java.util.concurrent.CopyOnWriteArrayList<Boolean>()
        val listener = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch { phone.telephony.defaultApp.held.collect { heard += it } }
        eventually("not yet") { heard == listOf(false) }
        ShadowTelephony.ShadowSms.setDefaultSmsPackage(app.packageName)
        broadcast(Intent("android.provider.action.DEFAULT_SMS_PACKAGE_CHANGED").setPackage(app.packageName))
        eventually("now, without a page of the app") { heard == listOf(false, true) }
        listener.cancel()
    }

    @Test fun `Android says that the role is gone and back`() {
        runBlocking { phone.deliver(phone.sms("Hello")) }
        ShadowTelephony.ShadowSms.setDefaultSmsPackage("com.other")
        val change = Intent("android.provider.action.DEFAULT_SMS_PACKAGE_CHANGED").setPackage(app.packageName)
        broadcast(change)
        eventually("quiet") { phone.all.isEmpty() }
        phone.journal.add(phone.sms("Left over"))
        ShadowTelephony.ShadowSms.setDefaultSmsPackage(app.packageName)
        broadcast(change)
        eventually("stored now") { phone.store.rows("sms").size == 2 }
    }

    @Test fun `the state for the screens`() {
        val health = phone.telephony.health
        assertTrue(health.state().isDefaultSmsApp)
        assertTrue(health.state().granted.containsAll(listOf(AppPermission.NOTIFICATIONS, AppPermission.EXACT_ALARMS)))
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        assertTrue(health.state().granted.none { it == AppPermission.NOTIFICATIONS || it == AppPermission.EXACT_ALARMS })
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        assertFalse(health.state().rcsWarning)
        ShadowTelephony.ShadowSms.setDefaultSmsPackage("com.google.android.apps.messaging")
        assertFalse(health.state().isDefaultSmsApp)
        assertTrue(health.state().rcsWarning)
    }

    // ---- SIMs

    @Test fun `a SIM is put in and taken out`() {
        val sims = phone.telephony.sims
        eventually("two") { sims.sims.value.map { it.carrier } == listOf("Airtel", "Jio") }
        phone.sims(2 to "Jio")
        eventually("one") { sims.sims.value.map { it.id } == listOf(SimId(2)) }
        assertEquals(SimId(2), runBlocking { sims.newMessageSim().first() }?.id, "one SIM needs no question")
        phone.sims()
        eventually("none") { sims.sims.value.isEmpty() }
        assertNull(runBlocking { sims.newMessageSim().first() })
    }

    // ---- Reminders

    private fun reminder(id: String, at: Long, vararg alerts: ReminderAlert) = Reminder(ReminderId(id), ReminderKind.BILL, "Airtel", at, amount = com.dhananjaytech.messages.intel.Money(69_900), alerts = alerts.toList())
    private fun tick() = runBlocking { phone.telephony.reminders.tick() }

    @Test fun `each alert comes once at its time`() {
        phone.time = at(25, 8)
        phone.ports.remindersState.value = listOf(reminder("a", at(28, 0), ReminderAlert(1, 540), ReminderAlert(0, 540)))
        tick()
        assertEquals(at(27, 9), phone.alarm(SystemAlarms.REMINDERS)!!.triggerAtMs)
        phone.time = at(27, 9); tick()
        assertEquals("Airtel · ₹699", phone.shown.single().notification.title())
        assertEquals("Due tomorrow", phone.shown.single().notification.text())
        assertEquals(listOf("Paid", "Remind me"), phone.shown.single().notification.buttons())
        app.getSystemService(NotificationManager::class.java).cancelAll()
        phone.time += 60_000; tick()
        assertTrue(phone.shown.isEmpty(), "not a second time")
        assertEquals(at(28, 9), phone.alarm(SystemAlarms.REMINDERS)!!.triggerAtMs)
    }

    @Test fun `the phone was off at the time - it comes after the start`() {
        phone.time = at(25, 8)
        phone.ports.remindersState.value = listOf(reminder("a", at(25, 0), ReminderAlert(0, 540)))
        tick()
        phone.time = at(25, 14)
        phone.bootCount++
        phone.start()
        broadcast(Intent(Intent.ACTION_BOOT_COMPLETED).setClass(app, SystemEventsReceiver::class.java))
        eventually("late") { phone.shown.size == 1 }
    }

    @Test fun `snoozed, done, and done in the app`() {
        phone.time = at(25, 8)
        phone.ports.remindersState.value = listOf(reminder("a", at(25, 0), ReminderAlert(0, 540)).copy(snoozedUntil = at(25, 20)))
        tick()
        assertEquals(at(25, 20), phone.alarm(SystemAlarms.REMINDERS)!!.triggerAtMs, "the 9:00 alert is replaced")
        phone.time = at(25, 20); tick()
        assertEquals(1, phone.shown.size)
        phone.ports.remindersState.value = phone.ports.remindersState.value.map { it.copy(done = true) }
        tick()
        assertTrue(phone.shown.isEmpty())
        assertNull(phone.alarm(SystemAlarms.REMINDERS))
    }

    private fun travel(id: String, at: Long, vararg alerts: ReminderAlert) = Reminder(ReminderId(id), ReminderKind.TRAIN, "Deccan Queen", at, allDay = false, alerts = alerts.toList())
    private val next get() = phone.alarm(SystemAlarms.REMINDERS)?.triggerAtMs
    private val half = 30 * 60_000L

    @Test fun `5_4 - the 5_30 train rings at 3_30, not at 7 when it has left`() {
        phone.time = at(27, 20)
        phone.ports.remindersState.value = listOf(travel("a", at(28, 5) + half, ReminderAlert(0, 420, automatic = true)))
        tick()
        assertEquals(at(28, 3) + half, next)
        phone.time = at(28, 3) + half; tick()
        assertEquals(1, phone.shown.size)
        assertNull(next, "and not again at 7")
    }

    @Test fun `5_4 - an alert that the user set is never moved`() {
        phone.time = at(27, 20)
        phone.ports.remindersState.value = listOf(travel("a", at(28, 5) + half, ReminderAlert(0, 420)))
        tick()
        assertEquals(at(28, 7), next)
    }

    @Test fun `5_4 - minutes before the start`() {
        phone.time = at(27, 20)
        phone.ports.remindersState.value = listOf(travel("a", at(28, 5) + half, ReminderAlert(0, 0, minutesBefore = 45), ReminderAlert(0, 0, minutesBefore = 10)))
        tick()
        assertEquals(at(28, 5) - half / 2, next)
        phone.time = at(28, 5) - half / 2; tick()
        assertEquals(1, phone.shown.size)
        assertEquals(at(28, 5) + 20 * 60_000L, next, "the second one")
    }

    @Test fun `5_4 - two alerts at the same moment ring once`() {
        phone.time = at(27, 20)
        phone.ports.remindersState.value = listOf(travel("a", at(28, 5) + half, ReminderAlert(0, 420, automatic = true), ReminderAlert(0, 0, minutesBefore = 120)))
        tick()
        phone.time = at(28, 3) + half; tick()
        assertEquals(1, phone.shown.size)
        assertNull(next)
    }

    private fun inZone(zone: String, work: () -> Unit) {
        val home = java.util.TimeZone.getDefault()
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(zone))
        try { work() } finally { java.util.TimeZone.setDefault(home) }
    }
    private fun swipe() = app.getSystemService(NotificationManager::class.java).cancelAll()

    @Test fun `the clock goes back a little right after the alert - it does not ring twice`() {
        phone.time = at(25, 8)
        phone.ports.remindersState.value = listOf(reminder("a", at(25, 12), ReminderAlert(0, 540), ReminderAlert(0, 600)))
        tick()
        phone.time = at(25, 9) + 100; tick()
        assertEquals(1, phone.shown.size)
        swipe()
        phone.time -= 3_000
        phone.start(); tick()
        assertEquals(at(25, 10), next, "not the same one again")
        phone.time = at(25, 9); tick()
        assertTrue(phone.shown.isEmpty())
        phone.time = at(25, 10); tick()
        assertEquals(1, phone.shown.size)
    }

    @Test fun `the clock was a day ahead - the alert comes again at its real time`() {
        phone.time = at(25, 10)
        phone.ports.remindersState.value = listOf(reminder("a", at(26, 12), ReminderAlert(0, 540)))
        tick()
        phone.time = at(26, 10); tick()
        assertEquals(1, phone.shown.size)
        swipe()
        phone.time = at(25, 11); tick()
        assertEquals(at(26, 9), next)
        phone.time = at(26, 9); tick()
        assertEquals(1, phone.shown.size)
    }

    @Test fun `a journey to the west - the alert of 9 o'clock does not ring a second time`() {
        phone.time = at(25, 8)
        phone.ports.remindersState.value = listOf(reminder("a", at(25, 12), ReminderAlert(0, 540), ReminderAlert(0, 1_200)))
        tick()
        phone.time = at(25, 9); tick()
        assertEquals(1, phone.shown.size)
        swipe()
        inZone("Europe/London") {
            phone.start(); tick()
            assertEquals(at(25, 20) + 5 * hour + hour / 2, next)
            phone.time = at(25, 14) + hour / 2; tick()
            assertTrue(phone.shown.isEmpty())
        }
    }

    @Test fun `a journey to the west - an alert some hours before the start rings, though an earlier one rang at that time of the day`() = inZone("UTC") {
        val start = at(28, 12)
        phone.time = start - 4 * hour
        phone.ports.remindersState.value = listOf(travel("a", start, ReminderAlert(0, 0, minutesBefore = 180), ReminderAlert(0, 0, minutesBefore = 60)))
        tick()
        phone.time = start - 3 * hour; tick()
        assertEquals(1, phone.shown.size)
        swipe()
        phone.time += 5 * 60_000
        inZone("GMT-02:00") {
            phone.start(); tick()
            assertTrue(phone.shown.isEmpty(), "the first one is over")
            assertEquals(start - hour, next)
            phone.time = start - hour; tick()
            assertEquals(1, phone.shown.size)
        }
    }

    @Test fun `a journey to the west - an alert before the start and one at a time of the day meet, and only the second one rang`() = inZone("UTC") {
        val start = at(28, 12)
        val morning = java.time.Instant.ofEpochMilli(start - 3 * hour).atZone(java.time.ZoneOffset.UTC).let { it.hour * 60 + it.minute }
        phone.time = start - 4 * hour
        phone.ports.remindersState.value = listOf(travel("a", start, ReminderAlert(0, morning), ReminderAlert(0, 0, minutesBefore = 60)))
        tick()
        phone.time = start - 3 * hour; tick()
        assertEquals(1, phone.shown.size)
        swipe()
        inZone("GMT-02:00") {
            phone.start(); tick()
            assertEquals(start - hour, next)
            phone.time = start - hour; tick()
            assertEquals(1, phone.shown.size)
        }
    }

    @Test fun `a journey to the east - an alert whose time was jumped over comes at once`() = inZone("Europe/London") {
        // 5:00 in London, 10:30 in India.
        phone.time = at(25, 10) + hour / 2
        phone.ports.remindersState.value = listOf(reminder("a", at(25, 12), ReminderAlert(0, 540)), reminder("over", at(25, 12), ReminderAlert(0, 180)))
        tick()
        assertTrue(phone.shown.isEmpty())
        phone.time += 60_000
        inZone("Asia/Kolkata") {
            phone.start(); tick()
            assertEquals(listOf("reminder:a"), phone.shown.map { it.tag })
            swipe(); tick()
            assertTrue(phone.shown.isEmpty(), "once")
        }
    }

    @Test fun `the user takes the right to exact alarms away - the reminder still comes`() {
        phone.time = at(25, 8)
        phone.ports.remindersState.value = listOf(reminder("a", at(25, 12), ReminderAlert(0, 540)))
        tick()
        // What Android does then: the app ends, and its exact alarms are gone.
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val manager = app.getSystemService(android.app.AlarmManager::class.java)
        phone.alarms.filter { it.windowLengthMs == 0L }.forEach { manager.cancel(it.operation!!) }
        val left = assertNotNull(phone.alarms.singleOrNull { "REMINDERS" in shadowOf(it.operation).savedIntent.action.orEmpty() }, "nothing would ring")
        assertTrue(left.triggerAtMs in at(25, 9)..at(25, 10))
        phone.time = left.triggerAtMs
        phone.start()
        broadcast(shadowOf(left.operation).savedIntent.setClass(app, AlarmReceiver::class.java))
        eventually("shown") { phone.shown.size == 1 }
        eventually("nothing is left") { phone.alarms.none { "REMINDERS" in shadowOf(it.operation).savedIntent.action.orEmpty() } }
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    @Test fun `one reminder cannot be shown - the others come once, and it comes later`() {
        phone.time = at(25, 8)
        val broken = java.util.concurrent.atomic.AtomicBoolean(true)
        val shown = java.util.concurrent.CopyOnWriteArrayList<String>()
        val due = listOf("a", "b", "c").map { reminder(it, at(25, 12), ReminderAlert(0, 540)) } + reminder("later", at(25, 12), ReminderAlert(0, 545))
        phone.ports.remindersState.value = due
        fun alarms() = com.dhananjaytech.messages.telephony.alarm.ReminderAlarms(
            phone.ports.reminders, SystemAlarms(app) { phone.time }.reminders, com.dhananjaytech.messages.telephony.db.TelephonyDb.of(app),
            { if (it.id.value == "b" && broken.get()) error("Android refuses"); shown += it.id.value }, {}, { phone.time }, java.time.ZoneId::systemDefault,
        )
        val first = alarms()
        runBlocking { first.tick() }
        phone.time = at(25, 9)
        runBlocking { first.tick(); first.tick(); alarms().tick(1) }
        assertEquals(listOf("a", "c"), shown.toList())
        assertEquals(at(25, 9) + 5 * 60_000, next, "the pause after a failure does not hide the next one")
        broken.set(false)
        phone.time = at(25, 9) + 5 * 60_000
        runBlocking { alarms().tick() }
        assertEquals(setOf("b", "later"), shown.drop(2).toSet())
        assertEquals(4, shown.size)
    }

    @Test fun `a restart of the phone and no time for the reminders - their alarm stands already`() {
        phone.ports.remindersState.value = listOf(reminder("a", at(28, 12), ReminderAlert(0, 540)))
        tick()
        assertEquals(at(28, 9), next)
        SystemAlarms(app).reminders.cancel()
        val busy = java.util.concurrent.CountDownLatch(1)
        val telephony = phone.telephony
        (app as TestApp).make = { busy.await(); telephony }
        SystemEventsReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        try { assertTrue(assertNotNull(next) - System.currentTimeMillis() in 1..61_000) } finally { busy.countDown() }
    }

    // ---- Alarms and system events

    @Test fun `the recovery alarm finishes a message`() {
        phone.journal.add(phone.sms("Dinner at 8?"))
        broadcast(Intent(SystemAlarms.RECOVER, null, app, AlarmReceiver::class.java))
        eventually("stored") { phone.store.rows("sms").size == 1 }
        eventually("shown") { phone.shown.size == 1 }
    }

    @Test fun `a restart of the phone sets all alarms again`() = runBlocking {
        val at = phone.time + 5 * hour
        phone.telephony.outbox.submit(com.dhananjaytech.messages.telephony.send.Outgoing(listOf(ASHA), "Hi", 1, sendAt = at))
        SystemAlarms(app).outbox.cancel()
        assertNull(phone.alarm(SystemAlarms.OUTBOX))
        phone.start()
        broadcast(Intent(Intent.ACTION_BOOT_COMPLETED).setClass(app, SystemEventsReceiver::class.java))
        eventually("planned") { phone.alarm(SystemAlarms.OUTBOX)?.triggerAtMs == at }
    }

    @Test fun `nothing is touched before the first unlock`() {
        shadowOf(app.getSystemService(android.os.UserManager::class.java)).setUserUnlocked(false)
        (app as TestApp).make = { error("must not be asked") }
        broadcast(Intent(Intent.ACTION_TIME_CHANGED).setClass(app, SystemEventsReceiver::class.java))
        broadcast(Intent(SystemAlarms.RECOVER, null, app, AlarmReceiver::class.java))
    }

    // ---- Health

    private fun check() = runBlocking { phone.telephony.health.check() }.associate { it.check to it.result }

    @Test fun `all is well`() {
        eventually("SIMs") { phone.telephony.sims.sims.value.isNotEmpty() }
        val found = check()
        assertTrue(found.values.all { it == HealthResult.OK }, found.toString())
        val test = runBlocking { phone.telephony.health.selfTest() }
        assertTrue(test.passed, test.toString())
        assertTrue(phone.journal.open().isEmpty(), "the test message is gone")
    }

    @Test fun `each fault is found`() {
        ShadowTelephony.ShadowSms.setDefaultSmsPackage("com.other")
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        phone.store.before = { throw SecurityException() }
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        shadowOf(app.getSystemService(android.app.ActivityManager::class.java)).setBackgroundRestricted(true)
        eventually("SIMs") { phone.telephony.sims.sims.value.isNotEmpty() }
        phone.sims()
        eventually("no SIM") { phone.telephony.sims.sims.value.isEmpty() }
        val found = check()
        for (check in listOf(HealthCheck.DEFAULT_APP, HealthCheck.SMS_PERMISSION, HealthCheck.NOTIFICATIONS_ALLOWED, HealthCheck.BATTERY, HealthCheck.SIM)) assertEquals(HealthResult.PROBLEM, found[check], check.name)
        assertEquals(HealthResult.WARNING, found[HealthCheck.EXACT_ALARMS])
        assertFalse(runBlocking { phone.telephony.health.selfTest() }.let { it.store || it.notification })
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    @Test fun `a channel that the user switched off or made silent`() {
        phone.telephony.start()
        val manager = app.getSystemService(NotificationManager::class.java)
        eventually("channels") { manager.getNotificationChannel("category:otp:sound") != null }
        assertEquals(HealthResult.OK, check()[HealthCheck.NOTIFICATION_SOUND])
        manager.getNotificationChannel("category:otp:sound").importance = NotificationManager.IMPORTANCE_NONE
        assertEquals(HealthResult.PROBLEM, check()[HealthCheck.NOTIFICATION_SOUND])
    }

    @Test fun `what keeps codes from being seen`() {
        phone.telephony.start()
        val manager = app.getSystemService(NotificationManager::class.java)
        fun blocked() = runBlocking { phone.telephony.health.codesBlocked() }
        fun blocks(by: CodeBlock, channel: String? = null) = assertEquals(listOf(CodeBlocked(by, channel)), blocked())
        eventually("channels") { manager.getNotificationChannel("category:otp:sound") != null }
        assertEquals(emptyList(), blocked())
        val otp = manager.getNotificationChannel("category:otp:sound")
        otp.importance = NotificationManager.IMPORTANCE_DEFAULT; blocks(CodeBlock.CHANNEL, otp.id)
        otp.importance = NotificationManager.IMPORTANCE_HIGH; otp.lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE; blocks(CodeBlock.CHANNEL, otp.id)
        otp.lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC; assertEquals(emptyList(), blocked())

        val secure = { name: String, value: Int -> android.provider.Settings.Secure.putInt(app.contentResolver, name, value) }
        secure("lock_screen_show_notifications", 0); blocks(CodeBlock.LOCK_SCREEN); secure("lock_screen_show_notifications", 1)
        secure("lock_screen_allow_private_notifications", 0); assertEquals(emptyList(), blocked(), "a phone without a PIN hides nothing")
        shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).setIsDeviceSecure(true); blocks(CodeBlock.LOCK_SCREEN)
        secure("lock_screen_allow_private_notifications", 1)
        android.provider.Settings.Global.putInt(app.contentResolver, "heads_up_notifications_enabled", 0); blocks(CodeBlock.BANNERS)
        android.provider.Settings.Global.putInt(app.contentResolver, "heads_up_notifications_enabled", 1)
        shadowOf(manager).setNotificationPolicyAccessGranted(true)
        manager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY); blocks(CodeBlock.DO_NOT_DISTURB)
        shadowOf(manager).setNotificationsEnabled(false); blocks(CodeBlock.NOTIFICATIONS)
    }

    @Test fun `which phones stop apps on their own`() {
        assertEquals(PhoneMaker.OPPO, PhoneMaker.of("OnePlus", "OnePlus"))
        assertEquals(PhoneMaker.XIAOMI, PhoneMaker.of("Xiaomi", "POCO"))
        assertEquals(PhoneMaker.VIVO, PhoneMaker.of("vivo", "iQOO"))
        assertEquals(PhoneMaker.OTHER, PhoneMaker.of("Google", "google"))
    }

    @Config(sdk = [26])
    @Test fun `Android 8 - a call is rejected with a text`() {
        fun answer(text: String, sub: Int?) {
            val call = Intent(android.telephony.TelephonyManager.ACTION_RESPOND_VIA_MESSAGE, Uri.parse("smsto:$ASHA")).putExtra(Intent.EXTRA_TEXT, text)
            sub?.let { call.putExtra("subscription", it) }
            org.robolectric.Robolectric.buildService(com.dhananjaytech.messages.telephony.send.RespondService::class.java, call).create().startCommand(0, 1)
        }
        answer("Call you later", 2)
        eventually("on the SIM of the call") { phone.radio.sent.map { it.sub } == listOf(2) }
        // Android names no SIM, or says "none": the rule decides, and there is one SIM.
        phone.sims(1 to "Airtel")
        answer("In a meeting", null)
        eventually("sent") { phone.radio.sent.map { it.sub } == listOf(2, 1) }
        answer("On my way", android.telephony.SubscriptionManager.INVALID_SUBSCRIPTION_ID)
        eventually("sent too") { phone.radio.sent.map { it.sub } == listOf(2, 1, 1) }
    }

    @Config(sdk = [26])
    @Test fun `Android 8 - a message starts the app, off the main thread`() {
        runBlocking(kotlinx.coroutines.Dispatchers.IO) { TelephonyHost.of(app); phone.deliver(phone.sms("Your code is 482916", from = "VM-EXAMPL")) }
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals("482 916", phone.shown.single().notification.title())
    }

    /** Robolectric has no default SIM for SMS on Android 8. */
    @org.robolectric.annotation.Implements(android.telephony.SmsManager::class)
    class DefaultSim {
        companion object {
            var sub = 2
            @JvmStatic @org.robolectric.annotation.Implementation fun getDefaultSmsSubscriptionId(): Int = sub
        }
    }

    @Config(sdk = [26], shadows = [DefaultSim::class])
    @Test fun `Android 8 - the SIMs, with and without the phone permission`() {
        val reader = com.dhananjaytech.messages.telephony.sim.SimReader(app)
        assertEquals(listOf(1 to "Airtel", 2 to "Jio"), reader.now().map { it.sub to it.carrier })
        shadowOf(app).denyPermissions(android.Manifest.permission.READ_PHONE_STATE)
        assertEquals(listOf(2), reader.now().map { it.sub })
        DefaultSim.sub = android.telephony.SubscriptionManager.INVALID_SUBSCRIPTION_ID
        assertEquals(emptyList(), reader.now(), "no SIM")
    }

    @Config(sdk = [26])
    @Test fun `Android 8 - the default app without roles`() {
        assertTrue(DefaultApp(app).isDefault())
        assertEquals(android.provider.Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT, DefaultApp(app).request().action)
        ShadowTelephony.ShadowSms.setDefaultSmsPackage("com.other")
        assertFalse(DefaultApp(app).isDefault())
    }

    @Config(sdk = [28])
    @Test fun `Android 9 - receive, copy, send and check`() {
        runBlocking { phone.deliver(phone.sms("Your code is 482916", from = "JD-SWIGGY-T")) }
        assertEquals("482 916", phone.shown.single().notification.title())
        broadcast(phone.shown.single().notification.intentOf("Copy"))
        eventually("copied") { app.getSystemService(android.content.ClipboardManager::class.java).hasPrimaryClip() }
        assertEquals("482916", app.getSystemService(android.content.ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString())
        assertNotNull(DefaultApp(app).request().action)
        assertTrue(AppPermission.NOTIFICATIONS in phone.telephony.health.state().granted, "no such permission on this Android, but they are on")
        check()
    }

    @Config(sdk = [36])
    @Test fun `Android 16 - receive, copy and check`() {
        runBlocking { phone.deliver(phone.sms("Your code is 482916", from = "JD-SWIGGY-T")) }
        assertEquals("482 916", phone.shown.single().notification.title())
        broadcast(phone.shown.single().notification.intentOf("Copy"))
        eventually("gone") { phone.shown.isEmpty() }
        check()
    }
}
