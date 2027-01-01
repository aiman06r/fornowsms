package com.dhananjaytech.messages.plan

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import com.dhananjaytech.messages.fake.FakeData
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MessageRepository
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.ReminderRepository
import java.lang.management.ManagementFactory
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters

/** Reminders as full as on a phone with years of SMS. It counts what is built and read, and prints the times. */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class CrowdSpeedTest : Stage() {
    private val day = 86_400_000L

    /** Three of five are done. Of the open ones a third is late, so they all stand under today. */
    private fun crowd(count: Int) = List(count) { i ->
        val done = i % 5 < 3
        val at = if (done) FakeData.NOW - (i % 900 + 1) * day else if (i % 3 == 0) FakeData.NOW - (i % 30 + 1) * day else FakeData.NOW + (i % 300) * day + i
        val nameless = i % 4 == 0
        Reminder(
            ReminderId("x$i"), if (nameless) ReminderKind.EVENT else ReminderKind.BILL, if (nameless) "AD-MYAPPS-S" else "Row $i", at, allDay = !nameless,
            amount = Money(10_000L + i).takeIf { !nameless }, done = done, doneAt = at.takeIf { done }, sourceMessageId = MessageId("s$i"),
            detail = if (nameless) Detail.Event(null, null, at, emptyList(), null) else Detail.Bill("Row $i", Money(10_000L + i), null, at, null, "bills"),
        )
    }

    private fun measure(count: Int) {
        val fake = graph()
        val sample = runBlocking { fake.messages.message(MessageId("m4")).first()!! }
        val all = MutableStateFlow(crowd(count))
        val reads = AtomicInteger()
        val lists = AtomicInteger()
        val graph = object : AppGraph by fake {
            override val reminders = object : ReminderRepository by fake.reminders {
                override fun reminders(filter: ReminderFilter): Flow<List<Reminder>> = all.map { list ->
                    when (filter) {
                        ReminderFilter.UPCOMING -> list.filter { !it.done }.sortedBy { it.at }
                        ReminderFilter.DONE -> list.filter { it.done }.sortedByDescending { it.doneAt }
                        ReminderFilter.ALL -> list.sortedBy { it.at }
                    }
                }.onStart { lists.incrementAndGet() }
            }
            override val messages = object : MessageRepository by fake.messages {
                override fun message(id: MessageId): Flow<Message?> = MutableStateFlow(sample.copy(id = id, address = "AD-MYAPPS-S", body = "Parents meeting number ${id.value} is on 25 Dec", insight = null)).onStart { reads.incrementAndGet() }
            }
        }
        val rows = SemanticsMatcher("a row") { node -> node.config.any { (key, value) -> key.name == "ContentDescription" && value.toString().let { "Mark Row" in it || "Move Row" in it || "Move Parents" in it } } }
        fun built() = rule.onAllNodes(rows, useUnmergedTree = true).fetchSemanticsNodes().size
        // The time of the main thread alone is what the finger waits for.
        val bean = ManagementFactory.getThreadMXBean()
        fun main(what: () -> Unit): Long = bean.currentThreadCpuTime.let { from -> what(); (bean.currentThreadCpuTime - from) / 1_000_000 }
        var from = System.nanoTime()
        val first = main { show(Light, "Today", tab = 1) { RemindersScreen(graph, reminders, contentPadding = bars) }; await(hasText("bills to pay", substring = true)) }
        val firstWall = (System.nanoTime() - from) / 1_000_000
        val open = built()
        val readsFirst = reads.get()
        // A new message changes one reminder: the oldest of all, so its card is on top.
        from = System.nanoTime()
        val change = main {
            all.value = all.value.toMutableList().also { list -> list[3] = list[3].copy(done = false, over = false, doneAt = null, at = FakeData.NOW - 100 * day, amount = Money(77_700)) }
            await(hasText("₹777"))
        }
        val changeWall = (System.nanoTime() - from) / 1_000_000
        val list = rule.onAllNodes(hasScrollToKeyAction())[1]
        list.performScrollToIndex(30)
        rule.waitForIdle()
        val scrolled = built()
        val tab = main { rule.onNode(hasText("Done ", substring = true)).performClick(); rule.waitForIdle() }
        val done = built()
        Thread.sleep(300)
        println("CROWD $count: first $firstWall ms (main $first), change $changeWall ms (main $change), Done tab main $tab ms; rows built $open, after scroll $scrolled, in Done $done; messages read $readsFirst, in the end ${reads.get()}; lists asked for ${lists.get()}")
        assertTrue("$open rows are built", open <= 25)
        assertTrue("$scrolled rows are built", scrolled <= 25)
        assertTrue("$done done rows are built", done <= 25)
        assertTrue("${reads.get()} messages were read", reads.get() <= 120)
    }

    /** The first one also loads all classes, so only the two others can be compared. */
    @Test fun aWarmUp() = measure(1_300)
    @Test fun bThirteenHundred() = measure(1_300)
    @Test fun cTenThousand() = measure(10_000)
}
