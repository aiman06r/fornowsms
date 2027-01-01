package com.dhananjaytech.messages

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.paging.PagingData
import androidx.test.core.app.ApplicationProvider
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.DeepLink
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MessageRepository
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.testing.DrainedLooper
import com.dhananjaytech.messages.testing.PHONE
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** For which open chat telephony shows no notification. It takes away what is there already, so a message that nobody saw must not count. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = PHONE, application = MessagesApplication::class)
class ChatFollowedTest {
    @get:Rule(order = 0) val drained = DrainedLooper()
    @get:Rule(order = 1) val rule = createComposeRule()

    private val chat = ConversationId("t2")
    private val telephony get() = ApplicationProvider.getApplicationContext<MessagesApplication>().telephony
    private var link by mutableStateOf<DeepLink?>(null)

    private fun open(focus: String?) {
        val fake = FakeAppGraph(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), settings = AppSettings(startDone = true))
        val list = List(60) { Message(MessageId("m$it"), chat, "+91 90000 00042", "Invented words number $it, and some more after them", fake.clock.now() - it * 60_000L, read = it > 10) }
        val graph = object : AppGraph by fake {
            override val messages = object : MessageRepository by fake.messages {
                override fun paged(conversationId: ConversationId, binned: Boolean): Flow<PagingData<Message>> = if (conversationId == chat) flowOf(PagingData.from(list)) else fake.messages.paged(conversationId, binned)
                override suspend fun indexOf(conversationId: ConversationId, id: MessageId): Int? = list.indexOfFirst { it.id == id }.takeIf { it >= 0 }
            }
        }
        telephony // the parts are made at their first use
        rule.setContent { MessagesApp(graph, link) { link = null } }
        rule.waitForIdle()
        link = DeepLink.Chat(chat, focus?.let(::MessageId))
        shows(if (focus == null) "number 0," else "number 40,")
        rule.waitForIdle()
    }

    private fun shows(text: String) = rule.waitUntil(10_000) { rule.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
    /** Lets the main thread work before each look: `waitUntil` alone only moves the clock. */
    private fun becomes(what: () -> Boolean) = rule.waitUntil(10_000) { rule.waitForIdle(); what() }
    private fun scrollTo(index: Int) {
        rule.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("Invented words", substring = true))).performScrollToIndex(index)
        rule.waitForIdle()
    }

    @Test
    fun aSearchResultCountsOnlyAfterTheNewestMessageWasSeen() {
        open(focus = "m40")
        assertNull(telephony.conversationOnScreen)
        scrollTo(0)
        becomes { telephony.conversationOnScreen == chat }
        scrollTo(30)
        assertEquals("until it is left", chat, telephony.conversationOnScreen)
    }

    @Test
    fun aChatThatOpensAtItsEndCountsUntilItIsLeft() {
        open(focus = null)
        assertEquals(chat, telephony.conversationOnScreen)
        scrollTo(30)
        assertEquals(chat, telephony.conversationOnScreen)
        link = DeepLink.Search
        becomes { telephony.conversationOnScreen == null }
    }
}
