package com.dhananjaytech.messages.inbox.home

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.TargetedFlingBehavior
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.paging.compose.collectAsLazyPagingItems
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.CategoryRail
import com.dhananjaytech.messages.design.component.HOME_SIM_TEXT
import com.dhananjaytech.messages.design.component.HomeHeader
import com.dhananjaytech.messages.design.component.PageHeader
import com.dhananjaytech.messages.design.component.RailState
import com.dhananjaytech.messages.design.component.RailTab
import com.dhananjaytech.messages.design.component.RoundButton
import com.dhananjaytech.messages.design.component.SimSwitch
import com.dhananjaytech.messages.design.component.ToastHost
import com.dhananjaytech.messages.design.component.ToastState
import com.dhananjaytech.messages.design.component.cardSurface
import com.dhananjaytech.messages.design.component.chatBackdrop
import com.dhananjaytech.messages.design.component.composeExpandsOn
import com.dhananjaytech.messages.design.component.rememberRailState
import com.dhananjaytech.messages.design.component.rememberScrollToStart
import com.dhananjaytech.messages.design.component.rememberToastState
import com.dhananjaytech.messages.design.component.sky
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.glass.BarAction
import com.dhananjaytech.messages.design.glass.DockButton
import com.dhananjaytech.messages.design.glass.DockContent
import com.dhananjaytech.messages.design.glass.GlassActionBar
import com.dhananjaytech.messages.design.glass.LocalDock
import com.dhananjaytech.messages.design.glass.glassBarTop
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.AppMotion
import com.dhananjaytech.messages.design.motion.ConfettiBurst
import com.dhananjaytech.messages.design.motion.FlightLayer
import com.dhananjaytech.messages.design.motion.PaperBits
import com.dhananjaytech.messages.design.motion.rememberFlightDeck
import com.dhananjaytech.messages.design.motion.shared
import com.dhananjaytech.messages.design.phone.TellWhenFull
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.ListDensity as RowSize
import com.dhananjaytech.messages.design.theme.MotionPart
import com.dhananjaytech.messages.inbox.InboxModel
import com.dhananjaytech.messages.inbox.InboxNav
import com.dhananjaytech.messages.inbox.R
import com.dhananjaytech.messages.inbox.common.HomeMemory
import com.dhananjaytech.messages.inbox.common.copy
import com.dhananjaytech.messages.inbox.common.dial
import com.dhananjaytech.messages.inbox.common.rememberDefaultAppRequest
import com.dhananjaytech.messages.inbox.common.rememberSmsPermissionRequest
import com.dhananjaytech.messages.inbox.densityOf
import com.dhananjaytech.messages.inbox.row.Fact
import com.dhananjaytech.messages.inbox.row.LocalLocks
import com.dhananjaytech.messages.inbox.row.RowUi
import com.dhananjaytech.messages.inbox.row.SwipeSetup
import com.dhananjaytech.messages.inbox.row.styles
import com.dhananjaytech.messages.inbox.select.Pick
import com.dhananjaytech.messages.inbox.select.PickChips
import com.dhananjaytech.messages.inbox.select.Picks
import com.dhananjaytech.messages.inbox.select.SelectHeader
import com.dhananjaytech.messages.inbox.text.Words
import com.dhananjaytech.messages.inbox.text.rememberWords
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.AppPermission
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.HomeShortcut
import com.dhananjaytech.messages.model.MoneyEntry
import com.dhananjaytech.messages.model.SimFilter
import com.dhananjaytech.messages.model.settings.HomeLayoutSettings
import com.dhananjaytech.messages.model.settings.HomeSection
import com.dhananjaytech.messages.model.settings.HomeSectionKind
import com.dhananjaytech.messages.model.settings.ListDensity
import com.dhananjaytech.messages.model.settings.NotifyMode
import com.dhananjaytech.messages.model.settings.TabSettings
import com.dhananjaytech.messages.model.settings.TabStyle
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

private val Edge = 12.dp

/** What lies over Home. One at a time. */
internal sealed interface Over {
    data class Section(val kind: HomeSectionKind) : Over
    /** [payment]: the newest message of the one row, when it is about money that moved. */
    data class Move(val ids: Set<ConversationId>, val row: RowUi?, val payment: MoneyEntry?) : Over
    data class Remind(val row: RowUi) : Over
    data class Paid(val card: CardUi) : Over
    data object Tabs : Over
    data class Tab(val id: CategoryId) : Over
    data class More(val ids: Set<ConversationId>, val pinned: Boolean, val muted: Boolean) : Over
    data object Scheduled : Over
}

