package com.dhananjaytech.messages.inbox.home

import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemContentType
import androidx.paging.compose.itemKey
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.component.CardGroups
import com.dhananjaytech.messages.design.component.EmptyState
import com.dhananjaytech.messages.design.component.SectionBand
import com.dhananjaytech.messages.design.component.SmallButton
import com.dhananjaytech.messages.design.component.SwipeDemo
import com.dhananjaytech.messages.design.component.TextAction
import com.dhananjaytech.messages.design.component.cardAnchor
import com.dhananjaytech.messages.design.component.cardGroups
import com.dhananjaytech.messages.design.component.cardSlice
import com.dhananjaytech.messages.design.component.cardSurface
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.rememberCardGroups
import com.dhananjaytech.messages.design.component.smallTap
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.AppMotion
import com.dhananjaytech.messages.design.motion.FoldAway
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.motion.shared
import com.dhananjaytech.messages.design.text.payColours
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.inbox.InboxModel
import com.dhananjaytech.messages.inbox.R
import com.dhananjaytech.messages.inbox.row.ChatRow
import com.dhananjaytech.messages.inbox.row.Fact
import com.dhananjaytech.messages.inbox.row.ListItem
import com.dhananjaytech.messages.inbox.row.LocalLocks
import com.dhananjaytech.messages.inbox.row.PictureTile
import com.dhananjaytech.messages.inbox.row.RowActions
import com.dhananjaytech.messages.inbox.row.RowUi
import com.dhananjaytech.messages.inbox.row.SwipeSetup
import com.dhananjaytech.messages.inbox.row.SwipeTarget
import com.dhananjaytech.messages.inbox.row.Swipeable
import com.dhananjaytech.messages.inbox.row.key
import com.dhananjaytech.messages.inbox.row.rememberSwipes
import com.dhananjaytech.messages.inbox.select.Picks
import com.dhananjaytech.messages.inbox.select.chatOf
import com.dhananjaytech.messages.inbox.select.dragSelect
import com.dhananjaytech.messages.inbox.select.touchAhead
import com.dhananjaytech.messages.inbox.text.Words
import com.dhananjaytech.messages.inbox.text.group
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.HomeShortcut
import com.dhananjaytech.messages.model.IndexState
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.settings.HomeSectionKind
import com.dhananjaytech.messages.model.settings.ListDensity
import com.dhananjaytech.messages.model.settings.OtpAutoDelete
import com.dhananjaytech.messages.model.settings.SectionSize
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Everything a page can ask for. One object for all pages, so rows do not get new lambdas while scrolling. */
@Stable
internal interface PageActions : RowActions, CardActions, SwipeTarget {
    fun openTicket(ticket: TicketUi)
    fun copyTicket(ticket: TicketUi)
    fun openTrip(ticket: TripTicketUi)
    fun copyPnr(ticket: TripTicketUi)

    /** A message has just landed in a row of this tab. */
    fun landed(tab: CategoryId)
    fun hideBackup()
    val backUp: (() -> Unit)?
    fun openTab(tab: TabUi)
    fun shortcut(which: HomeShortcut)
    val editHome: (() -> Unit)?
    val request: (() -> Unit)?

    /** The finger is on this chat, or no longer. */
    fun touch(chat: ConversationId?)
}

/** Why the inbox may be empty or stopped. */
internal enum class Access { FINE, NOT_DEFAULT, NO_PERMISSION }

@Immutable
internal data class PageLook(
    val edge: Dp, val bottom: Dp, val swipes: SwipeSetup, val density: ListDensity, val oneRow: Boolean, val columns: Int, val autoDelete: OtpAutoDelete, val access: Access,
    /** The cards stand by time, until the user gives them an order. */ val byTime: Boolean = true,
    /** So low that the ticket and the cards share one line, as on a phone held sideways. */ val low: Boolean = false,
    /** Seven days without a backup. */ val backupCard: Boolean = false,
    /** A company's message is bold only until it was looked at. */ val boldUntilSeen: Boolean = true,
) {
    val oneLine get() = density == ListDensity.ONE_LINE
}

/** Between two parts of Home. */
private val Gap = 8.dp

/** Rows with a code to copy. They also have one more part to draw, so the list keeps them apart. */
private const val CODE = "code"

private fun RowUi.type() = if (fact is Fact.Code) CODE else "row"

/** Where the rows are on the screen, for the flight of a moved message and for the round button. */
@Stable
internal class ListPlace(val list: LazyListState) {
    internal var coordinates: LayoutCoordinates? = null

    /** True for the page that is open; its neighbours may be drawn as well while the finger pulls them in. */
    var active by mutableStateOf(false)

    /** True when a row with a code to copy stands still in the lowest [room] pixels, where the round button is. */
    fun hidesCode(room: Int): Boolean {
        if (list.isScrollInProgress) return false
        val info = list.layoutInfo
        return info.visibleItemsInfo.any { it.contentType == CODE && it.offset + it.size > info.viewportEndOffset - room }
    }

    fun anchor(key: Any? = null): Pair<Any, Float>? {
        val box = coordinates?.takeIf { it.isAttached } ?: return null
        val info = list.layoutInfo
        val row = info.visibleItemsInfo.firstOrNull { if (key == null) chatOf(it.key) != null else it.key == key } ?: return null
        return row.key to box.localToRoot(Offset(0f, row.offset - info.viewportStartOffset + row.size / 2f)).y
    }

    fun of(id: String): Offset? {
        val box = coordinates?.takeIf { it.isAttached } ?: return null
        val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "row-$id" } ?: return null
        return box.localToRoot(Offset(box.size.width * 0.12f, (item.offset - list.layoutInfo.viewportStartOffset + item.size / 2).toFloat()))
    }
}

