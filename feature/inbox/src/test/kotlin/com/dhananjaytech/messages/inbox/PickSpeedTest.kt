package com.dhananjaytech.messages.inbox

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.dhananjaytech.messages.inbox.text.Words
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.MessageId
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** From "Select" to a page that can pick, with the chats of a full phone. */
class PickSpeedTest : Stage() {
    @Test fun aFullPhone() {
        val chats = OwnChats(graph().conversations)
        val some = chats.all.value
        val day = 86_400_000L
        chats.all.value = List(5_000) { n -> some[n % some.size].let { c -> c.copy(id = ConversationId("c$n"), last = c.last?.copy(id = MessageId("m$n"), at = c.last!!.at - n / 5 * day)) } }
        val times = List(7) {
            val model = InboxModel(graph().with(chats), work = Dispatchers.Default)
            model.speak(Words(ApplicationProvider.getApplicationContext(), ZoneId.of("Asia/Kolkata"), Locale.forLanguageTag("en-IN"), false), LocalDate.of(2026, 12, 25))
            val start = System.nanoTime()
            val found = CoroutineScope(Dispatchers.Default).async { model.page(CategoryId.ALL).picks.first { it != null }!!.all.size }
            model.pick()
            while (!found.isCompleted) {
                check(System.nanoTime() - start < 8_000_000_000) { "no picks" }
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(1)
            }
            assertEquals(5_000, runBlocking { found.await() })
            (System.nanoTime() - start) / 1_000_000
        }
        println("PICKSPEED ms: $times")
    }
}
