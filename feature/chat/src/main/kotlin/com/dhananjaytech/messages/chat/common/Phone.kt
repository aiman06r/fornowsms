package com.dhananjaytech.messages.chat.common

import android.app.Activity
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.provider.ContactsContract
import android.provider.Settings
import android.provider.Telephony
import com.dhananjaytech.messages.design.phone.CodeCopy
import com.dhananjaytech.messages.design.phone.mayOpenFile
import com.dhananjaytech.messages.model.MessageId

/** Copies text. A [secret], such as a code, stays out of the keyboard's and the system's clipboard preview. */
internal fun Context.copyText(text: String, secret: Boolean = false, source: MessageId? = null) {
    val clip = ClipData.newPlainText(null, text)
    if (secret) clip.markSecret()
    if (source != null) CodeCopy.mark(clip, source)
    runCatching { getSystemService(ClipboardManager::class.java).setPrimaryClip(clip) }
}

/** The previews of the phone and of the keyboard leave this clip out. */
internal fun ClipData.markSecret() {
    description.extras = PersistableBundle().apply {
        putBoolean(if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true)
    }
}

/** Android 13 and later shows its own "Copied" message. */
internal val phoneSaysCopied: Boolean get() = Build.VERSION.SDK_INT >= 33

/** False when no app on the phone can do it. */
internal fun Context.open(intent: Intent): Boolean = try {
    startActivity(if (activity() == null) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) else intent)
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

internal fun Context.openAddress(target: String): Boolean {
    val uri = Uri.parse(target)
    return open(Intent(if (uri.scheme == "tel") Intent.ACTION_DIAL else if (uri.scheme == "mailto") Intent.ACTION_SENDTO else Intent.ACTION_VIEW, uri))
}

internal fun Context.dial(number: String): Boolean = open(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)))

internal fun Context.openFile(uri: String, mime: String): Boolean =
    mayOpenFile(uri) && open(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(uri), mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))

internal fun Context.shareFile(uri: String, mime: String): Boolean = mayOpenFile(uri) && open(
    Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, Uri.parse(uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null),
)

/** Opens the phone's contacts to add this number, or to show the contact that has it. */
internal fun Context.addOrShowContact(number: String): Boolean =
    open(Intent(ContactsContract.Intents.SHOW_OR_CREATE_CONTACT, Uri.fromParts("tel", number, null)))

internal fun Context.openAppPermissions(): Boolean =
    open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

/** Android's own question "make this the default SMS app?". */
internal fun Context.defaultAppRequest(): Intent =
    if (Build.VERSION.SDK_INT >= 29) getSystemService(RoleManager::class.java).createRequestRoleIntent(RoleManager.ROLE_SMS)
    else Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT).putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, packageName)

internal tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}