@Composable
internal fun InboxPage(
    page: InboxModel.Page, model: InboxModel, /** Without its count, which changes with each message. */ tab: TabUi?, tabs: () -> List<TabUi>, look: PageLook, place: ListPlace, actions: PageActions, words: Words, clock: AppClock,
    index: State<IndexState>,
    simName: String?, modifier: Modifier = Modifier,
) {
    val items = page.items.collectAsLazyPagingItems()
    // A cold pager starts with zero rows, so LazyColumn alone would clamp the saved index to the top.
    val saved = remember(page) { page.position }
    var restoring by remember(page) { mutableStateOf(saved != null) }
    DisposableEffect(page, place) {
        page.attach()
        onDispose {
            if (restoring && saved != null) page.detach(saved.first, saved.second)
            else page.detach(place.list.firstVisibleItemIndex, place.list.firstVisibleItemScrollOffset)
        }
    }
    val latest by rememberUpdatedState(items)
    val categoryPins by page.pinned.collectAsStateWithLifecycle()
    val count by page.count.collectAsStateWithLifecycle()
    val shortened by page.shortened.collectAsStateWithLifecycle()
    val picks by page.picks.collectAsStateWithLifecycle()
    val made = if (page.home) model.sections.collectAsStateWithLifecycle().value else emptyList()
    val locks = LocalLocks.current
    // The pinned query and Paging can report the same move on different frames. Keep the
    // ordinary row until Paging releases its key. No duplicate keys, even during rapid unpin.
    val loaded = items.itemSnapshotList.items
    // The pinned chats of a category stand above its rows. Rows without them would jump down a moment later.
    val known = page.home || categoryPins != null
    val pins = if (page.home) made.pinnedRows() else categoryPins.orEmpty()
    val unique = remember(loaded, pins) { pins.withoutPagedRows(loaded) }
    val pinned = if (page.home) emptyList() else unique
    val sections = remember(made, locks, unique) {
        locks.sections(made.orEmpty().mapNotNull {
            if (it !is PinnedUi) it else if (unique.isEmpty()) null else it.copy(rows = unique)
        })
    }
    val selection = model.selection
    val picking = selection.on
    // The row under the finger stays there when the picking begins, and so does the last one when it ends. Also compensate
    // a change in the header's measured height (especially the collapsed landscape toolbar) or the row's own height.
    val lastPicking = remember(place) { booleanArrayOf(picking) }
    val steady = remember(place) { SteadyRow(place.list) }
    val anchor = remember(place, picking) { if (lastPicking[0] != picking && place.list.canScrollBackward) steady.choose(selection.ids.firstOrNull())?.let { place.anchor(it.key) } else null }
    SideEffect {
        steady.see(picking, selection.ids.firstOrNull(), loaded, sections.pinnedPlaces(picking))
        lastPicking[0] = picking
    }
    LaunchedEffect(steady, picking) {
        delay(700)
        steady.letGo()
    }
    LaunchedEffect(place, picking) {
        if (anchor == null) return@LaunchedEffect
        withFrameNanos { }
        if (!place.list.isScrollInProgress) {
            val after = place.anchor(anchor.first)
            if (after != null && after.second != anchor.second) place.list.scrollBy(after.second - anchor.second)
        }
    }
    // What a card says is not said again by its row.
    val carded = remember(sections) { sections.filterIsInstance<CardsUi>().flatMap { it.cards }.mapNotNullTo(HashSet()) { it.message } }
        .let { shown -> (sections.firstOrNull { it is TripTicketUi } as? TripTicketUi)?.messageId?.let { shown + it } ?: shown }
    val pull = rememberPull(picking)
    if (page.home) {
        DisposableEffect(model) { onDispose { model.stopFarewells() } }
        LaunchedEffect(place.list, picking, place.active) {
            snapshotFlow { picking || !place.active || place.list.isScrollInProgress }.collect { if (it) model.stopFarewells() }
        }
    }
    val waiting = !known || items.itemCount == 0 && (made == null || count == null ||
        (count ?: 0) > (pinned.size + sections.pinnedRows().size) && items.loadState.refresh is LoadState.Loading)
    val rowsStand by rememberUpdatedState(known)
    if (saved != null) LaunchedEffect(page, items) {
        snapshotFlow { Triple(latest.itemCount, latest.loadState, rowsStand) }.first { (size, loads, stands) ->
            if (!stands || loads.refresh is LoadState.Loading) return@first false
            if (size == 0 || size > saved.first || loads.append.endOfPaginationReached || loads.append is LoadState.Error || place.list.isScrollInProgress) true
            else { latest[size - 1]; false }
        }
        if (!place.list.isScrollInProgress) place.list.requestScrollToItem(saved.first, saved.second)
        restoring = false
    }
    val blank = !waiting && count == 0 && items.itemCount == 0 && pinned.isEmpty() && sections.all { it is ShortcutsUi }
    // The first ticket can arrive after the pager. Only a later code should drop in.
    val stood = remember(made != null) { sections.firstNotNullOfOrNull { (it as? TicketUi)?.chat } }
    // Android's "fully drawn" time of a start, and the sign for the work that waits for the rows (RealGraph.kt).
    // Without rows the page is also ready once the list has answered: all chats can be pinned, or the read has failed.
    ReportDrawnWhen { rowsStand && items.itemCount > 0 || count == 0 || items.loadState.refresh !is LoadState.Loading }

    val entrance = remember(page) { Animatable(1f) }
    val motion = AppTheme.motion
    val atRest by remember(place) { derivedStateOf { !place.list.isScrollInProgress && place.list.firstVisibleItemIndex == 0 } }
    val hasCard = sections.any { it is CardsUi || it is TicketUi || it is TripTicketUi }
    val ready = items.itemCount > 0 || hasCard
    LaunchedEffect(ready, place.active, atRest, motion, picking) {
        if (!page.home || model.memory.sorted || !ready || !place.active) return@LaunchedEffect
        model.memory.sort()
        if (motion.off || !atRest || picking) return@LaunchedEffect
        entrance.snapTo(0.8f)
        entrance.animateTo(1f, motion.fade(140))
    }
    val active = place.active
    SeenRows(place.list, { pinned.asSequence() + sections.pinnedRows() + latest.itemSnapshotList.items.asSequence().mapNotNull { (it as? ListItem.Row)?.row } }, active && !picking, model)
    // A new message on top of a list that nobody moves: it lands. Nothing rings while the phone is still being read.
    val bell = remember(page) { Doorbell() }
    val topRow = (0 until minOf(3, items.itemCount)).firstNotNullOfOrNull { (items.peek(it) as? ListItem.Row)?.row }
    val arrival = remember(page) { Arrival() }
    val inserted = remember(page, topRow?.messageId) { arrival.inserted(topRow) }
    LaunchedEffect(topRow?.messageId, active, atRest, picking, motion) {
        val id = bell.ring(topRow, clock.now(), active && !picking && !index.value.busy() && atRest && inserted)
        if (id != null && topRow != null && !motion.off) arrival.land(id, motion) { actions.landed(topRow.category) }
    }
    SideEffect { arrival.previous = loaded }
    val cards = rememberCardGroups(place.list)
    val rowNow = remember(carded, active, cards, motion, atRest, picking) {
        RowsNow(carded, arrival, active, cards) { if (active && atRest && !picking && !motion.off && entrance.isRunning) entrance.value else 1f }
    }
    if (active && !picking) OfferSeeker({ latest.itemSnapshotList.items }, items.itemCount, model)
    val busy by remember(index) { derivedStateOf { index.value.busy() } }
    val reading = rememberReading(busy)
    Box(modifier.fillMaxSize().dragSelect(picking, place.list, selection).touchAhead(!picking, place.list, actions::touch)) {
        Pocket(pull, Modifier.align(Alignment.TopCenter))
        LazyColumn(
            Modifier.fillMaxSize().onPlaced { place.coordinates = it }.graphicsLayer { translationY = pull.shift.value }.nestedScroll(pull).cardGroups(cards, look.edge),
            place.list, PaddingValues(bottom = look.bottom),
        ) {
            // Always first, so a new message comes in below it and is seen at the top of the list.
            item("top", "gap") { Spacer(Modifier.height(4.dp)) }
            if (look.access != Access.FINE && !blank) item("access", "notice") { AccessCard(look.access, actions.request, Modifier.padding(horizontal = look.edge).padding(bottom = Gap)) }
            if (reading.shown && page.home) item("index", "notice") { ReadingCard(index.value, reading, Modifier.padding(horizontal = look.edge).padding(bottom = Gap)) }
            sections(sections, tabs, look, model, actions, words, clock, rowNow, stood)
            if (look.backupCard && page.home && !reading.shown && !blank) item("backup", "notice") {
                Aside(picking) { BackupCard(actions.backUp ?: {}, actions::hideBackup, Modifier.padding(horizontal = look.edge).padding(bottom = Gap)) }
            }
            if (pinned.isNotEmpty()) pinnedRows(pinned, null, look, model, actions, words, picks?.groups?.get(Picks.PINNED), rowNow)
            val named = sections.any { it is PinnedUi && it.title != null && (picking || it.size == SectionSize.MEDIUM) }
            if (known) messages(items, look, model, actions, words, firstBand = !named, firstCard = !hasCard, picks?.groups, rowNow, nudges = page.home && atRest && !picking && active && !reading.shown && !blank)
            when {
                waiting && items.loadState.refresh !is LoadState.Error -> item("loading", "notice") { SkeletonCard(Modifier.padding(horizontal = look.edge)) }
                blank -> item("blank", "blank") { Box(Modifier.padding(horizontal = look.edge).plate(AppTheme.shapes.card)) { Blank(tab, page.home, look.access, simName, busy, actions.request) } }
                items.itemCount == 0 && items.loadState.refresh is LoadState.Error -> item("error", "blank") {
                    EmptyState(stringResource(R.string.inbox_load_failed), LineIcons.Alert.ref, Modifier.padding(horizontal = look.edge).plate(AppTheme.shapes.card), action = stringResource(DesignR.string.common_try_again), onAction = { items.retry() })
                }
                items.loadState.append is LoadState.Error -> item("more", "notice") {
                    Box(Modifier.fillMaxWidth().padding(top = 8.dp), Alignment.Center) { SmallButton(stringResource(DesignR.string.common_try_again), { items.retry() }) }
                }
            }
            if (shortened && !picking) item("all", "notice") {
                AppButton(stringResource(R.string.inbox_show_all), { model.showAll() }, Modifier.fillMaxWidth().padding(horizontal = look.edge).padding(top = 2.dp), ButtonKind.Quiet)
            }
            item("end", "gap") { Spacer(settling().cardAnchor(cards, "end")) }
        }
    }
}