/** Home: header, tabs, and one list for every tab. */
@Composable
internal fun Home(
    graph: AppGraph, nav: InboxNav, modifier: Modifier, contentPadding: PaddingValues, scrollToTop: Flow<Unit>, onScrolled: (Boolean) -> Unit,
    model: InboxModel = LocalContext.current.let { context -> viewModel { InboxModel(graph, HomeMemory.of(context)) } },
) {
    val settings by model.settings.collectAsStateWithLifecycle()
    val (words, today) = rememberWords(graph.clock, settings.language.use24Hour)
    model.speak(words, today)
    val found = model.tabs.collectAsStateWithLifecycle().value
    val since by model.since.collectAsStateWithLifecycle()
    if (found == null) {
        Ahead(model)
        val photo = settings.look.homePhoto
        val ground = if (photo == null) Modifier.sky() else Modifier.background(AppTheme.colors.background).chatBackdrop(photo)
        return Column(modifier.fillMaxSize().then(ground).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
            PageHeader(stringResource(DesignR.string.common_messages), Modifier.headerVeil(rememberVeil(photo)))
            SkeletonCard(Modifier.padding(horizontal = Edge))
        }
    }
    HomeBody(graph, nav, modifier, contentPadding, scrollToTop, onScrolled, model, found, words, since ?: Long.MAX_VALUE)
}

/** Asks for the first page while the tabs are still read, not after them. Nothing here is drawn. */
@Composable
private fun Ahead(model: InboxModel) {
    val page = remember(model) { model.firstPage() }
    page.items.collectAsLazyPagingItems()
    page.count.collectAsStateWithLifecycle()
    if (page.home) model.sections.collectAsStateWithLifecycle()
}

