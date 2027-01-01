package com.dhananjaytech.messages.data

import androidx.work.ListenableWorker.Result
import androidx.work.testing.TestListenableWorkerBuilder
import com.dhananjaytech.messages.data.index.Unfinished
import com.dhananjaytech.messages.data.work.ModelWorker
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.ModelAnswer
import com.dhananjaytech.messages.intel.ModelDirection
import com.dhananjaytech.messages.intel.ModelInput
import com.dhananjaytech.messages.intel.ModelMoney
import com.dhananjaytech.messages.intel.ModelReader
import com.dhananjaytech.messages.intel.ModelReading
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.intel.SmsInput
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Folder
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.SearchQuery
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The user deletes a chat or a message while the first read, or the AI model, still goes through the messages. The work
 * stops at a fixed place, the user deletes, and the work goes on. In the end every table must be the same as when the user
 * deletes after the whole read. That is also what holds for reminders: they outlive their messages (docs/build/DATA.md).
 */
@Config(sdk = [34], application = OwnerApp::class)
class DeleteWhileReadingTest : DataTest() {
    /** [locked] = the work holds the index, so whoever deletes must wait for it. */
    private class Stop(val locked: Boolean) {
        val reached = CompletableDeferred<Unit>()
        val go = CompletableDeferred<Unit>()
        fun here() { reached.complete(Unit); runBlocking { go.await() } }
    }

    private enum class Place { /** One page is written, the next one is not read yet. */ BETWEEN, /** The next page is read and not written yet. */ READ, /** In the middle of writing it. */ WRITING }

    /** What the user deletes. [word] is in each of its messages and nowhere else. [single] = only the newest one of them with this in it. */
    private class Target(val word: String, val single: String? = null)
    private val firstPage = Target("zebraone")
    private val secondPage = Target("zebratwo")
    private val thirdPage = Target("zebrathree")
    private val allPages = Target("zebraall")

    /** Runs a read, with the stop that it is given. */
    private abstract inner class Work(val pages: List<Int>, val count: Int) {
        open suspend fun before() {}
        abstract fun hold(place: Place): Stop
        abstract suspend fun run()
    }

    /** The newest 80, then pages of 400. */
    private val firstRead = object : Work(listOf(10, 200, 600), 1_000) {
        override fun hold(place: Place) = Stop(place == Place.WRITING).also { stop ->
            val reads = AtomicInteger()
            phone.beforeRead = { if (reads.incrementAndGet() == 2) { if (place == Place.BETWEEN) stop.here() else if (place == Place.WRITING) onStatement("INSERT", stop) } }
            if (place == Place.READ) intel.facts = { if (it == "filler 479") stop.here(); fromModel(it) }
        }
        override suspend fun run() { assertTrue(data.syncer.sync()) }
    }

    /** Groups of 100. */
    private val modelRead = object : Work(listOf(10, 120, 230), 300) {
        override suspend fun before() { assertTrue(data.syncer.sync()) }
        override fun hold(place: Place) = Stop(place == Place.WRITING).also { stop ->
            reader.each = { n -> if (place == Place.BETWEEN && n == 101 || place == Place.READ && n == 200) stop.here() else if (place == Place.WRITING && n == 200) onStatement("UPDATE", stop) }
        }
        override suspend fun run() { assertEquals(Result.success(), TestListenableWorkerBuilder<ModelWorker>(context).build().doWork()) }
    }

    /** Stops inside the change, at its first [kind] of a message. */
    private fun onStatement(kind: String, stop: Stop) {
        statements = object : AbstractMutableCollection<String>() {
            override val size = 0
            override fun iterator() = mutableListOf<String>().iterator()
            override fun add(element: String): Boolean { if (element.startsWith(kind) && "`message`" in element) { statements = null; stop.here() }; return true }
        }
    }

    // ---- The model: "odd" is no offer, and "hidden" is a payment

