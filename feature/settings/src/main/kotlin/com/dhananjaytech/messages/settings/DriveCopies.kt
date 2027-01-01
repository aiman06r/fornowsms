package com.dhananjaytech.messages.settings

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppDialog
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.component.EmptyState
import com.dhananjaytech.messages.design.component.RoundButton
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.rowDivider
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.phone.SafeWrites
import com.dhananjaytech.messages.design.text.Times
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.BackupError
import com.dhananjaytech.messages.model.BackupRepository
import com.dhananjaytech.messages.model.DriveCopy

/** The backups of every phone in the user's Drive: a tap restores one, the bin deletes it after a question. */
@Composable
internal fun DriveCopies(backup: BackupRepository, writes: SafeWrites, times: Times, now: Long, onPick: (DriveCopy) -> Unit, onSignIn: () -> Unit) {
    var copies by remember { mutableStateOf<List<DriveCopy>?>(null) }
    var gone by remember { mutableStateOf(emptySet<String>()) }
    var problem by remember { mutableStateOf<BackupError?>(null) }
    /** The backups that the question is about. */
    var asking by remember { mutableStateOf<List<DriveCopy>>(emptyList()) }
    var round by remember { mutableIntStateOf(0) }
    LaunchedEffect(round) {
        problem = null
        copies = backup.driveCopies()
        if (copies == null) problem = backup.state.value.error ?: BackupError.OTHER
    }
    val left = copies?.filter { it.id !in gone }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        problem?.let { error ->
            AppText(stringResource(error.words()), Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Assertive }, color = AppTheme.colors.error)
            if (error == BackupError.SIGN_IN_NEEDED) AppButton(stringResource(R.string.settings_choose_account), onSignIn, Modifier.fillMaxWidth(), ButtonKind.Soft)
            else if (copies == null) AppButton(stringResource(DesignR.string.common_try_again), { round++ }, Modifier.fillMaxWidth(), ButtonKind.Soft)
        }
        when {
            left == null -> if (problem == null) ProgressPill(stringResource(DesignR.string.common_looking_on_drive), 0, 0)
            left.isEmpty() -> EmptyState(stringResource(DesignR.string.common_no_backup_on_drive), LineIcons.Cloud.ref)
            else -> AppCard {
                copies.orEmpty().forEach { copy ->
                    key(copy.id) { Unfold(copy.id !in gone) { CopyRow(copy, times, now, copy.id != left.first().id, { onPick(copy) }) { asking = listOf(copy) } } }
                }
            }
        }
        if (left != null && left.size > 1) AppButton(stringResource(R.string.settings_drive_delete_all), { asking = left }, Modifier.fillMaxWidth(), ButtonKind.Quiet)
    }
    if (asking.isNotEmpty()) {
        val chosen = asking
        AppDialog(
            stringResource(if (chosen.size == 1) R.string.settings_delete_backup else R.string.settings_drive_delete_all), { asking = emptyList() }, stringResource(DesignR.string.common_delete),
            {
                asking = emptyList()
                writes.write {
                    val ids = chosen.map { it.id }.toSet()
                    if (backup.deleteDriveCopies(ids)) { gone = gone + ids; problem = null }
                    else problem = backup.state.value.error ?: BackupError.OTHER
                }
            },
            // Other phones of the user can have their backups there too.
            text = if (chosen.size == 1) "${chosen[0].device}, ${times.nearTime(chosen[0].madeAt, now)}" else chosen.map { it.device }.distinct().joinToString(),
            cancel = stringResource(DesignR.string.common_cancel), danger = true,
        )
    }
}

@Composable
private fun CopyRow(copy: DriveCopy, times: Times, now: Long, divider: Boolean, onPick: () -> Unit, onDelete: () -> Unit) {
    val size = Formatter.formatShortFileSize(LocalContext.current, copy.sizeBytes)
    val name = copy.device.ifEmpty { stringResource(R.string.settings_fact_phone) }
    val locked = if (copy.locked) stringResource(DesignR.string.common_backup_has_password) else null
    Row(
        Modifier.fillMaxWidth().rowDivider(divider, 14.dp).tap(stringResource(DesignR.string.common_restore), onClick = onPick)
            .semantics { if (locked != null) stateDescription = locked }
            .heightIn(min = 52.dp).padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            AppText(name, style = AppTheme.type.bodyMedium)
            AppText("${times.nearTime(copy.madeAt, now)}, $size", style = AppTheme.type.value, color = AppTheme.colors.inkSoft)
        }
        if (copy.locked) AppIcon(LineIcons.Lock, size = 18.dp, tint = AppTheme.colors.inkSoft)
        RoundButton(LineIcons.Trash, stringResource(R.string.settings_delete_named, "$name, ${times.nearTime(copy.madeAt, now)}"), onDelete, filled = false)
    }
}
