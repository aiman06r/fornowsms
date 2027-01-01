package com.dhananjaytech.messages.data

import android.app.Application
import androidx.paging.PagingDataEvent
import androidx.paging.PagingDataPresenter
import androidx.work.ListenableWorker.Result
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import com.dhananjaytech.messages.data.db.Source
import com.dhananjaytech.messages.data.index.ModelRead
import com.dhananjaytech.messages.data.index.readingOf
import com.dhananjaytech.messages.data.index.readingText
import com.dhananjaytech.messages.data.work.ModelWorker
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.ModelAnswer
import com.dhananjaytech.messages.intel.ModelDirection
import com.dhananjaytech.messages.intel.ModelInput
import com.dhananjaytech.messages.intel.ModelMoney
import com.dhananjaytech.messages.intel.ModelReader
import com.dhananjaytech.messages.intel.ModelReading
import com.dhananjaytech.messages.intel.ModelRole
import com.dhananjaytech.messages.intel.ModelValue
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.Folder
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.ReminderFilter
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.junit.Test
import org.robolectric.annotation.Config
import java.util.Collections
import java.util.concurrent.Executors
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The AI model reads the stored messages behind everything else, once. See docs/build/AI_IN_APP.md. */
@Config(sdk = [34], application = OwnerApp::class)
class ModelReadTest : DataTest() {
    /** Says "service" of every text with "odd" in it, and else what the test engine says. */
    private inner class Reader(@Volatile override var version: String? = "v10-a") : ModelReader, AutoCloseable {
        val asked: MutableList<String> = Collections.synchronizedList(ArrayList())
        val threads: MutableSet<String> = Collections.synchronizedSet(HashSet())
        @Volatile var works = true
        @Volatile var closed = 0
        @Volatile var each: (Int) -> Unit = {}
        var kind: (String) -> MessageKind = { if ("odd" in it) MessageKind.SERVICE else intel.analyze(com.dhananjaytech.messages.intel.SmsInput("", it, 0)).kind.also { intel.calls-- } }
        override fun read(sender: String, body: String): ModelReading? = readAll(listOf(ModelInput(sender, body)), 1).single()
        override fun readAll(messages: List<ModelInput>, workers: Int): List<ModelReading?> {
            assertEquals(1, workers)
            if (!works) return messages.map { null }
            threads += Thread.currentThread().name
            return messages.map { asked += it.body; each(asked.size); reading(kind(it.body)) }
        }
        override fun close() { closed++ }
    }
    private fun reading(kind: MessageKind) = ModelReading(ModelAnswer(kind, 0.9f, true, true), ModelAnswer(ModelMoney.NONE, 0.8f, true, false), ModelAnswer(ModelDirection.NONE, 0.7f, false, false), emptyList(), veto = false, cut = false)
    private val reader = Reader()
    private fun withModel() { model = reader; restart(); (context as OwnerApp).data = data }
    private suspend fun worker() = TestListenableWorkerBuilder<ModelWorker>(context).build().doWork()
    private suspend fun until(what: String, test: suspend () -> Boolean) { repeat(1_500) { if (test()) return; delay(10) }; throw AssertionError(what) }
    private suspend fun left() = rows("SELECT COUNT(*) FROM message WHERE model = 0 AND outgoing = 0").single().toInt()
    private fun kinds() = rows("SELECT body, kind FROM message ORDER BY at DESC")
    private fun fill(count: Int) = repeat(count) { phone.sms(if (it % 2 == 0) "VM-SHOPPY-P" else "VM-HDFCBK-S", if (it % 10 == 0) "sale odd $it" else if (it % 2 == 0) "sale $it" else "Rs.$it debited XX1234", NOW - DAY - it * MIN) }
    private val writes = listOf("INSERT", "UPDATE", "DELETE")

