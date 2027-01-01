package com.dhananjaytech.messages.inbox.lists

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppDialog
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.component.EmptyState
import com.dhananjaytech.messages.design.component.PageHeader
import com.dhananjaytech.messages.design.component.RoundButton
import com.dhananjaytech.messages.design.component.SelectCircle
import com.dhananjaytech.messages.design.component.SmallButton
import com.dhananjaytech.messages.design.component.ToastHost
import com.dhananjaytech.messages.design.component.cardAnchor
import com.dhananjaytech.messages.design.component.cardGroups
import com.dhananjaytech.messages.design.component.cardSlice
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.rememberCardGroups
import com.dhananjaytech.messages.design.component.rememberToastState
import com.dhananjaytech.messages.design.component.rowDivider
import com.dhananjaytech.messages.design.component.sky
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.glass.BarAction
import com.dhananjaytech.messages.design.glass.GlassActionBar
import com.dhananjaytech.messages.design.glass.glassBarTop
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.phone.TellWhenFull
import com.dhananjaytech.messages.design.text.payColours
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.inbox.ListNav
import com.dhananjaytech.messages.inbox.R
import com.dhananjaytech.messages.inbox.common.WhenShown
import com.dhananjaytech.messages.inbox.common.copy
import com.dhananjaytech.messages.inbox.common.dial
import com.dhananjaytech.messages.inbox.home.SkeletonCard
import com.dhananjaytech.messages.inbox.home.SkeletonRow
import com.dhananjaytech.messages.inbox.home.isCopied
import com.dhananjaytech.messages.inbox.home.settling
import com.dhananjaytech.messages.inbox.row.ChatRow
import com.dhananjaytech.messages.inbox.row.Fact
import com.dhananjaytech.messages.inbox.row.LocalLocks
import com.dhananjaytech.messages.inbox.row.PictureTile
import com.dhananjaytech.messages.inbox.row.PreviewLines
import com.dhananjaytech.messages.inbox.row.RowActions
import com.dhananjaytech.messages.inbox.row.RowUi
import com.dhananjaytech.messages.inbox.row.SwipeSetup
import com.dhananjaytech.messages.inbox.row.SwipeTarget
import com.dhananjaytech.messages.inbox.row.Swipeable
import com.dhananjaytech.messages.inbox.row.rememberSwipes
import com.dhananjaytech.messages.inbox.select.Picks
import com.dhananjaytech.messages.inbox.select.SelectHeader
import com.dhananjaytech.messages.inbox.select.dragSelect
import com.dhananjaytech.messages.inbox.select.touchAhead
import com.dhananjaytech.messages.inbox.text.Words
import com.dhananjaytech.messages.inbox.text.rememberWords
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.settings.SwipeAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val Edge = 12.dp

/** A question before something is gone for good. */
private sealed interface Ask {
    data object Empty : Ask
    data class Forever(val ids: Set<ConversationId>) : Ask
}

