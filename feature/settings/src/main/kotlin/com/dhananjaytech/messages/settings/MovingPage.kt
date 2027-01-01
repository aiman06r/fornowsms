package com.dhananjaytech.messages.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppDialog
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.component.GroupTitle
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.TileIcon
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.IndexPhase
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** The last day of SMS Organizer. */
private val LAST_DAY = LocalDate.of(2027, 1, 17)

/** 0 on the last day; null when the other app is closed and there is nothing left to move from it. */
internal fun daysLeftToMove(clock: AppClock): Int? {
    val today = Instant.ofEpochMilli(clock.now()).atZone(ZoneId.of(clock.zone)).toLocalDate()
    return ChronoUnit.DAYS.between(today, LAST_DAY).toInt().takeIf { it >= 0 }
}

@Composable
internal fun Int.asDaysLeft(): String = if (this == 0) stringResource(DesignR.string.common_last_day) else pluralStringResource(DesignR.plurals.common_days_left, this, this)

/** Reads everything again only after a question: it takes minutes on a full phone. */
@Composable
internal fun ReadAgainQuestion(onDismiss: () -> Unit, onYes: () -> Unit) = AppDialog(
    stringResource(R.string.settings_read_again_ask), onDismiss, stringResource(R.string.settings_read_again_yes), onYes,
    text = stringResource(R.string.settings_read_again_what), cancel = stringResource(DesignR.string.common_cancel),
)

@Composable
internal fun MovingPage(graph: AppGraph, back: () -> Unit, openBackup: () -> Unit, modifier: Modifier = Modifier, extra: PaddingValues = PaddingValues()) {
    val page = rememberPageState(graph)
    val index by graph.system.index.collectAsStateWithLifecycle()
    val system by graph.system.state.collectAsStateWithLifecycle()
    val askDefault = rememberDefaultAppRequest(graph)
    val open = daysLeftToMove(graph.clock) != null
    var asking by remember { mutableStateOf(false) }

    SettingsPage(stringResource(if (open) R.string.settings_moving else R.string.settings_import_after), back, modifier, page.toast, extra) {
        if (!system.isDefaultSmsApp) AppCard { LinkRow(LineIcons.Alert.ref, stringResource(DesignR.string.common_set_default_app), askDefault, color = TileTint.Red, first = true) }
        Column {
            GroupTitle(stringResource(DesignR.string.common_already_here))
            AppCard {
                listOf(DesignR.string.common_moves_sms, DesignR.string.common_moves_categories, DesignR.string.common_moves_facts).forEachIndexed { i, text ->
                    SettingRow(stringResource(text), leading = { RowTile(LineIcons.Check.ref, TileTint.Green) }, divider = i > 0)
                }
            }
            GroupTitle(stringResource(DesignR.string.common_moves_not))
            AppCard { SettingRow(stringResource(DesignR.string.common_moves_not_own), leading = { RowTile(LineIcons.Close.ref, TileTint.Grey) }) }
            if (open) GroupTitle(stringResource(DesignR.string.common_moves_drive_question))
            if (open) AppCard {
                Row(Modifier.fillMaxWidth().padding(14.dp), Arrangement.spacedBy(12.dp), Alignment.Top) {
                    RowTile(LineIcons.Cloud.ref, TileTint.Orange)
                    AppText(stringResource(R.string.settings_moving_drive_how), Modifier.weight(1f))
                }
            }
        }
        if (index.phase == IndexPhase.IDLE) {
            AppButton(stringResource(R.string.settings_read_again), { asking = true }, Modifier.fillMaxWidth(), ButtonKind.Soft, LineIcons.Reset)
        } else {
            ProgressPill(stringResource(R.string.settings_reading), index.done, index.total)
        }
        AppCard { LinkRow(TileIcon.BackupFileImport.ref, stringResource(R.string.settings_import_messages), openBackup, first = true) }
    }
    if (asking) ReadAgainQuestion({ asking = false }) { asking = false; page.finish { graph.system.rebuildIndex() } }
}
