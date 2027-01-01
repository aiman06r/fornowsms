package com.dhananjaytech.messages

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.dhananjaytech.messages.data.DataLayer
import com.dhananjaytech.messages.data.OutboxMessage
import com.dhananjaytech.messages.data.OutboxReader
import com.dhananjaytech.messages.data.Ref
import com.dhananjaytech.messages.intel.RuleIntel
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.DeliveryState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** "Is anything still being sent?", asked before the app is restarted for an update. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class StillSendingTest {
    @Test
    fun aNewerMessageDoesNotHideOneThatIsStillBeingSent() = runBlocking<Unit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val now = System.currentTimeMillis()
        val clock = object : AppClock {
            override fun now() = now
            override val zone = "Asia/Kolkata"
        }
        val outbox = LinkedHashMap<Long, OutboxMessage>()
        val data = DataLayer(ApplicationProvider.getApplicationContext(), RuleIntel(), clock, scope, OutboxReader { ids -> outbox.values.filter { ids == null || it.id in ids } })
        try {
            val chat = data.conversations.findOrCreate(listOf("+919000000001"))
            suspend fun put(id: Long, minute: Int, state: DeliveryState) {
                outbox[id] = OutboxMessage(id, chat, "+919000000001", "Invented words $id", now + minute * 60_000L, null, state)
                data.arrival(Ref(OUTBOX, id))
            }
            suspend fun becomes(sending: Boolean) = withTimeout(5_000) { data.messages.isSending().first { it == sending } }

            assertFalse(data.messages.isSending().first())
            put(7, -2, DeliveryState.SENDING)
            put(8, -1, DeliveryState.SENT)
            assertEquals("the list shows only the newer one", DeliveryState.SENT, data.conversations.top(ConversationFilter(), 20).first().single().last?.state)
            becomes(sending = true)
            put(7, -2, DeliveryState.SENT)
            becomes(sending = false)
            put(9, 0, DeliveryState.HELD)
            becomes(sending = true)
            put(9, 0, DeliveryState.SCHEDULED)
            becomes(sending = false)
        } finally {
            scope.cancel()
        }
    }

    private companion object { const val OUTBOX = 2 }
}
