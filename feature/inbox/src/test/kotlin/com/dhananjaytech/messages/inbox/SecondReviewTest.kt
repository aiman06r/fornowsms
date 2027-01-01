package com.dhananjaytech.messages.inbox

import android.app.Application
import android.content.Intent
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Looper
import android.provider.Settings
import androidx.activity.FullyDrawnReporter
import androidx.activity.FullyDrawnReporterOwner
import androidx.activity.compose.LocalFullyDrawnReporterOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.test.core.app.ApplicationProvider
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.fake.FakeData
import com.dhananjaytech.messages.inbox.home.TripTicketUi
import com.dhananjaytech.messages.inbox.row.Picture
import com.dhananjaytech.messages.inbox.row.pictureOf
import com.dhananjaytech.messages.inbox.search.DayRange
import com.dhananjaytech.messages.inbox.search.SearchModel
import com.dhananjaytech.messages.inbox.text.Words
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationRepository
import com.dhananjaytech.messages.model.HomeContent
import com.dhananjaytech.messages.model.HomeRepository
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MessageRepository
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.SearchHit
import com.dhananjaytech.messages.model.SearchQuery
import com.dhananjaytech.messages.model.SearchRepository
import com.dhananjaytech.messages.model.SimFilter
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.HomeSectionKind
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import com.dhananjaytech.messages.model.settings.SwipeAction
import com.dhananjaytech.messages.model.settings.SwipeSettings
import com.dhananjaytech.messages.model.settings.TabSettings
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowApplicationPackageManager

private const val TALL = "en-rIN-w1200dp-h2600dp-xhdpi"

/** What the second review found in this module. The numbers are those of its findings. */
class SecondReviewTest : Stage() {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private fun AppSettings.locking(part: LockScope, vararg chats: String) = copy(lock = LockSettings(chats = chats.map(::ConversationId).toSet()).with(part, true))
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun words(zone: String = FakeData.ZONE) = Words(app, ZoneId.of(zone), Locale.forLanguageTag("en-IN"), false)
    private fun picture(name: String): Bitmap { shoot(name); return BitmapFactory.decodeFile(File("build/outputs/roborazzi/$name.png").path) }

    /** A page that the user can leave and open again. Its model stays, as under a chat. */
    private var here by mutableStateOf(true)
    @Composable private fun Leaves(page: @Composable () -> Unit) { val holder = rememberSaveableStateHolder(); if (here) holder.SaveableStateProvider("page", page) }
    private fun leaveAndReturn(between: () -> Unit = {}) { here = false; rule.waitForIdle(); between(); here = true; rule.waitForIdle() }

    // ---------- 1 ----------

