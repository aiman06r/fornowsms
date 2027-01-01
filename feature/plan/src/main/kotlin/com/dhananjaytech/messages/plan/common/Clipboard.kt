package com.dhananjaytech.messages.plan.common

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle

/** Copies [text]. A [secret] code is kept out of the phone's clipboard preview. False when the phone refused. */
internal fun Context.copy(text: String, secret: Boolean = false): Boolean = runCatching {
    val clip = ClipData.newPlainText("", text)
    // Before Android 13 only some keyboards know the mark.
    if (secret) clip.description.extras = PersistableBundle().apply {
        putBoolean(if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true)
    }
    checkNotNull(getSystemService(ClipboardManager::class.java)).setPrimaryClip(clip)
}.isSuccess
