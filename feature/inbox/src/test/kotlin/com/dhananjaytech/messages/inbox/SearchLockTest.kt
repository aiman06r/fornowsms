package com.dhananjaytech.messages.inbox

import android.os.Looper
import com.dhananjaytech.messages.inbox.row.Picture
import com.dhananjaytech.messages.inbox.search.HitUi
import com.dhananjaytech.messages.inbox.search.SearchModel
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.SearchQuery
import com.dhananjaytech.messages.model.SearchRepository
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.robolectric.Shadows.shadowOf

class SearchLockTest : Stage() {
    private fun hit(graph: AppGraph, chat: String, money: Boolean = false): HitUi {
        val message = graph.chat(chat)!!.last!!
        return HitUi(message.id, message.conversationId, "", Picture.Person("", null, false), "", emptyList(), "", null, false, "", money)
    }

    @Test fun relockBeforeDeleteKeepsBothMessages() {
        val graph = graph(Proto.copy(lock = LockSettings(LockScope.MONEY)))
        val model = SearchModel(graph, null)
        val both = listOf(hit(graph, "t3", money = true), hit(graph, "t5"))
        both.forEach(model::pick)
        assertEquals(2, model.selection.size)
        graph.lock.lockNow()
        model.act(MessageAction.DELETE)
        shadowOf(Looper.getMainLooper()).idle()
        both.forEach { assertNull(runBlocking { graph.messages.message(it.id).first()!! }.binnedAt) }
    }

    @Test fun aLateSelectAllCannotBringBackALockedChat() {
        val base = graph(Proto.copy(lock = LockSettings(LockScope.CHOSEN_CHATS, setOf(ConversationId("t5")))))
        val result = CompletableDeferred<Map<MessageId, ConversationId>>()
        val graph = object : AppGraph by base {
            override val search = object : SearchRepository by base.search {
                override suspend fun all(query: SearchQuery) = result.await()
            }
        }
        val model = SearchModel(graph, null)
        val item = hit(graph, "t5")
        model.pick(item)
        model.pickAll()
        shadowOf(Looper.getMainLooper()).idle()
        graph.lock.lockNow()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(model.selection.on)
        val other = hit(graph, "t3", money = true)
        model.pick(other)
        result.complete(mapOf(item.id to item.chat))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(setOf(other.id), model.selection.ids)
    }

    /** "All" is still being looked up; Back, then one message is picked in the same search. */
    @Test fun aLateSelectAllCannotReplaceANewSelection() {
        val base = graph(Proto)
        val result = CompletableDeferred<Map<MessageId, ConversationId>>()
        val graph = object : AppGraph by base {
            override val search = object : SearchRepository by base.search {
                override suspend fun all(query: SearchQuery) = result.await()
            }
        }
        val model = SearchModel(graph, null)
        val first = hit(graph, "t5")
        val second = hit(graph, "t3")
        model.pick(first)
        model.pickAll()
        shadowOf(Looper.getMainLooper()).idle()
        model.selection.stop()
        model.pick(second)
        result.complete(mapOf(first.id to first.chat, second.id to second.chat))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(setOf(second.id), model.selection.ids)
    }
}
