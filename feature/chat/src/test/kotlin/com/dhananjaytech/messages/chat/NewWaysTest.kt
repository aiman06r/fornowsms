package com.dhananjaytech.messages.chat

import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.design.theme.LocalCodesHiddenWhenShared
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.Composable
import android.view.View
import kotlinx.coroutines.runBlocking
import com.dhananjaytech.messages.model.SendRequest
import com.dhananjaytech.messages.model.AppPermission
import com.dhananjaytech.messages.design.theme.DesignSpec
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.chat.common.LocalSpeaker
import com.dhananjaytech.messages.chat.common.Speaker
import com.dhananjaytech.messages.chat.common.needsLabelGround
import com.dhananjaytech.messages.chat.text.consumerNumber
import com.dhananjaytech.messages.chat.text.languageOf
import com.dhananjaytech.messages.chat.text.placeOfAll
import com.dhananjaytech.messages.chat.text.placeOfClock
import com.dhananjaytech.messages.chat.text.placeOfDay
import com.dhananjaytech.messages.chat.text.spokenWords
import com.dhananjaytech.messages.chat.text.withCoveredAmounts
import com.dhananjaytech.messages.chat.write.Composer
import com.dhananjaytech.messages.chat.write.ComposerBar
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.placeOf
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.ChatWallpaper
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import com.dhananjaytech.messages.model.settings.MoneySettings
import com.dhananjaytech.messages.model.settings.with
import com.dhananjaytech.messages.testing.assertSizes
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/** The other points of review 3: sending later, choosing several messages, reading aloud, the chat's own rules. */
class NewWaysTest : Stage() {
    private fun count(text: String, part: Boolean = false) = rule.onAllNodes(named(text, part)).fetchSemanticsNodes().size
    private fun hold(text: String, wait: String = "Forward") {
        rule.onAllNodes(named(text, true) and tappable).onFirst().performTouchInput { longClick() }
        await(wait)
    }

    // ---------- 2.1, send later ----------

    private fun later(graph: FakeAppGraph, body: String, vararg to: String) {
        show { NewMessageScreen(graph, freshNav, to = to.toList(), body = body) }
        await("Attach")
        tap("Attach")
        tap("Schedule send")
        await("Previous month")
    }

    @Test @Config(qualifiers = "en-rIN-w360dp-h640dp-xhdpi")
    fun aLongTimeAndNoSimLeaveRoomToWriteAndClearTheTime() {
        val composer = Composer().apply { sendAt = 1L }
        show(Big) {
            ComposerBar(composer, emptyList(), null, { error("empty draft") }, false, {}, {},
                onAttach = {}, chosenTime = "Wednesday, 30 December, 11:59 PM")
        }
        rule.onNode(hasSetTextAction()).assertWidthIsAtLeast(48.dp)
        rule.onNode(named("Send now instead")).assertIsDisplayed()
        tap("Send now instead")
        rule.runOnIdle { assertNull(composer.sendAt) }
    }

    @Test fun holdingSendOpensTheSamePickerWithTheSelectedSim() {
        chat("t2", WithSims(graph(), 1))
        await("Reach by 1")
        type("Meet at the gate")
        rule.onNode(named("Send")).performTouchInput { longClick() }
        await("Send later, Airtel")
        await("Previous month")
    }

    @Test fun sendLaterReallySends() {
        val graph = graph()
        later(graph, "Deck looks good", "+91 90000 00002")
        assertEquals(0, count("Use this time"))
        tap("Send ", part = true)
        await("Send with")
        tap("Jio", part = true)
        rule.waitUntil(10_000) { graph.last("t5").outgoing }
        assertEquals(DeliveryState.SCHEDULED, graph.last("t5").state)
        assertTrue("chat t5" in opened)
    }

    @Test fun withoutAPersonTheTimeOnlyWaits() {
        later(graph(), "Hello")
        await("Use this time")
        shoot("later_time")
        tap("Use this time")
        await("Send now instead")
        assertTrue(opened.isEmpty())
    }

    @Test fun anEmptyChatOnlyKeepsTheTime() {
        val graph = chat("t2")
        await("Reach by 1")
        val before = graph.last("t2").id
        tap("Attach")
        tap("Schedule send")
        await("Use this time")
        tap("Use this time")
        await("Send now instead")
        assertEquals(before, graph.last("t2").id)
    }

    // ---------- 2.13, a message to several people ----------

