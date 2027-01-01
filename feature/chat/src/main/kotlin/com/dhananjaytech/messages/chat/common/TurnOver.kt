package com.dhananjaytech.messages.chat.common

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.talk.BubbleText
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.mixInto
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.model.MessageId
import kotlin.math.abs
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/** True while a ticket shows its back. */
@Composable
internal fun rememberTurned(id: MessageId): MutableState<Boolean> = rememberSaveable(id.value) { mutableStateOf(false) }

/**
 * A ticket with something on its back: pulled to a side, the paper turns. With less motion one side fades into the other.
 * Both sides get a modifier that offers the same to TalkBack. The [back] is made only when it can be seen.
 */
@Composable
internal fun TurnOver(turned: MutableState<Boolean>, front: @Composable (Modifier) -> Unit, back: @Composable (Modifier) -> Unit) {
    val motion = AppTheme.motion
    val haptics = AppTheme.haptics
    val scope = rememberCoroutineScope()
    val turn = remember { Animatable(if (turned.value) 1f else 0f) }
    val side = remember { mutableFloatStateOf(1f) }
    val wide = remember { floatArrayOf(1f, 0f) }
    val fast = with(LocalDensity.current) { 700.dp.toPx() }
    val shows by remember { derivedStateOf { turn.value > 0f } }
    fun settle(to: Boolean) {
        if (to != turned.value) haptics.tick()
        turned.value = to
        scope.launch { turn.animateTo(if (to) 1f else 0f, if (motion.full) motion.spring(Springs.Settle) else motion.fade()) }
    }
    val pull = rememberDraggableState { by ->
        wide[1] += by
        if (!motion.full) return@rememberDraggableState
        val share = (abs(wide[1]) / wide[0]).coerceAtMost(1f)
        // The paper follows the finger, also on the way back.
        side.floatValue = if ((wide[1] > 0f) != turned.value) 1f else -1f
        scope.launch(start = CoroutineStart.UNDISPATCHED) { turn.snapTo(if (turned.value) 1f - share else share) }
    }
    val label = stringResource(if (turned.value) R.string.chat_show_ticket else R.string.chat_show_sms)
    val spoken = Modifier.semantics { customActions = listOf(CustomAccessibilityAction(label) { settle(!turned.value); true }) }
    Layout(
        listOf({ front(spoken) }, { if (shows) back(spoken) }),
        Modifier.draggable(
            pull, Orientation.Horizontal, onDragStarted = { wide[1] = 0f },
            onDragStopped = { speed -> settle(if (abs(wide[1]) > wide[0] * 0.3f || (abs(speed) > fast && speed * wide[1] > 0f)) !turned.value else turned.value) },
        ),
    ) { (fronts, backs), constraints ->
        val one = fronts.map { it.measure(constraints) }
        val high = one.maxOfOrNull { it.height } ?: 0
        val two = backs.map { it.measure(constraints.copy(minHeight = high.coerceAtMost(constraints.maxHeight))) }
        val t = turn.value.coerceIn(0f, 1f)
        wide[0] = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val end = two.maxOfOrNull { it.height } ?: high
        layout((one + two).maxOfOrNull { it.width } ?: 0, (high + (end - high) * t).toInt()) {
            fun List<Placeable>.place(shown: Float, angle: Float) = forEach {
                it.placeWithLayer(0, 0) {
                    cameraDistance = 18f
                    if (motion.full) rotationY = angle * side.floatValue else alpha = shown
                }
            }
            if (if (motion.full) t < 0.5f else t < 1f) one.place(1f - t, 180f * t)
            if (if (motion.full) t >= 0.5f else t > 0f) two.place(t, 180f * t - 180f)
        }
    }
}

/** The back of a ticket: the SMS as it arrived. */
@Composable
internal fun TicketBack(text: String, color: Color, modifier: Modifier = Modifier, radius: Dp = AppTheme.shapes.ticketRadius, code: Detail.Otp? = null) {
    val colors = AppTheme.colors
    Column(
        modifier.fillMaxWidth().drawBehind {
            val line = 1.25.dp.toPx()
            val r = CornerRadius(radius.toPx())
            drawRoundRect(color.mixInto(colors.card, 0.10f), cornerRadius = r)
            drawRoundRect(color.copy(alpha = 0.42f), Offset(line / 2, line / 2), Size(size.width - line, size.height - line), r, Stroke(line))
        }.padding(horizontal = 18.dp, vertical = 14.dp),
        Arrangement.Center,
    ) { BubbleText(text, colors.ink, 1f, style = AppTheme.type.body, code = code, ground = color.mixInto(colors.card, 0.10f), onLink = null) }
}
