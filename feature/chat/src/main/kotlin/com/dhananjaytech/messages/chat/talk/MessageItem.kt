package com.dhananjaytech.messages.chat.talk

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.common.PersonAvatar
import com.dhananjaytech.messages.chat.text.LinkKind
import com.dhananjaytech.messages.chat.text.LocalTimeText
import com.dhananjaytech.messages.chat.text.TextLink
import com.dhananjaytech.messages.chat.text.daysFrom
import com.dhananjaytech.messages.chat.text.findLinks
import com.dhananjaytech.messages.chat.text.separator
import com.dhananjaytech.messages.chat.write.styleOf
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.SimTag
import com.dhananjaytech.messages.design.component.TextAction
import com.dhananjaytech.messages.design.component.personColor
import com.dhananjaytech.messages.design.component.smallTap
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.Curves
import com.dhananjaytech.messages.design.motion.DropMark
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.ConversationKind
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.Participant
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.SendError

private const val Hour = 3_600_000L

/** The time used for order and for the lines between messages. */
internal val Message.shownAt: Long get() = if (state == DeliveryState.SCHEDULED) sendAt ?: at else at

/** A new line with the time starts here: another day, an hour of silence, or the other SIM. */
internal fun startsBlock(message: Message, older: Message?, ui: ChatUi, day: (Long) -> Any): Boolean = when {
    older == null -> true
    message.state == DeliveryState.SCHEDULED -> false
    day(message.at) != day(older.at) -> true
    message.at - older.at >= Hour -> true
    else -> ui.sims.size > 1 && ui.options.simOnBubble && message.simId != null && older.simId != null && message.simId != older.simId
}

@Composable
internal fun Separator(message: Message, ui: ChatUi, modifier: Modifier = Modifier) {
    val colors = AppTheme.colors
    val time = LocalTimeText.current
    val sim = if (ui.options.simOnBubble) ui.sims.styleOf(message.simId) else null
    Box(modifier.fillMaxWidth().padding(top = 14.dp, bottom = 8.dp), Alignment.Center) {
        Row(
            Modifier.drawBehind { drawRoundRect(colors.background.copy(alpha = if (ui.labelGround) 0.86f else 0.5f), cornerRadius = CornerRadius(size.height / 2)) }
                .padding(horizontal = 10.dp, vertical = 4.dp).semantics(mergeDescendants = true) { heading() },
            Arrangement.spacedBy(7.dp), Alignment.CenterVertically,
        ) {
            AppText(time.separator(message.at, ui.today), style = AppTheme.type.meta, color = colors.inkSoft, maxLines = 1)
            if (sim != null) SimTag(sim)
        }
    }
}

