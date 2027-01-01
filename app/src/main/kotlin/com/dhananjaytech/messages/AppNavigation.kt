package com.dhananjaytech.messages

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.dhananjaytech.messages.chat.ChatNav
import com.dhananjaytech.messages.chat.ChatScreen
import com.dhananjaytech.messages.chat.DetailNav
import com.dhananjaytech.messages.chat.MessageDetailScreen
import com.dhananjaytech.messages.chat.NewMessageNav
import com.dhananjaytech.messages.chat.NewMessageScreen
import com.dhananjaytech.messages.chat.talk.ChatAhead
import com.dhananjaytech.messages.chat.talk.rememberChatAhead
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.glass.BarItem
import com.dhananjaytech.messages.design.glass.BottomDock
import com.dhananjaytech.messages.design.component.BottomFade
import com.dhananjaytech.messages.design.component.deafWhile
import com.dhananjaytech.messages.design.glass.DockButton
import com.dhananjaytech.messages.design.glass.DockState
import com.dhananjaytech.messages.design.glass.LocalDock
import com.dhananjaytech.messages.design.glass.glassBackdrop
import com.dhananjaytech.messages.design.glass.glassBarTop
import com.dhananjaytech.messages.design.glass.rememberGlassBackdrop
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.AppMotion
import com.dhananjaytech.messages.design.motion.openTravel
import com.dhananjaytech.messages.design.motion.tabTravel
import com.dhananjaytech.messages.design.motion.SharedScreen
import com.dhananjaytech.messages.design.motion.SharedStage
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.inbox.ArchiveScreen
import com.dhananjaytech.messages.inbox.BinScreen
import com.dhananjaytech.messages.inbox.InboxNav
import com.dhananjaytech.messages.inbox.InboxScreen
import com.dhananjaytech.messages.inbox.ListNav
import com.dhananjaytech.messages.inbox.SearchScreen
import com.dhananjaytech.messages.inbox.StarredScreen
import com.dhananjaytech.messages.look.CategoryScreen
import com.dhananjaytech.messages.look.ChatLookScreen
import com.dhananjaytech.messages.look.DeveloperOptionsScreen
import com.dhananjaytech.messages.look.DualSimScreen
import com.dhananjaytech.messages.look.HomeLayoutScreen
import com.dhananjaytech.messages.look.LookNav
import com.dhananjaytech.messages.look.LookScreen
import com.dhananjaytech.messages.look.TabsScreen
import com.dhananjaytech.messages.model.AccountId
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Attachment
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.DeepLink
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.ReminderId
import androidx.compose.animation.ContentTransform
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.BottomTab
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.Side
import com.dhananjaytech.messages.plan.AccountScreen
import com.dhananjaytech.messages.plan.MoneyNav
import com.dhananjaytech.messages.plan.MoneyScreen
import com.dhananjaytech.messages.plan.NotRecognisedScreen
import com.dhananjaytech.messages.plan.ReminderEditScreen
import com.dhananjaytech.messages.plan.RemindersNav
import com.dhananjaytech.messages.plan.RemindersScreen
import com.dhananjaytech.messages.settings.AboutScreen
import com.dhananjaytech.messages.settings.BackupScreen
import com.dhananjaytech.messages.settings.BlockedScreen
import com.dhananjaytech.messages.settings.CleanUpScreen
import com.dhananjaytech.messages.settings.HealthScreen
import com.dhananjaytech.messages.settings.LanguageScreen
import com.dhananjaytech.messages.settings.LockSettingsScreen
import com.dhananjaytech.messages.settings.MovingScreen
import com.dhananjaytech.messages.settings.NotificationsScreen
import com.dhananjaytech.messages.settings.SendingScreen
import com.dhananjaytech.messages.settings.SettingsNav
import com.dhananjaytech.messages.settings.SettingsScreen
import com.dhananjaytech.messages.settings.SwipesScreen
import com.dhananjaytech.messages.settings.UnlockScreen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