    @Test fun lostAccessEndsTheJobAndReturningAccessStartsItAgain() = test {
        fill(3)
        withModel()
        access.default = false
        assertEquals(Result.success(), worker())
        assertTrue(reader.asked.isEmpty())
        access.default = true
        data.onAccessChanged()
        assertEquals(Result.success(), worker())
        assertEquals(3, reader.asked.size)
    }

    @Test fun aSmallGapUsesTheRowRange() = test {
        fill(150)
        withModel()
        data.syncer.sync()
        worker()
        phone.sms("VM-SHOPPY-P", "sale late", NOW - 2 * DAY)
        data.syncer.sync()
        val log = Collections.synchronizedList(ArrayList<String>())
        statements = log
        worker()
        statements = null
        assertEquals("sale late", reader.asked.last())
        val query = log.first { "model !=" in it }
        val plan = rows("EXPLAIN QUERY PLAN $query")
        assertTrue(plan.any { "INTEGER PRIMARY KEY" in it && "rowid>?" in it }, plan.toString())
    }

    @Test fun aBackgroundLookCheckpointsAnEmptyGap() = test {
        phone.sms("9000000001", "mine", NOW - MIN, incoming = false)
        withModel()
        data.syncer.sync()
        data.modelRead!!.start()
        until("empty gap was checked") { data.db.user().meta("modelRead") == "1 1" }
        assertTrue(reader.asked.isEmpty())
    }

    @Test fun aSecondBacklogGetsAnotherJob() = test {
        withModel()
        data.syncer.sync()
        val planned = java.util.concurrent.atomic.AtomicInteger()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        try {
            ModelRead(indexer, data.syncer, indexer.model, reader, scope, times, { planned.incrementAndGet() }).start()
            phone.sms("VM-SHOPPY-P", "sale first", NOW - MIN)
            data.syncer.sync()
            until("first job") { planned.get() > 0 }
            assertEquals(Result.success(), worker())
            val before = planned.get()
            phone.sms("VM-SHOPPY-P", "sale second", NOW - MIN)
            data.syncer.sync()
            until("second job") { planned.get() > before }
            assertEquals(Result.success(), worker())
            assertEquals(listOf("sale first", "sale second"), reader.asked.toList())
        } finally { scope.coroutineContext[kotlinx.coroutines.Job]!!.cancel() }
    }

    @Test fun aReadingStaysWhatItWas() {
        val body = "Rs 5 paid to Ravi ✅ ref 77"
        val whole = ModelReading(
            ModelAnswer(MessageKind.TRANSACTION, 0.98765f, true, false), ModelAnswer(ModelMoney.DONE, 0.95f, true, true), ModelAnswer(ModelDirection.OUT, 1f, false, false),
            listOf(ModelValue(ModelRole.AMOUNT, 0, 4, "Rs 5", 0.5f, true, false), ModelValue(ModelRole.REF, 24, 26, "77", 0.12345f, false, true)), veto = true, cut = true, scamAlone = 0.9f, payAlone = 0.95f, unscam = 0.96f, payBare = 0.8f,
            scamPhone = 0.81f, scamNew = 0.82f, scamKnown = 0.975f, payWay = 0.965f, payProof = 2f, payDoubt = 0f,
        )
        val text = readingText(whole)
        val back = assertNotNull(readingOf(text, body))
        assertEquals(text, readingText(back), "it does not change any more")
        assertEquals(whole.copy(kind = whole.kind.copy(confidence = 0.9877f), values = listOf(whole.values[0], whole.values[1].copy(confidence = 0.1235f))), back.copy(values = back.values))
        // Rows from before the later limits.
        fun old(form: String, limits: String) = readingOf(text.split(' ').let { listOf(form, it[1], limits) + it.drop(3) }.joinToString(" "), body)
        val two = back.copy(unscam = 2f, payBare = 2f, scamPhone = 0.9f, scamNew = 0.9f, scamKnown = 2f, payWay = 0.95f, payProof = 2f, payDoubt = 0f)
        assertEquals(two, old("1", "9000 9500"))
        assertEquals(two.copy(unscam = 0.96f, payBare = 0.8f), old("2", "9000 9500 9600 8000"))
        assertNull(readingOf(text, "short"), "about other words")
        assertNull(readingOf("rubbish", body))
        assertNull(readingOf(null, body))
        assertTrue(text.length < 120, text)
    }

