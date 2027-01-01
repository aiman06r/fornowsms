package com.dhananjaytech.messages.look.preview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.Avatar
import com.dhananjaytech.messages.design.component.ChatBubble
import com.dhananjaytech.messages.design.component.ChatPattern
import com.dhananjaytech.messages.design.component.IconTile
import com.dhananjaytech.messages.design.component.RoundButton
import com.dhananjaytech.messages.design.component.SimStyle
import com.dhananjaytech.messages.design.component.SimTag
import com.dhananjaytech.messages.design.component.chatBackdrop
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.SendLiftLayer
import com.dhananjaytech.messages.design.motion.rememberSendLift
import com.dhananjaytech.messages.design.motion.sendLanding
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.look.R
import com.dhananjaytech.messages.model.settings.ChatWallpaper
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** What stands in the writing field of the sample. */
internal class Draft(val text: String, val sim: SimStyle? = null, val simMark: Modifier = Modifier, val cost: String? = null, val costMark: Modifier = Modifier)

/** Where the words of the writing field stand, for the flight to their bubble. */
private class Field {
    var box = Rect.Zero
    var text = Offset.Zero
}

/** A short invented chat with the name [title] on top. A new [send] sends a message in it, as in a real chat. */
@Composable
internal fun ChatSample(
    title: String, options: PreviewOptions, wallpaper: ChatWallpaper, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null, person: Boolean = true,
    draft: Draft? = null, send: Int = 0, compact: Boolean = false,
) {
    val chat = options.settings.screens.chat
    val sim = options.sims.firstOrNull().takeIf { options.sims.size > 1 }
    val words = stringResource(DesignR.string.common_on_my_way)
    val lift = rememberSendLift()
    val motion = AppTheme.motion
    val field = remember { Field() }
    val scroll = rememberScrollState(Int.MAX_VALUE)
    var sent by rememberSaveable { mutableIntStateOf(0) }
    var typed by remember { mutableStateOf(false) }
    LaunchedEffect(send) {
        if (send == 0 || send == sent) return@LaunchedEffect
        try {
            typed = true
            if (!motion.off) delay(500)
            lift.start(send, AnnotatedString(words), field.box, field.text)
            sent = send
        } finally {
            typed = false
        }
    }
    val said = sent > 0 && !typed
    // The newest message stays in view when the chat grows.
    LaunchedEffect(scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    // As in a real chat, the wallpaper lies behind the whole page.
    Box(modifier.chatBackdrop(wallpaper).part(Part.GROUND, RectangleShape, ground = true)) {
        Column(Modifier.fillMaxSize()) {
            if (!compact) SampleHead(title, sim, onBack) { if (person) Avatar(title, size = 36.dp) else IconTile(LineIcons.Message.ref, size = 36.dp) }
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(horizontal = 12.dp, vertical = 10.dp),
                Arrangement.spacedBy(chat.bubbleGap.dp, Alignment.Bottom),
            ) {
                val mark = sim.takeIf { chat.simOnBubble }
                val ground = wallpaper.needsLabelGround
                @Composable
                fun Line(mine: Boolean, text: Int, last: Boolean, time: String?, sim: SimStyle?, bubble: Modifier = Modifier) =
                    Said(chat.bubbleWidth, mine, text, last, time, sim, ground, bubble)
                Line(false, R.string.look_s_chat_1, false, if (chat.timeOnEveryBubble) options.time(570) else null, null)
                Line(false, R.string.look_s_chat_2, true, options.time(571), mark)
                Line(true, R.string.look_s_chat_3, true, options.time(572), mark)
                if (!compact) Line(false, R.string.look_s_chat_4, true, options.time(573), mark)
                if (said) Line(true, DesignR.string.common_on_my_way, true, options.time(574), mark, Modifier.sendLanding(lift, sent))
                else if (!compact && chat.remindSuggestion) Remind(options.time(735))
            }
            if (!compact) Composer(draft ?: Draft(if (typed) words else "", sim), field)
        }
        SendLiftLayer(lift)
    }
}

@Composable
private fun SampleHead(title: String, sim: SimStyle?, onBack: (() -> Unit)?, picture: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 4.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        if (onBack != null) RoundButton(LineIcons.Back, stringResource(R.string.look_back_to_list), onBack)
        picture()
        AppText(title, Modifier.weight(1f), AppTheme.type.detailTitle, maxLines = 1)
        if (sim != null) SimTag(sim)
    }
}

