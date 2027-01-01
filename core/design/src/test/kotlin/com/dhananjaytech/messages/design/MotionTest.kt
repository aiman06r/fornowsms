package com.dhananjaytech.messages.design

import android.graphics.Bitmap
import java.io.File
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.component.*
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.motion.AppMotion
import com.dhananjaytech.messages.design.motion.ColorWave
import com.dhananjaytech.messages.design.motion.FoldAway
import com.dhananjaytech.messages.design.motion.LocalMotion
import com.dhananjaytech.messages.design.motion.SharedScreen
import com.dhananjaytech.messages.design.motion.SharedStage
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.motion.colorWave
import com.dhananjaytech.messages.design.motion.openTravel
import com.dhananjaytech.messages.design.motion.rememberColorWave
import com.dhananjaytech.messages.design.motion.shared
import com.dhananjaytech.messages.design.theme.Accent
import com.dhananjaytech.messages.design.theme.AccentSwatch
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.design.theme.MotionLevel
import com.dhananjaytech.messages.design.theme.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w392dp-h600dp-xhdpi")
class MotionTest {
    @get:Rule val rule = createComposeRule()

    private val light = DesignSpec(mode = ThemeMode.Light)
    private val shots = HashMap<String, Bitmap>()
    private fun shoot(name: String) {
        val file = File("build/outputs/roborazzi/$name.png")
        shots[name] = frame(file) { rule.onRoot().captureRoboImage(file.path, it) }
    }
    private fun pixel(name: String, x: Int, y: Int) = shots.getValue(name).getPixel(x, y)
    private fun frames(count: Int) = repeat(count) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }

    @Test fun `levels and speed`() {
        val full = AppMotion(MotionLevel.Full, 2f)
        assertEquals(120, (full.tween<Float>(240) as TweenSpec).durationMillis)
        assertEquals(4 * 246.74f, (full.spring<Float>(Springs.Settle) as SpringSpec).stiffness, 0.1f)
        val reduced = AppMotion(MotionLevel.Reduced, 1f)
        assertTrue(reduced.spring<Float>(Springs.Settle) is SnapSpec && reduced.tween<Float>() is SnapSpec)
        assertEquals(100, (reduced.fade<Float>() as TweenSpec).durationMillis)
        val off = AppMotion(MotionLevel.Off, 1f)
        assertTrue(off.spring<Float>(Springs.Pop) is SnapSpec && off.tween<Float>() is SnapSpec && off.fade<Float>() is SnapSpec)
    }

    @Test fun `the phone's own setting wins`() {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        android.animation.ValueAnimator::class.java.getMethod("setDurationScale", Float::class.java).invoke(null, 0f)
        var off = false
        try {
            rule.setContent { AppTheme(light) { off = AppTheme.motion.off } }
            rule.waitForIdle()
        } finally {
            android.animation.ValueAnimator::class.java.getMethod("setDurationScale", Float::class.java).invoke(null, 1f)
        }
        assertTrue(off)
    }

    @Test fun `a new accent fades in without composing the page again and again`() {
        var spec by mutableStateOf(light)
        var composed = 0
        rule.setContent { AppTheme(spec) { SideEffect { composed++ }; Page { AppText("Hello") } } }
        rule.waitForIdle()
        composed = 0
        spec = light.copy(accent = Accent.Swatch(AccentSwatch.Rose))
        rule.waitForIdle()
        assertTrue("composed $composed times", composed <= 1)
    }

    @Test fun `a colour wave uncovers the new look`() {
        var spec by mutableStateOf(light)
        lateinit var wave: ColorWave
        lateinit var scope: CoroutineScope
        rule.setContent {
            AppTheme(spec.copy(motion = MotionLevel.Off)) { CompositionLocalProvider(LocalMotion provides AppMotion(MotionLevel.Full, 1f)) {
                wave = rememberColorWave()
                scope = rememberCoroutineScope()
                Page { Column(Modifier.colorWave(wave).padding(13.dp)) { CodeTicket(MyntraPay, "482 916", "HDFC Bank", {}); AppButton("Send", {}, Modifier.fillMaxWidth()) } }
            } }
        }
        rule.waitForIdle()
        shoot("wave_start") // the wave needs one drawn frame
        rule.mainClock.autoAdvance = false
        rule.runOnIdle { scope.launch { wave.paint(Offset(150f, 250f)) { spec = light.copy(accent = Accent.Swatch(AccentSwatch.Teal)) } } }
        frames(5)
        shoot("wave_middle")
        assertEquals("the old look is still outside the circle", pixel("wave_start", 700, 290), pixel("wave_middle", 700, 290))
        assertNotEquals("the new look is inside the circle", pixel("wave_start", 150, 290), pixel("wave_middle", 150, 290))
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertEquals(Accent.Swatch(AccentSwatch.Teal), spec.accent)
        shoot("wave_end")
        assertNotEquals(pixel("wave_start", 700, 290), pixel("wave_end", 700, 290))
    }

    @Test fun `a finished card folds away and comes back`() {
        var here by mutableStateOf(true)
        rule.setContent { AppTheme(light) { Page { Column(Modifier.padding(13.dp)) { FoldAway(here) { CodeTicket("Pay", "482 916", "HDFC Bank", {}) }; AppText("Below") } } } }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        here = false
        frames(6)
        shoot("fold_middle")
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        rule.onNodeWithText("Pay").assertDoesNotExist()
        here = true
        rule.waitForIdle()
        rule.onNodeWithText("Pay").assertExists()
    }

    @Test fun `an avatar travels from the row to the header`() {
        var open by mutableStateOf(false)
        rule.setContent {
            AppTheme(light) {
                val motion = AppTheme.motion
                Page {
                    SharedStage {
                        AnimatedContent(open, transitionSpec = { motion.openTravel() }, label = "screen") { detail ->
                            SharedScreen(this) {
                                if (detail) Column { PageHeader("Groceries", onBack = {}); Box(Modifier.fillMaxWidth(), Alignment.Center) { IconTile(CategoryIcon.Groceries.ref, Modifier.shared("icon"), size = 96.dp) } }
                                else Column(Modifier.padding(top = 300.dp)) { MessageRow("HDFC Bank", androidx.compose.ui.text.AnnotatedString("Paid"), "9:18", { IconTile(CategoryIcon.Groceries.ref, Modifier.shared("icon")) }, {}) }
                            }
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        open = true
        frames(6)
        shoot("shared_middle")
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        rule.onNodeWithText("HDFC Bank").assertDoesNotExist()
    }

    @Test fun `the compose button gets out of the way while reading`() {
        val list = LazyListState()
        var expanded = true
        rule.setContent {
            AppTheme(light) {
                val open by composeExpandsOn(list)
                expanded = open
                LazyColumn(Modifier.testTag("list"), list) { items(60) { Box(Modifier.fillMaxWidth().height(66.dp)) { AppText("Row $it") } } }
            }
        }
        rule.waitForIdle()
        assertTrue(expanded)
        rule.onNodeWithTag("list").performTouchInput { swipeUp() }
        rule.waitForIdle()
        assertFalse(expanded)
        rule.onNodeWithTag("list").performTouchInput { swipeDown(startY = centerY, endY = centerY + 200f) }
        rule.waitForIdle()
        assertTrue(expanded)
    }
}
