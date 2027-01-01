package com.dhananjaytech.messages.inbox

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import androidx.paging.LoadStates
import androidx.paging.PagingData
import androidx.test.core.app.ApplicationProvider
import com.dhananjaytech.messages.design.glass.BarItem
import com.dhananjaytech.messages.design.glass.BottomDock
import com.dhananjaytech.messages.design.glass.DockState
import com.dhananjaytech.messages.design.glass.LocalDock
import com.dhananjaytech.messages.design.glass.glassBackdrop
import com.dhananjaytech.messages.design.glass.glassBarTop
import com.dhananjaytech.messages.design.glass.rememberGlassBackdrop
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.design.theme.MotionLevel
import com.dhananjaytech.messages.design.theme.ThemeMode
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.inbox.common.HomeMemory
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationRepository
import com.dhananjaytech.messages.model.Folder
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.SimLook
import com.dhananjaytech.messages.model.SimSettings
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.HomeSectionKind
import com.dhananjaytech.messages.model.settings.SectionSize
import com.dhananjaytech.messages.model.settings.TabStyle
import com.github.takahirom.roborazzi.captureRoboImage
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

internal val Light = DesignSpec(mode = ThemeMode.Light, motion = MotionLevel.Off)
internal val Larger = Light.copy(textScale = 1.3f)
internal val Dark = Light.copy(mode = ThemeMode.Dark)
internal val Black = Light.copy(mode = ThemeMode.Black)
internal val Big = Light.copy(textScale = 2f)
internal val Moving = Light.copy(motion = MotionLevel.Full)

/** The prototype's Home: SIM names, a code ticket, the strip, pinned chats, icons on the tabs. */
internal val Proto = AppSettings(startDone = true, sims = SimSettings(looks = mapOf(1 to SimLook("Airtel"), 2 to SimLook("Jio")))).let { s ->
    s.copy(
        home = s.home.copy(sections = s.home.sections.map { if (it.kind == HomeSectionKind.CODE_TICKET || it.kind == HomeSectionKind.PINNED) it.copy(size = SectionSize.MEDIUM) else it }),
        screens = s.screens.copy(inbox = s.screens.inbox.copy(tabStyle = TabStyle.ICON_AND_TEXT)),
    )
}

internal fun AppSettings.section(kind: HomeSectionKind, on: Boolean = true, size: SectionSize = SectionSize.MEDIUM) =
    copy(home = home.copy(sections = home.sections.map { if (it.kind == kind) it.copy(on = on, size = size) else it }))

private const val WAIT = 8_000L

