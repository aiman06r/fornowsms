package com.dhananjaytech.messages.inbox.search

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.sensitiveContent
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.EmptyState
import com.dhananjaytech.messages.design.component.FilterChip
import com.dhananjaytech.messages.design.component.GroupTitle
import com.dhananjaytech.messages.design.component.MessageRow
import com.dhananjaytech.messages.design.component.RoundButton
import com.dhananjaytech.messages.design.component.SearchField
import com.dhananjaytech.messages.design.component.SectionBand
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.SmallButton
import com.dhananjaytech.messages.design.component.SolidTile
import com.dhananjaytech.messages.design.component.TextAction
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.component.ToastHost
import com.dhananjaytech.messages.design.component.cardSlice
import com.dhananjaytech.messages.design.component.edgeFade
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.rememberToastState
import com.dhananjaytech.messages.design.component.sky
import com.dhananjaytech.messages.design.glass.BarAction
import com.dhananjaytech.messages.design.glass.GlassActionBar
import com.dhananjaytech.messages.design.glass.glassBarTop
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.shared
import com.dhananjaytech.messages.design.phone.TellWhenFull
import com.dhananjaytech.messages.design.phone.rememberOwnerKey
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.LocalCodesHiddenWhenShared
import com.dhananjaytech.messages.inbox.ListNav
import com.dhananjaytech.messages.inbox.R
import com.dhananjaytech.messages.inbox.common.Place
import com.dhananjaytech.messages.inbox.common.WhenShown
import com.dhananjaytech.messages.inbox.home.MoreSheet
import com.dhananjaytech.messages.inbox.home.MoveSheet
import com.dhananjaytech.messages.inbox.home.SkeletonCard
import com.dhananjaytech.messages.inbox.home.SkeletonRow
import com.dhananjaytech.messages.inbox.row.LocalLocks
import com.dhananjaytech.messages.inbox.row.PictureTile
import com.dhananjaytech.messages.inbox.row.PreviewLines
import com.dhananjaytech.messages.inbox.row.RowUi
import com.dhananjaytech.messages.inbox.select.SelectHeader
import com.dhananjaytech.messages.inbox.select.Selection
import com.dhananjaytech.messages.inbox.text.rememberWords
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.SimFilter
import com.dhananjaytech.messages.model.settings.LockScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private val Edge = 12.dp

/** What lies over the picked results: they stand for these chats. */
private sealed interface PickedSheet {
    data class Move(val ids: Set<ConversationId>, val row: RowUi?) : PickedSheet
    data class More(val ids: Set<ConversationId>, val pinned: Boolean, val muted: Boolean) : PickedSheet
}

private enum class Sheet { PERSON, AMOUNT, DATE, SIM, CATEGORY }

