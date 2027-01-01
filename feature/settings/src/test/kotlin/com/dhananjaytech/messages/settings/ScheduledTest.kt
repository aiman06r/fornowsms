package com.dhananjaytech.messages.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.ComposerRepository
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.SendRequest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** The same words at the same time to two people: the page says who gets which. */
internal class ScheduledTest : Stage() {
    private val g = graph()
    private val chats: List<Conversation> = runBlocking { g.conversations.top(ConversationFilter(), 50).first() }.filter { it.canReply }.distinctBy { it.title }.take(2)

    private fun twice() = runBlocking {
        for (chat in chats) g.composer.send(SendRequest(chat.id, "Happy birthday", g.sims.sims.value.first().id, sendAt = g.clock.now() + 86_400_000))
    }

    private fun stop(graph: AppGraph, look: Look = Look.STILL) {
        show(look) { SendingScreen(graph, {}) }
        val (stays, goes) = chats
        rule.onNodeWithText(stays.title).assertIsDisplayed()
        shoot("scheduled_two")
        rule.onNodeWithText(goes.title).performClick()
        rule.waitForIdle()
        shoot("scheduled_sheet")
        rule.onAllNodesWithText(goes.title).onLast().assertIsDisplayed()
        rule.onNodeWithText("Do not send").performClick()
        rule.waitForIdle()
        assertEquals(listOf(stays.id), runBlocking { g.composer.scheduled().first() }.map { it.conversationId })
    }

    @Test fun twoEqualMessagesNameTheirPeople() { twice(); stop(g) }

    /** The words of a locked chat are not there, as [ComposerRepository.scheduled] gives them. */
    @Test fun aLockedChatIsNamedToo() {
        twice()
        stop(object : AppGraph by g {
            override val composer = object : ComposerRepository by g.composer {
                override fun scheduled(): Flow<List<Message>> = g.composer.scheduled().map { list -> list.map { it.copy(body = "") } }
            }
        })
    }

    @Test fun inLargeText() {
        twice()
        show(Look.BIG) { SendingScreen(g, {}) }
        for (chat in chats) rule.onNodeWithText(chat.title).assertExists()
        shoot("scheduled_two_big")
    }
}
