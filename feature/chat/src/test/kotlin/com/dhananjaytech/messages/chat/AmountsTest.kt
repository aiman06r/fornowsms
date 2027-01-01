package com.dhananjaytech.messages.chat

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.intel.ScamReason
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.MoneyEntry
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.MoneySettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

private const val SMALL = "en-rIN-w320dp-h640dp-xhdpi"
private const val USUAL = "en-rIN-w360dp-h800dp-xhdpi"

/** A large amount is never cut, and "Hide amounts" also covers an amount without its currency. Every name and number is invented. */
class AmountsTest : Stage() {
    private val bank = company("i1", "Sample Bank", "JD-SAMPLE-S", CategoryId.MONEY)
    private val sum = Money(127_314_450)
    private val payment = companyMessage("p1", bank, "INR 12,73,144.50 paid to Corner Shop from A/c XX2468.", Detail.Transaction(sum, false, "Corner Shop", "2468", null, null, at(25, 9, 0), "groceries", null), MessageKind.TRANSACTION)
    private val bill = companyMessage("p2", bank, "Card bill of INR 12,73,144.50 is due on 28 Dec.", Detail.Bill("Sample Card", sum, null, at(28, 0, 0), "1470", "credit_card_bill"), MessageKind.BILL)

    private fun whole(name: String, message: Message, spec: DesignSpec) {
        val entry = MoneyEntry(message.id, bank.id, null, sum, false, "Corner Shop", message.at, "groceries").takeIf { message === payment }
        detail(message.id.value, OneChat(graph(), bank, listOf(message), entry), spec)
        await("₹12,73,144.50", part = false)
        shoot(name)
        val nodes = rule.onAllNodes(hasText("₹12,73,144.50"), useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(1, nodes.size)
        val out = mutableListOf<TextLayoutResult>()
        nodes.single().config[SemanticsActions.GetTextLayoutResult].action!!(out)
        val text = out.single()
        assertFalse("$name is cut", text.lineCount > 1 || text.isLineEllipsized(0) || text.getLineRight(0) - text.getLineLeft(0) > text.size.width + 0.5f)
        val places = nodes.single().boundsInRoot
        assertTrue("$name leaves the page", places.right <= rule.onAllNodes(androidx.compose.ui.test.isRoot()).fetchSemanticsNodes().first().size.width)
    }
    @Test @Config(qualifiers = SMALL) fun payment320() = whole("payment_long_320", payment, Light)
    @Test @Config(qualifiers = SMALL) fun payment320Big() = whole("payment_long_320_big", payment, Big)
    @Test @Config(qualifiers = USUAL) fun payment360() = whole("payment_long_360", payment, Light)
    @Test @Config(qualifiers = USUAL) fun payment360Big() = whole("payment_long_360_big", payment, Big)
    @Test @Config(qualifiers = SMALL) fun bill320() = whole("bill_long_320", bill, Light)
    @Test @Config(qualifiers = USUAL) fun bill360Big() = whole("bill_long_360_big", bill, Big)
    @Test @Config(qualifiers = SMALL) fun paidBill320() = whole("bill_paid_long_320", bill.copy(insight = bill.insight!!.copy(detail = (bill.insight!!.detail as Detail.Bill).copy(paid = true))), Light)

    private val hidden = Proto.copy(money = MoneySettings(hideAmounts = true))
    private val bare = companyMessage("b1", bank, "Avl bal in A/c XX2468 is 48,210.00 on 24-12-2026 at 16:12", Detail.Balance(rupees(48210), "2468", at(24, 16, 12)))
    private fun covered() = everything().let { all -> assertFalse("48,210" in all); assertTrue("XX2468" in all && "24-12-2026" in all && "16:12" in all) }

    @Test fun anAmountWithoutItsCurrencyIsHiddenInTheChat() {
        chat("i1", OneChat(graph(hidden), bank, listOf(bare)))
        await("XX2468")
        covered()
    }
    @Test fun andOnThePage() {
        detail("b1", OneChat(graph(hidden), bank, listOf(bare)))
        await("Original SMS")
        covered()
        tap("Balance, Amount hidden", part = true)
        await("is 48,210.00 on")
    }

    private val threat = "Your bill of INR 1,856.00 is unpaid. Pay today at http://pay.example/x"
    private val scam = companyMessage("b2", bank, threat, null).let { it.copy(insight = it.insight!!.copy(scamReasons = listOf(ScamReason.URGENT_THREAT), scamSpans = listOf(threat.indexOf("today").let { at -> at until at + 5 }))) }

    @Test fun aWarningKeepsAmountsHiddenInTheChat() {
        chat("i1", OneChat(graph(hidden), bank, listOf(scam)))
        await("is unpaid")
        assertFalse("1,856" in everything())
    }
    @Test fun andOnItsPageAndInTheClipboardPreview() {
        detail("b2", OneChat(graph(hidden), bank, listOf(scam)))
        await("is unpaid")
        assertFalse("1,856" in everything())
        tap("Copy text")
        assertEquals(threat, clip())
        assertTrue(clipIsSecret())
    }
    @Test fun anOpenAmountIsNoSecret() {
        detail("b2", OneChat(graph(), bank, listOf(scam)))
        await("1,856")
        tap("Copy text")
        assertFalse(clipIsSecret())
    }

    private fun hold(text: String) {
        rule.onAllNodes(named(text, true) and tappable).onFirst().performTouchInput { longClick() }
        await("Copy a part")
    }
    private fun held(message: Message, settings: AppSettings, text: String): FakeAppGraph = graph(settings).also { fake ->
        chat("i1", OneChat(fake, bank, listOf(message)))
        await(text)
        hold(text)
    }

    /** The amount comes only when the user asks for it, and then the copy is still marked. */
    @Test fun aPartIsChosenFromTheCoveredText() {
        held(bare, hidden, "XX2468")
        tap("Copy a part")
        await("Show the amount")
        covered()
        shoot("copy_part_covered")
        tap("Copy")
        assertFalse("48,210" in clip()!!)
        assertTrue(clipIsSecret())
    }
    @Test fun theAmountOfAPartIsShownOnRequest() {
        held(bare, hidden, "XX2468")
        tap("Copy a part")
        await("Show the amount")
        tap("Show the amount")
        await("48,210.00")
        awaitGone("Show the amount")
        tap("Copy")
        assertEquals(bare.body, clip())
        assertTrue(clipIsSecret())
    }
    /** Only "XX2468" was chosen: the open text must not be copied whole in its place. */
    @Test fun aChosenPartNeverBecomesTheWholeText() {
        held(bare, hidden, "XX2468")
        tap("Copy a part")
        await("Show the amount")
        val field = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)).onLast()
        val start = bare.body.indexOf("XX2468")
        field.performSemanticsAction(SemanticsActions.SetSelection) { it(start, start + 6, false) }
        rule.waitForIdle()
        tap("Show the amount")
        await("48,210.00")
        rule.onAllNodes(named("Copy")).onLast().assertIsNotEnabled()
        field.performSemanticsAction(SemanticsActions.SetSelection) { it(start, start + 6, false) }
        rule.waitForIdle()
        tap("Copy")
        assertEquals("XX2468", clip())
    }
    @Test fun aCopyStaysMarkedAfterTheAmountWasOpened() {
        detail("b1", OneChat(graph(hidden), bank, listOf(bare)))
        await("Original SMS")
        tap("Balance, Amount hidden", part = true)
        await("is 48,210.00 on")
        tap("Copy text")
        assertEquals(bare.body, clip())
        assertTrue(clipIsSecret())
    }
    @Test fun aCodeThatTheUserPassedOnStaysASecret() {
        val friend = person("s1", "Isha Rao")
        val sent = Message(MessageId("f1"), friend.id, "+91 90000 00042", "Your OTP is 482916", at(25, 9, 0), true, simId = SimId(1))
        chat("s1", OneChat(graph(), friend, listOf(sent)))
        await("482916")
        hold("482916")
        tap("Copy")
        assertTrue(clipIsSecret())
    }

    @Test fun anOpenTextHasNothingToShow() {
        held(bare, Proto, "XX2468")
        tap("Copy a part")
        await("Copy")
        assertFalse("Show the amount" in everything())
    }

    @Test fun theSubjectOfAPictureMessageIsCoveredToo() {
        chat("i1", OneChat(graph(hidden), bank, listOf(companyMessage("b3", bank, "Your statement is attached.", null).copy(subject = "Due now: INR 48,210.00 or USD 48.20"))))
        await("Due now")
        everything().let { assertFalse("48,210" in it || "48.20" in it) }
    }

    @Test fun theBackOfAParcelTicketKeepsTheAmountHidden() {
        val shop = company("i2", "Sample Shop", "VM-SHOP-S", CategoryId.ORDERS)
        val parcel = Detail.Parcel("Desk lamp", "Sample Shop", null, Detail.Parcel.Stage.OUT_FOR_DELIVERY, at(25, 18, 0), "4071", amount = rupees(48210))
        val message = companyMessage("o1", shop, "Desk lamp comes today. Pay INR 48,210.00 in cash. Delivery code 4071", parcel, MessageKind.ORDER)
        detail("o1", OneChat(graph(hidden), shop, listOf(message)))
        await("Desk lamp")
        val turn = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)).fetchSemanticsNodes().flatMap { it.config[SemanticsActions.CustomActions] }.first { it.label == "Show the SMS" }
        rule.runOnUiThread { turn.action() }
        await("in cash")
        assertFalse("48,210" in everything())
    }

    /** The engine knows that this is a code message, but not which of the two numbers is the code. */
    private val twoNumbers = companyMessage("c1", bank, "Your OTP is 482916 or 730154. Do not share it.", null, MessageKind.OTP)

    @Test fun aCodeThatWasNotChosenIsCopiedAsASecret() {
        held(twoNumbers, Proto, "Do not share")
        tap("Copy")
        assertEquals(twoNumbers.body, clip())
        assertTrue(clipIsSecret())
    }
    @Test fun norAfterAHiddenAmount() {
        val graph = held(bare, hidden, "XX2468")
        tap("Remind me")
        await("Previous month")
        tap("Remind me ", part = true)
        rule.waitUntil(10_000) { now(graph.reminders.forMessage(bare.id)) != null }
        assertEquals("Sample Bank", now(graph.reminders.forMessage(bare.id))!!.title)
    }
    @Test fun aReminderIsNotNamedAfterACode() {
        val graph = held(twoNumbers, Proto, "Do not share")
        tap("Remind me")
        await("Previous month")
        tap("Remind me ", part = true)
        rule.waitUntil(10_000) { now(graph.reminders.forMessage(twoNumbers.id)) != null }
        assertEquals("Sample Bank", now(graph.reminders.forMessage(twoNumbers.id))!!.title)
    }
}
