package com.dhananjaytech.messages.plan

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.ChangeHighlights
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.design.theme.MotionLevel
import com.dhananjaytech.messages.design.theme.Playfulness
import com.dhananjaytech.messages.plan.edit.AlertChip
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Idea B7 of docs/build/MOTION_IDEAS.md as a film strip: a row each for Calm, Normal, Playful, Reduced and "no highlights", time from left to right. */
class FilmTest : Stage() {
    private val folder = "build/outputs/roborazzi"
    private val times = listOf(0, 64, 128, 208, 320)

    @Test fun billAlertCountsBack() {
        val specs = Playfulness.entries.map { Moving.copy(playfulness = it) } + Light.copy(motion = MotionLevel.Reduced) + Moving.copy(highlights = ChangeHighlights.None)
        var spec by mutableStateOf<DesignSpec>(specs.first())
        var on by mutableStateOf(false)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            key(spec) {
                AppTheme(spec) {
                    val colors = AppTheme.colors
                    Box(Modifier.size(170.dp, 60.dp).testTag("stage").drawBehind { drawRect(colors.card) }, Alignment.Center) { AlertChip(7, on, {}) }
                }
            }
        }
        val rows = specs.map { each ->
            on = false
            spec = each
            repeat(6) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }
            on = true
            var now = 0
            times.map { time ->
                while (now + 8 < time) {
                    rule.mainClock.advanceTimeByFrame()
                    rule.waitForIdle()
                    now += 16
                }
                val file = File("$folder/film_frame.png")
                rule.onNodeWithTag("stage").captureRoboImage(file.path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
                BitmapFactory.decodeFile(file.path).also { file.delete() }
            }
        }
        val first = rows.first().first()
        val sheet = Bitmap.createBitmap((first.width + 8) * times.size, (first.height + 8) * rows.size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet).apply { drawColor(0xFF8A8D9A.toInt()) }
        rows.forEachIndexed { y, frames -> frames.forEachIndexed { x, frame -> canvas.drawBitmap(frame, x * (first.width + 8f), y * (first.height + 8f), null) } }
        File("$folder/film_alert.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }

        val (calm, normal, playful, reduced, none) = rows
        assertTrue("the levels end differently", calm.last().sameAs(normal.last()) && normal.last().sameAs(playful.last()))
        assertFalse("the dots do not count", normal[2].sameAs(normal.last()))
        assertTrue("without highlights there are no dots", none.last().sameAs(reduced.last()))
        assertFalse("Reduced has no dots", reduced.last().sameAs(normal.last()))
    }
}
