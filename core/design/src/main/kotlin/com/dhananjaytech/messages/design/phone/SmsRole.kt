package com.dhananjaytech.messages.design.phone

import android.app.role.RoleManager
import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.Telephony

/**
 * Is this app the default SMS app at this moment? Google Play: without the role we stop using messages at once, although
 * Android may still allow it. The role first: Android 16 names no default app while one app-op of it is not allowed.
 */
fun Context.isDefaultSmsApp(): Boolean {
    if (Build.VERSION.SDK_INT >= 29) {
        val roles = getSystemService(RoleManager::class.java)
        if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_SMS) && roles.isRoleHeld(RoleManager.ROLE_SMS)) return true
    }
    return runCatching { Telephony.Sms.getDefaultSmsPackage(this) }.getOrNull() == packageName
}

/** False for a picture or file of an MMS while the app is not the default SMS app. Picked files and photos of contacts are always fine. */
fun Context.mayOpenFile(uri: String): Boolean = !uri.isMessageFile() || isDefaultSmsApp()

/** "0@mms" is the same provider, named with the number of the phone's user. */
private fun String.isMessageFile() = Uri.parse(this).run { scheme == ContentResolver.SCHEME_CONTENT && authority?.substringAfterLast('@') in setOf("mms", "mms-sms", "sms") }
