package com.dhananjaytech.messages.chat

import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.paging.PagingData
import com.dhananjaytech.messages.chat.talk.ChatAhead
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationRepository
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageRepository
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** A chat that is read while the finger is on its row: ready for the page, gone when no page comes, and never of a locked chat. */
class AheadTest : Stage() {
    private val aai = ConversationId("t2")
    private val company = ConversationId("t3")

    /** Counts how often a chat was read, and by how many it is watched now. */
    private class Reads(private val fake: AppGraph) : AppGraph by fake {
        var read = 0
        var pages = 0
        var given = 0
        var watched = 0
        private fun <T> Flow<T>.seen(): Flow<T> = onStart { read++; watched++ }.onCompletion { watched-- }
        override val conversations = object : ConversationRepository by fake.conversations {
            override fun conversation(id: ConversationId): Flow<Conversation?> = fake.conversations.conversation(id).seen()
            override fun siblings(id: ConversationId): Flow<List<Conversation>> = fake.conversations.siblings(id).seen()
        }
        override val messages = object : MessageRepository by fake.messages {
            override fun paged(conversationId: ConversationId, binned: Boolean): Flow<PagingData<Message>> = fake.messages.paged(conversationId, binned).onEach { given++ }.seen().also { pages++ }
        }
    }

    private fun ahead(graph: AppGraph) = ChatAhead(graph) { null }
    private fun ChatAhead.touched(id: ConversationId) = apply { rule.runOnUiThread { touch(id) } }

    /** Reading is over when the first page is there and nothing is left on the main thread. */
    private fun ready(graph: Reads) {
        fun idle() = shadowOf(Looper.getMainLooper()).idle()
        rule.waitUntil(6_000) { idle(); graph.given > 0 }
        repeat(5) { Thread.sleep(20); idle() }
        graph.given = 0
    }

    private fun closed(vararg parts: LockScope) = parts.fold(LockSettings(chats = setOf(aai))) { all, part -> all.with(part, true) }

    @Test fun theMessagesAreThereInTheFirstFrameOfThePage() {
        val graph = Reads(graph())
        val ahead = ahead(graph)
        var open by mutableStateOf(false)
        show(Moving) { if (open) ChatScreen(graph, aai, nav, ahead = ahead) }
        ahead.touched(aai)
        ready(graph)
        rule.mainClock.autoAdvance = false
        open = true
        Snapshot.sendApplyNotifications()
        rule.mainClock.advanceTimeByFrame()
        assertTrue(everything(), "Best news" in everything())
        assertEquals("the page reads its messages again", 1, graph.pages)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertTrue("the page still listens", graph.watched > 0)
        type("On my way")
        await("On my way")
    }

    @Test fun aTouchThatOpensNothingIsForgotten() {
        val graph = Reads(graph())
        val ahead = ahead(graph)
        show { }
        ahead.touched(aai)
        ready(graph)
        assertTrue("${graph.watched}", graph.watched > 0)
        rule.runOnUiThread { ahead.touch(null) }
        rule.waitForIdle()
        assertEquals("still watched after the finger moved away", 0, graph.watched)
        assertNull(ahead.take(aai))

        ahead.touched(company)
        rule.waitForIdle()
        assertTrue("${graph.watched}", graph.watched > 0)
        shadowOf(Looper.getMainLooper()).idleFor(6, TimeUnit.SECONDS)
        assertEquals("still watched after six seconds", 0, graph.watched)
        assertNull(ahead.take(company))
    }

    @Test fun onlyTheChatThatWasTouchedIsHandedOver() {
        val graph = Reads(graph())
        val ahead = ahead(graph)
        show { }
        ahead.touched(aai)
        ready(graph)
        ahead.touched(company)
        assertNull(ahead.take(aai))
        assertNotNull(ahead.take(company))
        assertNull("handed over twice", ahead.take(company))
    }

    @Test fun aLockedChatIsNotRead() {
        for (part in listOf(LockScope.CHOSEN_CHATS, LockScope.WHOLE_APP)) {
            val fake = graph(Proto.copy(lock = closed(part)))
            fake.lock.lockNow()
            val graph = Reads(fake)
            val ahead = ahead(graph)
            ahead.touched(aai)
            rule.waitForIdle()
            assertEquals("$part", 0, graph.read)
            assertNull("$part", ahead.take(aai))
            // After the unlock it is read as every other chat.
            fake.lock.unlock(part)
            ahead.touched(aai)
            ready(graph)
            assertNotNull("$part", ahead.take(aai))
        }
    }

    @Test fun aLockThatClosesDropsWhatWasRead() {
        for (part in listOf(LockScope.CHOSEN_CHATS, LockScope.WHOLE_APP, LockScope.MONEY)) {
            val fake = graph(Proto.copy(lock = closed(part)))
            val graph = Reads(fake)
            val ahead = ahead(graph)
            ahead.touched(aai)
            ready(graph)
            assertTrue("$part", graph.watched > 0)
            fake.lock.lockNow()
            // Also before anything had time to notice it.
            if (part != LockScope.MONEY) assertNull("$part", ahead.take(aai))
            rule.waitForIdle()
            assertEquals("$part", 0, graph.watched)
            assertNull("$part", ahead.take(aai))
        }
    }

    @Test fun aCoveredPaymentIsNotAskedFor() {
        val bank = company("i1", "Sample Bank", "JD-SAMPLE-S", CategoryId.MONEY)
        val paid = companyMessage("p1", bank, "Rs 1,357 paid to Corner Shop.", Detail.Transaction(rupees(1357), false, "Corner Shop", "2468", null, null, at(25, 9, 0), "groceries", null), MessageKind.TRANSACTION)
        val parcel = companyMessage("s1", bank, "Your new card is on the way.", Detail.Parcel("Card", null, null, Detail.Parcel.Stage.SHIPPED, null, null), MessageKind.ORDER)
        for (locked in listOf(true, false)) {
            val fake = graph(Proto.copy(lock = closed(LockScope.MONEY)))
            if (locked) fake.lock.lockNow()
            val graph = Reads(OneChat(fake, bank, listOf(paid, parcel)))
            val ahead = ahead(graph)
            ahead.touched(bank.id)
            ready(graph)
            assertEquals("Money closed: $locked", if (locked) setOf(parcel.id) else setOf(paid.id, parcel.id), ahead.take(bank.id)!!.around.asked.details)
        }
    }
}
