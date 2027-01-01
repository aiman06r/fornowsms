package com.dhananjaytech.messages.telephony

import android.app.Notification
import android.app.NotificationManager
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.ChatOverrides
import com.dhananjaytech.messages.model.settings.NotifyMode
import com.dhananjaytech.messages.telephony.Phone.Companion.ASHA
import com.dhananjaytech.messages.telephony.Phone.Companion.RAVI
import com.dhananjaytech.messages.telephony.notify.ChannelKey
import com.dhananjaytech.messages.telephony.notify.Channels
import com.dhananjaytech.messages.telephony.send.Outgoing
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The choices for one chat (sheet "Notifications and SIM", and Mute): notifications and answers from them obey each one. */
@RunWith(RobolectricTestRunner::class)
class ChoicesTest {
    private val phone = Phone()
    private val ports get() = phone.ports
    private val manager = phone.app.getSystemService(NotificationManager::class.java)
    private val minute = 60_000L
    private val bell = "content://media/bell"
    private val shop = "AD-SHOPPY-P"
    private val only get() = checkNotNull(phone.shown.singleOrNull()) { "not one notification: " + phone.shown.map { it.tag to it.notification.title() } }.notification

    @After fun stop() = phone.stop()

    private fun settings(change: (AppSettings) -> AppSettings) { ports.settingsState.value = change(ports.settingsState.value) }
    private fun chat(number: String, own: ChatOverrides?) = ports.person(number).id.let { id -> settings { it.copy(chats = if (own == null) it.chats - id else it.chats + (id to own)) } }
    private fun receive(body: String, from: String = ASHA, sub: Int = 1, flash: Boolean = false) { phone.time += minute; runBlocking { phone.deliver(phone.sms(body, from, sub = sub, flash = flash)) } }
    private val Notification.channel get() = manager.getNotificationChannel(channelId)
    private fun Notification.rings() = !isSilent() && channel.importance >= NotificationManager.IMPORTANCE_DEFAULT
    private fun reply(text: String, notification: Notification = only) {
        val action = notification.actions.first { it.title.toString() == "Reply" }
        val intent = Intent(shadowOf(action.actionIntent).savedIntent)
        RemoteInput.addResultsToIntent(action.remoteInputs, intent, Bundle().apply { putCharSequence(action.remoteInputs[0].resultKey, text) })
        phone.app.sendOrderedBroadcast(intent, null)
        shadowOf(android.os.Looper.getMainLooper()).idle()
    }

    /** The message is shown before it is sorted. */
    private fun unsorted(body: String, from: String = ASHA, flash: Boolean = false, check: () -> Unit) {
        val gate = CompletableDeferred<Unit>()
        ports.sorting = { gate.await() }
        phone.time += minute
        val added = phone.journal.add(phone.sms(body, from, flash = flash))
        phone.launch { phone.telephony.inbound.receive(added) }
        eventually("shown") { phone.shown.isNotEmpty() }
        check()
        gate.complete(Unit)
        eventually("finished") { phone.journal.open().isEmpty() }
    }

    // ---- Sound

    @Test fun `an own sound is heard - also when the tab is silent or off`() {
        for ((category, mode) in listOf(CategoryId.OFFERS to NotifyMode.SILENT, CategoryId.OFFERS to NotifyMode.NONE, CategoryId.OFFERS to NotifyMode.SOUND)) {
            manager.cancelAll()
            settings { it.copy(notifications = it.notifications.copy(categories = mapOf(category to mode))) }
            chat(shop, ChatOverrides(sound = bell))
            receive("Big sale", from = shop)
            assertTrue(only.rings(), "$mode")
            assertEquals(bell, only.channel.sound.toString(), "$mode")
        }
    }

    @Test fun `an own sound is the one that is heard before the sorting too, and only once`() {
        chat(ASHA, ChatOverrides(sound = bell))
        unsorted("Dinner at 8?") {
            assertTrue(only.rings())
            assertEquals(bell, only.channel.sound.toString())
        }
        assertFalse(only.rings(), "not a second time")
        assertEquals(bell, only.channel.sound.toString())
    }

    @Test fun `a picture that waits for a tap has the own sound`() {
        settings { it.copy(sending = it.sending.copy(autoDownloadMms = false)) }
        chat(ASHA, ChatOverrides(sound = bell))
        // It is posted two times, and the second one is always silent.
        val first = mutableListOf<Pair<Boolean, String>>()
        ports.knows = { address -> if (phone.shown.isNotEmpty()) first += only.rings() to only.channel.sound.toString(); ports.chats.value.values.firstOrNull { it.participants.singleOrNull()?.address == address } }
        runBlocking { phone.announce(Centre.announcement()) }
        assertEquals(listOf(true to bell), first)
        assertEquals(bell, only.channel.sound.toString())
    }

