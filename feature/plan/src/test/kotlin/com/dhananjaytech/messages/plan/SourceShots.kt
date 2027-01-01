package com.dhananjaytech.messages.plan

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.dhananjaytech.messages.design.theme.DesignSpec
import org.junit.Test

/** Pictures of a reminder that the app made from an SMS. */
class SourceShots : Stage() {
    private fun sheet(name: String, spec: DesignSpec) {
        val graph = graph().withSource(wrongBill, listOf(voucher))
        show(spec, "Sample Mart", tab = 1) { RemindersScreen(graph, reminders, contentPadding = bars) }
        rule.onNodeWithText("Sample Mart").performClick()
        await("Save")
        shoot(name)
    }

    private fun page(name: String, spec: DesignSpec) {
        val graph = graph().withSource(wrongBill, listOf(voucher))
        show(spec, "Save") { ReminderEditScreen(graph, {}, reminderId = wrongBill.id) }
        shoot(name)
    }

    @Test fun sheetLight() = sheet("source_sheet_light", Light)
    @Test fun sheetDark() = sheet("source_sheet_dark", Dark)
    @Test fun pageLight() = page("source_page_light", Light)
    @Test fun pageDark() = page("source_page_dark", Dark)
}
