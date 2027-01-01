package com.dhananjaytech.messages.inbox.select

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.component.ChoiceChip
import com.dhananjaytech.messages.design.component.RoundButton
import com.dhananjaytech.messages.design.component.capped
import com.dhananjaytech.messages.design.component.edgeFade
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.inbox.R
import com.dhananjaytech.messages.model.ConversationId

/** "3 selected", with All or Clear at the end. */
@Composable
internal fun SelectHeader(selection: Selection<ConversationId>, picks: Picks?, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val all = picks?.all.orEmpty()
    val full = all.isNotEmpty() && selection.covers(all)
    SelectHeader(selection, all.size, full, { selection.set(if (full) emptySet() else all) }, onClose, modifier)
}

/** The same for a list that may not be loaded to its end: [all] is how many there are, [onAll] takes or drops them. */
@Composable
internal fun SelectHeader(selection: Selection<*>, all: Int?, full: Boolean, onAll: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val n = selection.size
    Row(modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        RoundButton(LineIcons.Close, stringResource(R.string.inbox_stop_selecting), onClose)
        AppText(
            if (n == 0) stringResource(DesignR.string.common_select) else pluralStringResource(R.plurals.inbox_selected, n, n),
            Modifier.weight(1f).semantics { heading(); liveRegion = LiveRegionMode.Polite }, AppTheme.type.detailTitle.capped(1.3f), maxLines = 1,
        )
        val label = when {
            full -> stringResource(R.string.inbox_clear)
            all == null -> stringResource(R.string.inbox_all_results)
            else -> stringResource(R.string.inbox_all_count, all)
        }
        AppButton(label, onAll, kind = ButtonKind.Soft, height = 36.dp, enabled = all != 0)
    }
}

private fun Pick.label(): Int = when (this) {
    Pick.UNREAD -> DesignR.string.common_unread_messages
    Pick.READ -> R.string.inbox_read
    Pick.CODES -> R.string.inbox_codes
    Pick.OFFERS -> DesignR.string.common_category_offers
    Pick.OLDER -> R.string.inbox_older
}

/** Quick picks: + Unread 11. A second tap takes the same chats out again. */
@Composable
internal fun PickChips(selection: Selection<ConversationId>, picks: Picks?, modifier: Modifier = Modifier) {
    val scroll = rememberScrollState()
    Row(modifier.fillMaxWidth().heightIn(min = 46.dp).edgeFade(scroll).horizontalScroll(scroll).padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        picks?.quick?.forEach { (pick, ids) -> 
            val on = selection.covers(ids)
            ChoiceChip(stringResource(R.string.inbox_pick_chip, stringResource(pick.label()), ids.size), on, { selection.toggle(ids) }, icon = (if (on) LineIcons.Check else LineIcons.Plus).ref, many = true)
        }
    }
}
