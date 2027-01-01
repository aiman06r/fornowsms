package com.dhananjaytech.messages.inbox.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.CodeTicket
import com.dhananjaytech.messages.design.component.TicketSize
import com.dhananjaytech.messages.design.motion.AppMotion
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.MotionPart
import com.dhananjaytech.messages.inbox.R
import com.dhananjaytech.messages.inbox.text.dots
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.settings.OtpAutoDelete
import com.dhananjaytech.messages.model.settings.SectionSize
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val SHORTEST_LIFE = 60_000L

/**
 * The code ticket with its clock. It ticks once a second only while it is on screen, not copied and not expired, and
 * only this item is drawn again. The design's ticket tears off after a copy and three seconds later it is one line, [slim].
 * At zero a hole is punched into the tear line and the ticket sinks away; the code is of no use by then.
 */
@Composable
internal fun Ticket(
    ticket: TicketUi, clock: AppClock, copied: Boolean, slim: Boolean, revealed: Boolean, autoDelete: OtpAutoDelete,
    onCopy: () -> Unit, onReveal: () -> Unit, onOpen: () -> Unit, onExpired: () -> Unit, onSlim: () -> Unit, modifier: Modifier = Modifier,
    /** False for a code that was there before the page. */ drops: Boolean = true,
) {
    var now by remember(ticket.messageId) { mutableLongStateOf(clock.now()) }
    val gone by rememberUpdatedState(onExpired)
    val motion = AppTheme.motion.of(MotionPart.Ticket)
    val fade = remember(ticket.messageId) { Animatable(1f) }
    val hole = remember(ticket.messageId) { Animatable(0f) }
    val sink = remember(ticket.messageId) { Animatable(0f) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val end = ticket.leavesAt
    // Nothing counts down any more after a copy, and a code without a known end has no clock; both only wait.
    val counts = ticket.expiresAt != null && !copied
    LaunchedEffect(ticket.messageId, end, counts, lifecycle) {
        if (end == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = clock.now()
                val left = end - now
                if (left <= 0) break
                delay(if (counts) (left % 1000).let { if (it == 0L) 1000 else it } else left)
            }
            if (motion.lively) {
                hole.animateTo(1f, motion.spring(Springs.Press))
                launch { sink.animateTo(1f, motion.tween(160)) }
            }
            fade.animateTo(0f, motion.fade(160))
            gone()
        }
    }
    val small by rememberUpdatedState(onSlim)
    LaunchedEffect(ticket.messageId, copied, slim) {
        if (!copied || slim) return@LaunchedEffect
        delay(SLIM_AFTER)
        small()
    }
    val left = ticket.expiresAt?.let { (it - now).coerceAtLeast(0) }
    val seconds = left?.let { (it + 999) / 1000 }
    val meta = when {
        copied && autoDelete != OtpAutoDelete.NEVER -> stringResource(
            when (autoDelete) {
                OtpAutoDelete.ONE_HOUR -> R.string.inbox_deletes_hour
                OtpAutoDelete.ONE_DAY -> R.string.inbox_deletes_day
                else -> R.string.inbox_deletes_days
            },
        )
        copied || seconds == null -> ticket.from
        seconds >= 3600 -> stringResource(R.string.inbox_ticket_long, ticket.from, seconds / 3600, seconds % 3600 / 60)
        else -> stringResource(R.string.inbox_ticket_left, ticket.from, seconds / 60, (seconds % 60).toString().padStart(2, '0'))
    }
    val share = if (left == null) 1f else left.toFloat() / (ticket.expiresAt - ticket.receivedAt).coerceAtLeast(SHORTEST_LIFE)
    val covered = ticket.hidden && !revealed && !copied
    // It drops in once. The next code of the same sender changes in place, and the design marks its digits.
    val rise = remember(ticket.chat) { Animatable(if (motion.full && drops) 0f else 1f) }
    LaunchedEffect(ticket.chat) { rise.animateTo(1f, motion.spring(Springs.Card)) }
    val size = when (ticket.size) {
        SectionSize.SMALL -> TicketSize.Small
        SectionSize.MEDIUM -> TicketSize.Medium
        SectionSize.LARGE -> TicketSize.Large
    }
    val general = AppTheme.motion
    key(ticket.chat) {
        Box(
            modifier.graphicsLayer {
                val p = rise.value
                translationY = -12.dp.toPx() * (1f - p) + 8.dp.toPx() * sink.value
                scaleX = 0.98f + 0.02f * p
                scaleY = 0.98f + 0.02f * p
                alpha = fade.value * (0.4f + 0.6f * p.coerceIn(0f, 1f))
            }.punched({ hole.value }, size == TicketSize.Large, enabled = !slim && size != TicketSize.Small),
        ) {
            AnimatedContent(
                slim, transitionSpec = {
                    (fadeIn(general.fade(140)) togetherWith fadeOut(general.fade(140))).using(SizeTransform(clip = false) { _, _ -> general.tween(AppMotion.Standard) })
                },
                contentAlignment = Alignment.TopCenter, label = "ticket",
            ) { small ->
                CodeTicket(
                    ticket.purpose, if (covered) dots(ticket.shown) else ticket.shown, meta, onCopy, Modifier, share, copied, ticket.color ?: Color.Unspecified, if (small) TicketSize.Small else size,
                    if (covered) onReveal else onOpen,
                )
            }
        }
    }
}

private const val SLIM_AFTER = 3_000L

/** The tear line of the design's ticket, from its end. The large one is a fifth bigger. */
private val TearLine = 92.dp

/** A round hole on the tear line, as a conductor's punch leaves it. [open] runs from 0 to 1. */
private fun Modifier.punched(open: () -> Float, large: Boolean, enabled: Boolean): Modifier = if (!enabled) this else drawWithContent {
    val p = open()
    if (p <= 0f) {
        drawContent()
        return@drawWithContent
    }
    val from = TearLine.toPx() * if (large) 1.2f else 1f
    val x = if (layoutDirection == LayoutDirection.Rtl) from else size.width - from
    val hole = Path().apply { addOval(Rect(Offset(x, size.height / 2), 7.dp.toPx() * p)) }
    clipPath(hole, ClipOp.Difference) { this@drawWithContent.drawContent() }
}

/** The trip that leaves today, drawn as the code ticket: when, where, the seat, and Copy for the PNR. */
@Composable
internal fun TripTicket(ticket: TripTicketUi, onCopy: () -> Unit, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val open = stringResource(R.string.inbox_open)
    val copy = stringResource(DesignR.string.common_copy_pnr)
    // The parts inside would be read as a code, digit by digit.
    Box(
        modifier.clearAndSetSemantics {
            contentDescription = ticket.spoken
            onClick(open) { onOpen(); true }
            customActions = listOf(CustomAccessibilityAction(copy) { onCopy(); true })
        },
    ) {
        CodeTicket(
            ticket.way, ticket.time, ticket.meta, onCopy, color = ticket.color,
            size = when (ticket.size) {
                SectionSize.SMALL -> TicketSize.Small
                SectionSize.MEDIUM -> TicketSize.Medium
                SectionSize.LARGE -> TicketSize.Large
            },
            onOpen = onOpen,
        )
    }
}