/** Draws one screen of this module on dummy data and touches it. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "en-rIN-w390dp-h844dp-xhdpi")
abstract class Stage {
    @get:Rule val rule = createComposeRule()

    /**
     * Paging draws through one dispatcher for the whole process. Robolectric empties the main looper after each test, and a
     * dispatch that was waiting there then blocks all later ones. So every test starts with a free dispatcher.
     */
    @Before fun freeTheDispatcher() {
        val main = AndroidUiDispatcher.Main[ContinuationInterceptor]!!
        listOf("scheduledTrampolineDispatch", "scheduledFrameDispatch").forEach { name -> main.javaClass.getDeclaredField(name).apply { isAccessible = true }.setBoolean(main, false) }
    }

    /** The one-time hint for swipes has been seen, so a test sees it only when it asks for it. */
    @Before fun swipesAreKnown() { memory().edit().clear().putBoolean(HomeMemory.NUDGED, true).commit() }
    internal fun memory(): SharedPreferences = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences(HomeMemory.FILE, Context.MODE_PRIVATE)

    internal val opened = mutableListOf<String>()
    internal val nav = InboxNav(
        { opened += "chat " + it.value }, { opened += "message " + it.value }, { opened += "search" }, { opened += "new" }, { opened += "archive" }, { opened += "starred" }, { opened += "bin" },
        { opened += "reminder " + it?.value }, { opened += "tabs" }, { opened += "layout" }, { opened += "money" },
    )
    internal val list = ListNav({ opened += "back" }, { id, message -> opened += "chat ${id.value} ${message?.value}" }, { opened += "archive" }, { opened += "starred" }, { opened += "bin" })
    internal val bars = PaddingValues(bottom = 92.dp)

    internal fun graph(settings: AppSettings = Proto) = FakeAppGraph(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), settings = settings)

    /** A payment of the same amount came in after the bill of Tata Power. */
    internal fun asking(graph: AppGraph): AppGraph = graph.also {
        runBlocking { it.reminders.save(it.reminders.reminder(ReminderId("r1")).first()!!.copy(maybePaidByMessageId = MessageId("m1"))) }
    }

    internal fun show(spec: DesignSpec = Light, waitFor: String? = null, content: @Composable () -> Unit) {
        rule.setContent { AppTheme(spec) { Box(Modifier.fillMaxSize()) { content() } } }
        if (waitFor != null) await(waitFor)
        rule.waitForIdle()
    }

    internal fun home(graph: AppGraph = graph(), spec: DesignSpec = Light, waitFor: String = "Rohan Kulkarni", nav: InboxNav = this.nav): AppGraph {
        val whole = graph.withWholeLists()
        show(spec) { InboxScreen(whole, nav, contentPadding = bars) }
        await(waitFor, substring = true)
        rule.waitForIdle()
        return graph
    }

    /** Home with the bottom bar and the round button, as in the app. */
    internal fun inDock(graph: FakeAppGraph = graph(), spec: DesignSpec = Light): FakeAppGraph {
        val dock = DockState()
        val whole = graph.withWholeLists()
        show(spec) {
            CompositionLocalProvider(LocalDock provides dock) {
                val backdrop = rememberGlassBackdrop()
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().glassBackdrop(backdrop)) { InboxScreen(whole, nav, contentPadding = PaddingValues(bottom = glassBarTop())) }
                    BottomDock(
                        listOf(BarItem("m", LineIcons.Message, "Messages"), BarItem("r", LineIcons.Bell, "Reminders"), BarItem("w", LineIcons.Wallet, "Money"), BarItem("s", LineIcons.Gear, "Settings")),
                        0, {}, null, Modifier.align(Alignment.BottomCenter), backdrop, dock,
                    )
                }
            }
        }
        await("Rohan Kulkarni", true)
        rule.waitForIdle()
        return graph
    }

    /** The dummy data gives lists without load states; the database says that a list has a start and an end. */
    private fun AppGraph.withWholeLists(): AppGraph {
        if (this !is FakeAppGraph) return this
        val states = LoadState.NotLoading(endOfPaginationReached = true).let { LoadStates(it, it, it) }
        val chats = object : ConversationRepository by conversations {
            override fun paged(filter: ConversationFilter): Flow<PagingData<Conversation>> = top(filter, Int.MAX_VALUE).map { PagingData.from(it, states) }
        }
        return object : AppGraph by this { override val conversations: ConversationRepository = chats }
    }

    /** The data comes from a background thread. */
    internal fun await(text: String, substring: Boolean = false) = await(hasText(text, substring) or hasContentDescription(text, substring))
    internal fun await(matcher: SemanticsMatcher) = try {
        rule.waitUntilAtLeastOneExists(matcher, WAIT)
    } catch (late: ComposeTimeoutException) {
        // The picture shows what was there instead.
        runCatching { shoot("failed_" + javaClass.simpleName + "_" + late.stackTrace.first { it.className == javaClass.name }.methodName, wait = false) }
        throw late
    }
    /** Picking has begun: the chat of the code ticket is a row again, and the sets count it. */
    internal fun awaitPicking() {
        await(hasContentDescription("Select all, Today") and hasText("6"))
        rule.waitUntil(WAIT) { rule.onAllNodes(hasText("HDFC Bank"), useUnmergedTree = true).fetchSemanticsNodes().size == 2 }
        rule.waitForIdle()
    }
    internal fun awaitGone(text: String, substring: Boolean = false) = rule.waitUntilDoesNotExist(hasText(text, substring) or hasContentDescription(text, substring), WAIT)
    /** Moves the strip of cards until [text] is on the screen. The soonest card stands first. */
    internal fun strip(text: String) {
        val matcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange) and hasScrollToNodeAction()
        val all = rule.onAllNodes(matcher)
        val at = all.fetchSemanticsNodes().indices.minBy { i -> all.fetchSemanticsNodes()[i].size.height }
        all[at].performScrollToNode(hasText(text, substring = true) or hasContentDescription(text, substring = true))
        rule.waitForIdle()
    }

    /** A quick pick over the list while selecting: "Unread 11". */
    internal fun chip(name: String) = SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState) and hasText("$name ", substring = true)
    internal fun say(text: String) = rule.onNodeWithContentDescription(text)
    internal fun text(text: String) = rule.onNodeWithText(text)

    internal fun shoot(name: String, wait: Boolean = true) {
        if (wait) rule.waitForIdle()
        val windows = rule.onAllNodes(isRoot())
        windows[windows.fetchSemanticsNodes().lastIndex].captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    internal fun AppGraph.chat(id: String): Conversation? = runBlocking { conversations.conversation(ConversationId(id)).first() }
    internal fun AppGraph.ids(folder: Folder = Folder.INBOX, category: CategoryId? = null): List<String> = runBlocking { conversations.top(ConversationFilter(folder, category), 100).first().map { it.id.value } }
    internal fun AppGraph.does(action: ConversationAction, vararg ids: String) = runBlocking { conversations.apply(ids.map(::ConversationId).toSet(), action) }
    internal fun AppGraph.undoLast() = runBlocking { undo.undo(undo.pending.value!!.id) }
}

private val whole = LoadState.NotLoading(endOfPaginationReached = true).let { LoadStates(it, it, it) }

/** The chats of [base] with a list that a test can change at any time. */
internal class OwnChats(private val base: ConversationRepository, change: (Conversation) -> Conversation = { it }) : ConversationRepository by base {
    val all = MutableStateFlow(runBlocking { base.top(ConversationFilter(), Int.MAX_VALUE).first() }.map(change))
    private fun List<Conversation>.of(f: ConversationFilter) = filter { (f.category == null || f.category == CategoryId.ALL || it.category == f.category) && (f.pinned == null || it.pinned == f.pinned) }.sortedByDescending { it.last?.at }
    override fun paged(filter: ConversationFilter): Flow<PagingData<Conversation>> = all.map { PagingData.from(it.of(filter), whole) }
    override fun top(filter: ConversationFilter, limit: Int): Flow<List<Conversation>> = all.map { it.of(filter).take(limit) }
    override fun count(filter: ConversationFilter): Flow<Int> = all.map { it.of(filter).size }
    // From the list above, not from the one of [base].
    override fun marks(filter: ConversationFilter) = super<ConversationRepository>.marks(filter)

    /** A message comes in now. */
    fun receive(id: String, text: String, now: Long) = all.update { list ->
        list.map { c -> if (c.id.value != id) c else c.copy(unreadCount = c.unreadCount + 1, last = c.last!!.copy(id = MessageId("new-$now"), body = text, at = now, outgoing = false)) }
    }
}
internal fun AppGraph.with(chats: ConversationRepository): AppGraph = object : AppGraph by this { override val conversations = chats }
