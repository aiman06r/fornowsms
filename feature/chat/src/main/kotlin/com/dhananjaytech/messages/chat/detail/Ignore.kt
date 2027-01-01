package com.dhananjaytech.messages.chat.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.SmallButton
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.intel.Detail

/** What the app made of the SMS and the user may call wrong. A code, an offer and a balance stand in no list of their own. */
private val Detail?.isThing: Boolean
    get() = this is Detail.Transaction || this is Detail.Bill || this is Detail.Trip || this is Detail.Parcel || this is Detail.Event

/** The SMS stands first. A warning, a code and an offer stay above it: they are what the user came for. */
internal fun DetailState.smsFirst(scam: Boolean): Boolean = !scam && (shown.isThing || shown is Detail.Balance)

private fun DetailState.canIgnore(scam: Boolean) = reminder?.byApp == true || entry != null || !scam && shown.isThing

/** "Original SMS", with Ignore beside it. After that "Ignored", with the way back. */
@Composable
internal fun OriginalHead(ui: DetailUi, scam: Boolean) = Row(
    Modifier.fillMaxWidth().padding(start = 16.dp, end = 14.dp, top = 12.dp, bottom = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
) {
    val away = ui.state.ignored
    AppText(stringResource(if (away) DesignR.string.common_ignored else R.string.chat_original), Modifier.weight(1f).semantics { heading() }, AppTheme.type.label)
    if (away) SmallButton(stringResource(DesignR.string.common_restore), ui.model::bringBack, soft = true)
    else if (ui.state.canIgnore(scam)) SmallButton(stringResource(DesignR.string.common_ignore), ui.model::ignore)
}
