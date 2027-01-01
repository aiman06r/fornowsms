package com.dhananjaytech.messages

import android.app.Application
import android.app.KeyguardManager
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.DeepLink
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.BottomTab
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import com.dhananjaytech.messages.testing.DrainedLooper
import com.dhananjaytech.messages.testing.PHONE
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A lock that closes while the app is away closes the page at that moment, so the first frame after the app comes back
 * has nothing of the open page to draw or say. For the lock of the whole app, of Money and of the chosen chats.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = PHONE, application = Application::class)
class LockGateTest {
    @get:Rule(order = 0) val drained = DrainedLooper()
    // The "v2" rule queues coroutines as a phone does; the older rule runs them at once.
    @get:Rule(order = 1) val rule = createComposeRule()

    /** Everything that is drawn as text or that TalkBack can say, in all windows. */
    private fun everything(): String {
        val out = StringBuilder()
        rule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap(::below).forEach { node -> node.config.forEach { (_, value) -> out.append(value).append('\n') } }
        return out.toString()
    }

    private fun below(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::below)

    /** The pixels of the app's window as it is drawn now. */
    private fun picture(): IntArray {
        val view = (rule.onAllNodes(isRoot(), useUnmergedTree = true)[0].fetchSemanticsNode().root as ViewRootForTest).view
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(Canvas(bitmap)) }
        return IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) }
    }

    /** The picture of the open page, with the proof that a picture shows what is drawn: it has more than one colour. */
    private fun openPicture(): IntArray = picture().also { all -> assertTrue("the picture of the open page is empty", all.any { it != all[0] }) }

    private fun onlyTheCover(where: String) = picture().let { all -> assertTrue("$where: something is drawn on the cover", all.all { it == all[0] }) }

    private class Shown(val graph: FakeAppGraph, val page: LifecycleRegistry, val outside: Outside)

    /** The app with one lock on and open, on the page of [link], until every one of [secrets] is on the screen. */
    private fun shown(part: LockScope, link: DeepLink?, afterSeconds: Int, secrets: Array<out String>, asked: () -> Boolean = { false }): Shown {
        // A phone with a screen lock: without one the app has nothing to ask and opens by itself.
        val context = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(context.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this)
        }
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        val lock = LockSettings(chats = setOf(ConversationId("t2")), afterSeconds = afterSeconds).with(part, true)
        val graph = FakeAppGraph(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), settings = AppSettings(startDone = true, lock = lock))
        val outside = Outside(asked)
        rule.setContent { CompositionLocalProvider(LocalLifecycleOwner provides owner) { MessagesApp(graph, link, outside) {} } }
        rule.waitUntil(10_000) { everything().let { all -> secrets.all { it in all } } }
        return Shown(graph, owner.lifecycle, outside)
    }

    private fun Shown.goes(state: Lifecycle.State) {
        rule.runOnIdle { page.currentState = state }
        rule.waitForIdle()
    }

    /**
     * Back in front: nothing of [secrets] in any of the first frames. Gives the picture of the first frame that is drawn.
     * [from] 0 = also before that frame, in what the app holds from the time away; 1 = from the first drawn frame on.
     */
    private fun Shown.comesBackWithout(secrets: Array<out String>, from: Int = 0, back: () -> Unit = { page.currentState = Lifecycle.State.RESUMED }): IntArray {
        var first = IntArray(0)
        rule.mainClock.autoAdvance = false
        rule.runOnIdle(back)
        repeat(5) { frame ->
            val all = everything()
            if (frame >= from) secrets.forEach { assertFalse("back, frame $frame: \"$it\" is there", it in all) }
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            if (frame == 0) first = picture()
        }
        rule.mainClock.autoAdvance = true
        return first
    }

    private fun noneOf(secrets: Array<out String>, where: String) = everything().let { all -> secrets.forEach { assertFalse("$where: \"$it\" is there", it in all) } }

    private fun comesBackClosed(part: LockScope, link: DeepLink?, vararg secrets: String) {
        val app = shown(part, link, 0, secrets)
        // The app leaves the screen. "Lock again after: at once" closes the lock at that moment.
        app.goes(Lifecycle.State.CREATED)
        assertFalse("the lock did not close", app.graph.lock.unlocked(part).value)
        // The page closes while the app is away, not after it is back: so the first frame back has nothing to show.
        noneOf(secrets, "away")
        app.comesBackWithout(secrets)
    }

    /**
     * Android only pauses the page while the list of recent apps is open: the card there is the living page. So the
     * page is covered from the pause on, and with "at once" the way back from that list asks again.
     * [paused] false = Android 10 and later with a swipe: no pause at all, the page is only no longer the first one.
     */
    private fun backFromRecentAppsAsksAgain(part: LockScope, link: DeepLink?, vararg secrets: String, paused: Boolean = true) {
        val app = shown(part, link, 0, secrets)
        val open = openPicture()
        if (paused) app.goes(Lifecycle.State.STARTED) else {
            rule.runOnIdle { app.outside.onTop(false) }
            rule.waitForIdle()
        }
        noneOf(secrets, "in recent apps")
        onlyTheCover("in recent apps")
        val first = if (paused) app.comesBackWithout(secrets) else app.comesBackWithout(secrets) { app.outside.onTop(true) }
        assertFalse("the lock did not close", app.graph.lock.unlocked(part).value)
        // The first frame that is drawn after the return is not the open page. For the lock of the whole app it is, pixel
        // for pixel, the closed page as it stands afterwards.
        assertFalse("the first frame back is the open page", first.contentEquals(open))
        rule.waitForIdle()
        noneOf(secrets, "closed")
        if (part == LockScope.WHOLE_APP) assertTrue("the first frame back is not the closed page", first.contentEquals(picture()))
    }

    /** With a longer time the page is covered while it is paused, comes back open before the time, and closed after it. */
    private fun theTimeCountsFromThePause(part: LockScope, link: DeepLink?, vararg secrets: String) {
        val app = shown(part, link, 30, secrets)
        openPicture()
        app.goes(Lifecycle.State.STARTED)
        noneOf(secrets, "paused")
        onlyTheCover("paused")
        assertTrue("the lock closed before its time", app.graph.lock.unlocked(part).value)
        app.graph.clock.time += 10_000
        app.goes(Lifecycle.State.RESUMED)
        rule.waitUntil(10_000) { everything().let { all -> secrets.all { it in all } } }
        assertTrue("the lock closed before its time", app.graph.lock.unlocked(part).value)

        val open = openPicture()
        app.goes(Lifecycle.State.STARTED)
        app.graph.clock.time += 31_000
        onlyTheCover("paused for 31 s")
        val first = app.comesBackWithout(secrets)
        assertFalse("the lock did not close after its time", app.graph.lock.unlocked(part).value)
        assertFalse("the first frame back is the open page", first.contentEquals(open))
    }

    // Home hides its rows by itself. The bar with the tabs and the unread count is closed only by the lock of the app.
    @Test fun theWholeAppComesBackClosed() = comesBackClosed(LockScope.WHOLE_APP, null, "HDFC Bank", "Reminders", "unread")

    @Test fun moneyComesBackClosed() = comesBackClosed(LockScope.MONEY, DeepLink.Tab(BottomTab.MONEY), "1,73,144")

    @Test fun aChosenChatComesBackClosed() = comesBackClosed(LockScope.CHOSEN_CHATS, DeepLink.Chat(ConversationId("t2")), "Best news")

    @Test fun theWholeAppAsksAgainAfterRecentApps() = backFromRecentAppsAsksAgain(LockScope.WHOLE_APP, null, "HDFC Bank", "Reminders", "unread")

    @Test fun moneyAsksAgainAfterRecentApps() = backFromRecentAppsAsksAgain(LockScope.MONEY, DeepLink.Tab(BottomTab.MONEY), "1,73,144")

    @Test fun aChosenChatAsksAgainAfterRecentApps() = backFromRecentAppsAsksAgain(LockScope.CHOSEN_CHATS, DeepLink.Chat(ConversationId("t2")), "Best news")

    @Test fun theWholeAppAsksAgainAfterRecentAppsWithoutAPause() = backFromRecentAppsAsksAgain(LockScope.WHOLE_APP, null, "HDFC Bank", "Reminders", "unread", paused = false)

    @Test fun moneyAsksAgainAfterRecentAppsWithoutAPause() = backFromRecentAppsAsksAgain(LockScope.MONEY, DeepLink.Tab(BottomTab.MONEY), "1,73,144", paused = false)

    @Test fun aChosenChatAsksAgainAfterRecentAppsWithoutAPause() = backFromRecentAppsAsksAgain(LockScope.CHOSEN_CHATS, DeepLink.Chat(ConversationId("t2")), "Best news", paused = false)

    @Test fun theTimeOfTheWholeAppCountsFromThePause() = theTimeCountsFromThePause(LockScope.WHOLE_APP, null, "HDFC Bank", "Reminders", "unread")

    @Test fun theTimeOfMoneyCountsFromThePause() = theTimeCountsFromThePause(LockScope.MONEY, DeepLink.Tab(BottomTab.MONEY), "1,73,144")

    @Test fun theTimeOfAChosenChatCountsFromThePause() = theTimeCountsFromThePause(LockScope.CHOSEN_CHATS, DeepLink.Chat(ConversationId("t2")), "Best news")

    /** A permission question, a picker or the phone's own PIN page that the app itself opened is no leaving. */
    @Test
    fun aQuestionThatTheAppOpenedDoesNotLock() {
        val secrets = arrayOf("HDFC Bank", "Reminders", "unread")
        val app = shown(LockScope.WHOLE_APP, null, 0, secrets, asked = { true })
        // A question over the page pauses it; a picker takes the whole screen and stops it.
        for (state in listOf(Lifecycle.State.STARTED, Lifecycle.State.CREATED)) {
            app.goes(state)
            app.goes(Lifecycle.State.RESUMED)
            assertTrue("locked after the app's own question ($state)", app.graph.lock.unlocked(LockScope.WHOLE_APP).value)
            rule.waitUntil(10_000) { everything().let { all -> secrets.all { it in all } } }
        }
        // A phone that was left alone in a picker is another case. The page waited for the answer, so the app still
        // holds it at the return (nothing is drawn while a picker has the screen); the first frame that is drawn is closed.
        val open = openPicture()
        app.goes(Lifecycle.State.CREATED)
        app.graph.clock.time += 6 * 60_000
        val first = app.comesBackWithout(secrets, from = 1)
        assertFalse("open after six minutes in a picker", app.graph.lock.unlocked(LockScope.WHOLE_APP).value)
        assertFalse("the first frame back is the open page", first.contentEquals(open))
        rule.waitForIdle()
        assertTrue("the first frame back is not the closed page", first.contentEquals(picture()))
    }

    /**
     * A tap on a notification of the app while the app is open: Android pauses the page, hands over the link and resumes
     * it, all in one moment. That is no leaving, also with "at once". After some seconds in recent apps it is one.
     */
    @Test
    fun aLinkToTheOpenAppDoesNotLock() {
        val secrets = arrayOf("HDFC Bank", "Reminders", "unread")
        val app = shown(LockScope.WHOLE_APP, null, 0, secrets)
        rule.runOnIdle {
            app.outside.onTop(false)
            app.page.currentState = Lifecycle.State.STARTED
            app.outside.onLink()
            app.page.currentState = Lifecycle.State.RESUMED
            app.outside.onTop(true)
        }
        rule.waitForIdle()
        assertTrue("locked by a link to the open app", app.graph.lock.unlocked(LockScope.WHOLE_APP).value)
        rule.waitUntil(10_000) { everything().let { all -> secrets.all { it in all } } }

        rule.runOnIdle { app.outside.onTop(false) }
        app.graph.clock.time += 5_000
        rule.runOnIdle {
            app.page.currentState = Lifecycle.State.STARTED
            app.outside.onLink()
        }
        app.comesBackWithout(secrets)
        assertFalse("open after five seconds in recent apps and a link", app.graph.lock.unlocked(LockScope.WHOLE_APP).value)
    }

    /** A page that is not locked stays as it is while it is paused: only a locked place is covered. */
    @Test
    fun aPageThatIsNotLockedIsNotCovered() {
        val secrets = arrayOf("HDFC Bank", "Reminders")
        val app = shown(LockScope.CHOSEN_CHATS, null, 30, secrets)
        app.goes(Lifecycle.State.STARTED)
        everything().let { all -> secrets.forEach { assertTrue("\"$it\" is covered", it in all) } }
    }

    /** With only a chat or Money locked, the card in recent apps is empty while that place is on the screen. */
    @Test
    fun aLockedPlaceOnTheScreenHidesTheCardInRecentApps() {
        shown(LockScope.CHOSEN_CHATS, DeepLink.Chat(ConversationId("t2")), 30, arrayOf("Best news"))
        rule.waitUntil(10_000) { ShellMemory.recentsHidden }
    }

    /** The text of a chosen chat also stands on the page of one message. That page is covered like the chat itself. */
    @Test fun aMessageOfAChosenChatIsCoveredWhilePaused() = theTimeCountsFromThePause(LockScope.CHOSEN_CHATS, DeepLink.MessageDetail(MessageId("m2d")), "Best news")

    @Test fun aPaymentIsCoveredWhilePaused() = theTimeCountsFromThePause(LockScope.MONEY, DeepLink.MessageDetail(MessageId("m3")), "DMART")

    /** While a lock is open, every page that can show a text of any chat hides its card: also before it knows whose message it is. */
    private fun hidesTheCard(part: LockScope, link: DeepLink) {
        shown(part, link, 30, emptyArray())
        rule.waitUntil(10_000) { ShellMemory.recentsHidden }
    }

    @Test fun aSearchHidesTheCardInRecentApps() = hidesTheCard(LockScope.CHOSEN_CHATS, DeepLink.Search)

    @Test fun aReminderHidesTheCardInRecentApps() = hidesTheCard(LockScope.CHOSEN_CHATS, DeepLink.ReminderEdit(null))

    @Test fun aNewMessageHidesTheCardInRecentApps() = hidesTheCard(LockScope.CHOSEN_CHATS, DeepLink.Compose(emptyList(), "Best news", emptyList()))

    @Test fun aChatWithPaymentsHidesTheCardWhileMoneyIsOpen() = hidesTheCard(LockScope.MONEY, DeepLink.Chat(ConversationId("t3")))

    @Test
    fun anOpenPlaceKeepsItsCardInRecentApps() {
        shown(LockScope.CHOSEN_CHATS, null, 30, arrayOf("HDFC Bank"))
        rule.waitForIdle()
        assertFalse("Home is hidden in recent apps, but only one chat is locked", ShellMemory.recentsHidden)
    }

    /** The lock of the whole app decides for recent apps too: the switch "Hide in recent apps" is off here. */
    @Test
    fun theLockOfTheWholeAppHidesThePageInRecentApps() {
        val graph = FakeAppGraph(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), settings = AppSettings(startDone = true))
        fun wholeApp(on: Boolean) = runBlocking { graph.settings.update { it.copy(lock = it.lock.with(LockScope.WHOLE_APP, on)) } }
        rule.setContent { MessagesApp(graph, null) {} }
        rule.waitUntil(10_000) { !ShellMemory.recentsHidden }
        wholeApp(true)
        rule.waitUntil(10_000) { ShellMemory.recentsHidden }
        wholeApp(false)
        rule.waitUntil(10_000) { !ShellMemory.recentsHidden }
    }
}
