package com.dhananjaytech.messages.telephony

import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.ModelAnswer
import com.dhananjaytech.messages.intel.ModelDirection
import com.dhananjaytech.messages.intel.ModelInput
import com.dhananjaytech.messages.intel.ModelMoney
import com.dhananjaytech.messages.intel.ModelReader
import com.dhananjaytech.messages.intel.ModelReading
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.settings.LockScreenText
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.NotifyMode
import com.dhananjaytech.messages.telephony.Phone.Companion.ASHA
import com.dhananjaytech.messages.telephony.Phone.Companion.RAVI
import com.dhananjaytech.messages.telephony.alarm.SystemAlarms
import com.dhananjaytech.messages.telephony.notify.Notifier
import com.dhananjaytech.messages.telephony.receive.BeforeUnlock
import com.dhananjaytech.messages.telephony.receive.Inbound
import com.dhananjaytech.messages.telephony.receive.IncomingKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The small AI model beside the rules, when a message arrives (docs/build/AI_IN_APP.md, "A new message"). */
@RunWith(RobolectricTestRunner::class)
class ModelTest {
    private val phone = Phone()
    private val ports get() = phone.ports
    private val otp = "Your code is 482916"
    private val gates = CopyOnWriteArrayList<CountDownLatch>()

    @After fun stop() { gates.forEach { it.countDown() }; phone.stop() }

    /** What the model was asked, and what it does with it. */
    private inner class Reader(val answer: (String) -> ModelReading?) : ModelReader {
        val asked = CopyOnWriteArrayList<String>()
        override fun read(sender: String, body: String): ModelReading? { asked += body; return answer(body) }
        override fun readAll(messages: List<ModelInput>, workers: Int) = messages.map { read(it.sender, it.body) }
    }

    /** A new process of the app with this model. */
    private fun model(answer: (String) -> ModelReading?): Reader = Reader(answer).also { ports.model = it; phone.start() }

    private fun says(kind: MessageKind) = ModelReading(
        ModelAnswer(kind, 0.99f, alone = true, overRules = true), ModelAnswer(ModelMoney.NONE, 0.99f, true, true), ModelAnswer(ModelDirection.NONE, 0.99f, true, true), emptyList(), veto = false, cut = false,
    )
    private fun gate() = CountDownLatch(1).also { gates += it }

    private fun deliver(body: String, from: String = ASHA): Long {
        phone.time += 60_000
        val begin = System.nanoTime()
        runBlocking { phone.deliver(phone.sms(body, from)) }
        return (System.nanoTime() - begin) / 1_000_000
    }
    private val only get() = phone.shown.single().notification
    private fun stamp() = only.extras.getString(Notifier.STAMP)
    private fun finished() = assertTrue(phone.journal.open().isEmpty())
    private fun readings() = ports.read.values.map { it.kind.value }
    private fun row(n: Int) = StoredRef(Store.SMS, phone.store.rows("sms")[n]["_id"]!!.toLong())

    // ---- In time

    @Test fun `the model answers in time - one notification with both answers, and the index gets the reading`() {
        val model = model { Thread.sleep(40); says(MessageKind.SCAM) }
        deliver("Dinner at 8?")
        assertEquals("Likely a scam", only.title())
        assertEquals(listOf(MessageKind.SCAM), readings())
        assertEquals(listOf("Dinner at 8?"), model.asked.toList())
        assertEquals(1, ports.previews.get(), "the rules read it once")
        finished()
    }

    @Test fun `the model starts while the rules still read`() {
        val asked = gate()
        model { asked.countDown(); null }
        var together = false
        ports.previewing = { together = asked.await(5, java.util.concurrent.TimeUnit.SECONDS) }
        deliver("Dinner at 8?")
        assertTrue(together)
    }

    @Test fun `the answers cannot be put together - the rules alone, and the message is in the index`() {
        model { says(MessageKind.SCAM) }
        ports.joining = { error("the join is broken") }
        deliver("Dinner at 8?")
        assertEquals(listOf("Dinner at 8?"), only.lines())
        assertEquals(1, ports.indexed.size)
        finished()
    }

    // ---- Nobody waits