    @Test fun everyMessageIsReadOnceNewestFirst() = test {
        fill(730)
        repeat(20) { phone.sms("+91987650000$it", "maybe hello $it", NOW - 90 * DAY - it) }
        phone.sms("+919876500001", "mine", NOW - DAY, incoming = false)
        withModel()
        data.syncer.sync()
        val calls = intel.calls
        assertEquals(Result.success(), worker())
        assertEquals(750, reader.asked.size)
        assertEquals(750, reader.asked.toSet().size)
        val order = rows("SELECT body FROM message WHERE outgoing = 0 ORDER BY at DESC")
        assertEquals(order.take(500), reader.asked.take(500), "the newest")
        assertEquals(order.takeLast(20), reader.asked.subList(500, 520), "then where the rules are not sure")
        assertEquals(order.subList(500, 730), reader.asked.takeLast(230))
        assertEquals(0, left())
        assertEquals(1, reader.closed, "the memory is given back")
        assertTrue(kinds().all { ("odd" in it) == it.endsWith("|SERVICE") }, kinds().toString())
        assertTrue(intel.calls - calls <= 750)
        // And never again.
        assertEquals(Result.success(), worker())
        restart(); (context as OwnerApp).data = data
        assertEquals(Result.success(), worker())
        assertEquals(750, reader.asked.size)
    }

    /** Of a message that says the same as before only the reading is written: one statement, and no index of the table. */
    @Test fun onlyChangedRowsAreWritten() = test {
        fill(200)
        withModel()
        data.syncer.sync()
        data.syncer.sync()
        val before = everything()
        val log = Collections.synchronizedList(ArrayList<String>())
        statements = log
        worker()
        statements = null
        val ours = log.toList().filter { sql -> writes.any(sql::startsWith) && "room_table_modification" !in sql && "`meta`" !in sql }
        assertEquals(180, ours.count { it.startsWith("UPDATE") && "SET `row` = ?,`model` = ?,`model_reading` = ?" in it })
        assertEquals(20, ours.count { it.startsWith("UPDATE") && "`fingerprint` = ?" in it })
        assertTrue(ours.size <= 200 + 40, "${ours.size}: " + ours.groupingBy { it.take(90) }.eachCount())
        val after = everything()
        assertEquals(before["money"], after["money"])
        assertEquals(before["words"], after["words"])
        assertEquals(20, before.getValue("message").zip(after.getValue("message")).count { (a, b) -> a != b })
    }

    @Test fun anUpdateOfTheRulesAsksNoModel() = test {
        fill(100)
        withModel()
        data.syncer.sync()
        worker()
        val before = everything()
        intel.version++
        intel.joins.set(0)
        restart(); (context as OwnerApp).data = data
        data.syncer.sync()
        assertEquals(100, intel.joins.get(), "joined again from the stored reading")
        assertEquals(before, everything())
        worker()
        assertEquals(100, reader.asked.size)
    }

    @Test fun aNewModelReadsAgainAndTheOldAnswerStaysUntilThen() = test {
        fill(100)
        withModel()
        data.syncer.sync()
        worker()
        reader.version = "v10-b"
        reader.kind = { if ("Rs.7 " in it) MessageKind.SERVICE else MessageKind.OFFER }
        restart(); (context as OwnerApp).data = data
        data.syncer.sync()
        assertEquals("sale odd 0|SERVICE", kinds().first())
        worker()
        assertEquals(200, reader.asked.size)
        assertEquals("sale odd 0|OFFER", kinds().first())
        assertEquals(listOf("2"), rows("SELECT DISTINCT model FROM message"))
        assertEquals(99, kinds().count { it.endsWith("|OFFER") })
    }

