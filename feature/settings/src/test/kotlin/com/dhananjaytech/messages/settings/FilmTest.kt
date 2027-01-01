package com.dhananjaytech.messages.settings

import com.dhananjaytech.messages.model.settings.LockSettings
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.design.phone.LocalOwnerCheck
import com.dhananjaytech.messages.design.component.SettingRow
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.height
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.Playfulness
import com.dhananjaytech.messages.model.BlockKind
import com.dhananjaytech.messages.model.BlockRule
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Moving parts as film strips, `film_*.png`: Calm, Normal and Playful from top to bottom, time from left to right. */
internal class FilmTest : Stage() {
    private val folder = "build/outputs/roborazzi"

    /** The assertions need the pixels even in a plain unit test run. */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun frame(name: String): Bitmap {
        val file = File("$folder/film_frame_$name.png")
        file.delete()
        rule.onNodeWithTag("stage").captureRoboImage(file.path, RoborazziOptions(taskType = RoborazziTaskType.Record))
        return checkNotNull(BitmapFactory.decodeFile(file.path)).also { file.delete() }
    }

    /** The upper rule is a new block, the lower one a new "always allow". */
    @Test fun gateCloses() {
        var level by mutableStateOf(Playfulness.Calm)
        var seen by mutableStateOf(false)
        var shut = 0
        rule.mainClock.autoAdvance = false
        rule.setContent {
            key(level) {
                AppTheme(Look.LIGHT.spec.copy(playfulness = level)) {
                    Box(Modifier.testTag("stage").width(320.dp).background(AppTheme.colors.background).padding(10.dp)) {
                        AppCard {
                            Column {
                                RuleRow(BlockRule("a", BlockKind.WORD, "lottery", false), true, seen, { shut++ }) {}
                                RuleRow(BlockRule("b", BlockKind.NUMBER, "98765 43210", true), true, seen, { error("an allowed rule has no gate") }) {}
                            }
                        }
                    }
                }
            }
        }
        val times = listOf(0, 48, 96, 160, 320)
        val strips = Playfulness.entries.map { each ->
            seen = false
            level = each
            repeat(4) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }
            seen = true
            var now = 0
            times.map { time ->
                while (now + 8 < time) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle(); now += 16 }
                frame("gate")
            }
        }
        val first = strips.first().first()
        val sheet = Bitmap.createBitmap((first.width + 8) * times.size, (first.height + 8) * strips.size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet).apply { drawColor(0xFF8A8D9A.toInt()) }
        strips.forEachIndexed { y, frames -> frames.forEachIndexed { x, frame -> canvas.drawBitmap(frame, x * (first.width + 8f), y * (first.height + 8f), null) } }
        File("$folder/film_block_rule.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }

        strips.forEach { assertFalse("nothing moves", it.first().sameAs(it.last())) }
        assertTrue("the levels end differently", strips.map { it.last() }.zipWithNext().all { (a, b) -> a.sameAs(b) })
        assertEquals("each gate closes once", Playfulness.entries.size, shut)
    }

    /**
     * One strip of a single part, time from left to right, in the level Normal. The first picture is before the
     * movement, the last one after it.
     */
    private fun film(name: String, times: List<Int>, height: Int, begin: () -> Unit = {}, content: @Composable () -> Unit) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            AppTheme(Look.LIGHT.spec) {
                CompositionLocalProvider(LocalOwnerCheck provides SaidYes(passes = false)) {
                    Box(Modifier.testTag("stage").width(320.dp).height(height.dp).background(AppTheme.colors.background)) { content() }
                }
            }
        }
        begin()
        var now = 0
        val frames = times.map { time ->
            while (now + 8 < time) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle(); now += 16 }
            frame(name)
        }
        val first = frames.first()
        val sheet = Bitmap.createBitmap((first.width + 8) * frames.size, first.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet).apply { drawColor(0xFF8A8D9A.toInt()) }
        frames.forEachIndexed { x, frame -> canvas.drawBitmap(frame, x * (first.width + 8f), 0f, null) }
        File("$folder/film_$name.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("nothing moves", frames.zipWithNext().any { (a, b) -> !a.sameAs(b) })
    }

    @Test fun homeRisesAndEachIconMovesOnce() {
        val g = graph()
        film("home", listOf(16, 96, 240, 400, 560, 1200), 620) { SettingsScreen(g, nav) }
    }

    @Test fun ticksComeOneAfterTheOther() {
        val g = graph().also { it.system.current.value = it.system.state.value.copy(batteryUnrestricted = true) }
        film("health", listOf(48, 160, 320, 480, 640, 1200), 620) { HealthScreen(g, {}) }
    }

    @Test fun backupButtonBecomesItsProgressAndATick() {
        var phase by mutableStateOf(JobPhase.READY)
        var done by mutableStateOf(0)
        film("backup_button", listOf(0, 64, 160, 400, 640), 64, begin = { phase = JobPhase.RUNNING; done = 60 }) {
            JobButton("Back up now", "Backing up", "Backed up", phase, done, 100, true, {}, {}, Modifier.padding(10.dp))
        }
    }

    @Test fun backupEndsInADrawnTick() {
        var phase by mutableStateOf(JobPhase.RUNNING)
        film("backup_done", listOf(0, 64, 128, 240, 400, 800), 64, begin = { phase = JobPhase.DONE }) {
            JobButton("Back up now", "Backing up", "Backed up", phase, 100, 100, true, {}, {}, Modifier.padding(10.dp))
        }
    }

    @Test fun newSwipeIsPlayedOnce() {
        val swipes = AppSettings().swipes
        var chosen by mutableStateOf<Chosen?>(null)
        film("swipe", listOf(0, 280, 400, 560, 900, 1200), 64, begin = { chosen = Chosen(right = true) }) {
            TryRow(swipes, chosen) { Box(Modifier.background(AppTheme.colors.surface)) { SettingRow("Asha") } }
        }
    }

    @Test fun padlockShakesAfterANo() {
        val g = graph(AppSettings(startDone = true, lock = LockSettings(scope = LockScope.WHOLE_APP)))
        g.lock.lockNow()
        film("padlock", listOf(0, 48, 96, 160, 240, 480), 240) { UnlockScreen(g) }
    }
}