    @Test fun `no model in the app - nothing waits and nothing asks`() {
        ports.joining = { error("nothing to join") }
        deliver("Dinner at 8?")
        assertEquals(listOf("Dinner at 8?"), only.lines())
        assertTrue(ports.read.isEmpty())
        finished()
    }

    /** What the first post of a notification needs, with a model that never answers. */
    private fun shownAfter(body: String): Long {
        val hang = gate()
        model { hang.await(); null }
        ports.sorting = { gate().await() }
        ports.previewing = {}
        phone.time += 60_000
        val added = phone.journal.add(phone.sms(body))
        val begin = System.nanoTime()
        phone.launch { phone.telephony.inbound.receive(added) }
        while (phone.shown.isEmpty()) { assertTrue(System.nanoTime() - begin < 5_000_000_000); Thread.sleep(1) }
        return (System.nanoTime() - begin) / 1_000_000
    }

    @Test fun `a sure code and a saved contact do not wait, all others at most the limit`() {
        deliver("the first one loads everything")
        fun clear() = phone.app.getSystemService(android.app.NotificationManager::class.java).cancelAll()
        fun best(body: String) = (1..3).minOf { clear(); shownAfter(body) }
        val code = best(otp)
        val other = best("Dinner at 8?")
        ports.names[ASHA] = "Asha"
        val contact = best("Dinner at 8?")
        println("TIME code $code ms, saved contact $contact ms, others $other ms")
        assertTrue(code < Inbound.MODEL_WAIT, "a code: $code ms")
        assertTrue(contact < Inbound.MODEL_WAIT, "a saved contact: $contact ms")
        assertTrue(other in Inbound.MODEL_WAIT..Inbound.MODEL_WAIT + 600, "others: $other ms")
    }

    // ---- Slow, broken

    @Test fun `the model hangs - the rules alone, and the receiver does not wait for it`() {
        val hang = gate()
        model { hang.await(); null }
        assertTrue(deliver("Dinner at 8?") < 3_000)
        assertEquals(listOf("Dinner at 8?"), only.lines())
        assertFalse(only.isSilent())
        finished()
        assertNull(phone.alarm(SystemAlarms.RECOVER))
    }

    @Test fun `models that hang do not stop the messages after them`() {
        val hang = gate()
        model { hang.await(); null }
        repeat(12) { deliver("Dinner at $it?") }
        assertEquals(12, only.lines().size)
        finished()
    }

    @Test fun `the model throws - the rules alone`() {
        for (error in listOf<() -> Throwable>({ IllegalStateException("broken") }, { UnsatisfiedLinkError("no library") }, { OutOfMemoryError("full") })) {
            phone.app.getSystemService(android.app.NotificationManager::class.java).cancelAll()
            model { throw error() }
            assertTrue(deliver("Dinner at 8?") < 3_000)
            assertEquals("Dinner at 8?", only.lines().last())
            finished()
        }
        assertTrue(ports.read.isEmpty())
    }

    // ---- Late

    /** The model answers [kind] when the notification of the rules is out. */
    private fun late(body: String, kind: MessageKind, from: String = ASHA, between: () -> Unit = {}) {
        val wait = gate()
        model { if (it == body) { wait.await(); says(kind) } else null }
        deliver(body, from)
        between()
        val index = ports.read.size
        wait.countDown()
        eventually("in the index") { ports.read.size == index + 1 }
        // The correction comes right after the index. Nothing tells the end of one that changes nothing.
        Thread.sleep(500)
    }

    @Test fun `late - a scam warning takes the place, silently`() {
        late("Dinner at 8?", MessageKind.SCAM) { assertEquals(listOf("Dinner at 8?"), only.lines()); assertFalse(only.isSilent()) }
        eventually("the warning") { only.title() == "Likely a scam" }
        assertTrue(only.isSilent())
        assertFalse("Dinner" in only.readable(), only.readable())
        finished()
    }

    @Test fun `late - another layout and another category`() {
        late("Your invoice is here", MessageKind.BILL)
        eventually("the layout of a bill") { only.title() == "Airtel · ₹699" }
        assertTrue(only.isSilent())
        assertEquals("category:bills:sound", only.channelId)
    }

    @Test fun `late - the category alone puts it on the other channel, with its text`() {
        late("Only today for you", MessageKind.OFFER)
        eventually("the other channel") { only.channelId.startsWith("category:offers") }
        assertEquals(listOf("Only today for you"), only.lines())
        assertTrue(only.isSilent())
    }

