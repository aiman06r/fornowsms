package com.dhananjaytech.messages.look.preview

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.glass.BarItem
import com.dhananjaytech.messages.design.glass.BottomDock
import com.dhananjaytech.messages.design.glass.DockButton
import com.dhananjaytech.messages.design.glass.GlassBackdrop
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.BottomTab
import com.dhananjaytech.messages.model.settings.Side

/** Dp of a real phone that fit into the small one. */
private const val PhoneWidth = 372f

/** A small phone in the user's look. Its content is laid out as on a real phone and drawn smaller. */
@Composable
internal fun MiniPhone(spec: DesignSpec, label: String, modifier: Modifier = Modifier, width: Dp = 242.dp, height: Dp = 276.dp, content: @Composable BoxScope.() -> Unit) {
    val density = LocalDensity.current
    val scale = (width.value - 10f) / PhoneWidth
    val small = remember(density.density, scale) { Density(density.density * scale, 1f) }
    Box(
        modifier.size(width, height).phoneFrame()
            .clearAndSetSemantics { contentDescription = label },
    ) {
        CompositionLocalProvider(LocalDensity provides small) {
            AppTheme(spec.copy(textScale = spec.textScale.coerceAtMost(1.4f))) {
                Box(Modifier.fillMaxSize(), content = content)
            }
        }
    }
}

/** The app's own dock with the user's tabs, names, height, glass and button. Its tabs open nothing here. */
@Composable
internal fun MiniDock(settings: AppSettings, backdrop: GlassBackdrop?, modifier: Modifier = Modifier, tab: BottomTab = BottomTab.MESSAGES) {
    val inbox = settings.screens.inbox
    val items = settings.tabs.bottomBar.map { BarItem(it.name, it.icon, stringResource(it.label)) }
    val button = if (inbox.newMessageButton) DockButton(LineIcons.Pencil, "") {} else null
    BottomDock(
        items, settings.tabs.bottomBar.indexOf(tab).coerceAtLeast(0), {}, button, modifier.offset(y = phoneBar()).part(Part.BAR, AppTheme.shapes.pill), backdrop, dock = null,
        labels = settings.screens.bottomBar.labels, buttonAtStart = inbox.buttonSide == Side.START,
    )
}

/** What the dock adds for the navigation bar of the real phone. The small phone has none. */
@Composable
private fun phoneBar(): Dp = with(LocalDensity.current) { WindowInsets.navigationBars.getBottom(this).toDp() - 18.dp }.coerceAtLeast(0.dp)

internal val BottomTab.icon get() = when (this) {
    BottomTab.MESSAGES -> LineIcons.Message
    BottomTab.REMINDERS -> LineIcons.Bell
    BottomTab.MONEY -> LineIcons.Wallet
    BottomTab.SETTINGS -> LineIcons.Gear
}

internal val BottomTab.label: Int get() = when (this) {
    BottomTab.MESSAGES -> DesignR.string.common_messages
    BottomTab.REMINDERS -> DesignR.string.common_reminders
    BottomTab.MONEY -> DesignR.string.common_money
    BottomTab.SETTINGS -> DesignR.string.common_settings
}
