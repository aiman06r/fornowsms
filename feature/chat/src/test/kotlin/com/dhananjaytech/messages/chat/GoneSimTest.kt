package com.dhananjaytech.messages.chat

import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.settings.ChatOverrides
import com.dhananjaytech.messages.model.updateChat
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** The user picked a SIM, and it is not in the phone any more. */
class GoneSimTest : Stage() {
    private val aai = ConversationId("t2")

    private fun asks(graph: AppGraph) {
        tap("Send", part = true)
        await("Send with")
        assertFalse(graph.last("t2").outgoing, "it went out on a SIM that the user did not pick")
        tap("Airtel")
        rule.waitUntil(10_000) { graph.last("t2").outgoing }
        assertEquals(SimId(1), graph.last("t2").simId)
    }

    @Test fun theSimOfTheDraftIsGoneAndTheOnlyOtherOneIsNotTaken() {
        val graph = WithSims(graph(), 1)
        runBlocking { graph.composer.saveDraft(aai, Draft("Reaching at six", simId = SimId(2))) }
        chat("t2", graph)
        await("Reaching at six")
        asks(graph)
    }

    @Test fun theSimOfTheChatIsGoneAndTheOnlyOtherOneIsNotTaken() {
        val graph = WithSims(graph(), 1)
        runBlocking { graph.settings.updateChat(aai) { ChatOverrides(simId = SimId(2)) } }
        chat("t2", graph)
        await("Reach by 1")
        type("Reaching at six")
        asks(graph)
    }

    @Test fun nothingWasPickedAndTheOnlySimSends() {
        val graph = WithSims(graph(), 1)
        chat("t2", graph)
        await("Reach by 1")
        type("Reaching at six")
        tap("Send", part = true)
        rule.waitUntil(10_000) { graph.last("t2").outgoing }
        assertEquals(SimId(1), graph.last("t2").simId)
    }
}
