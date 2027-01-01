package com.dhananjaytech.messages.data

import androidx.paging.PagingData
import androidx.paging.PagingDataEvent
import androidx.paging.PagingDataPresenter
import androidx.paging.testing.asSnapshot
import com.dhananjaytech.messages.data.db.Source
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Folder
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.SearchQuery
import com.dhananjaytech.messages.model.SimFilter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.lang.management.ManagementFactory
import java.util.Collections
import java.util.Random
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Times what a person feels, with invented messages of four years, and writes `build/reports/speed/`. The same file runs
 * on the code before and after a change: the dumps in that folder must then be equal (see docs/build/speed/DATA.md).
 * The engine is a stand-in that uses the time of the real one.
 */
class BenchTest : DataTest() {
    private val out by lazy { File("build/reports/speed").apply { mkdirs() } }
    private lateinit var report: File
    private val lastStatement = AtomicLong()

    /** Every statement with its time; also keeps the moment of the last one, to know when the lists are quiet again. */
    private inner class Log : AbstractMutableCollection<String>() {
        val all: MutableList<String> = Collections.synchronizedList(ArrayList())
        override fun add(element: String): Boolean { lastStatement.set(System.nanoTime()); return all.add(element) }
        override val size get() = all.size
        override fun iterator() = all.toList().toMutableList().iterator()
        fun reads() = all.toList().count { it.trimStart().startsWith("SELECT", true) && ours(it) }
        fun writes() = all.toList().count { (it.startsWith("INSERT", true) || it.startsWith("UPDATE", true) || it.startsWith("DELETE", true)) && ours(it) }
    }
    private fun ours(sql: String) = "room_table_modification" !in sql && "sqlite_master" !in sql && "last_insert_rowid" !in sql && "changes()" !in sql
    private fun say(line: String) { println("BENCH $line"); report.appendText(line + "\n") }
    private fun cpu() = (ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean).processCpuTime
    private fun ms(nanos: Long) = "%.2f".format(java.util.Locale.ROOT, nanos / 1e6)
    private suspend fun <T> timed(block: suspend () -> T): Pair<Long, T> { val from = System.nanoTime(); val value = block(); return System.nanoTime() - from to value }

    /** Runs it several times and says the middle time, the statements of the last run and the processor time. */
    private suspend fun step(name: String, times: Int = 7, block: suspend (Int) -> Unit) {
        val spent = ArrayList<Long>()
        val from = cpu()
        repeat(times) { spent += timed { block(it) }.first }
        val used = (cpu() - from) / times
        val log = Log(); statements = log
        block(times)
        statements = null
        say("$name | ${ms(spent.sorted()[times / 2])} ms | cpu ${ms(used)} ms | ${log.reads()} reads, ${log.writes()} writes")
    }

    private suspend fun bubbles(ids: List<com.dhananjaytech.messages.model.MessageId>) { data.reminders.forMessages(ids.toSet()).first() }

