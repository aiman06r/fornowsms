package com.dhananjaytech.messages.data

import com.dhananjaytech.messages.data.index.Unfinished
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.Folder
import com.dhananjaytech.messages.model.HomeContent
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.SimFilter
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.settings.HomeSectionKind
import kotlinx.coroutines.flow.first
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** A list that shows one SIM changes and shows only that SIM. */
class OneSimTest : DataTest() {
    private val friend = "+919000000001"
    private val work = SimFilter.One(SimId(1))
    private val home = SimFilter.One(SimId(2))
    private suspend fun undo() { data.undo.undo(assertNotNull(data.undo.pending.value).id) }
    private suspend fun unread(sim: SimFilter) = data.conversations.top(ConversationFilter(sim = sim), 10).first().sumOf { it.unreadCount }
    private suspend fun chats(sim: SimFilter, folder: Folder = Folder.INBOX) = data.conversations.count(ConversationFilter(folder, sim = sim)).first()
    private suspend fun both() { phone.sms(friend, "for work", NOW - MIN, sim = 1); phone.sms(friend, "for home", NOW, sim = 2); data.syncer.sync() }
    private suspend fun id() = data.conversations.top(ConversationFilter(), 1).first().single().id

    @Test fun markAllReadLeavesTheOtherSim() = test {
        both()
        data.conversations.markAllRead(ConversationFilter(sim = work))
        assertEquals(listOf(0, 1, 1), listOf(unread(work), unread(home), unread(SimFilter.All)))
        assertEquals(1, phone.count("read = 1"))
        undo()
        assertEquals(listOf(1, 1), listOf(unread(work), unread(home)))
        assertEquals(0, phone.count("read = 1"))
    }

    @Test fun markAllReadLeavesTheBin() = test {
        val old = phone.sms(friend, "in the bin", NOW - 2 * MIN)
        data.syncer.sync()
        // Android did not take the read mark, so the message lies unread in the bin.
        phone.updatesOnly = "0"
        data.conversations.apply(setOf(id()), ConversationAction.DELETE)
        phone.updatesOnly = null
        data.arrival(Ref(0, phone.sms(friend, "new", NOW)))
        data.conversations.markAllRead(ConversationFilter())
        assertEquals(listOf("1"), rows("SELECT COUNT(*) FROM message WHERE read = 1"))
        assertEquals(0, phone.count("_id = $old AND read = 1"))
    }

    @Test fun deleteInTheListOfOneSimLeavesTheOther() = test {
        both()
        data.conversations.apply(setOf(id()), ConversationAction.DELETE, work)
        assertEquals(listOf(0, 1, 1), listOf(chats(work), chats(home), chats(SimFilter.All)))
        assertEquals(1, unread(home))
        assertEquals(listOf(1, 0), listOf(chats(work, Folder.BIN), chats(home, Folder.BIN)))
        undo()
        assertEquals(listOf(1, 1, 0), listOf(chats(work), chats(home), chats(SimFilter.All, Folder.BIN)))
        assertEquals(listOf(1, 1), listOf(unread(work), unread(home)))
        // Without a SIM it is the whole chat, as before.
        data.conversations.apply(setOf(id()), ConversationAction.DELETE)
        assertEquals(listOf(0, 0), listOf(chats(work), chats(home)))
        data.conversations.apply(setOf(data.conversations.top(ConversationFilter(Folder.BIN), 1).first().single().id), ConversationAction.RESTORE, home)
        assertEquals(listOf(0, 1), listOf(chats(work), chats(home)))
    }

    @Test fun unreadInTheListOfOneSimIsSeenThere() = test {
        both()
        data.conversations.markAllRead(ConversationFilter())
        data.conversations.apply(setOf(id()), ConversationAction.MARK_UNREAD, work)
        assertEquals(listOf(1, 0), listOf(unread(work), unread(home)))
    }

