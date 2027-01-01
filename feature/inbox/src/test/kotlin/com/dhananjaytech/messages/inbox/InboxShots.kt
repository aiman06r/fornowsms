package com.dhananjaytech.messages.inbox

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.paging.PagingData
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import com.dhananjaytech.messages.design.theme.ListDensity as Density
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.design.theme.toSpec
import com.dhananjaytech.messages.testing.assertSizes
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Sim
import com.dhananjaytech.messages.model.SimRepository
import com.dhananjaytech.messages.model.SystemRepository
import com.dhananjaytech.messages.model.SystemState
import com.dhananjaytech.messages.model.settings.HomeSectionKind
import com.dhananjaytech.messages.model.settings.ListDensity
import com.dhananjaytech.messages.model.settings.SectionSize
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.design.theme.RowStyle
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.ConversationKind
import com.dhananjaytech.messages.model.ConversationRepository
import com.dhananjaytech.messages.model.IndexPhase
import com.dhananjaytech.messages.model.IndexState
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.settings.CodeGrouping
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import com.dhananjaytech.messages.model.settings.Side
import com.dhananjaytech.messages.model.settings.TabStyle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.robolectric.annotation.Config

/** Pictures of every screen. */
class InboxShots : Stage() {
    /** What a new user sees: the settings of the app as they ship. */
    private fun shipped(spec: DesignSpec, name: String, text: Float = 1f) {
        val settings = AppSettings(startDone = true)
        val look = settings.look.toSpec(night = false)
        home(FakeAppGraph(settings = settings), look.copy(mode = spec.mode, motion = spec.motion, textScale = look.textScale * text))
        rule.assertSizes()
        shoot(name)
    }
    @Test fun home() = shipped(Light, "inbox")
    @Test fun homeDark() = shipped(Dark, "inbox_dark")
    @Test fun homeLarger() = shipped(Light, "inbox_130", 1.3f)
    @Test fun homeBlack() { home(graph(), Black); shoot("inbox_black") }
    @Test fun homeBig() { home(graph(), Big, "Today"); shoot("inbox_big") }
    @Test fun homeWithSimNames() { home(graph()); shoot("inbox_names") }
    @Test @Config(qualifiers = "en-rIN-w320dp-h640dp-xhdpi") fun homeNarrow() { home(graph(), waitFor = "Today"); shoot("inbox_320") }
    @Test @Config(qualifiers = "en-rIN-w844dp-h390dp-land-xhdpi") fun homeLandscape() { home(graph(), waitFor = "482 916"); await("Today"); shoot("inbox_land") }
    @Test fun homeOneLine() { home(graph(Proto.copy(look = Proto.look.copy(density = ListDensity.ONE_LINE))), Light.copy(density = Density.OneLine)); shoot("inbox_oneline") }

    @Test @Config(qualifiers = "en-rIN-w390dp-h2000dp-xhdpi") fun homeLarge() {
        val kinds = listOf(HomeSectionKind.CODE_TICKET, HomeSectionKind.BILLS, HomeSectionKind.TRIPS, HomeSectionKind.PARCELS, HomeSectionKind.PINNED)
        home(graph(kinds.fold(Proto) { s, kind -> s.section(kind, size = SectionSize.LARGE) }.section(HomeSectionKind.SHORTCUTS)))
        shoot("inbox_large")
    }

    @Test @Config(qualifiers = "en-rIN-w390dp-h2000dp-xhdpi") fun homeOwnRows() {
        val s = Proto.section(HomeSectionKind.REMINDERS, size = SectionSize.SMALL).section(HomeSectionKind.BALANCES).section(HomeSectionKind.UNREAD).section(HomeSectionKind.SHORTCUTS, size = SectionSize.LARGE)
        home(graph(s.copy(home = s.home.copy(sectionsInOneRow = false))))
        shoot("inbox_rows")
    }

    @Test fun oneSim() {
        val base = graph()
        val one = object : com.dhananjaytech.messages.model.AppGraph by base {
            override val sims = object : SimRepository by base.sims { override val sims = MutableStateFlow(base.sims.sims.value.take(1)) as kotlinx.coroutines.flow.StateFlow<List<Sim>> }
        }
        home(one)
        shoot("inbox_one_sim")
    }

    @Test fun empty() {
        val graph = graph()
        val all = (graph.ids() + graph.ids(category = CategoryId.SPAM)).toTypedArray()
        graph.does(ConversationAction.DELETE, *all)
        graph.does(ConversationAction.DELETE_FOREVER, *all)
        runBlocking { (1..8).forEach { graph.reminders.delete(com.dhananjaytech.messages.model.ReminderId("r$it")) } }
        graph.system.current.value = SystemState(isDefaultSmsApp = false, granted = emptySet(), batteryUnrestricted = null)
        home(graph, waitFor = "Not your default SMS app")
        shoot("empty")
    }

    @Test fun notDefault() {
        val graph = graph()
        graph.system.current.value = graph.system.current.value.copy(isDefaultSmsApp = false)
        home(graph)
        shoot("inbox_not_default")
    }