internal fun IndexState.busy() = phase == com.dhananjaytech.messages.model.IndexPhase.FIRST_READ || phase == com.dhananjaytech.messages.model.IndexPhase.REBUILDING

/**
 * A row or section that glides when its neighbours change, and fades when it goes. Nothing runs when nothing changes.
 * While it [fadesIn], everything outside its own place is cut off.
 */
@Composable
internal fun LazyItemScope.settling(fadesIn: Boolean = true, motion: AppMotion = AppTheme.motion): Modifier =
    if (motion.off) Modifier else Modifier.animateItem(if (fadesIn) motion.fade() else null, if (motion.full) motion.spring(Springs.Settle) else null, motion.fade(140))

/** A part of Home that is no chat. While chats are picked it stays where it is, pale and out of reach. */
@Composable
private fun LazyItemScope.Aside(picking: Boolean, content: @Composable () -> Unit) {
    val shown = animateFloatAsState(if (picking) 0.4f else 1f, AppTheme.motion.fade(), label = "aside")
    Box(settling().graphicsLayer { alpha = shown.value }.then(if (picking) Modifier.clearAndSetSemantics { } else Modifier)) {
        content()
        // Over it, so the list still scrolls when the finger starts here.
        if (picking) Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { } })
    }
}

/**
 * When the picking of chats begins or ends, rows come or go among the others: only then the chat of the ticket is a row
 * of its own. One row keeps its place on the screen, the held one.
 */
