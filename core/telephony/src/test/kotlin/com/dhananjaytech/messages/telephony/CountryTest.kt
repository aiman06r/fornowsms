package com.dhananjaytech.messages.telephony

import android.app.Activity
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.CountryNeededException
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.SendRequest
import com.dhananjaytech.messages.model.SimChoice
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.SimRule
import com.dhananjaytech.messages.model.SimSettings
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.ChatOverrides
import com.dhananjaytech.messages.telephony.Phone.Companion.ASHA
import com.dhananjaytech.messages.telephony.mms.PduPart
import com.dhananjaytech.messages.telephony.store.SmsStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** A phone with SIMs of two countries, and two people in two countries whose numbers end alike. */
@RunWith(RobolectricTestRunner::class)
class CountryTest {
    private val phone = Phone()
    private val radio get() = phone.radio
    private val ports get() = phone.ports
    private val composer get() = phone.telephony.composer!!
    /** The same last ten digits as [ASHA]. */
    private val stranger = "+989000000001"

    init {
        phone.simFrom(1, "in")
        phone.simFrom(2, "us")
        // The chats of the app are filed for India.
        ports.filed = { chat -> chat.participants.map { it.address }.map(::filed) }
    }

    private fun filed(number: String) = number.filter(Char::isDigit).let { if (number.startsWith('+')) "+$it" else if (it.length < 9) it else "+91" + it.takeLast(10) }

    @After fun stop() = phone.stop()

    private fun send(chat: Conversation, sim: Int, to: List<String> = emptyList()) = runBlocking { composer.send(SendRequest(chat.id, "On my way", SimId(sim), to = to)) }
    private fun sentTo() = radio.sent.map { it.address }
    /** An Indian number that could also be one of the United States. */
    private val both = "2025550123"

    @Test fun `an old chat without a country goes out over a foreign SIM with its country`() {
        send(ports.person("90000 00091"), 2)
        assertEquals(listOf("+919000000091"), sentTo())
        assertEquals("+919000000091", phone.store.rows("sms").single()["address"])
    }

    @Test fun `over the SIM of its own country the number stays as it is`() {
        send(ports.person("90000 00091"), 1)
        assertEquals(listOf("90000 00091"), sentTo())
    }

    @Test fun `each one of several people gets the right number`() {
        send(ports.group("90000 00091", "+12025550199"), 2)
        assertEquals(listOf("+919000000091", "+12025550199"), sentTo())
    }

    @Test fun `two people of a group end alike and one is written without a country`() {
        val group = ports.group("90000 00001", stranger)
        send(group, 2, to = listOf("+91 90000 00001", "+98 90000 00001"))
        assertEquals(listOf(ASHA, stranger), sentTo())
        // Also in the chat itself, where nobody writes the numbers: the other one has its country.
        phone.time += 60_000
        send(group, 2)
        assertEquals(listOf(ASHA, stranger, ASHA, stranger), sentTo())
        phone.time += 60_000
        send(group, 1)
        assertEquals(listOf("90000 00001", stranger), sentTo().drop(4))
    }

    @Test fun `a group that does not say who is who sends nothing`() {
        // Three were filed, and only one of them is written with its country.
        ports.filed = { listOf(ASHA, stranger, "+929000000001") }
        val group = ports.group("90000 00001", stranger)
        for (to in listOf(emptyList(), listOf("90000 00001", stranger))) assertFailsWith<CountryNeededException> { send(group, 2, to) }
        assertTrue(sentTo().isEmpty())
        send(group, 2, to = listOf(ASHA, stranger))
        assertEquals(listOf(ASHA, stranger), sentTo())
    }

