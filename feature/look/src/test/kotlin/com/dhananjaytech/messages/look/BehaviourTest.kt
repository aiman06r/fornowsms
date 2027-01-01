package com.dhananjaytech.messages.look

import android.database.sqlite.SQLiteFullException
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.look.preview.ChatSample
import com.dhananjaytech.messages.look.preview.Samples
import com.dhananjaytech.messages.look.preview.icon
import com.dhananjaytech.messages.look.preview.previewOptions
import com.dhananjaytech.messages.look.screen.ChatLookPage
import com.dhananjaytech.messages.look.screen.ChatTab
import com.dhananjaytech.messages.look.screen.LookPage
import com.dhananjaytech.messages.look.screen.LookTab
import com.dhananjaytech.messages.look.screen.asTab
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.CategoryOrigin
import com.dhananjaytech.messages.model.CategoryRepository
import com.dhananjaytech.messages.model.RuleCondition
import com.dhananjaytech.messages.model.SettingsRepository
import com.dhananjaytech.messages.model.SimRule
import com.dhananjaytech.messages.model.SortRule
import com.dhananjaytech.messages.model.chat
import com.dhananjaytech.messages.model.settings.AppIcon
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.BottomTab
import com.dhananjaytech.messages.model.settings.BubbleShape
import com.dhananjaytech.messages.model.settings.ChangeHighlights
import com.dhananjaytech.messages.model.settings.ChatLook
import com.dhananjaytech.messages.model.settings.ChatOverrides
import com.dhananjaytech.messages.model.settings.ChatWallpaper
import com.dhananjaytech.messages.model.settings.HomeSectionKind
import com.dhananjaytech.messages.model.settings.ListDensity
import com.dhananjaytech.messages.model.settings.LookPreset
import com.dhananjaytech.messages.model.settings.LookSettings
import com.dhananjaytech.messages.model.settings.MotionSettings
import com.dhananjaytech.messages.model.settings.SectionSize
import com.dhananjaytech.messages.model.settings.SendEffect
import com.dhananjaytech.messages.model.settings.ThemeMode
import com.dhananjaytech.messages.model.settings.TicketStyle
import com.dhananjaytech.messages.testing.intoView
import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

internal class BehaviourTest : Stage() {
    private fun tap(text: String) { rule.onNodeWithText(text).intoView().performClick(); rule.waitForIdle() }
    private fun press(label: String) { rule.onNodeWithContentDescription(label).intoView().performClick(); rule.waitForIdle() }

    @Test fun presetChangesTheLookAndResetBringsItBack() {
        val graph = graph()
        show(graph) { LookScreen(graph, nav) }
        tap("Pure black")
        assertEquals(ThemeMode.BLACK, graph.now.look.mode)
        assertEquals(LookPreset.PURE_BLACK, graph.now.look.preset)
        rule.onNodeWithContentDescription("Reset").performClick()
        rule.waitForIdle()
        assertEquals(LookSettings(), graph.now.look)
        rule.onNodeWithText("Reset done").assertExists()
        rule.onNodeWithText("Undo").performClick()
        rule.waitForIdle()
        assertEquals(LookPreset.PURE_BLACK, graph.now.look.preset)
        // The step before it comes next.
        rule.onNodeWithText("Undo").performClick()
        rule.waitForIdle()
        assertEquals(still, graph.now.look)
        assertEquals(0, rule.onAllNodesWithText("Undo").fetchSemanticsNodes().size)
    }

    @Test fun manualColourChangeEndsPresetUndo() {
        val graph = graph()
        show(graph) { LookScreen(graph, nav) }
        tap("Pure black")
        rule.onNodeWithText("Undo").assertExists()
        tap("Colour")
        rule.onAllNodesWithContentDescription("Pink").onFirst().performClick()
        rule.waitForIdle()
        assertEquals(0xFFC02C6B.toInt(), graph.now.look.accent)
        rule.onNodeWithText("Undo").assertDoesNotExist()
    }

