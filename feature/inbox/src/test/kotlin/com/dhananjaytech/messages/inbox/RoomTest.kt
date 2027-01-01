package com.dhananjaytech.messages.inbox

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.settings.HomeSectionKind
import com.dhananjaytech.messages.model.settings.SectionSize
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/** Long amounts, long names and long words: what matters is never cut. */
class RoomTest : Stage() {
    private val biller = "Maharashtra State Power"
    private val bank = "The Kalyan Janata Sahakari Bank"

    /** A bill in shillings that is seven days late, and banks that write about large amounts. */
    private fun crowded(hide: Boolean = false, own: Boolean = false): AppGraph {
        var settings = Proto.copy(money = Proto.money.copy(hideAmounts = hide)).section(HomeSectionKind.CODE_TICKET, on = false).section(HomeSectionKind.PINNED, on = false)
        if (own) settings = settings.section(HomeSectionKind.BILLS, size = SectionSize.SMALL).section(HomeSectionKind.TRIPS, on = false).section(HomeSectionKind.PARCELS, on = false).let { s -> s.copy(home = s.home.copy(sectionsInOneRow = false)) }
        val graph = graph(settings)
        runBlocking {
            val bill = graph.reminders.reminder(ReminderId("r1")).first()!!
            graph.reminders.save(bill.copy(title = biller, amount = Money(58_100_50, "KES"), at = graph.clock.now() - 7 * 86_400_000L))
        }
        var place = 0
        return graph.with(OwnChats(graph.conversations) { chat ->
            val last = chat.last
            val insight = last?.insight
            val paid = insight?.detail as? Detail.Transaction
            if (paid == null || chat.category != CategoryId.MONEY) chat
            else chat.copy(title = bank, last = last.copy(insight = insight.copy(detail = paid.copy(amount = Money(if (place++ == 0) 1_23_456_78 else 98_76_543_21)))))
        })
    }

    /** Every text with [part] in it is there from the first letter to the last, and inside the screen. */
    private fun whole(part: String) {
        val nodes = rule.onAllNodes(hasText(part, substring = true), useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue("$part is not there", nodes.isNotEmpty())
        for (node in nodes) {
            val results = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
            val layout = results.firstOrNull() ?: continue
            val text = layout.layoutInput.text.text
            assertTrue("\"$text\" is cut", (0 until layout.lineCount).none { layout.isLineEllipsized(it) || layout.getLineRight(it) > layout.size.width + 2 })
            assertEquals("\"$text\" is not all on the screen", node.size.width.toFloat(), node.boundsInRoot.width, 1f)
        }
    }

    private fun bill(spec: DesignSpec, name: String, late: String, hide: Boolean = false, own: Boolean = false) {
        home(crowded(hide, own), spec, biller)
        await("HDFC Bank", true)
        shoot("room_$name")
        whole(late)
        if (hide) whole("••••") else whole("58,100.50")
        // The amount beside a code.
        whole("Myntra")
    }

    @Test fun english() = bill(Light, "en", "7 days late")
    @Test fun englishDark() = bill(Dark, "en_dark", "7 days late")
    @Test fun english130() = bill(Larger, "en_130", "7 days late")
    @Test fun english200() = bill(Big, "en_200", "7 days late")
    @Test fun hiddenAmounts() = bill(Light, "en_hidden", "7 days late", hide = true)
    @Test fun ownRows() = bill(Light, "en_rows", "7 days late", own = true)
    @Test fun ownRows130() = bill(Larger, "en_rows_130", "7 days late", own = true)
    @Test @Config(qualifiers = "en-rIN-w320dp-h640dp-xhdpi") fun narrow() = bill(Light, "en_320", "7 days late")
    @Test @Config(qualifiers = "hi-rIN-w390dp-h844dp-xhdpi") fun hindi() = bill(Light, "hi", "7 दिन")
    @Test @Config(qualifiers = "hi-rIN-w390dp-h844dp-xhdpi") fun hindi130() = bill(Larger, "hi_130", "7 दिन")
    @Test @Config(qualifiers = "hi-rIN-w390dp-h844dp-xhdpi") fun hindi200() = bill(Big, "hi_200", "7 दिन")
    @Test @Config(qualifiers = "ta-rIN-w390dp-h844dp-xhdpi") fun tamil() = bill(Light, "ta", "7 நாட்கள்")
    @Test @Config(qualifiers = "ta-rIN-w390dp-h844dp-xhdpi") fun tamil130() = bill(Larger, "ta_130", "7 நாட்கள்")
    @Test @Config(qualifiers = "ta-rIN-w390dp-h844dp-xhdpi") fun tamil200() = bill(Big, "ta_200", "7 நாட்கள்")

    /** The list of the Transactions tab. */
    private fun amounts(spec: DesignSpec, name: String) {
        home(crowded(), spec, biller)
        rule.onNode(hasContentDescription("Transactions", substring = true) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).performClick()
        await("1,23,456.78", true)
        rule.waitForIdle()
        shoot("room_rows_$name")
        whole("1,23,456.78")
    }
    @Test fun rows() = amounts(Light, "en")
    @Test fun rowsDark() = amounts(Dark, "en_dark")
    @Test fun rows130() = amounts(Larger, "en_130")
    @Test fun rows200() = amounts(Big, "en_200")
}