/** One message of a person or a group, with everything that belongs to it. */
@Composable
internal fun MessageItem(
    message: Message, older: Message?, newer: Message?, ui: ChatUi, arrives: Boolean, reminder: Reminder?, offersReminder: Boolean,
    flash: Boolean, landing: Modifier, modifier: Modifier = Modifier,
) {
    val time = LocalTimeText.current
    val motion = AppTheme.motion
    val mine = message.outgoing
    val group = ui.chat.kind == ConversationKind.GROUP && !mine
    val starts = remember(time, message.at, message.state, message.simId, older, ui.options.simOnBubble, ui.sims.size) { startsBlock(message, older, ui, time::date) }
    val sameSide = older != null && older.outgoing == mine && (!group || older.address == message.address && older.senderName == message.senderName)
    val firstOfRun = starts || !sameSide
    val lastOfRun = newer == null || newer.outgoing != mine || startsBlock(newer, message, ui, time::date) || (group && newer.senderName != message.senderName)
    var open by rememberSaveable(message.id.value) { mutableStateOf(false) }
    // Only a new arrival needs an animation, a coroutine and a layer.
    val enter = remember(message.id) { if (arrives && motion.full) Animatable(0f) else null }
    if (enter != null) LaunchedEffect(enter) { enter.animateTo(1f, motion.tween(if (mine) 220 else 180)) }
    val row = modifier.fillMaxWidth()
    Column(
        if (enter == null) row else row.graphicsLayer {
            val left = 1f - enter.value
            if (!mine) translationX = -8.dp.toPx() * left
            translationY = 6.dp.toPx() * left
            alpha = 0.75f + 0.25f * enter.value
        },
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
    ) {
        if (starts) Separator(message, ui) else Spacer(Modifier.height(ui.options.bubbleGap.coerceIn(0, 24).dp + if (firstOfRun) 6.dp else 0.dp))
        if (group && firstOfRun) {
            val name = message.senderName ?: message.address
            val tones = AppTheme.colors.tones(personColor(name))
            AppText(name, Modifier.padding(start = 44.dp, bottom = 3.dp), AppTheme.type.section, tones.ink, maxLines = 1)
        }
        Row(verticalAlignment = Alignment.Bottom) {
            if (group) {
                val person = ui.chat.participants.firstOrNull { it.address == message.address } ?: Participant(message.address, message.senderName)
                Box(Modifier.width(36.dp)) { if (lastOfRun) PersonAvatar(person, size = 28.dp) }
            }
            Bubble(message, ui, lastOfRun, flash, landing, Modifier.atMost(ui.options.bubbleWidth.coerceIn(0.5f, 0.95f) + if (group) 0.05f else 0f), onTap = { open = !open })
        }
        val indent = if (group) Modifier.padding(start = 36.dp) else Modifier
        Box(indent) { Below(message, ui, open, mine && lastOfRun, newer) }
        if (ui.scamWarnings && message.insight?.scamReasons?.isNotEmpty() == true) ScamStrip({ ui.actions.open(message.id) }, indent)
        else if (ui.options.remindSuggestion) RemindChip(message, ui, reminder, offersReminder, indent)
    }
}

@Composable
private fun Bubble(
    message: Message, ui: ChatUi, tail: Boolean, flash: Boolean, landing: Modifier, modifier: Modifier, onTap: () -> Unit,
) {
    val time = LocalTimeText.current
    val parts = remember(message.parts) { message.parts.visible() }
    val spoken = listOfNotNull(message.senderName, time.nearTime(message.shownAt, ui.today), stateText(message)).joinToString(", ")
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val shapes = AppTheme.shapes
    val shape = remember(shapes, message.outgoing, tail) { shapes.bubble(message.outgoing, tail) }
    BubbleBox(
        message,
        modifier.pickedHere()
            .onPlaced { place[0] = it }
            .then(landing)
            .flashRing(flash, shape)
            // While it is held it is drawn above the menu, and a message is never there twice.
            .graphicsLayer { alpha = if (ui.actions.held() == message.id) 0f else 1f }
            .then(if (message.picturesOnly == 1) Modifier.clip(shape) else Modifier)
            .touch(stringResource(R.string.chat_show_time), stringResource(R.string.chat_message_menu), onTap) { ui.actions.hold(message) { place[0]?.takeIf { it.isAttached }?.boundsInRoot() } }
            .semantics(mergeDescendants = true) { stateDescription = spoken },
        tail,
    ) { ink -> BubbleContent(message, parts, ink, ui) }
}

/** How many pictures a message has when it is nothing but pictures; else 0. */
internal val Message.picturesOnly: Int
    get() = if (body.isNotBlank() || !subject.isNullOrBlank() || waiting != null) 0 else parts.visible().let { all -> if (all.all { it.isImage || it.isVideo }) all.size else 0 }

