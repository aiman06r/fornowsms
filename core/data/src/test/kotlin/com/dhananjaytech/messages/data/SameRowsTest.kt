package com.dhananjaytech.messages.data

import com.dhananjaytech.messages.data.db.Source
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.Folder
import com.dhananjaytech.messages.model.MessageAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.junit.Test
import java.util.Collections
import java.util.Random
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The short ways through the index give the same rows as the long ones. */
class SameRowsTest : DataTest() {
    private val people = listOf("+919876500001", "+919876500002", "9876500003", "+919876500004", "56161")
    private val companies = listOf("VM-HDFCBK-S", "AD-HDFCBK-T", "AD-MYNTRA-P", "VM-DLVRY-S", "VM-AIRTEL-S", "JD-NEWONE-T")
    private val texts = listOf(
        "are you there?", "OTP 482916", "Rs.450 debited XX1234 to Zomato. Rs.900", "Rs.7 debited XX9876 to Ravi", "Your bill of Rs.699 is due on 2026-12-28", "Your parcel A9999 is sent",
        "Your parcel A9999 is delivered", "big sale today", "maybe a big sale", "you won the lottery", "service notice", "PNR 1234567890 to Mumbai on 2026-12-30", "see http://x.example",
    )

    private fun chats() = rows("SELECT * FROM conversation ORDER BY id, sim, binned")
    private fun places() = rows("SELECT `row`, body, conversation, category, ruleWhy, read, binned FROM message ORDER BY `row`")

    /** Works out every chat from all its messages: nothing may change. */
    private suspend fun check(done: List<String>) {
        val chats = chats(); val places = places()
        indexer.change { indexer.summarise(data.db.messages().allConversations() + rows("SELECT DISTINCT id FROM conversation")) }
        val last = done.takeLast(6).joinToString(" / ")
        assertEquals(places().joinToString("\n"), places.joinToString("\n"), last)
        assertEquals(chats().joinToString("\n"), chats.joinToString("\n"), last)
    }

    @Test fun whatTheUserAndThePhoneDoOne() = manyThings(1)
    @Test fun whatTheUserAndThePhoneDoTwo() = manyThings(2)
    @Test fun whatTheUserAndThePhoneDoThree() = manyThings(3)

