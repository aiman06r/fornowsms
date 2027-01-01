package com.dhananjaytech.messages.chat.talk

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.HorizontalAlignmentLine
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.text.LocalTimeText
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.RoundButton
import com.dhananjaytech.messages.design.component.SelectCircle
import com.dhananjaytech.messages.design.component.WholeWords
import com.dhananjaytech.messages.design.component.capped
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.glass.BarAction
import com.dhananjaytech.messages.design.glass.GlassActionBar
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.Message
import kotlin.math.roundToInt

/** A message that still waits to be sent has its own controls. */
internal val Message.waits: Boolean get() = state == DeliveryState.SCHEDULED || state == DeliveryState.HELD || state == DeliveryState.SENDING

/** While messages are being chosen, a tap anywhere on this one chooses it, and nothing in it can be opened. */
@Composable
internal fun Pickable(message: Message, ui: ChatUi, /** How far the messages have gone aside for the circles. */ aside: State<Float>, modifier: Modifier, content: @Composable () -> Unit) {
    val picked = ui.actions.picked()
    val on = picked != null && message.id in picked
    val choosing = if (picked == null) Modifier else {
        val words = shownText(message, ui).ifBlank { stringResource(R.string.chat_picture_message) }
        val spoken = stringResource(DesignR.string.common_pair, words, LocalTimeText.current.nearTime(message.shownAt, ui.today))
        Modifier.clearAndSetSemantics {
            contentDescription = spoken
            if (message.waits) return@clearAndSetSemantics
            role = Role.Checkbox
            selected = on
            onClick { ui.actions.pick(message); true }
        }
    }
    // The content keeps its place in the tree, so nothing is lost when the choosing starts or ends.
    Layout(
        {
            Box { content() }
            if (picked != null) {
                Box(if (message.waits) Modifier.tap(enabled = false) { } else Modifier.tap { ui.actions.pick(message) })
                if (!message.waits) SelectCircle(on, place = 32.dp)
            }
        },
        modifier.then(choosing),
    ) { parts, room ->
        // The lines break anew only once. What is sent stands at the other side and does not go aside.
        val start = if (picked == null) 0 else 40.dp.roundToPx()
        val item = parts[0].measure(room.offset(horizontal = -start))
        val width = item.width + start
        val height = if (picked == null) item.height else item.height.coerceAtLeast(48.dp.roundToPx())
        val touch = parts.getOrNull(1)?.measure(Constraints.fixed(width, height))
        val circle = parts.getOrNull(2)?.measure(Constraints())
        val top = (height - item.height) / 2
        val middle = item[PickLine].let { if (it == AlignmentLine.Unspecified) height / 2 else top + it }
        layout(width, height) {
            item.placeRelative(if (message.outgoing) start else (40.dp.toPx() * aside.value).roundToInt(), top)
            touch?.placeRelative(0, 0)
            circle?.placeRelativeWithLayer(0, (middle - circle.height / 2).coerceIn(0, height - circle.height)) { alpha = aside.value }
        }
    }
}

/** The middle of the bubble or card in an item, without the date above it and the chip below it. */
private val PickLine = HorizontalAlignmentLine(::minOf)

/** The circle of the choosing stands beside the middle of this part. */
internal fun Modifier.pickedHere(): Modifier = layout { measurable, constraints ->
    val part = measurable.measure(constraints)
    layout(part.width, part.height, mapOf(PickLine to part.height / 2)) { part.place(0, 0) }
}

@Composable
internal fun PickHeader(count: Int, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 2.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        RoundButton(LineIcons.Close, stringResource(DesignR.string.common_cancel), onClose)
        val colors = AppTheme.colors
        WholeWords(
            pluralStringResource(R.plurals.chat_selected, count, count), AppTheme.type.detailTitle.capped(1.4f), { colors.ink },
            Modifier.weight(1f).semantics { heading(); liveRegion = LiveRegionMode.Polite },
        )
    }
}

@Composable
internal fun PickBar(onCopy: (() -> Unit)?, onForward: () -> Unit, onDelete: () -> Unit) = GlassActionBar(
    listOf(
        BarAction(LineIcons.Copy, stringResource(R.string.chat_copy_text), enabled = onCopy != null) { onCopy?.invoke() },
        BarAction(LineIcons.OpenExternal, stringResource(R.string.chat_forward), onClick = onForward),
        BarAction(LineIcons.Trash, stringResource(DesignR.string.common_delete), danger = true, onClick = onDelete),
    ),
)
