package com.dhananjaytech.messages.telephony

import android.app.Notification
import android.app.NotificationManager
import android.app.RemoteInput
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import com.dhananjaytech.messages.fake.FakeData
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.CategoryOrigin
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.DeepLink
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.settings.AppLanguage
import com.dhananjaytech.messages.model.settings.ChatOverrides
import com.dhananjaytech.messages.model.settings.LockScreenText
import com.dhananjaytech.messages.model.settings.NotificationButton
import com.dhananjaytech.messages.model.settings.NotificationSettings
import com.dhananjaytech.messages.model.settings.NotifyMode
import com.dhananjaytech.messages.telephony.Phone.Companion.ASHA
import com.dhananjaytech.messages.telephony.Phone.Companion.RAVI
import com.dhananjaytech.messages.telephony.notify.ButtonPress
import com.dhananjaytech.messages.telephony.notify.CopyActivity
import com.dhananjaytech.messages.telephony.notify.Notifier
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the user sees and hears for each kind of message, and what each button does. */
@RunWith(RobolectricTestRunner::class)
class NotifyTest {
    private val phone = Phone()
    private val ports get() = phone.ports
    private val manager = phone.app.getSystemService(NotificationManager::class.java)
    private val only get() = checkNotNull(phone.shown.singleOrNull()) { "not one notification: " + phone.shown.map { it.tag to it.notification.title() } }.notification
    private val code = "Your code is 482916"

    @After fun stop() = phone.stop()

    private fun receive(body: String, from: String = ASHA, sub: Int = 1) { phone.time += 60_000; runBlocking { phone.deliver(phone.sms(body, from, sub = sub)) } }
    private fun notifications(change: (NotificationSettings) -> NotificationSettings) { ports.settingsState.value = ports.settingsState.value.let { it.copy(notifications = change(it.notifications)) } }
    private fun chat(number: String, own: ChatOverrides) { ports.settingsState.value = ports.settingsState.value.let { it.copy(chats = it.chats + (ports.person(number).id to own)) } }
    private fun lock(locked: Boolean) = shadowOf(phone.app.getSystemService(android.app.KeyguardManager::class.java)).setKeyguardLocked(locked)

    /** Taps a button like Android does. [text] is typed into the reply field. */
    private fun tap(button: String, notification: Notification = only, text: String? = null) {
        val action = notification.actions.first { it.title.toString() == button }
        val intent = Intent(shadowOf(action.actionIntent).savedIntent)
        if (text != null) RemoteInput.addResultsToIntent(action.remoteInputs, intent, Bundle().apply { putCharSequence(action.remoteInputs[0].resultKey, text) })
        phone.app.sendOrderedBroadcast(intent, null)
        shadowOf(android.os.Looper.getMainLooper()).idle()
    }

    /** All words that this notification shows anywhere. */
    private fun Notification.words(): String = listOfNotNull(title(), text(), extras.getCharSequence(Notification.EXTRA_BIG_TEXT), tickerText, extras.getCharSequence(Notification.EXTRA_SUB_TEXT)).joinToString(" ") + lines()

    // ---- Chats

    @Test fun `a chat shows the talk, with reply and mark read`() {
        ports.names[ASHA] = "Asha"
        receive("Dinner at 8?"); receive("Or 9?")
        assertEquals(listOf("Dinner at 8?", "Or 9?"), only.lines())
        assertEquals("Asha", only.title())
        assertEquals(listOf("Mark read", "Reply"), only.buttons())
        assertEquals("Reply with Airtel", only.actions[1].remoteInputs[0].label.toString())
        assertEquals("Airtel", only.extras.getCharSequence(Notification.EXTRA_SUB_TEXT).toString())
        assertNotNull(only.shortcutId, "Android shows it as a conversation")
        assertEquals(DeepLink.Chat(ports.person(ASHA).id, ports.messageId(StoredRef(Store.SMS, 2))), DeepLink.parse(shadowOf(only.contentIntent).savedIntent.dataString))
        assertEquals(DeepLink.ACTIVITY, shadowOf(only.contentIntent).savedIntent.component!!.className)
    }