    @Test fun whatTheUserDidStays() = test {
        fill(40)
        withModel()
        data.syncer.sync()
        val odd = data.search.search(com.dhananjaytech.messages.model.SearchQuery("odd")).all().map { it.message.id }
        data.messages.apply(setOf(odd[0]), MessageAction.STAR)
        data.messages.apply(setOf(odd[1]), MessageAction.DELETE)
        data.conversations.move(setOf(inbox().first { it.title == "Shoppy" }.id), CategoryId.MONEY, always = false)
        worker()
        assertEquals(1, rows("SELECT body FROM message WHERE starred = 1").size)
        assertEquals(1, rows("SELECT body FROM message WHERE binned = 1 AND kind = 'SERVICE'").size)
        assertEquals(listOf("money"), rows("SELECT DISTINCT category FROM message WHERE moved IS NOT NULL AND kind = 'SERVICE'"))
        val chats = rows("SELECT * FROM conversation ORDER BY id, sim, binned")
        indexer.change { indexer.summarise(data.db.messages().allConversations()) }
        assertEquals(chats, rows("SELECT * FROM conversation ORDER BY id, sim, binned"))
    }

    /**
     * The bin was seen with two rows of one name. The model gives a part of a deleted company chat another category, and each
     * category is a chat of its own: two rows with different messages. No message may be there twice, also not between two pages.
     */
    @Test fun theBinShowsNoMessageTwiceWhileTheModelReads() = test {
        repeat(130) { n ->
            val sender = "VM-SH${'A' + n / 26}${'A' + n % 26}OP-S"
            phone.sms(sender, "sale $n", NOW - DAY - n * MIN)
            phone.sms(sender, "sale odd $n", NOW - 2 * DAY - n * MIN)
        }
        withModel()
        data.syncer.sync()
        data.conversations.apply(inbox().map { it.id }.toSet(), ConversationAction.DELETE)
        assertEquals(130, inbox(folder = Folder.BIN).size)
        reader.each = { Thread.sleep(2) }
        val sizes = HashSet<Int>()
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { page ->
            val list = object : PagingDataPresenter<Conversation>(page) { override suspend fun presentPagingDataEvent(event: PagingDataEvent<Conversation>) = Unit }
            suspend fun shown() = withContext(page) { list.snapshot().items }
            coroutineScope {
                val pages = launch(page) { data.conversations.paged(ConversationFilter(Folder.BIN)).collectLatest { list.collectFrom(it) } }
                // Scrolls up and down, so that pages come in while the rows change.
                val hand = launch(page) {
                    for (step in generateSequence(0) { it + 37 }) {
                        if (list.size > 0) list[step % list.size]
                        val rows = list.snapshot().items
                        assertEquals(emptyMap(), rows.groupBy { it.id }.filterValues { it.size > 1 }, "the same chat")
                        assertEquals(emptyMap(), rows.groupBy { it.last!!.id }.filterValues { it.size > 1 }, "the same message")
                        sizes += rows.size
                        delay(2)
                    }
                }
                until("the first pages") { shown().size == 130 }
                assertEquals(Result.success(), worker())
                until("all rows") { shown().size == 260 }
                assertEquals(setOf(2), shown().groupBy { it.title }.values.map { it.size }.toSet())
                hand.cancel(); pages.cancel()
            }
        }
        assertTrue(sizes.any { it in 131..259 }, "seen while it changed: $sizes")
    }

    // ---- When

    private fun inFront() { withModel(); times.front = true; data.start() }

    @Test fun itReadsWhileTheAppIsOpenAndStopsForTheUser() = test {
        fill(300)
        reader.each = { if (it == 30) data.modelRead!!.userActs() }
        inFront()
        until("it began") { reader.asked.size >= 30 }
        delay(1_000)
        assertEquals(30, reader.asked.size, "nothing more while the hand is there")
        assertEquals(300, left(), "and no list is drawn again")
        until("it goes on") { left() == 0 }
        assertEquals(300, reader.asked.size)
    }

