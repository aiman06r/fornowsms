package com.dhananjaytech.messages.chat.talk

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.design.component.MenuItem
import com.dhananjaytech.messages.design.component.MenuItems
import com.dhananjaytech.messages.design.component.cardSurface
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.Message
import kotlinx.coroutines.launch

/** A message that was held, where it was, and where it is [now]: its bubble can move while the menu is open. */
internal class Held(val message: Message, val place: Rect, val now: () -> Rect?)

/** The held message above its menu, over the darkened chat. [open] alone moves the bubble, the menu and the dark. */
@Composable
internal fun HoldMenu(held: Held, ui: ChatUi, items: List<MenuItem>, onDismiss: () -> Unit) {
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    val scope = rememberCoroutineScope()
    val open = remember { Animatable(if (motion.off) 1f else 0f) }
    var leaving by remember { mutableStateOf(false) }
    // How far it was open when it began to leave.
    val top = remember { floatArrayOf(1f) }
    // The bubble may come from far away: a hundredth of the way would be a step that one sees.
    LaunchedEffect(Unit) { open.animateTo(1f, if (motion.full) motion.spring(Springs.Press, 0.001f) else motion.fade()) }
    /** False when the menu is on its way out already: then nothing in it works any more. */
    fun leave(): Boolean {
        if (leaving) return false
        leaving = true
        top[0] = open.value
        scope.launch {
            open.animateTo(0f, motion.fade(120))
            onDismiss()
        }
        return true
    }
    BackHandler { leave() }
    val low = LocalWindowInfo.current.containerDpSize.height < 480.dp
    val title = stringResource(R.string.chat_message_menu)
    Box(
        Modifier.fillMaxSize().drawBehind { drawRect(colors.scrim, alpha = open.value) }
            .pointerInput(Unit) { detectTapGestures { leave() } }
            .semantics { paneTitle = title; dismiss { leave(); true } }
            .safeDrawingPadding().padding(horizontal = 12.dp, vertical = 10.dp),
        Alignment.BottomCenter,
    ) {
        // As wide as in the chat, so the lines do not break anew.
        val wide = if (held.place == Rect.Zero) Modifier.atMost(0.86f) else Modifier.widthIn(max = with(LocalDensity.current) { held.place.width.toDp() })
        val bubble: @Composable (Modifier) -> Unit = { each ->
            var rest by remember { mutableStateOf<Offset?>(null) }
            Box(each.fillMaxWidth(), if (held.message.outgoing) Alignment.BottomEnd else Alignment.BottomStart) {
                BubbleBox(
                    held.message,
                    wide.onGloballyPositioned { rest = it.positionInRoot() }
                        .graphicsLayer {
                            // Travels from its place in the chat to its place above the menu, and back to where the bubble is then.
                            val left = if (motion.full && held.place != Rect.Zero) 1f - open.value else 0f
                            val home = (held.now()?.takeIf { it.width > 0f } ?: held.place).topLeft
                            translationX = (home.x - (rest?.x ?: home.x)) * left
                            translationY = (home.y - (rest?.y ?: home.y)) * left
                            alpha = if (rest == null && motion.full) 0f else if (motion.full) 1f else open.value
                        },
                ) { ink ->
                    Box(Modifier.verticalScroll(rememberScrollState())) { BubbleContent(held.message, held.message.parts.visible(), ink, ui, links = false) }
                }
            }
        }
        val menu: @Composable (Modifier) -> Unit = { each ->
            val shape = AppTheme.shapes.menu
            Column(
                each.graphicsLayer {
                    val p = open.value
                    alpha = p.coerceIn(0f, 1f)
                    if (motion.full) {
                        // Solid from half of the way on, and gone at half of the way back: two texts never lie on each other for long.
                        val most = (top[0] * 2f).coerceIn(0f, 1f)
                        alpha = if (leaving) most * (2f * p / top[0].coerceAtLeast(0.01f) - 1f).coerceIn(0f, 1f) else (p * 2f).coerceIn(0f, 1f)
                        scaleX = 0.94f + 0.06f * p
                        scaleY = 0.94f + 0.06f * p
                        translationY = 16.dp.toPx() * (1f - p)
                    }
                    transformOrigin = TransformOrigin(if (held.message.outgoing) 1f else 0f, 0f)
                }.cardSurface(shape, colors.surface).clip(shape).verticalScroll(rememberScrollState()),
            ) { MenuItems(items.map { item -> item.copy(onClick = { if (leave()) item.onClick() }) }) { } }
        }
        if (low) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.Bottom) { bubble(Modifier.weight(1f).zIndex(1f)); menu(Modifier.width(280.dp)) }
        } else {
            Column(Modifier.widthIn(max = 560.dp).fillMaxWidth(), Arrangement.spacedBy(9.dp)) { bubble(Modifier.weight(1f, fill = false).zIndex(1f)); menu(Modifier.fillMaxWidth()) }
        }
    }
}
