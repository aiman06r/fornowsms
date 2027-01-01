package com.dhananjaytech.messages.design

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.component.*
import com.dhananjaytech.messages.design.glass.*
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.design.theme.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** No word is cut or broken at any mix of the phone's text size, the app's own and the screen's density. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "en-rIN-w411dp-h9000dp-420dpi")
class WordsTest {
    @get:Rule val rule = createComposeRule()

    private data class Look(val density: Float, val phone: Float, val app: Float)

    private val looks = listOf(2.625f, 3.5f).flatMap { d -> listOf(1f, 1.15f, 1.3f, 2f).flatMap { p -> listOf(0.85f, 0.9f, 1f, 1.1f, 1.15f, 1.3f, 1.4f, 1.5f).map { Look(d, p, it) } } }

    private fun layouts(text: String): List<TextLayoutResult> = rule.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().map { node ->
        mutableListOf<TextLayoutResult>().also { node.config[SemanticsActions.GetTextLayoutResult].action!!(it) }.single()
    }

    /** Draws [content] in every look and calls [check]. It stops at the look of the emulator's fault: 130% on the phone, 115% in the app. */
    private fun everyLook(content: @Composable () -> Unit, check: (Look) -> Unit) {
        var look by mutableStateOf(looks[0])
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(look.density, look.phone)) {
                AppTheme(DesignSpec(mode = ThemeMode.Light, textScale = look.app)) { key(look) { Column(Modifier.width(379.dp)) { content() } } }
            }
        }
        for (now in looks + Look(2.625f, 1.3f, 1.15f)) {
            rule.runOnIdle { look = now }
            rule.waitForIdle()
            check(now)
        }
    }

    @Test fun `the word on the stub stays whole`() {
        val names = listOf(
            "Groceries", "Shopping", "Electricity", "Entertainment", "Subscriptions", "SIP/Investment", "Gifts & Rewards", "Personal care", "Restaurants", "Transfer", "Medicine",
            "इलेक्ट्रॉनिक्स", "सब्सक्रिप्शन", "एंटरटेनमेंट", "किराने का सामान", "उपहार और पुरस्कार",
        )
        val wrong = mutableListOf<String>()
        everyLook({ names.forEach { DetailHeader("₹27,602.50", "DMart", CategoryIcon.Groceries.color, HeaderStub("Dec 25", "5:52 PM", CategoryIcon.Groceries.ref, it, onClick = {})) } }) { now ->
            for (name in names) {
                val layout = layouts(name).single()
                val lines = (0 until layout.lineCount).map { name.substring(layout.getLineStart(it), layout.getLineEnd(it)).trim() }
                val size = with(layout.layoutInput.density) { layout.layoutInput.style.fontSize.toPx() / density }
                if (lines.flatMap { it.split(' ') } != name.split(' ') || layout.isLineEllipsized(layout.lineCount - 1)) wrong += "$now $lines $size dp in ${layout.layoutInput.constraints.maxWidth} px"
                if (size < minOf(10.95f, 10.95f * now.app * now.phone)) wrong += "$now $name is only $size dp"
            }
        }
        assertEquals(emptyList<String>(), wrong)
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/words_stub.png")
    }

    @Test fun `tabs, actions, SIM names and the title are not cut`() {
        val tabs = listOf("Messages", "Reminders", "Money", "Settings").mapIndexed { i, it -> BarItem("$i", LineIcons.Star, it, 0) }
        val hindi = listOf("मैसेज", "रिमाइंडर", "पैसे", "सेटिंग").mapIndexed { i, it -> BarItem("$i", LineIcons.Star, it, 0) }
        val actions = listOf("Star", "Copy text", "Move", "Remind me", "Delete").map { BarAction(LineIcons.Star, it) {} }
        val wrong = mutableListOf<String>()
        everyLook({
            HomeHeader("Inbox", { SimSwitch("All", listOf(SimStyle("Airtel", Color.Red), SimStyle("Jio", Color.Blue)), 0, {}) }, null)
            for ((items, picks) in listOf(tabs to null, hindi to null, tabs to actions)) CompositionLocalProvider(LocalDock provides remember { DockState() }) {
                DockContent(actions = picks)
                BottomDock(items, 0, {}, DockButton(LineIcons.Pencil, "New") {})
            }
        }) { now ->
            for (name in listOf("Inbox", "All") + (tabs + hindi).map { it.label } + actions.map { it.label }) layouts(name).forEach {
                if (it.lineCount > 1 || it.isLineEllipsized(0) || it.getLineRight(0) - it.getLineLeft(0) > it.size.width + 0.5f) wrong += "$now $name ${it.size}"
            }
        }
        assertEquals(emptyList<String>(), wrong)
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/words_bar.png")
    }
}
