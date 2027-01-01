package com.dhananjaytech.messages.plan.common

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.provider.Telephony
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppDialog
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppPermission
import com.dhananjaytech.messages.model.SystemRepository
import com.dhananjaytech.messages.model.SystemState
import com.dhananjaytech.messages.plan.R
import kotlinx.coroutines.launch

/** What stops this page from working, the most important first. */
internal enum class Missing { DEFAULT_APP, SMS, NOTIFICATIONS }

/** [alerts] = the page also needs to ring, not only to read. */
internal fun SystemState.missing(alerts: Boolean): Missing? = when {
    !isDefaultSmsApp -> Missing.DEFAULT_APP
    AppPermission.SMS !in granted -> Missing.SMS
    alerts && AppPermission.NOTIFICATIONS !in granted -> Missing.NOTIFICATIONS
    else -> null
}

private fun Missing.title() = when (this) {
    Missing.DEFAULT_APP -> DesignR.string.common_not_default_app
    Missing.SMS -> R.string.plan_no_sms
    Missing.NOTIFICATIONS -> R.string.plan_no_notifications
}

private fun Missing.action() = when (this) {
    Missing.DEFAULT_APP -> R.string.plan_set_default
    else -> DesignR.string.common_allow
}

/** True once: when the user saves the first reminder with a time and the phone does not let the app ring at the minute. */
internal fun Context.shouldAskForAlarms(system: SystemState): Boolean =
    Build.VERSION.SDK_INT >= 31 && AppPermission.EXACT_ALARMS !in system.granted && !asked().getBoolean(ALARMS, false)

private fun Context.asked() = getSharedPreferences("plan_asked", Context.MODE_PRIVATE)
private const val ALARMS = "alarms"

/** The reminder is saved already. Without the permission it still rings, only less exactly. */
@Composable
internal fun AskForAlarms(system: SystemRepository, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var opened by remember { mutableStateOf(false) }
    val page = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        scope.launch { attempt { system.refresh() }; onDone() }
    }
    LaunchedEffect(Unit) { context.asked().edit { putBoolean(ALARMS, true) } }
    if (!opened) AppDialog(
        stringResource(R.string.plan_ask_alarms), onDone, stringResource(DesignR.string.common_allow),
        {
            opened = true
            if (Build.VERSION.SDK_INT < 31 || runCatching { page.launch(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, context.packageUri())) }.isFailure) onDone()
        },
        cancel = stringResource(DesignR.string.common_not_now),
    )
}

/** One card that names the problem and repairs it in one tap. */
@Composable
internal fun AccessCard(missing: Missing, system: SystemRepository, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val refresh: () -> Unit = { scope.launch { attempt { system.refresh() } } }
    val screen = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
        // Refused for good: Android shows no question any more, so open the page where it can be changed.
        if (answers.isNotEmpty() && answers.values.none { it }) runCatching { screen.launch(context.appPage()) }
        refresh()
    }
    val repair: () -> Unit = {
        runCatching {
            when (missing) {
                Missing.DEFAULT_APP -> screen.launch(context.defaultAppRequest())
                Missing.SMS -> permissions.launch(arrayOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS, Manifest.permission.SEND_SMS))
                Missing.NOTIFICATIONS ->
                    if (Build.VERSION.SDK_INT >= 33) permissions.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                    else screen.launch(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            }
        }.onFailure { runCatching { screen.launch(context.appPage()) } }
    }
    AppCard(modifier) {
        val warn = AppTheme.colors.warn
        val title: @Composable (Modifier) -> Unit = { each ->
            Row(each, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                AppIcon(LineIcons.Alert, size = 22.dp, tint = warn)
                AppText(stringResource(missing.title()), style = AppTheme.type.cardTitle)
            }
        }
        val button: @Composable (Modifier) -> Unit = { each -> AppButton(stringResource(missing.action()), repair, each, ButtonKind.Soft) }
        if (AppTheme.bigText) {
            Column(Modifier.fillMaxWidth().padding(14.dp), Arrangement.spacedBy(10.dp)) { title(Modifier); button(Modifier.fillMaxWidth()) }
        } else {
            Row(Modifier.fillMaxWidth().padding(14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { title(Modifier.weight(1f)); button(Modifier) }
        }
    }
}

private fun Context.packageUri(): Uri = Uri.fromParts("package", packageName, null)
private fun Context.appPage() = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri())

private fun Context.defaultAppRequest(): Intent {
    if (Build.VERSION.SDK_INT >= 29) {
        val roles = getSystemService(RoleManager::class.java)
        if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_SMS)) return roles.createRequestRoleIntent(RoleManager.ROLE_SMS)
    }
    @Suppress("DEPRECATION")
    return Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT).putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, packageName)
}
