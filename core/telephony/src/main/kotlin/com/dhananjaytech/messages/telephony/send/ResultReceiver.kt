package com.dhananjaytech.messages.telephony.send

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsManager
import android.telephony.SmsMessage
import com.dhananjaytech.messages.telephony.Telephony
import com.dhananjaytech.messages.telephony.TelephonyHost
import com.dhananjaytech.messages.telephony.inBackground

/** Android's answers: sent, delivered, downloaded. Not open to other apps. */
class ResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val numbers = intent.data?.schemeSpecificPart?.split('/')?.mapNotNull { it.toLongOrNull() }?.takeIf { it.size == 4 } ?: return
        val (id, position, part, attempt) = numbers
        val code = resultCode
        inBackground { handle(TelephonyHost.of(context), intent, id, position.toInt(), part.toInt(), attempt.toInt(), code) }
    }

    private suspend fun handle(telephony: Telephony, intent: Intent, id: Long, position: Int, part: Int, attempt: Int, code: Int) {
        when (intent.action) {
            SMS_SENT -> telephony.outbox.onSmsSent(id, position, part, attempt, code)
            SMS_DELIVERED -> telephony.outbox.onDelivered(id, position, part, attempt, status(intent) ?: return)
            MMS_SENT -> telephony.outbox.onMmsSent(id, attempt, code, intent.getByteArrayExtra(SmsManager.EXTRA_MMS_DATA))
            MMS_DOWNLOADED -> telephony.mmsInbound.onDownloaded(id, attempt, code)
        }
    }

    private fun status(intent: Intent): ReportStatus? {
        val pdu = intent.getByteArrayExtra("pdu") ?: return null
        val format = intent.getStringExtra("format") ?: SmsMessage.FORMAT_3GPP
        val status = runCatching { SmsMessage.createFromPdu(pdu, format)?.status }.getOrNull() ?: return null
        // CDMA networks put the error class and code in the upper half.
        return if (format == SmsMessage.FORMAT_3GPP) ReportStatus.of(status) else if (status == 0) ReportStatus.DELIVERED else ReportStatus.FAILED
    }

    companion object {
        const val SMS_SENT = "com.dhananjaytech.messages.telephony.SMS_SENT"
        const val SMS_DELIVERED = "com.dhananjaytech.messages.telephony.SMS_DELIVERED"
        const val MMS_SENT = "com.dhananjaytech.messages.telephony.MMS_SENT"
        const val MMS_DOWNLOADED = "com.dhananjaytech.messages.telephony.MMS_DOWNLOADED"
    }
}