@Composable
internal fun BubbleContent(message: Message, parts: List<com.dhananjaytech.messages.model.MessagePart>, ink: Color, ui: ChatUi, links: Boolean = true) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        message.subject?.takeIf { it.isNotBlank() }?.let { AppText(shownText(message, ui, it), style = AppTheme.type.bodyStrong, color = ink) }
        val pictures = message.picturesOnly
        if (parts.isNotEmpty()) Parts(
            parts, ink, { ui.actions.part(message, it) },
            if (pictures == 0) Modifier.padding(vertical = 2.dp) else Modifier.toEdge(if (pictures == 1) 0.dp else 3.dp), ui.options.groupPictures, alone = pictures == 1,
        )
        message.waiting?.let { WaitingPicture(it, ink, ui.clock.now()) { ui.actions.download(message) } }
        val follow: ((TextLink) -> Unit)? = if (links) { link -> ui.actions.link(message, link) } else null
        val body = shownText(message, ui)
        if (body.isNotBlank()) {
            if (!message.outgoing && ui.scamWarnings && message.insight?.scamReasons?.isNotEmpty() == true && remember(body) { findLinks(message.body).any { it.kind == LinkKind.WEB } }) ScamText(message, body, ink, scale = ui.scale, onLink = follow)
            else BubbleText(body, ink, ui.scale, code = message.otp.takeIf { ink == AppTheme.colors.ink }, onLink = follow)
        } else if (parts.isEmpty() && message.subject.isNullOrBlank() && message.waiting == null) {
            Row(Modifier.heightIn(min = 28.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                AppIcon(LineIcons.Image, size = 20.dp, tint = ink)
                AppText(stringResource(if (message.outgoing) R.string.chat_empty_message else R.string.chat_mms_waiting), style = AppTheme.type.value, color = ink)
            }
        }
    }
}

@Composable
private fun stateText(message: Message): String? = when (message.state) {
    DeliveryState.NONE -> null
    DeliveryState.HELD, DeliveryState.SENDING -> stringResource(R.string.chat_sending)
    DeliveryState.SCHEDULED -> stringResource(R.string.chat_scheduled)
    DeliveryState.SENT -> stringResource(R.string.chat_sent)
    DeliveryState.DELIVERED -> stringResource(R.string.chat_delivered)
    DeliveryState.FAILED -> stringResource(R.string.chat_failed)
}

/** The small line under a bubble: time, SIM, star, and how far a sent message has come. A tap on the bubble unfolds its time. */
@Composable
private fun Below(message: Message, ui: ChatUi, open: Boolean, last: Boolean, newer: Message?) {
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    val time = LocalTimeText.current
    val style = AppTheme.type.meta
    val showTime = open || ui.options.timeOnEveryBubble
    val settled = message.state == DeliveryState.SENT || message.state == DeliveryState.DELIVERED
    // A run shows one mark, but two different marks in a run both stay visible.
    val showState = message.outgoing && (!settled || last || open || newer?.state != message.state)
    val ground = if (ui.labelGround) Modifier.drawBehind { drawRoundRect(colors.background.copy(alpha = 0.86f), cornerRadius = CornerRadius(size.height / 2)) } else Modifier
    val here = showTime || showState || message.starred
    val shown = remember { MutableTransitionState(here) }
    shown.targetState = here
    val asked = open || message.starred
    val before = remember { booleanArrayOf(asked) }
    // A line that comes or goes with a new message leaves the bubbles above to that message.
    val own = remember(here) { asked != before[0] }
    SideEffect { before[0] = asked }
    if (own && !shown.isIdle) DisposableEffect(ui.actions) {
        ui.actions.unfolding++
        onDispose { ui.actions.unfolding-- }
    }
    AnimatedVisibility(
        shown,
        enter = expandVertically(motion.tween(140, easing = Curves.House), Alignment.Top) + fadeIn(motion.fade(100)),
        exit = shrinkVertically(motion.tween(140, easing = Curves.House), Alignment.Top) + fadeOut(motion.fade(100)),
    ) {
        Row(
            Modifier.padding(top = 3.dp).then(ground).padding(horizontal = 4.dp).heightIn(min = 20.dp)
                .semantics(mergeDescendants = false) { if (message.outgoing) liveRegion = LiveRegionMode.Polite },
            Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
        ) {
            StarMark(message.starred)
            if ((showTime || !showState && !message.starred) && message.state != DeliveryState.SCHEDULED) {
                AppText(time.time(message.at), style = style, color = colors.inkSoft, maxLines = 1)
                if (open && ui.options.simOnBubble) ui.sims.styleOf(message.simId)?.let { SimTag(it) }
            }
            if (showState) StateMark(message, ui)
        }
    }
}