    /** Waits until no statement ran for a while. Gives the time of the last one. */
    private suspend fun quiet(pause: Long = 60): Long {
        val from = System.nanoTime()
        while (System.nanoTime() - maxOf(from, lastStatement.get()) < pause * 1_000_000) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); delay(2) }
        return lastStatement.get()
    }

    private class Shown<T : Any> : PagingDataPresenter<T>(Dispatchers.Default) {
        override suspend fun presentPagingDataEvent(event: PagingDataEvent<T>) = Unit
    }

    /** What Home collects: see InboxModel, AppNavigation and Places. */
    private class Home(val list: Shown<Conversation>, val job: Job, val emitted: ConcurrentHashMap<String, Int>, val firstRows: () -> Long?)
    private fun home(scope: CoroutineScope): Home {
        val emitted = ConcurrentHashMap<String, Int>()
        val list = Shown<Conversation>()
        var first: Long? = null
        val job = scope.launch(Dispatchers.Default) {
            fun <T> watch(name: String, flow: Flow<T>) { launch { flow.collect { emitted.merge(name, 1, Int::plus) } } }
            val all = ConversationFilter(category = CategoryId.ALL)
            launch { list.onPagesUpdatedFlow.collect { if (list.size > 0 && first == null) first = System.nanoTime() } }
            launch { data.conversations.paged(all).collectLatest { emitted.merge("list", 1, Int::plus); list.collectFrom(it) } }
            watch("count", data.conversations.count(all))
            watch("badge", data.conversations.count(ConversationFilter(unreadOnly = true, peopleOnly = true)))
            watch("categories", data.categories.categories)
            watch("unread", data.categories.unreadCounts())
            watch("content", data.home.content(SimFilter.All))
            watch("archive", data.conversations.count(ConversationFilter(Folder.ARCHIVE)))
            watch("starred", data.search.count(SearchQuery(starredOnly = true)))
            watch("bin", data.conversations.count(ConversationFilter(Folder.BIN)))
            watch("spam", data.conversations.count(ConversationFilter(category = CategoryId.SPAM)))
            // The tab beside Home, which the pager keeps ready.
            val next = ConversationFilter(category = CategoryId.PERSONAL)
            watch("next tab", data.conversations.top(next.copy(pinned = true), 100))
            watch("next tab count", data.conversations.count(next))
        }
        return Home(list, job, emitted) { first }
    }

    private val shops = listOf("MYNTRA", "SHOPPY", "DMART", "BIGBZR", "FLPKRT", "AJIOIN", "NYKAAA", "SWIGGY", "ZOMATO", "TATACQ")

    /** [count] messages of four years, newest at [NOW]. Always the same ones. */
    private fun fill(count: Int) {
        val r = Random(7)
        val step = 4 * 365 * DAY / count
        val group = phone.thread("+919876500001", "+919876500002", "+919876500003")
        val threads = HashMap<String, Long>()
        fun put(from: String, text: String, at: Long, incoming: Boolean = true, sim: Int = 1 + r.nextInt(2), thread: Long = threads.getOrPut(from) { phone.thread(from) }) {
            phone.sms(from, text, at, incoming, read = at < NOW - 20 * DAY || r.nextInt(3) == 0, sim = sim, thread = thread)
        }
        val day = java.time.format.DateTimeFormatter.ISO_LOCAL_DATE.withZone(java.time.ZoneId.of("Asia/Kolkata"))
        phone.db.beginTransaction()
        for (i in 0 until count) {
            val at = NOW - i * step - r.nextInt(60_000)
            fun on(days: Int) = day.format(java.time.Instant.ofEpochMilli(at + days * DAY))
            when (r.nextInt(100)) {
                in 0..11 -> put(if (r.nextBoolean()) "VM-HDFCBK-S" else "AD-HDFCBK-T", "${100_000 + r.nextInt(899_999)} is your OTP for login at shop $i. Do not share it.", at)
                in 12..29 -> put(if (r.nextBoolean()) "VM-HDFCBK-S" else "AD-HDFCBK-T", "Rs.${r.nextInt(5_000) + 1}.00 debited from a/c XX${if (r.nextInt(3) == 0) 1234 else 9876} to ${listOf("Ravi", "Zomato", "Airtel", "Amit", "Myntra")[r.nextInt(5)]}. Bal Rs.${r.nextInt(90_000)}. Ref $i", at)
                in 30..31 -> put("VM-HDFCBK-S", "Rs.${r.nextInt(90_000) + 1}.00 credited to a/c XX1234 by salary $i. Bal Rs.${r.nextInt(90_000)}", at)
                in 32..33 -> put("VM-AIRTEL-S", "Your bill of Rs.${r.nextInt(900) + 100} is due on ${on(10)} for XX5678", at)
                in 34..38 -> put("VM-DLVRY-S", "Your parcel A${10_000 + i / 40} is ${listOf("sent", "on the way", "delivered")[r.nextInt(3)]}", at)
                39 -> put("VM-IRCTCI-S", "PNR ${4_000_000_000 + r.nextInt(400)} train 12124 on ${on(r.nextInt(30))}, coach C2 41", at)
                in 40..56 -> put("${if (r.nextBoolean()) "VM" else "JD"}-${shops[r.nextInt(shops.size)]}-P", "Big sale number $i, up to 70% off on shoes and shirts till Sunday. Visit http://x.example/$i", at)
                in 57..61 -> put("AX-SER${(r.nextInt(300)).toString().padStart(3, 'A')}-S", "This is a service notice $i about your account.", at)
                62 -> put("+91980000${1000 + r.nextInt(400)}", "You won the lottery number $i, call now", at)
                // One very long chat.
                in 63..82 -> put("+919876500000", "message number $i about ${listOf("dinner", "the train", "mother", "school")[r.nextInt(4)]}", at, incoming = r.nextInt(2) == 0)
                in 83..85 -> put("+91987650000${1 + r.nextInt(3)}", "group talk $i", at, incoming = r.nextInt(3) != 0, thread = group)
                else -> put("+9198${10_000_000 + (r.nextGaussian() * 250).toInt().let { kotlin.math.abs(it) }}", "hello number $i, see you soon", at, incoming = r.nextInt(3) != 0)
            }
        }
        phone.db.setTransactionSuccessful()
        phone.db.endTransaction()
    }

    /** The real engine needs about 0.1 ms for a message on the Mac. */
    private fun engine() { intel.facts = { text -> if (text.isNotEmpty()) { val end = System.nanoTime() + 95_000; while (System.nanoTime() < end) Unit }; null } }

    /** It takes minutes, so it runs only with `-Pmessages.bench`. */
    @Before fun onlyWhenAsked() = assumeTrue(System.getProperty("messages.bench") == "true")

    @Before fun signals() { if (System.getProperty("messages.bench") == "true") stuck() }

    /** No new line in the report for a long time = Java stands still. The run then ends and can be started again. */
    private fun stuck() = Thread {
        val start = System.currentTimeMillis()
        while (true) { Thread.sleep(3_000); if (System.currentTimeMillis() - maxOf(start, if (::report.isInitialized) report.lastModified() else 0) > 100_000) { File(out, "stuck.txt").writeText("stuck"); Runtime.getRuntime().halt(3) } }
    }.apply { isDaemon = true; start() }

    /** The first read alone, seven times, each with a new file and new objects. */
    @Test fun firstRead() = test(seconds = 780) {
        report = File(out, "times-first.txt").apply { delete() }
        fill(25_000)
        engine()
        repeat(7) { round ->
            close(); dbName = "again-$round.db"; start()
            val from = System.nanoTime(); val used = cpu(); var ten = 0L; var hundred = 0L
            coroutineScope {
                val import = async(Dispatchers.IO) { data.syncer.sync() }
                launch(Dispatchers.Default) { data.conversations.top(ConversationFilter(), 100).first { if (it.size >= 10 && ten == 0L) ten = System.nanoTime() - from; it.size >= 100 }; hundred = System.nanoTime() - from }
                import.await()
            }
            say("round $round | 10 chats ${ms(ten)} ms | 100 chats ${ms(hundred)} ms | all ${ms(System.nanoTime() - from)} ms | cpu ${ms(cpu() - used)} ms")
            say("   " + org.robolectric.shadows.ShadowLog.getLogsForTag("MessagesIndex").last().msg)
        }
        val long = data.conversations.findOrCreate(listOf("+919876500000"))
        val old = data.db.openHelper.readableDatabase.query("SELECT providerId FROM message WHERE conversation = '${long.value}' ORDER BY at LIMIT 1 OFFSET 40").use { it.moveToFirst(); it.getLong(0) }
        step("open the long chat, as the screen does it") { coroutineScope { val shown = Shown<com.dhananjaytech.messages.model.Message>(); val job = launch { data.messages.paged(long).collectLatest { shown.collectFrom(it) } }; while (shown.size == 0) delay(1); job.cancelAndJoin() } }
        step("jump to an old hit, as the screen does it") {
            coroutineScope {
                val shown = Shown<com.dhananjaytech.messages.model.Message>()
                val job = launch { data.messages.paged(long).collectLatest { shown.collectFrom(it) } }
                val at = data.messages.indexOf(long, data.messageId(Ref(Source.SMS, old)))!!
                while (shown.size <= at) delay(1)
                while (shown.peek(at) == null) { shown[at]; delay(1) }
                job.cancelAndJoin()
            }
        }
    }

    @Test fun small() = all(25_000)
    @Test fun large() = all(100_000)
    @Test fun reminders1300() = reminders(1_300)
    @Test fun reminders10000() = reminders(10_000)

    /** [count] trips of the last weeks and one long chat. What a change of any message costs while Home is open. */
    private fun reminders(count: Int) = test(seconds = 780) {
        report = File(out, "reminders-$count.txt").apply { delete() }
        val day = java.time.format.DateTimeFormatter.ISO_LOCAL_DATE.withZone(java.time.ZoneId.of("Asia/Kolkata"))
        val rail = phone.thread("VM-IRCTCI-S"); val friend = phone.thread("+919876500000")
        phone.db.beginTransaction()
        for (i in 0 until count) phone.sms("VM-IRCTCI-S", "PNR ${4_000_000_000 + i} train 12124 on ${day.format(java.time.Instant.ofEpochMilli(NOW + (i % 60 - 20) * DAY))}, coach C2 41", NOW - 30 * DAY + i * 1_000L, sim = 1, read = true, thread = rail)
        for (i in 0 until 50) phone.sms("+919876500000", "hello $i", NOW - DAY + i, sim = 1, read = true, thread = friend)
        phone.db.setTransactionSuccessful()
        phone.db.endTransaction()
        data.syncer.sync()
        val times = if (count > 5_000) 3 else 7
        step("reminders of a page", times) { data.reminders.reminders(ReminderFilter.ALL).first().also { check(it.size == count) } }
        val ids = data.messages.paged(data.conversations.findOrCreate(listOf("+919876500000"))).asSnapshot { }.take(12).map { it.id }
        val rails = data.conversations.top(ConversationFilter(), 10).first().first { it.last!!.address == "VM-IRCTCI-S" }.id
        val trips = data.messages.paged(rails).asSnapshot { }.take(12).map { it.id }
        step("the reminders of 12 bubbles", times) { bubbles(trips) }
        step("the reminders of 12 bubbles without one", times) { bubbles(ids) }
        coroutineScope {
            statements = Log()
            val home = home(this)
            val alarms = launch(Dispatchers.Default) { data.reminders.reminders().collect { home.emitted.merge("alarms", 1, Int::plus) } }
            while (home.emitted["content"] == null || home.emitted["alarms"] == null) delay(1)
            quiet()
            val before = HashMap(home.emitted)
            val still = ArrayList<Long>(); val used = ArrayList<Long>()
            repeat(times) { i ->
                val id = phone.sms("+919876500000", "hello again $i", NOW + i, sim = 1)
                val busy = cpu(); val from = System.nanoTime()
                data.arrival(Ref(Source.SMS, id))
                // Quiet = no work: the maps of the old code need no statement.
                var last = cpu(); var end = System.nanoTime()
                while (System.nanoTime() - end < 150_000_000) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); delay(10); val now = cpu(); if (now - last > 4_000_000) end = System.nanoTime(); last = now }
                still += end - from; used += cpu() - busy
            }
            say("a message of a friend while Home is open | quiet ${ms(still.sorted()[times / 2])} ms | cpu ${ms(used.sorted()[times / 2])} ms | values: " + home.emitted.entries.sortedBy { it.key }.joinToString { "${it.key} ${it.value - (before[it.key] ?: 0)}" })
            alarms.cancelAndJoin(); home.job.cancelAndJoin()
            statements = null
        }
        File(out, "dump-reminders-$count.txt").writeText(data.reminders.reminders(ReminderFilter.ALL).first().joinToString("\n"))
    }

    private fun all(count: Int) = test(seconds = 780) {
        report = File(out, "times-$count.txt").apply { delete() }
        fill(count)
        engine()

        // 4. The first read.
        val from = System.nanoTime()
        val used = cpu()
        coroutineScope {
            val import = async(Dispatchers.IO) { data.syncer.sync() }
            launch(Dispatchers.Default) {
                val seen = data.conversations.top(ConversationFilter(), 100).first { it.size >= 100 }
                say("first read: 100 chats known | ${ms(System.nanoTime() - from)} ms | ${seen.size}")
            }
            import.await()
            say("first read: all | ${ms(System.nanoTime() - from)} ms | cpu ${ms(cpu() - used)} ms")
        }
        say("stages: " + org.robolectric.shadows.ShadowLog.getLogsForTag("MessagesIndex").last().msg)
        dump("$count-1-read")

        cold(count)
        arrivals()
        dump("$count-2-arrived")
        screens()
        dump("$count-3-same")
        changes(count)
        update(count)
    }

    /** 2. Home of a new process; the classes are loaded already, so this is the work and not the start of Java. */
    private suspend fun cold(count: Int) {
        val rows = ArrayList<Long>(); val still = ArrayList<Long>()
        val log = Log()
        repeat(6) { round ->
            close()
            val from = System.nanoTime()
            if (round == 5) statements = log else statements = Log()
            start()
            coroutineScope {
                val home = home(this)
                while (home.firstRows() == null) delay(1)
                val end = quiet()
                rows += home.firstRows()!! - from; still += end - from
                home.job.cancelAndJoin()
            }
            statements = null
        }
        say("cold Home: first rows | ${ms(rows.drop(1).sorted()[2])} ms")
        say("cold Home: all lists quiet | ${ms(still.drop(1).sorted()[2])} ms | ${log.reads()} reads")
        // Each statement again, alone, with its plan.
        val db = data.db.openHelper.readableDatabase
        val seen = log.all.toList().filter { it.trimStart().startsWith("SELECT", true) && ours(it) }
        File(out, "plans-$count.txt").writeText(seen.groupingBy { it }.eachCount().entries.joinToString("\n\n") { (sql, n) ->
            val plan = runCatching { db.query("EXPLAIN QUERY PLAN $sql").use { c -> buildList { while (c.moveToNext()) add(c.getString(3)) } } }.getOrElse { listOf(it.toString()) }
            "${n}x $sql\n" + plan.joinToString("\n") { "      $it" }
        })
        // The same while the work of a start runs: contacts, comparison, outbox, cleaning.
        val busyRows = ArrayList<Long>(); val busyStill = ArrayList<Long>(); val busyCpu = ArrayList<Long>()
        repeat(6) {
            close()
            statements = Log()
            start()
            val used = cpu(); val from = System.nanoTime()
            data.start()
            coroutineScope {
                val home = home(this)
                while (home.firstRows() == null) delay(1)
                val end = quiet(200)
                busyRows += home.firstRows()!! - from; busyStill += end - from; busyCpu += cpu() - used
                home.job.cancelAndJoin()
            }
            statements = null
        }
        say("start of the app: first rows of Home | ${ms(busyRows.drop(1).sorted()[2])} ms | everything quiet ${ms(busyStill.drop(1).sorted()[2])} ms | cpu ${ms(busyCpu.drop(1).sorted()[2])} ms")
        // A start also compares both stores.
        close(); start()
        val (first, _) = timed { data.syncer.sync() }
        say("compare after a start, nothing new | ${ms(first)} ms")
    }

    /** 1. A new message while Home is open. */
    private suspend fun arrivals() = coroutineScope {
        // No screen is open: the phone started the process for this message, or it was still there.
        for (warm in listOf(true, false)) for (who in listOf("+919876500000", "VM-HDFCBK-S")) {
            val spent = ArrayList<Long>(); val log = Log()
            repeat(6) { i ->
                if (!warm) { close(); start() }
                val id = phone.sms(who, "hello quiet $i", NOW - 5_000 + i, sim = 1, read = true)
                if (i == 5) { log.all.clear(); statements = log }
                spent += timed { data.arrival(Ref(Source.SMS, id)) }.first
                statements = null
            }
            say("new message, no screen open, ${if (warm) "warm" else "new process"}, ${if (who[0] == '+') "long chat" else "bank"} | ${ms(spent.drop(1).sorted()[2])} ms | ${log.reads()} reads, ${log.writes()} writes, ${log.all.count { "TRIGGER" in it }} triggers")
        }
        val people = listOf("+919876500000" to "new about dinner", "VM-HDFCBK-S" to "Rs.55.00 debited from a/c XX1234 to Ravi. Bal Rs.900", "+919000041001" to "hello again", "VM-HDFCBK-S" to "445566 is your OTP for login", "VM-SHOPPY-P" to "Big sale again")
        statements = Log()
        val home = home(this)
        quiet()
        var at = NOW
        suspend fun one(i: Int, note: Boolean): LongArray {
            val (who, text) = people[i % people.size]
            val id = phone.sms(who, "$text $i", ++at, sim = 1)
            val log = Log(); statements = log
            val busy = cpu()
            val from = System.nanoTime()
            data.arrival(Ref(Source.SMS, id))
            val index = System.nanoTime() - from
            val inside = log.reads() to log.writes()
            while (home.list.size == 0 || home.list.snapshot().items.first().last?.body != "$text $i") delay(1)
            val shown = System.nanoTime() - from
            val still = quiet() - from
            if (note) File(out, "arrival-statements.txt").appendText("---- $text: ${inside.first} reads and ${inside.second} writes until indexed\n" + log.all.filter(::ours).joinToString("\n") + "\n")
            return longArrayOf(index, shown, still, cpu() - busy, inside.first.toLong(), inside.second.toLong(), log.reads().toLong() - inside.first)
        }
        File(out, "arrival-statements.txt").delete()
        repeat(20) { one(it, false) }
        val before = HashMap(home.emitted)
        for ((k, name) in listOf("long chat", "payment", "person", "code", "offer").withIndex()) {
            val runs = List(7) { one(k + it * people.size + 20, note = it == 6) }
            fun mid(i: Int) = runs.map { it[i] }.sorted()[3]
            say("new message, $name | indexed ${ms(mid(0))} ms | in the list ${ms(mid(1))} ms | lists quiet ${ms(mid(2))} ms | cpu ${ms(mid(3))} ms | index ${mid(4)} reads, ${mid(5)} writes | lists ${mid(6)} reads")
        }
        say("values sent to an open Home by 35 messages: " + home.emitted.entries.sortedBy { it.key }.joinToString { "${it.key} ${it.value - (before[it.key] ?: 0)}" })
        home.job.cancelAndJoin()
        statements = null
    }

    /** 3. The other screens. */
    private suspend fun screens() {
        val long = data.conversations.findOrCreate(listOf("+919876500000"))
        step("open the long chat") { data.messages.paged(long).asSnapshot { }; data.conversations.conversation(long).first(); data.conversations.siblings(long).first() }
        val old = data.db.openHelper.readableDatabase.query("SELECT providerId FROM message WHERE conversation = '${long.value}' ORDER BY at LIMIT 1 OFFSET 40").use { it.moveToFirst(); it.getLong(0) }
        // Goes through every page, unlike the screen: minutes with 100,000 messages.
        if (data.db.messages().total() < 50_000) step("jump to an old hit") { val at = data.messages.indexOf(long, data.messageId(Ref(Source.SMS, old)))!!; data.messages.paged(long).asSnapshot { scrollTo(at) } }
        for (text in listOf("d", "di", "din", "dinner", "sale", "4455", "ravi zomato")) step("search \"$text\"") { data.search.search(SearchQuery(text)).asSnapshot { }; data.search.count(SearchQuery(text)).first() }
        for (tab in listOf(CategoryId.PERSONAL, CategoryId.MONEY, CategoryId.OFFERS)) step("tab ${tab.value}") {
            val filter = ConversationFilter(category = tab)
            data.conversations.paged(filter).asSnapshot { }; data.conversations.count(filter).first(); data.conversations.top(filter.copy(pinned = true), 100).first()
        }
        step("Home, scroll 400 chats") { data.conversations.paged(ConversationFilter()).asSnapshot { scrollTo(400) } }
        step("unread counts") { data.categories.unreadCounts().first() }
        step("numbers of Home") { data.conversations.count(ConversationFilter()).first(); data.conversations.count(ConversationFilter(unreadOnly = true, peopleOnly = true)).first() }
        step("Reminders") { data.reminders.reminders(ReminderFilter.UPCOMING).first(); data.reminders.reminders(ReminderFilter.DONE).first() }
        step("Money") { data.money.summary(NOW - 30 * DAY, NOW).first(); data.money.accounts.first(); data.money.entries().asSnapshot { } }
        step("message counts") { data.categories.messageCounts().first() }
        step("select all: every chat", times = 3) { data.conversations.top(ConversationFilter(), Int.MAX_VALUE).first() }
        step("compare, nothing new", times = 3) { data.syncer.sync() }
    }

    /** 6. Big changes by hand. */
    private suspend fun changes(count: Int) {
        val log = Log()
        suspend fun once(name: String, block: suspend () -> Unit) { log.all.clear(); statements = log; val (time, _) = timed(block); statements = null; say("$name | ${ms(time)} ms | ${log.reads()} reads, ${log.writes()} writes") }
        suspend fun undo() = data.undo.undo(data.undo.pending.value!!.id)
        val all = ConversationFilter()
        val long = data.conversations.findOrCreate(listOf("+919876500000"))
        once("mark all as read") { data.conversations.markAllRead(all) }
        once("undo it") { undo() }
        val many = data.conversations.top(all, 200).first().mapTo(HashSet()) { it.id }
        once("delete 200 chats") { data.conversations.apply(many, ConversationAction.DELETE) }
        dump("$count-4-deleted")
        once("undo it") { undo() }
        dump("$count-5-undone")
        once("delete the long chat") { data.conversations.apply(setOf(long), ConversationAction.DELETE) }
        once("undo it") { undo() }
        once("delete one message of it") { data.messages.apply(setOf(data.conversations.conversation(long).first()!!.last!!.id), MessageAction.DELETE) }
        once("undo it") { undo() }
        once("pin the long chat") { data.conversations.apply(setOf(long), ConversationAction.PIN) }
        once("archive 200 chats") { data.conversations.apply(many, ConversationAction.ARCHIVE) }
        once("undo it") { undo() }
        once("save a draft in the long chat") { data.drafts.save(long, com.dhananjaytech.messages.model.Draft("I will")) }
        once("remove the draft") { data.drafts.save(long, null) }
        once("move the long chat to Offers") { data.conversations.move(setOf(long), CategoryId.OFFERS, always = false) }
        once("undo it") { undo() }
        dump("$count-6-changed")
        // With 100,000 messages the code before needs minutes for this.
        if (count > 50_000) return
        val paid = data.db.openHelper.readableDatabase.query("SELECT providerId FROM message WHERE body LIKE '%to Zomato%' ORDER BY at DESC LIMIT 1").use { it.moveToFirst(); it.getLong(0) }
        once("correct all payments to one shop") { data.money.correct(data.messageId(Ref(Source.SMS, paid)), com.dhananjaytech.messages.model.Correction(spendCategory = "gifts"), remember = true) }
        dump("$count-6-corrected")
    }

    /** 5. A new engine; it reads nearly everything as before. */
    private suspend fun update(count: Int) {
        close(); intel.version = 2; start()
        suspend fun changesOf() = data.db.openHelper.writableDatabase.query("SELECT total_changes()").use { it.moveToFirst(); it.getLong(0) }
        val file = File(data.db.openHelper.readableDatabase.path!! + "-wal")
        var before = changesOf()
        var used = cpu()
        var time = timed { data.syncer.sync() }.first
        say("new engine, same answers | ${ms(time)} ms | cpu ${ms(cpu() - used)} ms | ${changesOf() - before} rows written | wal ${file.length() / 1024} KB")
        dump("$count-7-engine", version = false)
        val spin = intel.facts
        close(); intel.version = 3; start()
        // One of twenty offers becomes a parcel, and payments to Amit get another name.
        intel.facts = { text -> spin(text); if ("sale number" in text && Regex("""number \d*20,""").containsMatchIn(text)) com.dhananjaytech.messages.intel.MessageKind.ORDER to Detail.Parcel("Shoes", null, "S" + text.hashCode(), Detail.Parcel.Stage.SHIPPED, null, null) else null }
        intel.names = { if (it.counterparty == "Amit") it.copy(counterparty = "Amit Shah") else it }
        before = changesOf(); used = cpu()
        time = timed { data.syncer.sync() }.first
        say("new engine, some other answers | ${ms(time)} ms | cpu ${ms(cpu() - used)} ms | ${changesOf() - before} rows written")
        dump("$count-8-engine", version = false)
    }

    // ---- What must be equal before and after

    /** [version] = with the version of the engine, which the code before kept in each row. */
    private fun dump(name: String, version: Boolean = true) = java.util.zip.GZIPOutputStream(File(out, "dump-$name.txt.gz").outputStream()).bufferedWriter().use { w ->
        for ((title, rows) in everything()) { w.appendLine("## $title ${rows.size}"); for (row in rows) w.appendLine(if (version) row else row.replace(ENGINE, "")) }
    }

    private companion object { val ENGINE = Regex(""","engine":\d+""") }
}
