package com.dhananjaytech.messages

import android.app.Application
import android.app.KeyguardManager
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.BackupProgress
import com.dhananjaytech.messages.model.BackupRepository
import com.dhananjaytech.messages.model.BackupState
import com.dhananjaytech.messages.model.BackupTarget
import com.dhananjaytech.messages.model.MessageRepository
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import com.dhananjaytech.messages.testing.DrainedLooper
import com.dhananjaytech.messages.testing.PHONE
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The sheet for a newer version comes on the Messages page only, and never into the middle of something. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = PHONE, application = Application::class)
class UpdatePromptTest {
    @get:Rule(order = 0) val drained = DrainedLooper()
    @get:Rule(order = 1) val rule = createComposeRule()

    private class Play(private val first: UpdateStep) : Updates {
        val done = mutableListOf<String>()
        override val step = MutableStateFlow(UpdateStep.NONE)
        override fun due() = "look" !in done
        override fun look() { done += "look"; step.value = first }
        override fun update(ask: ActivityResultLauncher<IntentSenderRequest>) { done += "update"; step.value = UpdateStep.NONE }
        override fun answered(resultCode: Int) = Unit
        override fun later() { done += "later"; step.value = UpdateStep.NONE }
        override fun restart() { done += "restart"; step.value = UpdateStep.NONE }
    }

    private fun open(play: Play, settings: AppSettings = AppSettings(startDone = true), change: (AppGraph) -> AppGraph = { it }): AppGraph {
        val graph = change(FakeAppGraph(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), settings = settings))
        rule.setContent { MessagesApp(graph, null, updates = { play }) {} }
        rule.waitForIdle()
        return graph
    }

    private fun pass(millis: Long = 3_000) { rule.mainClock.advanceTimeBy(millis); rule.waitForIdle() }
    private fun count(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().size
    private fun appears(text: String) { rule.waitUntil(10_000) { count(text) > 0 }; rule.onNodeWithText(text).assertIsDisplayed() }

    @Test fun theOfferAndItsAnswer() {
        val play = Play(UpdateStep.OFFERED)
        open(play)
        assertEquals(emptyList<String>(), play.done)
        appears("Update available")
        rule.onNodeWithText("Update").performClick()
        rule.waitUntil(5_000) { play.done.size == 2 }
        assertEquals(listOf("look", "update"), play.done)
        assertEquals(0, count("Update available"))
    }

    @Test fun later() {
        val play = Play(UpdateStep.OFFERED)
        open(play)
        appears("Update available")
        rule.onNodeWithText("Later").performClick()
        rule.waitUntil(5_000) { play.done.size == 2 }
        assertEquals(listOf("look", "later"), play.done)
    }

    @Test fun theRestart() {
        val play = Play(UpdateStep.READY)
        open(play)
        appears("The update is downloaded")
        rule.onNodeWithText("Restart to update").performClick()
        rule.waitUntil(5_000) { play.done.size == 2 }
        assertEquals(listOf("look", "restart"), play.done)
    }

    @Test fun notInTheFirstStart() {
        val play = Play(UpdateStep.OFFERED)
        val graph = open(play, AppSettings(startDone = false))
        pass()
        kotlinx.coroutines.runBlocking { graph.settings.update { it.copy(startDone = true) } }
        pass(10_000)
        assertEquals(emptyList<String>(), play.done)
    }

    @Test fun notBehindTheLock() {
        // Without a screen lock on the phone the app opens by itself.
        shadowOf(ApplicationProvider.getApplicationContext<Application>().getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
        val play = Play(UpdateStep.OFFERED)
        val graph = open(play, AppSettings(startDone = true, lock = LockSettings(scope = LockScope.WHOLE_APP))) { it.lock.lockNow(); it }
        pass(10_000)
        assertEquals(emptyList<String>(), play.done)
        graph.lock.unlock()
        appears("Update available")
    }

    @Test fun itWaitsForARunningBackup() {
        val play = Play(UpdateStep.OFFERED)
        val running = BackupState(running = BackupProgress(restoring = false, BackupTarget.LOCAL_FILE, 1, 10))
        val state = MutableStateFlow(running)
        open(play) { real -> object : AppGraph by real { override val backup = object : BackupRepository by real.backup { override val state = state } } }
        pass(10_000)
        assertEquals(emptyList<String>(), play.done)
        state.value = BackupState()
        appears("Update available")
        state.value = running // one that begins now hides the sheet
        rule.waitUntil(5_000) { count("Update available") == 0 }
    }

    /** Play answers late, and meanwhile the user has begun something. */
    @Test fun anUrgentUpdateWaitsForWhatBeganMeanwhile() {
        val play = Play(UpdateStep.NONE)
        val state = MutableStateFlow(BackupState())
        open(play) { real -> object : AppGraph by real { override val backup = object : BackupRepository by real.backup { override val state = state } } }
        rule.waitUntil(10_000) { play.done.size == 1 }
        state.value = BackupState(running = BackupProgress(restoring = false, BackupTarget.LOCAL_FILE, 1, 10))
        pass()
        play.step.value = UpdateStep.URGENT
        pass()
        assertEquals(listOf("look"), play.done)
        assertEquals("no question of this app before it", 0, count("Update available"))
        state.value = BackupState()
        rule.waitUntil(5_000) { play.done.size == 2 }
        assertEquals(listOf("look", "update"), play.done)
    }

    /** The chat where it is sent has a newer message by now, or is far down in the list: no list of chats says it. */
    @Test fun anUrgentUpdateWaitsForAMessageThatIsStillBeingSent() {
        val play = Play(UpdateStep.NONE)
        val sending = MutableStateFlow(false)
        open(play) { real -> object : AppGraph by real { override val messages = object : MessageRepository by real.messages { override fun isSending() = sending } } }
        rule.waitUntil(10_000) { play.done.size == 1 }
        sending.value = true
        pass()
        play.step.value = UpdateStep.URGENT
        pass()
        assertEquals(listOf("look"), play.done)
        sending.value = false
        rule.waitUntil(5_000) { play.done.size == 2 }
        assertEquals(listOf("look", "update"), play.done)
    }

    @Test fun anUrgentUpdateStaysBehindTheLock() {
        shadowOf(ApplicationProvider.getApplicationContext<Application>().getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
        val play = Play(UpdateStep.NONE)
        val graph = open(play, AppSettings(startDone = true, lock = LockSettings(scope = LockScope.WHOLE_APP))) { it.lock.unlock(); it }
        rule.waitUntil(10_000) { play.done.size == 1 }
        graph.lock.lockNow()
        pass()
        play.step.value = UpdateStep.URGENT
        pass()
        assertEquals(listOf("look"), play.done)
        graph.lock.unlock()
        rule.waitUntil(10_000) { play.done.size == 2 }
        assertEquals(listOf("look", "update"), play.done)
    }
}