    private fun manyThings(seed: Long) = test(180) {
        val r = Random(seed)
        fun <T> any(list: List<T>) = list[r.nextInt(list.size)]
        val names = FakeContacts.install()
        org.robolectric.Shadows.shadowOf(context as android.app.Application).grantPermissions(android.Manifest.permission.READ_CONTACTS)
        val group = phone.thread(people[0], people[1])
        var now = NOW - 5 * DAY
        /** Mostly new, sometimes older than others, sometimes at the same time. */
        fun time(): Long = when (r.nextInt(6)) { 0 -> now - r.nextInt(300) * MIN; 1 -> now; 2 -> NOW - 200 * DAY - r.nextInt(100) * DAY; else -> { now += MIN; now } }
        fun arrives(): Long {
            val at = time()
            return if (r.nextInt(6) == 0) any(people.take(2)).let { phone.sms(it, any(texts), at, incoming = r.nextInt(3) != 0, read = r.nextBoolean(), sim = 1 + r.nextInt(2), thread = group) }
            else if (r.nextInt(2) == 0) phone.sms(any(people), any(texts), at, incoming = r.nextInt(3) != 0, read = r.nextBoolean(), sim = 1 + r.nextInt(2))
            else phone.sms(any(companies), any(texts), at, read = r.nextBoolean(), sim = 1 + r.nextInt(2))
        }
        repeat(60) { arrives() }
        data.syncer.sync()
        val done = ArrayList<String>()
        check(done + "first read")
        var draft = 0L
        repeat(150) {
            val folder = any(listOf(Folder.INBOX, Folder.INBOX, Folder.INBOX, Folder.ARCHIVE, Folder.BIN))
            val list = inbox(folder = folder) + if (folder == Folder.INBOX) inbox(CategoryId.SPAM) else emptyList()
            val some = if (list.isEmpty()) emptySet() else List(1 + r.nextInt(3)) { any(list).id }.toSet()
            suspend fun act(action: ConversationAction) { done += "$action $some"; data.conversations.apply(some, action) }
            when (r.nextInt(26)) {
                in 0..5 -> { val id = arrives(); done += "arrives $id"; data.arrival(Ref(Source.SMS, id)) }
                in 6..7 -> { done += "several arrive"; repeat(1 + r.nextInt(9)) { arrives() }; data.syncer.sync() }
                8 -> act(ConversationAction.MARK_READ)
                9 -> act(ConversationAction.MARK_UNREAD)
                10 -> act(any(listOf(ConversationAction.PIN, ConversationAction.UNPIN, ConversationAction.MUTE, ConversationAction.UNMUTE)))
                11 -> act(any(listOf(ConversationAction.ARCHIVE, ConversationAction.UNARCHIVE)))
                12 -> act(if (folder == Folder.BIN) ConversationAction.RESTORE else ConversationAction.DELETE)
                13 -> act(any(listOf(ConversationAction.SPAM, ConversationAction.NOT_SPAM)))
                14 -> act(any(listOf(ConversationAction.BLOCK, ConversationAction.UNBLOCK)))
                15 -> any(listOf(CategoryId.OFFERS, CategoryId.MONEY, CategoryId.PERSONAL)).let { to -> val always = r.nextInt(3) == 0; done += "move $some $to $always"; data.conversations.move(some, to, always) }
                in 16..17 -> data.undo.pending.value?.let { done += "undo ${it.kind}"; data.undo.undo(it.id) }
                18 -> list.filter { it.last != null }.takeIf { it.isNotEmpty() }?.let { own ->
                    val message = any(own).last!!
                    val action = if (folder == Folder.BIN) MessageAction.RESTORE else any(listOf(MessageAction.DELETE, MessageAction.STAR, MessageAction.MARK_READ))
                    done += "$action ${message.id}"
                    data.messages.apply(setOf(message.id), action)
                }
                19 -> some.firstOrNull()?.let { done += "draft $it"; clock.time++; data.drafts.save(it, if (draft++ % 2 == 0L) Draft("I will") else null) }
                20 -> { done += "draft to a new person"; clock.time++; data.drafts.save(data.conversations.findOrCreate(listOf("+91987651000${r.nextInt(3)}")), if (r.nextInt(3) == 0) null else Draft("hello")) }
                21 -> { val id = 1 + r.nextInt(phone.count()); done += "$id goes in another app"; phone.remove(id.toLong()); data.syncer.sync() }
                22 -> { val id = 1 + r.nextInt(phone.count()); done += "$id is read in another app"; phone.db.execSQL("UPDATE sms SET read = 1 - read WHERE _id = $id AND type = 1"); data.syncer.sync() }
                23 -> { val who = any(people); done += "contact $who"; if (names.people.remove(who) == null) names.people[who] = "Asha"; data.syncer.refreshContacts() }
                24 -> {
                    done += "outbox"
                    val who = any(people.take(2))
                    val id = draft++ + 1_000
                    outbox[id] = OutboxMessage(id, ConversationId(indexer.senders.chat(who)), who, "on my way $id", ++now, null, DeliveryState.SENDING)
                    data.changed(Ref(Source.OUTBOX, id))
                    if (r.nextBoolean()) { val stored = phone.sms(who, "on my way $id", now, incoming = false); data.changed(Ref(Source.SMS, stored), was = Ref(Source.OUTBOX, id)); outbox.remove(id) }
                }
                else -> { done += "restart"; restart(); data.syncer.sync(onlyIfChanged = true) }
            }
            check(done)
        }
    }

    /** The first work of a new process can be a count, before any list has asked for the contacts. */
    @Test fun aSavedPersonIsKnownFromTheFirstMoment() = test {
        FakeContacts.install().people["+919876500001"] = "Asha"
        org.robolectric.Shadows.shadowOf(context as android.app.Application).grantPermissions(android.Manifest.permission.READ_CONTACTS)
        repeat(2) { phone.sms("+919876500001", "big sale $it", NOW - it * MIN) }
        data.syncer.refreshContacts()
        data.syncer.sync()
        assertEquals(CategoryId.PERSONAL, inbox().single().category)
        restart()
        indexer.change { indexer.summarise(data.db.messages().allConversations()) }
        assertEquals(CategoryId.PERSONAL, inbox().single().category)
    }

