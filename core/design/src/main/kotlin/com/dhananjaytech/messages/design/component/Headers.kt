package com.dhananjaytech.messages.design.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.ConfettiBurst
import com.dhananjaytech.messages.design.motion.PulseRing
import com.dhananjaytech.messages.design.motion.celebrate
import com.dhananjaytech.messages.design.theme.AppTheme

/** The top of a page: a title, and round buttons or a [SimSwitch] in [actions]. With [onBack] it is a detail page. */
@Composable
fun PageHeader(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    backLabel: String = stringResource(R.string.common_back),
    closes: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val type = AppTheme.type
    Row(
        modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 4.dp),
        Arrangement.spacedBy(8.dp),
        Alignment.CenterVertically,
    ) {
        if (onBack != null) RoundButton(if (closes) LineIcons.Close else LineIcons.Back, backLabel, onBack)
        AppText(
            title, Modifier.weight(1f).semantics { heading() },
            (if (onBack != null) type.detailTitle else type.pageTitle).capped(1.3f), maxLines = if (AppTheme.bigText) 2 else 1,
        )
        actions()
    }
}

/**
 * Nothing here yet. Change [celebration] when the user has just cleared the list, and the tile jumps with a burst
 * of confetti; the first value plays nothing.
 */
@Composable
fun EmptyState(
    title: String,
    icon: IconRef,
    modifier: Modifier = Modifier,
    color: Color = AppTheme.colors.accentTone,
    action: String? = null,
    onAction: () -> Unit = {},
    celebration: Int = 0,
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 48.dp),
        Arrangement.spacedBy(16.dp),
        Alignment.CenterHorizontally,
    ) {
        Box(contentAlignment = Alignment.Center) {
            PulseRing(celebration, Modifier.matchParentSize(), color, delayMillis = 90)
            IconTile(icon, Modifier.celebrate(celebration), color, 56.dp)
            ConfettiBurst(celebration, Modifier.matchParentSize(), delayMillis = 90)
        }
        AppText(title, style = AppTheme.type.bodyStrong, color = AppTheme.colors.inkSoft, align = TextAlign.Center)
        if (action != null) AppButton(action, onAction, kind = ButtonKind.Soft)
    }
}
