package com.dhananjaytech.messages.inbox.select

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.ConversationId
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Both pinned and ordinary rows use the same conversation key. */
internal fun chatOf(key: Any?): ConversationId? = (key as? String)?.let { k ->
    if (k.startsWith("row-")) ConversationId(k.substring(4)) else null
}

/**
 * A finger that goes down the circles picks every row it passes, and drops them again when it goes back. Near an end
 * of the list the list scrolls along. The rest of the row still scrolls as always.
 */
@Composable
internal fun Modifier.dragSelect(enabled: Boolean, list: LazyListState, selection: Selection<ConversationId>): Modifier {
    if (!enabled) return this
    val scope = rememberCoroutineScope()
    val haptics = AppTheme.haptics
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    return pointerInput(list, selection, rtl) {
        val zone = 76.dp.toPx()
        val edge = 72.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val x = if (rtl) size.width - down.position.x else down.position.x
            if (x > zone) return@awaitEachGesture
            val seen = HashMap<Int, ConversationId>()
            var y = down.position.y
            fun at(): Pair<Int, ConversationId?>? {
                val info = list.layoutInfo
                info.visibleItemsInfo.forEach { item -> chatOf(item.key)?.let { seen[item.index] = it } }
                val local = y.toInt() + info.viewportStartOffset
                return info.visibleItemsInfo.firstOrNull { local >= it.offset && local < it.offset + it.size }?.let { it.index to chatOf(it.key) }
            }
            var from = -1
            var scroll: Job? = null
            fun reach() {
                val now = at()?.first ?: return
                val range = if (now < from) now..from else from..now
                val before = selection.size
                selection.dragOver(seen.filterKeys { it in range }.values.toSet())
                if (selection.size != before) haptics.tick()
            }
            try {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) {
                        if (from >= 0) change.consume()
                        break
                    }
                    y = change.position.y
                    if (from < 0) {
                        if (abs(y - down.position.y) < viewConfiguration.touchSlop) continue
                        val keep = y
                        y = down.position.y
                        val start = at()
                        y = keep
                        val id = start?.second ?: break
                        from = start.first
                        selection.dragFrom(id)
                        haptics.tick()
                    }
                    change.consume()
                    reach()
                    fun edgeSpeed() = when {
                        y < edge -> (y - edge) * 10f
                        y > size.height - edge * 2 -> (y - size.height + edge * 2) * 10f
                        else -> 0f
                    }
                    if (edgeSpeed() == 0f) {
                        scroll?.cancel()
                        scroll = null
                    } else if (scroll?.isActive != true) {
                        scroll = scope.launch {
                            var last = withFrameNanos { it }
                            while (isActive) {
                                val now = withFrameNanos { it }
                                val delta = edgeSpeed() * ((now - last) / 1_000_000_000f)
                                last = now
                                if (list.scrollBy(delta) == 0f) break
                                reach()
                            }
                        }
                    }
                }
            } finally {
                scroll?.cancel()
            }
        }
    }
}