    @Test fun `a message to a group proves the number of nobody but the one it names`() {
        val american = "+12025550123"
        val indian = "+912025550123"
        ports.filed = { listOf(american, indian) }
        val group = ports.group(american, both)
        // What the last message says: sent to the group over this SIM, or the American wrote to this SIM.
        for (last in listOf(Message(MessageId("SMS:7"), group.id, american, "Hello", phone.time, outgoing = true, simId = SimId(2)), Message(MessageId("SMS:8"), group.id, both, "Hello", phone.time, simId = SimId(2)))) {
            ports.chats.value += group.id to group.copy(last = last)
            assertFailsWith<CountryNeededException> { send(group, 2) }
            assertTrue(sentTo().isEmpty())
        }
        send(group, 2, to = listOf(american, indian))
        assertEquals(listOf(american, indian), sentTo())
    }

    @Test fun `a number that fits both countries is not guessed`() {
        assertFailsWith<CountryNeededException> { send(ports.person(both), 2) }
        assertTrue(sentTo().isEmpty())
        assertTrue(phone.store.rows("sms").isEmpty())
    }

    @Test fun `a number that fits both countries - what the user wrote decides`() {
        send(ports.person(both), 2, to = listOf("+91 20255 50123"))
        assertEquals(listOf("+912025550123"), sentTo())
    }

    @Test fun `a number that fits both countries - a sender with its country decides`() {
        val chat = ports.person(both).copy(senderIds = listOf(both, "+912025550123"))
        ports.chats.value += chat.id to chat
        send(chat, 2)
        assertEquals(listOf("+912025550123"), sentTo())
    }

    @Test fun `a number that fits both countries - a chat that runs on this SIM goes on`() {
        ports.sort(com.dhananjaytech.messages.model.MessageId("SMS:7"), both, "Hello", phone.time, 2)
        send(ports.chats.value.values.single(), 2)
        assertEquals(listOf(both), sentTo())
    }

    @Test fun `an answer to a call gets the country too`() {
        runBlocking { phone.telephony.respond(listOf("90000 00091"), "Later", 2) }
        assertEquals(listOf("+919000000091"), sentTo())
    }

    @Test fun `an answer to a call goes to the caller and not to a person of another country with the same digits`() {
        val indian = ports.person("+912025550123").copy(senderIds = listOf(both, "+912025550123"))
        ports.chats.value += indian.id to indian
        ports.files = { people -> indian.takeIf { people.singleOrNull()?.let(::filed) == "+912025550123" } }
        // The phone files a number for India, and the call came from the United States.
        runBlocking { phone.telephony.respond(listOf(both), "Later", 2) }
        assertEquals(listOf("+12025550123"), sentTo())
        runBlocking { phone.telephony.respond(listOf(both), "Later", 1) }
        assertEquals(listOf("+12025550123", "+912025550123"), sentTo())
    }

    @Test fun `an answer to a call on a SIM without a country never gets the country of the other SIM`() {
        phone.simFrom(2, "")
        val chat = ports.person(both)
        ports.files = { chat }
        runBlocking { phone.telephony.respond(listOf(both), "Later", 2) }
        assertEquals(listOf(2 to both), radio.sent.map { it.sub to it.address })
        // This chat answers with the other SIM, and there the same number is somebody else.
        ports.settingsState.value = AppSettings(chats = mapOf(chat.id to ChatOverrides(simId = SimId(1))))
        runBlocking { phone.telephony.respond(listOf(both), "Later", 2) }
        runBlocking { phone.telephony.respond(listOf(both), "Later", null) }
        assertEquals(1, radio.sent.size)
        eventually("the user hears of it") { phone.shown.isNotEmpty() }
    }

    @Test fun unknownCalledSimIncludesTheNetworkVisitedByEitherSim() = runBlocking {
        phone.simFrom(2, "in")
        val network = phone.app.getSystemService(TelephonyManager::class.java).createForSubscriptionId(2)
        shadowOf(network).setNetworkCountryIso("ru")
        shadowOf(network).setIsNetworkRoaming(true)
        ports.settingsState.value = AppSettings(sims = SimSettings(replyWith = SimChoice(SimRule.FIXED, SimId(1))))
        phone.telephony.respond(listOf("90000 00001"), "Call later", null)
        assertTrue(sentTo().isEmpty(), sentTo().toString())
        assertTrue("Call later" in phone.shown.single().notification.readable())
    }