private class SteadyRow(private val list: LazyListState) {
    private var picking: Boolean? = null
    private var rows: List<ListItem> = emptyList()
    private var above = 0
    private var row: LazyListItemInfo? = null
    private var index = 0
    private var order = 0
    private var held: ConversationId? = null

    private fun orderOf(key: Any): Int = rows.indexOfFirst { it.key == key }.let { if (it < 0) it else it + above }

    /** The chat that is held or was held, or the last one on the screen. A pinned chat stands above everything that comes. */
    fun choose(held: ConversationId?): LazyListItemInfo? {
        val seen = list.layoutInfo.visibleItemsInfo.filter { chatOf(it.key) != null && orderOf(it.key) >= 0 }
        return seen.firstOrNull { chatOf(it.key) == (held ?: this.held) } ?: if (held == null) seen.lastOrNull() else null
    }

    /** After each composition, before its layout. [above] = the places of the pinned chats, which change with the picking too. */
    fun see(picking: Boolean, held: ConversationId?, rows: List<ListItem>, above: Int) {
        val turned = this.picking != null && this.picking != picking
        if (turned) row = choose(held)?.also { index = it.index; order = orderOf(it.key) }
        this.picking = picking
        this.held = if (picking) held ?: this.held else null
        this.rows = rows
        this.above = above
        val row = row ?: return
        val now = orderOf(row.key)
        if (now < 0 || list.isScrollInProgress) return letGo()
        // At the turn the bands above get another height too.
        if (now == order && !turned) return
        index += now - order
        order = now
        list.requestScrollToItem(index, -row.offset)
    }

    fun letGo() { row = null }
}

private fun List<SectionUi>.pinnedPlaces(picking: Boolean): Int {
    val pinned = firstNotNullOfOrNull { it as? PinnedUi } ?: return 0
    return if (picking || pinned.size == SectionSize.MEDIUM) pinned.rows.size + 1 else 1
}

