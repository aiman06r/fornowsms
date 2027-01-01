package com.dhananjaytech.messages.data.provider

import android.Manifest
import android.app.AppOpsManager
import android.app.role.RoleManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.provider.Telephony

/** Google Play asks us to stop using messages at once when the app is no longer the default SMS app. */
interface SmsAccess {
    fun isDefaultApp(): Boolean
    fun canRead(): Boolean
}

class AndroidSmsAccess(private val context: Context) : SmsAccess {
    override fun isDefaultApp(): Boolean {
        if (Build.VERSION.SDK_INT >= 29) {
            val roles = context.getSystemService(RoleManager::class.java)
            if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_SMS) && roles.isRoleHeld(RoleManager.ROLE_SMS)) return true
        }
        return Telephony.Sms.getDefaultSmsPackage(context) == context.packageName
    }

    /** Some phones answer with an empty list instead of an error when access is blocked, so the app-op counts too. */
    override fun canRead(): Boolean {
        if (!isDefaultApp() || context.checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) return false
        val ops = context.getSystemService(AppOpsManager::class.java) ?: return true
        @Suppress("DEPRECATION")
        val mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_READ_SMS, Process.myUid(), context.packageName)
        return mode == AppOpsManager.MODE_ALLOWED || mode == AppOpsManager.MODE_DEFAULT
    }
}
