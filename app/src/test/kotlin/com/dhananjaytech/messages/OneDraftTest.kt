package com.dhananjaytech.messages

import android.app.Application
import android.app.KeyguardManager
import android.os.Looper
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.percentOffset
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Attachment
import com.dhananjaytech.messages.model.ComposerRepository
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationRepository
import com.dhananjaytech.messages.model.DeepLink
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.SendRequest
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.BottomTab
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import com.dhananjaytech.messages.testing.DrainedLooper
import com.dhananjaytech.messages.testing.PHONE
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the user writes in a chat is there once, whatever way they leave the chat and come back to it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = PHONE, application = Application::class)
class OneDraftTest {
    @get:Rule(order = 0) val drained = DrainedLooper()
    @get:Rule(order = 1) val rule = createComposeRule()

    private val chat = ConversationId("t2")
    private var link by mutableStateOf<DeepLink?>(null)
    private var back: OnBackPressedDispatcher? = null
    private lateinit var graph: FakeAppGraph
    private var slowly = false
    private val owner = object : LifecycleOwner { override val lifecycle = LifecycleRegistry.createUnsafe(this) }

    private fun start(lock: LockSettings = LockSettings(), first: DeepLink? = DeepLink.Chat(chat)) {
        shadowOf(ApplicationProvider.getApplicationContext<Application>().getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
        graph = FakeAppGraph(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), settings = AppSettings(startDone = true, lock = lock))
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        link = first
        val shown = if (slowly) graph.withSlowSending() else graph
        rule.setContent {
            back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            CompositionLocalProvider(LocalLifecycleOwner provides owner) { MessagesApp(shown, link) { link = null } }
        }
    }

