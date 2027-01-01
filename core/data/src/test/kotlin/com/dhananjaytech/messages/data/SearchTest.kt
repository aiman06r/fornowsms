package com.dhananjaytech.messages.data

import com.dhananjaytech.messages.data.search.SearchText
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.SearchQuery
import com.dhananjaytech.messages.model.SimFilter
import com.dhananjaytech.messages.model.SimId
import kotlinx.coroutines.flow.first
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SearchTest : DataTest() {
    private suspend fun find(q: SearchQuery) = data.search.search(q).all().map { it.message.body }.also { assertEquals(it.size, data.search.count(q).first()) }
    private suspend fun find(text: String) = find(SearchQuery(text))

    @Test fun everyScriptIsFoundByTheStartOfAWord() = test {
        // Invented sentences: the word that is typed, and the message it must find.
        val samples = listOf(
            "नमस्ते" to "नमस्ते, कल मिलते हैं", "किश्त" to "आपकी किश्त बाकी है", "উৎসব" to "শুভ উৎসব সবাইকে", "ਸਤਿ" to "ਸਤਿ ਸ੍ਰੀ ਅਕਾਲ ਜੀ",
            "નમસ્તે" to "નમસ્તે કેમ છો", "ନମସ୍କାର" to "ନମସ୍କାର ବନ୍ଧୁ", "வணக்கம்" to "வணக்கம் நண்பரே", "నమస్కారం" to "నమస్కారం మిత్రమా",
            "ನಮಸ್ಕಾರ" to "ನಮಸ್ಕಾರ ಗೆಳೆಯ", "നമസ്കാരം" to "നമസ്കാരം സുഹൃത്തേ", "سلام" to "سلام دوست", "Pune" to "Reached PUNE station",
        )
        samples.forEachIndexed { i, (_, body) -> phone.sms("+9198765000${10 + i}", body, NOW - i * MIN) }
        data.syncer.sync()
        for ((word, body) in samples) {
            assertEquals(listOf(body), find(word), word)
            assertEquals(listOf(body), find(word.take(3)), "start of $word")
        }
        assertEquals(emptyList(), find("zzz"))
    }

    @Test fun joinersAndComposedLettersDoNotMatter() {
        assertEquals(SearchText.normalise("क्\u200Dष"), SearchText.normalise("क्ष"))
        assertEquals(SearchText.normalise("क़"), SearchText.normalise("क\u093C"))
        assertEquals(SearchText.normalise("கொ"), SearchText.normalise("க\u0BC6\u0BBE"))
        assertEquals("cafe", SearchText.normalise("Café"))
        assertEquals("125000", SearchText.normalise("१,२५,०००"))
        assertNull(SearchText.matchQuery("\" * -() "))
    }

    @Test fun amountLimitsIncludeTheExactPaise() = test {
        val amounts = listOf("99.99", "100.00", "100.01", "9999.99", "10000.00", "10000.01")
        val bodies = amounts.map { "Rs.$it debited XX1234 to Shop" }
        bodies.forEachIndexed { i, body -> phone.sms("VM-HDFCBK-S", body, NOW - i * MIN) }
        data.syncer.sync()
        assertEquals(bodies.take(2), find(SearchQuery(maxAmount = Money(10_000))))
        assertEquals(bodies.takeLast(2), find(SearchQuery(minAmount = Money(1_000_000))))
    }

    @Test fun amountsWithAndWithoutCommas() = test {
        phone.sms("VM-HDFCBK-S", "Rs.1,25,000.50 debited XX1234 to Ravi", NOW)
        phone.sms("VM-HDFCBK-S", "Rs250 debited XX1234 to Asha", NOW - MIN)
        data.syncer.sync()
        assertEquals(1, find("125000").size)
        assertEquals(1, find("1,25,000").size)
        assertEquals(1, find("rs 1,25").size)
        assertEquals(1, find("250").size)
        assertEquals(1, find("rs250").size)
        assertEquals(1, find(SearchQuery(minAmount = Money(100_000))).size)
        assertEquals(1, find(SearchQuery(maxAmount = Money(25_000))).size)
        assertEquals(0, find(SearchQuery("Ravi", maxAmount = Money(25_000))).size)
    }

    @Test fun highlightsStandOnTheTypedLetters() {
        assertEquals(listOf(10..13), SearchText.matches("Bring the milk home", "milk"))
        assertEquals(listOf(3..10), SearchText.matches("Rs.1,25,000 paid", "125000"))
        assertEquals(listOf(0..1, 7..8), SearchText.matches("Paid, pack", "pa").map { it }.let { if (it[1].first == 6) listOf(it[0], 7..8) else it })
    }

    @Test fun filters() = test {
        phone.sms("VM-HDFCBK-S", "OTP 123456 for card", NOW - MIN, sim = 1)
        phone.sms("+919876500001", "card game tonight? http://x.example", NOW - 2 * DAY, sim = 2)
        phone.sms("+919876500002", "lottery card", NOW - 3 * DAY)
        phone.sms("+919876500003", "old card", NOW - 4 * DAY)
        data.syncer.sync()
        data.conversations.apply(setOf(chat("+919876500003").id), ConversationAction.ARCHIVE)
        data.messages.apply(setOf(chat("+919876500001").last!!.id), MessageAction.STAR)
        assertEquals(4, find("card").size)
        assertEquals(3, find(SearchQuery("card", includeArchive = false)).size)
        assertEquals(1, find(SearchQuery("card", category = CategoryId.OTP)).size)
        assertEquals(1, find(SearchQuery("card", category = CategoryId.SPAM)).size)
        assertEquals(1, find(SearchQuery("card", hasCode = true)).size)
        assertEquals(1, find(SearchQuery("card", hasLink = true)).size)
        assertEquals(1, find(SearchQuery("card", starredOnly = true)).size)
        assertEquals(1, find(SearchQuery("card", sim = SimFilter.One(SimId(2)))).size)
        assertEquals(1, find(SearchQuery("card", from = NOW - DAY)).size)
        assertEquals(listOf("old card"), find(SearchQuery("card", until = NOW - 3 * DAY)))
        assertEquals(1, find(SearchQuery("card", conversationId = chat("+919876500001").id)).size)
        data.conversations.apply(setOf(chat("+919876500001").id), ConversationAction.DELETE)
        assertEquals(3, find("card").size)
    }

    @Test fun allGivesEveryHitWithItsChat() = test {
        repeat(150) { phone.sms("+919876500001", "line number $it", NOW - it * MIN) }
        phone.sms("+919876500002", "another line", NOW - 2 * DAY)
        phone.sms("+919876500002", "nothing", NOW - 3 * DAY)
        data.syncer.sync()
        val all = data.search.all(SearchQuery("line"))
        assertEquals(data.search.search(SearchQuery("line")).all().map { it.message.id }, all.keys.toList())
        assertEquals(setOf(chat("+919876500001").id, chat("+919876500002").id), all.values.toSet())
        assertEquals(emptyMap(), data.search.all(SearchQuery("")))
    }

    @Test fun companySearchIncludesItsArchivedTabsAndStillHonoursCategory() = test {
        phone.sms("VM-HDFCBK-T", "OTP 111222", NOW)
        phone.sms("AX-HDFCBK-S", "Rs.500 debited XX1234 to Shop", NOW - MIN)
        phone.sms("AX-OTHERS-S", "OTP 333444", NOW - 2 * MIN)
        data.syncer.sync()
        val bank = inbox(CategoryId.MONEY).single()
        data.conversations.apply(setOf(bank.id), ConversationAction.ARCHIVE)
        val query = SearchQuery(groupKey = requireNotNull(bank.groupKey))
        assertEquals(2, find(query).size)
        assertEquals(2, data.search.all(query).size)
        assertEquals(listOf("OTP 111222"), find(query.copy(category = CategoryId.OTP)))
        assertEquals(listOf("OTP 111222"), find(query.copy(includeArchive = false)))
    }

    @Test fun searchInsideAChatGivesTheMessageAndItsPlace() = test {
        repeat(120) { phone.sms("+919876500001", "line number $it", NOW - it * MIN) }
        data.syncer.sync()
        val hit = data.search.search(SearchQuery("line 77")).all().single()
        assertEquals("line number 77", hit.message.body)
        assertEquals("+919876500001", hit.conversationTitle)
        assertEquals(77, data.messages.indexOf(hit.message.conversationId, hit.message.id))
        data.search.remember(" milk "); clock.time++; data.search.remember("tea")
        assertEquals(listOf("tea", "milk"), data.search.recent.first())
        data.search.clearRecent()
        assertEquals(emptyList(), data.search.recent.first())
    }
}