    @Test fun `late - the same answer changes nothing on the screen`() {
        var first: String? = null
        late("Dinner at 8?", MessageKind.PERSONAL) { first = stamp() }
        assertEquals(first, stamp())
        assertEquals(listOf(MessageKind.PERSONAL), readings(), "but the index has it")
    }

    /** An offer for the rules, and a number beside the word "code" in it. */
    private val gatePass = "Big sale at the fair, your entry code: 330918"
    private fun hideCodes() {
        ports.settingsState.value = AppSettings().let { it.copy(notifications = it.notifications.copy(lockScreen = LockScreenText.HIDE_CODES)) }
        shadowOf(phone.app.getSystemService(android.app.KeyguardManager::class.java)).setKeyguardLocked(true)
    }

    @Test fun `no model - a lone number of a stranger stays hidden and ordinary words stay visible`() {
        hideCodes()
        for (body in listOf("Dinner at eight", "See you in 2026", "Bring Rs 4999", "Meet at 18:30")) {
            deliver(body)
            assertTrue(body in only.lines(), body)
        }
        deliver("Tell the guard 330918")
        assertFalse("330918" in only.readable(), only.readable())
        phone.app.getSystemService(android.app.NotificationManager::class.java).cancelAll()
        ports.names[ASHA] = "Asha"
        deliver("Tell the guard 123456")
        assertEquals(listOf("Tell the guard 123456"), only.lines())
        finished()
    }

    @Test fun `late - until the answer a possible code is hidden on the lock screen, and shown when it is none`() {
        hideCodes()
        late(gatePass, MessageKind.OFFER) { assertFalse("330918" in only.readable(), only.readable()) }
        eventually("the text") { "330918" in only.lines().lastOrNull().orEmpty() }
        assertTrue(only.isSilent())
        assertEquals(1, phone.shown.size)
    }

    /** No word such as "code" stands beside it, so only the model can tell. */
    @Test fun `late - until the answer a lone number of a stranger is hidden on the lock screen`() {
        hideCodes()
        late("Tell the guard 330918", MessageKind.OFFER) { assertFalse("330918" in only.readable(), only.readable()) }
        eventually("the text") { "330918" in only.lines().lastOrNull().orEmpty() }
    }

    @Test fun `late - a sign without a width does not show a lone number`() {
        hideCodes()
        late("Tell the guard 330\u200B918", MessageKind.OFFER) { assertFalse("918" in only.readable(), only.readable()) }
    }

    @Test fun `late - the same when only Android's settings hide the codes`() {
        val manager = phone.app.getSystemService(android.app.NotificationManager::class.java)
        deliver("Your code is 482916", from = "JD-SWIGGY-T")
        manager.getNotificationChannel("category:otp:sound").lockscreenVisibility = android.app.Notification.VISIBILITY_SECRET
        manager.cancelAll()
        shadowOf(phone.app.getSystemService(android.app.KeyguardManager::class.java)).setKeyguardLocked(true)
        late("Tell the guard 330918", MessageKind.OFFER) { assertFalse("330918" in only.readable(), only.readable()) }
        eventually("the text") { "330918" in only.lines().lastOrNull().orEmpty() }
    }

    @Test fun `not sorted yet - a lone number is hidden on the lock screen, also in the figures of another script`() {
        hideCodes()
        ports.sorting = { error("the index is broken") }
        for (code in listOf("330918", "३३०९१८", "৩৩০ ৯১৮")) {
            deliver("Tell the guard $code")
            phone.shown.forEach { assertFalse(code in it.notification.readable(), it.notification.readable()) }
        }
        assertTrue(phone.shown.isNotEmpty())
    }

    @Test fun `late - numbers that are no code are never hidden`() {
        hideCodes()
        val wait = gate()
        model { wait.await(); null }
        for (body in listOf("Big sale of 2026", "Big sale from Rs 4999", "Sale at 18:30", "Sale for card XX4321", "Sale 2500 of 9000 left", "Sale, call 9000001234", "Big sale, no number")) {
            deliver(body)
            assertTrue(body in phone.shown.maxBy { it.notification.`when` }.notification.readable(), body)
        }
    }