    private fun remindLater(closeUnderSheet: Boolean, locks: Boolean): String {
        val graph = graph(Proto.copy(swipes = SwipeSettings(toLeft = SwipeAction.REMIND)).let { if (locks) it.locking(LockScope.MONEY) else it })
        val to = InboxNav(nav.openChat, nav.openMessage, nav.openSearch, nav.newMessage, nav.openArchive, nav.openStarred, nav.openBin, nav.editReminder, nav.openTabs, remindAbout = { opened += "about " + it.value })
        if (!closeUnderSheet) graph.lock.lockNow()
        home(graph, nav = to)
        val row = rule.onAllNodes(hasContentDescription("HDFC Bank", substring = true) and hasContentDescription("9:18 AM", substring = true) and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))
        rule.runOnIdle { }
        val action = row[0].fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == "Remind" }
        rule.runOnUiThread { action.action() }
        await("Another time")
        if (closeUnderSheet) { graph.lock.lockNow(); rule.waitForIdle() }
        text("Another time").performClick()
        rule.waitUntil(8_000) { opened.isNotEmpty() }
        return opened.last()
    }
    @Test @Config(qualifiers = TALL) fun aLockedPaymentIsNotHandedToTheReminder() = assertEquals("reminder null", remindLater(closeUnderSheet = false, locks = true))
    @Test @Config(qualifiers = TALL) fun aPaymentThatLocksUnderTheSheetIsNotEither() = assertEquals("reminder null", remindLater(closeUnderSheet = true, locks = true))
    @Test @Config(qualifiers = TALL) fun anOpenPaymentIs() = assertTrue(remindLater(closeUnderSheet = false, locks = false).startsWith("about "))

    // ---------- 2 ----------

    /** Many payments, then [others] other messages, in pages as the database gives them. */
    private var reads = 0
    private inner class Paged(private val base: SearchRepository, private val all: List<SearchHit>) : SearchRepository by base {
        override fun search(query: SearchQuery): Flow<PagingData<SearchHit>> {
            val found = all.filter { !query.withoutPayments || it.message.insight?.detail !is Detail.Transaction }
            return Pager(PagingConfig(40, initialLoadSize = 80, enablePlaceholders = false)) {
                object : PagingSource<Int, SearchHit>() {
                    override fun getRefreshKey(state: PagingState<Int, SearchHit>) = null
                    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, SearchHit> {
                        reads++
                        val from = params.key ?: 0
                        val to = minOf(from + params.loadSize, found.size)
                        return LoadResult.Page(found.subList(from, to), null, to.takeIf { it < found.size })
                    }
                }
            }.flow
        }
        override fun count(query: SearchQuery): Flow<Int> = flowOf(all.size)
        override suspend fun all(query: SearchQuery) = all.associate { it.message.id to it.message.conversationId }
    }
    private fun paged(settings: AppSettings, payments: Int, others: Int): AppGraph {
        val base = graph(settings)
        val payment = base.chat("t3")!!.last!!
        val plain = base.chat("t5")!!.last!!
        val all = List(payments) { SearchHit(payment.copy(id = MessageId("p$it")), "HDFC Bank") } + List(others) { SearchHit(plain.copy(id = MessageId("o$it"), body = "Plain number $it."), "Rohan Kulkarni") }
        return object : AppGraph by base { override val search: SearchRepository = Paged(base.search, all) }
    }

    /** Paging itself reads on when the lock leaves nothing of a page, so the search never hangs. But it read every page of payments before the first result. */
    @Test fun aSearchReadsNoPaymentsWhileMoneyIsLocked() {
        val graph = paged(Proto.locking(LockScope.MONEY), payments = 400, others = 1)
        graph.lock.lockNow()
        show { SearchScreen(graph, list) }
        rule.onNode(hasSetTextAction()).performTextInput("a")
        await("Plain number 0.", true)
        assertEquals(1, reads)
    }

    @Test fun allResultsNeverPromisesOnlyTheLoadedPage() {
        val graph = paged(Proto.locking(LockScope.MONEY), payments = 0, others = 300)
        graph.lock.lockNow()
        show { SearchScreen(graph, list) }
        rule.onNode(hasSetTextAction()).performTextInput("a")
        await("Plain number 0.", true)
        rule.onAllNodes(hasContentDescription("Plain number 1.", substring = true)).onFirst().performTouchInput { longClick() }
        await("1 selected")
        shoot("search_all_results")
        rule.onNodeWithText("All results").performClick()
        await("300 selected")
        rule.onNodeWithText("Clear").assertExists()
    }

    @Test fun allForANewQueryDoesNotKeepTheOldTotal() {
        val small = paged(Proto.locking(LockScope.MONEY), 0, 1)
        val large = paged(Proto, 0, 300)
        val graph = object : AppGraph by small {
            override val search = object : SearchRepository by small.search {
                private fun store(query: SearchQuery) = if (query.text == "a") small.search else large.search
                override fun search(query: SearchQuery) = store(query).search(query)
                override suspend fun all(query: SearchQuery) = store(query).all(query)
            }
        }
        graph.lock.lockNow()
        show { SearchScreen(graph, list) }
        rule.onNode(hasSetTextAction()).performTextInput("a")
        await("Plain number 0.", true)
        rule.onAllNodes(hasContentDescription("Plain number 0.", substring = true)).onFirst().performTouchInput { longClick() }
        await("1 selected")
        rule.onNodeWithText("All", substring = true).performClick()
        await("Clear")
        say("Stop selecting").performClick()
        rule.onNode(hasSetTextAction()).performTextInput("b")
        await("Plain number 1.", true)
        rule.onAllNodes(hasContentDescription("Plain number 1.", substring = true)).onFirst().performTouchInput { longClick() }
        await("1 selected")
        rule.onNodeWithText("Clear").assertDoesNotExist()
    }

    /** "All" stopped at 2,000 results and then offered Clear, as if everything was picked. */
    @Test fun allPicksEveryResult() {
        show { SearchScreen(paged(AppSettings(startDone = true), payments = 0, others = 2_600), list) }
        rule.onNode(hasSetTextAction()).performTextInput("a")
        await("Plain number 0.", true)
        rule.onAllNodes(hasContentDescription("Plain number 1.", substring = true)).onFirst().performTouchInput { longClick() }
        await("1 selected")
        rule.onNodeWithText("All 2600").performClick()
        await("2600 selected")
        rule.onNodeWithText("Clear").assertExists()
    }

    // ---------- 5 ----------

    @Test fun theResultsStayWhereTheyWere() {
        val graph = paged(Proto, payments = 0, others = 60)
        show { Leaves { SearchScreen(graph, list) } }
        rule.onNode(hasSetTextAction()).performTextInput("a")
        await("Plain number 0.", true)
        val vertical = rule.onNode(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        vertical.performScrollToIndex(30)
        await("Plain number 31.", true)
        leaveAndReturn()
        await("Plain number 31.", true)
        // A new question starts at the top.
        rule.onNode(hasSetTextAction()).performTextInput("b")
        await("Plain number 0.", true)
    }

    // ---------- 9 ----------

    @Test fun thePersonSheetDoesNotShowWhatALockedChatIsAbout() {
        val base = graph(Proto.locking(LockScope.CHOSEN_CHATS, "t6"))
        val chats = OwnChats(base.conversations) { it }
        chats.all.value = chats.all.value.filter { it.id.value == "t6" }
        val graph = base.with(chats)
        graph.lock.lockNow()
        show { SearchScreen(graph, list) }
        rule.waitForIdle()
        text("Person").performClick()
        await("Amazon")
        val parcel = picture("person_locked")
        val code = base.chat("t1")!!.last!!.insight
        chats.all.update { list -> list.map { it.copy(last = it.last!!.copy(insight = code)) } }
        repeat(8) { Thread.sleep(25); rule.waitForIdle() }
        assertTrue("the picture tells a parcel from a code", parcel.sameAs(picture("person_locked_code")))
    }

    @Test @Config(qualifiers = TALL) fun aChatThatMovedAndWasLockedTakesItsCardAlong() {
        val base = graph(Proto.locking(LockScope.CHOSEN_CHATS, "other"))
        val moved = MutableStateFlow(false)
        val messages = object : MessageRepository by base.messages {
            override fun message(id: MessageId): Flow<Message?> = combine(base.messages.message(id), moved) { m, to -> if (to && m?.conversationId?.value == "t6") m.copy(conversationId = ConversationId("t6-new")) else m }
        }
        val graph = object : AppGraph by base { override val messages: MessageRepository = messages }
        fun cards() = rule.onAllNodesWithText("Desk lamp", useUnmergedTree = true).fetchSemanticsNodes().size
        home(graph)
        rule.waitUntil(8_000) { cards() == 1 }
        moved.value = true
        repeat(8) { Thread.sleep(25); rule.waitForIdle() }
        runBlocking { graph.settings.update { it.locking(LockScope.CHOSEN_CHATS, "t6-new") } }
        graph.lock.lockNow()
        rule.waitUntil(8_000) { cards() == 0 }
    }

    // ---------- 10 ----------

    private class Travels(@Volatile var time: Long = FakeData.NOW, @Volatile override var zone: String = FakeData.ZONE) : AppClock { override fun now() = time }
    private fun travelling(): Pair<AppGraph, Travels> = graph().let { base -> Travels().let { clock -> object : AppGraph by base { override val clock: AppClock = clock } to clock } }
    private fun tell(action: String) { app.sendBroadcast(Intent(action)); idle(); rule.waitForIdle() }

    @Test @Config(qualifiers = TALL) fun homeFollowsAnotherTimeZone() {
        val (graph, clock) = travelling()
        home(graph)
        await("9:18 AM", true)
        clock.zone = "Asia/Dubai"
        tell(Intent.ACTION_TIMEZONE_CHANGED)
        await("7:48 AM", true)
    }

    @Test @Config(qualifiers = TALL) fun homeFollowsTheClockFormatOfThePhone() {
        home()
        await("9:18 AM", true)
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
        tell(Intent.ACTION_TIME_CHANGED)
        await("09:18", true)
    }

    @Test @Config(qualifiers = TALL) fun homeFollowsAClockThatWasSet() {
        val (graph, clock) = travelling()
        home(graph)
        await("Select, Today")
        clock.time += 86_400_000L
        tell(Intent.ACTION_TIME_CHANGED)
        await("Select, Yesterday")
    }

    @Test fun theDaysOfASearchFollowTheTimeZone() {
        val model = SearchModel(graph(), null)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val day = LocalDate.of(2026, 12, 25)
        model.speak(words(), day)
        model.change { it.copy(days = DayRange(day, day)) }
        scope.launch { model.query.collect { } }
        fun from(zone: String) = day.atStartOfDay(ZoneId.of(zone)).toInstant().toEpochMilli()
        rule.waitUntil(8_000) { idle(); model.query.value.from == from(FakeData.ZONE) }
        model.speak(words("Asia/Dubai"), day)
        rule.waitUntil(8_000) { idle(); model.query.value.from == from("Asia/Dubai") }
        scope.cancel()
    }

    // ---------- 11 ----------

    @Test @Config(qualifiers = TALL) fun theSwitchForBoldRowsWorksAtOnce() {
        val chats = OwnChats(graph().conversations) { if (it.id.value == "t12") it.copy(unreadCount = 2) else it }
        memory().edit().putString("seen", chats.all.value.mapNotNull { it.last?.id?.value }.joinToString("\n")).commit()
        val graph = graph().with(chats)
        home(graph)
        fun weight(): Int = rule.onAllNodesWithText("Swiggy", useUnmergedTree = true).fetchSemanticsNodes().first().let { node ->
            val found = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action!!(found)
            found.first().layoutInput.style.fontWeight?.weight ?: 400
        }
        val seen = weight()
        runBlocking { graph.settings.update { s -> s.copy(screens = s.screens.copy(inbox = s.screens.inbox.copy(boldUntilSeen = false))) } }
        rule.waitUntil(8_000) { weight() > seen }
    }

    @Test fun aNewNameReachesTheStarredList() {
        val base = graph()
        runBlocking { base.messages.apply(setOf(MessageId("m6")), MessageAction.STAR) }
        val name = MutableStateFlow("Amazon")
        val chats = object : ConversationRepository by base.conversations {
            override fun conversation(id: ConversationId): Flow<Conversation?> = combine(base.conversations.conversation(id), name) { c, n -> if (c?.id?.value == "t6") c.copy(title = n) else c }
        }
        show { Leaves { StarredScreen(base.with(chats), list) } }
        await("Amazon", true)
        leaveAndReturn { name.value = "Parcel shop" }
        await("Parcel shop", true)
    }

    @Test fun aTripThatIsOverLeavesTheTopOfHome() {
        val base = graph()
        val reminder = runBlocking { base.reminders.reminder(ReminderId("r3")).first()!! }
        val end = (reminder.detail as Detail.Trip).arrivesAt!!
        val began = System.nanoTime()
        val clock = object : AppClock { override val zone = FakeData.ZONE; override fun now() = end - 2_500 + (System.nanoTime() - began) / 1_000_000 }
        val section = base.settings.settings.value.home.sections.first { it.kind == HomeSectionKind.TRIPS }
        val home = object : HomeRepository { override fun content(sim: SimFilter): Flow<List<HomeContent>> = flowOf(listOf(HomeContent.Trips(section, listOf(reminder)))) }
        val model = InboxModel(object : AppGraph by base { override val clock: AppClock = clock; override val home: HomeRepository = home })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        model.speak(words(), LocalDate.of(2026, 12, 26))
        scope.launch { model.sections.collect { } }
        fun ticket() = model.sections.value?.any { it is TripTicketUi }
        rule.waitUntil(2_400) { idle(); ticket() == true }
        rule.waitUntil(8_000) { idle(); ticket() == false }
        scope.cancel()
    }

    @Test @Config(qualifiers = TALL) fun talkBackHearsThatACodeIsOver() {
        val base = graph()
        val clock = Travels()
        val ends = FakeData.NOW + 3_000
        // The chat of the ticket is left out of the list, so another row gets a code.
        val chats = OwnChats(base.conversations) { c ->
            if (c.id.value != "t5") c else c.last!!.let { m -> c.copy(kind = com.dhananjaytech.messages.model.ConversationKind.COMPANY, last = m.copy(insight = base.chat("t1")!!.last!!.insight!!.let { i -> i.copy(detail = (i.detail as Detail.Otp).copy(code = "775533", expiresAt = ends)) })) }
        }
        home(object : AppGraph by base { override val conversations: ConversationRepository = chats; override val clock: AppClock = clock })
        fun said() = rule.onAllNodes(hasContentDescription("7 7 5 5 3 3", substring = true)).fetchSemanticsNodes().first().config.getOrNull(SemanticsProperties.ContentDescription)!!.joinToString()
        val live = said()
        clock.time = ends + 1
        rule.mainClock.advanceTimeBy(5_000)
        rule.waitForIdle()
        rule.waitUntil(8_000) { said() != live }
    }

    // ---------- 12 ----------

    @Test fun aTabWithOnlyPinnedChatsIsFullyDrawn() {
        val base = graph(Proto.copy(tabs = TabSettings(start = CategoryId.PERSONAL)))
        val chats = OwnChats(base.conversations) { if (it.category == CategoryId.PERSONAL) it.copy(pinned = true) else it }
        val reporter = FullyDrawnReporter({ it.run() }) { }
        val owner = object : FullyDrawnReporterOwner { override val fullyDrawnReporter = reporter }
        show { CompositionLocalProvider(LocalFullyDrawnReporterOwner provides owner) { InboxScreen(base.with(chats), nav, contentPadding = bars) } }
        await("Rohan Kulkarni", true)
        // The rows can answer after the pinned chats. They come through the main thread, so it must run while the test waits.
        rule.waitUntil(8_000) { rule.waitForIdle(); reporter.isFullyDrawnReported }
    }

    // ---------- 15 ----------

    @Test @Config(shadows = [Asked::class]) fun thePackageManagerIsNotAskedOnTheMainThread() {
        Asked.onMain = 0
        home()
        assertEquals(0, Asked.onMain)
    }

    @Implements(className = "android.app.ApplicationPackageManager", isInAndroidSdk = false)
    class Asked : ShadowApplicationPackageManager() {
        @Implementation public override fun getPackageInfo(packageName: String?, flags: Int): PackageInfo? {
            if (Looper.getMainLooper().isCurrentThread && Throwable().stackTrace.any { it.className.startsWith("com.dhananjaytech.messages.inbox.home") }) onMain++
            return super.getPackageInfo(packageName, flags)
        }
        companion object { @Volatile var onMain = 0 }
    }

    // ---------- the picture of a booking ----------

    @Test fun aFilmIsNoVisitToTheDoctor() {
        val chat = graph().chat("t16")!!
        fun icon(event: Detail.Event, kind: MessageKind) = (pictureOf(chat.copy(last = chat.last!!.let { it.copy(insight = it.insight!!.copy(kind = kind, detail = event)) }), null) as Picture.Icon).icon
        val film = Detail.Event("The Last Monsoon", "Screen 3", null, listOf("F11"), null)
        assertEquals("stored before the type was known", CategoryIcon.Entertainment.ref, icon(film, MessageKind.APPOINTMENT))
        fun typed(type: Detail.Event.Type) = icon(film.copy(seats = emptyList(), type = type), MessageKind.APPOINTMENT)
        assertEquals(CategoryIcon.Entertainment.ref, typed(Detail.Event.Type.FILM))
        assertEquals(CategoryIcon.Health.ref, typed(Detail.Event.Type.DOCTOR))
        assertEquals(LineIcons.Calendar.ref, typed(Detail.Event.Type.SERVICE))
        assertEquals(LineIcons.Calendar.ref, typed(Detail.Event.Type.TABLE))
    }
}