    @Test fun aBlockedPersonIsBlockedInTheirGroupsAtOnce() = test {
        val group = phone.thread(people[0], people[1])
        phone.sms(people[1], "are you there?", NOW - 3 * MIN, thread = group)
        phone.sms(people[0], "see you", NOW - 2 * MIN, thread = group)
        phone.sms(people[0], "see you", NOW - MIN)
        data.syncer.sync()
        val before = places()
        data.conversations.apply(setOf(inbox().first { !it.id.value.startsWith("g:") }.id), ConversationAction.BLOCK)
        check(listOf("block"))
        data.undo.undo(data.undo.pending.value!!.id)
        check(listOf("undo"))
        assertEquals(before, places())
    }

    // ---- A new engine

    private fun many(count: Int) = repeat(count) { i ->
        val at = NOW - i * 61 * MIN
        when (i % 9) {
            0 -> phone.sms("VM-HDFCBK-S", "Rs.${i + 1} debited XX1234 to ${listOf("Ravi", "Zomato", "Amit")[i % 3]}. Rs.${9_000 + i}", at)
            1 -> phone.sms("AD-MYNTRA-P", "big sale number $i", at)
            2 -> phone.sms("VM-DLVRY-S", "Your parcel A${1_000 + i / 40} is sent", at)
            3 -> phone.sms("VM-HDFCBK-S", "OTP ${100_000 + i}", at)
            4 -> phone.sms("VM-AIRTEL-S", "Your bill of Rs.${100 + i} is due on 2026-12-28 for XX5678", at)
            else -> phone.sms("+91987650000${i % 4}", "text $i", at, incoming = i % 3 != 0)
        }
    }

    private fun Map<String, List<String>>.text() = entries.joinToString("\n") { (name, rows) -> "## $name\n" + rows.joinToString("\n") }
    private fun written(log: Collection<String>) = log.toList().filter { sql -> listOf("INSERT", "UPDATE", "DELETE").any(sql::startsWith) && listOf("message", "conversation", "message_fts", "money_entry", "account", "reminder").any { "`$it`" in sql || " $it " in sql } && "room_table_modification" !in sql }

    @Test fun aNewEngineThatSaysTheSameWritesNothing() = test {
        many(2_000)
        data.syncer.sync()
        val before = everything().text()
        intel.version = 2
        restart()
        intel.calls = 0
        val log = Collections.synchronizedList(ArrayList<String>())
        statements = log
        data.syncer.sync(onlyIfChanged = true)
        statements = null
        assertTrue(intel.calls >= 1_300, "${intel.calls} messages read again")
        // The accounts are found again from nothing.
        assertEquals(emptyList(), written(log).filter { "account" !in it.substringBefore("SET").substringBefore("VALUES").substringBefore("WHERE").substringBefore("(") })
        assertEquals(before, everything().text())
        assertTrue(inbox().filter { it.last!!.outgoing.not() }.all { it.last!!.insight!!.engineVersion == 2 })
        // And only once.
        restart()
        intel.calls = 0
        data.syncer.sync()
        assertTrue(intel.calls < 50, "${intel.calls} messages read again")
        assertEquals(before, everything().text())
    }

    @Test fun aNewEngineThatIsStoppedGoesOnAndEndsLikeAFirstRead() = test(120) {
        many(4_000)
        data.syncer.sync()
        intel.version = 2
        intel.names = { if (it.counterparty == "Amit") it.copy(counterparty = "Amit Shah") else it }
        intel.facts = { text -> if ("sale number" in text && text.endsWith("7")) MessageKind.SERVICE to Detail.Offer("Shoes", null, null) else null }
        restart()
        coroutineScope {
            val reading = launch(Dispatchers.IO) { data.syncer.sync() }
            withTimeout(60_000) { while (data.db.user().meta("readUntil") == null) delay(1) }
            reading.cancelAndJoin()
        }
        assertNotNull(data.db.user().meta("readUntil"), "stopped in the middle")
        // A message comes before the reading goes on.
        val id = phone.sms("+919876500001", "in between", NOW + 1)
        restart()
        intel.calls = 0
        data.arrival(Ref(Source.SMS, id))
        data.syncer.sync()
        assertTrue(intel.calls < 3_000, "${intel.calls} messages read again, the first part was done")
        assertNull(data.db.user().meta("readUntil"))
        val updated = everything()
        dbName = "fresh-$dbName"
        restart()
        data.syncer.sync()
        assertEquals(4_001, total())
        assertEquals(everything().text(), updated.text())
    }