    /** The model of the app catches its own errors and then answers null. */
    @Test fun `the model fails, at once or late - a possible code stays hidden on the lock screen`() {
        hideCodes()
        for (fails in listOf<() -> ModelReading?>({ null }, { error("broken") })) for (late in listOf(false, true)) {
            val wait = gate()
            if (!late) wait.countDown()
            model { wait.await(); fails() }
            deliver("Tell the guard 330918")
            deliver(gatePass, RAVI)
            wait.countDown()
            Thread.sleep(300)
            assertTrue(phone.shown.isNotEmpty())
            phone.shown.forEach { assertFalse("330918" in it.notification.readable(), it.notification.readable()) }
            phone.app.getSystemService(android.app.NotificationManager::class.java).cancelAll()
        }
    }

    /** The system has only the covered notification after a new start. */
    @Test fun `the model fails, new start - a possible code is hidden again at the next lock`() {
        hideCodes()
        model { null }
        deliver("Tell the guard 330918")
        assertFalse("330918" in only.readable(), only.readable())
        shadowOf(phone.app.getSystemService(android.app.KeyguardManager::class.java)).setKeyguardLocked(false)
        phone.start().start()
        eventually("the text") { "330918" in only.lines().lastOrNull().orEmpty() }
        assertEquals(android.app.Notification.VISIBILITY_SECRET, only.visibility)
    }

    @Test fun `new start, and the message above it is deleted - a possible code stays hidden`() {
        hideCodes()
        model { null }
        deliver("Dinner at 8?"); deliver("Tell the guard 330918")
        phone.start().start()
        val stamp = stamp()
        val first = ports.messageId(row(0))
        ports.indexed[first] = ports.indexed.getValue(first).copy(binnedAt = phone.time)
        runBlocking { ports.binned.subscriptionCount.first { it > 0 }; ports.binned.emit(listOf(row(0))) }
        eventually("made anew") { stamp() != stamp }
        assertFalse("330918" in only.readable(), only.readable())
    }

    @Test fun `previews go off and on, and the message above is deleted - a possible code stays hidden`() {
        hideCodes()
        shadowOf(phone.app.getSystemService(android.app.KeyguardManager::class.java)).setKeyguardLocked(false)
        model { null }
        phone.telephony.start()
        deliver("Dinner at 8?"); deliver("Tell the guard 330918")
        eventually("the text") { "330918" in only.readable() }
        fun preview(on: Boolean) { ports.settingsState.value = ports.settingsState.value.let { it.copy(notifications = it.notifications.copy(preview = on)) } }
        preview(false)
        eventually("covered") { "330918" !in only.readable() }
        preview(true)
        val stamp = stamp()
        val first = ports.messageId(row(0))
        ports.indexed[first] = ports.indexed.getValue(first).copy(binnedAt = phone.time)
        runBlocking { ports.binned.subscriptionCount.first { it > 0 }; ports.binned.emit(listOf(row(0))) }
        eventually("made anew") { stamp() != stamp }
        assertEquals(android.app.Notification.VISIBILITY_SECRET, only.visibility)
    }

    @Test fun `in time - the model says that it is no code, so nothing was hidden`() {
        hideCodes()
        model { says(MessageKind.OFFER) }
        deliver(gatePass)
        assertTrue("330918" in only.lines().last(), only.readable())
    }

    @Test fun `late - the answer comes while the notification of the rules goes out`() {
        val wait = gate()
        // The notifier asks for the settings when it begins with the sorted notification. Then the answer comes, too late for this one.
        ports.asksSettings = {
            val sorts = Thread.currentThread().stackTrace.any { it.className.endsWith(".Notifier") && it.methodName == "sorted" }
            if (sorts && wait.count > 0) { wait.countDown(); Thread.sleep(200) }
        }
        model { wait.await(); says(MessageKind.SCAM) }
        deliver("Dinner at 8?")
        assertEquals(0L, wait.count, "the answer came at that moment")
        eventually("the warning") { only.title() == "Likely a scam" }
        assertEquals(listOf(MessageKind.SCAM), readings())
        finished()
    }

    @Test fun `late - it may still be a code, so it stays hidden on the lock screen`() {
        hideCodes()
        late(gatePass, MessageKind.PERSONAL) { assertFalse("330918" in only.readable(), only.readable()) }
        assertFalse("330918" in only.readable(), only.readable())
    }

