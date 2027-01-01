package com.dhananjaytech.messages.inbox

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import com.dhananjaytech.messages.testing.assertSizes
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

private const val HIGH = "en-rIN-w390dp-h1700dp-xhdpi"

/** A wrong category is corrected with two taps: the picture of the company, then the right tab. */
@Config(qualifiers = HIGH)
class PictureTapTest : Stage() {
    private val actions = SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)
    /** The row in the list; a card above it can speak of the same company. */
    private fun line(part: String) = rule.onAllNodes(hasContentDescription(part, substring = true) and actions).onLast()
    private fun picture(part: String) = line(part).performTouchInput { click(Offset(38.dp.toPx(), centerY)) }
    /** In the sheet; the bar of tabs behind it has the same words. */
    private fun pick(name: String) = rule.onAllNodes(hasText(name) and actions).onLast().performClick()
    private fun named(part: String) = line(part).fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions).orEmpty()
    private fun FakeAppGraph.spent() = runBlocking { money.entry(MessageId("m3")).first()!!.spendCategory }
    private fun FakeAppGraph.rules() = runBlocking { categories.rules.first() }

    @Test fun twoTapsMoveTheMessagesOfACompany() {
        val graph = home() as FakeAppGraph
        val rules = graph.rules()
        picture("Amazon")
        await("Move Amazon")
        rule.onNode(isToggleable()).assertIsOff()
        pick("School")
        rule.waitUntil(10_000) { graph.chat("t6")!!.category.value == "school" }
        assertEquals("nothing is kept unasked", rules, graph.rules())
        assertEquals(emptyList<String>(), opened)
        graph.undoLast()
        assertEquals(CategoryId.ORDERS, graph.chat("t6")!!.category)
    }

    @Test fun alwaysIsAChoiceOfItsOwn() {
        val graph = home() as FakeAppGraph
        val rules = graph.rules().size
        picture("Amazon")
        await("Always for Amazon · Orders")
        text("Always for Amazon · Orders").performClick()
        pick("School")
        rule.waitUntil(10_000) { graph.rules().size == rules + 1 }
    }

    /** The messages here are right already; "Always" says that the later ones belong here too. */
    @Test fun alwaysCountsForTheTabWhereTheyAre() {
        val graph = home() as FakeAppGraph
        val rules = graph.rules().size
        picture("Amazon")
        await("Always for Amazon · Orders")
        text("Always for Amazon · Orders").performClick()
        pick("Orders")
        rule.waitUntil(10_000) { graph.rules().size == rules + 1 }
        assertEquals(CategoryId.ORDERS, graph.chat("t6")!!.category)
    }

    @Test fun theRestOfTheRowAndThePictureOfAPersonOpenTheChat() {
        home()
        line("Amazon").performClick()
        picture("Rohan Kulkarni")
        assertEquals(listOf("chat t6", "chat t5"), opened)
        assertFalse(rule.onAllNodes(hasText("Move ", substring = true)).fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun aScrollThatBeginsOnThePictureOnlyScrolls() {
        home()
        line("Amazon").performTouchInput {
            down(Offset(38.dp.toPx(), centerY))
            repeat(8) { moveBy(Offset(0f, -12.dp.toPx())) }
            up()
        }
        rule.waitForIdle()
        assertEquals(emptyList<String>(), opened)
        rule.onNode(hasText("Move Amazon")).assertDoesNotExist()
    }

    @Test fun holdingThePictureSelects() {
        home()
        line("Amazon").performTouchInput { longClick(Offset(38.dp.toPx(), centerY)) }
        await("1 selected")
    }

    @Test fun talkBackHasANamedAction() {
        home()
        assertFalse("Change category" in named("Rohan Kulkarni").map { it.label })
        val change = named("Amazon").single { it.label == "Change category" }
        rule.runOnIdle { change.action() }
        await("Move Amazon")
    }

    @Test fun aPaymentAlsoChangesWhatItWasFor() {
        val graph = home() as FakeAppGraph
        picture("DMart")
        await("Move HDFC Bank")
        assertEquals("groceries", graph.spent())
        text("Category").performClick()
        await("Always for DMart")
        rule.onNode(isToggleable()).assertIsOff()
        pick("Health")
        rule.waitUntil(10_000) { graph.spent() == "health" }
        assertEquals(CategoryId.MONEY, graph.chat("t3")!!.category)
        assertEquals(0, runBlocking { graph.money.corrections.first() }.size)
        graph.undoLast()
        assertEquals("groceries", graph.spent())
    }

    @Test fun theCategoryOfAShopCanBeKept() {
        val graph = home() as FakeAppGraph
        picture("DMart")
        await("Move HDFC Bank")
        text("Category").performClick()
        text("Always for DMart").performClick()
        pick("Health")
        rule.waitUntil(10_000) { graph.spent() == "health" }
        assertEquals(listOf("DMart"), runBlocking { graph.money.corrections.first() }.map { it.counterparty })
    }

    /** What is no payment has only its tabs. */
    @Test fun aParcelHasNoSecondPart() {
        home()
        picture("Amazon")
        await("Move Amazon")
        rule.onNode(hasText("Category")).assertDoesNotExist()
    }

    @Test fun behindALockThePictureIsPartOfTheRow() {
        val graph = graph(Proto.copy(lock = LockSettings().with(LockScope.MONEY, true)))
        home(graph)
        graph.lock.lockNow()
        rule.waitForIdle()
        val row = rule.onAllNodes(hasContentDescription("HDFC Bank, Locked", substring = true) and actions).onFirst()
        assertFalse("Change category" in row.fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions).orEmpty().map { it.label })
        row.performTouchInput { click(Offset(38.dp.toPx(), centerY)) }
        rule.waitForIdle()
        assertEquals(listOf("chat t3"), opened)
    }

    @Test fun otherListsKeepTheirPictures() {
        val graph = graph().also { it.does(ConversationAction.ARCHIVE, "t6") }
        show { ArchiveScreen(graph, list) }
        await("Amazon", true)
        assertFalse("Change category" in named("Amazon").map { it.label })
        assertTrue(opened.isEmpty())
    }

    private fun sheets(spec: DesignSpec, end: String) {
        home(spec = spec, waitFor = "DMart")
        picture("DMart")
        await("Move HDFC Bank")
        rule.assertSizes()
        shoot("tap_tabs$end")
        text("Category").performClick()
        await("Always for DMart")
        rule.assertSizes()
        shoot("tap_spending$end")
    }
    @Test @Config(qualifiers = "en-rIN-w390dp-h844dp-xhdpi") fun sheets() = sheets(Light, "")
    @Test @Config(qualifiers = "en-rIN-w390dp-h844dp-xhdpi") fun sheetsDark() = sheets(Dark, "_dark")
    @Test @Config(qualifiers = "en-rIN-w390dp-h844dp-xhdpi") fun sheetsLarger() = sheets(Larger, "_130")
    @Test fun sheetsBig() = sheets(Big, "_200")
}
