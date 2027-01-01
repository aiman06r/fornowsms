package com.dhananjaytech.messages.data

import com.dhananjaytech.messages.data.db.Source
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.Folder
import com.dhananjaytech.messages.model.RuleCondition
import com.dhananjaytech.messages.model.SearchQuery
import com.dhananjaytech.messages.model.SimFilter
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.SortRule
import androidx.paging.testing.asSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpeedTest : DataTest() {
    private fun fill(count: Int) {
        phone.db.beginTransaction()
        repeat(count) { i ->
            val at = NOW - i * MIN
            when {
                i % 10 == 0 -> phone.sms("VM-HDFCBK-S", "OTP ${100_000 + i} for login", at, sim = 1)
                i % 10 < 4 -> phone.sms("AD-HDFCBK-S", "Rs.${i % 5_000 + 1}.00 debited XX1234 to Ravi", at, sim = 2)
                i % 10 < 6 -> phone.sms("VM-SHOP${(i % 900).toString().padStart(3, 'A')}-P", "Big sale number $i", at)
                // One very long chat.
                i % 10 == 6 -> phone.sms("+919876500000", "message number $i about dinner", at, incoming = i % 20 == 6)
                else -> phone.sms("+9198${(10_000_000 + i % 1_500)}", "hello number $i", at)
            }
        }
        phone.db.setTransactionSuccessful()
        phone.db.endTransaction()
    }

    /** Times on this computer. A phone is several times slower, so the limits are far below what a person would notice. */
    @Test fun aHundredThousandMessages() = test(seconds = 240) {
        fill(100_000)
        val times = LinkedHashMap<String, Long>()
        suspend fun <T> time(name: String, block: suspend () -> T): T { val from = System.nanoTime(); return block().also { times[name] = (System.nanoTime() - from) / 1_000_000 } }
        coroutineScope {
            val from = System.nanoTime()
            val import = async(Dispatchers.IO) { data.syncer.sync() }
            while (data.conversations.top(ConversationFilter(), 20).first().size < 10) delay(5)
            times["first chats on screen"] = (System.nanoTime() - from) / 1_000_000
            import.await()
            times["whole import"] = (System.nanoTime() - from) / 1_000_000
        }
        assertEquals(100_000, total())
        println("SPEED " + org.robolectric.shadows.ShadowLog.getLogsForTag("MessagesIndex").last().msg)
        val filter = ConversationFilter()
        val long = data.conversations.findOrCreate(listOf("+919876500000"))
        // Twice, so that loading classes is not measured.
        repeat(2) {
            time("chat list, first page") { data.conversations.paged(filter).asSnapshot { } }
            time("one tab, first page") { data.conversations.paged(ConversationFilter(category = CategoryId.OFFERS)).asSnapshot { } }
            time("unread counts") { data.categories.unreadCounts().first() }
            time("chat of 10,000, first page") { data.messages.paged(long).asSnapshot { } }
            time("search, rare word") { data.search.search(SearchQuery("61236")).asSnapshot { } }
            time("search, common word") { data.search.search(SearchQuery("number")).asSnapshot { } }
            time("count, common word") { data.search.count(SearchQuery("number")).first() }
            time("rule preview") { data.categories.preview(SortRule("r", CategoryId.OFFERS, listOf(RuleCondition.BodyContains("dinner")))).first() }
            time("new message") { data.arrival(Ref(Source.SMS, phone.sms("+919876500000", "new $it", NOW + it))) }
            time("comparison without changes") { data.syncer.sync() }
        }
        time("delete a chat of 10,000") { data.conversations.apply(setOf(long), ConversationAction.DELETE) }
        time("undo it") { data.undo.undo(data.undo.pending.value!!.id) }
        println("SPEED " + times.entries.joinToString("; ") { "${it.key} ${it.value} ms" })
        listOf("chat list, first page", "one tab, first page", "unread counts", "chat of 10,000, first page", "search, rare word", "new message").forEach { assertTrue(times.getValue(it) < 300, "$it: ${times[it]} ms") }
        listOf("search, common word", "count, common word", "rule preview", "comparison without changes").forEach { assertTrue(times.getValue(it) < 2_000, "$it: ${times[it]} ms") }
    }

    /** Reminders look at their neighbours again for every group that is read. This is four months of a person who buys and pays a lot. */
    @Test fun manyParcelsAndBills() = test(seconds = 240) {
        val hour = 60 * MIN
        repeat(1_500) { i ->
            phone.sms("VM-DLVRY-S", "Your parcel A${1_000 + i} is sent", NOW - i * hour * 115 / 60)
            phone.sms("VM-DLVRY-S", if (i % 2 == 0) "Your parcel A${1_000 + i} is delivered" else "Your parcel is delivered", NOW - i * hour * 115 / 60 + 20 * MIN)
            phone.sms("VM-HDFCBK-S", "Rs.${i % 300 + 1} debited XX1234 to Airtel", NOW - i * hour * 115 / 60 + 30 * MIN)
            if (i % 5 == 0) phone.sms("VM-AIRTEL-S", "Your bill of Rs.${i % 300 + 1}", NOW - i * hour * 115 / 60)
        }
        val from = System.nanoTime()
        data.syncer.sync()
        println("SPEED " + org.robolectric.shadows.ShadowLog.getLogsForTag("MessagesIndex").last().msg)
        val one = System.nanoTime()
        data.arrival(Ref(Source.SMS, phone.sms("VM-DLVRY-S", "Your parcel A9999 is sent", NOW + 1)))
        data.arrival(Ref(Source.SMS, phone.sms("VM-HDFCBK-S", "Rs.7 debited XX1234 to Airtel", NOW + 2)))
        println("SPEED many reminders ${(one - from) / 1_000_000} ms; two new messages ${(System.nanoTime() - one) / 1_000_000} ms")
        assertTrue(System.nanoTime() - one < 2_000_000_000)
    }

    /** With one letter half of all messages are hits. To sort them for each page took most of the time. */
    @Test fun aCommonWordIsNotSorted() = test(seconds = 240) {
        fill(6_000)
        data.syncer.sync()
        val seen = ConcurrentHashMap.newKeySet<String>()
        statements = seen
        val found = data.search.search(SearchQuery("n")).asSnapshot { }.map { it.message.id }
        statements = null
        assertTrue(seen.none { "COUNT(*) FROM ( SELECT" in it }, "Room counts all hits")
        val page = seen.first { "message_fts MATCH" in it && "ORDER BY" in it }
        val plan = data.db.openHelper.readableDatabase.query("EXPLAIN QUERY PLAN $page").use { c -> buildList { while (c.moveToNext()) add(c.getString(3)) } }
        assertTrue(plan.none { "ORDER BY" in it }, "$plan")
        val newest = rows("SELECT providerId FROM message m JOIN message_fts f ON f.rowid = m.`row` WHERE f.body LIKE '% n%' ORDER BY m.at DESC, m.`row` DESC LIMIT ${found.size}")
        assertEquals(newest, found.map { it.value.substringAfter(':') })
    }

    /** Runs what the screens run and asks SQLite how it finds the rows. No list may read or sort a whole table. */
    @Test fun everyScreenUsesAnIndex() = test(seconds = 240) {
        fill(500)
        val seen = ConcurrentHashMap.newKeySet<String>()
        statements = seen
        data.syncer.sync()
        data.syncer.sync(onlyIfChanged = true)
        val chat = inbox().first()
        data.categories.messageCounts().first()
        for (sim in listOf(SimFilter.All, SimFilter.One(SimId(1)))) {
            data.conversations.paged(ConversationFilter(sim = sim)).asSnapshot { }
            data.conversations.paged(ConversationFilter(category = CategoryId.OFFERS, sim = sim)).asSnapshot { }
            data.conversations.paged(ConversationFilter(folder = Folder.ARCHIVE, sim = sim)).asSnapshot { }
            data.conversations.top(ConversationFilter(pinned = true, sim = sim), 20).first()
            data.categories.unreadCounts(sim).first()
            data.search.search(SearchQuery("hello", sim = sim, minAmount = Money(100))).asSnapshot { }
        }
        data.conversations.paged(ConversationFilter(folder = Folder.BIN)).asSnapshot { }
        data.conversations.conversation(chat.id).first()
        data.conversations.siblings(chat.id).first()
        data.messages.paged(chat.id).asSnapshot { }
        data.messages.message(chat.last!!.id).first()
        data.messages.indexOf(chat.id, chat.last!!.id)
        data.messages.starred().asSnapshot { }
        data.money.recent(5).first()
        data.money.entries(null).asSnapshot { }
        data.arrival(Ref(Source.SMS, phone.sms("+919876500000", "new", NOW + 1)))
        data.cleanUp.purge()
        data.cleanUp.nextCodeAt()
        statements = null
        val bad = seen.filter { it.trimStart().startsWith("SELECT", true) && "sqlite_master" !in it && "room_table" !in it }.mapNotNull { sql ->
            val plan = data.db.openHelper.readableDatabase.query("EXPLAIN QUERY PLAN $sql").use { c -> buildList { while (c.moveToNext()) add(c.getString(3)) } }
            // Search sorts its hits by date, and nothing else.
            val search = "message_fts" in sql
            // No lists: the senders of some chats, and the messages that must be read again. Both sort only the few they found.
            val few = "GROUP BY conversation, address" in sql || "WHERE engine = -1" in sql
            // "SCAN x USING INDEX" walks an index in order and stops at the page's end. Only big tables matter.
            val slow = plan.filter { step ->
                val table = Regex("""^SCAN (?:TABLE )?(message|conversation|money_entry|m)\b""").containsMatchIn(step) && "INDEX" !in step
                table || (!search && !few && plan.none { "index_conversation_chat" in it } && "USE TEMP B-TREE FOR ORDER BY" in step && Regex("FROM `?(message|conversation|money_entry)").containsMatchIn(sql))
            }
            if (slow.isEmpty()) null else "$sql\n    $plan"
        }
        assertTrue(seen.size > 20, "statements seen: ${seen.size}")
        assertEquals("", bad.joinToString("\n"))
    }
}