private fun LazyListScope.sections(sections: List<SectionUi>, tabs: () -> List<TabUi>, look: PageLook, model: InboxModel, actions: PageActions, words: Words, clock: AppClock, now: RowsNow, stood: ConversationId?) {
    val picking = model.selection.on
    val first = sections.indexOfFirst { it is CardsUi || it is TicketUi || it is TripTicketUi }
    fun Modifier.firstCard(index: Int) = if (index == first) graphicsLayer { alpha = now.entrance() } else this
    var editShown = actions.editHome == null
    var strips = 0
    var i = 0
    while (i < sections.size) {
        val section = sections[i]
        val position = i
        // On a low screen the ticket leaves the other half of its line to the cards.
        val beside = look.low && (section is TicketUi || section is TripTicketUi)
        val run = if (!look.oneRow) emptyList() else sections.drop(if (beside) i + 1 else i).takeWhile { it is CardsUi && it.size != SectionSize.LARGE }.map { it as CardsUi }
        val ticket: (@Composable (Modifier) -> Unit)? = when (section) {
            is TicketUi -> ({ place ->
                Ticket(
                    section, clock, model.copied == section.code, model.slim == section.messageId, section.chat in model.revealed, look.autoDelete, { actions.copyTicket(section) }, { model.reveal(section.chat) },
                    { actions.openTicket(section) }, { model.expire(section.messageId) }, { model.slim = section.messageId }, place.shared("message-" + section.messageId.value, sameContent = false),
                    drops = section.chat != stood,
                )
            })
            is TripTicketUi -> ({ place ->
                TripTicket(
                    section, { actions.copyPnr(section) }, { actions.openTrip(section) },
                    if (section.messageId == null) place else place.shared("message-" + section.messageId.value, sameContent = false),
                )
            })
            else -> null
        }
        if (run.isNotEmpty()) {
            val edit = actions.editHome.takeIf { !editShown }
            editShown = true
            if (ticket != null) item("ticket", "ticket") {
                Aside(picking) {
                    Row(Modifier.firstCard(position).padding(bottom = Gap), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.padding(start = look.edge).width(TicketWidth)) { ticket(Modifier) }
                        CardStrip(run, actions, look.edge, edit, look.byTime, Modifier.weight(1f))
                    }
                }
            } else item("strip-${strips++}", "strip") { Aside(picking) { CardStrip(run, actions, look.edge, edit, look.byTime, Modifier.firstCard(position).padding(bottom = Gap)) } }
            i += run.size + if (ticket != null) 1 else 0
            continue
        }
        i++
        when (section) {
            is TicketUi, is TripTicketUi -> item("ticket", "ticket") {
                Aside(picking) { Box(Modifier.firstCard(position).padding(horizontal = look.edge).padding(bottom = Gap).then(if (look.low) Modifier.widthIn(max = TicketWidth) else Modifier)) { ticket?.invoke(Modifier) } }
            }
            is CardsUi -> item("cards-" + section.kind, "cards") { Aside(picking) { CardStack(section, look.columns, actions, Modifier.firstCard(position).padding(horizontal = look.edge).padding(bottom = 2.dp)) } }
            // Every pinned chat can be picked, so then each of them has a row.
            is PinnedUi -> when (if (picking) SectionSize.MEDIUM else section.size) {
                SectionSize.SMALL -> item("faces", "faces") { PinnedFaces(section.rows, look.edge, actions::open, { actions.hold(HomeSectionKind.PINNED) }, settling().padding(bottom = Gap)) }
                SectionSize.MEDIUM -> pinnedRows(section.rows, section.title, look, model, actions, words, null, now)
                SectionSize.LARGE -> item("pinned-cards", "faces") { PinnedCards(section.rows, look.edge, actions, settling().padding(bottom = Gap)) }
            }
            is UnreadUi -> if (section.size == SectionSize.SMALL) {
                item("unread-chips", "faces") { Aside(picking) { UnreadChips(tabs().filter { it.unread > 0 }, look.edge, actions::openTab, Modifier.padding(bottom = Gap)) } }
            } else {
                val rows = section.rows.take(if (section.size == SectionSize.MEDIUM) 3 else Int.MAX_VALUE)
                item("unread", "cards") {
                    Aside(picking) {
                        AppCard(Modifier.padding(horizontal = look.edge).padding(bottom = Gap)) {
                            SectionBand(
                                (section.title ?: stringResource(DesignR.string.common_unread_messages)) + "  " + section.total, action = stringResource(DesignR.string.common_mark_all_read), onAction = { actions.shortcut(HomeShortcut.MARK_ALL_READ) },
                            )
                            rows.forEachIndexed { n, row -> ChatRow(row, actions, divider = n > 0, revealed = row.id in model.revealed, copied = row.isCopied(model.copied), bold = rememberBold(row, model, look), travels = false, sorts = true) }
                        }
                    }
                }
            }
            is ShortcutsUi -> item("shortcuts", "cards") {
                Aside(picking) { Shortcuts(section, actions.moving == HomeSectionKind.SHORTCUTS, actions::shortcut, { actions.hold(HomeSectionKind.SHORTCUTS) }, Modifier.padding(horizontal = look.edge).padding(bottom = Gap)) }
            }
        }
    }
}

internal fun RowUi.isCopied(code: String?) = code != null && (fact as? Fact.Code)?.code == code

internal fun List<RowUi>.withoutPagedRows(loaded: List<ListItem>): List<RowUi> {
    if (isEmpty() || loaded.isEmpty()) return this
    val ids = mapTo(HashSet()) { it.id }
    for (item in loaded) if (item is ListItem.Row) ids.remove(item.row.id)
    return if (ids.size == size) this else filter { it.id in ids }
}

@Stable
internal class RowsNow(val carded: Set<MessageId>, val arrival: Arrival, val active: Boolean, val cards: CardGroups, val entrance: () -> Float)

/** A card above the list says the rest. */
private fun RowUi.beside(now: RowsNow): RowUi = if (brief != null && messageId in now.carded) brief else this

/** After "Mark all read" the dots leave one after another. */
private fun InboxModel.dotDelay(row: RowUi, n: Int): Int = if (row.unread == 0 && android.os.SystemClock.uptimeMillis() - allReadAt < 1_000) n.coerceAtMost(8) * 20 else 0

private fun List<SectionUi>?.pinnedRows(): List<RowUi> = this?.firstNotNullOfOrNull { (it as? PinnedUi)?.rows }.orEmpty()

/** Pinned chats carry a pin beside their name, so they have a band only when the user gave the section a name. */
private fun LazyListScope.pinnedRows(rows: List<RowUi>, title: String?, look: PageLook, model: InboxModel, actions: PageActions, words: Words, group: Set<ConversationId>?, now: RowsNow) {
    if (title == null) item("head-pinned", "gap") { Spacer(settling().cardAnchor(now.cards, "head-pinned")) }
    if (title != null) item("band-pinned", "band") {
        val ids = group ?: rows.mapTo(HashSet()) { it.id }
        val selection = model.selection
        Band(
            title, settling().padding(horizontal = look.edge).cardSlice(now.cards, "band-pinned", first = true, last = false, band = true), selection.on, ids.size, selection.covers(ids),
            { if (selection.on) selection.toggle(ids) else model.pick() },
        )
    }
    items(rows.size, { "row-" + rows[it].id.value }, { rows[it].beside(now).type() }) { n ->
        val last = n == rows.lastIndex
        ListRow(rows[n].beside(now), n > 0, look, model, actions, words, settling().padding(start = look.edge, end = look.edge, bottom = if (last) Gap else 0.dp).cardSlice(now.cards, "row-" + rows[n].id.value, first = title == null && n == 0, last = last), now.active, now.arrival, model.dotDelay(rows[n], n))
    }
}