    @Test fun aColourIsSavedAtOnceWhileTheWaveRuns() {
        val graph = graph(still.copy(motion = MotionSettings()))
        show(graph) { LookPage(graph, nav, Modifier, LookTab.COLOUR) }
        rule.mainClock.autoAdvance = false
        rule.onAllNodesWithContentDescription("Teal").onFirst().performClick()
        rule.mainClock.advanceTimeBy(32)
        assertEquals(0xFF0B7A75.toInt(), graph.now.look.accent)
        // A second tap takes over from the running wave.
        rule.onAllNodesWithContentDescription("Pink").onFirst().performClick()
        rule.mainClock.advanceTimeBy(1_000)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertEquals(0xFFC02C6B.toInt(), graph.now.look.accent)
    }

    @Test fun aHardColourCanBeRepaired() {
        val graph = graph(still.copy(accent = 0xFFFFD54F.toInt()))
        show(graph) { LookPage(graph, nav, Modifier, LookTab.COLOUR) }
        tap("Fix it")
        assertTrue(graph.now.look.accent != 0xFFFFD54F.toInt())
        assertEquals(0, rule.onAllNodesWithText("Hard to read").fetchSemanticsNodes().size)
    }

    @Test fun aColourCodeIsTaken() {
        val graph = graph()
        show(graph) { LookPage(graph, nav, Modifier, LookTab.COLOUR) }
        rule.onAllNodesWithContentDescription("Any colour").onFirst().intoView().performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).intoView().performTextReplacement("#147538")
        rule.waitForIdle()
        assertEquals(0xFF147538.toInt(), graph.now.look.accent)
    }

    @Test fun aSampleOpensInsideThePreview() {
        val graph = graph()
        show(graph) { LookScreen(graph, nav) }
        rule.onNodeWithText("Tata Power").performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Back to the list").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Tata Power").assertExists()
    }

    @Test fun aThemeIsSavedComesBackAndIsDeleted() {
        val graph = graph(still.copy(accent = 0xFF0B7A75.toInt()))
        show(graph) { LookScreen(graph, nav) }
        tap("Save theme")
        rule.onNode(hasSetTextAction()).performTextInput("Sea")
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        assertEquals("Sea", graph.now.savedThemes.single().name)
        // The note at the bottom would lie over the tiles.
        rule.mainClock.advanceTimeBy(10_000)
        tap("Pure black")
        rule.mainClock.advanceTimeBy(10_000)
        tap("Sea")
        assertEquals(0xFF0B7A75.toInt(), graph.now.look.accent)
        assertEquals(ThemeMode.LIGHT, graph.now.look.mode)
        rule.mainClock.advanceTimeBy(10_000)
        tap("Delete theme")
        assertTrue(graph.now.savedThemes.isEmpty())
    }

    @Test fun darkHoursAreSetOnlyInAuto() {
        val graph = graph()
        show(graph) { LookPage(graph, nav, Modifier, LookTab.COLOUR) }
        assertEquals(0, rule.onAllNodesWithText("Dark hours").fetchSemanticsNodes().size)
        rule.onAllNodesWithText("Auto").onFirst().intoView().performClick()
        rule.waitForIdle()
        tap("Dark hours")
        assertEquals(1260 to 420, graph.now.look.nightFrom to graph.now.look.nightTo)
        tap("Dark hours")
        assertNull(graph.now.look.nightFrom)
    }

    @Test fun theAppIconIsChosen() {
        val graph = graph()
        show(graph) { LookScreen(graph, nav) }
        tap("Ocean")
        assertEquals(AppIcon.OCEAN, graph.now.look.appIcon)
    }

    @Test fun oneChatHasItsOwnLookAndGoesBackToTheApp() {
        val graph = graph()
        show(graph) { ChatLookPage(graph, aai, {}, Modifier, ChatTab.BUBBLES) }
        tap("Cloud")
        assertEquals(BubbleShape.CLOUD, graph.now.chat(aai).look?.bubble)
        assertEquals(BubbleShape.ROUND, graph.now.look.bubble)
        tap("Same as app")
        assertFalse(aai in graph.now.chats)
    }

    private fun move(label: String, by: String) {
        val row = rule.onNode(SemanticsMatcher("row $label") { node ->
            node.config.getOrNull(SemanticsActions.CustomActions) != null && node.children.any { child -> child.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true }
        })
        rule.runOnUiThread { row.fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == by }.action() }
        rule.waitForIdle()
    }

    @Test fun talkBackMovesATab() {
        val graph = graph()
        show(graph) { TabsScreen(graph, {}, {}) }
        val before = order(graph)
        move("Personal", "Move down")
        val after = order(graph)
        assertEquals(before.indexOf("personal") + 1, after.indexOf("personal"))
        assertEquals("all", after.first())
    }

    private fun order(graph: com.dhananjaytech.messages.model.AppGraph) = runBlocking { graph.categories.categories.first().map { it.id.value } }

    @Test fun aTabIsDraggedByItsGrip() {
        val graph = graph()
        show(graph) { TabsScreen(graph, {}, {}) }
        val before = order(graph)
        // The row takes over the names of its parts, so the grip itself is only in the unmerged tree.
        rule.onAllNodesWithContentDescription("Reorder", useUnmergedTree = true).onFirst().performTouchInput {
            down(center)
            repeat(12) { moveBy(Offset(0f, 58.dp.toPx() * 2 / 11)) }
            up()
        }
        rule.waitForIdle()
        val after = order(graph)
        assertEquals("$before -> $after", before[1], after[3])
        assertEquals("all", after.first())
    }

    @Test fun hidingTheStartTabOpensTheInboxOnAll() {
        val graph = graph { it.copy(tabs = it.tabs.copy(start = CategoryId.BILLS)) }
        show(graph) { TabsScreen(graph, {}, {}) }
        press("Show Bills")
        assertEquals(CategoryId.ALL, graph.now.tabs.start)
        assertTrue(runBlocking { graph.categories.categories.first().first { it.id == CategoryId.BILLS }.hidden })
        rule.onNodeWithContentDescription("Show Bills").assertIsOff()
    }

    @Test fun aSpendingCategoryBecomesATab() {
        val graph = graph()
        show(graph) { TabsScreen(graph, {}, {}) }
        tap("Add a tab")
        // The sheet is the last window; the page below may have a tab of the same name.
        rule.onAllNodesWithText("Groceries").onLast().performClick()
        rule.waitForIdle()
        assertTrue("spend-groceries" in order(graph))
        rule.onAllNodesWithText("Groceries").onLast().assertIsSelected()
    }

    @Test fun aSecondTapOnAnAddedTabOpensItAndDeletesNothing() {
        val graph = graph()
        var opened: CategoryId? = null
        show(graph) { TabsScreen(graph, {}, { opened = it }) }
        tap("Add a tab")
        repeat(2) {
            rule.onAllNodesWithText("Food").onLast().performClick()
            rule.waitForIdle()
        }
        assertEquals(CategoryId("spend-food"), opened)
        assertTrue("spend-food" in order(graph))
    }

    /** Health and Food are there from the start in the real app. */
    @Test fun aBuiltInSpendingTabIsNotAddedAgain() {
        val graph = graph()
        runBlocking { graph.categories.save(CategoryIcon.Food.asTab().copy(origin = CategoryOrigin.BUILT_IN)) }
        var opened: CategoryId? = null
        show(graph) { TabsScreen(graph, {}, { opened = it }) }
        tap("Add a tab")
        rule.onAllNodesWithText("Food").onLast().assertIsSelected().performClick()
        rule.waitForIdle()
        assertEquals(CategoryId("spend-food"), opened)
        assertEquals(1, order(graph).count { it == "spend-food" })
    }

    @Test fun aDeletedCategoryKeepsItsRowSizeForUndo() {
        val id = CategoryId("school")
        val graph = graph { it.copy(tabs = it.tabs.copy(start = id, density = mapOf(id to ListDensity.ROOMY))) }
        show(graph) { CategoryScreen(graph, id, {}) }
        tap("Delete category")
        assertFalse("school" in order(graph))
        assertEquals(id, graph.now.tabs.start)
        assertEquals(ListDensity.ROOMY, graph.now.tabs.density[id])
    }

    @Test fun theMoneyTabCanLeaveTheBottomBarAndComeBackBeforeSettings() {
        val graph = graph()
        show(graph) { TabsScreen(graph, {}, {}) }
        tap("Money")
        assertFalse(BottomTab.MONEY in graph.now.tabs.bottomBar)
        tap("Money")
        assertEquals(listOf(BottomTab.MESSAGES, BottomTab.REMINDERS, BottomTab.MONEY, BottomTab.SETTINGS), graph.now.tabs.bottomBar)
    }

    @Test fun aNewCategoryNeedsANameAndSavesItsRule() {
        val graph = graph()
        var closed = 0
        show(graph) { CategoryScreen(graph, null, { closed++ }) }
        rule.onNodeWithText("Save").intoView().assertIsNotEnabled()
        rule.onNodeWithText("Name").intoView().performTextInput("Shops")
        tap("Add a rule")
        rule.onNodeWithText("Name or sender ID").intoView().performTextInput("HDFC")
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
        rule.onNode(SemanticsMatcher("count") { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { "match" in it.text } == true }).assertExists()
        rule.onNodeWithText("Save").intoView().assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals(1, closed)
        val made = runBlocking { graph.categories.categories.first().firstOrNull { it.name == "Shops" } }
        assertNotNull(made)
        assertEquals(listOf(RuleCondition.SenderContains("HDFC")), runBlocking { graph.categories.rules.first().first { it.target == made!!.id }.conditions })
    }

    @Test fun aRuleLooksForWholeWords() {
        val graph = graph()
        show(graph) { CategoryScreen(graph, CategoryId.OFFERS, {}) }
        tap("Add a rule")
        tap("Words")
        rule.onNodeWithText("Words in the message").intoView().performTextInput("gas")
        tap("Save")
        fun saved() = runBlocking { graph.categories.rules.first().first { it.target == CategoryId.OFFERS }.conditions }
        assertEquals(listOf(RuleCondition.BodyContains("gas", whole = true)), saved())
    }

    @Test fun aRuleOfBeforeStaysLooseUntilTheUserChangesIt() {
        val graph = graph()
        runBlocking { graph.categories.saveRule(SortRule("r", CategoryId.OFFERS, listOf(RuleCondition.BodyContains("gas")))) }
        show(graph) { CategoryScreen(graph, CategoryId.OFFERS, {}) }
        rule.onNodeWithText("Save").intoView().assertIsNotEnabled()
        tap("Whole words only")
        tap("Save")
        assertEquals(listOf(RuleCondition.BodyContains("gas", whole = true)), runBlocking { graph.categories.rules.first().first { it.id == "r" }.conditions })
    }

    /** Save left the old rule at work and the page said nothing. */
    @Test fun aStoredRuleWithoutWordsCannotBeSaved() {
        val graph = graph()
        runBlocking { graph.categories.saveRule(SortRule("r", CategoryId.OFFERS, listOf(RuleCondition.BodyContains("gas")))) }
        show(graph) { CategoryScreen(graph, CategoryId.OFFERS, {}) }
        rule.onNodeWithText("gas").intoView().performTextClearance()
        rule.onNodeWithText("Save").intoView().assertIsNotEnabled()
        rule.onNodeWithContentDescription("Remove rule", substring = true).intoView().performClick()
        tap("Save")
        assertTrue(runBlocking { graph.categories.rules.first() }.none { it.id == "r" })
    }

    /** The user hides them in the message list. */
    @Test fun theExamplesOfARuleHideCodesAndAmounts() {
        val graph = graph()
        runBlocking {
            graph.settings.update { it.copy(otp = it.otp.copy(hideInList = true), money = it.money.copy(hideAmounts = true)) }
            graph.categories.saveRule(SortRule("r", CategoryId.OFFERS, listOf(RuleCondition.SenderContains("HDFCBK")), enabled = false))
        }
        show(graph) { CategoryScreen(graph, CategoryId.OFFERS, {}) }
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
        val said = rule.onAllNodes(SemanticsMatcher("any text") { it.config.getOrNull(SemanticsProperties.Text) != null }).fetchSemanticsNodes().flatMap { n -> n.config[SemanticsProperties.Text].map { it.text } }
        assertTrue("the examples are there", said.any { "is your OTP" in it } && said.any { "debited" in it })
        assertTrue(said.toString(), said.none { "482916" in it || "1,856" in it || "2,499" in it })
    }

    @Test fun aTabGetsItsOwnRowSize() {
        val graph = graph()
        show(graph) { CategoryScreen(graph, CategoryId.OFFERS, {}) }
        tap("One line")
        assertTrue(graph.now.tabs.density.isEmpty())
        tap("Save")
        assertEquals(ListDensity.ONE_LINE, graph.now.tabs.density[CategoryId.OFFERS])
    }

    @Test fun leavingAChangedCategoryAsksFirst() {
        val graph = graph()
        var closed = 0
        show(graph) { CategoryScreen(graph, null, { closed++ }) }
        rule.onNodeWithText("Name").performTextInput("Shops")
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        assertEquals(0, closed)
        rule.onNodeWithText("Leave").performClick()
        rule.waitForIdle()
        assertEquals(1, closed)
    }

    @Test fun resetAndUndoRefreshAllThreeSimFieldsInPlace() {
        val graph = graph()
        show(graph) { DualSimScreen(graph, {}) }
        val fields = rule.onAllNodes(hasSetTextAction())
        val values = listOf("Home", "HM", "90000 00032")
        values.forEachIndexed { index, value -> fields[index].performTextReplacement(value) }
        rule.waitForIdle()
        val saved = graph.now.sims
        fun texts() = fields.fetchSemanticsNodes().map { it.config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text }
        assertEquals(values, texts())
        press("Reset")
        assertTrue(graph.now.sims.looks.isEmpty())
        shoot("sim_reset")
        assertEquals(listOf("", "", ""), texts())
        rule.onNodeWithText("Undo").performClick()
        rule.waitForIdle()
        assertEquals(saved, graph.now.sims)
        assertEquals(values, texts())
    }

    @Test fun aSimGetsANameAColourAndARule() {
        val graph = graph()
        show(graph) { DualSimScreen(graph, {}) }
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("Home")
        rule.onAllNodes(hasSetTextAction())[1].performTextReplacement("HM")
        rule.waitForIdle()
        assertEquals("HM", graph.now.sims.looks.values.single().shortName)
        assertEquals("Home", graph.now.sims.looks.values.single().label)
        rule.onAllNodesWithText("Ask").onFirst().performClick()
        rule.waitForIdle()
        assertEquals(SimRule.ASK, graph.now.sims.replyWith.rule)
        tap("SIM on every message")
        assertFalse(graph.now.screens.inbox.simMark)
        assertFalse(graph.now.screens.chat.simOnBubble)
    }

    @Test fun theUsersOwnNumberWinsAndAnEmptyFieldShowsAndroidsNumber() {
        val graph = graph()
        show(graph) { DualSimScreen(graph, {}) }
        rule.onNodeWithText("+91 90000 00010").assertExists()
        rule.onNodeWithContentDescription("Number").performTextReplacement("+91 ९८-765 abc")
        rule.waitForIdle()
        assertEquals("+91 98765", graph.now.sims.looks.values.single().number)
        assertEquals("+91 98765", graph.sims.sims.value.first().number)
        rule.onNodeWithContentDescription("Number").performTextReplacement("")
        rule.waitForIdle()
        assertTrue(graph.now.sims.looks.isEmpty())
        rule.onNodeWithText("+91 90000 00010").assertExists()
    }

    @Test fun oneSimHasNoChoiceOfSim() {
        val graph = WithSims(graph(), 1)
        show(graph) { DualSimScreen(graph, {}) }
        assertEquals(0, rule.onAllNodesWithText("Reply with").fetchSemanticsNodes().size)
    }

    @Test fun aHomeSectionChangesSizeCountAndGoesAway() {
        val graph = graph()
        show(graph) { HomeLayoutScreen(graph, {}) }
        tap("Bills")
        tap("Large")
        press("More")
        val bills = graph.now.home.sections.first { it.kind == HomeSectionKind.BILLS }
        assertEquals(SectionSize.LARGE, bills.size)
        assertEquals(3, bills.count)
        rule.onNode(hasSetTextAction()).intoView().performTextInput("To pay")
        rule.waitForIdle()
        assertEquals("To pay", graph.now.home.sections.first { it.kind == HomeSectionKind.BILLS }.title)
        press("Hide To pay")
        assertFalse(graph.now.home.sections.first { it.kind == HomeSectionKind.BILLS }.on)
        rule.onNodeWithContentDescription("Reset").performClick()
        rule.waitForIdle()
        assertTrue(graph.now.home.sections.first { it.kind == HomeSectionKind.BILLS }.on)
    }

    @Test fun aSectionHiddenByAnotherSettingReallyComesBack() {
        val graph = graph { it.copy(otp = it.otp.copy(codeTicket = false), money = it.money.copy(balances = false)) }
        show(graph) { HomeLayoutScreen(graph, {}) }
        press("Show Code ticket")
        press("Show Balances")
        assertTrue(graph.now.otp.codeTicket)
        assertTrue(graph.now.money.balances)
        press("Hide Code ticket")
        press("Hide Balances")
        assertFalse(graph.now.home.sections.first { it.kind == HomeSectionKind.CODE_TICKET }.on)
        assertTrue(graph.now.money.balances)
    }

    @Test fun aSentSampleBecomesABubble() {
        val graph = graph()
        var send by mutableIntStateOf(0)
        show(graph) { ChatSample("Aai", previewOptions(graph.clock, graph.now, emptyList()), ChatWallpaper.None, Modifier.fillMaxSize(), send = send) }
        assertEquals(0, rule.onAllNodesWithText("On my way").fetchSemanticsNodes().size)
        send = 1
        rule.waitForIdle()
        assertEquals(1, rule.onAllNodesWithText("On my way").fetchSemanticsNodes().size)
    }

    @Test fun theSendEffectIsSavedAndPlaysASample() {
        val graph = graph(still.copy(motion = MotionSettings()))
        show(graph) { LookScreen(graph, nav) }
        tap("Bubbles")
        rule.onNodeWithText("Chat").assertIsSelected()
        tap("Draw")
        assertEquals(SendEffect.OUTLINE, graph.now.look.motion.sendEffect)
        rule.onNodeWithText("Chat").assertIsSelected()
        tap("Instant")
        assertEquals(SendEffect.INSTANT, graph.now.look.motion.sendEffect)
    }

    @Test fun highlightChangesIsSavedAndOnlyThereWithFullMotion() {
        val graph = graph(still.copy(motion = MotionSettings()))
        show(graph) { LookScreen(graph, nav) }
        tap("Layout")
        tap("While editing")
        assertEquals(ChangeHighlights.WHILE_EDITING, graph.now.look.motion.highlights)
        tap("Less")
        assertEquals(0, rule.onAllNodesWithText("Highlight changes").fetchSemanticsNodes().size)
        assertEquals(ChangeHighlights.WHILE_EDITING, graph.now.look.motion.highlights)
    }

    @Test fun eachPreviewEventShowsInTheSmallPhoneAndChangesNoSetting() {
        val graph = graph()
        val before = graph.now
        show(graph) { DeveloperOptionsScreen(graph, {}, {}) }
        for (name in listOf("New code", "Split SMS", "Parcel delay", "Other SIM")) {
            tap(name)
            rule.onNodeWithContentDescription(name).assertExists()
        }
        assertEquals(before, graph.now)
    }

    @Test fun aGroupIsResetAloneInDeveloperOptions() {
        val graph = graph()
        show(graph) { DeveloperOptionsScreen(graph, {}, {}) }
        // The still look of the tests has its own motion, so that one group can be reset from the start.
        assertEquals(1, rule.onAllNodesWithText("Reset").fetchSemanticsNodes().size)
        tap("Sunset")
        tap("Tinted")
        assertEquals(TicketStyle.SUNSET, graph.now.look.ticketStyle)
        rule.onAllNodesWithText("Reset").onFirst().intoView().performClick()
        rule.waitForIdle()
        assertEquals(TicketStyle.CLASSIC, graph.now.look.ticketStyle)
        assertEquals(com.dhananjaytech.messages.model.settings.CardStyle.TINTED, graph.now.look.cardStyle)
    }

    @Test fun resetEverythingAsksAndCanBeUndone() {
        val graph = graph { it.copy(bin = it.bin.copy(keepDays = 7)) }
        show(graph) { DeveloperOptionsScreen(graph, {}, {}) }
        tap("Reset everything")
        assertEquals(7, graph.now.bin.keepDays)
        rule.onAllNodesWithText("Reset").onLast().performClick()
        rule.waitForIdle()
        assertEquals(30, graph.now.bin.keepDays)
        rule.onNodeWithText("Undo").performClick()
        rule.waitForIdle()
        assertEquals(7, graph.now.bin.keepDays)
        assertNull(graph.now.chats[aai])
    }

    private fun tab(name: String) = rule.onNode(hasText(name) and isTab() and hasAnyAncestor(hasScrollAction())).intoView()
    private fun isTab() = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    @Test fun bubblesShowTheChatAndTheSampleFromBeforeComesBack() {
        val graph = graph()
        show(graph) { LookScreen(graph, nav) }
        rule.onNodeWithText("Inbox").assertIsSelected()
        tab("Bubbles").performClick()
        rule.onNodeWithText("Chat").assertIsSelected()
        tab("Ticket").performClick()
        rule.onNodeWithText("Code").assertIsSelected()
        tab("Colour").performClick()
        rule.onNodeWithText("Inbox").assertIsSelected()
        // A sample that the user picks stays.
        tab("Bubbles").performClick()
        rule.onNodeWithText("Code").performClick()
        tab("Colour").performClick()
        rule.onNodeWithText("Code").assertIsSelected()
    }

    @Test fun aTappedPartOpensItsControls() {
        val graph = graph(still.copy(motion = MotionSettings()))
        show(graph) { LookScreen(graph, nav) }
        rule.onNodeWithText("Chat").performClick()
        rule.onNodeWithText("Yes! I will bring the sweets").performClick()
        rule.waitForIdle()
        tab("Bubbles").assertIsSelected()
        // Beside the bubbles is the wallpaper.
        rule.onNodeWithText("Yes! I will bring the sweets").performTouchInput { click(Offset(-60.dp.toPx(), centerY)) }
        rule.waitForIdle()
        tab("Wallpaper").assertIsSelected()
        rule.onNodeWithText("Code").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("HDFC Bank login").performClick()
        rule.waitForIdle()
        tab("Ticket").assertIsSelected()
    }

    @Test fun aTappedSectionOfSmallHomeOpensItsRow() {
        val graph = graph()
        show(graph) { HomeLayoutScreen(graph, {}) }
        val size = hasText("Medium") and isSelectable()
        assertEquals(0, rule.onAllNodes(size).fetchSemanticsNodes().size)
        // The code ticket stands under the title and the tabs.
        rule.onNodeWithContentDescription("Preview of Home").performTouchInput { click(Offset(centerX, height * 0.45f)) }
        rule.waitForIdle()
        rule.onNode(size).assertIsSelected()
    }

    @Test fun surpriseGoesBackStepByStep() {
        val graph = graph()
        show(graph) { LookScreen(graph, nav) }
        tap("Surprise me")
        val first = graph.now.look
        assertTrue(first != still)
        rule.onAllNodesWithText("Surprise me").onFirst().performClick()
        rule.waitForIdle()
        assertTrue(graph.now.look != first)
        rule.onNodeWithText("Undo").performClick()
        rule.waitForIdle()
        assertEquals(first, graph.now.look)
        rule.onNodeWithText("Undo").performClick()
        rule.waitForIdle()
        assertEquals(still, graph.now.look)
    }

    @Test fun settingsCanOpenTheTextSizeAtOnce() {
        val graph = graph()
        val rotation = StateRestorationTester(rule)
        rotation.setContent { App(graph) { LookScreen(graph, nav, text = true) } }
        rule.onNodeWithText("Text size").assertIsDisplayed()
        rotation.emulateSavedInstanceStateRestore()
        tab("Text").assertIsSelected()
        rule.onNodeWithText("Text size").assertIsDisplayed()
        // The tab that the user goes to later stays too.
        tab("Colour").performClick()
        rotation.emulateSavedInstanceStateRestore()
        tab("Colour").assertIsSelected()
    }

    /** The phone on its side: the controls stand beside the preview. */
    @Test @Config(qualifiers = "w800dp-h390dp-land-xhdpi") fun theTextSizeIsThereOnALowWindowToo() {
        val graph = graph()
        show(graph) { LookScreen(graph, nav, text = true) }
        rule.onNodeWithText("Text size").assertIsDisplayed()
    }

    @Test fun codesAreDigitsNotAPadlock() {
        assertEquals(LineIcons.Code.ref, HomeSectionKind.CODE_TICKET.icon)
        assertEquals(LineIcons.Code.ref, Samples.Code.icon)
    }

    @Test fun boldUntilSeenCanBeSwitchedOff() {
        val graph = graph()
        show(graph) { DeveloperOptionsScreen(graph, {}, {}) }
        tap("Company names bold until seen")
        assertFalse(graph.now.screens.inbox.boldUntilSeen)
    }

    @Test fun aDoubleTapOnAValueSetsItToNormal() {
        val graph = graph(still.copy(lineSpacing = 1.3f))
        show(graph) { LookPage(graph, nav, Modifier, LookTab.TEXT) }
        rule.onNodeWithText("130%").intoView().performTouchInput { doubleClick() }
        rule.waitForIdle()
        assertEquals(1f, graph.now.look.lineSpacing)
    }

    @Test fun choicesThatDoNothingAreHidden() {
        val graph = graph(still.copy(mode = ThemeMode.BLACK))
        show(graph) { LookPage(graph, nav, Modifier, LookTab.COLOUR) }
        fun shown(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        assertFalse(shown("Page tone"))
        assertFalse(shown("Glow"))
        tap("Dark")
        assertTrue(shown("Page tone"))
        assertFalse(shown("Cool"))
        tap("Light")
        assertTrue(shown("Cool"))
    }

    @Test fun hardBubblesAndDarkColoursCanBeRepaired() {
        val graph = graph(still.copy(mode = ThemeMode.DARK, darkAccent = 0xFF3B4256.toInt()))
        show(graph) { LookPage(graph, nav, Modifier, LookTab.COLOUR) }
        tap("Fix it")
        assertTrue(graph.now.look.darkAccent != 0xFF3B4256.toInt())
        assertEquals(0, rule.onAllNodesWithText("Hard to read").fetchSemanticsNodes().size)
    }

    @Test fun aLookIsUsedInOtherChatsAndTakenBack() {
        val own = ChatLook(accent = 0xFF0B7A75.toInt())
        val graph = graph { it.copy(chats = mapOf(aai to ChatOverrides(look = own))) }
        show(graph) { ChatLookPage(graph, aai, {}, Modifier) }
        rule.onNodeWithContentDescription("Use this look in other chats").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Rohan Kulkarni").performClick()
        rule.onNodeWithText("Use in 1 chat").performClick()
        rule.waitForIdle()
        assertEquals(2, graph.now.chats.values.count { it.look == own })
        rule.onNodeWithText("Undo").performClick()
        rule.waitForIdle()
        assertEquals(setOf(aai), graph.now.chats.keys)
    }

    @Test fun developerOptionsJumpToAGroup() {
        val graph = graph()
        show(graph) { DeveloperOptionsScreen(graph, {}, {}) }
        rule.onNodeWithText("Enter key sends").assertIsNotDisplayed()
        // The chip stands before the heading of the same name.
        rule.onAllNodesWithText("Testing").onFirst().intoView().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Show how sure sorting was").assertIsDisplayed()
    }

    @Test fun aFullPhoneChangesNothingAndSaysSo() {
        val real = graph()
        val graph = object : AppGraph by real {
            override val settings = object : SettingsRepository by real.settings {
                override suspend fun update(change: (AppSettings) -> AppSettings) = throw IOException("No space left on device")
            }
            override val categories = object : CategoryRepository by real.categories {
                override suspend fun save(category: Category) = throw SQLiteFullException("database or disk is full")
            }
        }
        var page by mutableIntStateOf(0)
        var closed = 0
        show(graph) {
            when (page) {
                0 -> LookScreen(graph, nav)
                1 -> TabsScreen(graph, {}, {})
                else -> CategoryScreen(graph, null, { closed++ })
            }
        }
        val full = "The phone is full, so nothing was changed"
        tap("Pure black")
        rule.onNodeWithText(full).assertExists()
        assertEquals(0, rule.onAllNodesWithText("Undo").fetchSemanticsNodes().size)
        assertEquals(still, real.now.look)
        page = 1
        rule.waitForIdle()
        press("Show Bills")
        rule.onNodeWithText(full).assertExists()
        rule.onNodeWithContentDescription("Show Bills").assertIsOn()
        page = 2
        rule.waitForIdle()
        rule.onNodeWithText("Name").performTextInput("Shops")
        tap("Save")
        rule.onNodeWithText(full).assertExists()
        assertEquals(0, closed)
    }
}
