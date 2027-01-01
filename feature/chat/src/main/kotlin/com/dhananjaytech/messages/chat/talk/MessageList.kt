package com.dhananjaytech.messages.chat.talk

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyLayoutScrollScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.itemKey
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.common.LoadingBubbles
import com.dhananjaytech.messages.chat.common.isPayment
import com.dhananjaytech.messages.chat.common.payment
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.component.EmptyState
import com.dhananjaytech.messages.design.component.cardSurface
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.smallTap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.AppMotion
import com.dhananjaytech.messages.design.motion.RollingText
import com.dhananjaytech.messages.design.motion.SendLift
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.motion.sendLanding
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationKind
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Which message is new since the chat was opened. Plain fields: only the list reads them, while it lays out. */
@Stable
internal class Arrivals {
    private var newest: MessageId? = null
    private var newestAt = Long.MIN_VALUE

    /** The newest message that was deleted. It can come back with Undo. */
    private var gone: MessageId? = null
    private var started = false
    var fresh: MessageId? = null
        private set

    /** Messages that came while the user was reading further up. */
    var unseen by mutableIntStateOf(0)

    /** True when [message] is new at the end of the chat. The first message seen is not new. */
    fun see(message: Message?): Boolean {
        if (message == null) return false
        val older = message.at < newestAt
        val changed = started && !older && message.id != newest && message.id != gone
        if (older) gone = newest
        newest = message.id
        newestAt = message.at
        started = true
        if (changed) fresh = message.id
        return changed
    }
}

/** Loads pages until the message at [index] is there. False when it cannot be reached. */
internal suspend fun LazyPagingItems<Message>.reach(index: Int): Boolean {
    repeat(400) {
        if (index < itemCount) return true
        val append = loadState.append
        if (append is LoadState.Error || (append is LoadState.NotLoading && append.endOfPaginationReached)) return false
        val had = itemCount
        if (had > 0) get(had - 1)
        snapshotFlow { itemCount to loadState.append }.first { (count, load) -> count != had || load is LoadState.Error || (load is LoadState.NotLoading && load.endOfPaginationReached) }
    }
    return index < itemCount
}

/** The newest message ends within [edge] pixels of the lower edge: who is there reads the end. */
private fun LazyListState.atEnd(edge: Float) = firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset <= edge

/**
 * To the newest message. Up to one screen away the list moves there; from further the end is simply there, and [show] brings
 * it in. The way is measured again on each frame, because the messages on it get their height only when they come.
 */
private suspend fun LazyListState.toNewest(motion: AppMotion, show: suspend () -> Unit) {
    var near = false
    if (motion.full) scroll {
        val way = LazyLayoutScrollScope(this@toNewest, this)
        near = abs(way.calculateDistanceTo(0)) <= layoutInfo.viewportSize.height
        if (!near) return@scroll
        var done = 0f
        animate(0f, 1f, animationSpec = motion.tween(240)) { now, _ ->
            if (now > done) scrollBy(way.calculateDistanceTo(0) * ((now - done) / (1f - done)))
            done = now
        }
    }
    if (!near) {
        scrollToItem(0)
        show()
    } else if (firstVisibleItemIndex > 0) scrollToItem(0) // One more came on the way.
}