    @Test fun `the choice is taken back - the tab counts again`() {
        chat(ASHA, ChatOverrides(sound = bell)); receive("One")
        chat(ASHA, null); receive("Two")
        assertEquals("category:personal:sound", only.channelId)
    }

    @Test fun `Health and Food are as quiet as Transactions`() {
        settings { it.copy(notifications = it.notifications.copy(categories = mapOf(CategoryId.MONEY to NotifyMode.SILENT))) }
        ports.change = { it.copy(category = CategoryId.FOOD) }
        receive("Rs 250 paid", from = shop)
        assertEquals("category:spend-food:silent", only.channelId)
        assertFalse(only.rings())
    }

    @Test fun `what the user set for Transactions in Android counts for Health and Food too`() {
        val channels = Channels(phone.app)
        val money = manager.getNotificationChannel(channels.ensure(ChannelKey.OfCategory(CategoryId.MONEY, NotifyMode.SOUND), "Transactions", true))
        money.importance = NotificationManager.IMPORTANCE_LOW
        money.setSound(null, null)
        val health = manager.getNotificationChannel(channels.ensure(ChannelKey.OfCategory(CategoryId.HEALTH, NotifyMode.SOUND), "Health", true))
        assertEquals(NotificationManager.IMPORTANCE_LOW, health.importance)
        assertEquals(null, health.sound)
        val travel = manager.getNotificationChannel(channels.ensure(ChannelKey.OfCategory(CategoryId.TRAVEL, NotifyMode.SOUND), "Travel", true))
        assertEquals(NotificationManager.IMPORTANCE_HIGH, travel.importance)
    }

    // ---- Mute, silent, off

    @Test fun `a muted chat never makes a sound, whatever else is chosen`() {
        ports.change = { it.copy(muted = true) }
        for (own in listOf(ChatOverrides(), ChatOverrides(sound = bell), ChatOverrides(notify = NotifyMode.SOUND), ChatOverrides(notify = NotifyMode.SOUND, sound = bell))) {
            for (flash in listOf(false, true)) {
                manager.cancelAll()
                chat(ASHA, own)
                receive("Hello", flash = flash)
                assertFalse(only.rings(), "$own, class 0: $flash")
                manager.cancelAll()
                ports.person(ASHA).let { ports.chats.value += it.id to it.copy(muted = true) }
                unsorted("Hello again", flash = flash) { assertFalse(only.rings(), "not sorted, $own, class 0: $flash") }
                ports.sorting = {}
            }
        }
    }

    @Test fun `silent and off count for a message of class 0 too`() {
        chat(ASHA, ChatOverrides(notify = NotifyMode.SILENT))
        receive("Hello", flash = true)
        assertFalse(only.rings())
        manager.cancelAll()
        unsorted("Hello again", flash = true) { assertFalse(only.rings()) }
        ports.sorting = {}
        manager.cancelAll()
        chat(ASHA, ChatOverrides(notify = NotifyMode.NONE))
        receive("Hello", flash = true)
        assertTrue(phone.shown.isEmpty())
        assertEquals(3, phone.store.rows("sms").size, "stored all the same")
    }

    // ---- Hidden text

    private val secret = "Meet at 7 at the lake"
    private fun nothingOf(vararg words: String) { val text = phone.all.joinToString("\n") { it.notification.readable() }; for (word in words) assertFalse(word in text, "\"$word\" is in: $text") }

    @Test fun `hidden text - no kind of notification of this chat shows it, and other chats do`() {
        chat(ASHA, ChatOverrides(hideText = true))
        val kinds = listOf(secret to "lake", "Your code is 482916" to "482916", "bill of 699" to "699", "delivery with 4821" to "4821", "Rs 459 debited" to "459")
        for ((body, word) in kinds) {
            manager.cancelAll()
            receive(body)
            assertTrue(ASHA in only.readable(), body)
            nothingOf(word)
            receive(body, from = RAVI)
            assertTrue(phone.shown.any { word in it.notification.readable() || word.chunked(3).joinToString(" ") in it.notification.readable() }, "the other chat shows $word")
        }
    }

