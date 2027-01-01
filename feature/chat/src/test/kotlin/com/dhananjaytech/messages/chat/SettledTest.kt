package com.dhananjaytech.messages.chat

import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderAlert
import com.dhananjaytech.messages.model.ReminderRepository
import com.dhananjaytech.messages.model.Repeat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** Only the user or a message says that a bill is paid and a parcel is there. A day that passed says neither. */
class SettledTest : Stage() {
    /** The reminder of this message went to "Done" by itself: its day is long over. */
    private fun expired(id: String) = changed(id) { if (done) this else copy(done = true, doneAt = at, over = true) }

    private fun changed(id: String, change: Reminder.() -> Reminder): AppGraph {
        val base = graph()
        fun Reminder.changed() = if (sourceMessageId == MessageId(id)) change() else this
        return object : AppGraph by base {
            override val reminders = object : ReminderRepository by base.reminders {
                override fun forMessage(id: MessageId): Flow<Reminder?> = base.reminders.forMessage(id).map { it?.changed() }
                override fun forMessages(ids: Set<MessageId>): Flow<Map<MessageId, Reminder>> = base.reminders.forMessages(ids).map { all -> all.mapValues { it.value.changed() } }
            }
        }
    }

    @Test fun anExpiredBillIsNotPaid() {
        detail("m4", expired("m4"))
        await("Mark as paid")
        awaitGone("Not paid yet")
        shoot("bill_expired")
        tap("Mark as paid")
        await("Not paid yet")
        awaitGone("Mark as paid")
    }

    @Test fun anExpiredParcelIsNotDelivered() {
        detail("m6", expired("m6"))
        await("Mark as delivered")
        awaitGone("Not delivered yet")
        shoot("parcel_expired")
        tap("Mark as delivered")
        await("Not delivered yet")
        awaitGone("Mark as delivered")
    }

    /** The message that it went back closed its reminder. */
    @Test fun aReturnedParcelIsNotDelivered() {
        detail("m6", changed("m6") { copy(done = true, doneAt = at, detail = (detail as Detail.Parcel).copy(stage = Detail.Parcel.Stage.RETURNED)) })
        await("Returned")
        awaitGone("Not delivered yet")
        awaitGone("Mark as delivered")
        shoot("parcel_returned")
    }

    @Test fun anExpiredBillIsNotPaidInTheChat() {
        val graph = expired("m4")
        chat(now(graph.messages.message(MessageId("m4")))!!.conversationId.value, graph)
        await("Mark as paid")
        tap("Mark as paid")
        awaitGone("Mark as paid")
        await("Paid")
    }

    @Test fun aCategoryLeavesTheRestOfTheReminderAlone() {
        val graph = graph()
        val mine = runBlocking {
            val old = now(graph.reminders.forMessage(MessageId("m4")))!!
            old.copy(title = "Power for the shop", at = at(27, 10, 0), allDay = false, amount = Money(2_100_00), alerts = listOf(ReminderAlert(2, 600)), repeat = Repeat.YEARLY).also { graph.reminders.save(it) }
        }
        detail("m4", graph)
        await("Electricity")
        tap("Electricity", part = true)
        await("Food")
        tap("Food")
        rule.waitUntil(10_000) { (now(graph.reminders.forMessage(MessageId("m4")))!!.detail as Detail.Bill).spendCategory == "food" }
        val after = now(graph.reminders.forMessage(MessageId("m4")))!!
        assertEquals(mine.copy(edited = true, detail = (mine.detail as Detail.Bill).copy(spendCategory = "food")), after)
    }
}