@Composable
internal fun Search(graph: AppGraph, nav: ListNav, modifier: Modifier, inChat: ConversationId?, model: SearchModel = viewModel(key = "search-" + inChat?.value) { SearchModel(graph, inChat) }) {
    val settings by model.settings.collectAsStateWithLifecycle()
    val (words, today) = rememberWords(graph.clock, settings.language.use24Hour)
    model.speak(words, today)
    val filters by model.filters.collectAsStateWithLifecycle()
    val answer by model.answer.collectAsStateWithLifecycle()
    val query = answer.query
    // Both belong to this question, including its filters: the old results are gone before the list goes to the top.
    val hits = key(answer) { answer.hits.collectAsLazyPagingItems() }
    val count by key(answer) { answer.count.collectAsStateWithLifecycle() }
    WhenShown(model::check)
    val sims by model.sims.collectAsStateWithLifecycle()
    val tabs by model.tabs.collectAsStateWithLifecycle()
    val locks = LocalLocks.current
    val toast = rememberToastState()
    TellWhenFull(model.writes, toast)
    val unlockMoney = rememberOwnerKey(stringResource(DesignR.string.common_unlock_money)) { graph.lock.unlock(LockScope.MONEY) }
    val selection = model.selection
    val scope = rememberCoroutineScope()
    val haptics = AppTheme.haptics
    var over by remember(selection) { mutableStateOf<PickedSheet?>(null) }
    BackHandler(selection.on) { selection.stop() }
    val motion = AppTheme.motion
    val list = rememberLazyListState()
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var sheet by rememberSaveable { mutableStateOf<Sheet?>(null) }

    // The keyboard comes with the page, but not again when the user returns from a message.
    var started by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!started) {
            started = true
            runCatching { focus.requestFocus() }
        }
    }
    // Scrolling the results puts the keyboard away.
    LaunchedEffect(list, query.isEmpty) { snapshotFlow { list.isScrollInProgress }.collect { if (it && !query.isEmpty) keyboard?.hide() } }
    val answered = query.isEmpty || hits.itemCount > 0 || count == 0 || hits.loadState.refresh !is LoadState.Loading
    val fresh = remember(query) { Animatable(1f) }
    LaunchedEffect(query, answered, motion.off) {
        if (!answered || query == model.top) return@LaunchedEffect
        model.top = query
        list.requestScrollToItem(0)
        if (!query.isEmpty && !motion.off && hits.itemCount > 0) {
            fresh.snapTo(0.85f)
            fresh.animateTo(1f, motion.fade(120))
        }
    }

    val below = WindowInsets.ime.union(WindowInsets.navigationBars).only(WindowInsetsSides.Bottom)
    Box(modifier.fillMaxSize().sky()) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
            if (selection.on) {
                LaunchedEffect(answer, selection) { answer.hits.collectLatest { model.refresh(query) } }
                val full = selection.covers(model.everything)
                SelectHeader(selection, count, full, { if (full) selection.set(emptySet()) else model.pickAll() }, selection::stop)
            } else Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                RoundButton(LineIcons.Back, stringResource(DesignR.string.common_back), nav.back)
                SearchField(
                    model.text, model::type, stringResource(if (inChat == null) R.string.inbox_search_messages else R.string.inbox_search_chat),
                    Modifier.weight(1f).shared("search", sameContent = false).focusRequester(focus),
                ) { model.keep(); focusManager.clearFocus() }
            }
            val chips = rememberScrollState()
            LaunchedEffect(filters) { if (filters.any) chips.animateScrollTo(0, motion.fade()) }
            if (!selection.on) Row(Modifier.fillMaxWidth().edgeFade(chips).horizontalScroll(chips).padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
                val simChosen = when (val sim = filters.sim) {
                    SimFilter.All -> null
                    SimFilter.Unknown -> stringResource(R.string.inbox_unknown_sim)
                    is SimFilter.One -> sims.firstOrNull { it.id == sim.simId }?.let { it.label ?: it.carrier } ?: stringResource(R.string.inbox_unknown_sim)
                }
                val chip = @Composable { filter: Filter ->
                    fun drop(edit: (Filters) -> Filters): () -> Unit = { model.change(edit) }
                    @Composable
                    fun toggle(name: Int, on: Boolean, change: (Boolean) -> Unit) = stringResource(name).let { text -> FilterChip(text, text.takeIf { on }, { change(true) }, { change(false) }, menu = false) }
                    when (filter) {
                        Filter.PERSON -> if (inChat == null) FilterChip(stringResource(R.string.inbox_filter_person), filters.person?.title, { sheet = Sheet.PERSON }, drop { it.copy(person = null) })
                        Filter.AMOUNT -> if (!locks.money) FilterChip(stringResource(DesignR.string.common_amount), filters.amount?.label(), { sheet = Sheet.AMOUNT }, drop { it.copy(amount = null) })
                        Filter.DATE -> FilterChip(stringResource(DesignR.string.common_date), filters.days?.label(today, words), { sheet = Sheet.DATE }, drop { it.copy(days = null) })
                        Filter.SIM -> if (sims.size > 1 || simChosen != null) FilterChip(stringResource(DesignR.string.common_sim), simChosen, { sheet = Sheet.SIM }, drop { it.copy(sim = SimFilter.All) })
                        Filter.CATEGORY -> if (inChat == null) FilterChip(stringResource(DesignR.string.common_category), filters.category?.let { id -> tabs.firstOrNull { it.id == id }?.name ?: id.value }, { sheet = Sheet.CATEGORY }, drop { it.copy(category = null) })
                        Filter.LINKS -> toggle(R.string.inbox_filter_links, filters.links) { on -> model.change { it.copy(links = on) } }
                        Filter.CODES -> toggle(R.string.inbox_codes, filters.codes) { on -> model.change { it.copy(codes = on) } }
                        Filter.STARRED -> toggle(DesignR.string.common_starred_list, filters.starred) { on -> model.change { it.copy(starred = on) } }
                    }
                }
                // What narrows the results stands first, so it is never out of sight at the end of the row.
                val active = Filter.entries.filter(filters::has)
                active.forEach { key(it) { chip(it) } }
                // With one filter its own cross does the same, and an empty list has the button.
                if (active.size > 1) key("clear") { SmallButton(stringResource(R.string.inbox_clear_filters), { model.change { Filters() } }) }
                Filter.entries.forEach { if (it !in active) key(it) { chip(it) } }
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth().then(if (selection.on) Modifier else Modifier.windowInsetsPadding(below)).graphicsLayer { alpha = if (motion.off || !fresh.isRunning) 1f else fresh.value }, list, PaddingValues(bottom = if (selection.on) glassBarTop() + 16.dp else 20.dp)) {
                if (query.isEmpty) before(model, nav, inChat) { word -> model.type(word); model.keep(); focusManager.clearFocus() }
                else {
                    results(hits, count, locks.money, Filter.entries.count(filters::has) == 1, { model.change { Filters() } }, selection, { hit ->
                        haptics.hold()
                        keyboard?.hide()
                        focusManager.clearFocus()
                        model.pick(hit)
                    }) { hit ->
                        if (selection.on) model.pick(hit) else {
                            model.keep()
                            keyboard?.hide()
                            nav.openChat(hit.chat, hit.id)
                        }
                    }
                    // Always there, so it does not tell if a payment was found.
                    if (locks.money) item("money") { MoneyLocked(unlockMoney) }
                }
            }
        }
        AnimatedVisibility(selection.on, Modifier.align(Alignment.BottomCenter), enter = fadeIn(motion.fade()), exit = fadeOut(motion.fade())) {
            val some = selection.ids.isNotEmpty()
            fun open(sheet: (Set<ConversationId>, List<Conversation>) -> PickedSheet) {
                scope.launch {
                    val ids = model.pickedChats()
                    if (ids.isNotEmpty()) over = sheet(ids, model.chatsOf(ids))
                }
            }
            val delete = BarAction(LineIcons.Trash, stringResource(DesignR.string.common_delete), danger = true, enabled = some) { model.act(MessageAction.DELETE) }
            GlassActionBar(
                // Inside one chat the chat itself is not the question.
                if (inChat != null) listOf(BarAction(LineIcons.Star, stringResource(DesignR.string.common_star), enabled = some) { model.act(MessageAction.STAR) }, delete)
                else listOf(
                    BarAction(LineIcons.MailOpen, stringResource(R.string.inbox_do_read), enabled = some) { model.act(MessageAction.MARK_READ) },
                    BarAction(LineIcons.Move, stringResource(DesignR.string.common_move), enabled = some) { open { ids, chats -> PickedSheet.Move(ids, chats.singleOrNull()?.let(model::row)) } },
                    BarAction(LineIcons.Archive, stringResource(DesignR.string.common_archive), enabled = some) { model.act(ConversationAction.ARCHIVE) },
                    delete,
                    BarAction(LineIcons.More, stringResource(DesignR.string.common_more), enabled = some) { open { ids, chats -> PickedSheet.More(ids, chats.all { it.pinned }, chats.all { it.muted }) } },
                ),
            )
        }
        ToastHost(toast, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(below).padding(bottom = 20.dp))
    }

    when (val now = over) {
        null -> Unit
        is PickedSheet.Move -> MoveSheet(listOfNotNull(now.row), now.ids.size, tabs, { tab, always -> model.move(now.ids, tab.id, always) }) { over = null }
        is PickedSheet.More -> MoreSheet(now.ids.size, now.pinned, now.muted, { action -> model.act(action, now.ids) }) { over = null }
    }
    val close = { sheet = null }
    when (sheet) {
        null -> Unit
        Sheet.PERSON -> PersonSheet(model, close)
        Sheet.AMOUNT -> AmountSheet(filters.amount, { range -> model.change { it.copy(amount = range) } }, close)
        Sheet.DATE -> DateSheet(filters.days, today, words, { range -> model.change { it.copy(days = range) } }, close)
        Sheet.SIM -> SimSheet(sims, filters.sim, { sim -> model.change { it.copy(sim = sim) } }, close)
        Sheet.CATEGORY -> CategorySheet(tabs, filters.category, { id -> model.change { it.copy(category = id) } }, close)
    }
}