private const val SPENDSENSE = "com.dhananjaytech.spendsense"

private fun BottomTab.route(): Any = when (this) {
    BottomTab.MESSAGES -> MessagesTab
    BottomTab.REMINDERS -> RemindersTab
    BottomTab.MONEY -> MoneyTab
    BottomTab.SETTINGS -> SettingsTab
}

private fun BottomTab.label(): Int = when (this) {
    BottomTab.MESSAGES -> DesignR.string.common_messages
    BottomTab.REMINDERS -> DesignR.string.common_reminders
    BottomTab.MONEY -> DesignR.string.common_money
    BottomTab.SETTINGS -> DesignR.string.common_settings
}

private fun BottomTab.icon() = when (this) {
    BottomTab.MESSAGES -> LineIcons.Message
    BottomTab.REMINDERS -> LineIcons.Bell
    BottomTab.MONEY -> LineIcons.Wallet
    BottomTab.SETTINGS -> LineIcons.Gear
}

/** The user's order. Messages and Settings cannot be hidden. */
internal fun shownTabs(chosen: List<BottomTab>): List<BottomTab> {
    val tabs = chosen.distinct().toMutableList()
    if (BottomTab.MESSAGES !in tabs) tabs.add(0, BottomTab.MESSAGES)
    if (BottomTab.SETTINGS !in tabs) tabs.add(BottomTab.SETTINGS)
    return tabs
}

private fun NavBackStackEntry.tab(tabs: List<BottomTab>): Int = tabs.indexOfFirst { destination.hasRoute(it.route()::class) }

/** Pages that show words of messages from any chat. Home is not one of them: it stays as it is while one chat or Money is locked. */
private val TEXT_PAGES = listOf(
    RemindersTab::class, NewMessageRoute::class, MessageDetailRoute::class, SearchRoute::class, ArchiveRoute::class, StarredRoute::class,
    BinRoute::class, ReminderEditRoute::class, CategoryRoute::class, BlockedRoute::class,
    SendingRoute::class,
)

/** Opens SpendSense Pro's Play page. No data goes with it. */
private fun Context.openSpendSense() {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$SPENDSENSE")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$SPENDSENSE")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}

/**
 * The navigation shell. It calls one public entry composable per screen and connects their callbacks to routes.
 * Feature modules never see the NavController or each other. The glass bar and the undo bar lie over the pages.
 */
