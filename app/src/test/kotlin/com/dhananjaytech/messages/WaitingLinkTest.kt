package com.dhananjaytech.messages

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Parcel
import android.view.View
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ApplicationProvider
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.DeepLink
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.testing.DrainedLooper
import com.dhananjaytech.messages.testing.PHONE
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/** A tapped notification or a share is opened once, also when Android makes the page again before the app is ready. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = PHONE, application = MessagesApplication::class)
class WaitingLinkTest {
    @get:Rule(order = 0) val drained = DrainedLooper()
    @get:Rule(order = 1) val rule = createEmptyComposeRule()

    private val app: MessagesApplication get() = ApplicationProvider.getApplicationContext()
    private val held = CompletableDeferred<AppGraph>()

    /** The app is not ready until [ready]. */
    @Before fun hold() = MessagesApplication::class.java.getDeclaredField("made").run { isAccessible = true; set(app, held) }
    private fun ready() { held.complete(FakeAppGraph(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), settings = AppSettings(startDone = true))) }

    private val launcher get() = Intent(Intent.ACTION_MAIN).setClass(app, MainActivity::class.java)
    private val notification get() = Intent(Intent.ACTION_VIEW, Uri.parse(DeepLink.Chat(ConversationId("t2")).toUri())).setClass(app, MainActivity::class.java)
    private val share get() = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, SHARED).setClass(app, MainActivity::class.java)

    /** Not on the screen before [show]: a page that waits asks for the next frame for ever, and Robolectric would draw them all. */
    private fun open(intent: Intent, saved: Bundle? = null) = Robolectric.buildActivity(MainActivity::class.java, intent).create(saved).start().postCreate(saved).resume()
    private fun ActivityController<MainActivity>.show() = apply { ready(); visible() }

    /** Android ended the app and makes the page again: it gives back the saved state and the [first] intent, not a later one. */
    private fun ActivityController<MainActivity>.again(first: Intent): ActivityController<MainActivity> {
        val saved = Bundle()
        pause().stop().saveInstanceState(saved).destroy()
        val state = Parcel.obtain().run { writeBundle(saved); setDataPosition(0); readBundle(MainActivity::class.java.classLoader)!! }
        return open(first, state)
    }

    private fun everything(): String = rule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap(::below).joinToString("\n") { node -> node.config.joinToString("\n") { "${it.value}" } }
    private fun below(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::below)
    private fun shows(text: String) = rule.waitUntil("\"$text\" is on the screen", 10_000) { text in runCatching(::everything).getOrDefault("") }

    @Test
    fun aNotificationTappedDuringTheStartIsOpenedAfterThePageIsMadeAgain() {
        open(notification).again(notification).show()
        shows(CHAT)
    }

    @Test
    fun aShareDuringTheStartIsOpenedAfterThePageIsMadeAgain() {
        open(share).again(share).show()
        shows(SHARED)
    }

    @Test
    fun aNotificationThatCameToTheOpenPageIsOpenedAfterThePageIsMadeAgain() {
        open(launcher).newIntent(notification).again(launcher).show()
        shows(CHAT)
    }

    @Test
    fun aLinkThatWasOpenedIsNotOpenedAgain() {
        val page = open(notification).show()
        shows(CHAT)
        rule.runOnUiThread { page.get().onBackPressedDispatcher.onBackPressed() }
        shows(HOME)
        page.again(notification).show()
        shows(HOME)
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        assertFalse("the chat was opened a second time", CHAT in everything())
    }

    /** Storage that does not answer: no page with default values, and not the splash for ever. Only the background. */
    @Test
    fun theSplashGoesAfterThreeSecondsAlsoWhenTheAppIsNotReady() {
        val drawing = open(launcher).get().findViewById<View>(android.R.id.content).viewTreeObserver
        assertTrue("the first frame waits for the app", drawing.dispatchOnPreDraw())
        ShadowSystemClock.advanceBy(Duration.ofSeconds(4))
        assertFalse("the first frame still waits", drawing.dispatchOnPreDraw())
    }

    private companion object {
        const val CHAT = "Best news of the week"
        const val SHARED = "Reach the hall by seven"
        const val HOME = "Reminders"
    }
}