    /** The first read is not over: the rest of the chat gets the same later, also only for that SIM, and an undo takes back only its own part. */
    @Test fun theRestOfAChatFollowsForThatSimOnly() = test {
        for (i in 0 until 6) phone.sms(friend, "text $i", NOW - i * MIN, sim = 1 + i % 2)
        data.syncer.sync()
        val chat = id()
        // As if older messages were still missing.
        indexer.wholeChats = { false }
        data.conversations.apply(setOf(chat), ConversationAction.DELETE, work)
        data.conversations.apply(setOf(chat), ConversationAction.DELETE, home)
        undo()
        data.arrival(Ref(0, phone.sms(friend, "old, work", NOW - DAY, sim = 1)))
        data.arrival(Ref(0, phone.sms(friend, "old, home", NOW - DAY, sim = 2)))
        data.conversations.finish()
        assertEquals(listOf("old, work", "text 0", "text 2", "text 4"), rows("SELECT body FROM message WHERE binned = 1 ORDER BY body"))
        data.conversations.apply(setOf(chat), ConversationAction.MARK_READ, home)
        data.arrival(Ref(0, phone.sms(friend, "older, work", NOW - 2 * DAY, sim = 1)))
        data.arrival(Ref(0, phone.sms(friend, "older, home", NOW - 2 * DAY, sim = 2)))
        data.conversations.finish()
        assertEquals(listOf("older, work"), rows("SELECT body FROM message WHERE binned = 0 AND read = 0"))
    }

    /** Older versions wrote these lines without a SIM. */
    @Test fun aLineOfAnOlderVersionIsStillRead() = test {
        both()
        data.db.user().put(com.dhananjaytech.messages.data.db.MetaRow(Unfinished.KEY, "read ${NOW + 1} 0 ${id().value}\ndelete 5 7 hdr:SOME ONE/offers"))
        assertEquals(listOf("hdr:SOME ONE/offers" to true), indexer.unfinished.all().drop(1).map { it.id to it.delete })
        data.conversations.finish()
        assertEquals(0, unread(SimFilter.All))
    }

    // ---- Home

    private suspend fun cards(sim: SimFilter) = data.home.content(sim).first()
    private suspend fun bills(sim: SimFilter) = cards(sim).filterIsInstance<HomeContent.Bills>().flatMap { it.items }.map { it.title }

    @Test fun theCardsOfHomeFollowTheSim() = test {
        data.settings.update { s -> s.copy(home = s.home.copy(sections = s.home.sections.map { it.copy(on = true, count = if (it.kind == HomeSectionKind.BILLS) 1 else 3) }), money = s.money.copy(balances = true)) }
        phone.sms("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-27", NOW - 3 * MIN, sim = 1)
        phone.sms("VM-GASCO-S", "Your bill of Rs.640 is due on 2026-12-28", NOW - 2 * MIN, sim = 2)
        phone.sms("VM-IRCTCI-S", "PNR 4512345678 confirmed on 2026-12-29", NOW - MIN, sim = 2)
        phone.sms("VM-HDFCBK-S", "Rs.500 debited XX1234 to Ravi. Balance Rs.9,000", NOW, sim = 1)
        data.syncer.sync()
        // The card of the other SIM takes no place away.
        assertEquals(listOf("Airtel") to listOf("Gasco"), bills(work) to bills(home))
        assertEquals(listOf("Airtel"), bills(SimFilter.All))
        assertEquals(listOf(0, 1), listOf(work, home).map { sim -> cards(sim).count { it is HomeContent.Trips } })
        assertEquals(listOf(1, 0, 1), listOf(work, home, SimFilter.All).map { sim -> cards(sim).count { it is HomeContent.Balances } })
    }

    /** What belongs to no SIM is never hidden: a note of the user, and a bill whose message is gone or names no SIM. */
    @Test fun aCardWithoutASimIsInEveryView() = test {
        data.settings.update { s -> s.copy(home = s.home.copy(sections = s.home.sections.map { it.copy(on = true, count = 3) })) }
        data.reminders.save(Reminder(ReminderId(""), ReminderKind.OWN, "Rent", NOW + DAY))
        phone.sms("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-27", NOW - 3 * MIN, sim = -1)
        val gone = phone.sms("VM-GASCO-S", "Your bill of Rs.640 is due on 2026-12-28", NOW - 2 * MIN, sim = 1)
        data.syncer.sync()
        phone.remove(gone)
        data.syncer.sync()
        for (sim in listOf(work, home)) {
            assertEquals(listOf("Airtel", "Gasco"), bills(sim))
            assertEquals(listOf("Rent"), cards(sim).filterIsInstance<HomeContent.Reminders>().flatMap { it.items }.map { it.title })
        }
    }
}
