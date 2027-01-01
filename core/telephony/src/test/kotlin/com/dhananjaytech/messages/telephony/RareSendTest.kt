package com.dhananjaytech.messages.telephony

import android.app.Activity
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.telephony.Phone.Companion.ASHA
import com.dhananjaytech.messages.telephony.Phone.Companion.RAVI
import com.dhananjaytech.messages.telephony.send.Outgoing
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** A message is there once and says at some time what became of it, also after a kill and in the stores of some phone makers. */
@RunWith(RobolectricTestRunner::class)
class RareSendTest {
    private val phone = Phone()
    private val outbox get() = phone.telephony.outbox
    private val radio get() = phone.radio
    private val store get() = phone.store
    private val minute = 60_000L

    @After fun stop() = phone.stop()

    private fun outgoing(body: String = "On my way", vararg to: String = arrayOf(ASHA)) = Outgoing(to.toList(), body, 1, phone.ports.person(to[0]).id, asMms = false)
    private fun send(body: String = "On my way") = runBlocking { outbox.submit(outgoing(body)) }
    private fun answer(sent: FakeRadio.Sent) = runBlocking { outbox.onSmsSent(sent.id, sent.position, 0, sent.attempt, Activity.RESULT_OK) }
    private fun types() = store.rows("sms").map { it["type"] }

    /** Killed after Android stored the row and before our note of its number. [change] = what this phone's store does to a row. */
    private fun killedAfterTheInsert(change: String, vararg to: String = arrayOf(ASHA)) {
        phone.time += 123
        store.after = { if (it == "insert sms") { store.change("UPDATE sms SET $change WHERE _id=(SELECT MAX(_id) FROM sms)"); phone.kill() } }
        phone.launch { outbox.submit(outgoing(to = to)) }
        phone.awaitKill()
        store.after = { if (it == "insert sms") store.change("UPDATE sms SET $change WHERE _id=(SELECT MAX(_id) FROM sms)") }
        phone.time += 2_000
        phone.start()
        runBlocking { outbox.tick(); outbox.tick() }
        assertEquals(to.size, radio.sent.size, change)
        radio.sent.forEach(::answer)
        assertEquals("2", types().single(), change)
        assertEquals(DeliveryState.SENT, outbox.item(1)!!.state)
    }

    @Test fun `killed after the insert in a store that keeps whole seconds - one row, sent once`() = killedAfterTheInsert("date=date/1000*1000")

    @Test fun `killed after the insert in a store that rounds up`() = killedAfterTheInsert("date=date/1000*1000+1000")

    @Test fun `killed after the insert in a store that writes the number in another way`() = killedAfterTheInsert("address='+91 90000 00001'")

    @Test fun `killed after the insert of a text to two people`() = killedAfterTheInsert("date=date/1000*1000, address='+91 90000 00001;090000 00002'", ASHA, RAVI)

    @Test fun `the same words twice in one second - the second one does not take the row of the first`() {
        phone.time = phone.time / 1000 * 1000
        store.after = { if (it == "insert sms") store.change("UPDATE sms SET date=date/1000*1000") }
        val first = send("OK")
        phone.time += 200
        val second = send("OK")
        assertNotEquals(first.storeId, second.storeId)
        assertEquals(listOf("4", "4"), types())
        radio.sent.forEach(::answer)
        assertEquals(listOf("2", "2"), types())
    }

    @Test fun `the row has the number of an older message of ours that was deleted - it is still found again`() {
        val old = send("OK")
        answer(radio.sent.single())
        store.change("DELETE FROM sms")
        store.change("UPDATE sqlite_sequence SET seq=${old.storeId!! - 1} WHERE name='sms'")
        phone.time += minute
        store.after = { if (it == "insert sms") phone.kill() }
        phone.launch { outbox.submit(outgoing("OK")) }
        phone.awaitKill()
        store.after = {}
        phone.start()
        runBlocking { outbox.tick() }
        assertEquals(2, radio.sent.size)
        assertEquals(1, store.rows("sms").size)
    }

    // ---- "Sending" for ever

    private fun row(body: String, type: Int, at: Long = phone.time, to: String = ASHA) =
        store.change("INSERT INTO sms(address, body, date, type, read, sub_id) VALUES('$to', '$body', $at, $type, 1, 1)")

    @Test fun `a row that nobody sends becomes Not sent after an hour, and Try again works`() {
        row("left behind", 4); row("queued", 6); row("planned", 6, at = phone.time + 30 * 60 * minute); row("came", 1); row("went", 2)
        phone.time += 50 * minute
        runBlocking { outbox.tick() }
        assertEquals(listOf<String?>("4", "6", "6", "1", "2"), types(), "it can still be on its way")
        phone.time += 11 * minute
        runBlocking { outbox.tick() }
        assertEquals(listOf<String?>("5", "5", "6", "1", "2"), types())
        assertEquals(0, radio.sent.size, "nothing goes out by itself")
        assertEquals(listOf(1L, 2L), phone.ports.changes.map { it.first.id }.sorted(), "the index hears of it")
        runBlocking { phone.telephony.composer!!.retry(phone.ports.messageId(StoredRef(Store.SMS, 1))) }
        assertEquals("left behind", radio.sent.single().parts.single())
        // Old, and on its way now: it is ours.
        runBlocking { outbox.tick() }
        assertEquals("4", types().first())
        answer(radio.sent.single())
        assertEquals("2", types().first())
    }

    @Test fun `the second copy of a message that went out does not say Not sent`() {
        phone.time += 123
        val item = send()
        answer(radio.sent.single())
        row("On my way", 4, at = item.createdAt)
        phone.time += 61 * minute
        runBlocking { outbox.tick() }
        assertEquals(listOf<String?>("2", "2"), types())
    }

    @Test fun `the same words beside a message that went out, and nothing proves that it is the same one - it says Not sent`() {
        phone.time += 123
        val item = send()
        answer(radio.sent.single())
        row("On my way", 4, at = item.createdAt + 200)
        // A store that rounds: a whole second is the time of many messages.
        phone.time += minute - phone.time % 1000
        val second = send("OK")
        answer(radio.sent.last())
        row("OK", 4, at = second.createdAt)
        phone.time += 61 * minute
        runBlocking { outbox.tick() }
        assertEquals(listOf<String?>("2", "5", "2", "5"), types())
        assertEquals(2, radio.sent.size)
    }

    @Test fun `the same words twice from another app, and one of them never went out - it does not say Sent`() {
        row("OK", 2); row("OK", 4, at = phone.time + 200)
        phone.time += 61 * minute
        runBlocking { outbox.tick() }
        assertEquals(listOf<String?>("2", "5"), types())
        assertEquals(0, radio.sent.size)
    }

    @Test fun `a picture message that nobody sends becomes Not sent after an hour`() {
        store.change("INSERT INTO mms(date, msg_box, m_type, read) VALUES(${phone.time / 1000}, 4, 128, 1)")
        store.change("INSERT INTO mms(date, msg_box, m_type, read) VALUES(${phone.time / 1000}, 1, 132, 1)")
        phone.time += 50 * minute
        runBlocking { outbox.tick() }
        assertEquals(listOf<String?>("4", "1"), store.rows("mms").map { it["msg_box"] })
        phone.time += 11 * minute
        runBlocking { outbox.tick() }
        assertEquals(listOf<String?>("5", "1"), store.rows("mms").map { it["msg_box"] })
    }
}
