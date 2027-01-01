package com.dhananjaytech.messages.start

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.Amount
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.Avatar
import com.dhananjaytech.messages.design.component.IconTile
import com.dhananjaytech.messages.design.component.MessageRow
import com.dhananjaytech.messages.design.component.Money
import com.dhananjaytech.messages.design.component.SimStyle
import com.dhananjaytech.messages.design.component.SimTag
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.sky
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.motion.AppMotion
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.theme.AppTheme
import kotlinx.coroutines.launch

/** A small note that drops into the top of the small phone, to show what a permission is for. */
internal data class MiniBanner(val icon: ImageVector, val text: String)

/** What the finger and the pager do to the small phone. */
@Stable
internal class MiniPose {
    /** Degrees the phone leans back or forward under a finger. */
    val tilt = Animatable(0f)

    /** A short dip in size when its colours change. */
    val bump = Animatable(0f)

    suspend fun nudge(motion: AppMotion) {
        if (motion.full) bump.animateTo(0f, motion.spring(Springs.Flick), initialVelocity = -0.55f)
    }
}

/** The width the small phone is drawn for. Narrower than this, all of it shrinks. */
private val MiniWidth = 336.dp

/** From this height on, measured in its own units, the small phone has room for two more messages. */
private val MiniTall = 420.dp

/**
 * The live preview: a small inbox in the look the user is choosing. It is a picture, not a second inbox: nothing in
 * it can be tapped, and TalkBack reads it as one item. A finger can lean it; it swings back when let go.
 *
 * [named] false shows the first chat as a number, the way it looks without the contacts permission.
 * [textScale] is the text size chosen in the app, which the preview shows; the phone's own text size does not change it.
 */
@Composable
internal fun MiniPhone(
    pose: MiniPose,
    sims: List<SimStyle>,
    named: Boolean,
    banner: MiniBanner?,
    modifier: Modifier = Modifier,
    leans: Boolean = true,
    hidden: Boolean = false,
    textScale: Float = 1f,
    layer: GraphicsLayerScope.() -> Unit = {},
    board: (@Composable () -> Unit)? = null,
) {
    val motion = AppTheme.motion
    val scope = rememberCoroutineScope()
    val label = stringResource(R.string.start_preview)
    val lean = 4f * LocalDensity.current.density
    var frame = modifier
        .graphicsLayer {
            layer()
            rotationX += pose.tilt.value
            val size = 1f + pose.bump.value
            scaleX *= size
            scaleY *= size
            cameraDistance = 14f * density
            if (hidden) alpha = 0f
        }
        .miniFrame()
        .clearAndSetSemantics { contentDescription = label }
    // The finger owns the lean; let go and a spring takes its speed.
    frame = if (leans) {
        frame.draggable(
            rememberDraggableState { delta ->
                scope.launch { pose.tilt.snapTo((pose.tilt.value - delta / lean).coerceIn(-14f, 14f)) }
            },
            Orientation.Vertical,
            onDragStopped = { velocity ->
                scope.launch { pose.tilt.animateTo(0f, motion.spring(Springs.Flick), initialVelocity = -velocity / lean) }
            },
        )
    } else {
        // Still a picture: a touch must not reach the rows.
        frame.pointerInput(Unit) { }
    }
    MiniFace(sims, named, banner, board, textScale, frame)
}

/** The dark edge of the small phone and the page colour inside it. */
@Composable
private fun Modifier.miniFrame(): Modifier {
    val colors = AppTheme.colors
    return drawBehind { drawRoundRect(colors.ink.copy(alpha = 0.88f), cornerRadius = CornerRadius(32.dp.toPx())) }
        .padding(5.dp)
        .clip(RoundedCornerShape(27.dp))
        .sky()
}

@Composable
private fun MiniFace(sims: List<SimStyle>, named: Boolean, banner: MiniBanner?, board: (@Composable () -> Unit)?, textScale: Float, frame: Modifier) {
    val motion = AppTheme.motion
    BoxWithConstraints(frame) {
        // A picture of a phone: on a narrow screen it gets smaller as a whole, and the phone's large text does not reflow it.
        val real = LocalDensity.current
        val fit = (maxWidth / MiniWidth).coerceAtMost(1f)
        val small = remember(real, fit, textScale) { Density(real.density * fit, textScale) }
        val tall = maxHeight / fit >= MiniTall
        CompositionLocalProvider(LocalDensity provides small) {
            Column(Modifier.fillMaxSize().padding(horizontal = 10.dp).padding(top = 14.dp)) {
                Row(
                    Modifier.padding(horizontal = 8.dp).padding(bottom = 10.dp),
                    Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
                ) {
                    AppText(stringResource(DesignR.string.common_messages), Modifier.weight(1f), style = AppTheme.type.pageTitle, maxLines = 1)
                    sims.forEach { SimTag(it) }
                }
                AnimatedContent(
                    board != null,
                    transitionSpec = { fadeIn(motion.fade()) togetherWith fadeOut(motion.fade(90)) },
                    label = "mini",
                ) { importing ->
                    if (importing && board != null) Box(Modifier.fillMaxSize().padding(horizontal = 2.dp).padding(bottom = 8.dp)) { board() }
                    else SampleInbox(sims, named, more = tall)
                }
            }
            Banner(banner, Modifier.align(Alignment.TopCenter))
        }
        // Above the rows, so they cannot be pressed.
        Box(Modifier.matchParentSize().pointerInput(Unit) { })
    }
}

