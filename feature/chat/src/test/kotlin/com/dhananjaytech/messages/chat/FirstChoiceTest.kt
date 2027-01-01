package com.dhananjaytech.messages.chat

import android.os.Looper
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import com.dhananjaytech.messages.chat.talk.Choices
import com.dhananjaytech.messages.chat.talk.LoadedRange
import com.dhananjaytech.messages.chat.talk.firstChoice
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.fake.FakeData
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.ReminderHint
import com.dhananjaytech.messages.intel.ScamReason
import com.dhananjaytech.messages.intel.Why
import com.dhananjaytech.messages.intel.WhyCode
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import com.dhananjaytech.messages.model.settings.AppSettings
import org.junit.Test
import org.robolectric.Shadows.shadowOf

private const val Minute = 60_000L
private val Now = FakeData.NOW

/** What a chat offers first: one bright code and one reminder. Every name and number is invented. */
class FirstChoiceTest : Stage() {
    private val bank = company("i1", "Sample Bank", "JD-SAMPLE-S", CategoryId.OTP).copy(senderIds = listOf("JD-SAMPLE-S", "AD-SAMPLE-T"))

    private fun code(id: String, code: String, purpose: String, ago: Long, lasts: Long?): Message {
        val sent = Now - ago * Minute
        return companyMessage(
            id, bank, "$code is the code for $purpose at Sample Bank. Do not share it.", Detail.Otp(code, purpose, null, lasts?.let { sent + it * Minute }),
            MessageKind.OTP, Why(WhyCode.OTP_CODE),
        ).copy(at = sent)
    }

    private val old = code("c1", "805980", "Login", 13 * 60, null)
    private val gone = code("c2", "310477", "Card payment", 45, 10)
    private val older = code("c3", "271828", "New payee", 6, 15)
    private val newest = code("c4", "161803", "Login", 1, 10)
    private val all = listOf(old, gone, older, newest)

    private fun codes(vararg list: Message, spec: DesignSpec = Light, settings: AppSettings = Proto): FakeAppGraph {
        val fake = graph(settings)
        chat("i1", OneChat(fake, bank, list.toList()), spec)
        await("Sample Bank")
        return fake
    }

    private fun spaced(code: String) = code.toList().joinToString(" ")

    /** Only the bright ticket can be turned over. */
    private fun quiet(code: String): Boolean =
        rule.onAllNodes(named(spaced(code), true)).fetchSemanticsNodes().none { node -> node.config.getOrNull(SemanticsActions.CustomActions).orEmpty().any { it.label == "Show the SMS" } }
    private fun looks() = all.associate { it.id.value to quiet((it.insight!!.detail as Detail.Otp).code) }

    @Test fun appendingAndPrependingInspectOnlyNewRowsAndRefreshDropsTheOldChoice() {
        val loaded = LoadedRange()
        val choices = Choices(true)
        val reminder = dinner("d", 2, Now + 5 * Minute)
        fun check(messages: List<Message>, range: IntRange, now: Long = Now) {
            assertEquals(range, loaded.added(messages))
            assertEquals(firstChoice(messages, true, now), choices.update(messages, now))
        }
        check(listOf(older), 0..0)
        check(listOf(older, gone, old), 1..2)
        check(listOf(newest, reminder, older, gone, old), 0..1)
        check(listOf(newest, reminder, older, gone, old, old.copy(id = MessageId("end"))), 5..5, Now + 12 * Minute)
        check(listOf(old, gone), 0..1)
        check(emptyList(), IntRange.EMPTY)
    }

    @Test fun onlyTheNewestLiveCodeIsBright() {
        codes(*all.toTypedArray())
        assertEquals(mapOf("c1" to true, "c2" to true, "c3" to true, "c4" to false), looks())
        await("Expired")
        shoot("codes")
    }

    @Test fun dark() { codes(*all.toTypedArray(), spec = Dark); shoot("codes_dark") }
    @Test fun black() { codes(*all.toTypedArray(), spec = Black); shoot("codes_black") }
    @Test fun big() { codes(*all.toTypedArray(), spec = Big); shoot("codes_big") }

    @Test fun withoutALiveCodeNothingIsBright() {
        codes(old, gone)
        assertTrue(quiet("805980"))
        assertTrue(quiet("310477"))
    }

    @Test fun aQuietCodeIsCopiedAsItCameAndOpens() {
        codes(gone)
        rule.onAllNodes(named("Copy") and tappable).onFirst().performClick()
        rule.waitForIdle()
        assertEquals("310477", clip())
        await("Copied")
        tap(spaced("310477"), part = true)
        assertEquals(listOf("message c2"), opened)
    }