    @Test fun `hidden text - a reminder and Not sent of this chat`() {
        chat(ASHA, ChatOverrides(hideText = true))
        receive(secret)
        val message = ports.indexed.keys.last()
        manager.cancelAll()
        ports.remindersState.value = listOf(
            Reminder(ReminderId("a"), ReminderKind.EVENT, secret, phone.time + 5 * minute, allDay = false, amount = Money(69_900), note = "bring the boat", snoozedUntil = phone.time + minute, sourceMessageId = message),
        )
        runBlocking { phone.telephony.reminders.tick(); phone.time += 2 * minute; phone.telephony.reminders.tick() }
        assertEquals(ASHA, only.title())
        nothingOf("lake", "699", "boat")
        assertEquals(listOf("Done", "Remind me"), only.buttons())

        manager.cancelAll()
        runBlocking {
            val item = phone.telephony.outbox.submit(Outgoing(listOf(ASHA), secret, 1, ports.person(ASHA).id))
            phone.telephony.outbox.onSmsSent(item.id, 0, 0, phone.radio.sent.single().attempt, android.telephony.SmsManager.RESULT_ERROR_NULL_PDU)
        }
        assertTrue(ASHA in only.title()!!)
        nothingOf("lake")
    }

    @Test fun `hidden text is chosen while a notification is on the screen - it is covered without a sound`() {
        phone.telephony.start()
        receive(secret); receive("Bring bread", from = RAVI)
        chat(ASHA, ChatOverrides(hideText = true))
        eventually("covered") { phone.all.none { "lake" in it.notification.readable() } }
        val covered = phone.shown.first { it.notification.title() == ASHA }.notification
        assertTrue(covered.isSilent())
        assertTrue(phone.shown.any { "Bring bread" in it.notification.readable() })
    }

    @Test fun `hidden in the whole app - no chat can open it again`() {
        settings { it.copy(notifications = it.notifications.copy(preview = false)) }
        chat(ASHA, ChatOverrides(hideText = false))
        receive(secret)
        nothingOf("lake")
    }

    @Test fun `hidden text - an answer from the notification is sent and not shown`() {
        chat(ASHA, ChatOverrides(hideText = true))
        receive(secret)
        reply("I bring the boat")
        eventually("sent") { phone.radio.sent.size == 1 }
        eventually("the sign of waiting stops") { only.timeoutAfter > 0 }
        nothingOf("lake", "boat")
    }

    // ---- SIM for answers

    @Test fun `the answer goes out on the SIM of the chat, not on the one of the message`() {
        chat(ASHA, ChatOverrides(simId = SimId(2)))
        receive("Dinner at 8?", sub = 1); receive("Hi", from = RAVI, sub = 1)
        val asha = phone.shown.first { it.notification.title() == ASHA }.notification
        assertEquals("Reply with Jio", asha.actions.first { it.title == "Reply" }.remoteInputs[0].label.toString())
        reply("Yes", asha)
        reply("Hello", phone.shown.first { it.notification.title() == RAVI }.notification)
        eventually("both") { phone.radio.sent.size == 2 }
        assertEquals(mapOf(ASHA to 2, RAVI to 1), phone.radio.sent.associate { it.address to it.sub })
    }

    @Test fun `the SIM is chosen while the notification is on the screen - the answer obeys`() {
        receive("Dinner at 8?", sub = 1)
        chat(ASHA, ChatOverrides(simId = SimId(2)))
        reply("Yes")
        eventually("sent") { phone.radio.sent.size == 1 }
        assertEquals(2, phone.radio.sent.single().sub)
    }

    @Test fun `the SIM of the chat was taken out in the meantime - not sent on the other one`() {
        chat(ASHA, ChatOverrides(simId = SimId(2)))
        receive("Dinner at 8?", sub = 1)
        phone.sims(1 to "Airtel")
        reply("Yes")
        eventually("told") { phone.shown.any { it.tag.startsWith("failed:") } }
        assertTrue(phone.radio.sent.isEmpty())
    }

    @Test fun `an answer to a call - the SIM of the chat comes before the one of the call`() = runBlocking {
        chat(ASHA, ChatOverrides(simId = SimId(2)))
        phone.telephony.respond(listOf(ASHA), "Call you later", sub = 1)
        phone.telephony.respond(listOf(RAVI), "Call you later", sub = 1)
        assertEquals(mapOf(ASHA to 2, RAVI to 1), phone.radio.sent.associate { it.address to it.sub })
        phone.sims(1 to "Airtel", 4 to "Vi")
        phone.telephony.respond(listOf(ASHA), "Later", sub = 4)
        assertEquals(2, phone.radio.sent.size, "the SIM of the chat is gone: not on another one")
        assertEquals(1, phone.shown.size, "the user is told")
    }

    @Test fun `all choices at once`() {
        ports.change = { it.copy(muted = true) }
        chat(ASHA, ChatOverrides(sound = bell, simId = SimId(2), hideText = true))
        receive(secret, sub = 1)
        assertFalse(only.rings())
        nothingOf("lake")
        reply("Boat")
        eventually("sent") { phone.radio.sent.size == 1 }
        assertEquals(2, phone.radio.sent.single().sub)
        eventually("still quiet") { only.timeoutAfter > 0 && !only.rings() }
        nothingOf("lake", "Boat")
    }

}