private fun LazyListScope.messages(
    items: LazyPagingItems<ListItem>, look: PageLook, model: InboxModel, actions: PageActions, words: Words, firstBand: Boolean, firstCard: Boolean,
    groups: Map<String, Set<ConversationId>>?, now: RowsNow, nudges: Boolean,
) {
    val keys = items.itemKey { it.key }
    items(items.itemCount, keys, items.itemContentType { if (it is ListItem.Row) it.row.beside(now).type() else "band" }) { n ->
        val item = items[n]
        // The card ends where the next band starts.
        val next = if (n + 1 < items.itemCount) items.peek(n + 1) else null
        val last = n + 1 >= items.itemCount || next is ListItem.Band
        val place = settling(fadesIn = item !is ListItem.Row && now.arrival.previous.isNotEmpty()).padding(start = look.edge, end = look.edge, bottom = if (last) Gap else 0.dp)
        when (item) {
            is ListItem.Band -> {
                val selection = model.selection
                val ids = groups?.get(item.group.key).orEmpty()
                // "Select" stands once on a page. A long press on any row does the same.
                Band(
                    item.group.title, place.cardSlice(now.cards, item.key, first = true, last = false, band = true), selection.on, ids.size, selection.covers(ids),
                    if (selection.on || (n == 0 && firstBand)) ({ if (selection.on) selection.toggle(ids) else model.pick() }) else null,
                )
            }
            is ListItem.Row -> {
                val first = n == 0
                val before = if (n > 0) items.peek(n - 1) else null
                val top = first || (n == 1 && before is ListItem.Band)
                val face = if (firstCard && top) place.graphicsLayer { alpha = now.entrance() } else place
                ListRow(item.row.beside(now), before is ListItem.Row, look, model, actions, words, face.cardSlice(now.cards, item.key, first, last), now.active, now.arrival, model.dotDelay(item.row, n), nudges && top)
            }
            // Not loaded yet: a quiet row of the same height.
            null -> SkeletonRow(place.cardSlice(now.cards, keys(n), n == 0, last))
        }
    }
}

@Composable
private fun rememberBold(row: RowUi, model: InboxModel, look: PageLook): Boolean = remember(row, model, look.boldUntilSeen) { derivedStateOf { model.isBold(row) } }.value

/** A fact about one row, taken from a state of the whole page: only the rows whose answer changes are composed again. */
@Composable
private fun rememberFact(row: RowUi, model: InboxModel, fact: () -> Boolean): Boolean = remember(row, model) { derivedStateOf(fact) }.value

/** One chat. It gets only what it shows, so a message in another chat leaves it alone. */
@Composable
private fun ListRow(
    row: RowUi, divider: Boolean, look: PageLook, model: InboxModel, actions: PageActions, words: Words, modifier: Modifier, active: Boolean, arrival: Arrival, dotDelay: Int, nudges: Boolean = false,
) {
    val selection = model.selection
    val locks = LocalLocks.current
    @Suppress("NAME_SHADOWING") val row = remember(row, locks) { locks.row(row) }
    val swipes = rememberSwipes(row, look.swipes, actions, words)
    val departure = remember(row.id) { model.takeDeparture(row.id) }
    Column(modifier.landing(arrival, row.messageId)) {
        val still = !selection.on
        val line = @Composable {
            ChatRow(
                row, actions, divider = divider, selecting = selection.on, selected = rememberFact(row, model) { selection.on && row.id in selection.ids },
                revealed = rememberFact(row, model) { row.id in model.revealed }, copied = rememberFact(row, model) { row.isCopied(model.copied) }, bold = rememberBold(row, model, look), dotDelay = dotDelay, more = swipes.spoken, sorts = true,
            )
        }
        val hint = remember(row.id, look.swipes) { if (!model.memory.nudged) SwipeDemo(swipes.left == null, model.memory::nudge) else null }
        Swipeable(
            swipes, look.swipes, enabled = still, departure = departure,
            onDeparture = { model.depart(row.id, it) },
            demo = hint?.takeIf { nudges && (!model.memory.nudged || it.started) },
        ) { line() }
        if (active) Offer(row, still && !row.muted && rememberFact(row, model) { model.offer == row.id }, model, actions)
    }
}

