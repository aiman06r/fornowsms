package com.dhananjaytech.messages.fake

import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationKind
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.Folder
import com.dhananjaytech.messages.model.HomeContent
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.RuleCondition
import com.dhananjaytech.messages.model.SearchQuery
import com.dhananjaytech.messages.model.SendRequest
import com.dhananjaytech.messages.model.SimChoice
import com.dhananjaytech.messages.model.SimFilter
import com.dhananjaytech.messages.model.SimRule
import com.dhananjaytech.messages.model.SortRule
import com.dhananjaytech.messages.model.UndoKind
import com.dhananjaytech.messages.model.settings.HomeSectionKind
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.SendSettings
import com.dhananjaytech.messages.model.updateLook
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class FakeAppGraphTest {
    private val aai = ConversationId("t2")
    private val inbox = ConversationFilter()

    private fun TestScope.graph() = FakeAppGraph(scope = backgroundScope)
    private suspend fun FakeAppGraph.chat(id: ConversationId) = conversations.conversation(id).first()!!

    @Test
    fun inboxHasThePrototypeRowsAndOneSenderInTwoCategories() = runTest {
        val g = graph()
        val all = g.conversations.top(inbox, 100).first()
        assertEquals(18, all.size) // 20 rows, 2 of them in Spam
        assertEquals("t1", all.first().id.value)
        assertEquals(listOf(CategoryId.OTP, CategoryId.MONEY), all.filter { it.groupKey == "HDFCBK" }.map { it.category })
        assertEquals(listOf("t3"), g.conversations.siblings(ConversationId("t1")).first().map { it.id.value })
        assertEquals(2, g.conversations.count(ConversationFilter(category = CategoryId.SPAM)).first())
        assertEquals(4, g.conversations.count(ConversationFilter(sim = SimFilter.One(FakeData.JIO))).first()) // 6 on Jio, 2 of them in Spam
    }

    @Test
    fun markReadChangesCountsAndCanBeUndone() = runTest {
        val g = graph()
        assertEquals(2, g.chat(aai).unreadCount)
        val before = g.categories.unreadCounts().first().getValue(CategoryId.PERSONAL)
        g.conversations.apply(setOf(aai), ConversationAction.MARK_READ)
        assertEquals(0, g.chat(aai).unreadCount)
        assertEquals(before - 2, g.categories.unreadCounts().first().getValue(CategoryId.PERSONAL))
        val undo = g.undo.pending.value!!
        assertEquals(UndoKind.MARK_READ, undo.kind)
        g.undo.undo(undo.id)
        assertEquals(2, g.chat(aai).unreadCount)
        assertNull(g.undo.pending.value)
    }

    @Test
    fun messagesAreCountedForEachCategoryAndTheBarCountsPeopleOnly() = runTest {
        val g = graph()
        val counts = g.categories.messageCounts().first()
        assertTrue(counts.getValue(CategoryId.PERSONAL) > 0)
        assertEquals(null, counts[CategoryId.SPAM])
        assertEquals(counts.getValue(CategoryId.ALL), (counts - CategoryId.ALL).values.sum())
        // A message in the bin is not counted.
        g.conversations.apply(setOf(aai), ConversationAction.DELETE)
        assertTrue(g.categories.messageCounts().first().getValue(CategoryId.ALL) < counts.getValue(CategoryId.ALL))

        val unread = ConversationFilter(unreadOnly = true)
        val people = g.conversations.top(unread.copy(peopleOnly = true), 100).first()
        assertTrue(people.isNotEmpty() && people.none { it.kind == ConversationKind.COMPANY })
        assertTrue(people.size < g.conversations.count(unread).first())
    }

    @Test
    fun deleteGoesToBinAndRestoreBringsItBack() = runTest {
        val g = graph()
        g.conversations.apply(setOf(aai), ConversationAction.DELETE)
        assertTrue(g.conversations.top(inbox, 100).first().none { it.id == aai })
        val binned = g.conversations.top(ConversationFilter(folder = Folder.BIN), 100).first().single()
        assertEquals(aai, binned.id)
        assertNotNull(binned.binnedAt)
        g.conversations.apply(setOf(aai), ConversationAction.RESTORE)
        assertEquals(6, g.messages.indexOf(aai, MessageId("m2a"))!! + 1)
    }

    @Test
    fun pinArchiveSpamAndNotSpam() = runTest {
        val g = graph()
        val rohan = ConversationId("t5")
        g.conversations.apply(setOf(rohan), ConversationAction.PIN)
        assertEquals(2, g.conversations.count(ConversationFilter(pinned = true)).first())
        g.conversations.apply(setOf(rohan), ConversationAction.ARCHIVE)
        assertEquals(listOf(rohan), g.conversations.top(ConversationFilter(folder = Folder.ARCHIVE), 10).first().map { it.id })
        g.conversations.apply(setOf(rohan), ConversationAction.SPAM)
        assertEquals(CategoryId.SPAM, g.chat(rohan).category)
        g.conversations.apply(setOf(rohan), ConversationAction.NOT_SPAM)
        assertEquals(CategoryId.PERSONAL, g.chat(rohan).category)
    }

    @Test
    fun sendWithDelayIsHeldThenDeliveredAndUndoPutsTheTextBack() = runTest {
        val g = graph()
        g.settings.update { it.copy(sending = SendSettings(delaySeconds = 5)) }
        g.composer.saveDraft(aai, Draft("On my way"))
        assertEquals("On my way", g.chat(aai).draft)

        val first = g.composer.send(SendRequest(aai, "On my way", FakeData.AIRTEL))
        assertEquals(DeliveryState.HELD, g.messages.message(first).first()!!.state)
        assertNull(g.chat(aai).draft)
        g.undo.undo(g.undo.pending.value!!.id)
        assertNull(g.messages.message(first).first())
        assertEquals("On my way", g.composer.draft(aai).first()!!.body)

        val second = g.composer.send(SendRequest(aai, "On my way", FakeData.AIRTEL))
        runCurrent()
        advanceTimeBy(7_000)
        val sent = g.messages.message(second).first()!!
        assertEquals(DeliveryState.DELIVERED, sent.state)
        assertEquals(FakeData.AIRTEL, sent.simId)
        assertEquals(second, g.chat(aai).last!!.id)
    }

    @Test
    fun replySimFollowsTheRulesAndTheChatsOwnChoice() = runTest {
        val g = graph()
        val rohan = ConversationId("t5") // last message came on Jio
        assertEquals(FakeData.JIO, g.sims.replySim(rohan).first()!!.id)
        g.settings.update { it.copy(sims = it.sims.copy(replyWith = SimChoice(SimRule.FIXED, FakeData.AIRTEL))) }
        assertEquals(FakeData.AIRTEL, g.sims.replySim(rohan).first()!!.id)
        g.settings.update { it.copy(sims = it.sims.copy(replyWith = SimChoice(SimRule.ASK))) }
        assertNull(g.sims.replySim(rohan).first())
        assertNull(g.sims.newMessageSim().first())
    }

    @Test
    fun homeFollowsTheHomeLayoutSettings() = runTest {
        val g = graph()
        val kinds = g.home.content().first().map { it.section.kind }
        assertEquals(listOf(HomeSectionKind.CODE_TICKET, HomeSectionKind.BILLS, HomeSectionKind.TRIPS, HomeSectionKind.PARCELS, HomeSectionKind.PINNED), kinds)
        assertEquals("482916", (g.home.content().first().first() as HomeContent.Code).otp.code)
        g.settings.update { s -> s.copy(home = s.home.copy(sections = s.home.sections.reversed().map { it.copy(on = it.kind != HomeSectionKind.BILLS) })) }
        val changed = g.home.content().first().map { it.section.kind }
        assertEquals(HomeSectionKind.SHORTCUTS, changed.first())
        assertTrue(HomeSectionKind.BILLS !in changed)
        g.clock.time += 10 * 60_000 // the code has expired
        g.settings.updateLook { it.copy(glass = 0.2f) } // any change makes the flow run again
        assertTrue(g.home.content().first().none { it is HomeContent.Code })
    }

    @Test
    fun ruleWithPreviewMovesMatchingChats() = runTest {
        val g = graph()
        val rule = SortRule("r", FakeData.SCHOOL, listOf(RuleCondition.BodyContains("appointment")))
        assertEquals(1, g.categories.preview(rule).first().messageCount)
        g.categories.saveRule(rule)
        assertEquals(FakeData.SCHOOL, g.chat(ConversationId("t17")).category)
        g.conversations.move(setOf(ConversationId("t17")), CategoryId.PERSONAL, always = true)
        assertTrue(g.categories.rules.first().any { it.conditions == listOf(RuleCondition.SenderIs("APOLLO"), RuleCondition.InTab(CategoryId.HEALTH)) })
    }

    @Test
    fun searchStarsRemindersAndMoney() = runTest {
        val g = graph()
        assertEquals(listOf("m4"), g.search.count(SearchQuery(text = "electricity")).first().let { _ ->
            g.db.value.messages.filter { it.body.contains("electricity") }.map { it.id.value }
        })
        assertEquals(2, g.search.count(SearchQuery(hasCode = true)).first())
        assertEquals(1, g.search.count(SearchQuery(hasLink = true)).first())
        assertEquals(0, g.search.count(SearchQuery()).first())

        g.messages.apply(setOf(MessageId("m5")), MessageAction.STAR)
        assertTrue(g.db.value.messages.first { it.id.value == "m5" }.starred)

        val upcoming = g.reminders.reminders().first()
        assertEquals("r6", upcoming.first().id.value) // the parcel, today 7 PM
        g.reminders.setDone(ReminderId("r1"), true)
        assertTrue(g.reminders.reminders(ReminderFilter.DONE).first().any { it.id.value == "r1" })
        assertTrue(g.reminders.reminders().first().any { it.title == "Tata Power" && it.at == FakeData.time(2027, 1, 28) }) // monthly repeat

        val summary = g.money.summary(FakeData.dec(1), FakeData.time(2027, 1, 1)).first()
        assertEquals(9_250_000, summary.income.minor)
        assertEquals(339_800, summary.spent.minor)
    }

    @Test
    fun eachLockOpensByItself() = runTest {
        val g = graph()
        g.settings.update { it.copy(lock = it.lock.with(LockScope.WHOLE_APP, true).with(LockScope.MONEY, true)) }
        g.lock.lockNow()
        assertTrue(!g.lock.unlocked.value && !g.lock.unlocked(LockScope.MONEY).value && g.lock.unlocked(LockScope.CHOSEN_CHATS).value)
        g.lock.unlock(LockScope.WHOLE_APP)
        assertTrue(g.lock.unlocked.value && !g.lock.unlocked(LockScope.MONEY).value)
        g.lock.unlock(LockScope.MONEY)
        assertTrue(g.lock.unlocked(LockScope.MONEY).value)
    }

    @Test
    fun aBalanceIsNotFoundWithoutPayments() = runTest {
        val g = graph()
        g.db.update { db -> db.copy(messages = db.messages.map { m -> if (m.id.value != "m3") m else m.copy(body = "Avl bal INR 48,210", insight = m.insight!!.copy(kind = MessageKind.SERVICE, detail = Detail.Balance(Money(48_210_00), "2468"))) }) }
        assertEquals(1, g.search.count(SearchQuery("48,210")).first())
        assertEquals(0, g.search.count(SearchQuery("48,210", withoutPayments = true)).first())
    }
}