    @Test fun lowBatteryStopsIt() = test {
        fill(300)
        times.strong = false
        inFront()
        until("read") { total() == 300 }
        delay(700)
        assertEquals(0, reader.asked.size)
        assertEquals(Result.retry(), worker())
        times.strong = true
        until("it goes on") { left() == 0 }
    }

    @Test fun theOpenChatWaits() = test {
        fill(60)
        withModel()
        data.syncer.sync()
        val chat = inbox().first { it.title == "HDFC Bank" }.id.value
        data.modelRead!!.chatOnScreen = chat
        times.front = true
        data.start()
        until("the others") { left() == 30 }
        delay(300)
        assertEquals(30, reader.asked.size)
        data.modelRead!!.chatOnScreen = null
        until("now the chat") { left() == 0 }
    }

    @Test fun aClosedAppLeavesItToWorkManager() = test {
        fill(50)
        withModel()
        data.start()
        until("planned") { WorkManager.getInstance(context).getWorkInfosForUniqueWork("model-charging").get().size == 1 }
        assertEquals(1, WorkManager.getInstance(context).getWorkInfosForUniqueWork("model-idle").get().size)
        assertEquals(0, reader.asked.size)
    }

    /** The rules read first. A killed process goes on with the next group. */
    @Test fun equalDatesAcrossPageAndPriorityBoundariesResumeWithoutRepeats() = test {
        repeat(725) { phone.sms("VM-SHOPPY-P", "sale $it", NOW - DAY) }
        withModel()
        data.syncer.sync()
        val order = rows("SELECT body FROM message ORDER BY at DESC, `row` DESC")
        reader.each = { if (it == 610) times.strong = false }
        assertEquals(Result.retry(), worker())
        assertEquals(order.take(610), reader.asked)
        assertEquals(115, left())
        times.strong = true
        restart()
        (context as OwnerApp).data = data
        assertEquals(Result.success(), worker())
        assertEquals(order, reader.asked)
        assertEquals(0, left())
    }

    @Test fun afterAKillItGoesOn() = test {
        fill(300)
        withModel()
        data.syncer.sync()
        reader.each = { if (it == 150) times.strong = false }
        assertEquals(Result.retry(), worker())
        assertEquals(150, reader.asked.size)
        assertEquals(150, left(), "what was read is kept")
        times.strong = true
        restart(); (context as OwnerApp).data = data
        assertEquals(Result.success(), worker())
        assertEquals(300, reader.asked.size)
    }

    @Test fun aModelThatDoesNotRunChangesNothing() = test {
        fill(50)
        reader.works = false
        withModel()
        data.syncer.sync()
        val before = everything()
        assertEquals(Result.success(), worker())
        assertEquals(50, left())
        assertEquals(before, everything())
        reader.version = null
        restart(); (context as OwnerApp).data = data
        assertEquals(Result.success(), worker())
    }

    @Test fun aSavedContactIsLeftToTheRules() = test {
        FakeContacts.install().people["+919876500001"] = "Asha"
        org.robolectric.Shadows.shadowOf(context as Application).grantPermissions(android.Manifest.permission.READ_CONTACTS)
        phone.sms("+919876500001", "hello there", NOW - DAY)
        phone.sms("+919876500002", "hello odd", NOW - DAY)
        withModel()
        data.syncer.refreshContacts()
        data.syncer.sync()
        worker()
        assertEquals(listOf("hello odd"), reader.asked.toList())
        FakeContacts.install()
        data.syncer.refreshContacts()
        worker()
        assertEquals(setOf("hello odd", "hello there"), reader.asked.toSet(), "no contact any more")
    }

    // ---- New messages

