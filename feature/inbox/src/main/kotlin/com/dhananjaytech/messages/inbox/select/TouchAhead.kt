package com.dhananjaytech.messages.inbox.select

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import com.dhananjaytech.messages.model.ConversationId

/** A flick has left its place by then, so a scroll reads no chat. */
private const val Flick = 24L

/**
 * Tells which chat the finger is on, so the app can read it before the tap ends. Null: the finger moves away or holds, and
 * no chat opens. It only watches; the rows get every touch as before.
 */
@Composable
internal fun Modifier.touchAhead(enabled: Boolean, list: LazyListState, tell: (ConversationId?) -> Unit): Modifier {
    if (!enabled) return this
    val now by rememberUpdatedState(tell)
    return pointerInput(list) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            // This touch only stops the list.
            if (list.isScrollInProgress) return@awaitEachGesture
            val info = list.layoutInfo
            val y = down.position.y.toInt() + info.viewportStartOffset
            val chat = chatOf(info.visibleItemsInfo.firstOrNull { y >= it.offset && y < it.offset + it.size }?.key) ?: return@awaitEachGesture
            val soon = withTimeoutOrNull(Flick) { tapEnds(down) }
            if (soon == false) return@awaitEachGesture
            now(chat)
            if (soon == null && withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis - Flick) { tapEnds(down) } != true) now(null)
        }
    }
}

/** True when the finger goes up in its place, false when it moves away or the touch is taken from the app. */
private suspend fun AwaitPointerEventScope.tapEnds(down: PointerInputChange): Boolean {
    while (true) {
        val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: return false
        if (change.isConsumed || (change.position - down.position).getDistance() > viewConfiguration.touchSlop) return false
        if (!change.pressed) return true
    }
}
