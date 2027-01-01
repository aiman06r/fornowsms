package com.dhananjaytech.messages.chat

import java.io.File
import android.graphics.ImageDecoder
import android.graphics.Bitmap
import android.content.ClipboardManager
import android.content.Context
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.dhananjaytech.messages.chat.common.isPayment
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.design.theme.MotionLevel
import com.dhananjaytech.messages.design.theme.ThemeMode
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.fake.FakeClock
import com.dhananjaytech.messages.fake.FakeData
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.intel.SenderInfo
import com.dhananjaytech.messages.intel.SenderSuffix
import com.dhananjaytech.messages.intel.SmsInsight
import com.dhananjaytech.messages.intel.Why
import com.dhananjaytech.messages.intel.WhyCode
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationKind
import com.dhananjaytech.messages.model.ConversationRepository
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MessageRepository
import com.dhananjaytech.messages.model.MoneyEntry
import com.dhananjaytech.messages.model.MoneyRepository
import com.dhananjaytech.messages.model.Participant
import com.dhananjaytech.messages.model.SearchHit
import com.dhananjaytech.messages.model.SearchQuery
import com.dhananjaytech.messages.model.SearchRepository
import com.dhananjaytech.messages.model.Sim
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.SimLook
import com.dhananjaytech.messages.model.SimRepository
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.SimSettings
import com.github.takahirom.roborazzi.captureRoboImage
import androidx.paging.LoadState
import androidx.paging.LoadStates
import androidx.paging.PagingData
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

internal const val PROTO = "en-rIN-w390dp-h844dp-xhdpi"

internal val Light = DesignSpec(mode = ThemeMode.Light, motion = MotionLevel.Off)
internal val Dark = Light.copy(mode = ThemeMode.Dark)
internal val Black = Light.copy(mode = ThemeMode.Black)
internal val Big = Light.copy(textScale = 2f)
/** The largest text most people choose on their phone. */
internal val Larger = Light.copy(textScale = 1.3f)
internal val Moving = Light.copy(motion = MotionLevel.Full)

/** The two dummy SIMs with the name of their network, in the colours of the dummy data. */
internal fun simLooks(first: SimLook = SimLook("Airtel", FakeData.sims[0].colour)) = SimSettings(looks = mapOf(1 to first, 2 to SimLook("Jio", FakeData.sims[1].colour)))
internal val Proto = AppSettings(startDone = true, sims = simLooks())

internal fun at(day: Int, hour: Int, minute: Int): Long = LocalDateTime.of(2026, 12, day, hour, minute).atZone(ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()

/** One invented chat on top of the dummy data. */
internal class OneChat(private val fake: FakeAppGraph, val chat: Conversation, val list: List<Message>, private val entry: MoneyEntry? = null) : AppGraph by fake {
    private val byTime = list.sortedByDescending { it.at }
    override val conversations = object : ConversationRepository by fake.conversations {
        override fun conversation(id: ConversationId): Flow<Conversation?> = if (id == chat.id) flowOf(chat.copy(last = byTime.firstOrNull())) else fake.conversations.conversation(id)
    }
    val downloads = mutableListOf<MessageId>()
    override val messages = object : MessageRepository by fake.messages {
        override suspend fun download(id: MessageId) { downloads += id }
        override fun paged(conversationId: ConversationId, binned: Boolean): Flow<PagingData<Message>> = flowOf(PagingData.from(byTime, idle))
        override fun message(id: MessageId): Flow<Message?> = flowOf(list.firstOrNull { it.id == id })
        override suspend fun indexOf(conversationId: ConversationId, id: MessageId): Int? = byTime.indexOfFirst { it.id == id }.takeIf { it >= 0 }
    }
    override val search = object : SearchRepository by fake.search {
        private fun hits(query: SearchQuery) = byTime.filter { query.conversationId == chat.id && it.body.contains(query.text, ignoreCase = true) && !(query.withoutPayments && it.isPayment) }.map { SearchHit(it, chat.title) }
        override fun search(query: SearchQuery): Flow<PagingData<SearchHit>> = flowOf(PagingData.from(hits(query), idle))
        override fun count(query: SearchQuery): Flow<Int> = flowOf(hits(query).size)
        override suspend fun hit(query: SearchQuery, place: Int): SearchHit? = hits(query).getOrNull(place)
    }
    override val money = object : MoneyRepository by fake.money {
        override fun entry(messageId: MessageId): Flow<MoneyEntry?> = if (entry?.messageId == messageId) flowOf(entry) else fake.money.entry(messageId)
    }
}

internal val idle = LoadStates(LoadState.NotLoading(true), LoadState.NotLoading(true), LoadState.NotLoading(true))

/** A phone with [count] of the two dummy SIMs. */
internal class WithSims(private val fake: AppGraph, count: Int) : AppGraph by fake {
    override val sims = object : SimRepository {
        override val sims = MutableStateFlow(fake.sims.sims.value.take(count))
        override fun replySim(conversationId: ConversationId): Flow<Sim?> = flowOf(sims.value.singleOrNull())
        override fun newMessageSim(): Flow<Sim?> = flowOf(sims.value.singleOrNull())
    }
}

internal fun person(id: String, name: String, vararg people: Participant = arrayOf(Participant("+91 90000 00042", name, isSavedContact = true))) = Conversation(
    ConversationId(id), name, if (people.size > 1) ConversationKind.GROUP else ConversationKind.PERSON, people.toList(), people.map { it.address }, null, CategoryId.PERSONAL, last = null,
)

internal fun company(id: String, name: String, sender: String, category: CategoryId) =
    Conversation(ConversationId(id), name, ConversationKind.COMPANY, listOf(Participant(sender)), listOf(sender), sender, category, last = null, canReply = false)

/** An invented company message with what the engine would have found in it. */
internal fun companyMessage(id: String, chat: Conversation, body: String, detail: Detail?, kind: MessageKind = MessageKind.SERVICE, why: Why = Why(WhyCode.SERVICE_SENDER), confidence: Float = 0.96f) = Message(
    MessageId(id), chat.id, chat.senderIds.first(), body, at(25, 8, 2), simId = SimId(1),
    insight = SmsInsight(kind, confidence, SenderInfo(chat.senderIds.first(), chat.senderIds.first(), chat.title, SenderSuffix.SERVICE, false), detail, emptyList(), emptyList(), emptyList(), null, emptyList(), listOf(why), 1),
)

internal fun rupees(amount: Int) = Money(amount * 100L)

/**
 * Robolectric prepares its picture decoder at the first picture. On a busy computer that ends the whole test run when it
 * happens on a background thread ("JniConstants: Class not found"), so the first picture is read here.
 */
private val decodeOnce by lazy {
    val file = File.createTempFile("first", ".png")
    file.outputStream().use { Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
    // On Windows Robolectric has no such decoder, and there is nothing to prepare.
    runCatching { ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)).recycle() }
    file.delete()
}

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = PROTO)
abstract class Stage {
    internal val rule = createComposeRule()

