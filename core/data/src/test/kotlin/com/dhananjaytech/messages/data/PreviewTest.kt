package com.dhananjaytech.messages.data

import com.dhananjaytech.messages.data.db.Source
import com.dhananjaytech.messages.data.index.Indexer
import com.dhananjaytech.messages.data.index.Syncer
import com.dhananjaytech.messages.model.BlockKind
import com.dhananjaytech.messages.model.BlockRule
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.RuleCondition
import com.dhananjaytech.messages.model.SortRule
import com.dhananjaytech.messages.model.settings.LockScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The notification of a new SMS is made from [DataLayer.preview]. It must say what the index says a moment later. */
class PreviewTest : DataTest() {
    private val texts = listOf(
        "are you there?", "OTP 482916", "Rs.450 debited XX1234 to Zomato", "Rs.7 debited XX1234 to Ravi", "Your bill of Rs.699 is due on 2026-12-28", "Your parcel A9999 is sent",
        "big sale today", "maybe a big sale", "you won the lottery", "maybe a lottery", "service notice", "PNR 1234567890 to Mumbai", "casino night", "see http://x.example", "नमस्ते 😀",
    )
    private val senders = listOf("+919876500001", "9876500002", "+919876500003", "+919876500004", "+919876500005", "+919876500006", "+919876500007", "VM-HDFCBK-S", "AD-MYNTRA-P", "VM-DLVRY-S", "JD-NEWONE-T", "56161", "Unknown sender")
    private fun number(i: Int) = "+91987650000$i"

    private suspend fun preview(sender: String, body: String, at: Long) = data.preview(sender, body, null, at, at, 1)

    /** What telephony reads of the chat; the rest of `preview`'s answer is empty, because it costs time. */
    private fun Conversation.plain() = listOf(id, title, kind, participants, category, unreadCount, muted, blocked, canReply)
    private fun Message.plain() = copy(id = MessageId(""))

    private suspend fun prepare() {
        data.ownCopy.restoreIfNew()
        data.syncer.sync()
    }

    @Test fun previewSaysWhatTheIndexSays() = test(120) {
        val people = FakeContacts.install()
        org.robolectric.Shadows.shadowOf(context as android.app.Application).grantPermissions(android.Manifest.permission.READ_CONTACTS)
        people.people["98765 00001"] = "Asha"
        prepare()
        data.syncer.refreshContacts()
        var at = NOW - DAY
        suspend fun arrive(sender: String, body: String) = data.arrival(Ref(Source.SMS, phone.sms(sender, body, ++at)))!!
        for (i in 1..7) arrive(number(i), "hello")
        arrive("VM-HDFCBK-S", "Rs.1 debited XX1234 to Ravi"); arrive("AD-MYNTRA-P", "sale")
        // What the user can have chosen.
        data.spam.save(BlockRule("n", BlockKind.NUMBER, number(3)))
        data.spam.save(BlockRule("w", BlockKind.WORD, "casino"))
        data.spam.save(BlockRule("a", BlockKind.NUMBER, number(1), allow = true))
        data.categories.saveRule(SortRule("r", CategoryId.TRAVEL, listOf(RuleCondition.BodyContains("parcel"))))
        data.categories.saveRule(SortRule("s", CategoryId.OFFERS, listOf(RuleCondition.SenderIs("hdr:NEWONE"))))
        fun chat(i: Int) = setOf(ConversationId("tel:" + number(i)))
        data.conversations.apply(chat(4), ConversationAction.MUTE)
        data.conversations.apply(chat(4), ConversationAction.ARCHIVE)
        data.conversations.apply(chat(5), ConversationAction.ARCHIVE)
        data.conversations.apply(chat(5), ConversationAction.PIN)
        data.conversations.move(chat(6), CategoryId.OFFERS, always = false)
        data.settings.update { it.copy(lock = it.lock.copy(scope = LockScope.CHOSEN_CHATS, chats = chat(7))) }

        val wrong = mutableListOf<String>()
        for (round in 1..2) for (sender in senders) for (body in texts) {
            val text = "$body $round"
            at++
            val rows = total()
            val early = assertNotNull(preview(sender, text, at), "$sender $text")
            assertEquals(rows, total(), "nothing is written")
            val calls = intel.calls
            val late = data.arrival(Ref(Source.SMS, phone.sms(sender, text, at)))!!
            assertEquals(calls, intel.calls, "the engine read it a second time")
            if (early.conversation.plain() != late.conversation.plain()) wrong += "$sender / $text\n  early ${early.conversation.plain()}\n  late  ${late.conversation.plain()}"
            if (early.message.plain() != late.message.plain()) wrong += "$sender / $text\n  early ${early.message.plain()}\n  late  ${late.message.plain()}"
        }
        assertEquals("", wrong.take(5).joinToString("\n"), "${wrong.size} differences")
    }