@Composable
private fun ColumnScope.Said(width: Float, mine: Boolean, text: Int, last: Boolean, time: String?, sim: SimStyle?, ground: Boolean, bubble: Modifier) {
    val colors = AppTheme.colors
    Column(
        Modifier.align(if (mine) Alignment.End else Alignment.Start).padding(bottom = if (last) 6.dp else 0.dp),
        Arrangement.spacedBy(3.dp), if (mine) Alignment.End else Alignment.Start,
    ) {
        ChatBubble(mine, Modifier.atMost(width).part(Part.BUBBLE).then(bubble), tail = last) { ink -> AppText(stringResource(text), style = AppTheme.type.bubble, color = ink) }
        if (time != null) Row(
            Modifier.then(
                if (!ground) Modifier else Modifier.drawBehind { drawRoundRect(colors.background.copy(alpha = 0.86f), cornerRadius = CornerRadius(size.height / 2)) }.padding(vertical = 2.dp),
            ).padding(horizontal = 6.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            AppText(time, style = AppTheme.type.meta, color = colors.inkSoft, maxLines = 1)
            if (sim != null) SimTag(sim)
        }
    }
}

/** The same rule as in the chat: small text cannot be read on a colour, a photo or a strong picture. */
private val ChatWallpaper.needsLabelGround: Boolean
    get() = when (this) {
        ChatWallpaper.None -> false
        is ChatWallpaper.Colour, is ChatWallpaper.Photo -> true
        is ChatWallpaper.Pattern -> key == ChatPattern.Hills.key || key == ChatPattern.Dusk.key
    }

/** As wide as it needs, but at most this [part] of the room. */
private fun Modifier.atMost(part: Float) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(maxWidth = (constraints.maxWidth * part).roundToInt().coerceAtLeast(constraints.minWidth)))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

@Composable
private fun ColumnScope.Remind(time: String) {
    val colors = AppTheme.colors
    Row(
        Modifier.align(Alignment.Start).drawBehind { drawRoundRect(colors.accentSoft, cornerRadius = CornerRadius(size.height / 2)) }
            .padding(horizontal = 12.dp, vertical = 7.dp),
        Arrangement.spacedBy(7.dp), Alignment.CenterVertically,
    ) {
        AppIcon(LineIcons.Clock, size = 16.dp, tint = colors.onAccentSoft)
        AppText(stringResource(DesignR.string.common_remind_at, time), style = AppTheme.type.label, color = colors.onAccentSoft)
    }
}

/** A picture of the writing field; it does nothing. */
@Composable
private fun Composer(draft: Draft, field: Field) = Column {
    val sim = draft.sim
    val colors = AppTheme.colors
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    if (draft.cost != null) AppText(draft.cost, Modifier.align(Alignment.End).padding(start = 18.dp, end = 18.dp, top = 6.dp).then(draft.costMark), AppTheme.type.meta, colors.inkSoft, maxLines = 1)
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).onGloballyPositioned { field.box = it.boundsInRoot() }.heightIn(min = 44.dp).drawBehind {
                val r = CornerRadius(22.dp.toPx())
                drawRoundRect(colors.cardFill, cornerRadius = r)
                drawRoundRect(colors.line, Offset.Zero, Size(size.width, size.height), r, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
            }.padding(horizontal = 14.dp, vertical = 8.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
        ) {
            if (sim != null) SimTag(sim, draft.simMark)
            if (draft.text.isEmpty()) AppText(stringResource(DesignR.string.common_message), Modifier.weight(1f), color = colors.inkSoft, maxLines = 1)
            else AppText(draft.text, Modifier.weight(1f).onGloballyPositioned { field.text = it.positionInRoot() }, AppTheme.type.bubble, maxLines = 6)
        }
        Box(Modifier.size(40.dp).drawBehind { drawCircle(colors.accent) }, Alignment.Center) {
            AppIcon(LineIcons.Send, Modifier.graphicsLayer { scaleX = if (rtl) -1f else 1f }, 20.dp, colors.onAccent)
        }
    }
}
