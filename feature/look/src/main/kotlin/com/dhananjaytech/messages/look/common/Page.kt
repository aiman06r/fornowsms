package com.dhananjaytech.messages.look.common

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.Page
import com.dhananjaytech.messages.design.component.PageHeader
import com.dhananjaytech.messages.design.component.TextAction
import com.dhananjaytech.messages.design.component.ToastHost
import com.dhananjaytech.messages.design.component.ToastState
import com.dhananjaytech.messages.design.theme.AppTheme

/** Room on the left and right of every card of this module. */
internal val Edge = 12.dp

/**
 * A page of settings that scrolls. [pinned] stays above the list, for a live preview; on a low window (landscape, split
 * screen) it sits beside the list instead.
 */
@Composable
internal fun SettingsPage(
    title: String,
    back: () -> Unit,
    toast: ToastState,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
    pinned: (@Composable () -> Unit)? = null,
    scroll: ScrollState = rememberScrollState(),
    /** Stays between [pinned] and the list, as wide as the page. */
    jump: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) = Page(modifier) {
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
        PageHeader(title, onBack = back, actions = actions)
        val list: @Composable (Modifier) -> Unit = { place ->
            Column(place, horizontalAlignment = Alignment.CenterHorizontally) {
                jump?.invoke()
                Column(
                    Modifier.widthIn(max = 640.dp).fillMaxWidth().imePadding().verticalScroll(scroll)
                        .padding(start = Edge, end = Edge, top = 2.dp, bottom = 24.dp).navigationBarsPadding(),
                    content = content,
                )
            }
        }
        when {
            pinned == null -> list(Modifier.weight(1f).fillMaxWidth())
            lowWindow() -> Row(Modifier.weight(1f).fillMaxWidth()) {
                Box(Modifier.weight(0.42f).padding(top = 6.dp), Alignment.TopCenter) { pinned() }
                list(Modifier.weight(0.58f))
            }
            else -> {
                Box(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 14.dp), Alignment.Center) { pinned() }
                list(Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
    ToastHost(toast, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 14.dp))
}

/** A card with a small title and controls under it. */
@Composable
internal fun ControlCard(title: String?, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    AppCard(modifier.padding(bottom = 10.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(10.dp)) {
            if (title != null) Row(verticalAlignment = Alignment.CenterVertically) {
                AppText(title, Modifier.weight(1f).padding(start = 2.dp).semantics { heading() }, AppTheme.type.label)
                action?.invoke()
            }
            content()
        }
    }
}

/** The heading of a group of settings, with Reset when something in the group was changed. */
@Composable
internal fun GroupHead(title: String, reset: String? = null, modifier: Modifier = Modifier, onReset: () -> Unit = {}) {
    Row(modifier.fillMaxWidth().heightIn(min = 44.dp).padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        AppText(title, Modifier.weight(1f).semantics { heading() }, AppTheme.type.label)
        if (reset != null) TextAction(reset, onReset, style = AppTheme.type.label)
    }
}

@Composable
internal fun Gap(height: Int = 10) = Spacer(Modifier.padding(top = height.dp))