    @Test fun `late - an earlier code in the same chat keeps the notification hidden`() {
        hideCodes()
        val wait = gate()
        model { if (it == gatePass) { wait.await(); says(MessageKind.OFFER) } else null }
        deliver("My door code: 482916")
        deliver(gatePass)
        wait.countDown()
        eventually("in the index") { ports.read.size == 1 }
        Thread.sleep(500)
        assertTrue(phone.shown.isNotEmpty())
        phone.shown.forEach { assertFalse("482916" in it.notification.readable(), it.notification.readable()) }
    }

    @Test fun `late - a sure code keeps its notification`() {
        var first: String? = null
        late(otp, MessageKind.SCAM) { first = stamp() }
        assertEquals(first, stamp())
        assertEquals(listOf(MessageKind.SCAM), readings())
    }

    @Test fun `late - removed by the user, it does not come back`() {
        late("Dinner at 8?", MessageKind.SCAM) { phone.app.getSystemService(android.app.NotificationManager::class.java).cancelAll() }
        assertTrue(phone.shown.isEmpty())
    }

    @Test fun `late - more than five seconds, only the index`() {
        var first: String? = null
        late("Dinner at 8?", MessageKind.SCAM) { first = stamp(); Thread.sleep(Inbound.MODEL_LATE + 100) }
        assertEquals(first, stamp())
        assertEquals(listOf(MessageKind.SCAM), readings())
    }

    @Test fun `late - the user wants nothing of the new category, so it goes`() {
        ports.settingsState.value = AppSettings().let { it.copy(notifications = it.notifications.copy(categories = it.notifications.categories + (CategoryId.OFFERS to NotifyMode.NONE))) }
        late("Only today for you", MessageKind.OFFER) { assertEquals(1, phone.shown.size) }
        assertTrue(phone.shown.isEmpty())
        assertTrue(phone.all.isEmpty(), "no empty group either")
    }

    @Test fun `late - the user wanted nothing of what the rules said, so this is its first notification`() {
        ports.settingsState.value = AppSettings().let { it.copy(notifications = it.notifications.copy(categories = it.notifications.categories + (CategoryId.OFFERS to NotifyMode.NONE))) }
        late("Big sale of my car, come", MessageKind.PERSONAL) { assertTrue(phone.shown.isEmpty()) }
        assertEquals(listOf("Big sale of my car, come"), only.lines())
        assertFalse(only.isSilent())
    }

    // ---- Several messages

    @Test fun `late - only this message leaves the notification of the chat, on the screen and behind the buttons`() {
        deliver("Hello")
        val line = "Pay here now"
        late(line, MessageKind.SCAM) { assertEquals(listOf("Hello", line), only.lines()) }
        eventually("corrected") { phone.shown.size == 2 && phone.shown.any { it.notification.lines() == listOf("Hello") } }
        val scam = phone.shown.single { it.notification.title() == "Likely a scam" }
        val chat = phone.shown.single { it.tag != scam.tag }.notification
        assertEquals(listOf("Hello"), chat.lines())
        assertFalse(line in chat.readable(), chat.readable())
        assertEquals(listOf(row(0).let { "${it.store}:${it.id}" }), chat.intentOf("Mark read").getStringArrayExtra("refs")!!.toList())
        assertEquals(listOf(row(1).let { "${it.store}:${it.id}" }), scam.notification.intentOf("Delete").getStringArrayExtra("refs")!!.toList())
        assertTrue(chat.isSilent() && scam.notification.isSilent())
    }

    @Test fun `late - a newer message came in the meantime and keeps its line`() {
        late("Pay here now", MessageKind.SCAM) { deliver("Are you there?") }
        assertEquals(setOf("Likely a scam", ASHA), phone.shown.map { it.notification.title() }.toSet())
        eventually("the old line is gone") { phone.shown.single { it.notification.title() == ASHA }.notification.lines().size == 1 }
        assertEquals(listOf("Are you there?"), phone.shown.single { it.notification.title() == ASHA }.notification.lines())
    }