@Composable
fun AppNavigation(graph: AppGraph, settings: AppSettings, link: DeepLink?, onLinkOpened: () -> Unit, onLockedPlace: (Boolean) -> Unit = {}, updates: (() -> Updates?)? = null) {
    val nav = rememberNavController()
    val context = LocalContext.current
    val entry by nav.currentBackStackEntryAsState()
    val tabs = remember(settings.tabs.bottomBar) { shownTabs(settings.tabs.bottomBar) }
    val current = entry?.tab(tabs) ?: 0
    val onTab = current >= 0
    // The bar keeps its last place while it leaves the screen.
    val lastTab = remember { intArrayOf(0) }
    if (onTab) lastTab[0] = current

    // A link from a notification or a shortcut goes straight to its place, without the page change of a tap.
    val instant = remember { mutableStateOf(false) }
    // Files another app shared to us wait here until the new-message screen takes them.
    val shared = remember { mutableStateOf(emptyList<Attachment>()) }
    val opened by rememberUpdatedState(onLinkOpened)
    // A chat is read while the finger is still on its row, or while its link opens. Its page takes over what is there.
    val ahead = rememberChatAhead(graph)
    val chats = remember(nav) { OpenChats(nav) }
    LaunchedEffect(link) {
        val target = link ?: return@LaunchedEffect
        instant.value = true
        if (target is DeepLink.Compose) shared.value = target.attachments
        if (target is DeepLink.Chat && !chats.isOpen(target.conversationId)) ahead.touch(target.conversationId)
        nav.open(target, graph, tabs, chats)
        repeat(2) { withFrameNanos { } }
        instant.value = false
        // Last: the link is then gone, and that ends this effect.
        opened()
    }

    val chatRoute = entry?.takeIf { it.destination.hasRoute(ChatRoute::class) }?.toRoute<ChatRoute>()
    val openChat = chatRoute?.conversationId?.let(::ConversationId)
    // Money and the chosen chats each have their own lock, which can be on beside the lock of the whole app.
    // Read also while the app is away (no "with lifecycle"), so the first frame back is already the locked page.
    val moneyOpen by remember(graph) { graph.lock.unlocked(LockScope.MONEY) }.collectAsState()
    val chatsOpen by remember(graph) { graph.lock.unlocked(LockScope.CHOSEN_CHATS) }.collectAsState()
    val chatOnScreen = openChat?.takeIf { !settings.lock.locks(LockScope.CHOSEN_CHATS) || chatsOpen || it !in settings.lock.chats }
    // A locked chat or a page of Money is on the screen, open or not: the shell covers it while the app is paused.
    val moneyPage = entry?.destination?.let { it.hasRoute(MoneyTab::class) || it.hasRoute(AccountRoute::class) || it.hasRoute(NotRecognisedRoute::class) } == true
    // Once Money or the chosen chats are open, their texts can stand on other pages too: in a detail, a search, a reminder.
    // Which message it is may still be looked up, so the page itself counts, not its content.
    val moneyShows = settings.lock.locks(LockScope.MONEY) && moneyOpen
    val chatsShow = settings.lock.locks(LockScope.CHOSEN_CHATS) && settings.lock.chats.isNotEmpty() && chatsOpen
    val textPage = moneyPage || entry?.destination?.let { page -> TEXT_PAGES.any { page.hasRoute(it) } } == true
    val lockedPlace = (settings.lock.locks(LockScope.MONEY) && moneyPage) || (settings.lock.locks(LockScope.CHOSEN_CHATS) && openChat in settings.lock.chats) ||
        ((moneyShows || chatsShow) && textPage) || (moneyShows && openChat != null)
    SideEffect { onLockedPlace(lockedPlace) }
    val host = context.applicationContext as? HostApplication
    LifecycleResumeEffect(chatOnScreen, host) {
        host?.chatOnScreen(chatOnScreen)
        onPauseOrDispose { host?.chatOnScreen(null) }
    }
    // Telephony shows no notification for the chat that the user follows. One that was opened at an older message, such as a
    // search result, counts only after its newest message was on the screen: what came since then was not seen.
    val newestShown = remember { mutableStateSetOf<String>() }
    val followed = chatOnScreen?.takeIf { entry?.let { chats.focus(it).first == null || it.id in newestShown } == true }
    LifecycleResumeEffect(followed, host) {
        host?.chatFollowed(followed)
        onPauseOrDispose { host?.chatFollowed(null) }
    }

    val barOptions = settings.screens.bottomBar
    val unread by remember(graph, barOptions.unreadBadge) {
        if (barOptions.unreadBadge) graph.conversations.count(ConversationFilter(unreadOnly = true, peopleOnly = true)) else kotlinx.coroutines.flow.flowOf(0)
    }.collectAsStateWithLifecycle(0)
    val items = tabs.map { tab ->
        val badge = if (tab == BottomTab.MESSAGES) unread else 0
        BarItem(tab.name, tab.icon(), stringResource(tab.label()), badge, if (badge > 0) pluralStringResource(DesignR.plurals.common_unread_count, badge, badge) else null)
    }

    // The bar and its round button are one dock. A page tells it what it needs with `DockContent` of :core:design.
    val dock = remember { DockState() }
    val backdrop = rememberGlassBackdrop()
    val barTop = glassBarTop()
    // True while a tab's list is scrolled down, for `BottomBarOptions.hideOnScroll`.
    val scrolledDown = remember { mutableStateOf(false) }
    val pages = remember { PageShares { instant.value } }
    LaunchedEffect(current) {
        // A bar that is hidden stays so while its page leaves, and is back when the page comes back.
        if (!onTab) snapshotFlow { pages.away() }.first { it >= 1f }
        scrolledDown.value = false
    }
    val hidden = barOptions.hideOnScroll && scrolledDown.value && !dock.selecting
    val hides = animateFloatAsState(if (hidden) 1f else 0f, AppTheme.motion.tween(AppMotion.Standard), label = "bar")
    val gone = { maxOf(hides.value, pages.away()) }
    val newMessage = stringResource(DesignR.string.common_new_message)
    val compose = remember(newMessage, nav) { DockButton(LineIcons.Pencil, newMessage) { nav.navigate(NewMessageRoute()) } }
    CompositionLocalProvider(LocalDock provides dock, LocalPageShares provides pages) {
        Box(Modifier.fillMaxSize()) {
            SharedStage(Modifier.fillMaxSize().glassBackdrop(backdrop)) {
                AppNavHost(
                    graph, nav, tabs, ahead, chats, PaddingValues(bottom = barTop), instant = { instant.value },
                    moneyLocked = settings.lock.locks(LockScope.MONEY) && !moneyOpen,
                    lockedChats = if (settings.lock.locks(LockScope.CHOSEN_CHATS) && !chatsOpen) settings.lock.chats else emptySet(),
                    onScrolled = { down -> scrolledDown.value = down },
                    onNewestShown = { page, shown -> if (shown) newestShown += page else newestShown -= page },
                    openSpendSense = { context.openSpendSense() },
                    takeShared = { shared.value.also { shared.value = emptyList() } },
                )
            }
            // The list fades into the page from 24 dp above the dock, so no sharp text stands beside or under the bar and its button.
            BottomFade(Modifier.align(Alignment.BottomCenter).graphicsLayer { alpha = 1f - gone() }, height = barTop + 24.dp)
            BottomDock(
                items, lastTab[0].coerceIn(0, items.lastIndex), onSelect = { nav.openTab(tabs[it].route()) },
                // "New message" only on Messages: one meaning for one button. Another page puts its own there with
                // `DockContent` (Reminders: "+"); Money and Settings have none. `steady`: the bar then keeps its width
                // and slides to the middle, so the four tabs have one size on every page.
                button = compose.takeIf { settings.screens.inbox.newMessageButton && roundButtonOn(tabs.getOrNull(lastTab[0])) },
                modifier = Modifier.align(Alignment.BottomCenter), backdrop = backdrop, dock = dock, labels = barOptions.labels, hidden = hidden, gone = pages::away,
                buttonAtStart = settings.screens.inbox.buttonSide == Side.START, steady = true,
            )
            val low = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 76.dp
            UndoBar(graph, Modifier.align(Alignment.BottomCenter).offset { IntOffset(0, -(lerp(barTop, low, gone()) + 12.dp).roundToPx()) })
            if (updates != null && link == null && tabs.getOrNull(current) == BottomTab.MESSAGES) UpdatePrompt(updates, graph)
            if (settings.developer.debugOverlay) DebugOverlay(entry?.destination?.route, Modifier.align(Alignment.TopStart))
        }
    }
}