    private val two = listOf("+91 90000 00002", "+91 90000 00003")
    private val bookClub = (2..7).map { "+91 90000 0000$it" }
    private val byMms = Proto.copy(sending = Proto.sending.copy(groupAsMms = true))
    private fun buttons(text: String) = rule.onAllNodes(named(text) and tappable).fetchSemanticsNodes().size
    private fun onlySaysGroupMms() {
        await("Group MMS")
        assertEquals("nothing to tap", 0, buttons("Group MMS"))
        assertEquals(0, count("SMS to each", part = true))
    }

    /** With the settings as they come: one SMS to each. */
    @Test fun oneTapChangesHowAGroupGetsIt() {
        val graph = graph()
        show { NewMessageScreen(graph, freshNav, to = two, body = "Dinner on Sunday?") }
        await("One SMS to each")
        shoot("new_one_each")
        tap("One SMS to each")
        await("Group MMS")
        assertFalse("the rule for other groups stays", graph.settings.settings.value.sending.groupAsMms)
        tap("Group MMS")
        await("One SMS to each")
        assertFalse(graph.settings.settings.value.sending.groupAsMms)
    }

    @Test fun aLongTextSaysHowManySmsEachPersonGets() {
        show { NewMessageScreen(graph(), freshNav, to = two, body = "Dinner on Sunday? ".repeat(10)) }
        await("2 SMS to each")
        assertEquals(1, buttons("2 SMS to each"))
        assertEquals("said once", 1, count("2 SMS", part = true))
        await("left")
        shoot("new_two_each")
    }

    @Test fun anAnswerInAGroupStaysAGroupMms() {
        chat("t11")
        await("after New Year")
        type("See you there")
        onlySaysGroupMms()
        shoot("chat_group_mms")
    }

    @Test fun noButtonThatChangesNothingWhenTheUserChoseGroupMms() {
        chat("t11", graph(byMms))
        await("after New Year")
        type("See you there")
        onlySaysGroupMms()
    }

    @Test fun aGroupThatNobodyAnsweredFollowsTheChoice() {
        val graph = graph()
        val id = runBlocking { graph.conversations.findOrCreate(two) }
        chat(id.value, graph)
        await("Attach")
        type("Dinner on Sunday?")
        await("One SMS to each")
        tap("One SMS to each")
        await("Group MMS")
        assertEquals(1, buttons("Group MMS"))
    }

    @Test fun aNewMessageKnowsTheGroupThatIsThere() {
        val graph = graph()
        show { NewMessageScreen(graph, freshNav, to = bookClub, body = "See you there") }
        onlySaysGroupMms()
        // With one person less it is another group, and that one has no chat yet.
        tap("Remove Dev", part = true)
        await("One SMS to each")
        assertEquals(1, buttons("One SMS to each"))
        assertTrue("looking makes no chat", now(graph.conversations.top(ConversationFilter(), 100)).none { it.id.value.startsWith("new-") })
    }

    @Test fun aNewMessageOffersNothingEmptyWhenTheUserChoseGroupMms() {
        show { NewMessageScreen(graph(byMms), freshNav, to = bookClub, body = "See you there") }
        onlySaysGroupMms()
    }

    @Test fun aGroupMmsStaysOneAlsoWhenIWroteLast() {
        val graph = graph(byMms)
        runBlocking { graph.composer.send(SendRequest(ConversationId("t11"), "I can come", SimId(1))) }
        assertTrue(graph.last("t11").outgoing)
        show { NewMessageScreen(graph, freshNav, to = bookClub, body = "See you there") }
        onlySaysGroupMms()
    }

    @Test fun onePersonHasNoSuchButton() {
        show { NewMessageScreen(graph(), freshNav, to = listOf("+91 90000 00002"), body = "Dinner on Sunday?") }
        await("Remove Rohan")
        assertEquals(0, count("SMS to each", part = true) + count("Group MMS"))
    }

    // ---------- 4.20, choosing several ----------

    private fun chosen() = rule.onAllNodes(tappable).fetchSemanticsNodes().count { it.config.getOrNull(SemanticsProperties.Selected) == true }

    @Test fun severalMessagesAreCopiedTogether() {
        chat("t2")
        await("Reach by 1")
        hold("Reach by 1")
        tap("Select")
        await("1 selected")
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        tap("Best news", part = true)
        await("2 selected")
        assertEquals(2, chosen())
        shoot("chat_select")
        rule.assertSizes(except = setOf("Show the time"))
        tap("Copy text")
        await("Attach")
        val text = clip()!!
        assertTrue(text, text.contains("Best news") && text.contains("Reach by 1") && text.indexOf("Best news") < text.indexOf("Reach by 1"))
        assertEquals(0, count("selected", part = true))
    }

