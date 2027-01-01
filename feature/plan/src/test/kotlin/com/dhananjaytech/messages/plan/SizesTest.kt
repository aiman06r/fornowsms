package com.dhananjaytech.messages.plan

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.fake.FakeData
import com.dhananjaytech.messages.testing.assertSizes
import org.junit.Test
import org.robolectric.annotation.Config

private const val TALL = "en-rIN-w390dp-h1700dp-xhdpi"
private val Larger = Light.copy(textScale = 1.3f)

/** No text under 11 sp and nothing to tap under 48 dp, on each page and with each sheet open. */
@Config(qualifiers = TALL)
class SizesTest : Stage() {
    private fun reminders(spec: DesignSpec = Light, picture: String? = null) {
        val graph = graph()
        show(spec, "Desk lamp", tab = 1) { RemindersScreen(graph, reminders, contentPadding = bars) }
        picture?.let { shoot(it) }
        rule.assertSizes()
    }

    private fun money(spec: DesignSpec = Light, picture: String? = null) {
        val graph = graph()
        show(spec, "DMart", tab = 2) { MoneyScreen(graph, money, contentPadding = bars) }
        picture?.let { shoot(it) }
        rule.assertSizes()
    }

    private fun tap(text: String, waitFor: String, picture: String? = null) {
        rule.onNode(hasText(text) or hasContentDescription(text)).performClick()
        await(waitFor)
        picture?.let { shoot(it) }
        rule.assertSizes()
    }

    @Test fun upcoming() = reminders()
    @Test fun upcomingLarger() = reminders(Larger, "reminders_130")
    @Test @Config(qualifiers = "en-rIN-w844dp-h390dp-land-xhdpi") fun upcomingOnItsSide() = reminders()
    @Test @Config(qualifiers = "en-rIN-w320dp-h1700dp-xhdpi") fun upcomingNarrow() = reminders()

    @Test fun done() {
        reminders()
        tap("Done 1", "Paid 23 Dec")
    }

    @Test fun edit() {
        reminders()
        openLamp()
        await("Save")
        rule.assertSizes()
        tap("Fri, 25 Dec", "December 2026")
    }

    @Test fun editLarger() {
        reminders(Larger)
        tap("New reminder", "Save", "edit_130")
    }

    @Test fun moneyPage() = money()
    @Test fun moneyLarger() = money(Larger, "money_130")
    @Test @Config(qualifiers = "en-rIN-w320dp-h1700dp-xhdpi") fun moneyNarrow() = money()

    @Test fun fixSheet() {
        money()
        tap("Fix", "Direction")
    }

    @Test fun categoryAndCorrectSheets() {
        money()
        tap("Change category of DMart, now Groceries", "Always for DMart")
        tap("Correct the details", "Direction")
    }

    @Test fun accountPage() {
        val graph = graph()
        show(Larger, "DMart") { AccountScreen(graph, FakeData.accounts.first().id, {}, {}) }
        shoot("account_130")
        rule.assertSizes()
    }

    @Test fun notRecognisedPage() {
        val graph = graph()
        show(Light, "Fix") { NotRecognisedScreen(graph, {}, {}) }
        rule.assertSizes()
    }
}
