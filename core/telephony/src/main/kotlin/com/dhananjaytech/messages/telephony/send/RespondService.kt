package com.dhananjaytech.messages.telephony.send

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.telephony.TelephonyManager
import com.dhananjaytech.messages.telephony.TelephonyHost
import com.dhananjaytech.messages.telephony.backgroundScope
import com.dhananjaytech.messages.telephony.receive.SmsIntentReader
import com.dhananjaytech.messages.telephony.sim.isSim
import kotlinx.coroutines.launch

/** "Reply with a message" on the screen of an incoming call. Only Android can start it. */
class RespondService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val people = intent?.data?.let(::recipients).orEmpty()
        val text = intent?.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        if (intent?.action != TelephonyManager.ACTION_RESPOND_VIA_MESSAGE || people.isEmpty() || text.isEmpty()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        // The SIM of the call, when Android names it. Without it the rule of the chat decides, not Android's default SIM.
        val named = SmsIntentReader.subscription(intent).takeIf(::isSim)
        backgroundScope.launch {
            try {
                TelephonyHost.of(this@RespondService).respond(people, text, named)
            } finally {
                stopSelf(startId)
            }
        }
        // Not again after a crash: the message is in the outbox, or the user has to decide.
        return START_NOT_STICKY
    }

    companion object {
        /** "smsto:+911234567890,+910987654321?body=..." */
        fun recipients(uri: android.net.Uri): List<String> =
            uri.schemeSpecificPart.orEmpty().substringBefore('?').split(',', ';').map { it.trim().trimStart('/') }.filter { it.isNotEmpty() }
    }
}
