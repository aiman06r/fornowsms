package com.dhananjaytech.messages.chat

import com.dhananjaytech.messages.chat.text.LinkKind
import com.dhananjaytech.messages.chat.text.daysFrom
import com.dhananjaytech.messages.chat.text.separator
import com.dhananjaytech.messages.design.text.Times
import com.dhananjaytech.messages.chat.text.findLinks
import com.dhananjaytech.messages.chat.text.groupCode
import com.dhananjaytech.messages.chat.text.groupReference
import com.dhananjaytech.messages.chat.text.hostOf
import com.dhananjaytech.messages.chat.text.parseAmount
import com.dhananjaytech.messages.chat.text.text
import com.dhananjaytech.messages.chat.text.typed
import com.dhananjaytech.messages.chat.talk.places
import com.dhananjaytech.messages.chat.talk.replies
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.settings.CodeGrouping
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LogicTest {
    /** Settings lets the user write as many as wanted. */
    @Test fun everyReplyOfTheUserIsThere() {
        val own = List(9) { "Own $it" }
        assertEquals(own, replies(own, listOf("Yes")))
        assertEquals(listOf("Yes", "No"), replies(listOf("Yes"), listOf("Yes", "No", "No")))
        assertEquals(8, replies(own.take(3), List(9) { "$it" }).size)
    }

    private fun links(text: String) = findLinks(text).map { it.kind to text.substring(it.range) }

    @Test fun linksEndWhereTheSentenceEnds() {
        assertEquals(listOf(LinkKind.WEB to "https://example.org/a?b=1"), links("See https://example.org/a?b=1."))
        assertEquals(listOf(LinkKind.WEB to "example.com/x"), links("(example.com/x)"))
        assertEquals(listOf(LinkKind.EMAIL to "meena@example.org"), links("Write to meena@example.org, please"))
    }

    @Test fun phoneNumbersAreFoundAndOtherNumbersAreNot() {
        assertEquals(listOf(LinkKind.PHONE to "+91 90000 00055"), links("Call +91 90000 00055 now"))
        assertTrue(links("PNR 0000000123, A/c 12345678901234, OTP 482916, Rs 1,856.00").isEmpty())
    }

    @Test fun theRealSiteOfALinkIsShown() {
        assertEquals("evil.example", hostOf("https://hdfcbank.com@evil.example/login"))
        for (trick in listOf("""https://evil.example\@hdfcbank.com/kyc""", """https://evil.example\.hdfcbank.com""", "https://evil.example?@hdfcbank.com", "https://evil.example#@hdfcbank.com", "https://evil.example/@hdfcbank.com", "www.evil.example/?next=https://hdfcbank.com/kyc"))
            assertEquals(trick, "evil.example", findLinks("Update now $trick").first { it.kind == LinkKind.WEB }.host!!.removePrefix("www."))
        assertEquals("https://http.evil.com/kyc", findLinks("http.evil.com/kyc").single().target)
        assertTrue(hostOf("https://hdfcbаnk.com/")!!.startsWith("xn--"))
        assertNull(hostOf("https://localhost"))
    }

    @Test fun strangeTextNeverThrows() {
        listOf("", "http://", "www.", "https://\u0000", "@@@...", "https://[::1", "😀".repeat(50), "a.".repeat(400)).forEach(::findLinks)
    }

    @Test fun rupeesAreGroupedTheIndianWay() {
        assertEquals("₹1,73,144", Money(1_73_144_00).text())
        assertEquals("₹86.50", Money(8650).text())
        assertEquals("$1,000", Money(100_000, "USD").text())
        assertEquals("86.50", Money(8650).typed())
    }

    @Test fun anAmountIsReadStrictly() {
        assertEquals(190_050L, parseAmount("1,900.50")!!.minor)
        listOf("", "0", "1.2.3", "abc", "12.345", "-5").forEach { assertNull(it, parseAmount(it)) }
    }

    @Test fun codesAreGroupedForTheEyeOnly() {
        assertEquals("482 916", groupCode("482916"))
        assertEquals("6071", groupCode("6071"))
        assertEquals("AB12CD", groupCode("AB12CD"))
        assertEquals("48 29 16", groupCode("482916", CodeGrouping.PAIRS))
        assertEquals("482916", groupCode("482916", CodeGrouping.NONE))
        assertEquals("000 0000 123", groupReference("0000000123"))
    }

    @Test fun datesSayWhatPeopleSay() {
        val time = Times(RuntimeEnvironment.getApplication(), ZoneId.of("Asia/Kolkata"), false, Locale.ENGLISH)
        val now = at(25, 9, 41)
        assertEquals("Today, 9:30 AM", time.separator(at(25, 9, 30), now))
        assertEquals("Yesterday, 8:10 PM", time.separator(at(24, 20, 10), now))
        assertEquals("Wed 8:10 PM", time.separator(at(23, 20, 10), now))
        assertEquals("Tomorrow, 6:00 PM", time.nearTime(at(26, 18, 0), now))
        assertEquals("7 PM", time.shortTime(at(25, 19, 0)))
        assertEquals(3, time.daysFrom(now, at(28, 0, 1)))
    }

    @Test fun datesFollowTheLanguage() {
        val now = at(25, 9, 41)
        fun time(tag: String, use24Hour: Boolean) = Times(RuntimeEnvironment.getApplication(), ZoneId.of("Asia/Kolkata"), use24Hour, Locale.forLanguageTag(tag))
        assertEquals("Dec 28", time("en-US", false).day(at(28, 9, 0), now))
        assertEquals("28 Dec", time("en-IN", false).day(at(28, 9, 0), now))
        assertEquals("Wed 8:10 PM", time("en-IN", false).separator(at(23, 20, 10), now))
        assertEquals("20:10", time("hi-IN", true).time(at(24, 20, 10)))
        assertTrue(time("hi-IN", false).day(at(28, 9, 0), now).none { it in 'a'..'z' || it in 'A'..'Z' })
    }

    @Test fun searchMarksEveryPlace() {
        assertEquals(listOf(0..3, 5..8), "Cake cake".places("CAKE"))
        assertTrue("Cake".places(" ").isEmpty())
    }
}