@Composable
private fun HomeBody(
    graph: AppGraph, nav: InboxNav, modifier: Modifier, contentPadding: PaddingValues, scrollToTop: Flow<Unit>, onScrolled: (Boolean) -> Unit, model: InboxModel, tabs: List<TabUi>, words: Words, /** When the app was installed. */ since: Long,
) {
    val settings by model.settings.collectAsStateWithLifecycle()
    val system by graph.system.state.collectAsStateWithLifecycle()
    // Not read here: during the first read it changes many times in a second.
    val index = graph.system.index.collectAsStateWithLifecycle()
    val sims by model.sims.collectAsStateWithLifecycle()
    val sim by model.sim.collectAsStateWithLifecycle()
    val inbox = settings.screens.inbox
    val motion = AppTheme.motion
    val colors = AppTheme.colors
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val haptics = AppTheme.haptics
    val toast = rememberToastState()
    val selection = model.selection
    TellWhenFull(model.writes, toast)

    val pager = rememberPagerState(remember { settings.tabs.firstPage(tabs) }) { tabs.size }
    val change = remember(pager) { Animatable(1f) }
    LaunchedEffect(pager, motion.off) {
        if (motion.off && pager.isScrollInProgress) pager.scrollToPage(pager.targetPage)
        snapshotFlow { pager.isScrollInProgress }.collect { if (it && change.isRunning) change.snapTo(1f) }
    }
    val arriving = Modifier.graphicsLayer { alpha = if (motion.off || !change.isRunning || pager.isScrollInProgress) 1f else change.value }
    val tabNow = tabs[pager.settledPage.coerceIn(0, tabs.lastIndex)]
    val lists = remember { mutableStateMapOf<CategoryId, ListPlace>() }
    val rail = rememberRailState()
    val flight = rememberFlightDeck()
    var over by remember { mutableStateOf<Over?>(null) }

    LaunchedEffect(tabNow.id) { model.remember(tabNow.id) }

    val askRole = rememberDefaultAppRequest(graph)
    val askSms = rememberSmsPermissionRequest(graph)
    val access = when {
        !system.isDefaultSmsApp -> Access.NOT_DEFAULT
        AppPermission.SMS !in system.granted -> Access.NO_PERMISSION
        else -> Access.FINE
    }

    val to by rememberUpdatedState(nav)
    val allTabs by rememberUpdatedState(tabs)
    val tabsNow = remember { { allTabs } }
    val pnrCopied = stringResource(R.string.inbox_pnr_copied)
    val currentMotion by rememberUpdatedState(motion)
    val actions = remember(model, context) { HomeActions(model, graph.clock, { to }, context, scope, toast, rail, pnrCopied, { over = it }) { tab -> scope.launch { pager.go(allTabs.indexOfFirst { it.id == tab }, currentMotion, change, rail) } } }
    actions.haptic = { haptics.tick() }
    actions.request = when (access) {
        Access.FINE -> null
        Access.NOT_DEFAULT -> askRole
        Access.NO_PERMISSION -> askSms
    }

    // A moved message flies to its tab and the tab gives a little.
    fun move(ids: Set<ConversationId>, tab: TabUi, always: Boolean) {
        val from = ids.firstNotNullOfOrNull { id -> lists[tabNow.id]?.of(id.value) }
        val source = tabNow.id.takeIf { selection.on }
        model.stopPicking()
        model.move(ids, tab.id, always, source) {
            if (from == null) rail.land(tab.id.value) else scope.launch {
                // After a selection the tabs come back first.
                repeat(2) { withFrameNanos { } }
                val end = rail.centre(tab.id.value) ?: return@launch rail.land(tab.id.value)
                flight.fly(tab.icon, from, end, tab.color) { rail.land(tab.id.value); haptics.tick() }
            }
        }
    }

    DisposableEffect(Unit) { onDispose { if (selection.on) model.stopPicking() } }
    BackHandler(selection.on || actions.moving != null) { if (selection.on) model.stopPicking() else actions.moving = null }

    // Every list keeps its own place, so the bar and the button follow the one that is open.
    val list = lists[tabNow.id]?.list
    val atRest = if (list == null) null else composeExpandsOn(list)
    val collapses = remember { mutableMapOf<CategoryId, Collapse>() }
    val collapse = collapses.getOrPut(tabNow.id) { Collapse() }
    collapse.motion = motion
    val threshold = with(LocalDensity.current) { 350.dp.toPx() }
    val fling = remember(pager, threshold, motion) { CategoryFling(pager, threshold, motion) }
    val scrollHome = if (list != null) rememberScrollToStart(list) else null
    fun toTop() { collapse.open(); scope.launch { scrollHome?.invoke(motion) } }
    val top by rememberUpdatedState({ toTop() })
    LaunchedEffect(scrollToTop) { scrollToTop.collect { top() } }
    val scrolled by rememberUpdatedState(onScrolled)
    LaunchedEffect(atRest) { if (atRest != null) snapshotFlow { atRest.value }.collect { scrolled(!it) } }

    // The round button stands only in the dock, beside the bar and never above a row. Without a dock Home draws the actions itself.
    val dock = LocalDock.current
    val below = contentPadding.calculateBottomPadding()
    val barTop = with(LocalDensity.current) { below.roundToPx() }
    val writes = inbox.newMessageButton && actions.moving == null && access != Access.NO_PERMISSION
    val barActions = if (!selection.on) null else {
        val picks by model.page(tabNow.id).picks.collectAsStateWithLifecycle()
        LaunchedEffect(picks) { picks?.let { selection.keep(it.all) } }
        pickActions(
            model, picks, tabNow.id, { ids -> scope.launch { val row = ids.singleOrNull()?.let { model.row(it) }; over = Over.Move(ids, row, row?.let { model.payment(it) }) } },
        ) { ids -> over = Over.More(ids, picks?.pinned.orEmpty().containsAll(ids), picks?.muted.orEmpty().containsAll(ids)) }
    }
    DockContent(
        if (writes) DockButton(LineIcons.Pencil, stringResource(DesignR.string.common_new_message)) { to.newMessage() } else null,
        // It also makes room for a code that comes to rest behind it. At the very top it stays, or there would be no way to write.
        tucked = { atRest?.value == false || lists[tabNow.id]?.let { it.list.canScrollBackward && it.hidesCode(barTop) } == true }, actions = barActions, onReselect = { top() },
    )

    val railBelow = inbox.tabsAtBottom
    val bottom = below + 16.dp + (if (railBelow) RailRoom else 0.dp) + when {
        dock != null -> 0.dp
        selection.on -> glassBarTop()
        else -> 0.dp
    }
    // A phone held sideways: what stands above the list scrolls away with it.
    val window = LocalConfiguration.current
    val low = window.screenHeightDp < 480
    val collapsible = low && !selection.on
    val backupCard = if (nav.openBackup != null && !settings.backup.reminderHidden && graph.clock.now() - WEEK >= since) {
        model.needsBackup.collectAsStateWithLifecycle().value
    } else false
    val look = remember(settings.swipes, settings.home, settings.otp.autoDelete, bottom, access, low, window.screenWidthDp, backupCard, inbox.boldUntilSeen) {
        PageLook(
            Edge, bottom, SwipeSetup(settings.swipes.toRight, settings.swipes.toLeft, settings.swipes.distance), settings.look.density, settings.home.sectionsInOneRow, settings.home.columns,
            settings.otp.autoDelete, access, settings.home.sections.cardOrder() == HomeLayoutSettings().sections.cardOrder(), low && window.screenWidthDp >= 600, backupCard, inbox.boldUntilSeen,
        )
    }
    val simName = (sim as? SimFilter.One)?.let { one -> sims.firstOrNull { it.id == one.simId } }?.let { it.label ?: it.carrier }

    @Composable
    fun sectionName(kind: HomeSectionKind) = settings.home.sections.firstOrNull { it.kind == kind }?.title ?: stringResource(kind.title())

    // "All" keeps the glow of the theme; the other tabs lend it their own colour.
    fun glow(base: Color): Color {
        val at = (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, tabs.lastIndex.toFloat())
        fun of(i: Int) = tabs[i.coerceIn(0, tabs.lastIndex)].let { if (it.id == CategoryId.ALL) base.copy(alpha = 1f) else it.color }
        return lerp(of(at.toInt()), of(at.toInt() + 1), at - at.toInt())
    }

    val railTabs = tabs.map { it.onRail(inbox.tabStyle, inbox.unreadCountOnTabs) }
    val tabRail = @Composable { place: Modifier ->
        CategoryRail(
            railTabs, { pager.currentPage + pager.currentPageOffsetFraction }, { i -> if (i == pager.currentPage && !pager.isScrollInProgress) toTop() else scope.launch { pager.go(i, motion, change, rail) } },
            place, rail, iconsOnly = inbox.tabStyle == TabStyle.ICON, onHold = { i -> haptics.hold(); over = Over.Tab(tabs[i].id) }, holdLabel = stringResource(DesignR.string.common_more),
        ) { RoundButton(LineIcons.Grid, stringResource(R.string.inbox_all_tabs), { over = Over.Tabs }, Modifier.padding(end = 10.dp), filled = false) }
    }

    val photo = settings.look.homePhoto
    val veil = rememberVeil(photo)
    val ground = if (photo != null) Modifier.background(colors.background).chatBackdrop(photo) else Modifier.sky({ glow(colors.glowTop) }, { glow(colors.glowBottom) })
    Box(modifier.fillMaxSize().then(ground)) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).then(if (collapsible) Modifier.nestedScroll(collapse) else Modifier)) {
            val picks by model.page(tabNow.id).picks.collectAsStateWithLifecycle()
            val usualHeight = remember { intArrayOf(0) }
            Column(Modifier.headerVeil(veil).then(if (collapsible) Modifier.collapses(collapse) else Modifier).heightIn(min = if (railBelow) 52.dp else 104.dp).keepsHeight(selection.on, usualHeight)) {
                if (selection.on) {
                    SelectHeader(selection, picks, { model.stopPicking() })
                    if (!railBelow) PickChips(selection, picks, Modifier.padding(bottom = 6.dp))
                } else {
                    HomeHeader(
                        stringResource(DesignR.string.common_messages),
                        if (sims.size < 2) null else ({
                            SimSwitch(
                                stringResource(R.string.inbox_all_sims), remember(sims) { sims.styles() }, (sim as? SimFilter.One)?.let { one -> sims.indexOfFirst { it.id == one.simId } + 1 } ?: 0,
                                { model.choose(if (it == 0) SimFilter.All else SimFilter.One(sims[it - 1].id)) }, maxText = HOME_SIM_TEXT,
                            )
                        }),
                        if (!inbox.searchInHeader) null else ({
                            Box(contentAlignment = Alignment.Center) {
                                // The search field starts here at the size of the button. The button itself would grow with it, to a giant glass.
                                Spacer(Modifier.size(40.dp).shared("search", sameContent = false))
                                RoundButton(LineIcons.Search, stringResource(DesignR.string.common_search), { to.openSearch() })
                            }
                        }),
                    )
                    if (!inbox.tabsAtBottom) tabRail(Modifier.padding(bottom = 4.dp))
                }
            }
            HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth().then(arriving), flingBehavior = fling, key = { tabs.getOrNull(it)?.id?.value ?: it }, userScrollEnabled = !selection.on, verticalAlignment = Alignment.Top) { at ->
                val tab = tabs.getOrNull(at) ?: return@HorizontalPager
                val list = rememberLazyListState()
                val place = remember(list) { ListPlace(list) }
                DisposableEffect(tab.id, place) {
                    lists[tab.id] = place
                    onDispose { if (lists[tab.id] === place) lists.remove(tab.id) }
                }
                SideEffect { place.active = pager.settledPage == at && !pager.isScrollInProgress }
                val density = settings.densityOf(tab.id)
                Sized(density) {
                    CompositionLocalProvider(LocalVeil provides veil) { InboxPage(model.page(tab.id), model, tab.copy(unread = 0), tabsNow, remember(look, density) { look.copy(density = density) }, place, actions, words, graph.clock, index, simName) }
                }
            }
        }

        if (railBelow) {
            val railPlace = Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).padding(horizontal = 12.dp).padding(bottom = below + 6.dp)
                .cardSurface(AppTheme.shapes.pill).clip(AppTheme.shapes.pill)
            if (selection.on) {
                val picks by model.page(tabNow.id).picks.collectAsStateWithLifecycle()
                PickChips(selection, picks, railPlace)
            } else tabRail(railPlace)
        }
        if (dock == null) {
            AnimatedVisibility(
                selection.on, Modifier.align(Alignment.BottomCenter).padding(bottom = below),
                enter = fadeIn(motion.fade()) + slideInVertically(motion.tween()) { it / 3 }, exit = fadeOut(motion.fade()) + slideOutVertically(motion.tween()) { it / 3 },
            ) { if (barActions != null) GlassActionBar(barActions) }
        }

        actions.moving?.let { kind ->
            MoveBar(
                sectionName(kind), { haptics.tick(); model.shift(kind, up = true) }, { haptics.tick(); model.shift(kind, up = false) }, { actions.moving = null },
                Modifier.align(Alignment.BottomCenter).padding(bottom = below + 12.dp),
            )
        }

        // The last unread message is read: a small burst from the tabs.
        val unread = tabs.firstOrNull { it.id == CategoryId.ALL }?.unread ?: 0
        var cleared by remember { mutableIntStateOf(0) }
        val before = remember { intArrayOf(unread) }
        LaunchedEffect(unread, sim) {
            // A change of the SIM also changes the number, and that is no success.
            if (before[0] > 0 && unread == 0 && actions.reads > 0) {
                cleared++
                haptics.confirm()
            }
            before[0] = unread
        }
        // Each of them decides by the Motion setting: the full burst for "Playful", a few paper bits for "Normal", nothing for "Calm".
        val sky = Modifier.align(Alignment.TopCenter).padding(top = 120.dp)
        if (motion.of(MotionPart.Celebration).playful) ConfettiBurst(cleared, sky) else PaperBits(cleared, sky)

        FlightLayer(flight)
        ToastHost(toast, Modifier.align(Alignment.BottomCenter).padding(bottom = below + 12.dp))
    }

    val sections by model.sections.collectAsStateWithLifecycle()
    val close = { over = null }
    when (val now = over) {
        null -> Unit
        is Over.Section -> {
            val name = stringResource(R.string.inbox_hidden, sectionName(now.kind))
            val undo = stringResource(DesignR.string.common_undo)
            SectionSheet(
                sectionName(now.kind), (sections?.size ?: 0) > 1,
                { model.show(now.kind, false) { toast.show(name, undo) { model.show(now.kind, true) } } },
                { actions.moving = now.kind }, nav.openHomeLayout, close,
            )
        }
        // The lock can close while the sheet is open.
        is Over.Move -> MoveSheet(
            listOfNotNull(now.row), now.ids.size, tabs, { tab, always -> move(now.ids, tab, always) },
            now.payment?.takeIf { !LocalLocks.current.hides(it.conversationId, money = true) }, { payment, key, always -> model.stopPicking(); model.spend(payment, key, always) }, close,
        )
        is Over.Remind -> {
            val undo = stringResource(DesignR.string.common_undo)
            // The lock can close while the sheet is open.
            val row = LocalLocks.current.row(now.row)
            RemindSheet(
                row, graph.clock.now(), words,
                { at -> model.remind(row, at) { id -> toast.show(words.get(R.string.inbox_reminder_set, words.near(words.date(at), words.date(graph.clock.now())), words.time(at)), undo) { model.forget(id) } } },
                { row.messageId?.takeIf { !row.locked }?.let { nav.remindAbout?.invoke(it) } ?: nav.editReminder(null) }, close,
            )
        }
        is Over.Paid -> PaidSheet(now.card, { model.finish(now.card, show = true) }, { model.notPaid(now.card) }, close)
        Over.Tabs -> {
            val places by model.places.collectAsStateWithLifecycle()
            TabsSheet(tabs, tabNow.id, places, nav, settings.densityOf(tabNow.id) == ListDensity.ONE_LINE, { model.setLine(tabNow.id, it) }, { tab -> scope.launch { pager.go(tabs.indexOf(tab), motion, change, rail) } }, close)
        }
        is Over.Tab -> tabs.firstOrNull { it.id == now.id }?.let { tab ->
            TabSheet(tab, settings.notifications.modeOf(tab.id) != NotifyMode.SOUND, { actions.readAll(tab.id) }, { model.mute(tab.id, it) }, close)
        }
        is Over.More -> MoreSheet(now.ids.size, now.pinned, now.muted, { action -> model.act(now.ids, action, tabNow.id); model.stopPicking() }, close)
        Over.Scheduled -> ScheduledSheet(model, words, nav.openChat, close)
    }
}