/** The small star under a message. A new one jumps up once. */
@Composable
internal fun StarMark(starred: Boolean, modifier: Modifier = Modifier) {
    val haptics = AppTheme.haptics
    val colors = AppTheme.colors
    val was = remember { booleanArrayOf(starred) }
    LaunchedEffect(starred) {
        if (starred && !was[0]) haptics.tick()
        was[0] = starred
    }
    val spoken = stringResource(R.string.chat_starred)
    DropMark(starred, LineIcons.StarFilled, modifier.semantics { contentDescription = spoken }, 12.dp, pops = true) { colors.inkSoft }
}

@Composable
private fun StateMark(message: Message, ui: ChatUi) {
    val colors = AppTheme.colors
    val time = LocalTimeText.current
    val style = AppTheme.type.meta
    when (message.state) {
        DeliveryState.SENT, DeliveryState.DELIVERED -> {
            Ticks(message.state == DeliveryState.DELIVERED)
            AppText(stateText(message).orEmpty(), style = style, color = colors.inkSoft, maxLines = 1)
        }
        DeliveryState.SENDING -> {
            AppIcon(LineIcons.Clock, size = 13.dp, tint = colors.inkSoft)
            AppText(stringResource(R.string.chat_sending), style = style, color = colors.inkSoft, maxLines = 1)
        }
        DeliveryState.HELD -> {
            AppIcon(LineIcons.Clock, size = 13.dp, tint = colors.inkSoft)
            AppText(stringResource(R.string.chat_sending), style = style, color = colors.inkSoft, maxLines = 1)
            TextAction(stringResource(DesignR.string.common_undo), { ui.actions.cancel(message) }, style = AppTheme.type.label)
        }
        DeliveryState.SCHEDULED -> {
            Row(
                Modifier.smallTap(stringResource(R.string.chat_change_time)) { ui.actions.changeTime(message) }.padding(start = 8.dp),
                Arrangement.spacedBy(5.dp), Alignment.CenterVertically,
            ) {
                AppIcon(LineIcons.Clock, size = 13.dp, tint = colors.inkSoft)
                AppText(time.nearTime(message.sendAt ?: message.at, ui.today), style = style, color = colors.inkSoft, maxLines = 1)
            }
            TextAction(stringResource(DesignR.string.common_cancel), { ui.actions.cancel(message) }, style = AppTheme.type.label)
        }
        DeliveryState.FAILED -> {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                AppIcon(LineIcons.Alert, size = 14.dp, tint = colors.error)
                val because = message.error.words()
                AppText(if (because == null) stringResource(R.string.chat_failed) else stringResource(R.string.chat_failed_because, stringResource(because)), Modifier.atMost(0.72f), style, colors.error)
            }
            TextAction(stringResource(DesignR.string.common_try_again), { ui.actions.retry(message) }, style = AppTheme.type.label)
        }
        DeliveryState.NONE -> Unit
    }
}

private fun SendError?.words(): Int? = when (this) {
    SendError.NO_SERVICE -> R.string.chat_error_no_service
    SendError.NO_SIM -> R.string.chat_error_no_sim
    SendError.AIRPLANE_MODE -> R.string.chat_error_airplane
    SendError.TOO_MANY -> R.string.chat_error_too_many
    SendError.TOO_LARGE -> R.string.chat_error_too_large
    SendError.NOT_DEFAULT_APP -> R.string.chat_error_not_default
    SendError.OTHER, null -> null
}