    @Test fun anUpdateLeavesWhatTheUserDid() = test {
        many(300)
        data.syncer.sync()
        val offers = inbox(CategoryId.OFFERS).first()
        data.conversations.apply(setOf(offers.id), ConversationAction.PIN)
        data.messages.apply(setOf(offers.last!!.id), MessageAction.STAR)
        data.conversations.apply(setOf(inbox(CategoryId.OTP).first().id), ConversationAction.DELETE)
        val before = everything().text()
        intel.version = 2
        restart()
        data.syncer.sync()
        assertEquals(before, everything().text())
    }

    /** The columns for the AI model: its answer belongs to the words and not to our engine. */
    @Test fun whatTheModelReadStaysUntilTheWordsChange() = test {
        phone.sms("VM-HDFCBK-S", "Rs.10.00 debited from a/c XX1234 to Amit. Bal Rs.900", NOW)
        val picture = phone.mmsWaiting("+919876500001", NOW / 1000)
        data.syncer.sync()
        suspend fun model(source: Int) = rows("SELECT model, model_reading FROM message WHERE source = $source").single()
        assertEquals("0|-", model(Source.SMS))
        data.db.openHelper.writableDatabase.execSQL("UPDATE message SET model = 3, model_reading = 'a payment'")
        intel.version = 2
        intel.names = { it.copy(counterparty = "Amit Shah") }
        restart()
        data.syncer.sync()
        assertEquals("Amit Shah", data.money.recent(1).first().single().counterparty)
        assertEquals("3|a payment", model(Source.SMS))
        assertEquals("3|a payment", model(Source.MMS))
        phone.mmsArrived(picture, "our garden")
        data.syncer.sync()
        assertEquals("0|-", model(Source.MMS))
    }

    // ---- A start

    /** Each SMS can start a new process, and to compare everything each time only makes the phone warm. */
    @Test fun aStartComparesOnlyWhenTheNumbersAskForIt() = test {
        repeat(30) { phone.sms("+919876500001", "text $it", NOW - it * MIN, read = it > 3) }
        val sent = phone.sms("+919876500001", "answer", NOW - 90 * MIN, incoming = false)
        data.syncer.sync()
        suspend fun lists(): Int { restart(); phone.lists = 0; data.syncer.sync(onlyIfChanged = true); return phone.lists }
        assertEquals(0, lists())
        phone.db.execSQL("UPDATE sms SET status = 0 WHERE _id = $sent")
        assertEquals(0, lists(), "the numbers are equal")
        assertEquals(DeliveryState.DELIVERED, texts(inbox().single()).single { it.body == "answer" }.state)
        phone.sms("+919876500001", "while away", NOW)
        assertEquals(2, lists())
        assertEquals(32, total())
        phone.db.execSQL("UPDATE sms SET read = 1 WHERE body = 'while away'")
        assertEquals(2, lists())
        assertEquals(4, inbox().single().unreadCount)
        phone.remove(5)
        assertEquals(2, lists())
        assertEquals(31, total())
        assertEquals(0, lists())
        boots++
        assertEquals(2, lists(), "the phone was started again")
        clock.time += DAY + MIN
        assertEquals(2, lists(), "once a day")
        // A loss that is not sure yet must be looked at by the next process too.
        phone.db.execSQL("DELETE FROM sms")
        assertEquals(2, lists())
        assertEquals(31, total())
        assertEquals(2, lists())
    }

    @Test fun contactsAreReadAgainOnlyWhenOneChanged() = test {
        val names = FakeContacts.install()
        org.robolectric.Shadows.shadowOf(context as android.app.Application).grantPermissions(android.Manifest.permission.READ_CONTACTS)
        names.people["+919876500001"] = "Asha"; names.people["+919876500002"] = "Ravi"; names.changedAt = 5
        phone.sms("+919876500001", "hello", NOW)
        data.syncer.sync()
        suspend fun reads(): Int { restart(); names.reads = 0; data.syncer.refreshContacts(onlyIfChanged = true); return names.reads }
        assertEquals(1, reads())
        assertEquals("Asha", inbox().single().title)
        assertEquals(0, reads())
        assertEquals("Asha", inbox().single().title)
        names.people["+919876500001"] = "Asha K"; names.changedAt = 6
        assertEquals(1, reads())
        assertEquals("Asha K", inbox().single().title)
        names.people.remove("+919876500001")
        assertEquals(1, reads(), "a contact is gone")
        assertEquals("+919876500001", inbox().single().title)
        names.changedAt = 0
        assertEquals(1, reads()); assertEquals(1, reads(), "a phone that does not say when is always asked")
    }
}