    private fun everything(): String = rule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap(::below).joinToString("\n") { node -> node.config.joinToString("\n") { "${it.value}" } }
    private fun below(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::below)
    private fun shows(text: String) = rule.waitUntil("\"$text\" is on the screen", 10_000) { text in runCatching(::everything).getOrDefault("") }
    private val tappable = SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)
    private fun tap(text: String) {
        shows(text)
        rule.onAllNodes((hasText(text) or hasContentDescription(text)) and tappable).onLast().performClick()
        rule.waitForIdle()
    }
    private val box get() = rule.onAllNodes(hasSetTextAction()).onLast()
    private val written get() = box.fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text
    private val stored get() = runBlocking { graph.composer.draft(chat).first() }?.body

    /** Longer than the pause after which a draft is stored, several times. */
    private fun aWhile() = repeat(6) { shadowOf(Looper.getMainLooper()).idleFor(250, TimeUnit.MILLISECONDS); rule.mainClock.advanceTimeBy(500); rule.waitForIdle() }
    private fun goBack() { rule.runOnUiThread { back!!.onBackPressed() }; aWhile() }

    private fun fromDetailsToTheChat() {
        rule.onAllNodes(hasText("Reach by 1", substring = true) and tappable).onLast().performTouchInput { longClick() }
        tap("Details")
        tap("More")
        tap("Open the chat")
        shows("Are you coming home")
        aWhile()
    }

    @Test
    fun theChatThatOpensFromDetailsIsTheOneThatIsOpen() {
        start()
        shows("Reach by 1")
        box.performTextReplacement("Meet")
        aWhile()
        fromDetailsToTheChat()
        assertEquals("Meet", written)
        box.performTextReplacement("Meet at six")
        aWhile()
        assertEquals("Meet at six", stored)
        assertEquals("Meet at six", written)
        goBack()
        shows("Rohan Kulkarni")
        assertEquals("no second page of the chat", 0, rule.onAllNodes(hasText("Are you coming home", substring = true)).fetchSemanticsNodes().size)
        assertEquals("Meet at six", stored)
    }

    @Test
    fun aSentTextDoesNotComeBackInAnOlderPageOfTheChat() {
        start()
        shows("Reach by 1")
        box.performTextReplacement("Meet")
        aWhile()
        fromDetailsToTheChat()
        tap("Send")
        aWhile()
        assertNull(stored)
        goBack()
        shows("Rohan Kulkarni")
        assertNull(stored)
    }

    /** The notification of the chat that is open, tapped right after the last letter. */
    @Test
    fun aNotificationOfTheOpenChatKeepsTheLastLetters() {
        start()
        shows("Reach by 1")
        box.performTextReplacement("Meet")
        aWhile()
        rule.mainClock.autoAdvance = false
        box.performTextInput(" at six")
        link = DeepLink.Chat(chat)
        rule.mainClock.autoAdvance = true
        aWhile()
        shows("Reach by 1")
        assertEquals("Meet at six", written)
        assertEquals("Meet at six", stored)
    }

    /** The lock throws the pages away. The old page of the chat must not go on in the background. */
    @Test
    fun afterTheLockTheOldPageOfTheChatDoesNotWriteItsWordsAgain() {
        start(LockSettings(afterSeconds = 0).with(LockScope.WHOLE_APP, true))
        shows("Reach by 1")
        box.performTextReplacement("Meet")
        aWhile()
        rule.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.CREATED }
        aWhile()
        rule.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.RESUMED; graph.lock.unlock() }
        shows("Rohan Kulkarni")
        assertEquals("Meet", stored)
        rule.runOnIdle { link = DeepLink.Chat(chat) }
        shows("Reach by 1")
        aWhile()
        assertEquals("Meet", written)
        box.performTextReplacement("Meet at six")
        aWhile()
        assertEquals("Meet at six", written)
        assertEquals("Meet at six", stored)
    }

    // ---------- "New message" ----------

    private val asha = "+91 90000 00042"
    private val photo = Attachment("content://pictures/1", "image/jpeg", "Beach.jpg")
    private fun storedFor(number: String) = runBlocking { graph.composer.draft(graph.conversations.findOrCreate(listOf(number))).first() }
    private fun leaveTheApp() { rule.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.CREATED }; aWhile() }

    @Test
    fun aNotificationLeavesANewMessageWithItsPeopleForTheNextOne() {
        start(first = DeepLink.Compose(listOf(asha), "Meet", listOf(photo)))
        shows("Beach.jpg")
        box.performTextReplacement("Meet at six")
        rule.runOnIdle { link = DeepLink.Chat(chat) }
        shows("Reach by 1")
        aWhile()
        assertNull(stored)
        goBack()
        tap("New message")
        shows("Beach.jpg")
        shows("90000 00042")
        assertEquals("Meet at six", written)
        assertNull("it has one place", storedFor(asha))
    }

    /** Holds what is sent until the test lets it go, like a large picture that is made smaller. */
    private val slow = CompletableDeferred<Unit>()
    private fun FakeAppGraph.withSlowSending(): AppGraph = object : AppGraph by this {
        override val composer = object : ComposerRepository by this@withSlowSending.composer {
            override suspend fun send(request: SendRequest): MessageId { slow.await(); return this@withSlowSending.composer.send(request) }
        }
        override val conversations = object : ConversationRepository by this@withSlowSending.conversations {
            override suspend fun apply(ids: Set<ConversationId>, action: ConversationAction) { slow.await(); this@withSlowSending.conversations.apply(ids, action) }
        }
    }
    private fun sentTo(number: String) = runBlocking { graph.conversations.conversation(graph.conversations.findOrCreate(listOf(number))).first() }?.last?.body

    private fun sendSlowly() {
        slowly = true
        start(first = DeepLink.Compose(listOf(asha), "Meet at six"))
        shows("Meet at six")
        tap("Send")
        tap("Work")
    }

    @Test
    fun aMessageThatIsSentLateDoesNotMoveTheChatThatIsOpen() {
        sendSlowly()
        rule.runOnIdle { link = DeepLink.Chat(chat) }
        shows("Reach by 1")
        aWhile()
        slow.complete(Unit)
        aWhile()
        assertEquals("Meet at six", sentTo(asha))
        shows("Reach by 1")
        goBack()
        shows("Rohan Kulkarni")
        tap("New message")
        aWhile()
        assertEquals("", written)
    }

    /** Archive closes its own chat, never the one that the user opened meanwhile. */
    @Test
    fun aChatThatIsArchivedLateDoesNotCloseTheNextOne() {
        slowly = true
        start()
        shows("Reach by 1")
        tap("More")
        tap("Archive")
        aWhile()
        goBack()
        val other = runBlocking { graph.conversations.findOrCreate(listOf(asha)) }
        runBlocking { graph.composer.saveDraft(other, Draft("Second")) }
        rule.runOnIdle { link = DeepLink.Chat(other) }
        shows("Second")
        aWhile()
        slow.complete(Unit)
        aWhile()
        assertEquals("Second", written)
    }

    @Test
    fun aMessageThatIsSentLateDoesNotCloseTheNextOne() {
        sendSlowly()
        rule.runOnIdle { link = DeepLink.Compose(body = "Second") }
        shows("Second")
        aWhile()
        slow.complete(Unit)
        aWhile()
        assertEquals("Meet at six", sentTo(asha))
        assertEquals("Second", written)
    }

    @Test
    fun aNotificationLeavesANewMessageWithoutPeopleForTheNextOne() {
        start(first = DeepLink.Compose(body = "Meet", attachments = listOf(photo)))
        shows("Beach.jpg")
        box.performTextReplacement("Meet at six")
        rule.runOnIdle { link = DeepLink.Chat(chat) }
        shows("Reach by 1")
        goBack()
        tap("New message")
        shows("Beach.jpg")
        assertEquals("Meet at six", written)
    }

    @Test
    fun theLockLeavesANewMessageForTheNextOne() {
        start(LockSettings(afterSeconds = 0).with(LockScope.WHOLE_APP, true), DeepLink.Compose(body = "Meet", attachments = listOf(photo)))
        shows("Beach.jpg")
        box.performTextReplacement("Meet at six")
        leaveTheApp()
        rule.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.RESUMED; graph.lock.unlock() }
        shows("Rohan Kulkarni")
        tap("New message")
        shows("Beach.jpg")
        assertEquals("Meet at six", written)
    }

    /** The delivery code of a parcel, from "Reminders". It came from behind the lock of the chosen chats, so the new message asks for that lock again. */
    @Test
    fun aTextFromALockedPlaceIsHiddenWhenTheLockCloses() {
        start(LockSettings(chats = setOf(chat), afterSeconds = 0).with(LockScope.CHOSEN_CHATS, true), DeepLink.Tab(BottomTab.REMINDERS))
        shows("Desk lamp")
        // On the name: the middle of the card is the code, and holding that shows the code large.
        rule.onAllNodes(hasText("Desk lamp", substring = true) and tappable).onLast().performTouchInput { longClick(percentOffset(0.5f, 0.12f)) }
        tap("Send to…")
        aWhile()
        val code = written.orEmpty()
        assertTrue(code, "6071" in code)
        leaveTheApp()
        rule.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        aWhile()
        assertFalse("the code is on the screen without the lock", "6071" in everything())
        rule.runOnIdle { graph.lock.unlock(LockScope.CHOSEN_CHATS) }
        shows("6071")
        assertEquals(code, written)
    }

    /** The page is covered while the app is away, also when the lock does not close. The files are handed to the page only once. */
    @Test
    fun aSharedPictureStaysWhenTheUserLeavesTheAppForAMoment() {
        start(LockSettings(afterSeconds = 60).with(LockScope.WHOLE_APP, true), DeepLink.Compose(body = "Look", attachments = listOf(photo)))
        shows("Beach.jpg")
        box.performTextReplacement("Look at this")
        leaveTheApp()
        rule.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        aWhile()
        shows("Beach.jpg")
        assertEquals("Look at this", written)
    }
}