    @Test fun moveSheet() {
        home()
        rule.onNodeWithText("Rohan Kulkarni", useUnmergedTree = true).performTouchInput { longClick() }
        await("1 selected")
        text("Move").performClick()
        await("Move Rohan Kulkarni")
        shoot("move")
    }

    @Test fun cardSheet() {
        home()
        rule.onAllNodesWithText("Pune to Mumbai CSMT", useUnmergedTree = true).onFirst().performTouchInput { longClick() }
        await("Hide")
        shoot("card_options")
    }

    @Test fun paidQuestion() {
        home(asking(graph()))
        strip("Paid?")
        text("Paid?").performClick()
        await("Is Tata Power paid?")
        shoot("paid_question")
    }

    private fun found(spec: com.dhananjaytech.messages.design.theme.DesignSpec, name: String) {
        show(spec) { SearchScreen(graph(), list) }
        rule.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("cake")
        await("1 message")
        shoot(name)
    }
    private fun foundLocked(spec: DesignSpec, name: String, word: String = "Rs") {
        val graph = graph(Proto.copy(lock = LockSettings().with(LockScope.MONEY, true)))
        graph.lock.lockNow()
        show(spec) { SearchScreen(graph, list) }
        rule.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput(word)
        await("Money is locked")
        await(if (word == "Rs") "Loan offer" else "Nothing found", true)
        shoot(name)
    }
    @Test fun searchMoneyLocked() = foundLocked(Light, "search_locked")
    @Test fun searchMoneyLockedNothing() = foundLocked(Dark, "search_locked_none", "DMART")
    @Test @Config(qualifiers = "en-rIN-w320dp-h844dp-xhdpi") fun searchMoneyLockedBig() = foundLocked(Big, "search_locked_big")
    @Test fun searchFound() = found(Light, "search_word")
    @Test fun searchFoundDark() = found(Dark, "search_word_dark")
    @Test fun searchFoundBig() = found(Big, "search_word_big")

    private fun kept() = graph().also { g -> g.does(ConversationAction.ARCHIVE, "t17", "t14", "t12"); g.does(ConversationAction.DELETE, "t1", "t12", "t18") }
    @Test fun binBig() { show(Big) { BinScreen(kept(), list) }; await("Loan offer", true); shoot("bin_big") }
    @Test fun binEmpty() { show { BinScreen(graph(), list) }; await("The bin is empty"); shoot("bin_empty") }

    // ---------- the settings of Look and Developer Options ----------

    @Test fun homeOwnChoices() {
        val s = Proto.copy(
            otp = Proto.otp.copy(grouping = CodeGrouping.PAIRS),
            screens = Proto.screens.copy(inbox = Proto.screens.inbox.copy(tabsAtBottom = true, buttonSide = Side.START, searchInHeader = false, relativeTime = true, tabStyle = TabStyle.ICON)),
            home = Proto.home.copy(
                sectionsInOneRow = false, columns = 2,
                sections = Proto.home.sections.map {
                    when (it.kind) {
                        HomeSectionKind.CODE_TICKET -> it.copy(size = SectionSize.SMALL, colour = 0xFF0E8F8E.toInt())
                        HomeSectionKind.BILLS -> it.copy(title = "To pay", colour = 0xFFC2571A.toInt(), count = 4)
                        HomeSectionKind.PINNED -> it.copy(title = "Close to me")
                        else -> it
                    }
                },
            ),
        )
        home(graph(s), waitFor = "Today")
        shoot("inbox_choices")
    }

    @Test fun aTabWithItsOwnSize() {
        home(graph(Proto.copy(tabs = Proto.tabs.copy(density = mapOf(CategoryId.ALL to ListDensity.ONE_LINE)))))
        shoot("inbox_tab_size")
    }

    @Test fun ownCards() { home(graph(), Light.copy(rowStyle = RowStyle.OwnCards)); shoot("inbox_own_cards") }

    // ---------- with the app's own bottom dock ----------

    private fun docked(spec: DesignSpec, name: String, pick: Boolean = false) {
        inDock(spec = spec)
        if (pick) {
            rule.onNodeWithText("Rohan Kulkarni", useUnmergedTree = true).performTouchInput { longClick() }
            await(chip("Unread"))
            awaitPicking()
        }
        shoot(name)
    }
    @Test fun dockLight() = docked(Light, "dock")
    @Test fun dockDark() = docked(Dark, "dock_dark")
    @Test fun dockSelect() = docked(Light, "dock_select", pick = true)

    // ---------- other languages, long words, no permission ----------