    @Test fun whenACodeRunsOutTheNextLiveOneTakesOver() {
        val soon = newest.copy(insight = newest.insight!!.copy(detail = Detail.Otp("161803", "Login", null, Now + 5_000)))
        val graph = codes(older, soon)
        assertEquals(listOf(true, false), listOf(quiet("271828"), quiet("161803")))
        graph.clock.time = Now + 6_000
        shadowOf(Looper.getMainLooper()).idleFor(7, TimeUnit.SECONDS)
        rule.waitUntil(6_000) { quiet("161803") && !quiet("271828") }
        await("Expired")
    }

    @Test fun theDetailsOfAnExpiredCodeAreQuietToo() {
        detail("c2", OneChat(graph(), bank, all))
        await("Delete codes automatically")
        await("Expired")
        await("Also from AD-SAMPLE-T")
        shoot("otp_expired")
    }

    /** The code of a gate pass is no one-time code: it stays bright for its day, and the clean-up of old codes does not name it. */
    @Test fun aGatePassStaysBrightForItsDay() {
        fun pass(hours: Long) = code("p1", "160916", "Gate pass", hours * 60, null).let { it.copy(insight = it.insight!!.copy(kind = MessageKind.SERVICE)) }
        assertEquals(listOf("p1", null), listOf(23L, 25L).map { firstChoice(listOf(pass(it)), true, Now).code?.value })
        detail("p1", OneChat(graph(), bank, listOf(pass(3))))
        await("Gate pass", part = true)
        rule.onNode(named("Delete codes automatically")).assertDoesNotExist()
    }

    @Test fun theHeaderIsOneShortLine() {
        codes(newest, settings = Proto.copy(spam = Proto.spam.copy(senderTypeLabel = true)))
        await("Service")
        assertEquals(0, rule.onAllNodes(named("SAMPLE-", true)).fetchSemanticsNodes().size)
    }

    private val friend = person("i2", "Rohan Kulkarni")
    private fun dinner(id: String, ago: Long, at: Long, scam: Boolean = false): Message {
        val made = companyMessage(id, bank, "Dinner at 8?", null, MessageKind.PERSONAL)
        return made.copy(
            conversationId = friend.id, address = friend.senderIds.first(), at = Now - ago * Minute,
            insight = made.insight!!.copy(reminderHint = ReminderHint(at, 7, 11), scamReasons = if (scam) listOf(ScamReason.entries.first()) else emptyList()),
        )
    }

    private fun chips() = rule.onAllNodes(named("Remind me", true)).fetchSemanticsNodes().size

    @Test fun onlyTheNewestMessageOffersAReminder() {
        chat("i2", OneChat(graph(), friend, listOf(dinner("d1", 30, at(25, 20, 0)), dinner("d2", 20, at(25, 20, 0)), dinner("d3", 10, at(25, 20, 0)))))
        await("Remind me at 8:00 PM")
        assertEquals(1, chips())
        shoot("remind_once")
    }

    @Test fun aTimeThatHasPassedOffersNothing() {
        chat("i2", OneChat(graph(), friend, listOf(dinner("d1", 90, at(25, 9, 0)), dinner("d2", 80, at(25, 9, 40)))))
        await("Dinner at 8?")
        assertEquals(0, chips())
    }

    @Test fun theOfferGoesWhenItsTimeComes() {
        val graph = graph()
        chat("i2", OneChat(graph, friend, listOf(dinner("d1", 10, Now + 5_000))))
        await("Remind me")
        graph.clock.time = Now + 6_000
        shadowOf(Looper.getMainLooper()).idleFor(7, TimeUnit.SECONDS)
        awaitGone("Remind me")
    }

    @Test fun theChoiceLeavesOutScamsAndSentMessages() {
        val scam = dinner("d1", 1, Now + Minute, scam = true)
        val mine = dinner("d2", 2, Now + Minute).copy(outgoing = true)
        val fine = dinner("d3", 3, Now + 2 * Minute)
        assertEquals(MessageId("d3"), firstChoice(listOf(scam, mine, fine), true, Now).remind)
        assertEquals(MessageId("d1"), firstChoice(listOf(scam, mine, fine), false, Now).remind)
        assertNull(firstChoice(listOf(scam, mine, fine), true, Now + 2 * Minute).remind)
    }

    @Test fun aCodeWithoutAnEndCountsForTenMinutes() {
        val now = code("c5", "141421", "Login", 0, null)
        assertEquals(MessageId("c5"), firstChoice(listOf(now), true, Now + 9 * Minute).code)
        assertNull(firstChoice(listOf(now), true, Now + 10 * Minute).code)
    }
}
