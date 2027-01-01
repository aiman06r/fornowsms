package com.dhananjaytech.messages.look

import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.look.preview.Arrive
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** A new sample is on the screen from its first frame, also when samples follow each other quickly. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w200dp-h200dp-xhdpi")
class ArriveTest {
    @get:Rule val rule = createComposeRule()

    private fun light(): Int {
        val file = File("build/outputs/roborazzi/arrive.png").apply { delete() }
        rule.onRoot().captureRoboImage(file.path, RoborazziOptions(taskType = RoborazziTaskType.Record))
        return BitmapFactory.decodeFile(file.path).getPixel(300, 200) and 0xFF
    }

    @Test fun theSampleNeverGoesBlank() {
        var sample by mutableIntStateOf(0)
        rule.setContent {
            AppTheme(DesignSpec()) {
                Box(Modifier.fillMaxSize().background(Color.Black)) { Arrive(sample) { Box(Modifier.fillMaxSize().background(Color.White)) } }
            }
        }
        rule.waitForIdle()
        assertTrue(light() == 255)
        rule.mainClock.autoAdvance = false
        val seen = mutableListOf<Int>()
        repeat(12) { step ->
            if (step == 0 || step == 5) sample++
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            seen += light()
        }
        assertTrue("$seen", seen.min() >= 85)
        // A change is composed one frame after it was set.
        assertTrue("the first frame is the start already: $seen", seen[1] < 200)
        assertTrue("a second sample goes on from the pose of the first: $seen", seen[6] >= seen[5] - 2)
    }
}
