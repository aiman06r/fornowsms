package com.dhananjaytech.messages.chat.talk

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import com.dhananjaytech.messages.design.theme.AppTheme

/** Tap and hold for a bubble. The hold is seen before the links inside the text, so it works on a link too. */
@Composable
internal fun Modifier.touch(tapLabel: String, holdLabel: String, onTap: () -> Unit, onHold: () -> Unit): Modifier {
    val hold by rememberUpdatedState(onHold)
    val haptics = AppTheme.haptics
    val source = remember { MutableInteractionSource() }
    fun held() {
        haptics.hold()
        hold()
    }
    return this
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val stayed = try {
                    withTimeout(viewConfiguration.longPressTimeoutMillis) {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val finger = event.changes.firstOrNull { it.id == down.id }
                            if (finger == null || !finger.pressed || event.changes.size > 1) return@withTimeout false
                            if ((finger.position - down.position).getDistance() > viewConfiguration.touchSlop) return@withTimeout false
                        }
                        @Suppress("UNREACHABLE_CODE") false
                    }
                } catch (_: PointerEventTimeoutCancellationException) {
                    true
                }
                if (!stayed) return@awaitEachGesture
                held()
                // The rest of this touch belongs to the menu, not to a link or the list.
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.forEach { it.consume() }
                } while (event.changes.any { it.pressed })
            }
        }
        .clickable(source, indication = null, onClickLabel = tapLabel, onClick = onTap)
        .semantics { onLongClick(holdLabel) { held(); true } }
}

/** Two fingers change the text size; one finger still scrolls. */
internal fun Modifier.pinch(enabled: Boolean, onStart: () -> Unit, onZoom: (Float) -> Unit, onEnd: () -> Unit): Modifier =
    if (!enabled) this else pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var started = false
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.count { it.pressed } >= 2) {
                    if (!started) {
                        started = true
                        onStart()
                    }
                    onZoom(event.calculateZoom())
                }
                if (started) event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
            if (started) onEnd()
        }
    }

/** At most this part of the row is used. */
internal fun Modifier.atMost(share: Float): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = (constraints.maxWidth * share).toInt()))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}