@Composable
private fun SampleInbox(sims: List<SimStyle>, named: Boolean, more: Boolean) {
    val person = stringResource(if (named) R.string.start_mini_person else R.string.start_mini_number)
    val power = stringResource(R.string.start_sorted_power)
    Column {
        AppCard {
            MessageRow(
                person, AnnotatedString(stringResource(R.string.start_mini_person_text)), stringResource(R.string.start_mini_person_time),
                leading = { Avatar(person) }, onClick = { }, unread = 2, pinned = true, sim = sims.getOrNull(0),
            )
            MessageRow(
                stringResource(R.string.start_mini_bank), AnnotatedString(stringResource(R.string.start_mini_bank_text)),
                stringResource(R.string.start_mini_bank_time),
                leading = { IconTile(CategoryIcon.Groceries.ref, color = CategoryIcon.Groceries.color) }, onClick = { },
                unread = 1, sim = sims.getOrNull(0),
                trailing = { Amount(stringResource(R.string.start_fact_paid), Money.Out) },
            )
            MessageRow(
                power, AnnotatedString(stringResource(R.string.start_mini_power_text)), stringResource(R.string.start_mini_power_time),
                leading = { IconTile(CategoryIcon.Electricity.ref, color = CategoryIcon.Electricity.color) }, onClick = { },
                unread = 1, sim = sims.getOrNull(1) ?: sims.getOrNull(0),
                trailing = { Amount(stringResource(R.string.start_mini_power_amount), Money.Plain) },
            )
            // A tall phone would be half empty: two more messages show a delivery code and a train seat.
            if (more) {
                MessageRow(
                    stringResource(R.string.start_sorted_order), AnnotatedString(stringResource(DesignR.string.common_delivery_code)),
                    stringResource(R.string.start_mini_order_time),
                    leading = { IconTile(CategoryIcon.Shopping.ref, color = CategoryIcon.Shopping.color) }, onClick = { },
                    sim = sims.getOrNull(0),
                    trailing = { Amount(stringResource(R.string.start_mini_order_code), Money.Plain) },
                )
                MessageRow(
                    stringResource(R.string.start_mini_train), AnnotatedString(stringResource(R.string.start_mini_train_text)),
                    stringResource(R.string.start_mini_train_time),
                    leading = { IconTile(CategoryIcon.Travel.ref, color = CategoryIcon.Travel.color) }, onClick = { },
                    sim = sims.getOrNull(1) ?: sims.getOrNull(0),
                    trailing = { Amount(stringResource(R.string.start_mini_train_seat), Money.Plain) },
                )
            }
        }
        Column(Modifier.wholeOrGone().fillMaxWidth().padding(horizontal = 6.dp, vertical = 12.dp), Arrangement.spacedBy(6.dp)) {
            Bubble(stringResource(R.string.start_mini_ask), false, Modifier.align(Alignment.Start))
            Bubble(stringResource(DesignR.string.common_on_my_way), true, Modifier.align(Alignment.End))
        }
    }
}

/** Shows it only where all of it fits: a cut bubble looks like a mistake. */
private fun Modifier.wholeOrGone() = layout { content, room ->
    val whole = content.measure(room.copy(minHeight = 0, maxHeight = Constraints.Infinity))
    if (whole.height > room.maxHeight) layout(0, 0) { } else layout(whole.width, whole.height) { whole.place(0, 0) }
}

@Composable
private fun Bubble(text: String, mine: Boolean, modifier: Modifier) {
    val colors = AppTheme.colors
    val shape = AppTheme.shapes.bubble(mine)
    Box(
        modifier
            .drawWithCache {
                val outline = shape.createOutline(size, layoutDirection, this)
                onDrawBehind { drawOutline(outline, if (mine) colors.accent else colors.card) }
            }
            .padding(horizontal = 14.dp, vertical = 9.dp),
    ) {
        AppText(text, { if (mine) colors.onAccent else colors.ink }, style = AppTheme.type.bubble, maxLines = 1)
    }
}

/** Drops in on a spring when [banner] changes; gone when it is null. The one a screen starts with is simply there. */
@Composable
private fun Banner(banner: MiniBanner?, modifier: Modifier) {
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    val drop = remember { Animatable(0f) }
    var seen by remember { mutableStateOf(banner) }
    LaunchedEffect(banner) {
        val known = banner == seen
        seen = banner
        if (banner == null || known || !motion.full) return@LaunchedEffect
        drop.snapTo(-1f)
        drop.animateTo(0f, motion.spring(Springs.Flick))
    }
    if (banner == null) return
    Row(
        modifier.padding(horizontal = 10.dp, vertical = 10.dp).fillMaxWidth()
            .graphicsLayer { translationY = drop.value * 90.dp.toPx() }
            .drawBehind {
                val r = CornerRadius(18.dp.toPx())
                drawRoundRect(colors.shadow.copy(alpha = 0.22f), Offset(0f, 4.dp.toPx()), size, r)
                drawRoundRect(colors.toast, cornerRadius = r)
            }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        AppIcon(banner.icon, size = 18.dp, tint = colors.onToast)
        AppText(banner.text, { colors.onToast }, Modifier.weight(1f), style = AppTheme.type.bodyStrong, maxLines = 1)
    }
}