    @Test fun `an answer to a call on nobody knows which SIM is not guessed`() {
        phone.ports.settingsState.value = AppSettings(sims = SimSettings(replyWith = SimChoice(SimRule.FIXED, SimId(2))))
        runBlocking { phone.telephony.respond(listOf(both), "Later", null) }
        assertTrue(sentTo().isEmpty())
        eventually("the user hears of it") { phone.shown.isNotEmpty() }
    }

    @Test fun `a number that the user typed never becomes that of a person of another country`() {
        val indian = ports.person("+912025550123")
        assertFailsWith<CountryNeededException> { send(indian, 2, to = listOf("202 555 0123")) }
        val old = ports.person(both).copy(senderIds = listOf(both, "+912025550123"))
        ports.chats.value += old.id to old
        assertFailsWith<CountryNeededException> { send(old, 2, to = listOf(both)) }
        assertTrue(sentTo().isEmpty())
        send(indian, 1, to = listOf("202 555 0123"))
        assertEquals(listOf("+912025550123"), sentTo())
    }

    @Test fun `the one who wrote to this SIM gets the reply, also in the chat of a person of another country`() {
        ports.change = { it.copy(senderIds = listOf(both, "+912025550123")) }
        ports.sort(com.dhananjaytech.messages.model.MessageId("SMS:7"), both, "Hello", phone.time, 2)
        send(ports.chats.value.values.single(), 2)
        assertEquals(listOf(both), sentTo())
    }

    @Test fun `a short number in a group stays, also when another number of the group ends like it`() {
        val group = ports.group("900 0091", "+91 98765 00091")
        for (sim in 1..2) { send(group, sim); phone.time += 60_000 }
        assertEquals(List(2) { listOf("900 0091", "+91 98765 00091") }.flatten(), sentTo())
    }

    @Test fun `a sent message is not Sending for ever when its SIM is gone and the other one is from another country`() {
        phone.store.after = { if (it == "insert sms") phone.store.change("UPDATE sms SET address='$ASHA'") }
        send(ports.person("90000 00001"), 1)
        phone.simFrom(1, "")
        phone.sims(2 to "Jio")
        shadowOf(phone.app.getSystemService(TelephonyManager::class.java)).setSimCountryIso("us")
        // Also when the app was closed since.
        phone.start()
        val sent = radio.sent.single()
        runBlocking { phone.telephony.outbox.onSmsSent(sent.id, sent.position, 0, sent.attempt, Activity.RESULT_OK) }
        assertEquals("2", phone.store.rows("sms").single()["type"])
    }

    @Test fun `Try again never goes to a person of another country whose row has the number now`() {
        send(ports.person("90000 00001"), 1)
        val first = radio.sent.single()
        runBlocking { phone.telephony.outbox.onSmsSent(first.id, first.position, 0, first.attempt, SmsManager.RESULT_ERROR_GENERIC_FAILURE) }
        assertEquals("5", phone.store.rows("sms").single()["type"])
        phone.store.change("UPDATE sms SET address='$stranger'")
        runBlocking { composer.retry(ports.messageId(StoredRef(Store.SMS, 1))) }
        assertEquals(listOf("90000 00001"), sentTo())
    }

    @Test fun `a member of a group whose number ends like mine is not left out`() {
        phone.simFrom(1, "in", number = "90000 00001")
        runBlocking { phone.announce(Centre.announcement()) }
        val job = radio.downloads.last()
        val text = PduPart("text/plain", "Who comes?".toByteArray(), 106, contentId = "t", contentLocation = "t.txt")
        phone.app.contentResolver.openOutputStream(job.into)!!.use { it.write(Centre.message(phone.time, from = Phone.RAVI, to = listOf(ASHA, stranger), parts = listOf(text))) }
        runBlocking { phone.telephony.mmsInbound.onDownloaded(job.entry, job.attempt, Activity.RESULT_OK) }
        val threads = SmsStore(phone.app)
        assertEquals(threads.threadId(setOf(Phone.RAVI, stranger)).toString(), phone.store.rows("mms").single()["thread_id"])
    }
}
