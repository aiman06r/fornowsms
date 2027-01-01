package com.dhananjaytech.messages.plan

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.component.BottomFade
import com.dhananjaytech.messages.design.glass.BarItem
import com.dhananjaytech.messages.design.glass.BottomDock
import com.dhananjaytech.messages.design.glass.DockButton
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
import com.dhananjaytech.messages.model.AccountId
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MoneyAccount
import com.dhananjaytech.messages.model.MoneyEntry
import com.dhananjaytech.messages.model.MoneyRepository
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderRepository
import com.dhananjaytech.messages.model.SimFilter
import com.dhananjaytech.messages.model.settings.AppSettings
import com.github.takahirom.roborazzi.captureRoboImage
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

internal val Light = DesignSpec(mode = ThemeMode.Light, motion = MotionLevel.Off)
internal val Dark = Light.copy(mode = ThemeMode.Dark)
internal val Black = Light.copy(mode = ThemeMode.Black)
internal val Big = Light.copy(textScale = 2f)
internal val Moving = Light.copy(motion = MotionLevel.Full)

/** [this] with other reminders, accounts or payments in it. Null keeps the dummy ones. */
internal fun AppGraph.with(open: List<Reminder>? = null, done: List<Reminder>? = null, accounts: List<MoneyAccount>? = null, entries: List<MoneyEntry>? = null): AppGraph {
    val real = this
    return object : AppGraph by real {
        override val reminders = if (open == null && done == null) real.reminders else object : ReminderRepository by real.reminders {
            override fun reminders(filter: ReminderFilter): Flow<List<Reminder>> = flowOf(
                when (filter) { ReminderFilter.UPCOMING -> open.orEmpty(); ReminderFilter.DONE -> done.orEmpty(); ReminderFilter.ALL -> open.orEmpty() + done.orEmpty() },
            )
        }
        override val money = if (accounts == null && entries == null) real.money else object : MoneyRepository by real.money {
            override val accounts: Flow<List<MoneyAccount>> = accounts?.let { flowOf(it) } ?: real.money.accounts
            override fun recent(limit: Int): Flow<List<MoneyEntry>> = entries?.let { flowOf(it.take(limit)) } ?: real.money.recent(limit)
            override fun recent(limit: Int, sim: SimFilter): Flow<List<MoneyEntry>> = super<MoneyRepository>.recent(limit, sim)
            override fun since(from: Long): Flow<List<MoneyEntry>> = super<MoneyRepository>.since(from)
        }
    }
}

/** Draws one page of this module on dummy data and touches it. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "en-rIN-w390dp-h844dp-xhdpi")
abstract class Stage {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /**
     * Paging draws through one dispatcher that lives as long as the test process. Robolectric empties the main thread's
     * queue between tests; when that throws the dispatcher's message away, it waits for it for ever, and every later
     * list of pages stays empty. So each test starts it afresh.
     */
    @Before fun freshPagingThread() {
        val main = AndroidUiDispatcher.Main[ContinuationInterceptor]!!
        listOf("scheduledTrampolineDispatch", "scheduledFrameDispatch").forEach { name ->
            main.javaClass.getDeclaredField(name).apply { isAccessible = true }.setBoolean(main, false)
        }
    }

    internal val opened = mutableListOf<Any>()
    internal val reminders = RemindersNav({ opened += it ?: ReminderId("") }, { opened += it }, { opened += it })
    internal val money = MoneyNav({ opened += it }, { opened += it }, { opened += "unread" }, { opened += "spendsense" }, { opened += "reminders" })
    internal val dock = DockState()
    private val tabs = listOf("Messages" to LineIcons.Message, "Reminders" to LineIcons.Bell, "Money" to LineIcons.Wallet, "Settings" to LineIcons.Gear).map { (name, icon) -> BarItem(name, icon, name) }
    internal val bars = PaddingValues(top = 24.dp, bottom = 82.dp)

    internal fun graph(settings: AppSettings = AppSettings(startDone = true)) =
        FakeAppGraph(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), settings = settings)

    /** With a [tab] the page stands over the bottom bar, as in the app: only Messages has the app's own round button. */
    internal fun show(spec: DesignSpec = Light, waitFor: String? = null, tab: Int? = null, content: @Composable () -> Unit) {
        rule.setContent {
            AppTheme(spec) {
                CompositionLocalProvider(LocalDock provides dock) {
                    val backdrop = rememberGlassBackdrop()
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().glassBackdrop(backdrop)) { content() }
                        if (tab != null) {
                            BottomFade(Modifier.align(Alignment.BottomCenter), height = glassBarTop() + 24.dp)
                            BottomDock(
                                tabs, tab, {}, if (tab == 0) DockButton(LineIcons.Pencil, "New message") {} else null,
                                Modifier.align(Alignment.BottomCenter), backdrop, dock, steady = true,
                            )
                        }
                    }
                }
            }
        }
        if (waitFor != null) await(waitFor)
        rule.waitForIdle()
    }

    /** The data comes from a background thread. */
    internal fun await(text: String, substring: Boolean = false) = await(hasText(text, substring) or hasContentDescription(text, substring))
    internal fun await(matcher: SemanticsMatcher) = rule.waitUntilAtLeastOneExists(matcher, 10_000)
    internal fun awaitGone(text: String) = rule.waitUntilDoesNotExist(hasText(text), 10_000)

    /** The topmost window: the page, or the sheet or dialog over it. */
    internal fun shoot(name: String, wait: Boolean = true) {
        if (wait) rule.waitForIdle()
        val windows = rule.onAllNodes(isRoot())
        windows[windows.fetchSemanticsNodes().lastIndex].captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    /** In the corner: the middle of this card is its delivery code. */
    internal fun openLamp() = rule.onNodeWithText("Desk lamp").performTouchInput { click(Offset(20f, 20f)) }

    /** Every text and description that TalkBack or a screen reader could say. */
    internal fun spoken(): String = rule.onAllNodes(SemanticsMatcher("any") { true }, useUnmergedTree = true).fetchSemanticsNodes().joinToString("|") { node ->
        with(SemanticsProperties) { listOf(node.config.getOrNull(Text)?.joinToString { it.text }, node.config.getOrNull(EditableText)?.text, node.config.getOrNull(ContentDescription)?.joinToString()).joinToString() }
    }

    /** Words that go on in the next line without a hyphen, as in "Appointme/nt". */
    internal fun brokenWords(): List<String> = rule.onAllNodes(SemanticsMatcher("any") { true }, useUnmergedTree = true).fetchSemanticsNodes().flatMap { node ->
        val found = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(found)
        found.flatMap { layout ->
            val text = layout.layoutInput.text.text
            (0 until layout.lineCount - 1).map { layout.getLineEnd(it) }
                .filter { it in 1 until text.length && text[it - 1].isLetterOrDigit() && text[it].isLetterOrDigit() }.map { text.substring(0, it) + "/" + text.substring(it) }
        }
    }

    /** Texts that end in dots. */
    internal fun cutTexts(): List<String> = rule.onAllNodes(SemanticsMatcher("any") { true }, useUnmergedTree = true).fetchSemanticsNodes().flatMap { node ->
        val found = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(found)
        found.filter { layout -> (0 until layout.lineCount).any(layout::isLineEllipsized) }.map { it.layoutInput.text.text }
    }

    internal fun account(id: String) = AccountId(id)
    internal fun message(id: String) = MessageId(id)
}