/** Archive, Starred and Recycle bin: one page, three kinds of rows. */
@Composable
internal fun ListScreen(graph: AppGraph, nav: ListNav, kind: ListKind, modifier: Modifier, model: ListModel = viewModel(key = kind.name) { ListModel(graph, kind) }) {
    val settings by model.settings.collectAsStateWithLifecycle()
    val (words, today) = rememberWords(graph.clock, settings.language.use24Hour)
    model.speak(words, today)
    val rows = model.rows.collectAsLazyPagingItems()
    WhenShown(model::check)
    val count by model.count.collectAsStateWithLifecycle()
    val selection = model.selection
    val toast = rememberToastState()
    TellWhenFull(model.writes, toast)
    val list = rememberLazyListState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val motion = AppTheme.motion
    val to by rememberUpdatedState(nav)
    var ask by remember { mutableStateOf<Ask?>(null) }
    var opened by remember { mutableStateOf<RowUi?>(null) }
    val actions = remember(model, context) { ListActions(model, context, scope, { id, message -> to.openChat(id, message) }) { opened = it } }
    var picks by remember { mutableStateOf<Picks?>(null) }
    LaunchedEffect(selection.on) {
        if (selection.on) model.all.collect { all -> picks = Picks(all); selection.keep(all) }
        else picks = null
    }
    BackHandler(selection.on) { selection.stop() }

    val title = stringResource(
        when (kind) {
            ListKind.ARCHIVE -> DesignR.string.common_archive_place
            ListKind.STARRED -> DesignR.string.common_starred_list
            ListKind.BIN -> DesignR.string.common_recycle_bin
        },
    )
    val swipes = remember(settings.swipes) { SwipeSetup(settings.swipes.toRight.here(), settings.swipes.toLeft.here(), settings.swipes.distance, archived = true) }
    val bottom = if (selection.on) glassBarTop() + 16.dp else WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 24.dp

    Box(modifier.fillMaxSize().sky()) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
            if (selection.on) SelectHeader(selection, picks, selection::stop) else PageHeader(title, onBack = nav.back)
            val empty = count == 0 && rows.itemCount == 0
            val cards = rememberCardGroups(list)
            val keys = rows.itemKey { if (kind == ListKind.STARRED) "msg-" + it.messageId?.value else "row-" + it.id.value }
            LazyColumn(Modifier.weight(1f).fillMaxWidth().dragSelect(selection.on, list, selection).touchAhead(kind == ListKind.ARCHIVE && !selection.on, list) { to.touchChat(it) }.cardGroups(cards, Edge), list, PaddingValues(top = 2.dp, bottom = bottom)) {
                when {
                    empty -> item("empty") { Empty(kind) }
                    rows.itemCount == 0 && rows.loadState.refresh is LoadState.Error -> item("error") {
                        EmptyState(stringResource(R.string.inbox_load_failed), LineIcons.Alert.ref, action = stringResource(DesignR.string.common_try_again), onAction = { rows.retry() })
                    }
                    rows.itemCount == 0 -> item("loading") { SkeletonCard(Modifier.padding(horizontal = Edge)) }
                }
                item("start") { Spacer(settling().cardAnchor(cards, "start")) }
                items(rows.itemCount, keys) { n ->
                    val row = rows[n]
                    val place = settling().padding(horizontal = Edge).cardSlice(cards, keys(n), n == 0, n == rows.itemCount - 1)
                    if (row == null) SkeletonRow(place) else ListItemRow(row, n > 0, model, actions, swipes, words, place)
                }
                if (kind == ListKind.BIN && rows.itemCount > 0 && !selection.on) item("clear") {
                    Box(settling().cardAnchor(cards, "clear").fillMaxWidth().padding(top = 18.dp), Alignment.Center) { SmallButton(stringResource(R.string.inbox_empty_bin), { ask = Ask.Empty }, icon = LineIcons.Trash, tint = AppTheme.colors.error) }
                }
                item("end") { Spacer(settling().cardAnchor(cards, "end")) }
            }
        }
        AnimatedVisibility(selection.on, Modifier.align(Alignment.BottomCenter), enter = fadeIn(motion.fade()), exit = fadeOut(motion.fade())) {
            val ids = selection.ids
            val some = ids.isNotEmpty()
            fun does(action: ConversationAction): () -> Unit = { model.act(ids, action); selection.stop() }
            GlassActionBar(
                if (kind == ListKind.BIN) listOf(
                    BarAction(LineIcons.Reset, stringResource(DesignR.string.common_restore), enabled = some, onClick = does(ConversationAction.RESTORE)),
                    BarAction(LineIcons.Trash, stringResource(R.string.inbox_delete_forever), danger = true, enabled = some) { ask = Ask.Forever(ids) },
                ) else listOf(
                    BarAction(LineIcons.Reset, stringResource(R.string.inbox_do_unarchive), enabled = some, onClick = does(ConversationAction.UNARCHIVE)),
                    BarAction(LineIcons.MailOpen, stringResource(R.string.inbox_do_read), enabled = some, onClick = does(ConversationAction.MARK_READ)),
                    BarAction(LineIcons.Trash, stringResource(DesignR.string.common_delete), danger = true, enabled = some, onClick = does(ConversationAction.DELETE)),
                ),
            )
        }
        ToastHost(toast, Modifier.align(Alignment.BottomCenter).padding(bottom = bottom))
    }

    opened?.let { row -> BinSheet(row, model, words, { opened = null; ask = Ask.Forever(setOf(row.id)) }) { opened = null } }
    ask?.let { question ->
        AppDialog(
            stringResource(if (question == Ask.Empty) R.string.inbox_empty_bin_ask else R.string.inbox_delete_forever_ask), { ask = null },
            stringResource(if (question == Ask.Empty) R.string.inbox_empty_bin else DesignR.string.common_delete),
            {
                if (question is Ask.Forever) model.act(question.ids, ConversationAction.DELETE_FOREVER) else model.empty()
                ask = null
                selection.stop()
            },
            text = stringResource(R.string.inbox_no_undo), cancel = stringResource(DesignR.string.common_cancel), danger = true,
        )
    }
}

