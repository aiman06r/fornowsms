package com.dhananjaytech.messages.design

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.DateSheet
import com.dhananjaytech.messages.design.component.Page
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.TimeSheet
import com.dhananjaytech.messages.design.component.WhenSheet
import com.dhananjaytech.messages.design.component.cueLine
import com.dhananjaytech.messages.design.component.nextMinute
import com.dhananjaytech.messages.design.component.quickTimes
import com.dhananjaytech.messages.design.component.typedNumber
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.design.theme.MotionLevel
import com.dhananjaytech.messages.design.theme.Playfulness
import com.dhananjaytech.messages.design.theme.ThemeMode
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "en-rIN-w392dp-h850dp-xhdpi")
class WhenSheetTest {
    @get:Rule val rule = createComposeRule()

    private val light = DesignSpec(mode = ThemeMode.Light)
    private val dark = DesignSpec(mode = ThemeMode.Dark)
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(day: Int, hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 12, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

    private var now by mutableStateOf(at(25, 9, 41))
    private var open by mutableStateOf(true)
    private var picked: Long? = null

    @Composable
    private fun Sheet(spec: DesignSpec, use24Hour: Boolean = false) = AppTheme(spec) {
        Page { Column(Modifier.padding(13.dp)) { AppCard { SettingRow("Behind") } } }
        if (open) WhenSheet("Send later", at(26, 18), { now }, { "Send $it" }, { picked = it }, { open = false }, zone, use24Hour)
    }

    private fun shoot(name: String) {
        rule.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test fun light() { rule.setContent { Sheet(light) }; shoot("when_light") }
    @Test fun dark() { rule.setContent { Sheet(dark, use24Hour = true) }; shoot("when_dark") }
    @Test @Config(qualifiers = "en-rIN-w320dp-h640dp-xhdpi") fun small() { rule.setContent { Sheet(light) }; shoot("when_small"); rule.onNodeWithText("Send tomorrow, 6:00 PM").assertIsDisplayed() }
    @Test fun big() { rule.setContent { Sheet(light.copy(textScale = 2f)) }; shoot("when_big") }
    @Test fun bigTime() { rule.setContent { AppTheme(dark.copy(textScale = 2f)) { Page { }; TimeSheet("Time", LocalTime.of(9, 5), {}, {}, use24Hour = false) } }; shoot("when_time_big") }

    @Test fun `a day, a typed minute and a step`() {
        rule.setContent { Sheet(light) }
        rule.onNodeWithContentDescription("Next month").performClick()
        rule.onNodeWithContentDescription("Previous month").performClick()
        rule.onNodeWithContentDescription("Monday, 28 December 2026", substring = true).performClick()
        rule.onNodeWithContentDescription("Minute").performTextInput("4")
        rule.onNodeWithContentDescription("Minute").performTextInput("7")
        rule.onNodeWithContentDescription("Hour up").performClick()
        rule.waitForIdle()
        assertNull(picked)
        rule.onNodeWithText("Send Mon", substring = true).performClick()
        rule.waitForIdle()
        assertEquals(at(28, 19, 47), picked)
        assertEquals(false, open)
    }

    @Test fun `a time that has passed cannot be chosen`() {
        rule.setContent { Sheet(light) }
        rule.onNodeWithContentDescription("Thursday, 24 December 2026", substring = true).assertIsNotEnabled()
        rule.onNodeWithText("Today, 6:00 PM").performClick()
        rule.onNodeWithContentDescription("Friday, 25 December 2026", substring = true).assertIsSelected()
        // The sheet stayed open until after that time.
        now = at(25, 18, 1)
        rule.onNodeWithText("Send today, 6:00 PM").performClick()
        rule.waitForIdle()
        assertNull(picked)
        rule.onNodeWithText("Pick a later time").assertIsNotEnabled()
    }

    @Test fun `a swipe turns the month and any day can be chosen without a limit`() {
        var date: LocalDate? = null
        val today = LocalDate.of(2026, 12, 25)
        rule.setContent { AppTheme(light) { DateSheet("Date", today, today, { date = it }, {}) } }
        rule.onNodeWithContentDescription("Friday, 25 December 2026", substring = true).performTouchInput { swipeLeft(startX = centerX, endX = centerX - 400f) }
        rule.waitForIdle()
        rule.onNodeWithText("January 2027").assertIsDisplayed()
        repeat(2) { rule.onNodeWithContentDescription("Previous month").performClick(); rule.waitForIdle() }
        rule.onNodeWithContentDescription("Sunday, 1 November 2026", substring = true).performClick()
        rule.onNodeWithText("Done").performClick()
        rule.waitForIdle()
        assertEquals(LocalDate.of(2026, 11, 1), date)
    }

    @Test fun `a day that begins the button has a capital letter`() {
        rule.setContent { AppTheme(light) { WhenSheet("Change time", at(26, 18), { now }, { it }, {}, {}, zone, false) } }
        rule.onAllNodesWithText("Tomorrow, 6:00 PM").assertCountEquals(2) // The quick choice and the button.
    }

    /** "Today, 9:00 PM" changes the day and the hour: a line under both, then nothing. */
    private fun shortcut(level: Playfulness) {
        rule.setContent { Sheet(light.copy(playfulness = level)) }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText("Today, 9:00 PM").performClick()
        var now = 0
        val frames = listOf(0, 48, 80, 112, 192, 600, 1300).map { time ->
            while (now + 8 < time) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle(); now += 16 }
            val file = java.io.File("build/outputs/roborazzi/film_frame.png")
            frame(file) { captureScreenRoboImage(file.path, it) }.let { android.graphics.Bitmap.createBitmap(it, 0, 860, it.width, it.height - 860) }
        }
        val sheet = android.graphics.Bitmap.createBitmap((frames[0].width + 8) * frames.size, frames[0].height, android.graphics.Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(sheet).run { drawColor(0xFF8A8D9A.toInt()); frames.forEachIndexed { i, frame -> drawBitmap(frame, i * (frame.width + 8f), 0f, null) } }
        java.io.File("build/outputs/roborazzi/film_later_${level.name.lowercase()}.png").outputStream().use { sheet.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun shortcutNormal() = shortcut(Playfulness.Normal)
    @Test fun shortcutCalm() = shortcut(Playfulness.Calm)

    @Test fun `the line under day and hour`() {
        assertEquals(listOf(0f, 6f, 10f, 8f, 8f, 0f), listOf(0f, 54f, 108f, 180f, 1000f, 1220f).map { cueLine(it, day = true, lively = true) })
        assertEquals(listOf(0f, 2f, 8f, 8f, 8f, 0f), listOf(0f, 54f, 108f, 180f, 1000f, 1220f).map { cueLine(it, day = false, lively = true) })
    }

    @Test fun `numbers and quick times`() {
        assertEquals(47, typedNumber("0447", 0..59))
        assertEquals(9, typedNumber("479", 0..59))
        assertNull(typedNumber("", 0..59))
        assertNull(typedNumber("90", 1..12))
        assertEquals(12, typedNumber("12", 1..12))
        assertEquals(listOf(45, 40, 0, 55, 45), listOf(nextMinute(41, 1), nextMinute(41, -1), nextMinute(55, 1), nextMinute(0, -1), nextMinute(50, -1)))
        assertEquals(listOf(at(25, 18), at(25, 21), at(26, 9), at(26, 18)), quickTimes(at(25, 9), zone))
        assertEquals(listOf(at(26, 9), at(26, 18), at(28, 9)), quickTimes(at(25, 21), zone))
    }

    /** The leaving sheet once stood still under a second finger, and onDismiss never came. */
    @Test fun `a finger cannot hold a sheet that is leaving`() {
        rule.setContent { AppTheme(light.copy(motion = MotionLevel.Full)) { if (open) AppSheet({ open = false }, title = "Filter") { closer -> SettingRow("Row"); SettingRow("Done", onClick = { closer.close { } }) } } }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText("Done").performClick()
        repeat(3) { rule.mainClock.advanceTimeByFrame() }
        rule.onNodeWithText("Filter").performTouchInput { down(center); repeat(4) { moveBy(Offset(0f, 12f * density)) } }
        rule.mainClock.advanceTimeBy(2_000)
        assertEquals(false, open)
    }
}