/** The app's own round button ("New message") belongs to the Messages tab alone. */
internal fun roundButtonOn(tab: BottomTab?): Boolean = tab == BottomTab.MESSAGES

private fun NavHostController.shows(page: NavBackStackEntry): Boolean = currentBackStackEntry?.id == page.id

/** The locks of Money and the chosen chats that are on and open now: a text that the app takes from a page can come from behind them. */
private fun AppGraph.openLocks(): String =
    listOf(LockScope.MONEY, LockScope.CHOSEN_CHATS).filter { settings.settings.value.lock.locks(it) && lock.unlocked(it).value }.joinToString(",") { it.name }

/** Tabs keep their own scroll position and never pile up on the back stack. */
/** Backup and "Moving here" link to each other: going there and back again must not pile up pages. */
private fun NavHostController.backOrTo(route: Any) {
    if (!popBackStack(route, inclusive = false)) navigate(route)
}

private fun NavHostController.openTab(route: Any) {
    val home = graph.findStartDestination()
    navigate(route) {
        popUpTo(home.id) { saveState = true }
        launchSingleTop = true
        // Home is never popped, so it has no saved pages of its own. The library files what the line above saved under Home's
        // id too when that id is free (a link opened the tab, not the bar): "restore Home" then brought the tab back.
        restoreState = !home.hasRoute(route::class)
    }
}