    private fun choosing(name: String, spec: DesignSpec) {
        chat("t2", spec = spec)
        await("Reach by 1")
        hold("Reach by 1")
        tap("Select")
        await("1 selected")
        shoot(name)
    }

    @Test fun choosingInTheDark() = choosing("chat_select_dark", Dark)
    @Test fun choosingWithLargerText() = choosing("chat_select_130", Larger)

    // ---------- 2.10, exact alarms ----------

    private fun withoutAlarms() = graph().apply { system.current.value = system.current.value.copy(granted = AppPermission.entries.toSet() - AppPermission.EXACT_ALARMS) }
    private fun FakeAppGraph.sendLater(words: String) = runBlocking { composer.send(SendRequest(ConversationId("t2"), words, SimId(1), sendAt = at(26, 9, 0))) }

    @Test fun theFirstScheduledSmsAsksForAlarmsOnce() {
        val graph = withoutAlarms()
        chat("t2", graph)
        await("Reach by 1")
        assertEquals(0, count("Allow alarms", true))
        graph.sendLater("Happy birthday!")
        await("Allow alarms")
        shoot("ask_alarms")
        rule.assertSizes(except = setOf("Show the time"))
        tap("Not now")
        awaitGone("Allow alarms")
        graph.sendLater("And many more")
        await("And many more")
        assertEquals(0, count("Allow alarms", true))
        assertEquals(2, now(graph.composer.scheduled()).size)
    }

    @Test fun aPhoneThatAllowsAlarmsIsNotAsked() {
        val graph = graph()
        graph.sendLater("Happy birthday!")
        chat("t2", graph)
        await("Happy birthday!")
        assertEquals(0, count("Allow alarms", true))
    }

    // ---------- codes on a shared screen ----------

    /** What Android is told about the window: with a code on it, the viewers of a shared screen see nothing. */
    private fun shared(hides: Boolean, page: @Composable () -> Unit): () -> Boolean {
        lateinit var view: View
        show { CompositionLocalProvider(LocalCodesHiddenWhenShared provides hides) { view = LocalView.current; page() } }
        return { view.contentSensitivity == View.CONTENT_SENSITIVITY_SENSITIVE }
    }

    @Test fun anExpiredCodeIsHiddenOnASharedScreenToo() {
        val graph = graph(now = at(25, 21, 0))
        val hidden = shared(true) { ChatScreen(graph, ConversationId("t1"), nav) }
        await("482 916")
        assertTrue(hidden())
    }

    @Test fun thePageOfACodeIsHiddenOnASharedScreen() {
        val graph = graph()
        val hidden = shared(true) { MessageDetailScreen(graph, MessageId("m1"), detailNav) }
        await("Delete codes automatically")
        assertTrue(hidden())
    }

    @Test fun aChatWithoutACodeCanBeShared() {
        val graph = graph()
        val hidden = shared(true) { ChatScreen(graph, ConversationId("t2"), nav) }
        await("Reach by 1")
        assertFalse(hidden())
    }

    @Test fun codesCanBeSharedWhenTheUserWantsThat() {
        val graph = graph()
        val hidden = shared(false) { ChatScreen(graph, ConversationId("t1"), nav) }
        await("482 916")
        assertFalse(hidden())
    }

    @Test fun theLastOneTakenAwayEndsTheChoice() {
        chat("t2")
        await("Reach by 1")
        hold("Reach by 1")
        tap("Select")
        await("1 selected")
        tap("Reach by 1", part = true)
        awaitGone("selected")
        await("Attach")
    }

    @Test fun severalMessagesAreDeletedTogether() {
        val graph = chat("t2")
        await("Reach by 1")
        hold("Reach by 1")
        tap("Select")
        tap("Best news", part = true)
        await("2 selected")
        tap("Delete")
        awaitGone("Reach by 1")
        assertFalse(graph.last("t2").body.contains("Reach by 1"))
    }

    // Everything here is invented.
    private val bank: Conversation = company("i1", "Sample Bank", "JD-SAMPLE-S", CategoryId.MONEY)
    private val paid = companyMessage("p1", bank, "Rs 1,357 paid to Corner Shop from A/c XX2468.", Detail.Transaction(rupees(1357), false, "Corner Shop", "2468", null, null, at(25, 9, 0), "groceries", null), MessageKind.TRANSACTION)
        .copy(at = at(25, 9, 0))
    private val news = companyMessage("s1", bank, "The branch is closed on 1 Jan.", null).copy(at = at(25, 9, 35))
    private fun moneyLock(settings: AppSettings = Proto) = graph(settings.copy(lock = LockSettings().with(LockScope.MONEY, true)))

