package com.dhananjaytech.messages.look.screen

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppDialog
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.ToastState
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.TileIcon
import com.dhananjaytech.messages.design.phone.SafeWrites
import com.dhananjaytech.messages.design.phone.rememberOwnerCheck
import com.dhananjaytech.messages.design.phone.rememberSettingsImport
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.look.R
import com.dhananjaytech.messages.look.common.GroupHead
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.BackupError
import com.dhananjaytech.messages.model.SettingsImport
import com.dhananjaytech.messages.model.settings.LockScope
import kotlinx.coroutines.launch

/**
 * While any lock is on, the phone asks for its owner before [then]: all settings hold the locks too, so nobody may get
 * round them with an open phone in the hand. Without a screen lock there is nothing to ask for, as on the page of the locks.
 */
@Composable
private fun rememberOwnerGate(graph: AppGraph): (then: () -> Unit) -> Unit {
    val check = rememberOwnerCheck()
    val title = stringResource(DesignR.string.common_confirm_it_is_you)
    return { then ->
        if (graph.settings.settings.value.lock.scope == LockScope.OFF || !check.ready) then()
        else check.ask(title) { passed -> if (passed) then() }
    }
}

/** Every setting as a file, back from a file, and back to the start. Each of them only for the owner of the phone. */
@Composable
internal fun AllSettings(graph: AppGraph, writes: SafeWrites, toast: ToastState, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val owner = rememberOwnerGate(graph)
    var asking by rememberSaveable { mutableStateOf(false) }
    val undo = stringResource(DesignR.string.common_undo)
    val saved = stringResource(R.string.look_all_saved)
    val notSaved = stringResource(R.string.look_all_not_saved)
    val loaded = stringResource(DesignR.string.common_settings_imported)
    val wrong = stringResource(R.string.look_all_wrong)
    val done = stringResource(R.string.look_reset_done)
    val full = stringResource(DesignR.string.design_phone_full)
    // The file can come from another phone, and only the backup leaves out what belongs to that phone, such as its SIMs.
    val backup = graph.backup

    // The settings that an undo takes away can hold a lock.
    fun undoTo(old: String) = owner { writes.write { graph.settings.import(old) } }

    val export = rememberLauncherForActivityResult(CreateDocument("application/json")) { uri: Uri? ->
        if (uri != null) scope.launch {
            backup.exportSettings(uri.toString())
            toast.show(if (backup.state.value.jobError == null) saved else notSaved)
        }
    }
    val importLabel = stringResource(R.string.look_all_import)
    val onFile = rememberSettingsImport(backup, importLabel) { read ->
        writes.write {
            val old = graph.settings.export()
            when (read()) {
                SettingsImport.IMPORTED -> toast.show(loaded, undo) { undoTo(old) }
                SettingsImport.FAILED -> toast.show(if (backup.state.value.jobError == BackupError.NO_SPACE) full else wrong)
                SettingsImport.CONFIRM_LOCK -> Unit
            }
        }
    }
    val import = rememberLauncherForActivityResult(OpenDocument(), onResult = onFile)
    GroupHead(stringResource(R.string.look_all_title), modifier = modifier)
    AppCard {
        SettingRow(stringResource(R.string.look_all_export), leading = { RowIcon(TileIcon.BackupFileExport.ref) }, onClick = { owner { export.launch("messages-settings.json") } })
        SettingRow(
            importLabel, leading = { RowIcon(TileIcon.BackupFileImport.ref) }, divider = true,
            onClick = { owner { import.launch(arrayOf("application/json", "text/*", "application/octet-stream")) } },
        )
        SettingRow(
            stringResource(R.string.look_all_reset), leading = { RowIcon(LineIcons.Reset.ref, AppTheme.colors.error) }, divider = true, danger = true, arrow = false,
            onClick = { asking = true },
        )
    }
    if (asking) AppDialog(
        stringResource(R.string.look_all_reset_title), { asking = false }, stringResource(DesignR.string.common_reset),
        {
            asking = false
            owner {
                writes.write {
                    val old = graph.settings.export()
                    graph.settings.reset()
                    toast.show(done, undo) { undoTo(old) }
                }
            }
        },
        cancel = stringResource(DesignR.string.common_cancel), danger = true,
    )
}
