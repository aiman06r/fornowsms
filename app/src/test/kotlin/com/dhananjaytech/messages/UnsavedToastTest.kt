package com.dhananjaytech.messages

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.SettingsRepository
import com.dhananjaytech.messages.model.Unsaved
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.testing.DrainedLooper
import com.dhananjaytech.messages.testing.PHONE
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A setting that found no room is said on the start pages and inside the app, whatever page changed it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = PHONE, application = Application::class)
class UnsavedToastTest {
    @get:Rule(order = 0) val drained = DrainedLooper()
    @get:Rule(order = 1) val rule = createComposeRule()

    private fun says(startDone: Boolean, what: Unsaved, text: String) {
        val fake = FakeAppGraph(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), settings = AppSettings(startDone = startDone))
        val news = Channel<Unsaved>(Channel.CONFLATED)
        val graph = object : AppGraph by fake {
            override val settings = object : SettingsRepository by fake.settings { override val unsaved = news.receiveAsFlow() }
        }
        rule.setContent { MessagesApp(graph, null) {} }
        news.trySend(what)
        rule.waitUntil(10_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(text).assertIsDisplayed()
    }

    @Test fun onTheStartPages() = says(false, Unsaved.FOR_NOW, "The phone is full. Free up space to keep your changes.")
    @Test fun aLockThatWasNotStored() = says(true, Unsaved.NOT_CHANGED, "The phone is full, so nothing was changed")
}
