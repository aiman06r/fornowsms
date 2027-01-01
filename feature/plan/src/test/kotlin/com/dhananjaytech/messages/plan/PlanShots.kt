package com.dhananjaytech.messages.plan

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.fake.FakeData
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.LockScope
import org.junit.Test
import org.robolectric.annotation.Config

private const val TALL = "en-rIN-w390dp-h1500dp-xhdpi"

/** Pictures of every page. Open them after a change: feature/plan/build/outputs/roborazzi. */
class PlanShots : Stage() {
    private fun reminders(name: String, spec: DesignSpec) {
        val graph = graph()
        show(spec, "Desk lamp", tab = 1) { RemindersScreen(graph, reminders, contentPadding = bars) }
        shoot(name)
    }

    private fun money(name: String, spec: DesignSpec, settings: AppSettings = AppSettings(startDone = true)) {
        val graph = graph(settings)
        show(spec, "HDFC Bank", tab = 2) { MoneyScreen(graph, money, contentPadding = bars) }
        shoot(name)
    }

    @Test @Config(qualifiers = "hi-rIN-w390dp-h1500dp-xhdpi") fun remindersHindi() = reminders("reminders_hindi", Light)
    @Test fun remindersLight() = reminders("reminders_light", Light)
    @Test @Config(qualifiers = TALL) fun remindersTall() = reminders("reminders_tall", Light)
    @Test @Config(qualifiers = TALL) fun remindersDark() = reminders("reminders_dark", Dark)
    @Test fun remindersBlack() = reminders("reminders_black", Black)
    @Test @Config(qualifiers = TALL) fun remindersBig() = reminders("reminders_big", Big)
    @Test @Config(qualifiers = "en-rIN-w320dp-h640dp-xhdpi") fun remindersNarrow() = reminders("reminders_narrow", Light)
    @Test @Config(qualifiers = "en-rIN-w844dp-h390dp-land-xhdpi") fun remindersLow() = reminders("reminders_landscape", Light)

    private fun empty(name: String, spec: DesignSpec) {
        val g = graph().with(open = emptyList(), done = emptyList())
        val add = rule.activity.getString(R.string.plan_add_reminder)
        show(spec, add, tab = 1) { RemindersScreen(g, reminders, contentPadding = bars) }
        shoot("empty_$name")
        rule.onNodeWithText(add).performClick()
        await(rule.activity.getString(com.dhananjaytech.messages.design.R.string.common_save))
    }

    @Test fun emptyLight() = empty("light", Light)
    @Test fun emptyDark() = empty("dark", Dark)
    @Test fun emptyBig() = empty("big", Big)
    @Test @Config(qualifiers = "hi-rIN-w390dp-h844dp-xhdpi") fun emptyHindi() = empty("hindi", Light)

    private fun done(name: String, spec: DesignSpec) {
        val graph = graph()
        val done = rule.activity.getString(R.string.plan_done_count, 1)
        show(spec, done, tab = 1) { RemindersScreen(graph, reminders, contentPadding = bars) }
        rule.onNodeWithText(done).performClick()
        await(rule.activity.getString(com.dhananjaytech.messages.design.R.string.common_undo))
        shoot(name)
    }

    @Test fun remindersDone() {
        done("reminders_done", Light)
        await("Paid 23 Dec")
    }
    @Test fun doneDark() = done("done_dark", Dark)
    @Test fun doneBig() = done("done_big", Big)
    @Test @Config(qualifiers = "hi-rIN-w390dp-h844dp-xhdpi") fun doneHindi() = done("done_hindi", Light)

    private fun sheet(name: String, spec: DesignSpec, tap: String) {
        val graph = graph()
        show(spec, "Desk lamp", tab = 1) { RemindersScreen(graph, reminders, contentPadding = bars) }
        if (tap == "Desk lamp") openLamp() else rule.onNode(hasContentDescription(tap) or hasText(tap)).performClick()
        await("Save")
        shoot(name)
    }

    @Test fun editSheet() = sheet("edit_light", Light, "Desk lamp")
    @Test @Config(qualifiers = TALL) fun editBill() = sheet("edit_bill", Light, "Tata Power")
    @Test @Config(qualifiers = TALL) fun editBillDark() = sheet("edit_dark", Dark, "Tata Power")
    @Test @Config(qualifiers = TALL) fun editBig() = sheet("edit_big", Big, "New reminder")
    @Test fun newReminder() = sheet("edit_new", Light, "New reminder")

    @Test fun editPage() {
        val graph = graph()
        show(Light, "Save") { ReminderEditScreen(graph, {}, fromMessage = message("m2")) }
        shoot("edit_page")
    }

    @Test fun calendar() {
        sheet("edit_light", Light, "Desk lamp")
        rule.onNodeWithText("Fri, 25 Dec").performClick()
        await("December 2026")
        shoot("edit_calendar")
    }

    @Test fun clock() {
        sheet("edit_light", Light, "Desk lamp")
        rule.onNodeWithText("7:00", substring = true).performClick()
        await("Done")
        shoot("edit_time")
    }

    @Test @Config(qualifiers = TALL) fun moneyLight() = money("money_light", Light)
    @Test @Config(qualifiers = TALL) fun moneyDark() = money("money_dark", Dark)
    @Test fun moneyBlack() = money("money_black", Black)
    @Test @Config(qualifiers = "en-rIN-w390dp-h2400dp-xhdpi") fun moneyBig() = money("money_big", Big)
    @Test @Config(qualifiers = "en-rIN-w320dp-h640dp-xhdpi") fun moneyNarrow() = money("money_narrow", Light)
    @Test @Config(qualifiers = "en-rIN-w844dp-h390dp-land-xhdpi") fun moneyLow() = money("money_landscape", Light)
    @Test fun moneyHidden() = AppSettings(startDone = true).let { money("money_hidden", Light, it.copy(money = it.money.copy(hideAmounts = true))) }

    @Test fun moneyLocked() {
        val graph = graph(AppSettings(startDone = true).let { it.copy(lock = it.lock.copy(scope = LockScope.MONEY)) })
        graph.lock.lockNow()
        show(Dark, "Unlock Money", tab = 2) { MoneyScreen(graph, money, contentPadding = bars) }
        shoot("money_locked")
    }

    @Test fun fix() {
        val graph = graph()
        show(Light, "Fix", tab = 2) { MoneyScreen(graph, money, contentPadding = bars) }
        rule.onNodeWithText("Fix").performClick()
        await("Direction")
        shoot("fix")
    }

    @Test fun category() {
        val graph = graph()
        show(Light, "HDFC Bank", tab = 2) { MoneyScreen(graph, money, contentPadding = bars) }
        rule.onNodeWithContentDescription("Change category of DMart, now Groceries").performClick()
        await("Always for DMart")
        shoot("category")
    }

    @Test fun account() {
        val graph = graph()
        show(Light, "DMart") { AccountScreen(graph, FakeData.accounts.first().id, {}, {}) }
        shoot("account")
    }

    @Test fun notRecognised() {
        val graph = graph()
        show(Light, "Fix") { NotRecognisedScreen(graph, {}, {}) }
        shoot("not_recognised")
    }
}