/** One tick for sent, two for delivered. A new tick is drawn with a pen. */
@Composable
private fun Ticks(delivered: Boolean) {
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    val second = remember { Animatable(if (delivered) 1f else 0f) }
    LaunchedEffect(delivered) { second.animateTo(if (delivered) 1f else 0f, motion.tween(140)) }
    Spacer(
        Modifier.size(if (delivered) 17.dp else 12.dp, 10.dp).drawWithCache {
            val h = size.height
            fun tick(x: Float) = Path().apply { moveTo(x + h * 0.12f, h * 0.55f); lineTo(x + h * 0.42f, h * 0.85f); lineTo(x + h * 1.05f, h * 0.18f) }
            val first = tick(0f)
            val measure = PathMeasure().apply { setPath(tick(5.dp.toPx()), false) }
            val part = Path()
            val stroke = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            onDrawBehind {
                drawPath(first, colors.inkSoft, style = stroke)
                if (second.value <= 0f) return@onDrawBehind
                part.reset()
                measure.getSegment(0f, measure.length * second.value, part)
                drawPath(part, colors.inkSoft, style = stroke)
            }
        },
    )
}

/**
 * "Remind me at 12:15 PM" under the newest message that names a time still to come. It becomes a check once the reminder
 * is there; a message with a reminder keeps its check until the time has passed.
 */
@Composable
private fun RemindChip(message: Message, ui: ChatUi, reminder: Reminder?, offers: Boolean, modifier: Modifier) {
    val at = reminder?.at ?: message.insight?.reminderHint?.at?.takeIf { offers || reminder != null } ?: return
    val over = if (reminder?.at != null && reminder.allDay) at + 24 * Hour else at
    if (message.outgoing || rememberPassed(ui.clock, over)) return
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    val time = LocalTimeText.current
    val set = reminder != null
    val done = animateFloatAsState(if (set) 1f else 0f, motion.tween(180), label = "reminder")
    val days = time.daysFrom(ui.today, at)
    val words = when {
        days == 0 -> time.time(at)
        days == 1 && !set -> stringResource(DesignR.string.common_pair, stringResource(DesignR.string.common_tomorrow_inside), time.time(at))
        else -> time.nearTime(at, ui.today)
    }
    Row(
        modifier.padding(top = 5.dp, bottom = 3.dp).smallTap { if (reminder != null) ui.actions.editReminder(reminder.id, message.id) else ui.actions.remind(message) }
            .heightIn(min = 36.dp)
            .drawBehind {
                val line = 1.dp.toPx()
                val r = CornerRadius(size.height / 2)
                drawRoundRect(colors.accentSoft, cornerRadius = r)
                drawRoundRect(colors.accent.copy(alpha = 0.35f), Offset(line / 2, line / 2), Size(size.width - line, size.height - line), r, Stroke(line))
            }
            .padding(horizontal = 15.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        Box(contentAlignment = Alignment.Center) {
            AppIcon(LineIcons.Bell, Modifier.graphicsLayer { alpha = 1f - done.value; rotationZ = -10f * done.value }, 18.dp, colors.onAccentSoft)
            AppIcon(LineIcons.Check, Modifier.graphicsLayer { alpha = done.value; scaleX = done.value; scaleY = done.value }, 18.dp, colors.onAccentSoft)
        }
        AppText(stringResource(if (set) R.string.chat_reminder_at else if (days == 0) DesignR.string.common_remind_at else R.string.chat_remind_when, words), style = AppTheme.type.value, color = colors.onAccentSoft, maxLines = 2)
    }
}

/** The red line under a message that looks like a scam. It opens the full warning. It never moves. */
@Composable
internal fun ScamStrip(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val colors = AppTheme.colors
    Row(
        modifier.padding(top = 5.dp, bottom = 3.dp).smallTap(onClick = onOpen).drawBehind { drawRect(colors.danger) }.heightIn(min = 36.dp).padding(start = 14.dp, end = 12.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        AppIcon(LineIcons.Alert, size = 19.dp, tint = colors.onDanger)
        AppText(stringResource(R.string.chat_likely_scam), Modifier.weight(1f, fill = false), AppTheme.type.bodyStrong, colors.onDanger, maxLines = 2)
        AppIcon(LineIcons.ChevronRight, size = 16.dp, tint = colors.onDanger)
    }
}
