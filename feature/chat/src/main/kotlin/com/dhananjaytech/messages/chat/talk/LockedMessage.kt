package com.dhananjaytech.messages.chat.talk

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.chat.text.LocalTimeText
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.ConversationKind
import com.dhananjaytech.messages.model.Message

/** A payment while Money is locked: only that it is there, and when it came. It cannot be held, so nothing can be copied or sent on. */
@Composable
internal fun LockedMessage(message: Message, older: Message?, ui: ChatUi, modifier: Modifier = Modifier) {
    val colors = AppTheme.colors
    val time = LocalTimeText.current
    val spoken = time.nearTime(message.shownAt, ui.today)
    Column(modifier.fillMaxWidth(), horizontalAlignment = if (message.outgoing) Alignment.End else Alignment.Start) {
        if (startsBlock(message, older, ui, time::date)) Separator(message, ui) else Box(Modifier.heightIn(min = 10.dp))
        Row(
            (if (ui.chat.kind == ConversationKind.COMPANY) Modifier.fillMaxWidth() else Modifier).clip(AppTheme.shapes.card).drawBehind { drawRect(colors.track) }
                .tap(label = stringResource(DesignR.string.common_unlock)) { ui.actions.unlockMoney() }.semantics { stateDescription = spoken }
                .heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
        ) {
            AppIcon(LineIcons.Lock, size = 18.dp, tint = colors.inkSoft)
            AppText(stringResource(DesignR.string.common_locked), style = AppTheme.type.bodyStrong, color = colors.inkSoft)
        }
    }
}
