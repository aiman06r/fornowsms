package com.dhananjaytech.messages.design.phone

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.dhananjaytech.messages.design.R
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppDialog
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.BackupRepository
import com.dhananjaytech.messages.model.SettingsImport

/** Both settings pickers use the same warning. Finish the first read before waiting for the user. */
@Composable
fun rememberSettingsImport(backup: BackupRepository, title: String, start: (read: suspend () -> SettingsImport) -> Unit): (Uri?) -> Unit {
    val check = rememberOwnerCheck()
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    fun read(uri: String, allowLock: Boolean) = start {
        backup.importSettings(uri, allowLock).also { if (it == SettingsImport.CONFIRM_LOCK) pending = uri }
    }
    pending?.let { uri ->
        AppDialog(
            title, { pending = null }, stringResource(R.string.common_restore),
            { pending = null; read(uri, allowLock = true) }, cancel = stringResource(R.string.common_cancel),
        ) { NoScreenLock() }
    }
    return { uri -> if (uri != null) read(uri.toString(), allowLock = check.ready) }
}

/** Before locks come to a phone that cannot ask for its owner: every lock of the app then opens at a tap. Nothing on a phone with a screen lock. */
@Composable
fun NoScreenLock(modifier: Modifier = Modifier) {
    val check = rememberOwnerCheck()
    val context = LocalContext.current
    var ready by remember(check) { mutableStateOf(check.ready) }
    // Back from Android's settings, where the user may have set one.
    LifecycleResumeEffect(check) {
        ready = check.ready
        onPauseOrDispose { }
    }
    if (ready) return
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        AppText(stringResource(R.string.common_locks_need_screen_lock), style = AppTheme.type.bubble, color = AppTheme.colors.error)
        AppButton(
            stringResource(R.string.common_open_settings),
            { try { context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) } catch (_: ActivityNotFoundException) { } },
            Modifier.fillMaxWidth(), ButtonKind.Soft,
        )
    }
}
