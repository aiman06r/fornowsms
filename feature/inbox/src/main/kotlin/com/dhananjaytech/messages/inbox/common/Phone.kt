package com.dhananjaytech.messages.inbox.common

import android.Manifest
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.provider.Settings
import android.provider.Telephony
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.dhananjaytech.messages.model.AppGraph
import kotlinx.coroutines.launch

/** Copies [text]. A [secret] code is kept out of the phone's clipboard preview. */
internal fun Context.copy(text: String, secret: Boolean): Boolean = runCatching {
    val clip = ClipData.newPlainText("", text)
    // Before Android 13 only some keyboards know the mark.
    if (secret) clip.description.extras = PersistableBundle().apply {
        putBoolean(if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true)
    }
    checkNotNull(getSystemService(ClipboardManager::class.java)).setPrimaryClip(clip)
}.isSuccess

/** Opens the dialler with the number. The user presses Call. */
internal fun Context.dial(number: String) {
    runCatching { startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** Asks Android to make this the default SMS app. The result comes back through `system.refresh()`. */
@Composable
internal fun rememberDefaultAppRequest(graph: AppGraph): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { scope.launch { graph.system.refresh() } }
    return {
        val intent = if (Build.VERSION.SDK_INT >= 29) {
            context.getSystemService(RoleManager::class.java)?.takeIf { it.isRoleAvailable(RoleManager.ROLE_SMS) }?.createRequestRoleIntent(RoleManager.ROLE_SMS)
        } else {
            @Suppress("DEPRECATION")
            Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT).putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, context.packageName)
        }
        runCatching { launcher.launch(checkNotNull(intent)) }
    }
}

/** Asks for the SMS permission; when Android no longer asks, opens the app's page in the phone's settings. */
@Composable
internal fun rememberSmsPermissionRequest(graph: AppGraph): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.any { !it }) runCatching {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        scope.launch { graph.system.refresh() }
    }
    return { launcher.launch(arrayOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS, Manifest.permission.SEND_SMS)) }
}

/** Runs [work] each time the page comes to the screen. */
@Composable
internal fun WhenShown(work: suspend () -> Unit) {
    val now by rememberUpdatedState(work)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { now() } }
}