    /** The reading of the notification serves the index once. Whatever comes after it is read again. */
    @Test fun theSameTextAgainIsReadAgain() = test {
        prepare()
        suspend fun runs(block: suspend () -> Unit): Int { val before = intel.calls; block(); return intel.calls - before }
        preview("+919876500001", "hello", NOW)
        assertEquals(0, runs { data.arrival(Ref(Source.SMS, phone.sms("+919876500001", "hello", NOW))) })
        assertEquals(1, runs { data.arrival(Ref(Source.SMS, phone.sms("+919876500001", "hello", NOW))) }, "also in the same moment")
        preview("+919876500001", "hello", NOW + 1)
        assertEquals(1, runs { data.arrival(Ref(Source.SMS, phone.sms("+919876500001", "hello", NOW + 2))) }, "another time")
    }

    @Test fun previewDoesNotAskForTheDraft() = test {
        prepare()
        val chat = data.arrival(Ref(Source.SMS, phone.sms(number(1), "hello", NOW - MIN)))!!.conversation.id
        data.drafts.save(chat, com.dhananjaytech.messages.model.Draft("not sent yet", emptyList()))
        val log = java.util.Collections.synchronizedList(ArrayList<String>())
        statements = log
        val early = preview(number(1), "hello again", NOW)!!
        statements = null
        assertEquals(chat, early.conversation.id)
        assertNull(early.conversation.last)
        assertTrue(log.isNotEmpty() && log.none { "draft" in it.substringAfter("FROM", "").substringBefore("WHERE") }, log.toString())
    }

    @Test fun previewDoesNotWaitForAChangeOfTheIndex() = test {
        prepare()
        restart()
        prepare()
        val indexer = DataLayer::class.java.getDeclaredField("indexer").apply { isAccessible = true }.get(data) as Indexer
        val gate = CompletableDeferred<Unit>()
        val inside = CompletableDeferred<Unit>()
        val long = CoroutineScope(Dispatchers.IO).launch { indexer.change { inside.complete(Unit); gate.await() } }
        inside.await()
        val early = preview(number(1), "OTP 482916", NOW)
        gate.complete(Unit)
        long.join()
        assertEquals(CategoryId.OTP, early?.conversation?.category)
    }

    @Test fun anotherOrderOfTimesIsLeftToTheIndex() = test {
        prepare()
        data.arrival(Ref(Source.SMS, phone.sms(number(1), "later", NOW + MIN)))
        assertNull(preview(number(1), "earlier", NOW))
    }

    /** Before the user's rules are back, nobody can say what is blocked. */
    @Test fun aNewDatabaseIsLeftToTheIndex() = test {
        assertNull(data.db.user().meta(Syncer.IMPORTED))
        assertNull(preview(number(1), "hello", NOW))
    }

    /** Median times on this computer, for docs/build/speed/NOTIFY.md. No phone, and no limit. */
    @Test fun timesOfBothWays() = test(120) {
        prepare()
        repeat(3_000) { phone.sms(senders[it % senders.size], texts[it % texts.size] + " $it", NOW - DAY + it) }
        data.syncer.sync()
        val early = ArrayList<Long>(); val late = ArrayList<Long>()
        repeat(200) {
            val body = texts[it % texts.size] + " new $it"; val sender = senders[it % senders.size]; val at = NOW + it
            val a = System.nanoTime()
            assertNotNull(preview(sender, body, at))
            val b = System.nanoTime()
            val id = phone.sms(sender, "$body!", at)
            val c = System.nanoTime()
            data.arrival(Ref(Source.SMS, id))
            early += b - a; late += System.nanoTime() - c
        }
        fun List<Long>.median() = sorted()[size / 2] / 1_000
        println("NOTIFY 3,000 messages, median: preview ${early.drop(50).median()} µs, index ${late.drop(50).median()} µs")
        assertTrue(early.isNotEmpty())
    }

    @Test fun statementsOfBothWays() = test {
        prepare()
        data.arrival(Ref(Source.SMS, phone.sms(number(1), "hello", NOW)))
        fun count(list: Collection<String>) = list.count { it.startsWith("SELECT") } to list.count { it.startsWith("INSERT") || it.startsWith("UPDATE") || it.startsWith("DELETE") }
        val first = java.util.concurrent.ConcurrentLinkedQueue<String>()
        statements = first
        preview(number(1), "OTP 482916", NOW + 1)
        val second = java.util.concurrent.ConcurrentLinkedQueue<String>()
        statements = second
        data.arrival(Ref(Source.SMS, phone.sms(number(1), "OTP 482917", NOW + 2)))
        statements = null
        println("NOTIFY statements (reads, writes): preview ${count(first)}, index ${count(second)}")
        assertEquals(0, count(first).second, "$first")
        assertTrue(count(first).first < count(second).first / 2)
    }
}
