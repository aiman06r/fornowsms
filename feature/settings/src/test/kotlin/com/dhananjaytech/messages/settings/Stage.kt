package com.dhananjaytech.messages.settings

import com.dhananjaytech.messages.testing.assertSizes
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import com.dhananjaytech.messages.design.phone.LocalOwnerCheck
import com.dhananjaytech.messages.design.phone.OwnerCheck
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.theme.MotionLevel
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.design.theme.ThemeMode
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.SendRequest
import com.dhananjaytech.messages.model.settings.AppLanguage
import com.dhananjaytech.messages.model.settings.AppSettings
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

internal const val TALL = "w392dp-h1500dp-xhdpi"

internal enum class Look(val spec: DesignSpec) {
    LIGHT(DesignSpec(mode = ThemeMode.Light)),
    DARK(DesignSpec(mode = ThemeMode.Dark)),
    BLACK(DesignSpec(mode = ThemeMode.Black)),
    LARGER(DesignSpec(mode = ThemeMode.Light, textScale = 1.3f)),
    BIG(DesignSpec(mode = ThemeMode.Light, textScale = 2f)),
    STILL(DesignSpec(mode = ThemeMode.Light, motion = MotionLevel.Off)),
}

/** A phone that always answers its lock check with [passes]. */
internal class SaidYes(override val ready: Boolean = true, var passes: Boolean = true) : OwnerCheck {
    var asked = 0
    override fun ask(title: String, onResult: (Boolean) -> Unit) { asked++; onResult(passes) }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = TALL)
internal abstract class Stage {
    /**
     * Compose's main dispatcher lives as long as the process. Work still queued when a screen closes must run before
     * Robolectric empties the looper, or the dispatcher waits for it for ever and paged lists stay empty in later tests.
     */
    @get:Rule(order = 0) val drained = object : ExternalResource() {
        override fun after() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
    }
    @get:Rule(order = 1) val rule = createComposeRule()

    protected fun graph(settings: AppSettings = AppSettings(startDone = true)) =
        FakeAppGraph(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), settings = settings)

    protected fun schedule(graph: FakeAppGraph, body: String) = runBlocking {
        val chat = graph.conversations.top(ConversationFilter(), 1).first().first()
        graph.composer.send(SendRequest(chat.id, body, graph.sims.sims.value.first().id, sendAt = graph.clock.now() + 86_400_000))
    }

    protected fun show(look: Look = Look.STILL, language: AppLanguage? = null, check: OwnerCheck = SaidYes(), content: @Composable BoxScope.() -> Unit) {
        rule.setContent {
            AppTheme(look.spec) {
                InLanguage(language) { CompositionLocalProvider(LocalOwnerCheck provides check) { Box(Modifier.fillMaxSize()) { content() } } }
            }
        }
        rule.waitForIdle()
    }

    /** Paging hands its pages over on Android's frame clock, which Robolectric moves only when its looper is idled. */
    protected fun waitForText(text: String) {
        repeat(100) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            rule.waitForIdle()
            if (rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()) return
            Thread.sleep(50)
        }
        throw AssertionError("\"$text\" never came")
    }

    /** The topmost window: the page, or the sheet or dialog over it. Every picture is also a test of the sizes. */
    protected fun shoot(name: String, smaller: Set<String> = emptySet()) {
        rule.waitForIdle()
        rule.assertSizes(smaller)
        val windows = rule.onAllNodes(isRoot())
        windows[windows.fetchSemanticsNodes().lastIndex].captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    protected fun versionName(name: String) {
        val app = ApplicationProvider.getApplicationContext<Context>()
        shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName).versionName = name
    }

    protected val nav = SettingsNav({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
    protected val underBar = PaddingValues(bottom = 96.dp)
}