/** Under a sender with many unread offers, once: be quiet, or go away. */
@Composable
private fun Offer(row: RowUi, shown: Boolean, model: InboxModel, actions: PageActions) {
    var was by remember(row.id) { mutableStateOf(shown) }
    if (shown) was = true
    if (!was) return
    FoldAway(shown) {
        LaunchedEffect(row.id) { model.memory.ask(row.id) }
        val mute = stringResource(DesignR.string.common_mute)
        val block = stringResource(DesignR.string.common_block)
        val close = stringResource(DesignR.string.common_close)
        val start = if (AppTheme.spec.showPictures) AppTheme.sizes.avatar + 26.dp else 14.dp
        fun answer(action: ConversationAction?) {
            model.offer = null
            if (action != null) actions.act(row, action)
        }
        Row(Modifier.fillMaxWidth().padding(start = start, end = 8.dp, bottom = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            SmallButton(mute, { answer(ConversationAction.MUTE) }, icon = LineIcons.Mute, soft = true, spoken = stringResource(DesignR.string.common_pair, mute, row.title))
            SmallButton(block, { answer(ConversationAction.BLOCK) }, icon = LineIcons.ShieldAlert, spoken = stringResource(DesignR.string.common_pair, block, row.title))
            Spacer(Modifier.weight(1f))
            Box(Modifier.smallTap(onClick = { answer(null) }).size(30.dp).semantics { contentDescription = close }, Alignment.Center) { AppIcon(LineIcons.Close, size = 16.dp, tint = AppTheme.colors.inkSoft) }
        }
    }
}

private const val MANY_OFFERS = 5

/** Looks for a company that sends offers which nobody opens. The bold marks and the answers are kept, so each sender is asked about once. */
@Composable
private fun OfferSeeker(rows: () -> List<ListItem>, count: Int, model: InboxModel) {
    LaunchedEffect(count) {
        if (model.offer != null) return@LaunchedEffect
        model.offer = rows().firstNotNullOfOrNull { item ->
            (item as? ListItem.Row)?.row?.takeIf { it.company && it.category == CategoryId.OFFERS && it.unread >= MANY_OFFERS && !it.muted && it.id.value !in model.memory.asked }?.id
        }
    }
}

private const val LOOKED_AT = 2_000L

/**
 * A company's new message is bold until it was fully in view for two seconds without scrolling, with the app in front.
 * Nothing is marked as read by this: the count, the filter "Unread" and the phone's own store stay as they are.
 */
@Composable
private fun SeenRows(list: LazyListState, /** Those of the page from the top. They are read only as far as the last one on the screen. */ rows: () -> Sequence<RowUi>, active: Boolean, model: InboxModel) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val locks by rememberUpdatedState(LocalLocks.current)
    val known by rememberUpdatedState(rows)
    LaunchedEffect(list, active, lifecycle) {
        if (!active) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            coroutineScope {
                val waiting = HashMap<MessageId, Job>()
                snapshotFlow {
                    if (list.isScrollInProgress) return@snapshotFlow emptySet()
                    val info = list.layoutInfo
                    val end = info.viewportEndOffset - info.afterContentPadding
                    val chats = info.visibleItemsInfo.filter { it.offset >= info.viewportStartOffset && it.offset + it.size <= end }.mapNotNullTo(HashSet()) { chatOf(it.key) }
                    if (chats.isEmpty()) return@snapshotFlow emptySet()
                    known().filter { it.id in chats }.take(chats.size).filter { it.company && it.unread > 0 && !locks.hides(it.id, it.money) && model.isBold(it) }.mapNotNullTo(HashSet()) { it.messageId }
                }.distinctUntilChanged().collect { inView ->
                    waiting.keys.filter { it !in inView }.forEach { waiting.remove(it)?.cancel() }
                    inView.filter { it !in waiting }.forEach { id -> waiting[id] = launch { delay(LOOKED_AT); model.saw(id) } }
                }
            }
        }
    }
}

/** Large pinned chats: a card each, with the last message. */
@Composable
private fun PinnedCards(rows: List<RowUi>, edge: Dp, actions: PageActions, modifier: Modifier) {
    val options = stringResource(R.string.inbox_card_options)
    androidx.compose.foundation.lazy.LazyRow(modifier.fillMaxWidth(), rememberStart(rows.firstOrNull()?.id), PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(rows.size, { rows[it].id.value }) { n ->
            val row = rows[n]
            val shape = AppTheme.shapes.card
            Column(
                Modifier.width(196.dp).cardSurface(shape).tap(press = 0.985f, onLongClick = { actions.hold(HomeSectionKind.PINNED) }, longLabel = options) { actions.open(row) }
                    .semantics(mergeDescendants = true) { contentDescription = row.spoken }.padding(14.dp),
                Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    PictureTile(row.picture, 40.dp)
                    Column(Modifier.weight(1f)) {
                        AppText(row.title, style = AppTheme.type.bodyStrong, maxLines = 1)
                        AppText(row.time, style = AppTheme.type.meta, color = AppTheme.colors.inkSoft, maxLines = 1)
                    }
                    com.dhananjaytech.messages.design.component.UnreadBadge(row.unread)
                }
                AppText(row.snippet.payColours(), Modifier.heightIn(min = 38.dp), AppTheme.type.snippet, AppTheme.colors.inkSoft, maxLines = 2)
            }
        }
    }
}

@Composable
internal fun SkeletonRow(modifier: Modifier = Modifier) {
    val colors = AppTheme.colors
    val sizes = AppTheme.sizes
    Row(modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = sizes.rowPadding), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Box(Modifier.size(sizes.avatar).drawBehind { drawRoundRect(colors.track, cornerRadius = CornerRadius(size.width * 0.32f)) })
        Box(
            Modifier.weight(1f).height(if (sizes.oneLine) 28.dp else 42.dp).drawBehind {
                val r = CornerRadius(5.dp.toPx())
                drawRoundRect(colors.track, Offset(0f, 3.dp.toPx()), Size(size.width * 0.38f, 12.dp.toPx()), r)
                if (!sizes.oneLine) drawRoundRect(colors.track, Offset(0f, 26.dp.toPx()), Size(size.width * 0.82f, 11.dp.toPx()), r)
            },
        )
    }
}

/** Rows that are still coming. */
@Composable
internal fun SkeletonCard(modifier: Modifier = Modifier, rows: Int = 7) {
    val loading = stringResource(R.string.inbox_loading)
    AppCard(modifier.semantics { contentDescription = loading }) { Column { repeat(rows) { SkeletonRow() } } }
}

@Composable
private fun Blank(tab: TabUi?, home: Boolean, access: Access, simName: String?, busy: Boolean, request: (() -> Unit)?) {
    val colors = AppTheme.colors
    when {
        busy -> SkeletonCard()
        access != Access.FINE -> EmptyState(
            stringResource(if (access == Access.NOT_DEFAULT) DesignR.string.common_not_default_app else DesignR.string.common_sms_access_is_off), LineIcons.Message.ref,
            action = stringResource(if (access == Access.NOT_DEFAULT) DesignR.string.common_set_default_app else R.string.inbox_allow_messages), onAction = request ?: {},
        )
        home && simName == null -> EmptyState(stringResource(DesignR.string.common_no_messages_yet), emptyPicture)
        else -> EmptyState(if (simName == null) stringResource(R.string.inbox_nothing_here) else stringResource(R.string.inbox_nothing_here_on, simName), tab?.icon ?: emptyPicture, color = tab?.color ?: colors.accent)
    }
}

