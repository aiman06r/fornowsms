package com.dhananjaytech.messages.plan

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.motion.AppMotion
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.fake.FakeData
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationRepository
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MessageRepository
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.ReminderRepository
import com.dhananjaytech.messages.model.Repeat
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import com.dhananjaytech.messages.plan.common.Load
import com.dhananjaytech.messages.plan.money.MoneyModel
import com.dhananjaytech.messages.plan.reminders.Agenda
import com.dhananjaytech.messages.plan.reminders.AgendaDay
import com.dhananjaytech.messages.plan.reminders.AgendaSync
import com.dhananjaytech.messages.plan.reminders.RemindersModel
import com.dhananjaytech.messages.plan.reminders.StripMap
import com.dhananjaytech.messages.plan.reminders.rememberAgendaSync
import com.dhananjaytech.messages.plan.reminders.rememberStripMap
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/** The findings of the second review that belong to this module. */
@Config(qualifiers = "en-rIN-w390dp-h1500dp-xhdpi")
class SecondLookTest : Stage() {
    private val today = LocalDate.of(2026, 12, 25)
    private val day = 86_400_000L

    private class Clock(var time: Long = FakeData.NOW, override var zone: String = FakeData.ZONE) : AppClock {
        override fun now() = time
    }

    private fun at(phone: Clock): AppGraph { val fake = graph(); return object : AppGraph by fake { override val clock: AppClock = phone } }

    /** The next round of a paid bill counts from a week before its day, also when the page is open at midnight. */
    @Test fun whatIsToPayChangesAtMidnight() {
        val phone = Clock(FakeData.time(2026, 12, 25) - 1_000)
        val bill = FakeData.reminders.first { it.id.value == "r1" }.copy(repeat = Repeat.MONTHLY)
        val next = bill.copy(id = ReminderId("next"), at = FakeData.time(2027, 1, 1), amount = Money(777_00), sourceMessageId = null)
        show(waitFor = "HDFC Bank", tab = 2) { MoneyScreen(at(phone).with(open = listOf(next), done = listOf(bill.copy(done = true))), money, contentPadding = bars) }
        assertFalse("₹777" in spoken())
        phone.time += 1_000
        await("₹777")
    }

    // ---- 1: the form never shows a payment or a bill while Money is locked

    private val bank = "Rs 1,856.00 debited from A/c XX4821 at Swiggy"

    private fun formOf(kind: MessageKind, detail: Detail?, words: String): LockedGraph {
        val fake = graph(AppSettings(startDone = true, lock = LockSettings(afterSeconds = 0).with(LockScope.MONEY, true)))
        val sample = runBlocking { fake.messages.message(MessageId("m17")).first()!! }
        val real = LockedGraph(fake)
        val graph = object : AppGraph by real {
            override val messages = object : MessageRepository by fake.messages {
                override fun message(id: MessageId): Flow<Message?> = flowOf(sample.copy(id = id, body = words, insight = sample.insight!!.copy(kind = kind, detail = detail, reminderHint = null)))
            }
        }
        show { ReminderEditScreen(graph, {}, fromMessage = MessageId("new")) }
        return real
    }

    private fun covered(kind: MessageKind, detail: Detail?) {
        val graph = formOf(kind, detail, bank)
        await("Unlock Money")
        rule.waitForIdle()
        listOf("1,856", "1856", "4821", "Swiggy").forEach { assertFalse("$it is there", it in spoken()) }
        shoot("edit_payment_locked")
        graph.lock.unlock(LockScope.MONEY)
        await(bank)
        graph.lock.lockNow()
        await("Unlock Money")
        assertFalse("locked again", "4821" in spoken())
    }

    @Test fun aLockedPaymentDoesNotFillTheForm() = covered(MessageKind.TRANSACTION, null)
    @Test fun aLockedBillDoesNotFillTheForm() = covered(MessageKind.BILL, Detail.Bill(null, null, null, null, null, "bills"))

    @Test fun aLockedBalanceDoesNotFillTheForm() = covered(MessageKind.SERVICE, Detail.Balance(Money(185_600), "4821"))

    @Test fun anotherMessageFillsTheFormWhileMoneyIsLocked() {
        formOf(MessageKind.PERSONAL, null, "Dinner at Asha's on Sunday")
        await("Dinner at Asha's on Sunday")
        assertFalse("Unlock Money" in spoken())
    }

