package com.dhananjaytech.messages.chat

import com.dhananjaytech.messages.chat.talk.ChatModel
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.SendRequest
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.settings.SendSettings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A time was chosen for a message, and it went by while the user was still writing: nothing goes out, and the app asks for a new time. */
class TimePassedTest : Stage() {
    private val hour = 60 * 60_000L

    /** With a send delay, so a send "now" would be held and offer "Undo". */
    private fun delayed() = graph(Proto.copy(sending = SendSettings(delaySeconds = 5)))

    /** Chooses the time that the sheet offers, before anything is written. */
    private fun chooseTime() {
        await("Attach")
        tap("Attach")
        tap("Schedule send")
        await("Use this time")
        tap("Use this time")
        await("Send now instead")
    }

    private fun FakeAppGraph.own() = now(conversations.top(ConversationFilter(), 200)).mapNotNull { it.last }.filter { it.outgoing && it.body in setOf("Happy birthday!", "See you there") }

    @Test fun theChatAsksForANewTime() {
        val graph = delayed()
        chat("t2", graph)
        chooseTime()
        graph.clock.time += 30 * 24 * hour
        type("Happy birthday!")
        tap("Schedule")
        await("That time has passed, Airtel")
        shoot("chat_time_passed")
        assertEquals("nothing went out", emptyList<Any>(), graph.own())
        assertEquals(null, graph.undo.pending.value)
        // The words are still there, and with the new time they go out later.
        tap("Send ", part = true)
        rule.waitUntil(10_000) { graph.own().isNotEmpty() }
        val sent = graph.own().single()
        assertEquals(DeliveryState.SCHEDULED, sent.state)
        assertTrue(sent.sendAt!! > graph.clock.time)
    }

    @Test fun aNewMessageAsksForANewTime() {
        val graph = delayed()
        show { NewMessageScreen(graph, freshNav, to = listOf("+91 90000 00042")) }
        chooseTime()
        graph.clock.time += 30 * 24 * hour
        type("See you there")
        tap("Schedule")
        await("That time has passed")
        assertEquals("nothing went out", emptyList<Any>(), graph.own())
        assertTrue(opened.isEmpty())
        tap("Send ", part = true)
        await("Send with")
        tap("Jio", part = true)
        rule.waitUntil(10_000) { graph.own().isNotEmpty() }
        assertEquals(DeliveryState.SCHEDULED, graph.own().single().state)
    }

    /** The time can also pass while the question for the SIM is open. */
    @Test fun theTimePassesWhileTheSimIsChosen() {
        val graph = delayed()
        show { NewMessageScreen(graph, freshNav, to = listOf("+91 90000 00042"), body = "See you there") }
        await("Attach")
        tap("Attach")
        tap("Schedule send")
        await("Previous month")
        tap("Send ", part = true)
        await("Send with")
        graph.clock.time += 30 * 24 * hour
        tap("Jio", part = true)
        await("That time has passed")
        assertEquals(emptyList<Any>(), graph.own())
        assertTrue(opened.isEmpty())
    }

    @Test fun aMovedMessageNeverGoesOutAtOnce() {
        val graph = delayed()
        val id = runBlocking { graph.composer.send(SendRequest(ConversationId("t2"), "Happy birthday!", SimId(1), sendAt = graph.clock.time + hour)) }
        val before = now(graph.messages.message(id))
        val model = ChatModel(graph, ConversationId("t2"))
        model.reschedule(id, graph.clock.time)
        assertEquals(R.string.chat_time_passed, model.problem)
        assertEquals("it keeps its time", before, now(graph.messages.message(id)))
        model.close()
    }
}
