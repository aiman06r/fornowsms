package com.dhananjaytech.messages.telephony

import android.app.Activity
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockScreenText
import com.dhananjaytech.messages.model.settings.LockSettings
import com.dhananjaytech.messages.model.settings.NotificationButton
import com.dhananjaytech.messages.telephony.Phone.Companion.ASHA
import com.dhananjaytech.messages.telephony.Phone.Companion.RAVI
import com.dhananjaytech.messages.telephony.mms.PduPart
import com.dhananjaytech.messages.telephony.notify.ButtonPress
import com.dhananjaytech.messages.telephony.send.Outgoing
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The locks of the app (whole app, Money, chosen chats) and every kind of notification: each lock alone, in pairs and all
 * together, on the open and on the locked phone, and after the phone was unlocked. Looks at everything that a watch,
 * TalkBack or an app with access to notifications can read.
 */
@RunWith(RobolectricTestRunner::class)
class LockTest {
    private val phone = Phone()
    private val app get() = phone.app
    private val ports get() = phone.ports
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val minute = 60_000L
    private val only get() = checkNotNull(phone.shown.singleOrNull()) { "not one notification: " + phone.shown.map { it.tag to it.notification.title() } }.notification

    @After fun stop() = phone.stop()

    private fun settings(change: (AppSettings) -> AppSettings) { ports.settingsState.value = change(ports.settingsState.value) }
    private fun keyguard(locked: Boolean) = shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).run { setKeyguardLocked(locked); setIsDeviceLocked(locked) }
    private fun unlockPhone() { keyguard(false); app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT)); shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(80) }
    private fun receive(body: String, from: String = ASHA) { phone.time += minute; runBlocking { phone.deliver(phone.sms(body, from)) } }

    /** Locks [parts]; the chosen chat is [chat], or the one of [from]. */
    private fun locks(parts: Set<LockScope>, from: String? = null, chat: ConversationId? = from?.let { ports.person(it).id }) = settings {
        it.copy(lock = parts.fold(LockSettings(chats = setOfNotNull(chat))) { lock, part -> lock.with(part, true) })
    }

    private val allParts = listOf(LockScope.WHOLE_APP, LockScope.MONEY, LockScope.CHOSEN_CHATS)
    private val everySet = (0..7).map { bits -> allParts.filterIndexed { i, _ -> bits shr i and 1 == 1 }.toSet() }

    /**
     * [show] makes one kind of notification from [from]. [words] = its content, [amounts] = the money in it, [kept] = what
     * is left when only Money is locked, [who] = always there.
     */
    private fun everyLock(from: String, words: List<String>, amounts: List<String>, kept: List<String>, who: String, chat: ConversationId = ports.person(from).id, show: () -> Unit) {
        val wrong = mutableListOf<String>()
        for (parts in everySet) for (screen in listOf(null) + LockScreenText.entries) {
            manager.cancelAll()
            settings { it.copy(notifications = it.notifications.copy(lockScreen = screen ?: LockScreenText.ALL)) }
            locks(parts, chat = chat)
            keyguard(screen != null)
            show()
            val name = "$parts, lock screen $screen"
            val closed = LockScope.WHOLE_APP in parts || LockScope.CHOSEN_CHATS in parts
            fun text() = phone.all.joinToString("\n") { it.notification.readable() }
            fun leaks(moment: String) = text().let { text ->
                val secret = (if (closed) words else emptyList()) + (if (closed || LockScope.MONEY in parts) amounts else emptyList())
                secret.filter { it in text }.forEach { wrong += "$name, $moment: \"$it\" in $text" }
            }
            leaks("at once")
            if (screen != null) unlockPhone()
            // What must be there after the unlock comes in its own time.
            val needed = listOf(who) + if (closed) emptyList() else if (LockScope.MONEY in parts) kept else words + amounts
            var missing = needed
            repeat(30) { if (missing.isNotEmpty()) { missing = text().let { text -> needed.filterNot { it in text } }; if (missing.isNotEmpty()) Thread.sleep(50) } }
            missing.forEach { wrong += "$name: \"$it\" is missing in ${text()}" }
            if (screen != null) leaks("after the phone was unlocked")
        }
        assertTrue(wrong.isEmpty(), "${wrong.size} faults\n" + wrong.joinToString("\n"))
    }

    // ---- Every kind of message

    @Test fun `a chat`() = everyLock(ASHA, listOf("Dinner at 8?"), emptyList(), listOf("Dinner at 8?"), ASHA) { receive("Dinner at 8?") }

    @Test fun `a chat with an amount`() = everyLock(ASHA, listOf("for the dinner"), listOf("₹500"), listOf("for the dinner"), ASHA) { receive("Send ₹500 for the dinner") }

    @Test fun `a group`() {
        ports.change = { ports.group(ASHA, RAVI) }
        everyLock(ASHA, listOf("Who comes?"), emptyList(), listOf("Who comes?"), "Friends", ports.group(ASHA, RAVI).id) { receive("Who comes?") }
    }

    @Test fun `a code`() = everyLock("JD-SWIGGY-T", listOf("482 916", "4 8 2 9 1 6"), listOf("459"), listOf("482 916", "Swiggy", "Copy"), "JD-SWIGGY-T") { receive("Rs 459: your code is 482916", "JD-SWIGGY-T") }

    @Test fun `a bill`() = everyLock("JD-AIRTEL-T", listOf("Due 28 Dec"), listOf("699"), listOf("Airtel", "Due 28 Dec", "Paid", "Remind me"), "AIRTEL") { receive("bill of 699", "JD-AIRTEL-T") }

    @Test fun `a bill that is paid`() = everyLock("JD-AIRTEL-T", emptyList(), listOf("699", "was paid"), listOf("Bill paid"), "AIRTEL") { receive("Rs 699 was paid", "JD-AIRTEL-T") }

    @Test fun `a payment`() = everyLock("JD-HDFCBK-T", emptyList(), listOf("459", "12,345", "debited"), listOf("Payment · Zepto"), "JD-HDFCBK-T") { receive("Rs 459 debited, balance 12,345.00", "JD-HDFCBK-T") }

    @Test fun `a balance`() = everyLock("JD-HDFCBK-T", emptyList(), listOf("48,210", "2468", "Avl bal"), listOf("Balance"), "JD-HDFCBK-T") { receive("Avl bal in A/c XX2468 is 48,210.00", "JD-HDFCBK-T") }

    @Test fun `a parcel`() = everyLock("JD-EKARTL-S", listOf("4821", "4 8 2 1", "Shoes"), emptyList(), listOf("4821", "Shoes", "Copy"), "JD-EKARTL-S") { receive("delivery at noon", "JD-EKARTL-S") }

    @Test fun `a scam`() = everyLock(RAVI, emptyList(), emptyList(), listOf("Likely a scam"), RAVI) { receive("scam: pay ₹99", RAVI); assertFalse("99" in only.readable()) }

    @Test fun `an offer`() = everyLock("AD-SHOPPY-P", listOf("Big sale"), listOf("Rs. 1,499"), listOf("Big sale"), "AD-SHOPPY-P") { receive("Big sale, Rs. 1,499 only", "AD-SHOPPY-P") }

    // ---- Not sorted yet

    @Test fun `a chat that cannot be sorted`() {
        ports.sorting = { error("the index is broken") }
        everyLock(ASHA, listOf("Dinner at 8?"), emptyList(), listOf("Dinner at 8?"), ASHA) { receive("Dinner at 8?") }
    }

    @Test fun `a payment that cannot be sorted`() {
        ports.sorting = { error("the index is broken") }
        // Without the sorting nobody knows that it is a payment.
        everyLock("JD-HDFCBK-T", emptyList(), listOf("459", "12,345", "debited"), listOf("New message"), "JD-HDFCBK-T") { receive("459.00 debited, balance 12,345.00", "JD-HDFCBK-T") }
    }

    @Test fun `an amount from a number that cannot be sorted`() {
        ports.sorting = { error("the index is broken") }
        everyLock(RAVI, listOf("back"), listOf("500 rupees"), emptyList(), RAVI) { receive("500 rupees back", RAVI) }
    }

    @Test fun `a new sender while the index does not answer`() {
        ports.sorting = { error("the index is broken") }
        ports.knows = { error("the index is broken") }
        everyLock(ASHA, listOf("Dinner at 8?"), emptyList(), listOf("Dinner at 8?"), ASHA) { receive("Dinner at 8?") }
    }

    // ---- Picture messages

    @Test fun `a picture that waits at the network`() {
        settings { it.copy(sending = it.sending.copy(autoDownloadMms = false)) }
        var n = 0
        everyLock(ASHA, emptyList(), emptyList(), listOf("Download"), ASHA) {
            n++; phone.time += minute
            runBlocking { phone.announce(Centre.announcement("T$n", location = "http://mms.example/$n")) }
            assertFalse("Beach" in only.readable(), "its subject")
        }
    }

    @Test fun `a picture message with words`() {
        var n = 0
        everyLock(ASHA, listOf("Look at this"), emptyList(), listOf("Look at this"), ASHA) {
            n++; phone.time += minute
            runBlocking {
                phone.announce(Centre.announcement("T$n", location = "http://mms.example/$n"))
                val job = phone.radio.downloads.last()
                app.contentResolver.openOutputStream(job.into)!!.use { it.write(Centre.message(phone.time, "M$n", parts = listOf(PduPart("text/plain", "Look at this".toByteArray(), 106, contentId = "t", contentLocation = "t.txt")))) }
                phone.telephony.mmsInbound.onDownloaded(job.entry, job.attempt, Activity.RESULT_OK)
            }
        }
    }

    // ---- Our own messages that did not go out, and the scheduled ones

    private fun notSent(sendAt: Long? = null) = runBlocking {
        // Android allows only some messages in a short time.
        phone.time += minute
        val item = phone.telephony.outbox.submit(Outgoing(listOf(ASHA), "Take ₹500 from under the mat", 1, conversationId = ports.person(ASHA).id, sendAt = sendAt))
        if (sendAt != null) { phone.time = sendAt + 1; phone.telephony.outbox.tick() }
        val sent = phone.radio.sent.last()
        assertEquals(item.id, sent.id)
        phone.telephony.outbox.onSmsSent(sent.id, sent.position, 0, sent.attempt, Activity.RESULT_CANCELED)
    }

    @Test fun `not sent`() = everyLock(ASHA, listOf("under the mat"), listOf("₹500"), listOf("under the mat", "Try again"), "Not sent") { notSent() }

    @Test fun `a scheduled message that was not sent`() = everyLock(ASHA, listOf("under the mat"), listOf("₹500"), listOf("under the mat", "Try again"), "Not sent") { notSent(phone.time + 2 * minute) }

    @Test fun `not sent, and nobody knows which chat it is from`() {
        locks(setOf(LockScope.CHOSEN_CHATS), RAVI)
        runBlocking { phone.telephony.outbox.submit(Outgoing(listOf(ASHA), "The key is under the mat", 1)) }
        phone.radio.sent.last().let { runBlocking { phone.telephony.outbox.onSmsSent(it.id, it.position, 0, it.attempt, Activity.RESULT_CANCELED) } }
        assertFalse("mat" in only.readable(), only.readable())
    }

    @Test fun `the list of scheduled messages has the words of a locked chat only while it is open`() = runBlocking {
        val composer = phone.telephony.composer!!
        fun plan(to: String, body: String) = runBlocking { phone.telephony.outbox.submit(Outgoing(listOf(to), body, 1, conversationId = ports.person(to).id, sendAt = phone.time + 60 * minute)) }
        plan(ASHA, "Happy birthday"); plan(RAVI, "See you at 6")
        suspend fun words() = composer.scheduled().first().map { it.body }
        assertEquals(listOf("Happy birthday", "See you at 6"), words())

        locks(setOf(LockScope.CHOSEN_CHATS), ASHA)
        assertEquals(listOf("", "See you at 6"), words())
        assertEquals(phone.time + 60 * minute, composer.scheduled().first()[0].sendAt, "its time stays, so it can be moved or stopped")
        ports.lock.unlock(LockScope.MONEY); ports.lock.unlock(LockScope.WHOLE_APP)
        assertEquals("", words()[0], "another lock opens nothing here")
        ports.lock.unlock(LockScope.CHOSEN_CHATS)
        assertEquals("Happy birthday", words()[0])
        ports.lock.lockNow()
        assertEquals("", words()[0])

        ports.settingsBroken = true
        assertEquals(listOf("", ""), words(), "nobody knows what is locked")
        ports.settingsBroken = false
        // For the index, which covers the chat by itself and needs the words for the day the lock is taken off.
        assertEquals(listOf("Happy birthday", "See you at 6"), phone.telephony.unsent().map { it.body })
    }

    @Test fun `stopping a scheduled message of a closed chat keeps both texts`() = runBlocking {
        val chat = ports.person(ASHA).id
        val item = phone.telephony.outbox.submit(Outgoing(listOf(ASHA), "Happy birthday", 1, conversationId = chat, sendAt = phone.time + 60 * minute))
        ports.drafts.value = mapOf(chat to Draft("And a cake"))
        locks(setOf(LockScope.CHOSEN_CHATS), ASHA)
        phone.telephony.composer!!.cancel(ports.messageId(item.ref))
        assertEquals("Happy birthday\nAnd a cake", ports.drafts.value[chat]!!.body)
    }

    // ---- Reminders

    private fun remind(reminder: Reminder) = runBlocking {
        phone.time += minute
        ports.remindersState.value = emptyList()
        phone.telephony.reminders.tick()
        ports.remindersState.value = listOf(reminder.copy(at = phone.time + 3 * 24 * 60 * minute, snoozedUntil = phone.time + minute))
        phone.telephony.reminders.tick(); phone.time += minute; phone.telephony.reminders.tick()
    }

    /** The message in the index that a reminder comes from. */
    private fun source(from: String, body: String) = ports.sort(ports.messageId(StoredRef(Store.SMS, 77)), from, body, phone.time, 1).message.id

    @Test fun `Done still works for a personal reminder after its source payment is ignored`() {
        remind(Reminder(ReminderId("mine"), ReminderKind.OWN, "Call", null, sourceMessageId = source(ASHA, "bill of 699")))
        ports.ignored = { true }
        runBlocking { phone.telephony.buttons.press(ButtonPress.read(only.intentOf("Done"))!!) }
        assertTrue(ports.remindersState.value.single().done)
    }

    @Test fun `the reminder of a bill`() {
        val bill = Reminder(ReminderId("r"), ReminderKind.BILL, "Airtel", null, amount = Money(69_900), note = "Flat 12, Rs 699", sourceMessageId = source("JD-AIRTEL-T", "bill of 699"))
        everyLock("JD-AIRTEL-T", listOf("Airtel", "Flat 12"), listOf("699"), listOf("Airtel", "Flat 12", "Paid", "Remind me"), "Reminder") { remind(bill) }
    }

    @Test fun `the user's own reminder has no chat, so only the whole app and Money cover it`() {
        val own = Reminder(ReminderId("r"), ReminderKind.OWN, "Give Ravi ₹500", null)
        for (parts in everySet) for (locked in listOf(false, true)) {
            manager.cancelAll(); locks(parts, ASHA); keyguard(locked)
            remind(own)
            val text = only.readable()
            assertEquals(LockScope.WHOLE_APP !in parts, "Give Ravi" in text, "$parts $text")
            assertEquals(LockScope.WHOLE_APP !in parts && LockScope.MONEY !in parts, "₹500" in text, "$parts $text")
        }
    }

    @Test fun `the reminder of a locked chat has only its name, also when that is all the index gives`() {
        locks(setOf(LockScope.CHOSEN_CHATS), ASHA)
        ports.names[ASHA] = "Asha"
        val id = source(ASHA, "Doctor on Monday")
        remind(Reminder(ReminderId("r"), ReminderKind.DOCTOR, "Heart clinic", null, note = "Room 5", sourceMessageId = id))
        assertEquals("Asha", only.title())
        assertFalse(Regex("Heart|Room|Doctor").containsMatchIn(only.readable()), only.readable())
        assertEquals(listOf("Done", "Remind me"), only.buttons())
        // The data covers it too, and a chat may have no name.
        manager.cancelAll()
        remind(Reminder(ReminderId("s"), ReminderKind.DOCTOR, "", null))
        assertEquals("Reminder", only.title())
    }

    @Test fun `a reminder from a message that nobody finds any more is covered`() {
        locks(setOf(LockScope.CHOSEN_CHATS), ASHA)
        remind(Reminder(ReminderId("r"), ReminderKind.DOCTOR, "Heart clinic", null, sourceMessageId = ports.messageId(StoredRef(Store.SMS, 99))))
        assertEquals("Reminder", only.title())
        assertFalse("Heart" in only.readable())
    }

    // ---- What a tap changes

    @Test fun `a code of a locked chat cannot be copied from outside`() {
        for (part in listOf(LockScope.WHOLE_APP, LockScope.CHOSEN_CHATS)) {
            manager.cancelAll(); locks(setOf(part), "JD-SWIGGY-T")
            receive("Your code is 482916", "JD-SWIGGY-T")
            assertFalse("Copy" in only.buttons(), "$part ${only.buttons()}")
            for (button in only.actions.orEmpty()) assertEquals(null, shadowOf(button.actionIntent).savedIntent.getStringExtra("code"))
        }
    }

    /** On the emulator an answer went out without the PIN. */
    @Test fun `a locked chat cannot be answered, marked as read, deleted or archived from outside, whatever buttons the user chose`() {
        val choices = listOf(AppSettings().notifications.buttons, listOf(NotificationButton.REPLY, NotificationButton.MARK_READ), listOf(NotificationButton.DELETE, NotificationButton.ARCHIVE, NotificationButton.MARK_READ, NotificationButton.CALL))
        for (part in listOf(LockScope.WHOLE_APP, LockScope.CHOSEN_CHATS)) for (buttons in choices) for (phoneLocked in listOf(false, true)) for (early in listOf(true, false)) {
            manager.cancelAll(); locks(setOf(part), ASHA); keyguard(phoneLocked)
            settings { it.copy(notifications = it.notifications.copy(buttons = buttons)) }
            ports.previewing = if (early) ({}) else null
            for (body in listOf("Dinner at 8?", "Your code is 482916", "bill of 699")) {
                manager.cancelAll()
                receive(body)
                val case = "$part $buttons $body ${only.buttons()}"
                assertFalse(only.buttons().any { it in setOf("Reply", "Mark read", "Copy", "Delete", "Archive") }, case)
                if (!phoneLocked && buttons == choices[2]) assertEquals(listOf("Call"), only.buttons(), case)
                assertTrue(only.actions.orEmpty().all { it.remoteInputs.isNullOrEmpty() }, case)
            }
        }
        keyguard(false)
        locks(setOf(LockScope.CHOSEN_CHATS), ASHA)
        settings { it.copy(notifications = it.notifications.copy(buttons = choices[1])) }
        manager.cancelAll()
        receive("Hello", RAVI)
        assertEquals(listOf("Reply", "Mark read"), only.buttons(), "a chat that is not locked keeps them")
    }

    @Test fun `Block works on the scam warning of a locked chat without reading it`() = runBlocking {
        locks(setOf(LockScope.CHOSEN_CHATS), ASHA)
        receive("scam")
        val block = ButtonPress.read(only.intentOf("Block"))!!
        assertTrue(only.actions.first().isAuthenticationRequired)
        // Android asked for the unlock, but the lock screen may still be on its way out.
        keyguard(true)
        phone.telephony.buttons.press(block)
        assertEquals(listOf(setOf(ports.person(ASHA).id) to ConversationAction.BLOCK), ports.chatActions.toList())
        assertEquals("0", phone.store.rows("sms").single()["read"])
        assertTrue(phone.shown.isEmpty())
    }

    @Test fun `the scam warning of a locked chat has no Delete`() {
        for (part in listOf(LockScope.WHOLE_APP, LockScope.CHOSEN_CHATS)) for (early in listOf(true, false)) {
            manager.cancelAll(); locks(setOf(part), "AX-WINNER")
            ports.previewing = if (early) ({}) else null
            receive("scam: pay at http://sbi-kyc.example/x now", "AX-WINNER")
            assertEquals(listOf("Block", "See why"), only.buttons(), "$part")
        }
    }

    @Test fun `the answer with an amount while Money is locked`() {
        locks(setOf(LockScope.MONEY))
        receive("How much?")
        reply("Rs 500 each")
        eventually("shown") { only.lines().size == 2 }
        assertFalse("500" in only.readable(), only.readable())
        assertEquals(listOf("Rs 500 each"), phone.radio.sent.single().parts)
    }

    private fun reply(text: String) {
        val action = only.actions.first { it.title.toString() == "Reply" }
        val intent = Intent(shadowOf(action.actionIntent).savedIntent)
        android.app.RemoteInput.addResultsToIntent(action.remoteInputs, intent, android.os.Bundle().apply { putCharSequence(action.remoteInputs[0].resultKey, text) })
        app.sendOrderedBroadcast(intent, null)
        shadowOf(android.os.Looper.getMainLooper()).idle()
    }

    // ---- A lock is switched on, or opened, while something is on the screen

    /** One of each kind, all with their words. */
    private fun fill() {
        receive("Dinner at 8?"); receive("bill of 699", "JD-AIRTEL-T"); receive("Rs 459 debited, balance 12,345.00", "JD-HDFCBK-T"); receive("Rs 459: your code is 482916", "JD-SWIGGY-T")
        receive("Hello Ravi", RAVI)
        notSent()
        remind(Reminder(ReminderId("r"), ReminderKind.BILL, "Jio", null, amount = Money(29_900), sourceMessageId = source("JD-JIOINF-T", "bill of 299")))
        assertEquals(7, phone.shown.size, phone.shown.map { it.tag }.toString())
    }
    private fun text() = phone.all.joinToString("\n") { it.notification.readable() }

    @Test fun `the whole app is locked - what is on the screen is covered`() {
        phone.telephony.start(); fill()
        locks(setOf(LockScope.WHOLE_APP))
        eventually("covered") { !Regex("Dinner|699|459|482|Hello|mat|Jio|299|12,345").containsMatchIn(text()) }
        assertEquals(7, phone.shown.size, "each is still there")
        assertTrue(phone.shown.all { it.notification.isSilent() })
        phone.store.change("UPDATE sms SET read=1")
        app.contentResolver.notifyChange(android.net.Uri.parse("content://mms-sms/"), null)
        eventually("and the messages still go when they are read") { phone.shown.map { it.tag.substringBefore(':') }.toSet() == setOf("reminder", "failed") }
    }

    @Test fun `Money is locked - only the amounts on the screen are covered`() {
        phone.telephony.start(); fill()
        locks(setOf(LockScope.MONEY))
        eventually("covered") { !Regex("699|459|299|₹500|12,345").containsMatchIn(text()) }
        assertTrue("Dinner at 8?" in text() && "Hello Ravi" in text())
        assertEquals(7, phone.shown.size)
    }

    private fun hideAmounts() = settings { it.copy(money = it.money.copy(hideAmounts = true)) }
    private val amounts = Regex("699|459|299|₹500|12,345")

    @Test fun `amounts are hidden - no new notification shows one`() {
        hideAmounts()
        phone.telephony.start(); fill()
        assertFalse(amounts.containsMatchIn(text()), text())
        assertTrue("Dinner at 8?" in text() && "482 916" in text() && "Payment · Zepto" in text() && "Jio" in text())
        manager.cancelAll()
        ports.sorting = { error("the index is broken") }
        receive("459.00 debited, balance 12,345.00", "JD-HDFCBK-T")
        assertEquals("New message", only.text(), "nobody knows yet that it is a payment")
    }

    @Test fun `amounts are hidden later - the ones on the screen are covered`() {
        phone.telephony.start(); fill()
        assertTrue(amounts.containsMatchIn(text()))
        hideAmounts()
        eventually("covered") { !amounts.containsMatchIn(text()) }
        assertTrue("Dinner at 8?" in text() && "Hello Ravi" in text())
        assertEquals(7, phone.shown.size)
    }

    @Test fun `the text is switched off later - messages on the screen lose their words, a reminder keeps them`() {
        phone.telephony.start(); fill()
        settings { it.copy(notifications = it.notifications.copy(preview = false)) }
        eventually("covered") { !Regex("Dinner|699|459|482|Hello|mat|12,345").containsMatchIn(text()) }
        assertTrue("Jio" in text() && "299" in text(), text())
        assertEquals(7, phone.shown.size)
        assertTrue(phone.shown.all { it.notification.isSilent() || it.tag.startsWith("reminder") })
    }

    @Test fun `hide all also covers a sender shown without a preview and a waiting picture`() {
        settings { it.copy(notifications = it.notifications.copy(preview = false, lockScreen = LockScreenText.ALL), sending = it.sending.copy(autoDownloadMms = false)) }
        phone.telephony.start()
        receive("Dinner?")
        runBlocking { phone.announce(Centre.announcement(from = RAVI)) }
        assertEquals(2, phone.shown.size)
        settings { it.copy(notifications = it.notifications.copy(lockScreen = LockScreenText.HIDE_ALL)) }
        eventually("both hidden") { phone.shown.count { it.notification.visibility == Notification.VISIBILITY_SECRET } == 2 }
    }

    @Test fun `hide all covers a previewless send failure and the reminder of a locked chat`() {
        settings { it.copy(notifications = it.notifications.copy(preview = false, lockScreen = LockScreenText.ALL)) }
        locks(setOf(LockScope.CHOSEN_CHATS), ASHA)
        phone.telephony.start()
        remind(Reminder(ReminderId("r"), ReminderKind.DOCTOR, "Clinic", null, sourceMessageId = source(ASHA, "Monday")))
        runBlocking {
            phone.telephony.outbox.submit(Outgoing(listOf(RAVI), "Dinner", 1, conversationId = ports.person(RAVI).id))
            phone.radio.sent.single().let { phone.telephony.outbox.onSmsSent(it.id, it.position, 0, it.attempt, Activity.RESULT_CANCELED) }
        }
        assertEquals(2, phone.shown.size)
        settings { it.copy(notifications = it.notifications.copy(lockScreen = LockScreenText.HIDE_ALL)) }
        eventually("both names hidden") { phone.shown.count { it.notification.visibility == Notification.VISIBILITY_SECRET } == 2 }
    }

    @Test fun `codes are hidden later - what holds one leaves the lock screen, the rest stays`() {
        settings { it.copy(notifications = it.notifications.copy(lockScreen = LockScreenText.ALL)) }
        phone.telephony.start()
        receive("Rs 459: your code is 482916", "JD-SWIGGY-T")
        receive("Dinner at 8?")
        // What a person writes is not read for codes.
        receive("The login PIN is 48-29-16", RAVI)
        remind(Reminder(ReminderId("r"), ReminderKind.OWN, "Sign in", null, note = "OTP 48-29-16"))
        phone.time += minute
        val item = runBlocking { phone.telephony.outbox.submit(Outgoing(listOf(ASHA), "OTP 48-29-16", 1, conversationId = ports.person(ASHA).id)) }
        runBlocking { phone.radio.sent.last().let { phone.telephony.outbox.onSmsSent(it.id, it.position, 0, it.attempt, Activity.RESULT_CANCELED) } }
        fun secret() = phone.shown.filter { it.notification.visibility == Notification.VISIBILITY_SECRET }.map { it.tag }.toSet()
        assertEquals(emptySet(), secret())
        val before = phone.shown.associate { it.tag to it.notification.readable() }
        assertEquals(5, before.size)
        settings { it.copy(notifications = it.notifications.copy(lockScreen = LockScreenText.HIDE_CODES)) }
        val open = phone.shown.single { "Dinner" in it.notification.readable() }.tag
        eventually("secret") { secret() == before.keys - open }
        assertTrue("failed:${item.id}" in secret())
        assertEquals(before, phone.shown.associate { it.tag to it.notification.readable() }, "the unlocked phone still shows them")
    }

    @Test fun `an answer with a code leaves the lock screen, at once or when codes are hidden later`() {
        phone.telephony.start()
        for (later in listOf(false, true)) {
            settings { it.copy(notifications = it.notifications.copy(lockScreen = if (later) LockScreenText.ALL else LockScreenText.HIDE_CODES)) }
            receive("What was it? $later")
            assertEquals(Notification.VISIBILITY_PRIVATE, only.visibility)
            reply("OTP 48-29-16")
            eventually("shown") { "48-29-16" in only.readable() }
            if (later) {
                assertEquals(Notification.VISIBILITY_PRIVATE, only.visibility)
                settings { it.copy(notifications = it.notifications.copy(lockScreen = LockScreenText.HIDE_CODES)) }
            }
            eventually("secret") { only.visibility == Notification.VISIBILITY_SECRET }
            app.getSystemService(NotificationManager::class.java).cancelAll()
        }
    }

    @Test fun `a code beside an amount is still a code`() {
        settings { it.copy(notifications = it.notifications.copy(lockScreen = LockScreenText.HIDE_CODES)) }
        for ((title, note) in listOf("OTP 482916" to "CAD 48.20", "OTP 482916 CAD 48.20" to null, "482916" to "CAD 48.20", "OTP" to "48-29-16", "OTP" to "A7B2C9")) {
            remind(Reminder(ReminderId("r"), ReminderKind.OWN, title, null, note = note))
            assertEquals(Notification.VISIBILITY_SECRET, only.visibility, title)
        }
        remind(Reminder(ReminderId("r"), ReminderKind.OWN, "Pay Ravi", null, note = "CAD 4829.20"))
        assertTrue(only.visibility != Notification.VISIBILITY_SECRET, "an amount is no code")
        remind(Reminder(ReminderId("r"), ReminderKind.OWN, "Renew password", null, note = "Pay CAD 4829"))
        assertTrue(only.visibility != Notification.VISIBILITY_SECRET, "also beside a word for a code")
    }

    @Test fun `other currencies are amounts too`() {
        hideAmounts()
        for (title in listOf("Pay CAD 48.20", "Due JPY 1250", "¥1250 to Ravi", "48 AUD for Ravi", "SGD 20", "Pay KWD 1.250", "Due 1250 CHF")) {
            remind(Reminder(ReminderId("r"), ReminderKind.OWN, title, null))
            assertFalse(Regex("[0-9]{2}\\b(?!:)").containsMatchIn(only.title()!!), only.title())
        }
    }

    @Test fun `a chat is locked - only that chat is covered`() {
        phone.telephony.start(); fill()
        locks(setOf(LockScope.CHOSEN_CHATS), ASHA)
        eventually("covered") { !Regex("Dinner|mat").containsMatchIn(text()) }
        assertTrue("Hello Ravi" in text() && "482 916" in text() && "₹699" in text())
        assertEquals(7, phone.shown.size)
    }

    @Test fun `a lock is switched on while the phone is locked - nothing comes back after the unlock`() {
        phone.telephony.start()
        settings { it.copy(notifications = it.notifications.copy(lockScreen = LockScreenText.HIDE_ALL)) }
        keyguard(true)
        receive("Dinner at 8?")
        locks(setOf(LockScope.WHOLE_APP))
        Thread.sleep(200)
        unlockPhone(); Thread.sleep(200)
        assertFalse("Dinner" in text(), text())
    }

    @Test fun `opening a part in the app does not open its notifications`() {
        phone.telephony.start()
        locks(allParts.toSet(), ASHA)
        receive("Dinner at 8?"); receive("Rs 459 debited", "JD-HDFCBK-T")
        ports.lock.unlock()
        Thread.sleep(150)
        receive("Or 9?")
        assertFalse(Regex("Dinner|459|Or 9").containsMatchIn(text()), text())
    }

    @Test fun `the settings do not come - nobody knows what is locked`() {
        ports.settingsLate = true
        receive("Rs 459: your code is 482916", "JD-SWIGGY-T")
        remind(Reminder(ReminderId("r"), ReminderKind.BILL, "Rent", null, amount = Money(69_900)))
        assertFalse(Regex("459|482|Rent|699").containsMatchIn(text()), text())
    }
}
