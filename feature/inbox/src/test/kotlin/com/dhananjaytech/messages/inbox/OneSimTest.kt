package com.dhananjaytech.messages.inbox

import android.os.Looper
import com.dhananjaytech.messages.fake.FakeData
import com.dhananjaytech.messages.inbox.search.SearchModel
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.SimFilter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** Home shows one SIM: what the user does and finds there is about that SIM. */
class OneSimTest : Stage() {
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private val jio = SimFilter.One(FakeData.JIO)
    private val airtel = SimFilter.One(FakeData.AIRTEL)
    private fun onJio() = graph(Proto.copy(sims = Proto.sims.copy(filter = jio)))

    @Test fun aSearchBeginsWithTheSimOfHome() {
        val model = SearchModel(onJio(), null)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope.launch { model.query.collect { } }
        assertEquals(jio, model.filters.value.sim)
        idle()
        // The user asked nothing yet: the page shows the last searches, not every message of the SIM.
        assertTrue(model.query.value.isEmpty)
        model.type("a")
        rule.waitUntil(8_000) { idle(); model.query.value.text == "a" }
        assertEquals(jio, model.query.value.sim)
        // A SIM that the user picks here is a question, also when it is that of Home again.
        model.type("")
        for (picked in listOf(airtel, jio)) {
            model.change { it.copy(sim = picked) }
            rule.waitUntil(8_000) { idle(); model.query.value.sim == picked && !model.query.value.isEmpty }
        }
        model.change { it.copy(sim = SimFilter.All) }
        rule.waitUntil(8_000) { idle(); model.query.value.isEmpty }
        scope.cancel()
        // Inside one chat it is about the whole chat.
        assertEquals(SimFilter.All, SearchModel(onJio(), ConversationId("t1")).filters.value.sim)
    }

    @Test fun whatIsDoneInTheListIsForItsSim() {
        val graph = onJio()
        fun list(sim: SimFilter) = runBlocking { graph.conversations.top(ConversationFilter(sim = sim), 1_000).first().map { it.id }.toSet() }
        // All chats are picked, also those that came on the other SIM.
        val both = list(SimFilter.All)
        val other = list(airtel)
        InboxModel(graph).act(both, ConversationAction.DELETE)
        rule.waitUntil(8_000) { idle(); list(jio).isEmpty() }
        assertEquals(other, list(airtel))
    }
}