/** Nothing asked yet: the other places, then the last words. */
@OptIn(ExperimentalLayoutApi::class)
private fun LazyListScope.before(model: SearchModel, nav: ListNav, inChat: ConversationId?, onWord: (String) -> Unit) {
    if (inChat != null) return
    item("places") {
        val counts by model.places.collectAsStateWithLifecycle()
        AppCard(Modifier.padding(horizontal = Edge)) {
            Row(Modifier.padding(6.dp)) {
                nav.openArchive?.let { Place(LineIcons.Archive, stringResource(DesignR.string.common_archive_place), counts.archive, it) }
                Place(LineIcons.Star, stringResource(DesignR.string.common_starred_list), counts.starred, nav.openStarred ?: { model.change { it.copy(starred = true) } })
                nav.openBin?.let { Place(LineIcons.Trash, stringResource(DesignR.string.common_bin), counts.bin, it) }
                Place(LineIcons.ShieldAlert, stringResource(DesignR.string.common_category_spam), counts.spam) { model.change { it.copy(category = CategoryId.SPAM) } }
            }
        }
    }
    item("words") {
        val recent by model.recent.collectAsStateWithLifecycle()
        val ideas by model.ideas.collectAsStateWithLifecycle()
        val shown = recent.ifEmpty { ideas }
        if (shown.isEmpty()) return@item
        Column(Modifier.padding(horizontal = Edge)) {
            Row(verticalAlignment = Alignment.Bottom) {
                GroupTitle(stringResource(if (recent.isEmpty()) R.string.inbox_try else R.string.inbox_recent), Modifier.weight(1f))
                if (recent.isNotEmpty()) TextAction(stringResource(R.string.inbox_clear_searches), model::clearRecent, style = AppTheme.type.buttonSmall)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                shown.forEach { word -> FilterChip(word, null, { onWord(word) }, {}, menu = false) }
            }
        }
    }
}