    @Test fun moneyThatIsLockedAgainLeavesTheChoice() {
        val graph = moneyLock()
        chat("i1", OneChat(graph, bank, listOf(paid, news)))
        await("Corner Shop")
        hold("Corner Shop")
        tap("Select")
        tap("closed on 1 Jan", part = true)
        await("2 selected")
        rule.mainClock.autoAdvance = false
        graph.lock.lockNow()
        repeat(6) {
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            assertFalse("frame $it", "Corner Shop" in everything() || "1,357" in everything())
        }
        rule.mainClock.autoAdvance = true
        await("1 selected")
        tap("Copy text")
        assertEquals(news.body, clip())
        graph.lock.unlock(LockScope.MONEY)
        await("Corner Shop")
        assertEquals("the unlock does not choose it again", 0, count("selected", part = true))
    }

    @Test fun aLockedPaymentCannotBeChosen() {
        val graph = moneyLock()
        graph.lock.lockNow()
        chat("i1", OneChat(graph, bank, listOf(paid, news)))
        await("closed on 1 Jan")
        hold("closed on 1 Jan")
        tap("Select")
        await("1 selected")
        assertEquals("only the news", 1, rule.onAllNodes(tappable).fetchSemanticsNodes().count { it.config.getOrNull(SemanticsProperties.Selected) != null })
    }

    // ---------- reading aloud ----------

    private class Voice(private val has: Boolean = true) : Speaker {
        val said = mutableListOf<Pair<String, String>>()
        var stops = 0
        override var speaks by mutableStateOf(false)
        override fun say(text: String, language: Locale, onNoVoice: () -> Unit) {
            said += text to language.toLanguageTag()
            speaks = has
            if (!has) onNoVoice()
        }
        override fun stop() { stops++; speaks = false }
    }

    private fun aloud(voice: Voice, graph: AppGraph, id: String) =
        show { CompositionLocalProvider(LocalSpeaker provides voice) { ChatScreen(graph, ConversationId(id), nav) } }

    @Test fun aMessageIsReadOnlyWhenTheUserAsks() {
        val voice = Voice()
        aloud(voice, graph(), "t2")
        await("Reach by 1")
        assertTrue(voice.said.isEmpty())
        hold("Reach by 1")
        shoot("chat_menu_read")
        tap("Read aloud")
        rule.waitUntil(6_000) { voice.said.size == 1 }
        assertEquals("en-IN", voice.said.single().second)
        hold("Reach by 1")
        tap("Stop reading")
        rule.waitUntil(6_000) { !voice.speaks }
    }

    @Test fun aPhoneWithoutTheVoiceSaysSo() {
        aloud(Voice(has = false), graph(), "t2")
        await("Reach by 1")
        hold("Reach by 1")
        tap("Read aloud")
        await("No voice for this language on this phone")
    }

    @Test fun theVoiceStopsWhenMoneyIsLocked() {
        val voice = Voice()
        val graph = moneyLock()
        aloud(voice, OneChat(graph, bank, listOf(paid, news)), "i1")
        await("Corner Shop")
        hold("Corner Shop")
        tap("Read aloud")
        rule.waitUntil(6_000) { voice.speaks }
        graph.lock.lockNow()
        rule.waitUntil(6_000) { !voice.speaks }
    }

    @Test fun hiddenAmountsAreNotSpoken() {
        val voice = Voice()
        aloud(voice, OneChat(graph(Proto.copy(money = MoneySettings(hideAmounts = true))), bank, listOf(paid, news)), "i1")
        await("Corner Shop")
        hold("Corner Shop")
        tap("Read aloud")
        rule.waitUntil(6_000) { voice.said.size == 1 }
        assertEquals("hidden amount paid to Corner Shop from A/c XX2468.", voice.said.single().first)
    }

    @Test fun whatTheVoiceSays() {
        assertEquals("Open link now", spokenWords("Open https://example.org/a?b=1 now", null, false, "link", "hidden"))
        assertEquals("4 8 2 9 1 6 is your OTP", spokenWords("482916 is your OTP", "482916", false, "link", "hidden"))
        assertEquals("hidden paid", spokenWords("Rs 1,856.00 paid", null, true, "link", "hidden"))
        val phone = Locale.forLanguageTag("en-IN")
        assertEquals("en-IN", languageOf("Your parcel comes today", phone).toLanguageTag())
        assertEquals("hi-IN", languageOf("आपका OTP 482916 है। Sample Bank", phone).toLanguageTag())
        assertEquals("mr-IN", languageOf("उद्या सकाळी भेटू", Locale.forLanguageTag("mr-IN")).toLanguageTag())
        assertEquals("ta-IN", languageOf("நாளை காலை வருகிறேன்", phone).toLanguageTag())
    }

