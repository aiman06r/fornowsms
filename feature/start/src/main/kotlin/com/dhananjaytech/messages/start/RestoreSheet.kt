package com.dhananjaytech.messages.start

import android.icu.text.NumberFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.AppTextField
import com.dhananjaytech.messages.design.component.AppToggle
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.text.rememberTimes
import com.dhananjaytech.messages.design.phone.NoScreenLock
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.BackupError
import java.util.Locale
import com.dhananjaytech.messages.design.R as DesignR

/** Numbers grouped as the rest of the app writes them, 1,23,456, whatever the phone's language is. */
internal fun countFormat(): NumberFormat = NumberFormat.getIntegerInstance(Locale.forLanguageTag("en-IN"))

/**
 * "Restore a backup" on the last step: where the backups are, or the list from Google Drive, then what the chosen one holds, its password if it
 * has one, the switch for the look and settings, and "Restore".
 * The backup engine checks the file and writes the messages; this sheet only asks. While the messages are written
 * the sheet is closed and the step shows the count.
 */
@Composable
internal fun RestoreSheet(graph: AppGraph, state: StartState, onClosed: () -> Unit) {
    val colors = AppTheme.colors
    val haptics = AppTheme.haptics
    // The sheet keeps what it shows while it leaves, also when the restore has begun by then.
    var shown by remember { mutableStateOf<Restore?>(null) }
    state.restore?.takeIf { it != Restore.Running }?.let { shown = it }
    val stage = shown
    if (stage == null) {
        // Nothing to show, for example after the app was closed and opened again.
        LaunchedEffect(Unit) { onClosed() }
        return
    }
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val times = rememberTimes(graph.clock, settings.language.use24Hour)
    val format = remember { countFormat() }
    var restores by remember { mutableStateOf(false) }
    var withSettings by rememberSaveable { mutableStateOf(true) }
    AppSheet(
        onDismiss = {
            // Closed without "Restore": the checked file is given up.
            if (!restores) state.closeRestore()
            onClosed()
        },
        title = stringResource(DesignR.string.common_restore_a_backup),
    ) { closer ->
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp)) {
            val other: @Composable (main: Boolean, drive: Boolean) -> Unit = { main, drive ->
                val text = stringResource(R.string.start_restore_other)
                val pick = if (drive) state::pickFromDrive else ({ closer.close { state.pickBackup() } })
                AppButton(text, pick, Modifier.fillMaxWidth(), if (main) ButtonKind.Primary else ButtonKind.Quiet)
            }
            val drive: @Composable () -> Unit = {
                if (graph.backup.isDriveSetUp) AppButton(stringResource(DesignR.string.common_google_drive), state::pickFromDrive, Modifier.fillMaxWidth(), ButtonKind.Soft)
            }
            when (stage) {
                Restore.Choose -> {
                    // After the app was installed again Android does not show it the old files: the user picks one.
                    AppText(stringResource(R.string.start_restore_where), style = AppTheme.type.bubble)
                    AppButton(stringResource(DesignR.string.common_choose_a_file), state::pickBackup, Modifier.fillMaxWidth())
                    drive()
                }
                Restore.Checking -> Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                    val running = graph.backup.state.collectAsStateWithLifecycle().value.running
                    AppText(stringResource(DesignR.string.common_reading_the_file), Modifier.weight(1f), style = AppTheme.type.bubble, color = colors.inkSoft)
                    if (running != null && running.total > 0) AppText(stringResource(DesignR.string.common_percent, running.done * 100 / running.total), style = AppTheme.type.bubble, color = colors.inkSoft)
                }
                is Restore.Copies -> {
                    val copies = stage.list
                    if (copies.isNullOrEmpty()) AppText(
                        stringResource(if (copies == null) DesignR.string.common_looking_on_drive else DesignR.string.common_no_backup_on_drive),
                        style = AppTheme.type.bubble, color = colors.inkSoft,
                    ) else AppCard {
                        copies.forEachIndexed { i, copy ->
                            val made = times.day(copy.madeAt, graph.clock.now())
                            SettingRow(copy.device.ifEmpty { made }, value = made.takeIf { copy.device.isNotEmpty() }, divider = i > 0, onClick = { state.copyPicked(copy) })
                        }
                    }
                    if (copies != null) other(copies.isEmpty(), false)
                }
                is Restore.Ready -> {
                    val file = stage.preview
                    AppText(
                        stringResource(R.string.start_restore_found, format.format(file.messages), file.device, times.day(file.createdAt, graph.clock.now())),
                        style = AppTheme.type.bodyStrong,
                    )
                    AppText(
                        if (file.new > 0) stringResource(R.string.start_restore_new, format.format(file.new)) else stringResource(R.string.start_restore_none_new),
                        style = AppTheme.type.bubble, color = colors.inkSoft,
                    )
                    if (file.incompletePictures > 0) AppText(stringResource(R.string.start_restore_incomplete), style = AppTheme.type.bubble, color = colors.error)
                    // Not `ToggleRow`: that one is set in by 14 dp, and here the words must start where the lines above do.
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(withSettings, role = Role.Switch) {
                            haptics.tick()
                            withSettings = it
                        },
                        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                    ) {
                        AppText(stringResource(DesignR.string.common_also_restore_my_look_and_settings), Modifier.weight(1f), style = AppTheme.type.bubble)
                        AppToggle(withSettings, null)
                    }
                    if (file.hasLock && withSettings) NoScreenLock()
                    AppButton(
                        stringResource(DesignR.string.common_restore),
                        {
                            restores = true
                            closer.close { state.startRestore(withSettings) }
                        },
                        Modifier.fillMaxWidth(), enabled = file.brings(withSettings),
                    )
                    other(false, state.fromDrive)
                }
                is Restore.Locked -> {
                    var typed by rememberSaveable { mutableStateOf("") }
                    fun open() {
                        if (typed.isNotEmpty()) state.unlockBackup(typed)
                    }
                    AppText(stringResource(if (stage.wrong) R.string.start_restore_wrong else DesignR.string.common_backup_has_password), style = AppTheme.type.bubble)
                    AppTextField(
                        typed, { typed = it }, hint = stringResource(DesignR.string.common_password_or_recovery_key), modifier = Modifier.fillMaxWidth(),
                        error = stage.wrong,
                        keyboard = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                        actions = KeyboardActions(onDone = { open() }),
                        transformation = PasswordVisualTransformation(),
                    )
                    AppButton(stringResource(DesignR.string.common_unlock_file), ::open, Modifier.fillMaxWidth(), enabled = typed.isNotEmpty())
                    other(false, state.fromDrive)
                }
                is Restore.Failed -> {
                    AppText(
                        stringResource(
                            when (stage.error) {
                                BackupError.BAD_FILE -> R.string.start_restore_bad
                                BackupError.NEWER_FILE -> R.string.start_restore_newer
                                BackupError.NO_SPACE -> DesignR.string.design_phone_full
                                BackupError.SIGN_IN_NEEDED -> DesignR.string.common_sign_in_to_drive_again
                                BackupError.NO_NETWORK ->
                                    if (stage.loading && settings.backup.wifiOnly) DesignR.string.common_no_wifi_connection else DesignR.string.common_no_internet_connection
                                else -> R.string.start_restore_failed
                            },
                        ),
                        style = AppTheme.type.bubble,
                    )
                    other(true, false)
                    drive()
                }
                Restore.Running -> Unit
            }
        }
    }
}
