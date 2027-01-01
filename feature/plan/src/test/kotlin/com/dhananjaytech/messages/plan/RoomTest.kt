package com.dhananjaytech.messages.plan

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasText
import androidx.compose.ui.text.TextLayoutResult
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.settings.AppSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/** Long amounts and long bank names on the Money page: no amount is cut, and all end at one edge. */
class RoomTest : Stage() {
    private val bank = "The Kalyan Janata Sahakari Bank"

    private fun crowded(hide: Boolean): AppGraph {
        val base = graph(AppSettings(startDone = true).let { it.copy(money = it.money.copy(hideAmounts = hide)) })
        val accounts = runBlocking { base.money.accounts.first() }.mapIndexed { i, a -> if (i == 0) a.copy(name = bank, balance = Money(-98_76_543_21)) else a }
        val entries = runBlocking { base.money.recent(20).first() }.mapIndexed { i, e ->
            when (i) { 0 -> e.copy(counterparty = "Shree Ganesh Provision and General Stores", amount = Money(1_23_456_78), incoming = false); 1 -> e.copy(amount = Money(98_76_543_21)); else -> e }
        }
        return base.with(accounts = accounts, entries = entries)
    }

    private fun page(spec: DesignSpec, name: String, hide: Boolean = false) {
        show(spec, tab = 2) { MoneyScreen(crowded(hide), money, contentPadding = bars) }
        await("Shree Ganesh", true)
        rule.waitForIdle()
        shoot("room_$name")
        if (hide) return
        val ends = listOf("1,23,456.78", "98,76,543.21").flatMap(::ends)
        assertTrue("not one edge: $ends", ends.max() - ends.min() < 2f)
    }

    /** Where the figures with [part] end, after a look that each is whole. */
    private fun ends(part: String): List<Float> {
        val nodes = rule.onAllNodes(hasText(part, substring = true), useUnmergedTree = true).fetchSemanticsNodes()
        return nodes.mapNotNull { node ->
            val results = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
            val layout = results.firstOrNull() ?: return@mapNotNull null
            assertTrue("\"${layout.layoutInput.text}\" is cut", !layout.isLineEllipsized(0) && layout.getLineRight(0) <= layout.size.width + 2)
            assertEquals("\"${layout.layoutInput.text}\" is not all on the screen", node.size.width.toFloat(), node.boundsInRoot.width, 1f)
            node.positionInRoot.x + node.size.width
        }.also { assertTrue("$part is not there", it.isNotEmpty()) }
    }

    @Test @Config(qualifiers = TALL) fun english() = page(Light, "en")
    @Test @Config(qualifiers = TALL) fun englishDark() = page(Dark, "en_dark")
    @Test @Config(qualifiers = TALL) fun english130() = page(Light.copy(textScale = 1.3f), "en_130")
    @Test @Config(qualifiers = TALLER) fun english200() = page(Big, "en_200")
    @Test @Config(qualifiers = TALLER) fun english200Dark() = page(Big.copy(mode = Dark.mode), "en_200_dark")
    @Test @Config(qualifiers = TALL) fun hiddenAmounts() = page(Light, "en_hidden", hide = true)
    @Test @Config(qualifiers = "hi-rIN-w390dp-h1300dp-xhdpi") fun hindi() = page(Light, "hi")
    @Test @Config(qualifiers = "hi-rIN-w390dp-h2400dp-xhdpi") fun hindi200() = page(Big, "hi_200")
    @Test @Config(qualifiers = "ta-rIN-w390dp-h1300dp-xhdpi") fun tamil() = page(Light, "ta")
    @Test @Config(qualifiers = "ta-rIN-w390dp-h2400dp-xhdpi") fun tamil200() = page(Big, "ta_200")
}

private const val TALL = "en-rIN-w390dp-h1300dp-xhdpi"
private const val TALLER = "en-rIN-w390dp-h2400dp-xhdpi"
