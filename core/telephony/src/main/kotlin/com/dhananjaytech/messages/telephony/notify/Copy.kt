package com.dhananjaytech.messages.telephony.notify

import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.widget.Toast
import com.dhananjaytech.messages.design.phone.CodeCopy
import com.dhananjaytech.messages.telephony.R
import com.dhananjaytech.messages.telephony.TelephonyHost
import com.dhananjaytech.messages.telephony.backgroundScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

object Copy {
    /** These makers' Android drops a copy made in the background. There the invisible [CopyActivity] does it. */
    private val NEEDS_WINDOW = setOf("xiaomi", "redmi", "poco", "blackshark", "vivo", "iqoo", "meizu")

    fun needsWindow(maker: String = Build.MANUFACTURER, brand: String = Build.BRAND): Boolean = maker.lowercase() in NEEDS_WINDOW || brand.lowercase() in NEEDS_WINDOW

    /** Marked as sensitive, so Android 13 and later do not show the code in the small copy preview. False = not copied. */
    fun code(context: Context, code: String): Boolean {
        val clip = ClipData.newPlainText("", code)
        clip.description.extras = PersistableBundle().apply {
            putBoolean(if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true)
        }
        CodeCopy.mark(clip)
        val done = runCatching { context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip) }.isSuccess
        // From Android 13 the system itself says that something was copied.
        if (done && Build.VERSION.SDK_INT < 33) runCatching { Toast.makeText(context, R.string.tel_copied, Toast.LENGTH_SHORT).show() }
        return done
    }
}

/** Invisible. Android lets every app copy while it has the focus, so it waits for that, copies and closes. */
class CopyActivity : Activity() {
    private var done = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (ButtonPress.read(intent)?.code == null) finish()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) copy()
    }

    override fun onPause() {
        // The focus never came (a dialog or the shade took it): try anyway.
        copy()
        super.onPause()
        finish()
    }

    private fun copy() {
        if (done) return
        val press = ButtonPress.read(intent) ?: return
        done = true
        backgroundScope.launch(Dispatchers.Main.immediate) {
            try {
                if (TelephonyHost.of(this@CopyActivity).buttons.copy(this@CopyActivity, press)) {
                    sendBroadcast(Intent(intent).setComponent(android.content.ComponentName(this@CopyActivity, ButtonReceiver::class.java)).putExtra(ButtonReceiver.ALREADY_COPIED, true))
                }
            } finally {
                finish()
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
            }
        }
    }
}
