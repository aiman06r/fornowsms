package com.dhananjaytech.messages.look.screen

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.Page
import com.dhananjaytech.messages.design.component.PageHeader
import com.dhananjaytech.messages.design.component.ToastHost
import com.dhananjaytech.messages.design.component.ToastState
import com.dhananjaytech.messages.design.component.cardSurface
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.look.common.lowWindow
import kotlin.math.roundToInt

/**
 * The frame of both look pages: the live result above, a sheet of controls with tabs below. On a low window they stand
 * side by side. While the keyboard is open the preview gets smaller, not hidden.
 */
@Composable
internal fun <T : Enum<T>> LookFrame(
    title: String,
    back: () -> Unit,
    toast: ToastState,
    tabs: List<T>,
    tab: T,
    label: (T) -> Int,
    onTab: (T) -> Unit,
    modifier: Modifier,
    actions: @Composable RowScope.() -> Unit,
    compact: Boolean = false,
    preview: @Composable (Modifier, typing: Boolean) -> Unit,
    controls: @Composable ColumnScope.(T) -> Unit,
) = Page(modifier) {
    val density = LocalDensity.current
    val keyboard = WindowInsets.ime
    val typing by remember(density, keyboard) { derivedStateOf { keyboard.getBottom(density) > 0 } }
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
        PageHeader(title, onBack = back, actions = actions)
        val panel: @Composable (Modifier) -> Unit = { Panel(tabs, tab, label, onTab, it, controls) }
        if (lowWindow()) Row(Modifier.weight(1f).fillMaxWidth().imePadding(), Arrangement.spacedBy(10.dp)) {
            preview(Modifier.weight(1f).fillMaxHeight().padding(start = 12.dp, top = 8.dp, bottom = 10.dp).navigationBarsPadding(), typing)
            panel(Modifier.weight(1f).fillMaxHeight())
        } else Layout(
            {
                Box(contentAlignment = Alignment.TopCenter) { preview(Modifier.widthIn(max = 640.dp).fillMaxSize().padding(start = 12.dp, end = 12.dp, top = 8.dp), typing) }
                Box { panel(Modifier.fillMaxSize()) }
            },
            Modifier.weight(1f).fillMaxWidth().imePadding(),
        ) { (above, below), room ->
            // The preview gives up its height along with the keyboard, not all at once when the first line of it shows.
            val open = (keyboard.getBottom(this) / 200.dp.toPx()).coerceIn(0f, 1f)
            val gap = 10.dp.roundToPx()
            val free = (room.maxHeight - gap).coerceAtLeast(0)
            val high = if (compact) minOf(160.dp.roundToPx(), (free * 0.30f).roundToInt())
                else (free * lerp(0.56f, 0.3f, open)).roundToInt()
            val first = above.measure(Constraints.fixed(room.maxWidth, high))
            val second = below.measure(Constraints.fixed(room.maxWidth, free - high))
            layout(room.maxWidth, room.maxHeight) {
                first.place(0, 0)
                second.place(0, high + gap)
            }
        }
    }
    ToastHost(toast, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 14.dp))
}

@Composable
private fun <T : Enum<T>> Panel(tabs: List<T>, tab: T, label: (T) -> Int, onTab: (T) -> Unit, modifier: Modifier, controls: @Composable ColumnScope.(T) -> Unit) {
    val colors = AppTheme.colors
    Box(modifier.cardSurface(AppTheme.shapes.sheet, colors.surface, colors.line), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
            Strip(tabs, tab, Modifier.padding(top = 6.dp)) { one, place -> PanelTab(label(one), one == tab, place) { onTab(one) } }
            key(tab) {
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                        .padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 20.dp).navigationBarsPadding(),
                    Arrangement.spacedBy(10.dp),
                ) { controls(tab) }
            }
        }
    }
}

/** Things side by side that scroll. The [chosen] one comes to the middle when the row is wider than the screen. */
@Composable
internal fun <T : Any> Strip(all: List<T>, chosen: T?, modifier: Modifier = Modifier, gap: Dp = 0.dp, item: @Composable (T, Modifier) -> Unit) {
    val row = rememberScrollState()
    val places = remember { mutableStateMapOf<T, Rect>() }
    val motion = AppTheme.motion
    val target by remember(chosen) { derivedStateOf { places[chosen]?.let { (it.center.x - row.viewportSize / 2f).roundToInt().coerceIn(0, row.maxValue) } } }
    LaunchedEffect(target) { target?.let { if (motion.full) row.animateScrollTo(it, motion.spring(Springs.Indicator)) else row.scrollTo(it) } }
    Row(modifier.fillMaxWidth().horizontalScroll(row).padding(horizontal = 8.dp).selectableGroup(), Arrangement.spacedBy(gap)) {
        for (one in all) item(one, Modifier.onPlaced { places[one] = it.boundsInParent() })
    }
}

@Composable
private fun PanelTab(@StringRes label: Int, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = AppTheme.colors
    val haptics = AppTheme.haptics
    val line = animateFloatAsState(if (selected) 1f else 0f, AppTheme.motion.spring(Springs.Indicator), label = "underline")
    Box(
        modifier.tap(role = Role.Tab, haptic = false) { if (!selected) haptics.tick(); onClick() }.semantics { this.selected = selected }
            .drawBehind {
                if (line.value <= 0f) return@drawBehind
                val wide = 20.dp.toPx() * line.value
                val high = 3.dp.toPx()
                drawRoundRect(colors.accent, Offset((size.width - wide) / 2, size.height - 6.dp.toPx()), Size(wide, high), CornerRadius(high))
            }
            .widthIn(min = 48.dp).heightIn(min = 48.dp).padding(horizontal = 12.dp),
        Alignment.Center,
    ) {
        AppText(stringResource(label), style = if (selected) AppTheme.type.tabSelected else AppTheme.type.tab, color = if (selected) colors.ink else colors.inkSoft, maxLines = 1)
    }
}