    /**
     * Paging works on Compose's own UI dispatcher, one object for all tests. Work that is still queued when a test
     * ends would be dropped with the looper, and the dispatcher would wait for it for ever: let it run first.
     */
    @get:Rule val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() { decodeOnce }
        override fun after() = shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS)
    }).around(rule)

    internal val opened = mutableListOf<String>()
    internal val nav = ChatNav(
        { opened += "back" }, { opened += "message ${it.value}" }, { opened += "chat ${it.value}" }, { opened += "look ${it.value}" },
        { reminder, message -> opened += "reminder ${reminder?.value} ${message?.value}" },
    )
    internal val freshNav = NewMessageNav({ opened += "back" }, { opened += "chat ${it.value}" })
    internal val detailNav = DetailNav(
        { opened += "back" }, { chat, message -> opened += "chat ${chat.value} ${message.value}" }, { reminder, message -> opened += "reminder ${reminder?.value} ${message?.value}" }, { opened += "account ${it.value}" },
    )

    internal fun graph(settings: AppSettings = Proto, now: Long? = null): FakeAppGraph {
        val clock = if (now == null) FakeClock() else FakeClock(now)
        return FakeAppGraph(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), clock, settings)
    }

    internal fun show(spec: DesignSpec = Light, content: @Composable () -> Unit) {
        rule.setContent { AppTheme(spec) { Box(Modifier.fillMaxSize()) { content() } } }
        rule.waitForIdle()
    }

    internal fun chat(id: String, graph: AppGraph = graph(), spec: DesignSpec = Light, focus: String? = null): AppGraph {
        show(spec) { ChatScreen(graph, ConversationId(id), nav, focusMessage = focus?.let(::MessageId)) }
        return graph
    }

    internal fun detail(id: String, graph: AppGraph = graph(), spec: DesignSpec = Light): AppGraph {
        show(spec) { MessageDetailScreen(graph, MessageId(id), detailNav) }
        return graph
    }

    internal fun named(text: String, part: Boolean = false) = hasText(text, part) or hasContentDescription(text, part)
    internal val tappable = SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)
    internal fun await(text: String, part: Boolean = true) = rule.waitUntilAtLeastOneExists(named(text, part), 6_000)
    internal fun awaitGone(text: String, part: Boolean = true) = rule.waitUntilDoesNotExist(named(text, part), 6_000)
    internal fun tap(text: String, part: Boolean = false) {
        rule.onAllNodes(named(text, part) and tappable).onLast().performClick()
        rule.waitForIdle()
    }

    /** Two taps so quick that nothing is drawn between them. */
    internal fun tapTwice(text: String, part: Boolean = false) {
        rule.mainClock.autoAdvance = false
        repeat(2) { rule.onAllNodes(named(text, part) and tappable).onLast().performClick() }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
    }

    internal fun type(text: String) {
        rule.onAllNodes(hasSetTextAction()).onLast().performTextReplacement(text)
        rule.waitForIdle()
    }

    /** The topmost window: the page, or the sheet or menu over it. */
    internal fun shoot(name: String) {
        rule.waitForIdle()
        val windows = rule.onAllNodes(isRoot())
        windows[windows.fetchSemanticsNodes().lastIndex].captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    internal fun clip(): String? =
        ApplicationProvider.getApplicationContext<Context>().getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()

    /** Its text stays out of the previews of the keyboard and of Android. */
    internal fun clipIsSecret(): Boolean =
        ApplicationProvider.getApplicationContext<Context>().getSystemService(ClipboardManager::class.java).primaryClipDescription?.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true

    /** Where an object lies in memory, such as "@1f4821ac". Its figures are nothing that is shown. */
    private val address = Regex("@[0-9a-f]{5,8}\\b|0x[0-9a-f]+")

    /** Every word and state on the screen, also what TalkBack reads. */
    internal fun everything(): String {
        fun below(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::below)
        return rule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap(::below).joinToString("\n") { node -> node.config.joinToString("\n") { it.value.toString().replace(address, "") } }
    }

    internal fun <T> now(flow: Flow<T>): T = runBlocking { flow.first() }
    internal fun AppGraph.last(chat: String): Message = now(conversations.conversation(ConversationId(chat)))!!.last!!
}
