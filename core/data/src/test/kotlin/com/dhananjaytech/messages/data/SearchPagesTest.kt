package com.dhananjaytech.messages.data

import androidx.paging.PagingDataEvent
import androidx.paging.PagingDataPresenter
import com.dhananjaytech.messages.data.db.Source
import com.dhananjaytech.messages.model.SearchHit
import com.dhananjaytech.messages.model.SearchQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.junit.Test
import kotlin.test.assertEquals

/** The pages of a search are read without a count of all hits. */
class SearchPagesTest : DataTest() {
    private val asha = "+919876500000"

    private class Shown : PagingDataPresenter<SearchHit>(Dispatchers.Default) {
        override suspend fun presentPagingDataEvent(event: PagingDataEvent<SearchHit>) = Unit
        fun words() = snapshot().items.map { it.message.body }
    }

    private suspend fun fill(count: Int, from: Int = 0) {
        phone.db.beginTransaction()
        val thread = phone.thread(asha)
        for (i in from until count) phone.sms(asha, "number $i", NOW - i * MIN, thread = thread)
        phone.db.setTransactionSuccessful(); phone.db.endTransaction()
        data.syncer.sync()
    }

    /** As a list on the screen: it asks for more when its end is near. */
    private suspend fun search(text: String, work: suspend (Shown, suspend (String, () -> Boolean) -> Unit) -> Unit) = coroutineScope {
        val shown = Shown()
        val job = launch(Dispatchers.Default) { data.search.search(SearchQuery(text)).collectLatest { shown.collectFrom(it) } }
        work(shown) { what, done ->
            val end = System.nanoTime() + 20_000_000_000
            while (!done()) { check(System.nanoTime() < end) { "$what: ${shown.size} rows, ${shown.words().take(3)}" }; delay(5) }
        }
        job.cancelAndJoin()
    }

    /** With few hits and with so many that they are found from the newest message on. */
    @Test fun allPagesTogetherAreAllHits() = test(seconds = 120) {
        for ((from, count) in listOf(0 to 300, 300 to 2_300)) {
            fill(count, from)
            assertEquals(List(count) { "number $it" }, data.search.search(SearchQuery("n")).all().map { it.message.body })
            assertEquals(count, data.search.count(SearchQuery("n")).first())
            assertEquals("number ${count - 1}", data.search.hit(SearchQuery("n"), count - 1)!!.message.body)
        }
    }

    @Test fun anOpenSearchFollowsWhatChanges() = test {
        fill(300)
        search("n") { shown, until ->
            until("first page") { shown.size >= 80 }
            data.arrival(Ref(Source.SMS, phone.sms(asha, "new one", NOW + 1)))
            until("the new message") { shown.words().firstOrNull() == "new one" }
            // Goes on after the change, without a row twice or left out.
            until("the end") { shown[shown.size - 1]; shown.size == 301 }
            assertEquals(listOf("new one") + List(300) { "number $it" }, shown.words())
        }
    }

    @Test fun whenMostHitsGoTheListIsNotEmpty() = test {
        fill(300)
        search("n") { shown, until ->
            until("the end") { if (shown.size > 0) shown[shown.size - 1]; shown.size == 300 }
            phone.db.execSQL("DELETE FROM sms WHERE body NOT IN ('number 0', 'number 1', 'number 2')")
            // A big loss is believed at the third look.
            repeat(3) { data.syncer.sync(); clock.time += 6 * MIN }
            until("what is left") { shown.words() == listOf("number 0", "number 1", "number 2") }
        }
    }
}