    private inner class Reader : ModelReader {
        override val version = "v10-a"
        val asked = AtomicInteger()
        @Volatile var each: (Int) -> Unit = {}
        override fun read(sender: String, body: String) = readAll(listOf(ModelInput(sender, body)), 1).single()
        override fun readAll(messages: List<ModelInput>, workers: Int): List<ModelReading?> = messages.map { m ->
            each(asked.incrementAndGet())
            reading(when { "odd" in m.body -> MessageKind.SERVICE; "hidden" in m.body -> MessageKind.TRANSACTION; else -> intel.analyze(SmsInput("", m.body, 0)).kind })
        }
        private fun reading(kind: MessageKind) = ModelReading(ModelAnswer(kind, 0.9f, true, true), ModelAnswer(ModelMoney.NONE, 0.8f, true, false), ModelAnswer(ModelDirection.NONE, 0.7f, false, false), emptyList(), veto = false, cut = false)
    }
    private val reader = Reader()
    private fun fromModel(text: String) = if (text.startsWith("model: ") && "hidden" in text) MessageKind.TRANSACTION to Detail.Transaction(Money(77_00), false, "Shop", "1234", "UPI", null, null, "other", null) else null

    // ---- The phone

    private fun kinds(word: String, n: Int) = listOf(
        "$word: Rs.${n}00 debited XX1234 to Shop", "$word bill of Rs.${n}50 is due on 2026-12-28", "$word parcel A$n", "$word PNR 10$n on 2026-12-29",
        "$word OTP 445$n", "$word sale", "$word odd sale", "$word hidden note", "$word service notice", "$word hello",
    )

    private fun fill(work: Work) {
        val at = HashMap<Int, Pair<String, String>>()
        listOf(firstPage to "VM-ONE-S", secondPage to "VM-TWO-S", thirdPage to "VM-THREE-S").forEachIndexed { n, (target, sender) -> kinds(target.word, n + 1).forEachIndexed { i, body -> at[work.pages[n] + i * 3] = sender to body } }
        for (i in 0 until work.count) {
            val time = NOW - DAY / 24 - i * 20 * MIN
            val (sender, body) = at[i] ?: when {
                i % 25 == 7 -> "+919000041003" to "${allPages.word} ${if (i % 50 == 7) "hidden" else "note"} $i"
                // Pays the bill of the second chat, which so depends on two chats.
                i == 5 -> "VM-HDFCBK-S" to "Rs.250 debited XX9999 to Two"
                else -> "+9198765000${10 + i % 40}" to "filler $i"
            }
            phone.sms(sender, body, time)
        }
        // Read by the model too, or the groups would have other borders; so nothing here is outgoing.
        intel.facts = ::fromModel
        model = reader
    }

    /** The same phone, and an app that has never read it. */
    private fun fresh() {
        phone.beforeRead = null; phone.beforeUpdate = null; phone.refuses = null; statements = null; intel.facts = ::fromModel; reader.each = {}; reader.asked.set(0)
        close()
        phone.db.execSQL("UPDATE sms SET read = 0")
        dbName = "test-${java.util.UUID.randomUUID()}.db"
        start()
        own()
    }
    private fun own() { (context as OwnerApp).data = data }

    private suspend fun until(what: String, test: suspend () -> Boolean) { repeat(1_500) { if (test()) return; delay(10) }; throw AssertionError(what) }

    // ---- The user

    /** The chats and the message, found in an index that has read everything. */
    private class Ids(val chats: Set<ConversationId>, val one: Long?, val all: List<Long>)
    private fun idsOf(target: Target): Ids {
        val rows = rows("SELECT providerId, conversation FROM message WHERE body LIKE '${target.word}%' ORDER BY at DESC").map { it.split('|', limit = 2) }
        val one = target.single?.let { rows("SELECT providerId FROM message WHERE body LIKE '${target.word}%$it%' ORDER BY at DESC").first().toLong() }
        return Ids(rows.mapTo(HashSet()) { ConversationId(it[1]) }, one, rows.map { it[0].toLong() })
    }

    private suspend fun delete(target: Target, ids: Ids) =
        if (ids.one != null) data.messages.apply(setOf(MessageIds.of(Ref(0, ids.one))), MessageAction.DELETE) else data.conversations.apply(ids.chats, ConversationAction.DELETE)

    private suspend fun undo() = data.undo.undo(assertNotNull(data.undo.pending.value, "there is a way back").id)

