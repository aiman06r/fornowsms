package com.dhananjaytech.messages

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ApplicationProvider
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.DeepLink
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.BottomTab
import com.dhananjaytech.messages.testing.DrainedLooper
import com.dhananjaytech.messages.testing.PHONE
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A link to a tab shows the tab, not a page that was left open on it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = PHONE, application = MessagesApplication::class)
class TabLinkTest {
    @get:Rule(order = 0) val drained = DrainedLooper()
    @get:Rule(order = 1) val rule = createEmptyComposeRule()

    private val app: MessagesApplication get() = ApplicationProvider.getApplicationContext()
    private val held = CompletableDeferred<AppGraph>()

    /** The app is not ready until [ready]. */
    @Before fun hold() = MessagesApplication::class.java.getDeclaredField("made").run { isAccessible = true; set(app, held) }
    private fun ready() { held.complete(FakeAppGraph(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), settings = AppSettings(startDone = true))) }

    private val notification get() = Intent(Intent.ACTION_VIEW, Uri.parse(DeepLink.Chat(ConversationId("t2")).toUri())).setClass(app, MainActivity::class.java)

    /** Not on the screen before [show]: a page that waits asks for the next frame for ever, and Robolectric would draw them all. */
    private fun open(intent: Intent, saved: Bundle? = null) = Robolectric.buildActivity(MainActivity::class.java, intent).create(saved).start().postCreate(saved).resume()
    private fun ActivityController<MainActivity>.show() = apply { ready(); visible() }

    private fun everything(): String = rule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap(::below).joinToString("\n") { node -> node.config.joinToString("\n") { "${it.value}" } }
    private fun below(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::below)
    private fun shows(text: String) = rule.waitUntil("\"$text\" is on the screen", 10_000) { text in runCatching(::everything).getOrDefault("") }

    private fun tab(tab: BottomTab) = Intent(Intent.ACTION_VIEW, Uri.parse(DeepLink.Tab(tab).toUri())).setClass(app, MainActivity::class.java)

    @Test
    fun aLinkToMessagesShowsTheListAndNotTheChatThatWasOpenBefore() {
        val page = open(notification).show()
        shows(CHAT)
        page.newIntent(tab(BottomTab.SETTINGS))
        rule.waitUntil("the chat is gone", 10_000) { CHAT !in runCatching(::everything).getOrDefault(CHAT) }
        page.newIntent(tab(BottomTab.MESSAGES))
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        shows("New message")
        assertFalse("the chat is open", CHAT in everything())
    }

    @Test
    fun aLinkToAChatThatIsGoneShowsTheListAndNotTheChatThatWasOpenBefore() {
        val page = open(notification).show()
        shows(CHAT)
        page.newIntent(tab(BottomTab.SETTINGS))
        rule.waitUntil("the chat is gone", 10_000) { CHAT !in runCatching(::everything).getOrDefault(CHAT) }
        page.newIntent(Intent(Intent.ACTION_VIEW, Uri.parse(DeepLink.Chat(ConversationId("deleted")).toUri())).setClass(app, MainActivity::class.java))
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        shows("New message")
        assertFalse("the chat is open", CHAT in everything())
    }

    /**
     * A link opens a tab without the bar. The bar's "Messages" then left that tab and saved it, and the navigation library filed the
     * saved tab under Home as well, because Home had nothing saved; "open Home and restore" brought the tab back. Nothing moved.
     */
    @Test
    fun messagesInTheBarOpensHomeAfterALinkOpenedAnotherTab() {
        open(tab(BottomTab.SETTINGS)).show()
        shows("Search settings")
        repeat(2) {
            rule.onNode(hasContentDescription("Messages", substring = true) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).performClick()
            rule.mainClock.advanceTimeBy(2_000)
            rule.waitForIdle()
        }
        shows("New message")
        assertFalse("Settings is still open", "Search settings" in everything())
    }

    private companion object { const val CHAT = "Best news of the week" }
}