/** The app may read but is not the default app, or may not read: one line and one button. */
@Composable
private fun AccessCard(access: Access, request: (() -> Unit)?, modifier: Modifier) {
    val colors = AppTheme.colors
    AppCard(modifier, fill = colors.warnSoft) {
        Row(Modifier.padding(start = 14.dp, end = 12.dp).heightIn(min = 58.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            AppIcon(LineIcons.Alert, size = 22.dp, tint = colors.warn)
            AppText(stringResource(if (access == Access.NOT_DEFAULT) DesignR.string.common_not_default_app else DesignR.string.common_sms_access_is_off), Modifier.weight(1f).padding(vertical = 8.dp), AppTheme.type.bodyStrong)
            SmallButton(stringResource(if (access == Access.NOT_DEFAULT) DesignR.string.common_set_default_short else DesignR.string.common_allow), request ?: {})
        }
    }
}

/** The card "Sorting …" stays a moment after the work is done: full bar, a tick, and it folds away. */
@Stable
internal class Reading(busy: Boolean) {
    var shown by mutableStateOf(busy)
    var done by mutableStateOf(false)
}

@Composable
private fun rememberReading(busy: Boolean): Reading {
    val reading = remember { Reading(busy) }
    LaunchedEffect(busy) {
        if (busy) { reading.done = false; reading.shown = true } else if (reading.shown) reading.done = true
    }
    return reading
}

/** The first read of a phone with many messages. The list fills under it, so the app can be used at once. */
@Composable
private fun ReadingCard(index: IndexState, reading: Reading, modifier: Modifier) {
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    val done = reading.done
    val share = if (done) 1f else if (index.total > 0) index.done.toFloat() / index.total else 0f
    val bar = remember { Animatable(share) }
    val tick = remember { Animatable(0f) }
    var open by remember { mutableStateOf(true) }
    LaunchedEffect(share, done) {
        bar.animateTo(share, motion.tween(AppMotion.Standard))
        if (!done) return@LaunchedEffect
        tick.animateTo(1f, motion.tween(AppMotion.Quick))
        if (!motion.off) delay(900)
        open = false
        if (motion.full) delay(motion.millis(AppMotion.Slow).toLong())
        reading.shown = false
    }
    // The last numbers stay on the card while it says that it is done.
    val words = remember { mutableStateOf("") }
    val now = if (index.total > 0) pluralStringResource(R.plurals.inbox_reading_count, index.total, group(index.done.toString(), indian = true), group(index.total.toString(), indian = true)) else stringResource(R.string.inbox_reading)
    if (!done) words.value = now
    FoldAway(open) {
        AppCard(modifier) {
            Column(Modifier.padding(14.dp).semantics(mergeDescendants = true) { progressBarRangeInfo = ProgressBarRangeInfo(share, 0f..1f) }, Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppText(if (done) stringResource(R.string.inbox_sorted) else words.value, Modifier.weight(1f), AppTheme.type.bodyStrong)
                    if (done) Spacer(Modifier.size(18.dp).drawBehind { drawTick(tick.value, colors.accentTone) })
                }
                Box(
                    Modifier.fillMaxWidth().height(6.dp).drawBehind {
                        val r = CornerRadius(size.height / 2)
                        drawRoundRect(colors.trackStrong, cornerRadius = r)
                        drawRoundRect(colors.accent, size = Size((size.width * bar.value).coerceAtLeast(size.height), size.height), cornerRadius = r)
                    },
                )
            }
        }
    }
}

/** A tick that is drawn from its short end, [share] of it. */
private fun DrawScope.drawTick(share: Float, color: Color) {
    if (share <= 0f) return
    val w = size.width
    val whole = Path().apply {
        moveTo(w * 0.16f, w * 0.54f)
        lineTo(w * 0.40f, w * 0.77f)
        lineTo(w * 0.85f, w * 0.25f)
    }
    val measure = PathMeasure().apply { setPath(whole, false) }
    val part = Path().also { measure.getSegment(0f, measure.length * share, it, true) }
    drawPath(part, color, style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** Once a week has gone by without a backup. "Hide" is for good. */
@Composable
private fun BackupCard(onBackUp: () -> Unit, onHide: () -> Unit, modifier: Modifier) {
    AppCard(modifier) {
        Row(Modifier.padding(start = 14.dp, end = 6.dp).heightIn(min = 58.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            AppIcon(LineIcons.Cloud, size = 22.dp, tint = AppTheme.colors.accentTone)
            if (AppTheme.bigText) Column(Modifier.weight(1f).padding(vertical = 10.dp), Arrangement.spacedBy(8.dp)) {
                AppText(stringResource(R.string.inbox_no_backup), style = AppTheme.type.bodyStrong)
                Row(verticalAlignment = Alignment.CenterVertically) { BackupButtons(onBackUp, onHide) }
            } else {
                AppText(stringResource(R.string.inbox_no_backup), Modifier.weight(1f).padding(vertical = 8.dp), AppTheme.type.bodyStrong)
                BackupButtons(onBackUp, onHide)
            }
        }
    }
}

@Composable
private fun BackupButtons(onBackUp: () -> Unit, onHide: () -> Unit) {
    SmallButton(stringResource(R.string.inbox_back_up), onBackUp, soft = true)
    TextAction(stringResource(R.string.inbox_hide), onHide, style = AppTheme.type.buttonSmall, color = AppTheme.colors.inkSoft)
}

/** The ticket is as wide as on a phone that stands upright. */
private val TicketWidth = 366.dp