/** Back from a linked screen leads to Home. A chat or message that is gone opens Home alone. A chat that is open already keeps its place. */
private suspend fun NavHostController.open(link: DeepLink, graph: AppGraph, tabs: List<BottomTab>, chats: OpenChats) {
    fun onHome(route: Any) {
        popBackStack(this.graph.findStartDestination().id, inclusive = false)
        navigate(route) { launchSingleTop = true }
    }
    when (link) {
        is DeepLink.Chat -> {
            val there = withTimeoutOrNull(1_500) { graph.conversations.conversation(link.conversationId).first() != null } ?: true
            if (!there) onHome(MessagesTab)
            else if (!chats.backTo(link.conversationId, link.messageId)) onHome(ChatRoute(link.conversationId.value, link.messageId?.value))
        }
        is DeepLink.MessageDetail -> {
            val there = withTimeoutOrNull(1_500) { graph.messages.message(link.messageId).first() != null } ?: true
            if (there) onHome(MessageDetailRoute(link.messageId.value)) else onHome(MessagesTab)
        }
        is DeepLink.ReminderEdit -> onHome(ReminderEditRoute(link.reminderId?.value))
        // "New message" while one is being written: it is that one.
        is DeepLink.Compose -> if (link != DeepLink.Compose() || currentDestination?.hasRoute(NewMessageRoute::class) != true) onHome(NewMessageRoute(link.to.joinToString(","), link.body))
        DeepLink.Search -> onHome(SearchRoute())
        is DeepLink.Tab -> onHome((if (link.tab in tabs) link.tab else BottomTab.MESSAGES).route())
    }
}

/** How far each page is on the screen, 0 to 1. The dock follows it, so bar and page move as one, also under a back gesture. */
@Stable
private class PageShares(val instant: () -> Boolean) {
    private class Page(val tab: Boolean, val share: State<Float>)

    private val pages = mutableStateListOf<Page>()

    /** 0 on a page with the bar, 1 on a page without it. */
    fun away(): Float {
        val all = pages.sumOf { it.share.value.toDouble() }
        return if (all <= 0.0) 0f else (pages.sumOf { if (it.tab) 0.0 else it.share.value.toDouble() } / all).toFloat()
    }

    fun add(tab: Boolean, share: State<Float>): () -> Unit {
        val page = Page(tab, share)
        pages += page
        return { pages -= page }
    }
}

private val LocalPageShares = staticCompositionLocalOf<PageShares?> { null }

/** A page inside the page change. One that leaves takes no touch any more: a second tap on Back must not go back twice. */
@Composable
private fun AnimatedContentScope.Destination(entry: NavBackStackEntry, content: @Composable () -> Unit) {
    val motion = AppTheme.motion
    val pages = LocalPageShares.current
    val share = transition.animateFloat({ if (pages?.instant() == true) snap() else motion.tween(AppMotion.Standard) }, label = "page") { if (it == EnterExitState.Visible) 1f else 0f }
    DisposableEffect(pages, share) {
        val remove = pages?.add(entry.tab(BottomTab.entries) >= 0, share)
        onDispose { remove?.invoke() }
    }
    Box(Modifier.deafWhile { transition.targetState == EnterExitState.PostExit }, propagateMinConstraints = true) { content() }
}

