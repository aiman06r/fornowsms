package com.dhananjaytech.messages.telephony.role

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Telephony
import androidx.annotation.RequiresApi
import com.dhananjaytech.messages.design.phone.isDefaultSmsApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Are we the phone's SMS app? Android can change this at any time, so ask again when the app comes back. */
class DefaultApp(private val context: Context) {
    private val state = MutableStateFlow(isDefault())
    val held: StateFlow<Boolean> = state.asStateFlow()

    fun isDefault(): Boolean = context.isDefaultSmsApp()

    /** Its chat features may be on. Android does not tell, so this only says that they can be. */
    fun isGoogleMessages(): Boolean = runCatching { Telephony.Sms.getDefaultSmsPackage(context) }.getOrNull() == GOOGLE_MESSAGES

    fun refresh(): Boolean = isDefault().also { state.value = it }

    /**
     * The system dialog "Set as default SMS app?". Start it for a result. On Android 10 and later also use it only
     * after the user's tap: after two refusals the system shows nothing, and the result comes back at once as
     * cancelled. Then open [appSettings].
     */
    fun request(): Intent {
        if (Build.VERSION.SDK_INT >= 29) smsRole()?.let { return it.createRequestRoleIntent(RoleManager.ROLE_SMS) }
        return Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT).putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, context.packageName)
    }

    /** Settings > Default apps, for the case that the dialog does not open (refused twice, or restricted settings). */
    fun appSettings(): Intent = Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)

    fun missingPermissions(): List<String> = PERMISSIONS.filter {
        (it != Manifest.permission.POST_NOTIFICATIONS || Build.VERSION.SDK_INT >= 33) &&
            context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
    }

    /** Null = this phone has no such role; the older way counts. */
    @RequiresApi(29)
    private fun smsRole(): RoleManager? = context.getSystemService(RoleManager::class.java)?.takeIf { it.isRoleAvailable(RoleManager.ROLE_SMS) }

    companion object {
        private const val GOOGLE_MESSAGES = "com.google.android.apps.messaging"

        /** The role gives most of these by itself; ask for the rest after it. */
        val PERMISSIONS = listOf(
            Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS, Manifest.permission.RECEIVE_SMS, Manifest.permission.RECEIVE_MMS,
            Manifest.permission.RECEIVE_WAP_PUSH, Manifest.permission.READ_CONTACTS, Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.POST_NOTIFICATIONS,
        )
    }
}