/** The header and the tabs of a low screen. They leave with the list and come back as soon as the finger goes down again. */
@Stable
private class Collapse : NestedScrollConnection {
    var height = 0f
    var offset by mutableFloatStateOf(0f)
        private set

    lateinit var motion: AppMotion

    fun open() { offset = 0f }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        if (offset < 0f && offset > -height) {
            val target = if (offset < -height / 2f) -height else 0f
            if (!motion.full) offset = target
            else animate(offset, target, animationSpec = motion.tween(140)) { y, _ -> offset = y }
        }
        return Velocity.Zero
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        val before = offset
        offset = (before + available.y).coerceIn(-height, 0f)
        return Offset(0f, offset - before)
    }
}

private fun Modifier.collapses(by: Collapse) = clipToBounds().layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    by.height = placeable.height.toFloat()
    val up = by.offset.roundToInt().coerceAtLeast(-placeable.height)
    layout(placeable.width, placeable.height + up) { placeable.place(0, up) }
}

/** While chats are chosen the header is at least as high as the [usual] one, so the row under the finger does not move. */
private fun Modifier.keepsHeight(choosing: Boolean, usual: IntArray) = layout { measurable, constraints ->
    val placeable = measurable.measure(if (choosing) constraints.copy(minHeight = usual[0].coerceIn(constraints.minHeight, constraints.maxHeight)) else constraints)
    if (!choosing) usual[0] = placeable.height
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

private const val WEEK = 7 * 86_400_000L

private fun List<HomeSection>.cardOrder() = map { it.kind }.filter { it.isCards() }

/** The tab that was open last when the user wants that, else the start tab. A hidden tab opens "All". */
private fun TabSettings.firstPage(tabs: List<TabUi>): Int =
    listOfNotNull(last.takeIf { rememberLast }, start).firstNotNullOfOrNull { id -> tabs.indexOfFirst { it.id == id }.takeIf { it >= 0 } } ?: 0

/** The room that the tabs take above the bottom bar. */
private val RailRoom = 58.dp

@Composable
private fun TabUi.onRail(style: TabStyle, counts: Boolean): RailTab {
    // The bottom bar already counts all messages.
    val shown = if (counts && id != CategoryId.ALL) unread else 0
    return RailTab(
        id.value, name, if (id == CategoryId.ALL) AppTheme.colors.accentTone else color,
        // "All" needs no picture beside its name.
        icon.takeIf { style == TabStyle.ICON || (style == TabStyle.ICON_AND_TEXT && id != CategoryId.ALL) }, shown,
        if (shown > 0) name + ", " + pluralStringResource(DesignR.plurals.common_unread_count, shown, shown) else name,
    )
}

/** The size of the rows, when a tab has one of its own. The text is scaled already, so it is not scaled twice. */
@Composable
private fun Sized(density: ListDensity, content: @Composable () -> Unit) {
    val size = when (density) {
        ListDensity.ONE_LINE -> RowSize.OneLine
        ListDensity.COMPACT -> RowSize.Compact
        ListDensity.NORMAL -> RowSize.Cosy
        ListDensity.ROOMY -> RowSize.Roomy
    }
    val spec = AppTheme.spec
    if (spec.density == size) content() else AppTheme(remember(spec, size) { spec.copy(density = size, textScale = 1f) }, content)
}

/** A tap on a tab: the page slides, or changes at once when motion is off. */
internal suspend fun PagerState.go(page: Int, motion: AppMotion, change: Animatable<Float, AnimationVector1D>, rail: RailState) {
    if (page !in 0 until pageCount) return
    change.stop()
    if (motion.full && abs(currentPage - page) <= 1) {
        animateScrollToPage(page, animationSpec = motion.tween(300))
    } else {
        // The page is there on this frame, and no category between the two is ever active. The pill goes the whole way.
        coroutineScope {
            launch { rail.leap(motion) { scrollToPage(page) } }
            if (motion.off) return@coroutineScope
            change.snapTo(0.85f)
            change.animateTo(1f, motion.fade(140))
        }
    }
}

internal fun categoryTarget(position: Float, velocity: Float, threshold: Float, last: Int): Int = when {
    velocity > threshold -> floor(position).toInt() + 1
    velocity < -threshold -> ceil(position).toInt() - 1
    else -> position.roundToInt()
}.coerceIn(0, last)

private class CategoryFling(private val pager: PagerState, private val threshold: Float, private val motion: AppMotion) : TargetedFlingBehavior {
    override suspend fun ScrollScope.performFling(initialVelocity: Float, onRemainingDistanceUpdated: (Float) -> Unit): Float {
        val position = pager.currentPage + pager.currentPageOffsetFraction
        val target = categoryTarget(position, initialVelocity, threshold, pager.pageCount - 1)
        val distance = (target - position) * pager.layoutInfo.pageSize
        if (!motion.full || abs(distance) < 0.5f) {
            scrollBy(distance)
            return 0f
        }
        var last = 0f
        onRemainingDistanceUpdated(distance)
        val velocity = initialVelocity.coerceIn(-abs(distance) * 60, abs(distance) * 60)
        // It takes over the speed of the finger and only slows down. As stiff as this it is never too fast for the way
        // that is left, so it does not have to stop hard at the page.
        val pull = maxOf(22f * motion.speed, abs(velocity / distance))
        animate(0f, distance, velocity, spring(stiffness = pull * pull, visibilityThreshold = 1f)) { value, _ ->
            last += scrollBy((if (distance > 0) value.coerceAtMost(distance) else value.coerceAtLeast(distance)) - last)
            onRemainingDistanceUpdated(distance - last)
        }
        return 0f
    }
}

@Composable
private fun pickActions(model: InboxModel, picks: Picks?, tab: CategoryId, onMove: (Set<ConversationId>) -> Unit, onMore: (Set<ConversationId>) -> Unit): List<BarAction> {
    val ids = model.selection.ids
    val some = ids.isNotEmpty()
    val unread = picks == null || !some || picks.quick[Pick.UNREAD].orEmpty().any { it in ids }
    @Composable
    fun action(icon: androidx.compose.ui.graphics.vector.ImageVector, label: Int, does: ConversationAction, danger: Boolean = false) =
        BarAction(icon, stringResource(label), danger, some) { model.act(ids, does, tab); model.stopPicking() }
    val read = if (unread) action(LineIcons.MailOpen, R.string.inbox_do_read, ConversationAction.MARK_READ) else action(LineIcons.Message, R.string.inbox_do_unread, ConversationAction.MARK_UNREAD)
    val delete = action(LineIcons.Trash, DesignR.string.common_delete, ConversationAction.DELETE, danger = true)
    return if (tab == CategoryId.SPAM) listOf(
        action(LineIcons.ShieldCheck, DesignR.string.common_not_spam, ConversationAction.NOT_SPAM), action(LineIcons.ShieldAlert, DesignR.string.common_block, ConversationAction.BLOCK), read, delete,
    ) else listOf(
        read,
        BarAction(LineIcons.Move, stringResource(DesignR.string.common_move), enabled = some) { onMove(ids) },
        action(LineIcons.Archive, DesignR.string.common_archive, ConversationAction.ARCHIVE),
        delete,
        BarAction(LineIcons.More, stringResource(DesignR.string.common_more), enabled = some) { onMore(ids) },
    )
}

/** All that a tap, a hold or a swipe on Home does. */
@Stable
private class HomeActions(
    private val model: InboxModel, private val clock: AppClock, private val nav: () -> InboxNav, private val context: Context, private val scope: CoroutineScope,
    private val toast: ToastState, private val rail: RailState, private val pnrCopied: String, private val show: (Over) -> Unit, private val goTo: (CategoryId) -> Unit,
) : PageActions {
    var haptic: () -> Unit = {}
    override var moving by mutableStateOf<HomeSectionKind?>(null)
    override var request by mutableStateOf<(() -> Unit)?>(null)
    override val editHome: (() -> Unit)? get() = nav().openHomeLayout
    override val backUp: (() -> Unit)? get() = nav().openBackup
    override val copiedCode get() = model.copied
    override fun now() = clock.now()
    override fun landed(tab: CategoryId) = rail.land(tab.value)
    override fun hideBackup() { model.hideBackupCard() }

    /** Reads that the user made here. Only these may end in confetti. */
    var reads = 0
        private set

    override fun open(row: RowUi) { if (model.selection.on) { haptic(); model.selection.toggle(row.id) } else nav().openChat(row.id) }
    override fun hold(row: RowUi) { if (model.selection.on) model.selection.toggle(row.id) else model.pick(row.id) }
    override fun copy(row: RowUi, code: Fact.Code) = copy(code)
    override fun reveal(row: RowUi) = model.reveal(row.id)
    override fun sort(row: RowUi) = move(row)

    override fun copy(code: Fact.Code) {
        if (!context.copy(code.code, secret = true)) return
        model.copied = code.code
        // The check on a chip is a short answer; the torn ticket stays torn.
        scope.launch {
            delay(2_400)
            if (model.copied == code.code) model.copied = null
        }
    }

    override fun copyTicket(ticket: TicketUi) { if (context.copy(ticket.code, secret = true)) model.copied = ticket.code }
    override fun touch(chat: ConversationId?) = nav().touchChat(chat)
    override fun openTicket(ticket: TicketUi) = nav().openMessage(ticket.messageId)
    override fun openTrip(ticket: TripTicketUi) {
        if (ticket.messageId != null) nav().openMessage(ticket.messageId) else nav().editReminder(ticket.reminder)
    }
    override fun copyPnr(ticket: TripTicketUi) { if (context.copy(ticket.pnr, secret = false)) toast.show(pnrCopied) }
    override fun openTab(tab: TabUi) = goTo(tab.id)
    fun readAll(tab: CategoryId) { reads++; model.markAllRead(tab) }

    override fun shortcut(which: HomeShortcut) = when (which) {
        HomeShortcut.NEW_MESSAGE -> nav().newMessage()
        HomeShortcut.SEARCH -> nav().openSearch()
        HomeShortcut.STARRED -> nav().openStarred()
        HomeShortcut.ARCHIVE -> nav().openArchive()
        HomeShortcut.BIN -> nav().openBin()
        HomeShortcut.SCHEDULED -> show(Over.Scheduled)
        HomeShortcut.NEW_REMINDER -> nav().editReminder(null)
        HomeShortcut.MARK_ALL_READ -> readAll(CategoryId.ALL)
    }

    override fun open(card: CardUi) {
        val message = card.message
        val reminder = card.reminder
        when {
            message != null -> nav().openMessage(message)
            reminder != null -> nav().editReminder(reminder)
            else -> nav().openMoney?.invoke()
        }
    }

    override fun hold(kind: HomeSectionKind) = show(Over.Section(kind))
    override fun finish(card: CardUi) = if (card.asks) show(Over.Paid(card)) else model.finish(card, show = true)
    override fun folded(card: CardUi) = model.folded(card.key)

    override fun act(row: RowUi, action: ConversationAction) {
        if (action == ConversationAction.MARK_READ) reads++
        model.act(setOf(row.id), action)
    }
    override fun star(row: RowUi) = model.star(row)
    override fun call(row: RowUi) { row.phone?.let(context::dial) }
    override fun remind(row: RowUi) = show(Over.Remind(row))
    // The sheet opens with everything it says, so nothing jumps in it.
    override fun move(row: RowUi) { scope.launch { show(Over.Move(setOf(row.id), row, model.payment(row))) } }
}