    @Test fun `late - an older warning joins the chat above its newest message`() {
        deliver("First")
        late("Is it a scam?", MessageKind.PERSONAL) { deliver("Last") }
        assertEquals(listOf("First", "Is it a scam?", "Last"), only.lines())
        assertEquals(listOf("SMS:1", "SMS:2", "SMS:3"), only.intentOf("Reply").getStringArrayExtra("refs")!!.toList())
        assertEquals(phone.time, only.`when`)
    }

    @Test fun `late - another category with a newer message below it - both lines in their order`() {
        late("Only today for you", MessageKind.OFFER) { deliver("Are you there?") }
        assertEquals(listOf("Only today for you", "Are you there?"), only.lines())
    }

    @Test fun `two messages at once - each gets its own answer, in time and late`() {
        for (slow in listOf(0L, 700L)) {
            phone.app.getSystemService(android.app.NotificationManager::class.java).cancelAll()
            ports.read.clear()
            val both = java.util.concurrent.CyclicBarrier(2)
            val model = model { body ->
                both.await(5, java.util.concurrent.TimeUnit.SECONDS) // One does not wait for the other.
                Thread.sleep(slow)
                says(if ("Pay" in body) MessageKind.SCAM else MessageKind.PERSONAL)
            }
            phone.time += 60_000
            val all = listOf(phone.sms("Pay here now $slow", ASHA), phone.sms("Dinner at 8? $slow", RAVI)).map(phone.journal::add)
            all.map { phone.launch { phone.telephony.inbound.receive(it) } }.forEach { it.join(10_000) }
            eventually("both are right, $slow") { phone.shown.map { it.notification.title() }.toSet() == setOf("Likely a scam", RAVI) }
            eventually("both readings are in the index") { readings().toSet() == setOf(MessageKind.SCAM, MessageKind.PERSONAL) }
            assertEquals(2, model.asked.size)
            finished()
        }
    }

    @Test fun `two messages of one sender at once, both late and both a scam - two warnings, and no old line stays`() {
        val wait = gate()
        val model = model { wait.await(); says(MessageKind.SCAM) }
        phone.time += 60_000
        listOf("Pay here", "Pay there").map { phone.journal.add(phone.sms(it)) }.map { phone.launch { phone.telephony.inbound.receive(it) } }.forEach { it.join(10_000) }
        assertEquals(setOf("Pay here", "Pay there"), only.lines().toSet())
        wait.countDown()
        eventually("two warnings") { phone.shown.map { it.notification.title() } == listOf("Likely a scam", "Likely a scam") }
        assertEquals(2, model.asked.size)
    }

    // ---- The model ends the app

    @Test fun `killed inside the model - nobody asked it again, so a possible code stays hidden on the lock screen`() {
        hideCodes()
        model { phone.kill(); null }
        phone.launch { phone.deliver(phone.sms("Tell the guard 330918")) }
        phone.awaitKill()
        phone.start()
        runBlocking { phone.telephony.resume() }
        eventually("finished") { phone.journal.open().isEmpty() }
        assertFalse("330918" in only.readable(), only.readable())
    }

    @Test fun `killed inside the model - the second try does not ask it, and nothing is lost`() {
        val model = model { phone.kill(); null }
        phone.launch { phone.deliver(phone.sms("Dinner at 8?")) }
        phone.awaitKill()
        assertEquals(1, phone.journal.open().size)
        phone.start()
        runBlocking { phone.telephony.resume() }
        eventually("finished") { phone.journal.open().isEmpty() }
        assertEquals(1, model.asked.size)
        assertEquals(1, phone.shown.size)
        assertEquals(listOf<String?>("Dinner at 8?"), phone.store.rows("sms").map { it["body"] })
    }

    @Test fun `kept before the first unlock, or without our journal - the model is not asked`() {
        val model = model { says(MessageKind.SCAM) }
        BeforeUnlock.keep(phone.app, phone.sms("Dinner at 8?"), IncomingKind.SMS, null) { phone.time }
        phone.start()
        runBlocking { phone.telephony.resume() }
        eventually("shown") { phone.shown.size == 1 }
        finished()
        runBlocking { phone.telephony.inbound.receiveWithoutJournal(phone.sms("Lunch?", RAVI), phone.time) }
        assertEquals(2, phone.shown.size)
        assertTrue(model.asked.isEmpty(), "${model.asked}")
    }
}
