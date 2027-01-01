package com.dhananjaytech.messages.backup

import com.dhananjaytech.messages.backup.appdata.MessageMarks
import com.dhananjaytech.messages.backup.format.BackupReader
import com.dhananjaytech.messages.backup.format.MessageFeed
import com.dhananjaytech.messages.backup.restore.RestoreProgress
import com.dhananjaytech.messages.backup.restore.Restorer
import com.dhananjaytech.messages.backup.store.Box
import com.dhananjaytech.messages.backup.store.KnownMessages
import com.dhananjaytech.messages.backup.store.MessageKey
import com.dhananjaytech.messages.backup.store.MessageRef
import com.dhananjaytech.messages.backup.store.MmsAddress
import com.dhananjaytech.messages.backup.store.MmsPart
import com.dhananjaytech.messages.backup.store.MmsRecord
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class RestorerTest {
    private fun feed(file: ByteArray) = MessageFeed { BackupReader(file.inputStream()).read(it) }
    private suspend fun FakePhone.restore(file: ByteArray, from: RestoreProgress = RestoreProgress(), save: (RestoreProgress) -> Unit = {}) =
        Restorer(store, content::mergeMarks).restore(feed(file), from) { save(it) }.first

    private fun old() = FakePhone().apply {
        repeat(1_000) { store.add(sms(it, INDIAN[it % INDIAN.size] + it)) }
        repeat(5) { store.add(mms(it), picture(5_000, it)) }
    }

    @Test fun `a new phone gets everything, a second restore adds nothing`() = runBlocking {
        val old = old()
        val file = old.write()
        val new = FakePhone()
        assertEquals(RestoreProgress(1_005, added = 1_005), new.restore(file))
        assertEquals(old.store.sms.values.toList(), new.store.sms.values.toList())
        assertContentEquals(picture(5_000, 3), new.store.picturesOf(new.store.mms.keys.elementAt(3)).single())
        assertEquals(RestoreProgress(1_005, alreadyThere = 1_005), new.restore(file))
        assertEquals(1_005, new.store.counts().total)
    }

    @Test fun `only what is missing is added and the messages of the phone stay`() = runBlocking {
        val file = old().write()
        val phone = FakePhone()
        val own = phone.store.add(sms(9_000, "Only here"))
        repeat(300) { phone.store.add(sms(it, INDIAN[it % INDIAN.size] + it, address = "9000" + "0${10000 + it % 100}")) } // the same people without +91
        val count = Restorer(phone.store, phone.content::mergeMarks).preview(feed(file))
        assertEquals(listOf(1_005, 705), listOf(count.messages, count.new))
        val result = phone.restore(file)
        assertEquals(listOf(705, 300), listOf(result.added, result.alreadyThere))
        assertEquals("Only here", phone.store.sms(own)!!.body)
    }

    @Test fun `the app dies again and again, and still every message is there once`() = runBlocking {
        val old = old()
        val file = old.write()
        val phone = FakePhone()
        var saved = RestoreProgress()
        var deaths = 0
        while (true) {
            phone.store.dieAfter = 137 // in the middle of a group, before its progress is saved
            try {
                saved = phone.restore(file, saved) { saved = it }
                break
            } catch (_: Died) {
                deaths++
            }
        }
        assertEquals(true, deaths >= 5, "deaths $deaths")
        assertEquals(1_005, saved.position)
        assertEquals(old.store.sms.values.map(MessageKey::of).sorted(), phone.store.sms.values.map(MessageKey::of).sorted())
        assertEquals(5, phone.store.mms.size)
        assertNull(phone.store.halfWritten)
    }

    /** The network brings some messages twice in one second: they are two messages. */
    private fun twice() = FakePhone().apply { store.add(sms(1)); store.add(sms(1)); store.add(mms(1), picture(10)); store.add(mms(1), picture(10)) }

    @Test fun `the same message twice in one file is written twice`() = runBlocking {
        val file = twice().write()
        val phone = FakePhone()
        assertEquals(listOf(4, 4), Restorer(phone.store, phone.content::mergeMarks).preview(feed(file)).run { listOf(messages, new) })
        assertEquals(RestoreProgress(4, added = 4), phone.restore(file))
        assertEquals(RestoreProgress(4, alreadyThere = 4), phone.restore(file))
        assertEquals(0, Restorer(phone.store, phone.content::mergeMarks).preview(feed(file)).new)
        assertEquals(listOf(2, 2), phone.store.counts().run { listOf(sms, mms) })
    }

    @Test fun `only the copies that the phone lacks are added`() = runBlocking {
        val file = FakePhone().apply { repeat(3) { store.add(sms(1)) }; store.add(sms(2)) }.write()
        val phone = FakePhone().apply { store.add(sms(1)); repeat(2) { store.add(sms(2)) } }
        assertEquals(2, Restorer(phone.store, phone.content::mergeMarks).preview(feed(file)).new)
        assertEquals(RestoreProgress(4, added = 2, alreadyThere = 2), phone.restore(file))
        assertEquals(listOf(3, 2), listOf(1, 2).map { n -> phone.store.sms.values.count { it.body == "Test message $n" } })
    }

    @Test fun `two files with the same message give it once`() = runBlocking {
        val phone = FakePhone()
        phone.restore(FakePhone().apply { store.add(sms(1)); store.add(sms(2)) }.write())
        phone.restore(FakePhone().apply { store.add(sms(1)); store.add(sms(3)) }.write())
        assertEquals(3, phone.store.sms.size)
    }

    @Test fun `a restore that stops between two equal messages goes on without a copy too many or too few`() = runBlocking {
        // Three equal SMS across the border of a group, and two equal MMS.
        val old = FakePhone().apply {
            repeat(199) { store.add(sms(it)) }
            repeat(3) { store.add(sms(500)) }
            repeat(150) { store.add(sms(1_000 + it / 2)) }
            repeat(2) { store.add(mms(1), picture(10)) }
        }
        val file = old.write()
        fun FakePhone.keys() = store.sms.values.map(MessageKey::of).sorted() + store.mms.values.map(MessageKey::of)
        for (from in 0..1) for (diesAt in 195..359) {
            val phone = FakePhone().apply { if (from == 1) store.add(sms(500)) } // one was there before
            var saved = RestoreProgress()
            phone.store.dieAfter = diesAt
            runCatching { phone.restore(file) { saved = it } }.exceptionOrNull()?.let { if (it !is Died) throw it }
            phone.store.dieAfter = Int.MAX_VALUE
            phone.restore(file, saved)
            assertEquals(old.keys(), phone.keys(), "died after $diesAt")
        }
    }

    @Test fun `marks go to as many copies as had them`() = runBlocking {
        fun FakePhone.stars() = data.marks.values.count { it.starred }
        fun FakePhone.binned() = data.marks.values.count { it.binnedAt != null }
        val old = FakePhone()
        val ids = List(3) { MessageRef(MessageRef.Kind.SMS, old.store.add(sms(1))) }
        old.data.marks[ids[0]] = MessageMarks(starred = true)
        old.data.marks[ids[1]] = MessageMarks(binnedAt = 5)
        val file = old.write()
        val empty = FakePhone()
        repeat(2) { empty.restore(file); assertEquals(listOf(3, 1), listOf(empty.store.sms.size, empty.stars())) }
        assertEquals(1, FakePhone().also { it.restore(file) }.binned())
        val has = FakePhone().apply { store.add(sms(1)) }.also { it.restore(file) }
        assertEquals(listOf(3, 1, 1), listOf(has.store.sms.size, has.stars(), has.binned()))
    }

    @Test fun `another default app stops the restore at once`() = runBlocking {
        val file = old().write()
        val phone = FakePhone().apply { store.isDefault = false }
        assertEquals(BackupProblem.NOT_DEFAULT_APP, problemOf { phone.restore(file) })
        phone.store.isDefault = true
        assertEquals(BackupProblem.NOT_DEFAULT_APP, problemOf { phone.restore(file) { if (it.position >= 400) phone.store.isDefault = false } })
        assertEquals(400, phone.store.sms.size)
    }

    @Test fun `stars come back, and a message in the inbox never goes to the bin`() = runBlocking {
        val old = FakePhone()
        val id = MessageRef(MessageRef.Kind.SMS, old.store.add(sms(1)))
        old.data.marks[id] = MessageMarks(starred = true, binnedAt = 5)
        val file = old.write()

        val empty = FakePhone().also { it.restore(file) }
        assertEquals(MessageMarks(starred = true, binnedAt = 5), empty.data.marks.values.single())
        val has = FakePhone().apply { store.add(sms(1)) }.also { it.restore(file) }
        assertEquals(MessageMarks(starred = true), has.data.marks.values.single())
    }

    @Test fun `a cut-off file is found before the first message is written`() = runBlocking {
        val file = old().write().let { it.copyOf(it.size / 2) }
        val phone = FakePhone()
        assertEquals(BackupProblem.BAD_FILE, problemOf { Restorer(phone.store, phone.content::mergeMarks).preview(feed(file)) })
        assertEquals(0, phone.store.counts().total)
    }

    @Test fun `keys see the same message in another writing, and tell different ones apart`() {
        val key = MessageKey.of(sms(1, address = "+91 98765 43210"))
        assertEquals(key, MessageKey.of(sms(1, address = "098765-43210")))
        assertEquals(key, MessageKey.of(sms(1, address = "9876543210").let { it.copy(date = it.date / 1000 * 1000) }))
        assertNotEquals(key, MessageKey.of(sms(1, address = "9876543211")))
        assertNotEquals(key, MessageKey.of(sms(1, address = "9876543210", type = Box.SENT)))
        assertEquals("VM-HDFCBK-T", MessageKey.addressKey("vm-hdfcbk-t"))
        assertEquals("57575", MessageKey.addressKey("57575"))
    }

    @Test fun `an SMS to several people is not the one to its last person`() = runBlocking {
        fun to(address: String) = sms(1, "On my way", address = address, type = Box.SENT)
        val old = FakePhone().apply { store.add(to("+919000000001;+919000000002")); store.add(to("+919000000003;+919000000002")); store.add(to("+919000000002")) }
        val file = old.write()
        val phone = FakePhone()
        assertEquals(3, phone.restore(file).added)
        assertEquals(3, phone.restore(file).alreadyThere)
        assertEquals(MessageKey.of(to("+919000000001;+919000000002")), MessageKey.of(to("9000000002; 90000 00001;")))
    }

    @Test fun `the message to a person of another country with the same last digits is not already there`() = runBlocking {
        fun to(address: String) = sms(1, "On my way", address = address, type = Box.SENT)
        val file = FakePhone().apply { store.add(to("+919000000001")) }.write()
        val phone = FakePhone().apply { store.add(to("+989000000001")) }
        assertEquals(1, Restorer(phone.store, phone.content::mergeMarks).preview(feed(file)).new)
        assertEquals(listOf(1, 0), phone.restore(file).run { listOf(added, alreadyThere) })
        assertEquals(listOf(0, 1), phone.restore(file).run { listOf(added, alreadyThere) })
        assertEquals(listOf("+989000000001", "+919000000001"), phone.store.sms.values.map { it.address })

        // Both are there: each one finds its own, whatever their order is, and one without a country still finds its message.
        val both = FakePhone().apply { store.add(to("+919000000001")); store.add(to("+989000000001")) }.write()
        assertEquals(listOf(0, 2), phone.restore(both).run { listOf(added, alreadyThere) })
        val bare = FakePhone().apply { store.add(to("90000 00001")) }
        assertEquals(listOf(0, 1), bare.restore(file).run { listOf(added, alreadyThere) })
    }

    @Test fun `a photo that could not be written has no link, not even to its twin`() {
        val known = KnownMessages()
        val photo = MmsRecord(date = 1_710_000_000_000L, box = Box.SENT, messageType = 128, recipients = listOf("+919000012345"), parts = listOf(MmsPart("image/jpeg", name = "a.jpg")))
        val twin = MessageRef(MessageRef.Kind.MMS, 7)
        known.add(photo, twin)
        known.note(photo, twin)
        known.note(photo, null)
        assertEquals(listOf(twin, null), (0..1).map { known.findLinked(MessageKey.of(photo), it) })
    }

    @Test fun `the key table keeps every id`() {
        val known = KnownMessages()
        repeat(50_000) { known.add(it * 7_919L, MessageRef(if (it % 3 == 0) MessageRef.Kind.MMS else MessageRef.Kind.SMS, it + 1L)) }
        assertEquals(50_000, known.size)
        repeat(50_000) { assertEquals(MessageRef(if (it % 3 == 0) MessageRef.Kind.MMS else MessageRef.Kind.SMS, it + 1L), known.find(it * 7_919L)) }
        assertNull(known.find(3))
    }

    @Test fun `the key table keeps the order of equal messages, also when it grows`() {
        val known = KnownMessages()
        // Neighbours at the end of the table, so that the copies go over it.
        repeat(9_000) { known.add(0xFFFFFFFFL - it % 3, MessageRef(MessageRef.Kind.SMS, it + 1L)) }
        for (kind in 0..2) {
            val key = 0xFFFFFFFFL - kind
            assertEquals(listOf(kind + 1L, kind + 4L, kind + 7L), listOf(0, 1, 2).map { known.find(key, it)!!.id })
            assertEquals(kind + 8_998L, known.find(key, 10_000)!!.id)
            repeat(3_000) { assertEquals(kind + 1L + it * 3, known.take(key)!!.id) }
            assertNull(known.take(key))
        }
    }

    @Test fun `a message that waited to be sent is never sent by a restore`() {
        assertEquals(listOf(1, 2, 5, 5, 5), listOf(Box.INBOX, Box.SENT, Box.OUTBOX, Box.QUEUED, Box.FAILED).map(Box::safeForRestore))
    }

    @Test fun `MMS without an id are told apart by person and picture`() = runBlocking {
        fun photo(from: String, name: String) = mms(1, id = null).copy(
            recipients = listOf(from), addresses = listOf(MmsAddress(from, 137), MmsAddress("insert-address-token", 151)), parts = listOf(MmsPart("image/jpeg", name = name)),
        )
        val old = FakePhone().apply {
            store.add(photo("+919000012345", "a.jpg"), picture(10, 1))
            store.add(photo("+919000054321", "a.jpg"), picture(10, 2))
            store.add(photo("+919000012345", "b.jpg"), picture(10, 3))
        }
        val phone = FakePhone()
        val file = old.write()
        assertEquals(3, phone.restore(file).added)
        assertEquals(3, phone.restore(file).alreadyThere)
    }

    @Test fun `a photo that was still being sent when the backup was made is no second message`() = runBlocking {
        fun photo(n: Int) = MmsRecord(
            date = 1_710_000_000_000L, box = Box.OUTBOX, messageType = 128, transactionId = "M" + "%032x".format(n), recipients = listOf("+919000012345"),
            addresses = listOf(MmsAddress("insert-address-token", 137), MmsAddress("+919000012345", 151)), parts = listOf(MmsPart("image/jpeg", name = "a.jpg")),
        )
        // Two photos of one second have the same key until the network gives them names.
        val phone = FakePhone()
        val ids = (1..2).map { phone.store.add(photo(it), picture(10, it)) }
        fun named(vararg sent: Int) = ids.forEachIndexed { i, id -> phone.store.mms[id] = if (i + 1 in sent) photo(i + 1).copy(box = Box.SENT, messageId = "S${i + 1}") else photo(i + 1) }
        val file = phone.write()
        for (sent in listOf(intArrayOf(1), intArrayOf(2), intArrayOf(1, 2))) {
            named(*sent)
            assertEquals(0, Restorer(phone.store, phone.content::mergeMarks).preview(feed(file)).new, sent.toList().toString())
            assertEquals(RestoreProgress(2, alreadyThere = 2), phone.restore(file), sent.toList().toString())
        }
        // The other way round: the file has the network's names, and the phone does not.
        val later = phone.write()
        named()
        assertEquals(2, phone.restore(later).alreadyThere)
        // One row stands for one message only, and for the right one: the photo that is gone comes back.
        for (gone in 1..2) {
            val one = FakePhone()
            val left = one.store.add(photo(3 - gone), picture(10, 3 - gone))
            assertEquals(1, Restorer(one.store, one.content::mergeMarks).preview(feed(file)).new)
            assertEquals(listOf(1, 1), one.restore(file).let { listOf(it.added, it.alreadyThere) })
            assertEquals(setOf(photo(1).transactionId, photo(2).transactionId), one.store.mms.values.map { it.transactionId }.toSet())
            assertEquals(photo(3 - gone).transactionId, one.store.mms.getValue(left).transactionId)
            for ((id, row) in one.store.mms) assertContentEquals(picture(10, if (row.transactionId == photo(1).transactionId) 1 else 2), one.store.picturesOf(id).single())
            assertEquals(2, one.restore(file).alreadyThere)
        }
        // The name that another app gave may come twice.
        val other = FakePhone().apply { store.add(photo(1).copy(transactionId = "T1", messageId = "S1"), picture(10, 1)) }
        assertEquals(1, other.restore(FakePhone().apply { store.add(photo(1).copy(transactionId = "T1"), picture(10, 1)) }.write()).added)
    }

    @Test fun `the key of an MMS without an id does not need the address table`() {
        val sent = mms(1, id = null).copy(box = Box.SENT, addresses = listOf(MmsAddress("insert-address-token", 137), MmsAddress("+91 90000 12345", 151)), recipients = listOf("9000012345"))
        val key = MessageKey.of(sent)
        assertEquals(key, MessageKey.of(sent.copy(recipients = emptyList())))
        assertEquals(key, MessageKey.of(sent.copy(addresses = emptyList())))
        val nobody = sent.copy(addresses = emptyList(), recipients = emptyList())
        assertEquals(MessageKey.of(nobody), MessageKey.of(nobody.copy(recipients = listOf("UNKNOWN_SENDER")))) // as Android gives it back
    }

    @Test fun `a later restore fills in the pictures that were left out`() = runBlocking {
        val old = old().apply { store.add(mms(50, id = null), picture(5_000, 50)) }
        val phone = FakePhone()
        phone.restore(old.write(pictures = false))
        assertEquals(0, phone.store.pictures.size)
        val file = old.write()
        assertEquals(6, Restorer(phone.store, phone.content::mergeMarks).preview(feed(file)).fillable)
        assertEquals(RestoreProgress(1_006, alreadyThere = 1_006, filled = 6), phone.restore(file))
        assertEquals(0, Restorer(phone.store, phone.content::mergeMarks).preview(feed(file)).fillable)
        assertEquals(6, phone.store.mms.size)
        assertContentEquals(picture(5_000, 3), phone.store.picturesOf(phone.store.mms.keys.elementAt(3)).single())
        assertContentEquals(picture(5_000, 50), phone.store.picturesOf(phone.store.mms.keys.last()).single())
        phone.restore(file)
        assertEquals(6, phone.store.pictures.size)
    }
}