    // ---- 7: the names behind reminders

    private fun nameless(count: Int) = List(count) { i ->
        Reminder(ReminderId("x$i"), ReminderKind.EVENT, "AD-MYAPPS-S", FakeData.NOW + i * day, sourceMessageId = MessageId("s$i"), detail = Detail.Event(null, null, FakeData.NOW + i * day, emptyList(), null))
    }

    private fun withNames(list: List<Reminder>, title: Flow<String>): AppGraph {
        val fake = graph()
        val sample = runBlocking { fake.messages.message(MessageId("m4")).first()!! }
        val chat = runBlocking { fake.conversations.conversation(sample.conversationId).first()!! }
        return object : AppGraph by fake {
            override val reminders = object : ReminderRepository by fake.reminders { override fun reminders(filter: ReminderFilter): Flow<List<Reminder>> = flowOf(list) }
            override val messages = object : MessageRepository by fake.messages { override fun message(id: MessageId): Flow<Message?> = flowOf(sample.copy(id = id, address = "AD-MYAPPS-S", insight = null)) }
            override val conversations = object : ConversationRepository by fake.conversations { override fun conversation(id: ConversationId): Flow<Conversation?> = title.map { chat.copy(id = id, title = it) } }
        }
    }

    /** Eight threads write while the main thread reads in snapshots, as Compose does. Nothing is lost and nothing breaks. */
    @Test fun namesFromManyThreadsAllArrive() {
        val list = nameless(2_000)
        val model = RemindersModel(withNames(list, flowOf("My Apps")))
        val left = AtomicInteger(8)
        val jobs = List(8) { t -> CoroutineScope(Dispatchers.Default).launch { model.learn(list.filterIndexed { i, _ -> i % 5 == t % 5 || i % 7 == t % 7 }); left.decrementAndGet() } }
        while (left.get() > 0) androidx.compose.runtime.snapshots.Snapshot.takeSnapshot().run { enter { list.count { it.id in model.origins } }; dispose() }
        jobs.forEach { assertFalse(it.isCancelled) }
        assertEquals(2_000, model.origins.size)
    }

    @Test fun aNewNameOfTheSenderComesWithTheNextVisit() {
        val title = MutableStateFlow("Old name")
        val model = RemindersModel(withNames(nameless(3), title))
        val seen = watch(model)
        until { model.origins.values.map { it.sender } == List(3) { "Old name" } }
        title.value = "New name"
        // The flow starts afresh, as it does when the page comes back.
        model.retry()
        until { model.origins.values.map { it.sender } == List(3) { "New name" } }
        seen.cancel()
    }

    private fun watch(model: RemindersModel): Job = CoroutineScope(Dispatchers.Main.immediate).launch { model.state.collect { } }
    private fun until(what: () -> Boolean) = rule.waitUntil(5_000) { rule.waitForIdle(); what() }

    // ---- 10: a journey, midnight

    @Test fun remindersFollowTheZoneOfThePhone() {
        val clock = Clock()
        val model = RemindersModel(at(clock))
        val seen = watch(model)
        fun today() = (model.state.value as? Load.Ready)?.value?.today
        until { today() == LocalDate.of(2026, 12, 25) }
        clock.zone = "America/Los_Angeles"
        model.retry()
        until { today() == LocalDate.of(2026, 12, 24) }
        seen.cancel()
    }

    @Test fun moneyFollowsTheZoneOfThePhone() {
        val clock = Clock()
        val model = MoneyModel(at(clock))
        val seen = CoroutineScope(Dispatchers.Main.immediate).launch { model.state.collect { } }
        fun today() = (model.state.value as? Load.Ready)?.value?.today
        until { today() == LocalDate.of(2026, 12, 25) }
        clock.zone = "America/Los_Angeles"
        model.retry()
        until { today() == LocalDate.of(2026, 12, 24) }
        seen.cancel()
    }

    /** What the page says about today, and the same a day later without a touch. */
    private fun overMidnight(name: String, content: @androidx.compose.runtime.Composable (AppGraph) -> Unit) {
        val clock = Clock()
        val graph = at(clock)
        show { content(graph) }
        await("Today", substring = true)
        rule.waitForIdle()
        clock.time += day
        rule.mainClock.advanceTimeBy(61_000)
        rule.waitUntil(5_000) { rule.waitForIdle(); "esterday" in spoken() }
        assertFalse("$name still says today", "Today" in spoken())
    }