/** In the archive only these swipes make sense. */
private fun SwipeAction.here() = if (this == SwipeAction.PIN || this == SwipeAction.MOVE || this == SwipeAction.REMIND) SwipeAction.NONE else this

@Composable
private fun ListItemRow(row: RowUi, divider: Boolean, model: ListModel, actions: ListActions, swipes: SwipeSetup, words: Words, modifier: Modifier) {
    val locks = LocalLocks.current
    @Suppress("NAME_SHADOWING") val row = remember(row, locks) { locks.row(row) }
    val selection = model.selection
    val picked = selection.on && row.id in selection.ids
    when (model.kind) {
        ListKind.BIN -> BinRow(row, divider, selection.on, picked, actions, modifier) { model.act(setOf(row.id), ConversationAction.RESTORE) }
        // The button says that it is starred, and there is room for what the message says.
        ListKind.STARRED -> Row(modifier.rowDivider(divider, rowStart()), verticalAlignment = Alignment.CenterVertically) {
            val unstar = stringResource(DesignR.string.common_remove_star)
            Box(Modifier.weight(1f)) { PreviewLines(3) { ChatRow(remember(row) { row.copy(starred = false) }, actions, revealed = row.id in model.revealed, copied = row.isCopied(model.copied), travels = false) } }
            RoundButton(LineIcons.StarFilled, stringResource(DesignR.string.common_pair, unstar, row.title), { row.messageId?.let { model.act(it, MessageAction.UNSTAR) } }, Modifier.padding(end = 10.dp), filled = false)
        }
        ListKind.ARCHIVE -> {
            val sides = rememberSwipes(row, swipes, actions, words)
            Box(modifier) {
                Swipeable(sides, swipes, enabled = !selection.on) {
                    val chat = @Composable { place: Modifier -> ChatRow(row, actions, place, selecting = selection.on, selected = picked, revealed = row.id in model.revealed, copied = row.isCopied(model.copied), more = sides.spoken) }
                    val back = @Composable { place: Modifier ->
                        val word = stringResource(R.string.inbox_do_unarchive)
                        SmallButton(word, { model.act(setOf(row.id), ConversationAction.UNARCHIVE) }, place, spoken = stringResource(DesignR.string.common_pair, word, row.title))
                    }
                    // The button stands beside both lines. Large text needs the whole width for its words.
                    if (AppTheme.bigText) Column(Modifier.rowDivider(divider, rowStart())) {
                        chat(Modifier)
                        if (!selection.on) back(Modifier.padding(start = rowStart(), bottom = 10.dp))
                    } else Row(Modifier.rowDivider(divider, rowStart()), verticalAlignment = Alignment.CenterVertically) {
                        chat(Modifier.weight(1f))
                        if (!selection.on) back(Modifier.padding(end = 12.dp))
                    }
                }
            }
        }
    }
}

/** Where the words of a row begin, and the line above them. */
@Composable
private fun rowStart() = if (AppTheme.spec.showPictures) AppTheme.sizes.avatar + 26.dp else 14.dp


/** Title, words, and how long it stays. */
@Composable
private fun BinRow(row: RowUi, divider: Boolean, selecting: Boolean, picked: Boolean, actions: ListActions, modifier: Modifier, onRestore: () -> Unit) {
    val colors = AppTheme.colors
    val left = row.daysLeft?.let { if (it == 0) stringResource(DesignR.string.common_last_day) else pluralStringResource(DesignR.plurals.common_days_left, it, it) }
    val spoken = listOfNotNull(row.spoken, left).joinToString(", ")
    val restore = stringResource(DesignR.string.common_restore)
    val back = @Composable { SmallButton(restore, onRestore, spoken = stringResource(DesignR.string.common_pair, restore, row.title)) }
    Row(
        modifier.fillMaxWidth().rowDivider(divider, 66.dp).tap(onLongClick = { actions.hold(row) }) { actions.open(row) }
            .semantics(mergeDescendants = true) { contentDescription = spoken; selected = picked }
            .heightIn(min = 76.dp).padding(start = 14.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        if (selecting) SelectCircle(picked, place = 40.dp) else PictureTile(row.picture, 40.dp)
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            AppText(row.title, style = AppTheme.type.bodyStrong, maxLines = 1)
            AppText(row.snippet.payColours(), style = AppTheme.type.snippet, color = colors.inkSoft, maxLines = if (AppTheme.bigText) 2 else 1)
            if (left != null) AppText(left, style = AppTheme.type.section, color = if (row.daysLeft < 14) colors.warn else colors.inkSoft, maxLines = 1)
            // Large text needs the whole width for its words.
            if (!selecting && AppTheme.bigText) back()
        }
        if (!selecting && !AppTheme.bigText) back()
    }
}

