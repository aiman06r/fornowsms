package com.dhananjaytech.messages.testing

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Every picture is 412 x 915 dp, a common large phone. */
const val PHONE = "w412dp-h915dp-port-xxhdpi"

/** Where the PNG files go, inside the module that runs the test. */
const val SHOTS_DIR = "build/outputs/roborazzi"

/**
 * Base class of every screenshot test. It runs on the computer, without an emulator.
 *
 *     class InboxShots : ScreenshotTest() {
 *         @Test fun inbox() = shot("inbox") { InboxScreen(FakeAppGraph(), nav) }
 *     }
 *
 * PNG files are written only by `recordRoborazziDebug`. A plain `testDebugUnitTest` still draws each screen,
 * so a crash in a screen fails the tests.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = PHONE)
abstract class ScreenshotTest {

    /** [night] sets the phone to dark mode; [fontScale] 2f is the phone's largest text size. Wrap [content] in the app theme. */
    protected fun shot(name: String, night: Boolean = false, fontScale: Float = 1f, content: @Composable () -> Unit) {
        RuntimeEnvironment.setQualifiers(if (night) "+night" else "+notnight")
        RuntimeEnvironment.setFontScale(fontScale)
        captureRoboImage(filePath = "$SHOTS_DIR/$name.png") {
            Box(Modifier.fillMaxSize()) { content() }
        }
    }
}