@Composable
internal fun MessageList(
    items: LazyPagingItems<Message>, state: LazyListState, ui: ChatUi, graph: AppGraph, model: ChatModel, lift: SendLift, flash: MessageId?, first: FirstChoice, opening: Conversation,
    /** Null while the list is on its way to the message that the chat opens at. */
    opensAtNewest: () -> Boolean?,
    modifier: Modifier = Modifier,
) {
    val motion = AppTheme.motion
    val scope = rememberCoroutineScope()
    val arrivals = remember { Arrivals() }
    val newest = if (items.itemCount > 0) items.peek(0) else null
    fun sends() = if (model.taps.isEmpty()) Sends.None else sendsOf(model.taps, (0 until minOf(items.itemCount, 30)).mapNotNull(items::peek))
    val out = sends()
    val edge = with(LocalDensity.current) { 48.dp.toPx() }
    SideEffect {
        out.settle()
        if (arrivals.see(newest) && newest != null && out[newest.id]?.shows != true) {
            // The list would keep the older message in place and leave the new one below the edge. Under a finger it does keep it.
            if (state.atEnd(edge) && !state.isScrollInProgress) state.requestScrollToItem(0) else if (!newest.outgoing) arrivals.unseen++
        }
    }
    // A message that is sent and still does not come, such as one that was taken back at once: nothing stands in for it.
    out.waiting.forEach { tap -> key(tap) { LaunchedEffect(tap.id) { if (tap.id != null) { delay(5_000); tap.there = true } } } }
    LaunchedEffect(state, edge) { snapshotFlow { state.atEnd(edge) }.distinctUntilChanged().collect { if (it) arrivals.unseen = 0 } }
    var shown by remember { mutableFloatStateOf(1f) }
    val owner = LocalLifecycleOwner.current
    val closed = ui.moneyClosed
    val waitingCount by rememberUpdatedState(out.waiting.size)
    val unread by rememberUpdatedState(first.unread)
    LaunchedEffect(items, owner, closed) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val initial = snapshotFlow { items.itemSnapshotList.items }.first { it.isNotEmpty() }
            // Until then the newest messages can be on the screen for a moment, and nobody has read them.
            val atNewest = snapshotFlow { opensAtNewest() }.filterNotNull().first()
            model.readOpening(opening, initial, closed, atNewest)
            snapshotFlow {
                if (!unread) return@snapshotFlow emptyList()
                // Layout may still describe the previous page. Match keys before marking anything.
                val snapshot = items.itemSnapshotList
                state.layoutInfo.visibleItemsInfo.mapNotNull { item ->
                    snapshot.getOrNull(item.index - waitingCount)?.takeIf { !it.read && !it.outgoing && it.id.value == item.key }
                }
            }.collect { model.readVisible(it, closed) }
        }
    }
    val company = ui.chat.kind == ConversationKind.COMPANY
    val around = rememberAround(graph, model, items, state, company, closed)
    val far by remember { derivedStateOf { state.firstVisibleItemIndex > 5 } }
    val picking by remember(ui.actions) { derivedStateOf { ui.actions.picked() != null } }
    val aside = animateFloatAsState(if (picking) 1f else 0f, motion.tween(AppMotion.Quick), label = "picking")
    Box(modifier) {
        LazyColumn(
            Modifier.fillMaxSize().graphicsLayer { alpha = shown }, state, PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 10.dp), reverseLayout = true,
        ) {
            // The words of a tap on Send keep their place and their key when the store has the message. Asked here again: the
            // list can lay out new messages before the page around it is composed, and then both would be there.
            val sends = sends()
            val waiting = sends.waiting
            val ahead = waiting.size
            fun peek(index: Int) = if (index < ahead) waiting[index].message else if (index - ahead < items.itemCount) items.peek(index - ahead) else null
            val keys = items.itemKey { sends[it.id]?.key ?: it.id.value }
            items(ahead + items.itemCount, { if (it < ahead) waiting[it].key else keys(it - ahead) }, { if (peek(it)?.outgoing == true) 1 else 0 }) { index ->
                val message = if (index < ahead) waiting[index].message else items[index - ahead]
                val moves = Modifier.animateItem(fadeInSpec = null, placementSpec = if (ui.actions.unfolding > 0) null else motion.spring(Springs.Settle), fadeOutSpec = motion.fade(140))
                val place = if (message?.isPayment == true) moves.payment(graph) else moves
                if (message == null) {
                    // Not loaded yet, because of a far jump.
                    Box(Modifier.fillMaxWidth().heightIn(min = 56.dp))
                    return@items
                }
                val older = peek(index + 1)
                if (closed && message.isPayment) {
                    LockedMessage(message, older, ui, moves)
                    return@items
                }
                val newer = if (index > 0) peek(index - 1) else null
                val known = around.value
                val reminder = known.reminder(message)
                if (company && !message.outgoing) {
                    val detail = remember(message, known) { known.detail(message) }
                    Pickable(message, ui, aside, place) { CompanyItem(message, older, ui, detail, reminder, firstCode = first.code == message.id, flash = flash == message.id) }
                } else {
                    val tap = (if (index < ahead) waiting[index] else sends[message.id])?.takeIf { it.shows }
                    Pickable(message, ui, aside, place) {
                        MessageItem(
                            message, older, newer, ui, arrives = tap == null && index == 0 && arrivals.fresh == message.id, reminder = reminder, offersReminder = first.remind == message.id,
                            flash = flash == message.id, landing = if (tap != null) Modifier.sendLanding(lift, tap.key) else Modifier,
                        )
                    }
                }
            }
            when (items.loadState.append) {
                is LoadState.Error -> item("retry") {
                    Box(Modifier.fillMaxWidth().padding(12.dp), Alignment.Center) { AppButton(stringResource(DesignR.string.common_try_again), items::retry, kind = ButtonKind.Soft) }
                }
                else -> Unit
            }
        }
        // Over the list, which would take the tap on "Try again".
        val refresh = items.loadState.refresh
        when {
            items.itemCount == 0 && refresh is LoadState.Loading -> LoadingBubbles(Modifier.align(Alignment.BottomCenter))
            items.itemCount == 0 && refresh is LoadState.Error ->
                EmptyState(stringResource(R.string.chat_cannot_read), LineIcons.Alert.ref, Modifier.align(Alignment.Center), action = stringResource(DesignR.string.common_try_again), onAction = items::retry)
            items.itemCount == 0 -> EmptyState(stringResource(DesignR.string.common_no_messages_yet), LineIcons.Message.ref, Modifier.align(Alignment.Center))
        }
        AnimatedVisibility(
            far || arrivals.unseen > 0, Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp),
            enter = if (motion.full) scaleIn(motion.spring(Springs.Flick), 0.6f) + fadeIn(motion.spring(Springs.Flick)) else fadeIn(motion.fade()), exit = fadeOut(motion.fade(120)),
        ) {
            JumpDown(arrivals.unseen, leaves = transition.targetState == EnterExitState.PostExit) {
                scope.launch {
                    state.toNewest(motion) {
                        try {
                            animate(0.35f, 1f, animationSpec = motion.fade(140)) { now, _ -> shown = now }
                        } finally {
                            shown = 1f
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun JumpDown(now: Int, leaves: Boolean, onClick: () -> Unit) {
    val colors = AppTheme.colors
    // It keeps its words while it goes.
    val last = remember { intArrayOf(now) }
    if (!leaves) last[0] = now
    val count = last[0]
    val label = if (count > 0) pluralStringResource(R.plurals.chat_new_messages, count, count) else stringResource(R.string.chat_to_newest)
    Box(Modifier.smallTap(press = 0.95f, onClick = onClick).semantics { contentDescription = label; liveRegion = LiveRegionMode.Polite }, Alignment.Center) {
        Row(
            (if (count > 0) Modifier.drawBehind { drawRoundRect(colors.accent, cornerRadius = CornerRadius(size.height / 2)) } else Modifier.cardSurface(CircleShape, colors.card))
                .heightIn(min = 40.dp).padding(horizontal = if (count > 0) 16.dp else 11.dp),
            Arrangement.spacedBy(7.dp), Alignment.CenterVertically,
        ) {
            if (count > 0) RollingText(label, count.toDouble(), style = AppTheme.type.label, color = colors.onAccent)
            AppIcon(LineIcons.Dn1, size = 18.dp, tint = if (count > 0) colors.onAccent else colors.ink)
        }
    }
}