private fun LazyListScope.results(hits: LazyPagingItems<HitUi>, count: Int?, uncounted: Boolean, filtered: Boolean, onClear: () -> Unit, selection: Selection<MessageId>, onHold: (HitUi) -> Unit, onOpen: (HitUi) -> Unit) {
    val none = if (uncounted) hits.itemCount == 0 && hits.loadState.refresh is LoadState.NotLoading && hits.loadState.append.endOfPaginationReached else count == 0
    if (none) {
        item("none") {
            EmptyState(
                stringResource(DesignR.string.common_nothing_found), LineIcons.Search.ref, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                action = if (filtered) stringResource(R.string.inbox_clear_filters) else null, onAction = onClear,
            )
        }
        return
    }
    if (hits.itemCount == 0) {
        item("waiting") {
            if (hits.loadState.refresh is LoadState.Error) EmptyState(stringResource(R.string.inbox_load_failed), LineIcons.Alert.ref, action = stringResource(DesignR.string.common_try_again), onAction = { hits.retry() })
            else SkeletonCard(Modifier.padding(horizontal = Edge))
        }
        return
    }
    item("band") {
        // While a new letter is counted the last number stays, so it does not jump at each letter.
        val last = remember { intArrayOf(hits.itemCount) }
        if (count != null) last[0] = count
        val n = last[0]
        SectionBand(if (uncounted) stringResource(DesignR.string.common_messages) else pluralStringResource(R.plurals.inbox_messages, n, n), Modifier.padding(horizontal = Edge).cardSlice(first = true, last = false, band = true).semantics { heading(); liveRegion = LiveRegionMode.Polite })
    }
    items(hits.itemCount, hits.itemKey { it.id.value }) { n ->
        val hit = hits[n]
        val place = Modifier.padding(horizontal = Edge).cardSlice(first = false, last = n == hits.itemCount - 1)
        if (hit == null) SkeletonRow(place)
        else {
            val row = @Composable { HitRow(hit, n > 0, selection.on, selection.on && hit.id in selection.ids, place, { onHold(hit) }) { onOpen(hit) } }
            // With large text the word that was found often falls out of one line.
            if (AppTheme.bigText && !AppTheme.sizes.oneLine) PreviewLines(2, row) else row()
        }
    }
}

@Composable
private fun MoneyLocked(onUnlock: () -> Unit) = AppCard(Modifier.padding(horizontal = Edge).padding(top = 10.dp)) {
    SettingRow(
        stringResource(DesignR.string.common_money_is_locked), leading = { SolidTile(LineIcons.Lock.ref, color = TileTint.Grey) },
        trailing = { SmallButton(stringResource(DesignR.string.common_unlock), onUnlock) },
    )
}

@Composable
private fun HitRow(hit: HitUi, divider: Boolean, selecting: Boolean, selected: Boolean, modifier: Modifier, onHold: () -> Unit, onClick: () -> Unit) {
    val locks = LocalLocks.current
    @Suppress("NAME_SHADOWING") val hit = remember(hit, locks) { locks.hit(hit) }
    val colors = AppTheme.colors
    val text = remember(hit, colors.accentSoft, colors.onAccentSoft) {
        buildAnnotatedString {
            append(hit.text)
            hit.matches.forEach { m -> if (m.last < hit.text.length) addStyle(SpanStyle(colors.onAccentSoft, fontWeight = FontWeight(650), background = colors.accentSoft), m.first, m.last + 1) }
        }
    }
    // Large text needs the whole first line for the name. The time stands at the end of the second one.
    val below = AppTheme.bigText && !AppTheme.sizes.oneLine
    MessageRow(
        hit.title, text, if (below) "" else hit.time, { PictureTile(hit.picture, AppTheme.sizes.avatar) }, onClick,
        if (hit.hasCode && LocalCodesHiddenWhenShared.current) modifier.sensitiveContent(true) else modifier, starred = hit.starred, sim = hit.sim, simName = hit.simName, selecting = selecting, selected = selected,
        divider = divider, spoken = hit.spoken, onLongClick = onHold, trailing = if (below) ({ AppText(hit.time, style = AppTheme.type.meta, color = colors.inkSoft, maxLines = 1) }) else null,
    )
}
