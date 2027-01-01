package com.dhananjaytech.messages.look

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.toSpec
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Sim
import com.dhananjaytech.messages.model.SimRepository
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.LookSettings
import com.dhananjaytech.messages.model.settings.MotionLevel
import com.dhananjaytech.messages.model.settings.MotionSettings
import com.dhananjaytech.messages.model.settings.ThemeMode
import com.dhananjaytech.messages.testing.PHONE
import com.dhananjaytech.messages.testing.SHOTS_DIR
import com.dhananjaytech.messages.testing.assertSizes
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The same app with another number of SIMs. */
internal class WithSims(graph: FakeAppGraph, count: Int) : AppGraph by graph {
    override val sims: SimRepository = object : SimRepository by graph.sims {
        override val sims: StateFlow<List<Sim>> = MutableStateFlow(graph.sims.sims.value.take(count))
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = PHONE)
internal abstract class Stage {
    @get:Rule val rule = createComposeRule()

    protected val still = LookSettings(mode = ThemeMode.LIGHT, motion = MotionSettings(MotionLevel.OFF))

    protected fun graph(look: LookSettings = still, change: (AppSettings) -> AppSettings = { it }) =
        FakeAppGraph(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), settings = change(AppSettings(look = look, startDone = true)))

    /** As `:app` does it: the page around the preview follows the settings too. */
    protected fun show(graph: AppGraph, content: @Composable () -> Unit) {
        rule.setContent { App(graph, content) }
        rule.waitForIdle()
    }

    @Composable
    protected fun App(graph: AppGraph, content: @Composable () -> Unit) {
        val settings by graph.settings.settings.collectAsStateWithLifecycle()
        AppTheme(settings.look.toSpec(settings.screens.bottomBar.height)) { Box(Modifier.fillMaxSize()) { content() } }
    }

    /** The topmost window: the page, or the sheet or dialog over it. */
    protected fun shoot(name: String) {
        rule.waitForIdle()
        val windows = rule.onAllNodes(isRoot())
        windows[windows.fetchSemanticsNodes().lastIndex].captureRoboImage("$SHOTS_DIR/$name.png")
        // A bubble in the small phone is as high as in a real chat. The tab "Bubbles" leads to the same place.
        rule.assertSizes(except = setOf("\"Bubbles "))
    }

    protected val nav = LookNav({}, {}, {}, {}, {})
    protected val aai = ConversationId("t2")
    protected val AppGraph.now: AppSettings get() = settings.settings.value
}