/** One destination. Its content can use `Modifier.shared(key)` to travel to the next screen. */
private inline fun <reified T : Any> NavGraphBuilder.screen(crossinline content: @Composable (NavBackStackEntry) -> Unit) =
    composable<T> { entry -> SharedScreen(this) { Destination(entry) { content(entry) } } }

@Composable
private fun AppNavHost(
    graph: AppGraph,
    nav: NavHostController,
    tabs: List<BottomTab>,
    ahead: ChatAhead,
    chats: OpenChats,
    padding: PaddingValues,
    instant: () -> Boolean,
    moneyLocked: Boolean,
    lockedChats: Set<ConversationId>,
    onScrolled: (down: Boolean) -> Unit,
    onNewestShown: (page: String, shown: Boolean) -> Unit,
    openSpendSense: () -> Unit,
    takeShared: () -> List<Attachment>,
) {
    val back: () -> Unit = { nav.popBackStack() }
    val openChat: (ConversationId, MessageId?) -> Unit = { id, focus -> if (!chats.backTo(id, focus)) nav.navigate(ChatRoute(id.value, focus?.value)) }
    val openMessage: (MessageId) -> Unit = { nav.navigate(MessageDetailRoute(it.value)) }
    val editReminder: (ReminderId?, MessageId?) -> Unit = { id, from -> nav.navigate(ReminderEditRoute(id?.value, from?.value)) }
    // One object each, for as long as the app is open. A page change runs the content of its two pages several times. A page
    // that gets a new object then draws itself again from top to bottom, also the one that is leaving.
    val listNav = remember(nav, chats, ahead) {
        ListNav(back, openChat, openArchive = { nav.navigate(ArchiveRoute) }, openStarred = { nav.navigate(StarredRoute) }, openBin = { nav.navigate(BinRoute) }, touchChat = ahead::touch)
    }
    val messagesNav = remember(nav, tabs, ahead, chats) {
        InboxNav(
            openChat = { openChat(it, null) }, openMessage = openMessage, openSearch = { nav.navigate(SearchRoute()) },
            newMessage = { nav.navigate(NewMessageRoute()) }, openArchive = { nav.navigate(ArchiveRoute) },
            openStarred = { nav.navigate(StarredRoute) }, openBin = { nav.navigate(BinRoute) },
            editReminder = { editReminder(it, null) }, openTabs = { nav.navigate(TabsRoute) },
            openHomeLayout = { nav.navigate(HomeLayoutRoute) }, openMoney = { if (BottomTab.MONEY in tabs) nav.openTab(MoneyTab) },
            remindAbout = { editReminder(null, it) }, openBackup = { nav.navigate(BackupRoute) }, touchChat = ahead::touch,
        )
    }
    val remindersNav = remember(nav, graph) {
        RemindersNav(editReminder = { editReminder(it, null) }, openMessage = openMessage, sendText = { nav.navigate(NewMessageRoute(body = it, under = graph.openLocks())) })
    }
    val moneyNav = remember(nav, tabs, openSpendSense) {
        MoneyNav(
            openAccount = { nav.navigate(AccountRoute(it.value)) }, openMessage = openMessage,
            openNotRecognised = { nav.navigate(NotRecognisedRoute) }, openSpendSense = openSpendSense,
            openReminders = if (BottomTab.REMINDERS in tabs) ({ nav.openTab(RemindersTab) }) else null,
        )
    }
    val settingsNav = remember(nav, openSpendSense) {
        SettingsNav(
            openLook = { nav.navigate(LookRoute()) }, openTabs = { nav.navigate(TabsRoute) }, openDualSim = { nav.navigate(DualSimRoute) },
            openNotifications = { nav.navigate(NotificationsRoute) }, openSwipes = { nav.navigate(SwipesRoute) },
            openCleanUp = { nav.navigate(CleanUpRoute) }, openBlocked = { nav.navigate(BlockedRoute) },
            openLanguage = { nav.navigate(LanguageRoute) }, openLock = { nav.navigate(LockRoute) }, openBackup = { nav.navigate(BackupRoute) },
            openHealth = { nav.navigate(HealthRoute) }, openDeveloperOptions = { nav.navigate(DeveloperOptionsRoute) },
            openAbout = { nav.navigate(AboutRoute) }, openSpendSense = openSpendSense,
            openSending = { nav.navigate(SendingRoute) }, openMoving = { nav.navigate(MovingRoute) },
            openHomeLayout = { nav.navigate(HomeLayoutRoute) }, openTextSize = { nav.navigate(LookRoute(text = true)) },
        )
    }

    val motion = AppTheme.motion
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    // Between two tabs the new page comes from the side of its tab. Chat and detail: the avatar and the name travel
    // as shared elements, the rest fades. Null: a link from outside, without a page change.
    fun AnimatedContentTransitionScope<NavBackStackEntry>.travel(back: Boolean): ContentTransform? {
        if (instant()) return null
        val from = initialState.tab(tabs)
        val to = targetState.tab(tabs)
        return if (from < 0 || to < 0 || from == to) motion.openTravel(back) else motion.tabTravel(toRight = (to > from) != rtl)
    }
    fun enter(back: Boolean): AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = { travel(back)?.targetContentEnter ?: EnterTransition.None }
    fun exit(back: Boolean): AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = { travel(back)?.initialContentExit ?: ExitTransition.None }

    // Back, also the predictive back gesture, plays the change of the way home.
    NavHost(nav, startDestination = MessagesTab, enterTransition = enter(false), exitTransition = exit(false), popEnterTransition = enter(true), popExitTransition = exit(true)) {
        // Bottom bar
        screen<MessagesTab> {
            InboxScreen(
                graph,
                messagesNav,
                contentPadding = padding, onScrolled = onScrolled,
            )
        }
        screen<RemindersTab> {
            RemindersScreen(graph, remindersNav, contentPadding = padding, onScrolled = onScrolled)
        }
        screen<MoneyTab> {
            if (moneyLocked) UnlockScreen(graph, Modifier.padding(padding), LockScope.MONEY) else MoneyScreen(
                graph,
                moneyNav,
                contentPadding = padding, onScrolled = onScrolled,
            )
        }
        screen<SettingsTab> {
            SettingsScreen(
                graph,
                settingsNav,
                contentPadding = padding, onScrolled = onScrolled,
            )
        }

        // Messages
        screen<ChatRoute> {
            val id = ConversationId(it.toRoute<ChatRoute>().conversationId)
            val (focus, request) = chats.focus(it)
            // Archive and the like take a moment. When another page is open by then, the user stays there.
            val chatNav = remember(nav, chats, it) {
                ChatNav(
                    back = { if (nav.shows(it)) back() }, openMessage = openMessage, openChat = { other -> if (nav.shows(it)) openChat(other, null) },
                    openChatLook = { other -> nav.navigate(ChatLookRoute(other.value)) }, editReminder = editReminder,
                )
            }
            if (id in lockedChats) UnlockScreen(graph, part = LockScope.CHOSEN_CHATS) else ChatScreen(
                graph, id,
                chatNav,
                focusMessage = focus?.let(::MessageId), focusRequest = request, ahead = ahead, onNewestShown = { shown -> onNewestShown(it.id, shown) },
            )
        }
        screen<NewMessageRoute> {
            val route = it.toRoute<NewMessageRoute>()
            val files = remember { takeShared() }
            NewMessageScreen(
                graph,
                // Sending and storing take a moment. When another page is open by then, the user stays there.
                NewMessageNav({ if (nav.shows(it)) back() }) { id ->
                    if (nav.shows(it) && !chats.backTo(id, null)) nav.navigate(ChatRoute(id.value)) { popUpTo<NewMessageRoute> { inclusive = true } }
                },
                to = route.to.split(',', ';').map(String::trim).filter(String::isNotEmpty), body = route.body, attachments = files, page = it.id,
                under = route.under.split(',').filter(String::isNotEmpty).mapTo(HashSet(), LockScope::valueOf),
            )
        }
        screen<MessageDetailRoute> {
            MessageDetailScreen(
                graph, MessageId(it.toRoute<MessageDetailRoute>().messageId),
                DetailNav({ if (nav.shows(it)) back() }, openChat = { id, focus -> if (nav.shows(it)) openChat(id, focus) }, editReminder = editReminder, openAccount = { nav.navigate(AccountRoute(it.value)) }),
            )
        }
        screen<SearchRoute> { SearchScreen(graph, listNav, inChat = it.toRoute<SearchRoute>().inConversationId?.let(::ConversationId)) }
        screen<ArchiveRoute> { ArchiveScreen(graph, listNav) }
        screen<StarredRoute> { StarredScreen(graph, listNav) }
        screen<BinRoute> { BinScreen(graph, listNav) }

        // Reminders and Money
        screen<ReminderEditRoute> {
            val route = it.toRoute<ReminderEditRoute>()
            ReminderEditScreen(graph, back, reminderId = route.reminderId?.let(::ReminderId), fromMessage = route.fromMessageId?.let(::MessageId), openMessage = openMessage)
        }
        screen<AccountRoute> {
            if (moneyLocked) UnlockScreen(graph, part = LockScope.MONEY) else AccountScreen(graph, AccountId(it.toRoute<AccountRoute>().accountId), back, openMessage)
        }
        screen<NotRecognisedRoute> { if (moneyLocked) UnlockScreen(graph, part = LockScope.MONEY) else NotRecognisedScreen(graph, back, openMessage) }

        // Look
        screen<LookRoute> {
            LookScreen(
                graph,
                LookNav(
                    back, openTabs = { nav.navigate(TabsRoute) }, openDualSim = { nav.navigate(DualSimRoute) },
                    openHomeLayout = { nav.navigate(HomeLayoutRoute) }, openDeveloperOptions = { nav.navigate(DeveloperOptionsRoute) },
                ),
                text = it.toRoute<LookRoute>().text,
            )
        }
        screen<ChatLookRoute> { ChatLookScreen(graph, ConversationId(it.toRoute<ChatLookRoute>().conversationId), back) }
        screen<TabsRoute> { TabsScreen(graph, back, openCategory = { id -> nav.navigate(CategoryRoute(id?.value)) }) }
        screen<CategoryRoute> { entry ->
            CategoryScreen(graph, entry.toRoute<CategoryRoute>().categoryId?.let(::CategoryId), { if (nav.currentBackStackEntry == entry) back() })
        }
        screen<DualSimRoute> { DualSimScreen(graph, back) }
        screen<HomeLayoutRoute> { HomeLayoutScreen(graph, back) }
        screen<DeveloperOptionsRoute> { DeveloperOptionsScreen(graph, back, openHomeLayout = { nav.navigate(HomeLayoutRoute) }) }

        // Settings
        screen<NotificationsRoute> { NotificationsScreen(graph, back) }
        screen<SwipesRoute> { SwipesScreen(graph, back) }
        screen<CleanUpRoute> { CleanUpScreen(graph, back, openBin = { nav.navigate(BinRoute) }) }
        screen<BlockedRoute> { BlockedScreen(graph, back) }
        screen<SendingRoute> { SendingScreen(graph, back) }
        screen<MovingRoute> { MovingScreen(graph, back, openBackup = { nav.backOrTo(BackupRoute) }) }
        screen<LanguageRoute> { LanguageScreen(graph, back) }
        screen<LockRoute> { LockSettingsScreen(graph, back) }
        screen<BackupRoute> { BackupScreen(graph, back, openMoving = { nav.backOrTo(MovingRoute) }) }
        screen<HealthRoute> { HealthScreen(graph, back) }
        screen<AboutRoute> { AboutScreen(graph, back, openSpendSense) }
    }
}