    /** Starts the work, lets the user [act] at the stop, and waits for the end of both. */
    private suspend fun during(work: Work, place: Place, target: Target, ids: Ids, act: suspend () -> Unit) = coroutineScope {
        val stop = work.hold(place)
        val job = async(Dispatchers.IO) { work.run() }
        try {
            withTimeout(20_000) { stop.reached.await() }
            if (!stop.locked) act() else {
                val waits = CompletableDeferred<Unit>()
                val here = rows("SELECT providerId FROM message").toSet()
                val missing = ids.all.map { "$it" }.filter { it !in here }.toSet()
                // The last thing a deletion does before it needs the index: it reads what is missing of the chat. When nothing is
                // missing, it has asked for the chat's list, last of all the picture messages. After the first read it marks as read.
                phone.refuses = { uri, columns, where ->
                    if (if (missing.isEmpty()) uri.authority == "mms" && "thread_id IN" in where else "body" in columns && NUMBER.findAll(where).any { it.value in missing }) waits.complete(Unit)
                    false
                }
                phone.beforeUpdate = { waits.complete(Unit) }
                val acting = async(Dispatchers.IO) { act() }
                withTimeout(20_000) { waits.await() }
                stop.go.complete(Unit)
                acting.await()
            }
        } finally { stop.go.complete(Unit) }
        job.await()
    }

    /** The offer to undo is over, and what waited for that is done. */
    private suspend fun settled() { later(0); until("the rest is deleted") { data.db.user().meta(Unfinished.KEY) == null } }

    // ---- What must be

    private fun same(what: String, expected: Map<String, List<String>>) {
        val now = everything()
        for ((table, rows) in expected) assertEquals(rows.joinToString("\n"), now.getValue(table).joinToString("\n"), "$what: $table")
    }

    /** What a person sees: not only the tables. */
    private suspend fun isGone(what: String, target: Target, ids: Ids, work: Work) {
        val away = ids.one?.let(::listOf) ?: ids.all
        val open = inbox() + inbox(CategoryId.SPAM) + inbox(folder = Folder.ARCHIVE)
        if (ids.one == null) assertEquals(emptyList(), open.filter { it.id in ids.chats }.map { it.title }, "$what: list")
        assertEquals(work.count - away.size, open.sumOf { it.unreadCount }, "$what: unread")
        assertEquals(ids.all.size - away.size, data.search.count(SearchQuery(target.word)).first(), "$what: search")
        assertEquals(ids.all.size - away.size, data.search.search(SearchQuery(target.word)).all().size, "$what: search")
        assertEquals(emptyList(), data.money.entries(null).all().map { MessageIds.parse(it.messageId)!!.id }.filter { it in away }, "$what: money")
        assertEquals(away.sorted(), inbox(folder = Folder.BIN).flatMap { texts(it, binned = true) }.map { MessageIds.parse(it.id)!!.id }.sorted(), "$what: bin")
        assertEquals(work.count, phone.count(), "$what: Android keeps it until the bin is emptied")
        assertEquals(away.size, phone.count("read = 1"), "$what: read marks")
    }

    private suspend fun isBack(what: String, target: Target, ids: Ids, work: Work) {
        assertEquals(work.count, (inbox() + inbox(CategoryId.SPAM)).sumOf { it.unreadCount }, "$what: unread")
        assertEquals(ids.all.size, data.search.count(SearchQuery(target.word)).first(), "$what: search")
        assertEquals(emptyList(), inbox(folder = Folder.BIN).map { it.title }, "$what: bin")
        assertEquals(0, phone.count("read = 1"), "$what: read marks")
    }

    /** All of it for one [target], at each of these [places]. */
    private fun check(work: Work, target: Target, vararg places: Place) = test(240) {
        fill(work)
        fresh()
        work.before(); work.run()
        val untouched = everything()
        val ids = idsOf(target)
        assertTrue(ids.all.size >= 10)
        delete(target, ids)
        val gone = everything()
        undo()
        val back = everything()
        isBack("undone after the read", target, ids, work)
        // Only this tells it from a message that was never deleted: the app's own cleaning leaves it alone.
        assertEquals(untouched - "message", back - "message")

        for (place in places) {
            fresh(); work.before()
            during(work, place, target, ids) { delete(target, ids) }
            settled()
            same("$place, deleted", gone)
            isGone("$place", target, ids, work)
            assertTrue(data.syncer.sync(again = true)); work.run()
            same("$place, read again", gone)
            restart(); own()
            assertTrue(data.syncer.sync()); work.run()
            settled()
            same("$place, next process", gone)
            isGone("$place, next process", target, ids, work)
            if (work === modelRead) assertEquals(work.count, reader.asked.get(), "each is read once")

            fresh(); work.before()
            during(work, place, target, ids) { delete(target, ids) }
            undo()
            settled()
            same("$place, undone after the read", back)
            isBack("$place", target, ids, work)
            assertTrue(data.syncer.sync(again = true))
            same("$place, undone and read again", back)

            fresh(); work.before()
            during(work, place, target, ids) { delete(target, ids); undo() }
            settled()
            same("$place, undone at once", back)
        }
    }