    // ---------- 1.7, the chat's own rules ----------

    @Test fun theChatHasItsOwnSimAndHidesItsText() {
        val graph = graph()
        chat("t2", graph)
        await("Reach by 1")
        tap("More")
        tap("Notifications and SIM")
        await("Always reply with")
        rule.assertSizes(except = setOf("Show the time"))
        shoot("chat_own")
        fun own() = graph.settings.settings.value.chats[ConversationId("t2")]
        tap("Jio", part = true)
        rule.waitUntil(6_000) { own()?.simId == SimId(2) }
        tap("Hide text in notifications", part = true)
        rule.waitUntil(6_000) { own()?.hideText == true }
        tap("Same SIM", part = true)
        rule.waitUntil(6_000) { own()?.simId == null }
        assertEquals(true, own()?.hideText)
    }

    // ---------- 4.7, a long text ----------

    @Test fun aLongTextGivesTheSimItsOwnLine() {
        chat("t2")
        await("Reach by 1")
        fun place(text: String) = rule.onAllNodes(named(text, true) and tappable).onLast().fetchSemanticsNode().positionInRoot
        fun box() = rule.onAllNodes(hasSetTextAction()).onLast().fetchSemanticsNode()
        type("On my way")
        val beside = place("Sending with").x
        assertTrue(beside > box().positionInRoot.x)
        val narrow = box().size.width
        type("I will bring the cake, the candles and the paper plates that you asked for yesterday. See you soon.")
        rule.waitUntil(6_000) { place("Sending with").x < beside }
        assertTrue("above the text", place("Sending with").y < box().positionInRoot.y)
        assertTrue("the text is wider", box().size.width > narrow)
        rule.assertSizes(except = setOf("Show the time"))
        type("On my way")
        rule.waitUntil(6_000) { place("Sending with").x == beside }
    }

    // ---------- what is read in an SMS ----------

    private fun day(day: Int, hour: Int = 0, minute: Int = 0) = Instant.ofEpochMilli(at(day, hour, minute)).atZone(ZoneId.of("Asia/Kolkata"))

    @Test fun aConsumerNumberIsOnlyCopiedWhenItIsSure() {
        assertEquals("000000003310", consumerNumber("Bill for Consumer No. 000000003310 is Rs 1,240"))
        assertEquals("0000003310", consumerNumber("Customer ID: 0000003310, due 28 Dec"))
        assertNull("masked", consumerNumber("Bill for Consumer No. XXXX3310 is Rs 1,240"))
        assertNull("masked at the end", consumerNumber("Consumer no 00000033** is due"))
        assertNull("two numbers", consumerNumber("Consumer no 000000003310 and consumer no 000000003311"))
        assertNull(consumerNumber("Pay Rs 1,240 by 28 Dec"))
    }

    @Test fun aPageFindsItsFactsInTheSms() {
        val sms = "Rs 1,240.50 due on 28-12-2026 at 7:15 PM. Seats F11, F12."
        fun found(place: IntRange?) = place?.let(sms::substring)
        assertEquals("Rs 1,240.50", found(sms.placeOf(Money(124_050))))
        assertNull(sms.placeOf(rupees(1240)))
        assertEquals("28-12-2026", found(sms.placeOfDay(day(28), day(25))))
        assertEquals("7:15 PM", found(sms.placeOfClock(day(28, 19, 15))))
        assertEquals("F11, F12", found(sms.placeOfAll(listOf("F11", "F12"))))
        assertEquals("today", "Arrives today".let { it.substring(it.placeOfDay(day(25), day(25))!!) })
    }

    @Test fun aLinkKeepsItsAmount() {
        assertEquals("X paid, see https://example.org/pay?a=Rs500", "Rs 500 paid, see https://example.org/pay?a=Rs500".withCoveredAmounts("X", null))
    }

    // ---------- 7.4 ----------

    @Test fun looseTextHasAGroundOnADrawnLandscape() {
        listOf("hills", "dusk").forEach { assertTrue(it, ChatWallpaper.Pattern(it).needsLabelGround) }
        listOf("dots", "kolam", "lines").forEach { assertFalse(it, ChatWallpaper.Pattern(it).needsLabelGround) }
    }
}
