package com.dhananjaytech.messages.telephony

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.Telephony.Mms
import android.telephony.SmsManager
import com.dhananjaytech.messages.model.Attachment
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.MmsWaiting
import com.dhananjaytech.messages.model.SendRequest
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.TooLargeToSendException
import com.dhananjaytech.messages.telephony.Phone.Companion.ASHA
import com.dhananjaytech.messages.telephony.Phone.Companion.RAVI
import com.dhananjaytech.messages.telephony.alarm.SystemAlarms
import com.dhananjaytech.messages.telephony.db.TelephonyDb
import com.dhananjaytech.messages.telephony.mms.DeliveryInd
import com.dhananjaytech.messages.telephony.mms.MessageType
import com.dhananjaytech.messages.telephony.mms.MmsFiles
import com.dhananjaytech.messages.telephony.mms.MmsInbound
import com.dhananjaytech.messages.telephony.mms.MmsLimits
import com.dhananjaytech.messages.telephony.mms.NotificationInd
import com.dhananjaytech.messages.telephony.mms.PduPart
import com.dhananjaytech.messages.telephony.mms.PduReader
import com.dhananjaytech.messages.telephony.mms.PduWriter
import com.dhananjaytech.messages.telephony.mms.RetrieveConf
import com.dhananjaytech.messages.telephony.mms.SendConf
import com.dhananjaytech.messages.telephony.mms.SendReq
import com.dhananjaytech.messages.telephony.mms.TooLargeException
import com.dhananjaytech.messages.telephony.mms.Writer
import com.dhananjaytech.messages.telephony.mms.smil
import com.dhananjaytech.messages.telephony.receive.ArrivalNotifier
import com.dhananjaytech.messages.telephony.receive.Entry
import com.dhananjaytech.messages.telephony.receive.IncomingKind
import com.dhananjaytech.messages.telephony.receive.Recovery
import com.dhananjaytech.messages.telephony.notify.ButtonPress
import com.dhananjaytech.messages.telephony.receive.Step
import com.dhananjaytech.messages.telephony.send.MmsReport
import com.dhananjaytech.messages.telephony.send.OutboxItem
import com.dhananjaytech.messages.telephony.send.OutboxTable
import com.dhananjaytech.messages.telephony.send.Outgoing
import com.dhananjaytech.messages.telephony.send.ReportStatus
import com.dhananjaytech.messages.telephony.send.Verdict
import com.dhananjaytech.messages.telephony.store.MmsStore
import com.dhananjaytech.messages.telephony.store.StoreException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowTelephony
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.random.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Picture messages. Every format is checked against the MMS code inside Android itself. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MmsTest {
    private val phone = Phone()
    private val radio get() = phone.radio
    private val outbox get() = phone.telephony.outbox
    private val photo by lazy { jpeg(1600, 1200) }

    @After fun stop() = phone.stop()

    private fun jpeg(width: Int, height: Int): ByteArray {
        val random = Random(7)
        val picture = Bitmap.createBitmap(IntArray(width * height) { random.nextInt() or (0xFF shl 24) }, width, height, Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
    }

    private fun attachment(bytes: ByteArray = photo, mime: String = "image/jpeg", name: String = "photo.jpg"): Attachment = phone.picked(bytes, mime, name)

    // ---- What the message centre sends

    private fun announcement(id: String = "T1", from: String = ASHA, subject: String? = "Beach") = Centre.announcement(id, from, subject)

    private fun message(id: String = "M1", from: String = ASHA, to: List<String> = listOf("+919000000010"), text: String = "Look! 🏖️", picture: ByteArray = byteArrayOf(1, 2, 3)) =
        Centre.message(phone.time, id, from, to, listOf(PduPart("image/jpeg", picture, name = "beach.jpg", contentId = "p", contentLocation = "beach.jpg"), PduPart("text/plain", text.toByteArray(), 106, contentId = "t", contentLocation = "t.txt")))

    private fun download(bytes: ByteArray?, code: Int = Activity.RESULT_OK, which: Int = radio.downloads.lastIndex) = runBlocking {
        val job = radio.downloads[which]
        bytes?.let { data -> phone.app.contentResolver.openOutputStream(job.into)!!.use { it.write(data) } }
        phone.telephony.mmsInbound.onDownloaded(job.entry, job.attempt, code)
    }

    private fun mms() = phone.store.rows("mms")
    private fun announce(bytes: ByteArray = announcement()) = runBlocking { phone.announce(bytes) }

    // ---- Format

    private fun android(name: String) = Class.forName("com.google.android.mms.pdu.$name")
    /** Android's own reader. */
    private fun androidRead(bytes: ByteArray): Any? = android("PduParser").getConstructor(ByteArray::class.java, Boolean::class.java).newInstance(bytes, true).let { it.javaClass.getMethod("parse").invoke(it) }
    private fun Any.call(name: String): Any? = javaClass.getMethod(name).invoke(this)
    private fun Any?.words() = this!!.call("getString")

    @Test fun `Android reads what we write`() {
        val picture = byteArrayOf(5, 6, 7)
        val parts = listOf(PduPart("image/jpeg", picture, contentId = "p1", contentLocation = "p1.jpg"), PduPart("text/plain", "नमस्ते".toByteArray(), 106, contentId = "text", contentLocation = "text.txt"))
        val written = PduWriter.write(SendReq("Tx", listOf("+91 90000-00001", "a@b.example"), "Subject ₹", 1_790_000_000, true, listOf(smil(parts)) + parts))
        assertTrue("+919000000001/TYPE=PLMN" in String(written, Charsets.ISO_8859_1))
        val read = androidRead(written)!!
        assertEquals("SendReq", read.javaClass.simpleName)
        assertEquals(listOf("+919000000001", "a@b.example"), (read.call("getTo") as Array<*>).map { it.words() })
        assertEquals("Subject ₹", read.call("getSubject").words())
        assertEquals(128, read.call("getDeliveryReport"))
        val body = read.call("getBody")!!
        assertEquals(3, body.call("getPartsNum"))
        val first = (0..2).map { body.javaClass.getMethod("getPart", Int::class.java).invoke(body, it)!! }
        assertEquals(listOf("application/smil", "image/jpeg", "text/plain"), first.map { String(it.call("getContentType") as ByteArray) })
        assertContentEquals(picture, first[1].call("getData") as ByteArray)
        assertEquals("नमस्ते", String(first[2].call("getData") as ByteArray))
        assertEquals("NotifyRespInd", androidRead(PduWriter.received("Tx"))!!.javaClass.simpleName)
        assertEquals("AcknowledgeInd", androidRead(PduWriter.acknowledged("Tx"))!!.javaClass.simpleName)
    }

    @Test fun `we read what Android writes`() {
        val send = android("SendReq").getConstructor().newInstance()
        val words = android("EncodedStringValue")
        fun value(text: String) = words.getConstructor(String::class.java).newInstance(text)
        send.javaClass.getMethod("addTo", words).invoke(send, value(ASHA))
        send.javaClass.getMethod("setSubject", words).invoke(send, value("Hallo Grüße"))
        val body = android("PduBody").getConstructor().newInstance()
        val part = android("PduPart").getConstructor().newInstance()
        part.javaClass.getMethod("setContentType", ByteArray::class.java).invoke(part, "image/png".toByteArray())
        part.javaClass.getMethod("setContentId", ByteArray::class.java).invoke(part, "x".toByteArray())
        part.javaClass.getMethod("setContentLocation", ByteArray::class.java).invoke(part, "x.png".toByteArray())
        part.javaClass.getMethod("setName", ByteArray::class.java).invoke(part, "x.png".toByteArray())
        part.javaClass.getMethod("setData", ByteArray::class.java).invoke(part, ByteArray(500) { it.toByte() })
        body.javaClass.getMethod("addPart", part.javaClass).invoke(body, part)
        send.javaClass.getMethod("setBody", body.javaClass).invoke(send, body)
        val bytes = android("PduComposer").getConstructor(Context::class.java, android("GenericPdu")).newInstance(phone.app, send).call("make") as ByteArray
        val read = assertIs<SendReq>(PduReader.read(bytes))
        assertEquals(listOf(ASHA), read.to)
        assertEquals("Hallo Grüße", read.subject)
        assertEquals("image/png", read.parts.single().mime)
        assertContentEquals(ByteArray(500) { it.toByte() }, read.parts.single().data)
    }

    @Test fun `the test messages are real ones for Android too`() {
        assertEquals("NotificationInd", androidRead(announcement())!!.javaClass.simpleName)
        assertEquals("RetrieveConf", androidRead(message())!!.javaClass.simpleName)
        val note = assertIs<NotificationInd>(PduReader.read(announcement()))
        assertEquals(listOf(ASHA, "Beach", "http://mms.example/T1", "T1"), listOf(note.from, note.subject, note.contentLocation, note.transactionId))
        assertEquals(259_200L, note.expiry)
        assertTrue(note.expiryIsRelative)
        val full = assertIs<RetrieveConf>(PduReader.read(message()))
        assertEquals("Look! 🏖️", full.parts.last().text)
        assertEquals(3, full.parts.size)
    }

    @Test fun `broken bytes never break the app`() {
        val good = message(picture = ByteArray(200) { it.toByte() })
        val random = Random(1)
        for (cut in good.indices) PduReader.read(good.copyOf(cut))
        repeat(3_000) { PduReader.read(good.copyOf().also { bytes -> repeat(4) { bytes[random.nextInt(bytes.size)] = random.nextInt().toByte() } }) }
        repeat(2_000) { PduReader.read(random.nextBytes(random.nextInt(80))) }
        assertNull(PduReader.read(ByteArray(0)))
    }

    // ---- Receive

    @Test fun `announced, downloaded, shown, answered`() {
        announce()
        assertEquals("130", mms().single()["m_type"])
        assertEquals("http://mms.example/T1", radio.downloads.single().url)
        assertEquals(1, phone.shown.size, "told at the announcement")

        download(message())
        val row = mms().single()
        assertEquals(listOf("132", "M1", "1", "0"), listOf(row["m_type"], row["m_id"], row["msg_box"], row["read"]))
        assertEquals(listOf("application/smil", "image/jpeg", "text/plain"), phone.store.rows("part").map { it["ct"] })
        assertEquals("Look! 🏖️", phone.store.rows("part").last()["text"])
        assertContentEquals(byteArrayOf(1, 2, 3), phone.store.partFile(2).readBytes())
        assertEquals(ASHA, phone.store.rows("addr", "type=137").single()["address"])
        assertEquals(listOf("Look! 🏖️"), phone.shown.single().notification.lines())
        assertEquals("NotifyRespInd", androidRead(radio.answers.single())!!.javaClass.simpleName)
        assertTrue(phone.journal.open().isEmpty())
        assertTrue(File(phone.app.filesDir, "mms").listFiles()!!.none { it.name.startsWith("in-") }, "no file stays behind")
    }

    @Test fun `a group message stands in the chat of the whole group`() {
        announce()
        download(message(to = listOf("+919000000010", RAVI)))
        val thread = mms().single()["thread_id"]
        assertEquals(thread, phone.telephony.run { com.dhananjaytech.messages.telephony.store.SmsStore(phone.app).threadId(setOf(ASHA, RAVI, "+919000000010")) }.toString())
    }

    @Test fun `announced two times is one message`() {
        announce(); announce()
        assertEquals(1, mms().size)
        download(message())
        announce()
        assertEquals(1, mms().size)
        assertEquals(1, radio.downloads.size)
    }

    @Test fun `the same message under a second announcement is one message`() {
        announce()
        announce(announcement("T2"))
        assertEquals(2, radio.downloads.size)
        download(message(), which = 0)
        download(message(), which = 1)
        assertEquals(1, mms().size)
        assertEquals(listOf("Look! 🏖️"), phone.shown.single().notification.lines())
        assertTrue(phone.journal.open().isEmpty())
    }

    @Test fun `the download fails - tried again, then it waits for the user`() {
        announce()
        repeat(4) { round ->
            assertEquals(round + 1, radio.downloads.size)
            download(null, SmsManager.MMS_ERROR_NO_DATA_NETWORK)
            phone.time += 11 * 60_000
            runBlocking { phone.telephony.resume() }
        }
        assertEquals(4, radio.downloads.size)
        assertEquals("130", mms().single()["m_type"], "the waiting message stays in the chat")
        assertEquals(listOf(false, true), phone.telephony.waitingMms.value.values.single().run { listOf(downloading, failed) })
        assertEquals(listOf("Download"), phone.shown.single().notification.buttons())

        runBlocking { phone.telephony.download(StoredRef(Store.MMS, 1)) }
        download(message())
        assertEquals("132", mms().single()["m_type"])
        assertEquals(listOf("Look! 🏖️"), phone.shown.single().notification.lines())
        assertEquals(listOf("NotifyRespInd", "AcknowledgeInd"), radio.answers.map { androidRead(it)!!.javaClass.simpleName }, "later, and then: I have it")
    }

    @Test fun `a picture that Android did not take stays with us until the role is back`() {
        announce()
        ShadowTelephony.ShadowSms.setDefaultSmsPackage("com.example.other")
        download(message())
        assertTrue(radio.answers.isEmpty(), "the message centre must keep it")
        assertEquals("130", mms().single()["m_type"])
        ShadowTelephony.ShadowSms.setDefaultSmsPackage(phone.app.packageName)
        phone.time += 11 * 60_000
        runBlocking { phone.telephony.resume() }
        assertEquals("132", mms().single()["m_type"])
        assertEquals(1, radio.downloads.size, "from the file, not again from the network")
    }

    @Test fun `without the role nothing is read and nothing is fetched`() {
        phone.ports.settingsState.value = phone.ports.settingsState.value.let { it.copy(sending = it.sending.copy(autoDownloadMms = false)) }
        announce()
        val ref = StoredRef(Store.MMS, 1)
        val store = MmsStore(phone.app)
        assertNotNull(store.waiting(1))
        ShadowTelephony.ShadowSms.setDefaultSmsPackage("com.example.other")
        assertFailsWith<StoreException> { store.waiting(1) }
        assertFailsWith<StoreException> { store.hasGroupMms(setOf(ASHA, RAVI)) }
        runBlocking { phone.telephony.download(ref) }
        assertTrue(radio.downloads.isEmpty())
        ShadowTelephony.ShadowSms.setDefaultSmsPackage(phone.app.packageName)
        runBlocking { phone.telephony.download(ref) }
        assertEquals(1, radio.downloads.size)
    }

    @Test fun `automatic download is off - it waits for the tap, and the chat sees each step`() {
        phone.ports.settingsState.value = phone.ports.settingsState.value.let { it.copy(sending = it.sending.copy(autoDownloadMms = false)) }
        announce()
        assertTrue(radio.downloads.isEmpty())
        val ref = StoredRef(Store.MMS, 1)
        assertEquals(mapOf(ref to MmsWaiting(120_000, phone.time + 259_200_000)), phone.telephony.waitingMms.value)
        assertEquals(listOf("Download"), phone.shown.single().notification.buttons())
        phone.start()
        phone.telephony.start()
        eventually("known after a restart") { ref in phone.telephony.waitingMms.value }

        assertTrue(runBlocking { phone.telephony.download(ref) })
        assertTrue(phone.telephony.waitingMms.value.getValue(ref).downloading)
        assertTrue(runBlocking { phone.telephony.download(ref) }, "a second tap")
        assertEquals(1, radio.downloads.size)
        download(message())
        assertTrue(phone.telephony.waitingMms.value.isEmpty())
        assertEquals(3, phone.store.rows("part").size)
        assertFalse(runBlocking { phone.telephony.download(ref) }, "nothing is left to download")
    }

    @Test fun `half a file is not taken for the message`() {
        announce()
        val whole = message(picture = ByteArray(300) { it.toByte() })
        val half = (whole.size - 1 downTo 1).map { whole.copyOf(it) }.first { (PduReader.read(it) as? RetrieveConf)?.whole == false }
        val file = radio.downloads.single().into
        phone.app.contentResolver.openOutputStream(file)!!.use { it.write(half) }
        runBlocking { phone.telephony.resume() }
        assertEquals("130", mms().single()["m_type"], "Android is still writing it")
        download(whole)
        assertEquals(3, phone.store.rows("part").size)
        assertEquals(1, radio.downloads.size)
    }

    @Test fun `nothing can be shown - a message that waits for a tap is not forgotten`() = runBlocking {
        var fails = true
        val shown = mutableListOf<String>()
        val notifier = object : ArrivalNotifier {
            private fun show(what: String) { if (fails) error("Android is restarting"); shown += what }
            override suspend fun plain(entry: Entry) = true.also { show("plain") }
            override suspend fun sorted(entry: Entry, arrival: Arrival, improves: Boolean) = true.also { show("sorted") }
            override suspend fun waiting(entry: Entry) = show("waiting")
        }
        val inbound = MmsInbound(
            phone.journal, MmsStore(phone.app), MmsFiles(phone.app), radio, notifier, phone.ports::index, {}, {}, mayDownload = { false }, ownNumber = { null },
            sameNumber = { a, b, _ -> a == b }, recovery = Recovery(phone.journal, SystemAlarms(phone.app).recovery), scope = this, now = { phone.time }, bootCount = { 1 },
        )
        val push = announcement()
        inbound.receive(phone.journal.add(MmsInbound.announcement(push, 1, phone.time, Phone.UNKNOWN)!!, IncomingKind.MMS, push))
        assertEquals(Step.RECEIVED, phone.journal.open().single().step)
        assertNotNull(phone.alarm(SystemAlarms.RECOVER))
        fails = false
        inbound.resume(phone.journal.open().single())
        assertEquals(listOf("plain", "waiting"), shown)
        assertEquals(Step.ON_DEMAND, phone.journal.open().single().step)
        assertEquals(1, mms().size)
    }

    @Test fun `killed during the download - the file is used after the restart`() {
        announce()
        phone.app.contentResolver.openOutputStream(radio.downloads.single().into)!!.use { it.write(message()) }
        phone.start()
        runBlocking { phone.telephony.resume() }
        assertEquals("132", mms().single()["m_type"])
        assertEquals(1, radio.downloads.size)
    }

    @Test fun `killed at each write of the full message - complete after the restart, no second copy`() {
        for (place in listOf("insert mms/#/addr", "insert mms/#/part", "write mms/part/#", "update mms/#")) {
            announce(announcement(place.hashCode().toString()))
            val job = radio.downloads.last()
            phone.app.contentResolver.openOutputStream(job.into)!!.use { it.write(message(id = place)) }
            val hook: (String) -> Unit = { if (it == place) phone.kill() }
            if (place.startsWith("write")) phone.store.before = hook else phone.store.after = hook
            phone.launch { phone.telephony.mmsInbound.onDownloaded(job.entry, job.attempt, Activity.RESULT_OK) }
            phone.awaitKill()
            phone.store.before = {}; phone.store.after = {}
            phone.start()
            runBlocking { phone.telephony.resume() }
            val row = mms().single { it["m_id"] == place }
            assertEquals("132", row["m_type"], place)
            assertEquals(3, phone.store.rows("part", "mid=${row["_id"]}").size, place)
        }
        assertEquals(4, mms().size)
        assertTrue(phone.journal.open().isEmpty())
    }

    @Test fun `an interrupted download reuses the row after the sender changes or headers disappear`() {
        for ((index, place) in listOf("insert mms/#/addr", "update mms/#").withIndex()) {
            val row = index + 1
            announce(announcement("T$row"))
            val job = radio.downloads.last()
            phone.store.change("UPDATE mms SET sub_id=NULL, tr_id='' WHERE _id=$row")
            phone.app.contentResolver.openOutputStream(job.into)!!.use { it.write(message(id = "M$row", from = RAVI)) }
            phone.store.after = { if (it == place) phone.kill() }
            phone.launch { phone.telephony.mmsInbound.onDownloaded(job.entry, job.attempt, Activity.RESULT_OK) }
            phone.awaitKill()
            phone.store.after = {}
            phone.start()
            runBlocking { phone.telephony.resume() }
            assertEquals(row, mms().size, place)
            assertEquals("M$row", mms().last()["m_id"])
            assertEquals(RAVI, phone.store.rows("addr", "msg_id=$row AND type=137").single()["address"])
            assertEquals(3, phone.store.rows("part", "mid=$row").size)
            assertTrue(phone.journal.open().isEmpty())
        }
    }

    @Test fun `a layout after the content on the wire still matches a stored picture`() {
        val parts = listOf(PduPart("text/plain", "Beach".toByteArray(), 106), PduPart("image/jpeg", byteArrayOf(1, 2, 3)))
        val bytes = Centre.message(phone.time, parts = parts + smil(parts), layout = false)
        announce()
        announce(announcement("T2"))
        download(bytes, which = 0)
        download(bytes, which = 1)
        assertEquals("M1", mms().single()["m_id"])
        assertEquals(3, phone.store.rows("part").size)
    }

    @Test fun `a late picture leaves a reused row and its parts alone`() {
        announce()
        phone.store.change("UPDATE addr SET address='$RAVI'")
        phone.store.change("INSERT INTO part(mid, ct, text) VALUES(1, 'text/plain', 'Keep this')")
        val original = mms().single()
        download(message())
        assertEquals(original, mms().first())
        assertEquals(RAVI, phone.store.rows("addr", "msg_id=1").single()["address"])
        assertEquals("Keep this", phone.store.rows("part", "mid=1").single()["text"])
        assertEquals("M1", mms().last()["m_id"])
        assertEquals(3, phone.store.rows("part", "mid=2").size)
        assertTrue(phone.journal.open().isEmpty())
    }

    @Test fun `the row gets another message while the picture is written into it - that one stays as it is`() {
        announce()
        // The last moment: everything is written, and the row has not become the picture yet.
        phone.store.before = { if (it == "update mms/#") { phone.store.before = {}; phone.store.change("UPDATE mms SET ct_l='http://mms.example/other', m_id='other' WHERE _id=1") } }
        val bytes = message()
        download(bytes)
        assertEquals("other", mms().single()["m_id"])
        assertTrue(phone.store.rows("part").isEmpty(), "our picture does not stay in it")
        phone.time += 10 * 60_000
        runBlocking { phone.telephony.resume() }
        assertEquals(listOf<String?>("other", "M1"), mms().map { it["m_id"] })
        assertEquals(3, phone.store.rows("part", "mid=2").size)
        assertTrue(phone.journal.open().isEmpty())
    }

    @Test fun `the row of a sent picture gets another message in the last moment - that one stays as it is`() {
        val item = runBlocking { outbox.submit(Outgoing(listOf(ASHA), "", 1, attachments = listOf(attachment()))) }
        phone.store.before = { if (it == "update mms/#") { phone.store.before = {}; phone.store.change("UPDATE mms SET tr_id='other', msg_box=5") } }
        runBlocking { outbox.onMmsSent(item.id, 1, Activity.RESULT_OK, null) }
        assertEquals("5", mms().single()["msg_box"])
    }

    @Test fun `one announcement for two SIMs in one second, and the store keeps no SIM - each has its own row and download`() {
        phone.store.after = { if (it == "insert mms/inbox") phone.store.change("UPDATE mms SET sub_id=NULL") }
        runBlocking { phone.announce(announcement(), 1) }
        // Killed at two places: before the row of the second one, and after it.
        for (hook in listOf("before", "after")) {
            phone.store.change("DELETE FROM mms WHERE _id>1")
            com.dhananjaytech.messages.telephony.db.TelephonyDb.of(phone.app).writableDatabase.execSQL("DELETE FROM incoming WHERE id>1")
            radio.downloads.clear()
            val die: (String) -> Unit = { if (it == "insert mms/inbox") { if (hook == "after") phone.store.change("UPDATE mms SET sub_id=NULL"); phone.kill() } }
            if (hook == "before") phone.store.before = die else phone.store.after = die
            phone.launch { phone.announce(announcement(), 2) }
            phone.awaitKill()
            phone.store.before = {}
            phone.store.after = { if (it == "insert mms/inbox") phone.store.change("UPDATE mms SET sub_id=NULL") }
            phone.start()
            runBlocking { phone.telephony.resume() }
            assertEquals(2, mms().size, hook)
            assertEquals(setOf<Long?>(1L, mms().last()["_id"]!!.toLong()), phone.journal.open().map { it.storeId }.toSet(), hook)
            assertEquals(listOf(2), radio.downloads.map { it.sub }, hook)
        }
    }

    @Test fun `the row gets another message just before our picture goes into it - that one keeps its words and its people`() {
        announce()
        phone.store.before = {
            if (it.startsWith("delete mms/#/")) {
                phone.store.before = {}
                for (sql in listOf(
                    "DELETE FROM addr", "UPDATE mms SET ct_l='http://mms.example/other', m_id='other', m_type=132 WHERE _id=1",
                    "INSERT INTO addr(msg_id, address, type) VALUES(1, '$RAVI', 137)", "INSERT INTO part(mid, ct, text) VALUES(1, 'text/plain', 'Keep this')",
                )) phone.store.change(sql)
            }
        }
        download(message())
        assertEquals("other", mms().first()["m_id"])
        assertEquals("Keep this", phone.store.rows("part", "mid=1").single()["text"])
        assertEquals(RAVI, phone.store.rows("addr", "msg_id=1").single()["address"])
        phone.time += 10 * 60_000
        runBlocking { phone.telephony.resume() }
        assertEquals(listOf("other", "M1"), mms().map { it["m_id"] }, "ours has a row of its own")
    }

    private fun reuseRow() = listOf(
        "DELETE FROM addr", "DELETE FROM part", "UPDATE mms SET ct_l='http://mms.example/other', m_id='other', m_type=132 WHERE _id=1",
        "INSERT INTO addr(msg_id, address, type) VALUES(1, '$RAVI', 137)", "INSERT INTO part(mid, ct, text) VALUES(1, 'text/plain', 'Keep this')",
    ).forEach(phone.store::change)

    /** Without that answer the new content would stand beside the old one. */
    @Test fun `the store does not say what a row has - nothing is written, and the next try writes it once`() {
        for ((i, what) in listOf("part", "addr").withIndex()) {
            val row = i + 1
            announce(announcement("T$row"))
            val before = phone.store.rows(what, if (what == "part") "mid=$row" else "msg_id=$row")
            phone.store.before = { if (it == "query mms/#/$what" && Thread.currentThread().stackTrace.any { at -> at.methodName == "contentIds" }) error("busy") }
            download(message("T$row", "M$row"))
            assertEquals(before, phone.store.rows(what, if (what == "part") "mid=$row" else "msg_id=$row"))
            assertEquals(Step.LOCAL, phone.journal.open().single().step)
            phone.store.before = {}
            phone.time += 10 * 60_000
            runBlocking { phone.telephony.resume() }
            assertTrue(phone.journal.open().isEmpty())
            assertEquals("132", mms().single { it["_id"] == "$row" }["m_type"])
            assertEquals(1, phone.store.rows("addr", "msg_id=$row AND type=137").size, what)
            assertEquals(1, phone.store.rows("part", "mid=$row AND ct='text/plain'").size, what)
        }
    }

    @Test fun `the row gets another message while the picture is written, and the store refuses it - nothing of ours stays there`() {
        announce()
        phone.store.before = { if (it.startsWith("write mms/part")) { phone.store.before = {}; reuseRow(); error("busy") } }
        download(message())
        assertEquals("Keep this", phone.store.rows("part", "mid=1").single()["text"])
        assertEquals(RAVI, phone.store.rows("addr", "msg_id=1").single()["address"])
    }

    @Test fun `a repeated picture does not delete the new owner of a reused row`() {
        announce()
        val bytes = message()
        download(bytes)
        announce(announcement("T2"))
        phone.store.change("UPDATE mms SET tr_id='unrelated' WHERE _id=2")
        download(bytes)
        assertEquals(listOf("T1", "unrelated"), mms().map { it["tr_id"] })
    }

    @Test fun `killed before the waiting sender is stored - recovery attaches it to the one row`() {
        phone.store.before = { if (it == "insert mms/#/addr") phone.kill() }
        phone.launch { phone.announce(announcement()) }
        phone.awaitKill()
        phone.store.before = {}
        phone.start()
        runBlocking { phone.telephony.resume() }
        assertEquals("1", mms().single()["_id"])
        assertEquals(ASHA, phone.store.rows("addr").single()["address"])
        assertEquals(1, radio.downloads.size)
    }

    @Test fun `Download from the local file leaves the finished notification in place`() {
        phone.ports.settingsState.value = phone.ports.settingsState.value.let { it.copy(sending = it.sending.copy(autoDownloadMms = false)) }
        announce()
        val press = assertNotNull(ButtonPress.read(phone.shown.single().notification.intentOf("Download")))
        runBlocking { phone.telephony.download(StoredRef(Store.MMS, 1)) }
        phone.store.before = { if (it == "insert mms/#/part") error("no space") }
        download(message(text = "Beach day"))
        assertEquals(Step.LOCAL, phone.journal.open().single().step)
        phone.store.before = {}
        runBlocking { phone.telephony.buttons.press(press) }
        assertTrue(phone.journal.open().isEmpty())
        assertEquals(1, radio.downloads.size)
        val shown = phone.shown.single().notification
        assertEquals(listOf("Beach day"), shown.lines())
        assertTrue(shown.buttons().isNotEmpty())
    }

    @Test fun `the store refuses the announcement - shown, and stored later`() {
        phone.store.refuses = true
        announce()
        assertEquals(1, phone.shown.size)
        assertEquals(Step.RECEIVED, phone.journal.open().single().step)
        phone.store.refuses = false
        runBlocking { phone.telephony.resume() }
        assertEquals(1, mms().size)
        assertEquals(1, radio.downloads.size)
    }

    // ---- Send

    private fun send(vararg to: String = arrayOf(ASHA), body: String = "Look!", attachments: List<Attachment> = listOf(attachment()), change: (Outgoing) -> Outgoing = { it }): OutboxItem =
        runBlocking { outbox.submit(change(Outgoing(to.toList(), body, 1, phone.ports.person(ASHA).id, attachments, asMms = true))) }

    private fun confirmation(id: String = "S1", status: Int = 128) = Writer().apply {
        start(MessageType.SEND_CONF, "x"); header(0x92).octet(status); header(0x8B).text(id)
    }.bytes()

    private fun report(id: String = "S1", to: String? = ASHA) = Writer().apply {
        start(MessageType.DELIVERY_IND, null); header(0x8B).text(id); to?.let { header(0x97).encoded(it) }; header(0x85).longInteger(1); header(0x95).octet(129)
    }.bytes()

    private fun reported(id: String = "S1", to: String? = ASHA, sub: Int = 1) = runBlocking { phone.telephony.mmsInbound.report(report(id, to), sub) }
    private fun accepted(item: OutboxItem, id: String = "S1", attempt: Int = 1) = runBlocking { outbox.onMmsSent(item.id, attempt, Activity.RESULT_OK, confirmation(id)) }
    private fun state(item: OutboxItem) = outbox.item(item.id)!!.state

    /** The outbox on the disk, as [outbox] sees it. */
    private val outboxTable get() = OutboxTable(TelephonyDb.of(phone.app), { phone.time }, { 1 })

    @Test fun `a photo is made small enough, sent, and its report arrives`() {
        radio.limits = MmsLimits(maxBytes = 300 * 1024)
        assertTrue(photo.size > 600 * 1024, "the test photo is large: ${photo.size}")
        val item = send()
        val sent = assertIs<SendReq>(PduReader.read(radio.mms.single().pdu))
        assertTrue(radio.mms.single().pdu.size <= 300 * 1024, "${radio.mms.single().pdu.size}")
        assertEquals(listOf(ASHA), sent.to)
        val picture = sent.parts.single { it.mime == "image/jpeg" }.data
        assertNotNull(BitmapFactory.decodeByteArray(picture, 0, picture.size))
        assertEquals("4", mms().single()["msg_box"])
        assertEquals(3, phone.store.rows("part").size)

        assertIs<SendConf>(PduReader.read(confirmation()))
        runBlocking { outbox.onMmsSent(item.id, 1, Activity.RESULT_OK, confirmation()) }
        assertEquals(Mms.MESSAGE_BOX_SENT.toString(), mms().single()["msg_box"])
        assertEquals("S1", mms().single()["m_id"])
        assertTrue(File(phone.app.filesDir, "mms").listFiles()!!.none { it.name.startsWith("M") }, "the copy is deleted")

        val report = report()
        assertIs<DeliveryInd>(PduReader.read(report))
        assertEquals("DeliveryInd", androidRead(report)!!.javaClass.simpleName)
        runBlocking { phone.telephony.mmsInbound.report(report, 1) }
        assertEquals(DeliveryState.DELIVERED, outbox.item(item.id)!!.state)
    }

    @Test fun `the role is away when the answer comes - Android's store gets the name later`() {
        val item = send()
        ShadowTelephony.ShadowSms.setDefaultSmsPackage("com.example.other"); phone.store.refuses = true
        runBlocking { outbox.onMmsSent(item.id, 1, Activity.RESULT_OK, confirmation()) }
        assertNull(mms().single()["m_id"])
        phone.start()
        ShadowTelephony.ShadowSms.setDefaultSmsPackage(phone.app.packageName); phone.store.refuses = false
        runBlocking { outbox.tick() }
        assertEquals(listOf("S1", "128", Mms.MESSAGE_BOX_SENT.toString()), mms().single().let { listOf(it["m_id"], it["resp_st"], it["msg_box"]) })
        runBlocking { phone.telephony.mmsInbound.report(report(), 1) }
        assertEquals(DeliveryState.DELIVERED, outbox.item(item.id)!!.state)
        assertEquals(1, radio.mms.size, "never sent twice")
    }

    @Test fun `a delivery report that is earlier than the answer waits for it`() {
        val item = send()
        runBlocking { phone.telephony.mmsInbound.report(report(), 1) }
        assertEquals(DeliveryState.SENDING, outbox.item(item.id)!!.state)
        runBlocking { outbox.onMmsSent(item.id, 1, Activity.RESULT_OK, confirmation()) }
        assertEquals(DeliveryState.DELIVERED, outbox.item(item.id)!!.state)
        assertTrue(outboxTable.reports().isEmpty())
    }

    @Test fun `a delivery report for a message of version 0_3_1 waits until Android's store answers`() {
        val item = send()
        runBlocking { outbox.onMmsSent(item.id, 1, Activity.RESULT_OK, confirmation()) }
        // That version kept the name in Android's store alone.
        TelephonyDb.of(phone.app).writableDatabase.execSQL("UPDATE outbox SET message_id=NULL, response=NULL")
        phone.store.before = { if (it.startsWith("query mms")) throw SecurityException("another app has the role") }
        runBlocking { phone.telephony.mmsInbound.report(report(), 1) }
        assertEquals(DeliveryState.SENT, outbox.item(item.id)!!.state)
        phone.store.before = {}
        runBlocking { outbox.tick() }
        assertEquals(DeliveryState.DELIVERED, outbox.item(item.id)!!.state)
        assertEquals("S1", mms().single()["m_id"])
        assertEquals(1, radio.mms.size)
    }

    @Test fun `delivered is written into Android's store for the chat`() {
        val item = send()
        accepted(item)
        assertEquals(null, mms().single()["st"], "only sent")
        reported()
        assertEquals(listOf(Mms.MESSAGE_BOX_SENT.toString(), "129", "128"), mms().single().let { listOf(it["msg_box"], it["st"], it["resp_st"]) })
    }

    @Test fun `a group is delivered when everybody has it`() {
        val item = send(ASHA, RAVI)
        accepted(item)
        reported(to = ASHA); reported(to = ASHA)
        assertEquals(DeliveryState.SENT, state(item))
        assertEquals(null, mms().single()["st"])
        reported(to = null)
        assertEquals(DeliveryState.SENT, state(item), "a report that names nobody")
        reported(to = RAVI)
        assertEquals(DeliveryState.DELIVERED, state(item))
        assertEquals("129", mms().single()["st"])
    }

    @Test fun `a report counts for one of two people whose numbers end alike`() {
        // Somebody in Iran and somebody in India, whose number was written without the country.
        val item = send("+989000000001", "90000 00001")
        accepted(item)
        reported(to = ASHA)
        assertEquals(listOf('.', 'S'), outbox.item(item.id)!!.targets.single().delivered.toList())
        assertEquals(DeliveryState.SENT, state(item))
        reported(to = "+989000000001")
        assertEquals(DeliveryState.DELIVERED, state(item))
    }

    @Test fun `the reports of a group that are earlier than the answer are all kept`() {
        val item = send(ASHA, RAVI)
        reported(to = ASHA); reported(to = RAVI)
        accepted(item)
        assertEquals(DeliveryState.DELIVERED, state(item))
    }

    @Test fun `a group of version 0_3_1 needs the report of everybody too`() {
        val item = send(ASHA, RAVI)
        accepted(item)
        // That version kept one place for the whole group.
        TelephonyDb.of(phone.app).writableDatabase.execSQL("UPDATE target SET delivered='.'")
        reported(to = ASHA)
        assertEquals(DeliveryState.SENT, state(item))
        reported(to = RAVI)
        assertEquals(DeliveryState.DELIVERED, state(item))
    }

    @Test fun `two messages with one name - the SIM and the recipient tell which one, else none`() {
        val first = send(); val second = send(change = { it.copy(sub = 2) }); val third = send(RAVI)
        for (item in listOf(first, second, third)) accepted(item)
        reported(sub = 2)
        assertEquals(listOf(DeliveryState.SENT, DeliveryState.DELIVERED, DeliveryState.SENT), listOf(first, second, third).map(::state))
        reported(to = RAVI)
        assertEquals(listOf(DeliveryState.SENT, DeliveryState.DELIVERED, DeliveryState.DELIVERED), listOf(first, second, third).map(::state))
        // To the same person on the same SIM: nobody can say which one.
        val fourth = send()
        accepted(fourth)
        reported()
        assertEquals(listOf(DeliveryState.SENT, DeliveryState.SENT), listOf(first, fourth).map(::state))
        // Not to anybody of this message.
        val fifth = send()
        accepted(fifth, "S5")
        reported("S5", to = "+919000000077")
        assertEquals(DeliveryState.SENT, state(fifth))
    }

    @Test fun `a report that fits two messages is thrown away - it does not wait until one of them is left`() {
        val first = send(); accepted(first)
        phone.time += 86_400_000L
        val second = send(change = { it.copy(sub = 2) }); accepted(second)
        reported(sub = -1)
        assertTrue(outboxTable.reports().isEmpty())
        // The same for one that waited since before their names were known.
        outboxTable.keepReport(MmsReport("S1", ASHA, -1, true))
        runBlocking { outbox.tick() }
        assertTrue(outboxTable.reports().isEmpty())
        phone.time += 4 * 86_400_000L - 3_600_000L
        runBlocking { outbox.tick() }
        assertNull(outbox.item(first.id), "too old")
        assertEquals(DeliveryState.SENT, state(second))
        // A name that nobody has yet still waits.
        reported("S9", sub = -1)
        assertEquals("S9", outboxTable.reports().single().messageId)
    }

    @Test fun `a report that comes before the answer waits, also when another SIM has a message with that name`() {
        val first = send(); accepted(first)
        val second = send(change = { it.copy(sub = 2) })
        reported(sub = 2)
        accepted(second)
        assertEquals(listOf(DeliveryState.SENT, DeliveryState.DELIVERED), listOf(first, second).map(::state))
        assertTrue(outboxTable.reports().isEmpty())
    }

    @Test fun `a report without a SIM that comes before the answer does not mark an older message with that name`() {
        val old = send(); accepted(old)
        val new = send(change = { it.copy(sub = 2) })
        reported(sub = -1)
        assertEquals(listOf(DeliveryState.SENT, DeliveryState.SENDING), listOf(old, new).map(::state), "it can be for either")
        assertEquals("S1", outboxTable.reports().single().messageId)
        accepted(new, "S2")
        assertEquals(listOf(DeliveryState.DELIVERED, DeliveryState.SENT), listOf(old, new).map(::state), "the new one has another name")
        assertTrue(outboxTable.reports().isEmpty())
    }

    @Test fun `a report without a SIM that fits the new message too, once it has its name, marks none`() {
        val old = send(); accepted(old)
        val new = send(change = { it.copy(sub = 2) })
        reported(sub = -1)
        accepted(new)
        assertEquals(listOf(DeliveryState.SENT, DeliveryState.SENT), listOf(old, new).map(::state))
        assertTrue(outboxTable.reports().isEmpty())
    }

    @Test fun `after a retry the report of the first try does not count`() {
        val item = send()
        runBlocking { outbox.onMmsSent(item.id, 1, Activity.RESULT_OK, confirmation("OLD", status = 129)) }
        assertEquals("OLD", mms().single()["m_id"])
        runBlocking { outbox.retry(StoredRef(Store.MMS, 1)) }
        assertEquals(listOf<String?>(null, null), mms().single().let { listOf(it["m_id"], it["resp_st"]) })
        // The answer to the second try names nothing.
        runBlocking { outbox.onMmsSent(item.id, 2, Activity.RESULT_OK, null) }
        reported("OLD")
        assertEquals(DeliveryState.SENT, state(item))
    }

    @Test fun `a report that is too old is not used any more`() {
        val item = send()
        reported("S1")
        // The phone was off for days, so nothing was deleted yet.
        phone.time += 5 * 86_400_000L
        accepted(item)
        assertEquals(DeliveryState.SENT, state(item))
    }

    @Test fun `delivery reports that nobody waits for do not pile up`() {
        repeat(60) { n -> phone.time += 1_000; runBlocking { phone.telephony.mmsInbound.report(report("other-$n"), 1) } }
        assertEquals((10..59).map { "other-$it" }, outboxTable.reports().map { it.messageId })
        phone.time += 5 * 86_400_000L
        runBlocking { outbox.tick() }
        assertTrue(outboxTable.reports().isEmpty())
    }

    @Test fun `the outbox of version 0_3_1 stays`() {
        val place = File(phone.app.cacheDir, "old.db")
        SQLiteDatabase.openOrCreateDatabase(place, null).use { old ->
            // Word for word the tables of that version.
            old.execSQL(
                """CREATE TABLE outbox(
                id INTEGER PRIMARY KEY AUTOINCREMENT, operation TEXT UNIQUE, conversation TEXT, phase TEXT NOT NULL,
                kind TEXT NOT NULL, recipients TEXT NOT NULL, body TEXT NOT NULL, subject TEXT, sub INTEGER NOT NULL,
                scheduled INTEGER NOT NULL, send_at INTEGER, created_at INTEGER NOT NULL, report INTEGER NOT NULL, store_id INTEGER,
                thread INTEGER, file TEXT)""",
            )
            old.execSQL(
                """CREATE TABLE target(
                outbox INTEGER NOT NULL REFERENCES outbox(id) ON DELETE CASCADE, position INTEGER NOT NULL, address TEXT NOT NULL,
                state TEXT NOT NULL, due_at INTEGER NOT NULL, attempt INTEGER NOT NULL DEFAULT 0, retries INTEGER NOT NULL DEFAULT 0,
                claimed_at INTEGER NOT NULL DEFAULT 0, boot INTEGER NOT NULL DEFAULT 0, handed INTEGER NOT NULL DEFAULT 0,
                sent TEXT NOT NULL DEFAULT '', delivered TEXT NOT NULL DEFAULT '', error TEXT,
                PRIMARY KEY(outbox, position))""",
            )
            old.execSQL("INSERT INTO outbox(phase, kind, recipients, body, sub, scheduled, send_at, created_at, report, file) VALUES('SCHEDULED', 'MMS', '$ASHA', 'Tomorrow', 1, 1, 5, 1, 1, 'M1.pdu')")
            old.execSQL("INSERT INTO target(outbox, position, address, state, due_at) VALUES(1, 0, '$ASHA', 'PENDING', 5)")
            // The report of one person of a group, of one person alone, and of both parts of an SMS to two people.
            for ((id, row) in listOf("MMS" to "$ASHA\n$RAVI", "MMS" to ASHA, "SMS" to "$ASHA\n$RAVI").withIndex()) {
                old.execSQL("INSERT INTO outbox(id, phase, kind, recipients, body, sub, scheduled, created_at, report) VALUES(${id + 2}, 'CLOSED', '${row.first}', '${row.second}', 'Hello', 1, 0, 1, 1)")
                old.execSQL("INSERT INTO target(outbox, position, address, state, due_at, attempt, sent, delivered) VALUES(${id + 2}, 0, '$ASHA', 'SENT', 5, 1, 'S', '${if (id == 2) "SS" else "S"}')")
            }
            old.version = 1
        }
        TelephonyDb(object : ContextWrapper(phone.app) { override fun getDatabasePath(name: String) = place }).use { db ->
            val table = OutboxTable(db, { phone.time }, { 1 })
            assertEquals("Tomorrow" to null, table.waiting().single().let { it.body to it.messageId })
            table.activate(1); table.claim(1, 0, 1)
            table.partSent(1, 0, 0, 1, Verdict(null), PduReader.read(confirmation()) as SendConf)
            assertEquals(128, table.named("S1").single().response)
            table.keepReport(MmsReport("S2", ASHA, 1, true))
            assertEquals(listOf(MmsReport("S2", ASHA, 1, true)), table.reports())
            assertEquals(listOf(DeliveryState.SENT, DeliveryState.DELIVERED, DeliveryState.DELIVERED), (2L..4L).map { table.item(it)!!.state })
            // The second report of the same person says nothing about the other one.
            assertTrue(table.partDelivered(2, 0, 1, 1, ReportStatus.DELIVERED, 2))
            assertEquals(DeliveryState.SENT, table.item(2)!!.state)
            assertTrue(table.partDelivered(2, 0, 0, 1, ReportStatus.DELIVERED, 2))
            assertEquals(DeliveryState.DELIVERED, table.item(2)!!.state)
        }
    }

    @Test fun `a group gets one message with everybody in it`() {
        send(ASHA, RAVI, attachments = emptyList())
        assertEquals(listOf(ASHA, RAVI), assertIs<SendReq>(PduReader.read(radio.mms.single().pdu)).to)
        assertEquals(1, mms().size)
        assertTrue(radio.sent.isEmpty(), "and no SMS")
    }

    @Test fun `the message centre says no`() {
        val item = send()
        runBlocking { outbox.onMmsSent(item.id, 1, Activity.RESULT_OK, confirmation(status = 129)) }
        assertEquals(DeliveryState.FAILED, outbox.item(item.id)!!.state)
        assertEquals(Mms.MESSAGE_BOX_FAILED.toString(), mms().single()["msg_box"])
        runBlocking { outbox.retry(StoredRef(Store.MMS, 1)) }
        assertEquals(2, radio.mms.size)
        assertEquals(1, mms().size)
        assertContentEquals(radio.mms[0].pdu, radio.mms[1].pdu)
    }

    @Test fun `Try again refuses a photo that another app has sent`() {
        val item = send()
        runBlocking { outbox.onMmsSent(item.id, 1, Activity.RESULT_OK, confirmation(status = 129)) }
        phone.store.change("UPDATE mms SET msg_box=${Mms.MESSAGE_BOX_SENT}")
        runBlocking { outbox.retry(StoredRef(Store.MMS, 1)) }
        assertEquals(1, radio.mms.size)
        assertEquals(Mms.MESSAGE_BOX_SENT.toString(), mms().single()["msg_box"])
    }

    @Test fun `a video goes out without its place`() {
        fun box(type: String, body: ByteArray) = java.nio.ByteBuffer.allocate(4).putInt(body.size + 8).array() + type.toByteArray(kotlin.text.Charsets.ISO_8859_1) + body
        val film = box("ftyp", ByteArray(8)) + box("moov", box("udta", box("\u00A9xyz", "____+18.5204+073.8567/".toByteArray()))) + box("mdat", ByteArray(50) { 7 })
        send(attachments = listOf(attachment(film, "video/mp4", "film.mp4")))
        val sent = assertIs<SendReq>(PduReader.read(radio.mms.single().pdu)).parts.single { it.mime == "video/mp4" }.data
        assertEquals(film.size, sent.size)
        assertFalse("18.52" in String(sent, kotlin.text.Charsets.ISO_8859_1))
        assertContentEquals(film.takeLast(50).toByteArray(), sent.takeLast(50).toByteArray())
    }

    @Test fun `too large is told before anything is sent`() {
        radio.limits = MmsLimits(maxBytes = 100 * 1024)
        val video = attachment(ByteArray(400 * 1024), "video/mp4", "film.mp4")
        val chat = phone.ports.person(ASHA)
        val draft = Draft("Look!", listOf(video))
        runBlocking { phone.ports.saveDraft(chat.id, draft) }
        assertFailsWith<TooLargeToSendException> { runBlocking { phone.telephony.composer!!.send(SendRequest(chat.id, "Look!", SimId(1), listOf(video))) } }
        assertTrue(radio.mms.isEmpty() && phone.telephony.unsent().isEmpty())
        assertEquals(draft, phone.ports.drafts.value[chat.id], "text and film stay in the writing row")
    }

    @Test fun `a group text that is too large is told too`() {
        radio.limits = MmsLimits(maxBytes = 100 * 1024)
        assertFailsWith<TooLargeException> { runBlocking { outbox.submit(Outgoing(listOf(ASHA, RAVI), "a".repeat(110 * 1024), 1, asMms = true)) } }
        assertTrue(radio.mms.isEmpty())
    }

    @Test fun `an answer to a call that is too large for the group is told with its words`() {
        radio.limits = MmsLimits(maxRecipients = 1)
        phone.ports.settingsState.value = phone.ports.settingsState.value.let { it.copy(sending = it.sending.copy(groupAsMms = true)) }
        runBlocking { phone.telephony.respond(listOf(ASHA, RAVI), "Call you later", 1) }
        assertTrue(radio.mms.isEmpty() && radio.sent.isEmpty())
        assertTrue("Call you later" in phone.shown.single().notification.text().orEmpty())
    }

    @Test fun `too many people for one group message`() {
        radio.limits = MmsLimits(maxRecipients = 1)
        assertFailsWith<TooLargeException> { send(ASHA, RAVI, attachments = emptyList()) }
    }

    @Test fun `killed after the hand-over - never a second time`() {
        radio.after = { phone.kill() }
        phone.launch { outbox.submit(Outgoing(listOf(ASHA), "Look!", 1, attachments = listOf(attachment()))) }
        phone.awaitKill()
        radio.after = {}
        phone.start()
        runBlocking { outbox.tick(); outbox.tick() }
        assertEquals(1, radio.mms.size)
        assertEquals(1, mms().size)
    }

    @Test fun `a scheduled photo does not need the picked file any more`() {
        val picked = attachment(name = "picked.jpg")
        send(attachments = listOf(picked)) { it.copy(sendAt = phone.time + 60_000) }
        assertEquals(1, phone.telephony.unsent().single().parts.size, "the chat shows the picture")
        File(Uri.parse(picked.uri).path!!).delete()
        phone.time += 60_001
        phone.start()
        runBlocking { outbox.tick() }
        assertEquals(1, assertIs<SendReq>(PduReader.read(radio.mms.single().pdu)).parts.count { it.mime == "image/jpeg" })
    }

    @Test fun `the undo gives the picture back`() = runBlocking<Unit> {
        phone.ports.settingsState.value = phone.ports.settingsState.value.let { it.copy(sending = it.sending.copy(delaySeconds = 5)) }
        val chat = phone.ports.person(ASHA)
        phone.telephony.composer!!.send(com.dhananjaytech.messages.model.SendRequest(chat.id, "Look!", com.dhananjaytech.messages.model.SimId(1), listOf(attachment())))
        phone.ports.undo!!.invoke()
        val draft = phone.ports.drafts.value[chat.id]!!
        assertEquals("Look!", draft.body)
        val bytes = phone.app.contentResolver.openInputStream(Uri.parse(draft.attachments.single().uri))!!.use { it.readBytes() }
        assertNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
    }
}