    // ---- The first read

    @Test fun firstRead_a_aChatThatIsReadAlready() = check(firstRead, firstPage, Place.BETWEEN, Place.READ, Place.WRITING)
    @Test fun firstRead_b_aChatThatIsNotReadYet() = check(firstRead, thirdPage, Place.BETWEEN)
    @Test fun firstRead_c_aChatInThePageThatIsWrittenNow() = check(firstRead, secondPage, Place.READ, Place.WRITING)
    /** Some of it is in the index, some in the page that is written now, and some still in Android's store. */
    @Test fun firstRead_aChatInAllPages() = check(firstRead, allPages, Place.BETWEEN, Place.READ, Place.WRITING)
    @Test fun firstRead_oneMessage() = check(firstRead, Target(allPages.word, single = "hidden"), Place.BETWEEN, Place.READ, Place.WRITING)

    /** The process ends right after the user deleted, long before the read is through. */
    @Test fun firstRead_theProcessEndsAfterTheDeletion() = test(240) {
        fill(firstRead)
        fresh()
        firstRead.run()
        val whole = listOf(firstPage, secondPage, thirdPage, allPages, Target(allPages.word, single = "note")).map { target -> target to idsOf(target) }
        for ((target, ids) in whole) {
            fresh(); firstRead.run(); delete(target, ids)
            val gone = everything()
            fresh()
            val reads = AtomicInteger()
            phone.beforeRead = { if (reads.incrementAndGet() == 2) { runBlocking { delete(target, ids) }; phone.answersNull = true } }
            assertEquals(false, data.syncer.sync(), "the read did not come to its end")
            assertTrue(total() < firstRead.count)
            phone.beforeRead = null; phone.answersNull = false
            restart(); own()
            firstRead.run()
            settled()
            same(target.word, gone)
            isGone(target.word, target, ids, firstRead)
        }
    }

    /**
     * A payment in the bin closes no bill that comes later (docs/build/DATA.md). So a bill that is read after its payment was
     * deleted is open, and it is paid as soon as the payment comes back.
     */
    @Test fun firstRead_aPaymentThatComesBackClosesItsBill() = test {
        fill(firstRead)
        phone.db.execSQL("UPDATE sms SET body = '${firstPage.word}: Rs.799 debited XX1234 to Airtel' WHERE body LIKE '${firstPage.word}: Rs%'")
        phone.sms("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-28", NOW - 9 * DAY)
        suspend fun paid() = data.reminders.reminders(ReminderFilter.ALL).first().single { it.title == "Airtel" }.done
        fresh(); firstRead.run()
        assertTrue(paid())
        val all = everything().getValue("reminder")
        val ids = idsOf(firstPage)
        for (back in listOf<suspend () -> Unit>({ undo() }, { settled(); data.conversations.apply(ids.chats, ConversationAction.RESTORE) })) {
            fresh()
            during(firstRead, Place.BETWEEN, firstPage, ids) { delete(firstPage, ids) }
            assertFalse(paid())
            back()
            settled()
            assertEquals(all, everything().getValue("reminder"))
        }
    }

    // ---- The model

    @Test fun model_a_aChatThatIsReadAlready() = check(modelRead, firstPage, Place.BETWEEN, Place.READ, Place.WRITING)
    @Test fun model_b_aChatThatIsNotReadYet() = check(modelRead, thirdPage, Place.BETWEEN, Place.READ, Place.WRITING)
    @Test fun model_c_aChatInTheGroupThatIsReadNow() = check(modelRead, secondPage, Place.BETWEEN, Place.READ, Place.WRITING)
    @Test fun model_aChatInAllGroups() = check(modelRead, allPages, Place.BETWEEN, Place.READ, Place.WRITING)
    /** The model changes what this message is, before, while and after it goes into the bin. */
    @Test fun model_a_oneMessage() = check(modelRead, Target(firstPage.word, single = "hidden"), Place.BETWEEN, Place.READ, Place.WRITING)
    @Test fun model_b_oneMessage() = check(modelRead, Target(thirdPage.word, single = "hidden"), Place.BETWEEN, Place.READ, Place.WRITING)
    @Test fun model_c_oneMessage() = check(modelRead, Target(secondPage.word, single = "hidden"), Place.BETWEEN, Place.READ, Place.WRITING)

    private companion object { val NUMBER = Regex("""\d+""") }
}
