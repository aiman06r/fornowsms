package com.dhananjaytech.messages.chat.common

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.edit
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppDialog
import com.dhananjaytech.messages.model.AppPermission
import com.dhananjaytech.messages.model.SystemRepository
import com.dhananjaytech.messages.model.SystemState
import kotlinx.coroutines.launch

private const val Asked = "alarms"
private fun Context.asked() = getSharedPreferences("chat_asked", Context.MODE_PRIVATE)

/**
 * One question, once: when the first scheduled SMS is there ([waits]) and the phone does not let the app send at the
 * minute. The SMS is kept in any case; without the permission it goes out less exactly.
 */
@Composable
internal fun AskForAlarms(waits: Boolean, state: SystemState, system: SystemRepository) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var asks by rememberSaveable { mutableStateOf(false) }
    var opened by remember { mutableStateOf(false) }
    val needed = waits && Build.VERSION.SDK_INT >= 31 && state.isDefaultSmsApp && AppPermission.EXACT_ALARMS !in state.granted
    LaunchedEffect(needed) {
        if (!needed || context.asked().getBoolean(Asked, false)) return@LaunchedEffect
        context.asked().edit { putBoolean(Asked, true) }
        asks = true
    }
    val page = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        asks = false
        scope.launch { system.refresh() }
    }
    if (asks && !opened) AppDialog(
        stringResource(R.string.chat_ask_alarms), { asks = false }, stringResource(DesignR.string.common_allow),
        {
            opened = true
            val settings = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.fromParts("package", context.packageName, null))
            if (runCatching { page.launch(settings) }.isFailure) asks = false
        },
        cancel = stringResource(DesignR.string.common_not_now),
    )
}
