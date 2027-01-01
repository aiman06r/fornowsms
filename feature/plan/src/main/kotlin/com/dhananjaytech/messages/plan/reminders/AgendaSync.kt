package com.dhananjaytech.messages.plan.reminders

import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.dhananjaytech.messages.design.motion.AppMotion
import com.dhananjaytech.messages.design.theme.AppTheme
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Keeps the date strip and the list on the same day, both ways. A tap on a day moves the list; a finger on the list
 * moves the strip. While a tap is scrolling the list, the days that pass by do not answer.
 */
@Stable
internal class AgendaSync(val list: LazyListState, val strip: LazyListState, private val scope: CoroutineScope, selectedDay: LocalDate) {
    var selected by mutableStateOf(selectedDay)
        internal set

    /** A day without reminders that the user asked for. It stays in the list as "Nothing on this day". */
    var empty by mutableStateOf<LocalDate?>(null)
        internal set

    var opacity by mutableFloatStateOf(1f)
        private set

    private fun stopTravel() {
        travel?.cancel()
        opacity = 1f
    }

    /** True after a tap, until a finger moves the list. */
    internal var held = false
    private var travel: Job? = null

    /** Goes to [date]. [filled] = the list has reminders on it. */
    fun go(date: LocalDate, filled: Boolean, map: StripMap, motion: AppMotion) {
        held = true
        selected = date
        empty = if (filled) null else date
        stopTravel()
        travel = scope.launch {
            launch { strip.reveal(map, date, motion, always = false) }
            // Its last card can go at the moment of the tap. Then it is a day with nothing on it.
            if (agenda.start(date) < 0) empty = date
            // The section may have to be added first.
            snapshotFlow { list.layoutInfo.totalItemsCount }.first { it > 0 }
            val index = snapshotFlow { agenda.start(date) }.first { it >= 0 }
            // The first day goes back to the very top, with "To pay" above it.
            align(if (index == 0) 0 else head + index, motion)
        }
    }

    /** Goes to the reminders without a date, at the end of the list. */
    fun goUndated(motion: AppMotion) {
        held = true
        stopTravel()
        travel = scope.launch { if (agenda.undated.isNotEmpty()) align(head + agenda.rows.size - agenda.undated.size, motion) }
    }

    /** Back to today and the top of the list. */
    fun top(today: LocalDate, map: StripMap, motion: AppMotion, scrollHome: suspend (AppMotion) -> Unit) {
        held = true
        selected = today
        empty = null
        stopTravel()
        travel = scope.launch {
            launch { strip.reveal(map, today, motion, always = false) }
            scrollHome(motion)
        }
    }

    /** What the list shows, after [head] rows of its own, such as "To pay". */
    internal var agenda by mutableStateOf(Agenda(selectedDay, emptyList(), emptyList()))
        private set
    internal var head by mutableIntStateOf(0)
        private set

    internal fun show(agenda: Agenda, head: Int) {
        if (agenda === this.agenda && head == this.head) return
        // The list holds on to the card on top. At the very top, what is new above it must be seen.
        if (list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0) list.requestScrollToItem(0)
        this.agenda = agenda
        this.head = head
    }

    /** The day's header to the top in 240 ms when it is close; a far day is simply there and fades in. */
    private suspend fun align(target: Int, motion: AppMotion) {
        val seen = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == target }
        when {
            seen != null && motion.full -> list.animateScrollBy(seen.offset.toFloat(), motion.tween(AppMotion.Standard))
            // Just above the screen, for example the first card of the day whose second card is on top.
            motion.full && target in list.firstVisibleItemIndex - 3 until list.firstVisibleItemIndex -> list.animateScrollToItem(target)
            else -> {
                list.scrollToItem(target)
                if (!motion.off) {
                    try {
                        animate(0.85f, 1f, animationSpec = motion.fade(100)) { alpha, _ -> opacity = alpha }
                    } finally {
                        opacity = 1f
                    }
                }
            }
        }
    }

    /** The strip is moving because of the list, not because of a finger on it. */
    internal var following = false
        private set
    private var followJob: Job? = null

    internal fun follow(move: suspend () -> Unit) {
        followJob?.cancel()
        followJob = scope.launch {
            following = true
            try { move() } finally { following = false }
        }
    }

    internal fun release() {
        held = false
        stopTravel()
    }
}

/** The day that the eye is on: at the top of the list, moving down as the end of the list comes near. */
internal fun LazyListLayoutInfo.dayInView(agenda: Agenda, head: Int, atTop: Boolean): LocalDate? {
    fun dateOf(index: Int) = agenda.rows.getOrNull(index - head)?.day?.date
    val cards = visibleItemsInfo.filter { dateOf(it.index) != null }
    if (cards.isEmpty()) return null
    if (atTop) return minOf(agenda.today, dateOf(cards.first().index)!!)
    val view = viewportEndOffset - afterContentPadding
    val end = visibleItemsInfo.last()
    val left = if (end.index == totalItemsCount - 1) end.offset + end.size - view else Int.MAX_VALUE
    val reach = view * 0.7f
    val line = view * 0.04f + (reach - left).coerceAtLeast(0f)
    return dateOf((cards.lastOrNull { it.offset <= line } ?: cards.first()).index)
}

@Composable
internal fun rememberAgendaSync(today: LocalDate, map: StripMap): AgendaSync {
    val list = rememberLazyListState()
    val strip = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var saved by rememberSaveable { mutableStateOf(today.toEpochDay()) }
    val sync = remember { AgendaSync(list, strip, scope, LocalDate.ofEpochDay(saved)) }
    val motion by rememberUpdatedState(AppTheme.motion)
    val latestMap by rememberUpdatedState(map)
    // A day that is over is not on the strip any more.
    LaunchedEffect(today) {
        if (sync.selected.isBefore(today)) sync.selected = today
        if (sync.empty?.isBefore(today) == true) sync.empty = null
    }
    LaunchedEffect(sync) {
        snapshotFlow { sync.selected }.collect { saved = it.toEpochDay() }
    }
    LaunchedEffect(sync) {
        snapshotFlow { if (list.isScrollInProgress) list.layoutInfo.dayInView(sync.agenda, sync.head, !list.canScrollBackward) else null }.distinctUntilChanged().collect { day ->
            if (day == null || sync.held || day == sync.selected) return@collect
            sync.selected = day
            if (!strip.isScrollInProgress || sync.following) sync.follow { strip.reveal(latestMap, day, motion, always = false) }
        }
    }
    return sync
}