    @Test fun `after recovery deleting the newest message leaves the right time link and reply SIM`() = runBlocking {
        receive("First")
        phone.time += 60_000
        val middle = phone.journal.add(phone.sms("Middle", sub = 2))
        receive("Last")
        phone.start()
        phone.telephony.inbound.receive(middle)
        val first = StoredRef(Store.SMS, 1)
        val last = StoredRef(Store.SMS, 2)
        val recovered = StoredRef(Store.SMS, 3)
        assertEquals(listOf("First", "Middle", "Last"), only.lines())
        val before = ButtonPress.read(only.intentOf("Reply"))!!.refs
        notifier().binned(listOf(last))
        val reply = assertNotNull(ButtonPress.read(only.intentOf("Reply")))
        assertEquals(2, reply.sub)
        assertEquals(middle.entry.receivedAt, only.`when`)
        assertEquals(DeepLink.Chat(ports.person(ASHA).id, ports.messageId(recovered)), DeepLink.parse(shadowOf(only.contentIntent).savedIntent.dataString))
        assertEquals(listOf(first, recovered, last), before)
        assertEquals(listOf(first, recovered), reply.refs)
        assertEquals(listOf("First", "Middle"), only.lines())
    }

    @Test fun `a phone with one SIM does not name it`() {
        phone.sims(1 to "Airtel"); phone.start()
        receive("Hello")
        assertNull(only.extras.getCharSequence(Notification.EXTRA_SUB_TEXT))
        assertEquals("Reply", only.actions[1].remoteInputs[0].label.toString())
    }

    @Test fun `the answer goes to the sender on the SIM of the message, once`() {
        receive("Dinner at 8?", sub = 2)
        val shown = only
        tap("Reply", shown, "Yes, see you")
        eventually("sent") { phone.radio.sent.size == 1 }
        tap("Reply", shown, "Yes, see you")
        Thread.sleep(200)
        assertEquals(1, phone.radio.sent.size, "Android may repeat the tap")
        assertEquals(listOf(2, ASHA, listOf("Yes, see you")), phone.radio.sent[0].run { listOf(sub, address, parts) })
        eventually("shows the answer") { only.lines() == listOf("Dinner at 8?", "Yes, see you") }
        eventually("read") { phone.store.rows("sms", "type=1").single()["read"] == "1" }
    }

    @Test fun `the same words again are a new answer`() {
        receive("Dinner at 8?")
        tap("Reply", text = "OK")
        eventually("one") { only.lines() == listOf("Dinner at 8?", "OK") }
        tap("Reply", text = "OK")
        eventually("two") { phone.radio.sent.size == 2 }
    }

    /** "Aa" and "BB" have the same hashCode, and the second one was shown as sent but never went out. */
    @Test fun `two different answers both go out, the same tap twice sends once`() {
        ports.names[ASHA] = "Asha"
        receive("Which seat?")
        val asked = only
        tap("Reply", asked, "Aa"); tap("Reply", asked, "Aa"); tap("Reply", asked, "BB")
        eventually("both") { phone.radio.sent.size == 2 }
        Thread.sleep(200)
        assertEquals(setOf("Aa", "BB"), phone.radio.sent.map { it.parts.joinToString("") }.toSet())
        assertEquals(2, phone.radio.sent.size, "the same tap twice sends once")
    }

    @Test fun `companies have no reply field`() {
        receive("Hello", from = "JD-HDFCBK-S")
        assertEquals(listOf("Mark read"), only.buttons())
    }

    @Test fun `no notification for the chat on the screen`() {
        receive("One")
        phone.telephony.conversationOnScreen = ports.person(ASHA).id
        eventually("the old one goes") { phone.shown.isEmpty() }
        receive("Two")
        assertTrue(phone.shown.isEmpty())
        receive("Other", from = RAVI)
        assertEquals(1, phone.shown.size)
        phone.telephony.conversationOnScreen = null
        receive("Three")
        assertEquals(2, phone.shown.size)
    }

    @Test fun `only Home is opened, with Money locked - the notification of an unread message stays`() {
        ports.settingsState.value = com.dhananjaytech.messages.model.settings.AppSettings().let { it.copy(lock = it.lock.copy(scope = com.dhananjaytech.messages.model.settings.LockScope.MONEY)) }
        phone.telephony.start()
        receive("Dinner at 8?")
        val before = phone.shown.single().notification.extras.getString(com.dhananjaytech.messages.telephony.notify.Notifier.STAMP)
        phone.telephony.conversationOnScreen = null
        phone.telephony.refresh()
        phone.app.contentResolver.notifyChange(android.net.Uri.parse("content://mms-sms/"), null)
        Thread.sleep(1_000)
        assertEquals(before, phone.shown.single().notification.extras.getString(com.dhananjaytech.messages.telephony.notify.Notifier.STAMP))
    }

    // ---- Codes

    @Test fun `a code is large and has a copy button`() {
        receive(code, from = "JD-SWIGGY-T")
        assertEquals("482 916", only.title())
        assertEquals("Copy", only.buttons().first())
        assertNotNull(only.bigContentView)
        val view = only.bigContentView.apply(phone.app, android.widget.FrameLayout(phone.app))
        assertEquals("482 916", view.findViewById<android.widget.TextView>(R.id.tel_value).text.toString())
        assertEquals("4 8 2 9 1 6", view.findViewById<android.widget.TextView>(R.id.tel_value).contentDescription.toString())
    }