    /** Invented messages in other scripts, and words without end. */
    private class Scripts(private val base: ConversationRepository, now: Long) : ConversationRepository by base {
        private fun chat(n: Int, title: String, body: String, kind: ConversationKind = ConversationKind.PERSON, unread: Int = 0, now: Long) = ConversationId("s$n").let { id ->
            Conversation(id, title, kind, emptyList(), emptyList(), null, CategoryId.PERSONAL, unreadCount = unread, last = Message(MessageId("sm$n"), id, "+91 90000 0000$n", body, now - n * 1_700_000L))
        }
        private val chats = listOf(
            chat(1, "सुनीता काकी", "आज शाम को मंदिर चलेंगे? सात बजे तैयार रहना।", unread = 2, now = now),
            chat(2, "கார்த்திக் சுப்பிரமணியன்", "நாளை காலை பத்து மணிக்கு சந்திப்போம். மறக்க வேண்டாம்!", now = now),
            chat(3, "Shree Siddhivinayak Cooperative Housing Society Maintenance Committee", "Donaudampfschifffahrtsgesellschaftskapitänsmützenabzeichen ".repeat(5), ConversationKind.COMPANY, 128, now),
            chat(4, "محمد الأنصاري", "سأصل بعد نصف ساعة، انتظرني عند الباب", now = now),
            chat(5, "रोहित 🎉🎂", "👍🏽👍🏽👍🏽", now = now),
        )
        override fun paged(filter: ConversationFilter): Flow<PagingData<Conversation>> = flowOf(PagingData.from(chats))
        override fun top(filter: ConversationFilter, limit: Int): Flow<List<Conversation>> = flowOf(if (filter.pinned == true) emptyList() else chats.take(limit))
        override fun count(filter: ConversationFilter): Flow<Int> = flowOf(chats.size)
        override fun marks(filter: ConversationFilter) = super<ConversationRepository>.marks(filter)
    }

    /** Companies whose names begin alike and whose messages have no picture of their own. */
    private class Alike(private val base: ConversationRepository, now: Long) : ConversationRepository by base {
        private val chats = listOf("State Bank of India", "SBI Card", "Star Health", "Swiggy", "Spencer's Retail", "Sulekha", "Airtel", "Air India", "Ajio", "AK-SCHOOL", "Axis Bank", "महावितरण", "56161").mapIndexed { n, title ->
            val id = ConversationId("a$n")
            Conversation(id, title, ConversationKind.COMPANY, emptyList(), emptyList(), null, if (n % 2 == 0) CategoryId.SERVICES else CategoryId.PERSONAL, last = Message(MessageId("am$n"), id, "VM-TEST$n-S", "Your request has been received.", now - n * 600_000L))
        }
        override fun paged(filter: ConversationFilter): Flow<PagingData<Conversation>> = flowOf(PagingData.from(chats))
        override fun top(filter: ConversationFilter, limit: Int): Flow<List<Conversation>> = flowOf(if (filter.pinned == true) emptyList() else chats.take(limit))
        override fun count(filter: ConversationFilter): Flow<Int> = flowOf(chats.size)
        override fun marks(filter: ConversationFilter) = super<ConversationRepository>.marks(filter)
    }
    private fun alike(spec: com.dhananjaytech.messages.design.theme.DesignSpec, name: String) {
        val base = graph(HomeSectionKind.entries.fold(Proto) { s, kind -> s.section(kind, on = false) })
        home(object : AppGraph by base { override val conversations: ConversationRepository = Alike(base.conversations, base.clock.now()) }, spec, waitFor = "Star Health")
        shoot(name)
    }
    @Test fun companiesThatBeginAlike() = alike(Light, "inbox_letters")
    @Test fun companiesThatBeginAlikeDark() = alike(Dark, "inbox_letters_dark")

    @Test fun locked() {
        val lock = LockSettings(chats = setOf(ConversationId("t5"), ConversationId("t6"))).with(LockScope.MONEY, true).with(LockScope.CHOSEN_CHATS, true)
        val graph = graph(Proto.copy(lock = lock))
        graph.lock.lockNow()
        home(graph)
        shoot("inbox_locked")
    }

    private fun scripts(): AppGraph {
        val base = graph(HomeSectionKind.entries.fold(Proto) { s, kind -> s.section(kind, on = false) })
        return object : AppGraph by base { override val conversations: ConversationRepository = Scripts(base.conversations, base.clock.now()) }
    }

    @Test fun otherScripts() { home(scripts(), waitFor = "सुनीता काकी"); shoot("inbox_scripts") }
    @Test fun otherScriptsBig() { home(scripts(), Big, waitFor = "सुनीता काकी"); shoot("inbox_scripts_big") }
    @Test fun rightToLeft() {
        val graph = graph()
        show { CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { InboxScreen(graph, nav, contentPadding = bars) } }
        await("Rohan Kulkarni", true)
        shoot("inbox_rtl")
    }
    @Test @Config(qualifiers = "hi-rIN-w390dp-h844dp-xhdpi") fun hindiDates() { home(graph()); shoot("inbox_hi") }

    @Test fun noPermission() {
        val graph = graph()
        graph.system.current.value = graph.system.current.value.copy(granted = emptySet())
        home(graph)
        shoot("inbox_no_permission")
    }

    @Test fun reading() {
        val base = graph()
        val busy = object : SystemRepository by base.system { override val index = MutableStateFlow(IndexState(IndexPhase.FIRST_READ, 41_200, 100_000)) }
        home(object : AppGraph by base { override val system: SystemRepository = busy }, waitFor = "Sorting 41,200 of 1,00,000 messages")
        await("Rohan Kulkarni", true)
        shoot("inbox_reading")
    }
}
