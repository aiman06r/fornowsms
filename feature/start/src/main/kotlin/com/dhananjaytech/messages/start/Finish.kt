package com.dhananjaytech.messages.start

import android.Manifest
import android.content.Context
import android.content.Intent
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.GroupTitle
import com.dhananjaytech.messages.design.component.RadioRow
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.SolidTile
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.AppPermission
import com.dhananjaytech.messages.model.settings.AppLanguage

/** Language, "From SMS Organizer", how to turn off RCS, and the backup that was chosen on the last step. */
@Composable
internal fun StartSheets(graph: AppGraph, sheet: String?, language: AppLanguage?, state: StartState, onClose: () -> Unit) {
    val colors = AppTheme.colors
    when (sheet) {
        SheetLanguage -> AppSheet(onClose, title = stringResource(DesignR.string.common_language)) { closer ->
            AppCard {
                RadioRow(stringResource(R.string.start_language_phone), language == null, {
                    state.pickLanguage(null)
                    closer.close { }
                })
                Languages.forEach { (choice, name) ->
                    RadioRow(stringResource(name), language == choice, {
                        state.pickLanguage(choice)
                        closer.close { }
                    }, divider = true)
                }
            }
        }
        SheetOrganizer -> AppSheet(onClose, title = stringResource(R.string.start_organizer_title)) { closer ->
            GroupTitle(stringResource(DesignR.string.common_already_here))
            AppCard {
                listOf(DesignR.string.common_moves_sms, DesignR.string.common_moves_categories, DesignR.string.common_moves_facts).forEachIndexed { index, line ->
                    SettingRow(stringResource(line), leading = { SolidTile(LineIcons.Check.ref, color = colors.moneyIn) }, divider = index > 0)
                }
            }
            GroupTitle(stringResource(DesignR.string.common_moves_not))
            AppCard {
                SettingRow(stringResource(DesignR.string.common_moves_not_own), leading = { SolidTile(LineIcons.Close.ref, color = colors.inkSoft) })
            }
            GroupTitle(stringResource(DesignR.string.common_moves_drive_question))
            AppCard {
                Row(Modifier.padding(14.dp), Arrangement.spacedBy(12.dp)) {
                    SolidTile(LineIcons.Cloud.ref, color = colors.warn)
                    AppText(stringResource(R.string.start_drive_text), Modifier.weight(1f), style = AppTheme.type.body)
                }
            }
            AppButton(stringResource(R.string.start_ok), { closer.close { } }, Modifier.fillMaxWidth().padding(top = 16.dp))
        }
        SheetRcs -> AppSheet(onClose, title = stringResource(R.string.start_rcs_title)) { closer ->
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
                NumberedSteps(stringArrayResource(R.array.start_rcs_steps).asList())
                AppText(stringResource(R.string.start_rcs_text), style = AppTheme.type.bubble)
                AppButton(stringResource(R.string.start_ok), { closer.close { } }, Modifier.fillMaxWidth())
            }
        }
        SheetRestore -> RestoreSheet(graph, state, onClose)
    }
}

/**
 * Android's file window, opened in Documents > Messages, where the app keeps its backups. After the app was installed
 * again it cannot list the old files there itself, so the user picks one.
 */
internal class BackupFile : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent = super.createIntent(context, input)
        .putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Documents/Messages"))
}

/** Shows Android's own dialogs and settings screens for the steps, and tells [state] when the user is back. */
@Composable
internal fun SystemRequests(state: StartState, maker: Maker) {
    val context = LocalContext.current
    val intents = remember(context, maker) { StartIntents(context, maker) }
    val role = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { state.roleAnswered() }
    val page = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { state.answered() }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { state.answered() }
    val backup = rememberLauncherForActivityResult(remember { BackupFile() }) { state.backupPicked(it?.toString()) }
    LaunchedEffect(state) {
        for (effect in state.effects) {
            when (effect) {
                StartEffect.AskRole -> if (runCatching { role.launch(intents.role()) }.isFailure) state.roleAnswered()
                is StartEffect.AskPermission -> permission.launch(
                    if (effect.permission == AppPermission.NOTIFICATIONS) "android.permission.POST_NOTIFICATIONS" else Manifest.permission.READ_CONTACTS,
                )
                is StartEffect.Open -> if (intents.page(effect.page).none { runCatching { page.launch(it) }.isSuccess }) state.unavailable()
                // Any file: a backup has its own ending, which Android's file window does not know.
                StartEffect.PickBackup -> runCatching { backup.launch(arrayOf("*/*")) }
            }
        }
    }
}