    @Test fun `copy - the code without the space, marked as sensitive`() {
        receive(code, from = "JD-SWIGGY-T")
        tap("Copy")
        eventually("copied") { phone.app.getSystemService(ClipboardManager::class.java).hasPrimaryClip() }
        val clip = phone.app.getSystemService(ClipboardManager::class.java).primaryClip!!
        assertEquals("482916", clip.getItemAt(0).text.toString())
        assertTrue(clip.description.extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))
        eventually("gone, and its group line too") { manager.activeNotifications.isEmpty() }
        eventually("read") { phone.store.rows("sms").single()["read"] == "1" }
    }

    @Test fun `the text is switched off again - the words of a reply go too`() {
        notifications { it.copy(preview = false) }
        receive("Dinner at 8?")
        notifications { it.copy(preview = true) }
        tap("Reply", only, text = "Yes")
        eventually("answered") { "Yes" in only.words() }
        notifications { it.copy(preview = false) }
        phone.telephony.start()
        eventually("covered") { phone.shown.none { "Yes" in it.notification.words() } }
    }

    @Test fun `the text is switched off - no button brings the words back`() {
        receive("Dinner at 8?")
        val before = only
        // Nobody has told the notifications yet: the telephony was not started here.
        notifications { it.copy(preview = false) }
        assertTrue("Dinner" in only.words())
        tap("Reply", before, text = "Yes")
        eventually("covered") { !Regex("Dinner|Yes").containsMatchIn(only.words()) }
    }

    @Test fun `copy through the invisible window`() {
        receive(code, from = "JD-SWIGGY-T")
        val intent = Intent(only.intentOf("Copy")).setClass(phone.app, CopyActivity::class.java)
        val window = Robolectric.buildActivity(CopyActivity::class.java, intent).create().start().resume()
        window.get().onWindowFocusChanged(true)
        assertEquals("482916", phone.app.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString())
        assertTrue(window.get().isFinishing)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        eventually("gone") { phone.shown.isEmpty() }
    }

    @Test fun `codes hidden on the lock screen`() {
        notifications { it.copy(lockScreen = LockScreenText.HIDE_CODES) }
        lock(true)
        receive(code, from = "JD-SWIGGY-T")
        assertFalse("482" in only.words(), only.words())
        assertEquals("Code from JD-SWIGGY-T", only.title())
        assertTrue(only.actions.single().isAuthenticationRequired, "copying needs the unlock")

        lock(false)
        phone.app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        eventually("shown after the unlock") { only.title() == "482 916" }
        assertEquals(Notification.VISIBILITY_SECRET, only.visibility, "hidden when it is locked again")
        assertTrue(only.isSilent())
    }

    @Test fun `a code that could not be sorted is hidden on the lock screen too`() {
        notifications { it.copy(lockScreen = LockScreenText.HIDE_CODES) }
        lock(true)
        ports.sorting = { error("the index is broken") }
        receive(code, from = "JD-SWIGGY-T")
        assertFalse("482" in only.words(), only.words())
        assertEquals("JD-SWIGGY-T", only.title())
        lock(false)
        phone.app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        eventually("shown after the unlock") { only.text() == code }
    }

    @Test fun `codes hidden in Android's settings - also one that could not be sorted, on its other channel`() {
        receive(code, from = "JD-SWIGGY-T")
        val manager = phone.app.getSystemService(android.app.NotificationManager::class.java)
        manager.getNotificationChannel(only.channelId).lockscreenVisibility = Notification.VISIBILITY_SECRET
        manager.cancelAll(); lock(true)
        ports.sorting = { error("the index is broken") }
        receive(code, from = "VM-NEWONE")
        assertEquals("new", only.channelId)
        assertFalse("482" in only.words(), only.words())
        lock(false)
        phone.app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        eventually("shown after the unlock") { only.text() == code }
        assertEquals(Notification.VISIBILITY_SECRET, only.visibility)
    }

    @Test fun `a code that could not be sorted, with a long dash, a wide space or a sign without a width in it`() {
        notifications { it.copy(lockScreen = LockScreenText.HIDE_CODES) }
        lock(true)
        ports.sorting = { error("the index is broken") }
        for (between in listOf("\u2013", "\u00A0", "\u200B", "\u2011")) {
            receive("Your OTP is 482${between}916", from = "JD-SWIGGY-T")
            phone.shown.forEach { assertFalse("482" in it.notification.words(), it.notification.words()) }
        }
    }

    @Test fun `a message with two possible codes is hidden on the lock screen, also under a later one`() {
        notifications { it.copy(lockScreen = LockScreenText.HIDE_CODES) }
        lock(true)
        receive("Use one of the codes 482916 or 733104", from = "JD-SWIGGY-T")
        assertFalse("482" in only.words(), only.words())
        receive("Thank you", from = "JD-SWIGGY-T")
        assertFalse("482" in only.words(), only.words())
        lock(false)
        phone.app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        eventually("both") { only.lines() == listOf("Use one of the codes 482916 or 733104", "Thank you") }
        assertEquals(Notification.VISIBILITY_SECRET, only.visibility)
    }

    @Test fun `hidden messages of one chat are all there after the unlock`() {
        notifications { it.copy(lockScreen = LockScreenText.HIDE_ALL) }
        lock(true)
        receive("Dinner at 8?"); receive("Or 9?")
        lock(false)
        phone.app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        eventually("both") { only.lines() == listOf("Dinner at 8?", "Or 9?") }
    }

    @Test fun `after a restart the newest unread message stays when the last was read`() = runBlocking {
        notifications { it.copy(lockScreen = LockScreenText.HIDE_ALL) }
        lock(true)
        receive("First", sub = 2); receive("Last")
        phone.store.change("UPDATE sms SET read=1 WHERE _id=2")
        lock(false)
        phone.start()
        notifier().restore()
        assertEquals(listOf("First"), only.lines())
        val reply = assertNotNull(ButtonPress.read(only.intentOf("Reply")))
        assertEquals(2 to listOf(StoredRef(Store.SMS, 1)), reply.sub to reply.refs)
    }

    @Test fun `after a restart a message that cannot be looked up yet stays in the notification`() = runBlocking {
        notifications { it.copy(lockScreen = LockScreenText.HIDE_ALL) }
        lock(true)
        receive("First"); receive("Second"); receive("Last")
        lock(false)
        phone.start()
        ports.sorting = { if (it.id == 3L) error("busy") }
        notifier().restore()
        assertTrue(only.lines().isEmpty(), "covered until the newest one is there: " + only.lines())
        ports.sorting = { if (it.id == 2L) error("busy") }
        notifier().restore()
        assertTrue(only.lines().isEmpty(), "a button must not act on a message that nobody saw: " + only.lines())
        ports.sorting = {}
        notifier().restore()
        assertEquals(listOf("First", "Second", "Last"), only.lines())
        assertEquals(listOf(1L, 2L, 3L), ButtonPress.read(only.intentOf("Mark read"))!!.refs.map { it.id })
    }

    @Test fun `after a restart Mark read covers more than the last 25 lines`() = runBlocking {
        notifications { it.copy(lockScreen = LockScreenText.HIDE_ALL) }
        lock(true)
        for (n in 1..28) receive("Line $n")
        phone.store.change("UPDATE sms SET read=1 WHERE _id=2")
        lock(false)
        phone.start()
        var lookups = 0
        ports.sorting = { lookups++ }
        notifier().restore()
        assertEquals((4..28).map { "Line $it" }, only.lines())
        val read = assertNotNull(ButtonPress.read(only.intentOf("Mark read")))
        assertEquals((1L..28L).filter { it != 2L }, read.refs.map { it.id })
        assertTrue(lookups <= 25, "only the visible lines need the index")
        phone.telephony.buttons.press(read)
        assertTrue(phone.store.rows("sms", "read=0").isEmpty())
    }

    @Test fun `after a restart only a picture still waiting and on screen gets Download back`() = runBlocking {
        ports.settingsState.value = ports.settingsState.value.let { it.copy(sending = it.sending.copy(autoDownloadMms = false)) }
        notifications { it.copy(lockScreen = LockScreenText.HIDE_ALL) }
        lock(true)
        phone.announce(Centre.announcement("T1", ASHA))
        manager.cancelAll()
        phone.time += 60_000
        phone.announce(Centre.announcement("T2", RAVI))
        val loading = phone.journal.open().last()
        phone.journal.downloading(loading.id)
        phone.time += 60_000
        phone.announce(Centre.announcement("T3", ASHA, "New picture"))
        assertTrue(phone.shown.all { it.notification.buttons().isEmpty() })
        lock(false)
        phone.start()
        notifier().restore()
        val restored = phone.shown.single { "Download" in it.notification.buttons() }.notification
        assertEquals(ASHA, restored.title())
        assertTrue(restored.isSilent())
        assertEquals(Notification.VISIBILITY_SECRET, restored.visibility)
        assertEquals(listOf(StoredRef(Store.MMS, 3)), ButtonPress.read(restored.intentOf("Download"))!!.refs)
        assertTrue(phone.shown.none { it.notification.title() == RAVI })
    }

    @Test fun `a chat is not hidden when only codes are`() {
        notifications { it.copy(lockScreen = LockScreenText.HIDE_CODES) }
        lock(true)
        receive("Dinner at 8?")
        assertEquals(listOf("Dinner at 8?"), only.lines())
    }

    @Test fun `everything hidden on the lock screen`() {
        notifications { it.copy(lockScreen = LockScreenText.HIDE_ALL) }
        lock(true)
        receive("Dinner at 8?")
        assertFalse("Dinner" in only.words())
        assertFalse(ASHA in only.words())
    }

    @Test fun `the version for locked phones never holds the text`() {
        for (body in listOf(code, "Dinner at 8?", "bill of 699", "delivery at noon")) receive(body, from = "XX-${body.hashCode()}-S")
        for (shown in phone.shown) assertFalse(shown.notification.publicVersion.words().contains(Regex("482|Dinner|699|4821")), shown.notification.publicVersion.words())
    }

    @Test fun `no preview - no text anywhere`() {
        notifications { it.copy(preview = false) }
        receive(code, from = "JD-SWIGGY-T")
        assertFalse("482" in only.words())
        assertNull(only.bigContentView)
    }

    // ---- Bills, parcels, scams

    @Test fun `a follow-up inherits Ignore when indexed and gets only a message notification`() {
        notifications { it.copy(buttons = listOf(NotificationButton.REMIND, NotificationButton.MARK_READ)) }
        ports.ignored = { it in ports.indexed.keys }
        receive("bill of 699", from = "JD-AIRTEL-T")
        assertEquals(listOf("bill of 699"), only.lines())
        assertEquals(listOf("Mark read"), only.buttons())
    }

    @Test fun `a failed or slow Ignore lookup still shows the message`() {
        ports.ignored = { error("unavailable") }
        receive("bill of 699", from = "JD-AIRTEL-T")
        assertEquals(listOf("bill of 699"), only.lines())
        ports.ignored = { kotlinx.coroutines.awaitCancellation() }
        receive("bill of 700", from = "JD-AIRTEL-T")
        assertEquals(listOf("bill of 699", "bill of 700"), only.lines())
    }

    private val lock get() = Notifier::class.java.getDeclaredField("lock").apply { isAccessible = true }.get(null) as kotlinx.coroutines.sync.Mutex

    @Test fun `the question about Ignore holds no other message up`() {
        val held = java.util.concurrent.CopyOnWriteArrayList<Boolean>()
        ports.ignored = { held += lock.isLocked; false }
        receive("bill of 699", from = "JD-AIRTEL-T")
        assertEquals("Airtel · ₹699", only.title())
        assertEquals(listOf(false), held.distinct())
    }

    @Test fun `a bill that is ignored while another message holds the notifications is shown as a message`() {
        var asked = 0
        ports.ignored = {
            asked++
            // The first answer is old when its turn comes.
            if (asked == 1) { lock.lock(); kotlin.concurrent.thread { Thread.sleep(400); lock.unlock() } }
            asked > 1
        }
        receive("bill of 699", from = "JD-AIRTEL-T")
        assertEquals(2, asked)
        assertEquals(listOf("bill of 699"), only.lines())
    }

    @Test fun `Ignore after Remind me prevents an old time button creating a reminder`() = runBlocking {
        phone.deliver(phone.sms("bill of 699", "JD-AIRTEL-T"))
        phone.telephony.buttons.press(assertNotNull(ButtonPress.read(only.intentOf("Remind me"))))
        val tomorrow = assertNotNull(ButtonPress.read(only.intentOf(only.buttons().last())))
        ports.ignored = { true }
        phone.telephony.buttons.press(tomorrow)
        assertTrue(ports.remindersState.value.isEmpty())
        assertEquals("0", phone.store.rows("sms").single()["read"])
    }

    @Test fun `a bill - paid`() {
        receive("bill of 699", from = "JD-AIRTEL-T")
        assertEquals("Airtel · ₹699", only.title())
        assertEquals("Due 28 Dec", only.text())
        assertEquals(listOf("Paid", "Remind me", "Mark read"), only.buttons())
        ports.remindersState.value = listOf(Reminder(ReminderId("r"), ReminderKind.BILL, "Airtel", FakeData.dec(28), sourceMessageId = ports.messageId(StoredRef(Store.SMS, 1))))
        tap("Paid")
        eventually("done") { ports.remindersState.value.single().done }
        eventually("says so") { only.text() == "Paid" }
    }

    @Test fun `a bill - remind me tonight or tomorrow`() {
        receive("bill of 699", from = "JD-AIRTEL-T")
        tap("Remind me")
        eventually("asks when") { only.buttons().map { it.replace('\u202F', ' ') } == listOf("Tonight", "Tomorrow, 9 am") }
        tap(only.buttons().last())
        eventually("saved") { ports.remindersState.value.size == 1 }
        assertEquals(FakeData.dec(26, 9), java.time.Instant.ofEpochMilli(ports.remindersState.value.single().snoozedUntil!!).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime().atZone(java.time.ZoneId.of(FakeData.ZONE)).toInstant().toEpochMilli())
        eventually("says so") { only.text() == "Reminder set, 26 Dec" }
    }

    private fun localTime(day: Int, hour: Int, minute: Int = 0) = java.time.LocalDateTime.of(2026, 12, day, hour, minute).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test fun `remind me tonight - and when the evening came in the meantime, tomorrow morning, which it also says`() {
        for ((tapped, expected, says) in listOf(
            Triple(localTime(25, 19, 58), localTime(25, 20), "25 Dec"),
            // It would be over before it is stored.
            Triple(localTime(25, 19, 59) + 30_000, localTime(26, 9), "26 Dec"),
            Triple(localTime(25, 21), localTime(26, 9), "26 Dec"),
            // The question stood there over midnight.
            Triple(localTime(26, 0, 10), localTime(26, 20), "26 Dec"),
        )) {
            manager.cancelAll()
            ports.remindersState.value = emptyList()
            phone.time = localTime(25, 18)
            runBlocking { phone.deliver(phone.sms("bill of 699", "JD-AIRTEL-T", sentAt = tapped)) }
            tap("Remind me")
            eventually("asks when") { "Tonight" in only.buttons() }
            phone.time = tapped
            tap("Tonight")
            eventually("says so") { only.text() == "Reminder set, $says" }
            assertEquals(expected, ports.remindersState.value.single().snoozedUntil)
        }
    }

    @Test fun `a reminder that was not kept is not confirmed`() {
        ports.keepsNoReminder = true
        receive("bill of 699", from = "JD-AIRTEL-T")
        tap("Remind me")
        eventually("asks when") { "Tonight" in only.buttons() }
        tap("Tonight")
        Thread.sleep(500)
        assertTrue("Tonight" in only.buttons())
        assertFalse("Reminder set" in only.words(), only.words())
        assertEquals("0", phone.store.rows("sms").single()["read"])
    }

    @Test fun `a parcel code can be copied`() {
        receive("delivery at noon", from = "JD-EKARTL-S")
        assertEquals("4821", only.title())
        tap("Copy")
        eventually("parcel code copied") { phone.app.getSystemService(ClipboardManager::class.java).hasPrimaryClip() }
        assertEquals("4821", phone.app.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString())
        eventually("gone") { phone.shown.isEmpty() }
    }

    @Test fun `a scam - red words, no text of the message, no reply, silent`() {
        receive("scam: pay at http://sbi-kyc.example/x now")
        assertEquals("Likely a scam", only.title())
        assertFalse("sbi-kyc" in only.words(), only.words())
        assertEquals(listOf("Block", "See why", "Delete"), only.buttons())
        assertEquals("scam", only.channelId)
        assertEquals(NotificationManager.IMPORTANCE_LOW, manager.getNotificationChannel("scam").importance)
        assertTrue(DeepLink.parse(only.intentOf("See why").dataString) is DeepLink.MessageDetail)
        tap("Block")
        eventually("blocked") { ports.chatActions.singleOrNull()?.second == ConversationAction.BLOCK }
        eventually("gone") { phone.shown.isEmpty() }
    }

    // ---- Channels and sound

    private fun channels() = manager.notificationChannels.map { it.id }

    @Test fun `switching vibration keeps what is on the screen`() {
        phone.telephony.start()
        receive("Hello"); receive("bill of 699", from = "JD-AIRTEL-T")
        val before = phone.shown.associate { it.tag to it.notification }
        notifications { it.copy(vibrate = false) }
        eventually("a channel without vibration") { "category:personal:sound:still" in channels() }
        Thread.sleep(100)
        assertTrue(channels().containsAll(before.values.map { it.channelId }), "Android would take the notifications away with their channel")
        assertEquals(before, phone.shown.associate { it.tag to it.notification }, "not posted again, so nothing rings and the large layout stays")
        assertFalse("category:orders:sound" in channels(), "a channel without a notification goes at once")

        receive("Hello", from = RAVI)
        assertEquals("category:personal:sound:still", phone.shown.first { it.notification.title() == RAVI }.notification.channelId)
        manager.cancelAll()
        chat(RAVI, ChatOverrides(notify = NotifyMode.SILENT))
        eventually("nothing is on them any more") { channels().none { it.startsWith("category:") && !it.endsWith(":still") } }
    }

    @Test fun `each channel has the name of its category`() {
        fun name(id: String) = manager.getNotificationChannel(id)?.name?.toString()
        manager.createNotificationChannel(android.app.NotificationChannel("new", "in the language of before", NotificationManager.IMPORTANCE_HIGH))
        val base = ports.categoriesState.value.first { it.id == CategoryId.PERSONAL }
        ports.categoriesState.value += listOf(
            base.copy(id = CategoryId("own"), name = "School", origin = CategoryOrigin.OWN),
            base.copy(id = CategoryId("spend-food"), origin = CategoryOrigin.SPENDING, spendCategory = "food"),
        )
        phone.telephony.start()
        eventually("named") { name("category:spend-food:sound") == "Food" }
        assertEquals(listOf("Services", "School", "New messages"), listOf("category:services:sound", "category:own:sound", "new").map(::name))
    }

    @Test fun `offers are silent, spam is not shown`() {
        receive("Big sale", from = "AD-SHOPPY-P")
        assertEquals(NotificationManager.IMPORTANCE_LOW, manager.getNotificationChannel(only.channelId).importance)
        assertFalse(manager.getNotificationChannel(only.channelId).canShowBadge())
        manager.cancelAll()
        ports.change = { it.copy(category = CategoryId.SPAM) }
        receive("Win now", from = "AD-SPAMMY-P")
        assertTrue(phone.shown.isEmpty())
    }

    @Test fun `a person with an own sound has an own channel`() {
        chat(ASHA, ChatOverrides(notify = NotifyMode.SOUND, sound = "content://media/bell"))
        receive("Hello"); receive("Hello", from = RAVI)
        val own = manager.getNotificationChannel(phone.shown.first { it.notification.title() == ASHA }.notification.channelId)
        assertEquals("content://media/bell", own.sound.toString())
        assertEquals(NotificationManager.IMPORTANCE_HIGH, own.importance)
        assertEquals("category:personal:sound", phone.shown.first { it.notification.title() == RAVI }.notification.channelId)
    }

    @Test fun `a person switched off`() {
        chat(ASHA, ChatOverrides(notify = NotifyMode.NONE))
        receive("Hello")
        assertTrue(phone.shown.isEmpty())
        assertEquals(1, phone.store.rows("sms").size)
    }

    @Test fun `a changed setting uses another channel and removes the old one`() {
        phone.telephony.start()
        eventually("made") { manager.getNotificationChannel("category:bills:sound") != null }
        notifications { it.copy(categories = it.categories + (CategoryId.BILLS to NotifyMode.SILENT)) }
        eventually("changed") { manager.getNotificationChannel("category:bills:silent") != null && manager.getNotificationChannel("category:bills:sound") == null }
        assertEquals(NotificationManager.IMPORTANCE_LOW, manager.getNotificationChannel("category:bills:silent").importance)
        assertNull(manager.getNotificationChannel("category:spam:sound"), "not wanted, no channel")
    }

    @Test fun `a burst rings once, a code always`() {
        runBlocking {
            phone.deliver(phone.sms("One")); phone.time += 1_000
            phone.deliver(phone.sms("Two")); phone.time += 500
            phone.deliver(phone.sms("Hi", from = RAVI)); phone.time += 100
            phone.deliver(phone.sms(code, from = "JD-SWIGGY-T"))
        }
        val silent = phone.shown.associate { it.notification.title() to it.notification.isSilent() }
        assertEquals(mapOf<String?, Boolean>(ASHA to true, RAVI to true, "482 916" to false), silent)
    }

    // ---- Grouping, badge, room

    @Test fun `each category is one group`() {
        receive("Hello"); receive("Hello", from = RAVI); receive("Big sale", from = "AD-SHOPPY-P")
        assertEquals(setOf("personal", "offers"), phone.shown.map { it.notification.group }.toSet())
        assertEquals(2, phone.all.count { it.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0 })
        assertEquals(1, only { it.notification.title() == ASHA }.number)
        runBlocking { phone.shown.map { it.tag }.forEach { tag -> notifier().cancel(tag) } }
        assertTrue(phone.all.isEmpty(), "no empty group stays")
    }

    private fun only(which: (android.service.notification.StatusBarNotification) -> Boolean) = phone.shown.single(which).notification
    private fun notifier(): Notifier = Telephony::class.java.getDeclaredField("notifier").apply { isAccessible = true }.get(phone.telephony) as Notifier

    @Test fun `thirty silent offers do not keep a code out`() {
        repeat(30) { receive("Big sale", from = "AD-SHOP$it-P") }
        assertTrue(phone.all.size < 25, "Android refuses the 25th")
        receive(code, from = "JD-SWIGGY-T")
        repeat(30) { receive("Hello", from = "+9190000000${10 + it}") }
        assertTrue(phone.shown.any { it.notification.title() == "482 916" }, "the code is the last one to go")
        assertTrue(phone.shown.any { it.notification.title() == "+919000000039" }, "the newest is there")
    }

    // ---- Read somewhere else

    @Test fun `read or deleted in another place - the notification goes`() {
        phone.telephony.start()
        receive("Hello"); receive("Hi", from = RAVI)
        assertEquals(2, phone.shown.size)
        phone.store.change("UPDATE sms SET read=1 WHERE _id=1")
        phone.app.contentResolver.notifyChange(android.net.Uri.parse("content://mms-sms/"), null)
        eventually("read one goes") { phone.shown.size == 1 }
        phone.store.change("DELETE FROM sms WHERE _id=2")
        phone.app.contentResolver.notifyChange(android.net.Uri.parse("content://mms-sms/"), null)
        eventually("deleted one goes") { phone.shown.isEmpty() }
    }

    @Test fun `one unread message keeps the notification of the chat`() = runBlocking {
        receive("One"); receive("Two")
        phone.store.change("UPDATE sms SET read=1 WHERE _id=1")
        notifier().refresh()
        assertEquals(1, phone.shown.size)
    }

    @Test fun `Mark read waits for the store and never dismisses a later message`() = runBlocking {
        receive("First")
        val read = assertNotNull(ButtonPress.read(only.intentOf("Mark read")))
        phone.store.refuses = true
        phone.telephony.buttons.press(read)
        assertEquals(listOf("First"), only.lines())
        phone.store.refuses = false
        phone.store.before = { if (it.startsWith("query sms")) error("no answer") }
        phone.telephony.buttons.press(read)
        assertEquals(listOf("First"), only.lines())
        phone.store.before = {}
        receive("Second")
        phone.telephony.buttons.press(read)
        assertEquals("Second", only.lines().last())
        phone.store.change("DELETE FROM sms WHERE _id=2")
        phone.telephony.buttons.press(assertNotNull(ButtonPress.read(only.intentOf("Mark read"))))
        assertTrue(phone.shown.isEmpty())
    }

    @Test fun `mark read and delete`() {
        receive("Hello")
        tap("Mark read")
        eventually("read") { phone.store.rows("sms").single()["read"] == "1" }
        eventually("gone") { phone.all.isEmpty() }

        notifications { it.copy(buttons = listOf(NotificationButton.DELETE, NotificationButton.ARCHIVE, NotificationButton.CALL, NotificationButton.REPLY)) }
        receive("Hello again")
        assertEquals(listOf("Delete", "Archive", "Call"), only.buttons(), "the user's choice, at most three")
        assertEquals(Intent.ACTION_DIAL, only.intentOf("Call").action)
        assertTrue(only.actions[0].isAuthenticationRequired)
        tap("Delete")
        eventually("deleted") { ports.messageActions.singleOrNull()?.second == MessageAction.DELETE }
        eventually("gone") { phone.all.isEmpty() }
    }

    // ---- Without the right to notify, and other languages

    @Test fun `notifications are off - the message is stored all the same`() {
        shadowOf(manager).setNotificationsEnabled(false)
        receive("Hello")
        assertEquals(1, phone.store.rows("sms").size)
        assertTrue(phone.journal.open().isEmpty())
    }

    @Test fun `the app's own language`() {
        ports.settingsState.value = ports.settingsState.value.let { it.copy(language = it.language.copy(app = AppLanguage.HINDI)) }
        receive("bill of 699", from = "JD-AIRTEL-T")
        assertTrue("28" in only.text()!!)
    }

    // ---- Failed and reminders

    @Test fun `not sent - try again from the notification`() {
        receive("Dinner at 8?")
        phone.radio.airplane = true
        tap("Reply", text = "Yes")
        eventually("sent") { phone.radio.sent.size == 1 }
        runBlocking { phone.telephony.outbox.onSmsSent(1, 0, 0, 1, android.telephony.SmsManager.RESULT_ERROR_RADIO_OFF) }
        val failed = only { it.notification.channelId == "failed" }
        tap("Try again", failed)
        eventually("again") { phone.radio.sent.size == 2 }
        eventually("gone") { phone.shown.none { it.notification.channelId == "failed" } }
    }
}
