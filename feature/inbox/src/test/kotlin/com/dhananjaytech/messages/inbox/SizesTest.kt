package com.dhananjaytech.messages.inbox

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.testing.assertSizes
import org.junit.Test

/** No text under 11 sp and nothing to tap under 48 dp, at 100% and at 130% text. A picture of each page is made on the way. */
class SizesTest : Stage() {
    private fun check(name: String) {
        shoot(name)
        rule.assertSizes()
    }

    private fun kept(): FakeAppGraph = graph().also { g -> g.does(ConversationAction.ARCHIVE, "t17", "t14", "t12"); g.does(ConversationAction.DELETE, "t1", "t18") }
    private fun hold(name: String) = rule.onAllNodesWithText(name, useUnmergedTree = true).onFirst().performTouchInput { longClick() }

    private fun homes(spec: DesignSpec, end: String) {
        home(spec = spec)
        check("size_home$end")
        say("All tabs").performClick()
        await("One-line list")
        check("tabs_sheet$end")
    }
    @Test fun home() = homes(Light, "")
    @Test fun homeDark() = homes(Dark, "_dark")
    @Test fun homeLarger() = homes(Larger, "_130")

    private fun picked(spec: DesignSpec, end: String) {
        home(spec = spec)
        hold("Rohan Kulkarni")
        await(chip("Unread"))
        check("select$end")
        text("More").performClick()
        await("Block")
        check("more_sheet$end")
    }
    @Test fun select() = picked(Light, "")
    @Test fun selectDark() = picked(Dark, "_dark")
    @Test fun selectLarger() = picked(Larger, "_130")

    @Test fun heldTab() {
        home()
        rule.onNode(hasContentDescription("Transactions", substring = true) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).performTouchInput { longClick() }
        await("Mark all read")
        check("tab_sheet")
    }

    private fun lists(spec: DesignSpec, end: String, which: Int) {
        val graph = kept()
        show(spec) { when (which) { 0 -> ArchiveScreen(graph, list); 1 -> StarredScreen(graph, list); else -> BinScreen(graph, list) } }
        await(if (which == 2) "Loan offer" else "Neha Joshi", true)
        check(listOf("archive", "starred", "bin")[which] + end)
    }
    @Test fun archive() = lists(Light, "", 0)
    @Test fun archiveDark() = lists(Dark, "_dark", 0)
    @Test fun archiveLarger() = lists(Larger, "_130", 0)
    @Test fun starred() = lists(Light, "", 1)
    @Test fun starredDark() = lists(Dark, "_dark", 1)
    @Test fun starredLarger() = lists(Larger, "_130", 1)
    @Test fun bin() = lists(Light, "", 2)
    @Test fun binDark() = lists(Dark, "_dark", 2)
    @Test fun binLarger() = lists(Larger, "_130", 2)

    private fun search(spec: DesignSpec, end: String) {
        show(spec) { SearchScreen(graph(), list) }
        await("Tata Power")
        check("search$end")
        rule.onNode(hasSetTextAction()).performTextInput("Rs")
        await(" messages", true)
        await("HDFC Bank, ", true)
        check("search_found$end")
        hold("HDFC Bank")
        await("1 selected")
        check("search_select$end")
    }
    @Test fun search() = search(Light, "")
    @Test fun searchDark() = search(Dark, "_dark")
    @Test fun searchLarger() = search(Larger, "_130")
}