    private val odd = "sale odd"
    @Test fun aNewMessageBringsItsReading() = test {
        withModel()
        data.syncer.sync()
        val early = data.preview("VM-SHOPPY-P", odd, null, NOW, NOW, 1)!!
        assertEquals(MessageKind.OFFER, early.message.insight!!.kind)
        val calls = intel.calls
        val better = data.preview("VM-SHOPPY-P", odd, null, NOW, NOW, 1, reading(MessageKind.SERVICE))!!
        assertEquals(MessageKind.SERVICE, better.message.insight!!.kind)
        val stored = data.arrival(Ref(Source.SMS, phone.sms("VM-SHOPPY-P", odd, NOW)), reading(MessageKind.SERVICE))!!
        assertEquals(calls, intel.calls, "the rules read it once")
        assertEquals(better.message.insight, stored.message.insight)
        assertEquals(better.conversation.category, stored.conversation.category)
        assertEquals(0, left())
        clock.time += MIN
        worker()
        assertEquals(0, reader.asked.size)
    }

    @Test fun aLateReadingIsJoinedWithTheRowThatIsThere() = test {
        withModel()
        data.syncer.sync()
        val ref = Ref(Source.SMS, phone.sms("VM-SHOPPY-P", odd, NOW))
        assertEquals(MessageKind.OFFER, data.arrival(ref)!!.message.insight!!.kind)
        val row = rows("SELECT `row` FROM message").single()
        val late = data.arrival(ref, reading(MessageKind.SPAM))!!
        assertEquals(MessageKind.SPAM, late.message.insight!!.kind)
        assertEquals(CategoryId.SPAM, late.conversation.category)
        assertEquals(1, rows("SELECT * FROM spam_log").size)
        assertEquals(row, rows("SELECT `row` FROM message").single())
        assertEquals(late.message, data.arrival(ref, reading(MessageKind.SPAM))!!.message, "twice gives the same")
        assertEquals(1, total())
    }

    /** Telephony asks the model for it at the same moment. */
    @Test fun aMessageOfTheLastSecondsIsLeftAlone() = test {
        phone.sms("VM-SHOPPY-P", odd, NOW - 2_000)
        phone.sms("VM-SHOPPY-P", "sale", NOW - MIN)
        withModel()
        data.syncer.sync()
        assertEquals(Result.success(), worker())
        assertEquals(listOf("sale"), reader.asked.toList())
        clock.time += MIN
        assertEquals(Result.success(), worker())
        assertEquals(listOf("sale", odd), reader.asked.toList())
    }

    // ---- What follows from a reading

    /** The model finds a booking that the rules did not see. A table and a technician are no doctor. */
    @Test fun theKindOfAnEventMakesTheKindOfItsReminder() = test {
        val types = Detail.Event.Type.entries
        intel.facts = { body -> if (body.startsWith("model: ")) MessageKind.APPOINTMENT to Detail.Event(body.substringAfter("odd "), null, NOW + 2 * DAY, emptyList(), body, type = types.first { body.endsWith(it.name) }) else null }
        reader.kind = { MessageKind.APPOINTMENT }
        types.forEachIndexed { i, type -> phone.sms("VM-ABC${'A' + i}DE-S", "odd $type", NOW - DAY + i) }
        withModel()
        data.syncer.sync()
        assertEquals(0, data.reminders.reminders(ReminderFilter.ALL).first().size)
        worker()
        val kinds = data.reminders.reminders(ReminderFilter.ALL).first().associate { it.title to it.kind }
        assertEquals(
            types.associate { it.name to when (it) { Detail.Event.Type.FILM, Detail.Event.Type.SHOW -> ReminderKind.FILM; Detail.Event.Type.DOCTOR -> ReminderKind.DOCTOR; else -> ReminderKind.EVENT } }, kinds,
        )
    }