/** The deleted messages of one chat, whole. */
@Composable
private fun BinSheet(row: RowUi, model: ListModel, words: Words, onForever: () -> Unit, onDismiss: () -> Unit) {
    val messages: LazyPagingItems<com.dhananjaytech.messages.model.Message> = remember(row.id) { model.binned(row.id) }.collectAsLazyPagingItems()
    val maker = model.maker.collectAsStateWithLifecycle().value
    val locks = LocalLocks.current
    AppSheet(onDismiss, title = row.title, scrolls = false) { closer ->
        LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(messages.itemCount, messages.itemKey { it.id.value }) { n ->
                val message = messages[n] ?: return@items
                AppCard {
                    Column(Modifier.fillMaxWidth().padding(14.dp), Arrangement.spacedBy(4.dp)) {
                        AppText(maker?.let { locks.text(message, it) } ?: "", style = AppTheme.type.body)
                        if (maker != null) AppText(words.spokenTime(message.at, maker.today), style = AppTheme.type.meta, color = AppTheme.colors.inkSoft)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 14.dp), Arrangement.spacedBy(10.dp)) {
            AppButton(stringResource(R.string.inbox_delete_forever), { closer.close(onForever) }, Modifier.weight(1f), ButtonKind.Quiet)
            AppButton(stringResource(DesignR.string.common_restore), { model.act(setOf(row.id), ConversationAction.RESTORE); closer.close { } }, Modifier.weight(1f))
        }
    }
}

@Composable
private fun Empty(kind: ListKind) = when (kind) {
    ListKind.ARCHIVE -> EmptyState(stringResource(R.string.inbox_archive_empty), LineIcons.Archive.ref)
    ListKind.STARRED -> EmptyState(stringResource(R.string.inbox_starred_empty), LineIcons.Star.ref)
    ListKind.BIN -> EmptyState(stringResource(R.string.inbox_bin_empty), LineIcons.Trash.ref)
}

@Stable
private class ListActions(
    private val model: ListModel, private val context: Context, private val scope: CoroutineScope,
    private val openChat: (ConversationId, com.dhananjaytech.messages.model.MessageId?) -> Unit, private val openBinned: (RowUi) -> Unit,
) : RowActions, SwipeTarget {
    override fun now() = model.clock.now()
    override fun open(row: RowUi) = when {
        model.selection.on -> model.selection.toggle(row.id)
        model.kind == ListKind.BIN -> openBinned(row)
        else -> openChat(row.id, row.messageId.takeIf { model.kind == ListKind.STARRED })
    }

    // A starred message is one message, not a chat: there is nothing to pick.
    override fun hold(row: RowUi) = when {
        model.kind == ListKind.STARRED -> open(row)
        model.selection.on -> model.selection.toggle(row.id)
        else -> model.selection.start(row.id)
    }

    override fun copy(row: RowUi, code: Fact.Code) {
        if (!context.copy(code.code, secret = true)) return
        model.copied = code.code
        scope.launch { delay(2_400); if (model.copied == code.code) model.copied = null }
    }

    override fun reveal(row: RowUi) = model.reveal(row.id)
    override fun sort(row: RowUi) = open(row)
    override fun act(row: RowUi, action: ConversationAction) = model.act(setOf(row.id), action)
    override fun star(row: RowUi) { row.messageId?.let { model.act(it, if (row.starred) MessageAction.UNSTAR else MessageAction.STAR) } }
    override fun call(row: RowUi) { row.phone?.let(context::dial) }
    override fun remind(row: RowUi) = Unit
    override fun move(row: RowUi) = Unit
}