    @Test fun anAccountStaysRightOverMidnight() = overMidnight("account") { AccountScreen(it, FakeData.accounts.first().id, {}, {}) }

    @Test fun anAccountShowsTheMonthOfTheNewZone() {
        val phone = Clock()
        val fake = graph()
        val first = FakeData.entries.first()
        val graph = object : AppGraph by fake {
            override val clock: AppClock = phone
            override val money = object : com.dhananjaytech.messages.model.MoneyRepository by fake.money {
                // Two in the morning of 1 December in India is still November in California.
                override fun entries(accountId: com.dhananjaytech.messages.model.AccountId?) = flowOf(androidx.paging.PagingData.from(listOf(first.copy(at = FakeData.dec(1, 2, 0)))))
            }
        }
        show { AccountScreen(graph, FakeData.accounts.first().id, {}, {}) }
        await("December 2026", substring = true)
        phone.zone = "America/Los_Angeles"
        rule.mainClock.advanceTimeBy(61_000)
        await("November 2026", substring = true)
    }

    @Test fun anEmptyDayGoesWhenItIsOver() {
        // Two seconds before midnight: the page looks again when the day should be over.
        val phone = Clock(FakeData.dec(26) - 2_000)
        val fake = graph()
        val next = FakeData.reminders.first { it.id.value == "r1" }
        val graph = object : AppGraph by fake {
            override val clock: AppClock = phone
            override val reminders = object : ReminderRepository by fake.reminders { override fun reminders(filter: ReminderFilter): Flow<List<Reminder>> = flowOf(listOf(next)) }
        }
        show(waitFor = next.title, tab = 1) { RemindersScreen(graph, reminders, contentPadding = bars) }
        rule.onNodeWithContentDescription("Friday, 25 December, 0 reminders").performClick()
        await("Nothing on this day")
        phone.time += 3_000
        rule.waitUntil(10_000) { rule.waitForIdle(); "Friday, 25 December, 0 reminders" !in spoken() }
        rule.waitForIdle()
        assertFalse("yesterday is still in the list", "Nothing on this day" in spoken())
    }

    // ---- 12: a tap on a day whose last card goes at the same moment

    @Test fun aTapOnADayThatJustBecameEmptyArrives() {
        lateinit var sync: AgendaSync
        lateinit var map: StripMap
        lateinit var motion: AppMotion
        val agenda = Agenda(today, listOf(AgendaDay(today, FakeData.reminders.take(1))), emptyList())
        show {
            map = rememberStripMap(today, 366)
            sync = rememberAgendaSync(today, map)
            motion = AppTheme.motion
            val shown = agenda.showing(sync.empty)
            SideEffect { sync.show(shown, 0) }
            Column {
                LazyRow(state = sync.strip) { items(map.days) { Box(Modifier.size(50.dp)) } }
                LazyColumn(state = sync.list) { items(shown.rows.size) { Box(Modifier.size(100.dp)) } }
            }
        }
        val gone = today.plusDays(3)
        rule.runOnIdle { sync.go(gone, filled = true, map, motion) }
        rule.waitForIdle()
        assertTrue("the tap waits for a day that never comes", sync.agenda.start(gone) >= 0)
        // A day with cards stays as it is.
        rule.runOnIdle { sync.go(today, filled = true, map, motion) }
        rule.waitForIdle()
        assertNull(sync.empty)
    }

    // ---- 13: the strip after a rotation, and with another text size. The app stays alive through both.

    @Test fun theStripMeasuresAgainAfterARotation() {
        lateinit var map: StripMap
        var low by mutableStateOf(false)
        var big by mutableStateOf(false)
        rule.setContent {
            AppTheme(Light.copy(textScale = if (big) 1.3f else 1f)) {
                val upright = LocalConfiguration.current
                CompositionLocalProvider(LocalConfiguration provides if (low) Configuration(upright).apply { screenHeightDp = 390; screenWidthDp = 844 } else upright) { map = rememberStripMap(today, 366) }
            }
        }
        rule.waitForIdle()
        val upright = map
        low = true
        rule.waitForIdle()
        assertNotEquals("on its side", upright.day, map.day)
        low = false
        rule.waitForIdle()
        assertEquals(upright.day, map.day)
        big = true
        rule.waitForIdle()
        assertNotEquals("larger text", upright.month, map.month)
    }
}