    /** "Pay before 28 Dec and get Rs 200 cashback": the rules see a bill, the model an offer. */
    @Test fun aWrongBillOfTheRulesGoesWhenTheModelHasReadIt() = test {
        intel.facts = { if (it == "odd cashback") MessageKind.BILL to Detail.Bill(null, Money(200_00), null, NOW + 2 * DAY, null, "bills") else if (it == "model: odd cashback") MessageKind.OFFER to null else null }
        reader.kind = { MessageKind.OFFER }
        phone.sms("VM-SHOPPY-P", "odd cashback", NOW - DAY)
        withModel()
        data.syncer.sync()
        assertEquals(1, data.reminders.reminders(ReminderFilter.ALL).first().size)
        worker()
        assertEquals(0, data.reminders.reminders(ReminderFilter.ALL).first().size)
    }

    @Test fun aNewReadingLeavesUserChoicesAndTheOtherMessageOfABillAlone() = test {
        fun bill(day: Int, text: String) = data.messageId(Ref(0, phone.sms("VM-SHOPPY-P", "$text bill on 2026-12-$day", NOW - DAY + day)))
        val real = bill(27, "Rs.500")
        val changed = data.messageId(Ref(0, phone.sms("VM-SHOPPY-P", "odd bill Rs.200 on 2026-12-27", NOW - MIN)))
        val edit = bill(28, "odd Rs.100")
        val paid = bill(29, "odd Rs.300")
        val ignored = bill(30, "odd Rs.400")
        reader.kind = { if ("odd" in it) MessageKind.OFFER else MessageKind.BILL }
        withModel()
        data.syncer.sync()
        suspend fun reminders() = data.reminders.reminders(ReminderFilter.ALL).first().associateBy { it.sourceMessageId }
        val before = reminders()
        assertEquals(Money(200_00), before.getValue(changed).amount)
        data.reminders.save(before.getValue(edit).copy(title = "My plan"))
        data.reminders.setDone(before.getValue(paid).id, true)
        data.ignored.ignore(ignored)
        assertEquals(Result.success(), worker())
        val after = reminders()
        assertEquals(3, after.size)
        assertEquals(Money(500_00), after.getValue(real).amount)
        assertEquals("My plan", after.getValue(edit).title)
        assertTrue(after.getValue(paid).doneByHand)
        assertTrue(data.ignored.isIgnored(ignored).first())
    }

    /** The shop's message becomes a payment only by the model, and the bank wrote about it too. */
    @Test fun aPaymentThatOnlyTheModelReadsCountsOnce() = test {
        intel.facts = { if (it == "model: odd shop") MessageKind.TRANSACTION to Detail.Transaction(Money(50_00), false, "Shop", null, null, null, null, "other", null) else null }
        reader.kind = { if ("odd" in it) MessageKind.TRANSACTION else intel.analyze(com.dhananjaytech.messages.intel.SmsInput("", it, 0)).kind }
        phone.sms("VM-HDFCBK-S", "Rs.50 debited XX1234", NOW - DAY)
        phone.sms("AD-MYNTRA-S", "odd shop", NOW - DAY + MIN)
        withModel()
        data.syncer.sync()
        worker()
        assertEquals(2, data.money.recent(9).first().size)
        assertEquals(Money(50_00), data.money.summary(0, Long.MAX_VALUE).first().spent)
    }

    @Test fun withoutAModelNothingRuns() = test {
        fill(300)
        start(); (context as OwnerApp).data = data
        times.front = true
        val log = Collections.synchronizedList(ArrayList<String>())
        statements = log
        data.start()
        until("read") { total() == 300 && data.index.value.complete }
        delay(200)
        assertNull(data.modelRead)
        assertEquals(Result.success(), worker())
        assertEquals(emptyList(), log.toList().filter { "model = " in it || "model !=" in it || "`model_reading` = ? WHERE" in it && "`body`" !in it })
        assertEquals(emptyList(), rows("SELECT `key` FROM meta WHERE `key` LIKE 'model%'"))
        assertEquals(0, WorkManager.getInstance(context).getWorkInfosForUniqueWork("model-charging").get().size)
        assertTrue(ModelRead.HAND > 0)
    }
}
