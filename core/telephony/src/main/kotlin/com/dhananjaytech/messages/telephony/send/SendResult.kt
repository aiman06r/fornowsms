package com.dhananjaytech.messages.telephony.send

import android.app.Activity
import android.telephony.SmsManager
import com.dhananjaytech.messages.model.SendError

/** What a result code of Android means for us. */
data class Verdict(val error: SendError?) {
    val ok get() = error == null
}

object SendResult {
    private const val RADIO_NOT_AVAILABLE = 9
    private const val RIL_RADIO_NOT_AVAILABLE = 100
    private const val RIL_RATE_LIMITED = 106
    private const val RIL_NETWORK_NOT_READY = 116
    private const val RIL_SIM_ABSENT = 120
    private const val RIL_SUBSCRIPTION_NOT_AVAILABLE = 128
    private const val RIL_NO_SUBSCRIPTION = 134
    private const val NO_DEFAULT_SMS_APP = 32

    fun ofSms(code: Int, airplane: Boolean): Verdict = when (code) {
        Activity.RESULT_OK -> Verdict(null)
        SmsManager.RESULT_ERROR_RADIO_OFF, SmsManager.RESULT_ERROR_NO_SERVICE, RIL_NETWORK_NOT_READY -> Verdict(if (airplane) SendError.AIRPLANE_MODE else SendError.NO_SERVICE)
        // Also the answer for everything that was open when the modem restarted.
        RADIO_NOT_AVAILABLE, RIL_RADIO_NOT_AVAILABLE -> Verdict(SendError.NO_SERVICE)
        SmsManager.RESULT_ERROR_LIMIT_EXCEEDED, RIL_RATE_LIMITED -> Verdict(SendError.TOO_MANY)
        RIL_SIM_ABSENT, RIL_SUBSCRIPTION_NOT_AVAILABLE, RIL_NO_SUBSCRIPTION -> Verdict(SendError.NO_SIM)
        NO_DEFAULT_SMS_APP -> Verdict(SendError.NOT_DEFAULT_APP)
        else -> Verdict(SendError.OTHER)
    }

    fun ofMms(code: Int, airplane: Boolean): Verdict = when (code) {
        Activity.RESULT_OK -> Verdict(null)
        SmsManager.MMS_ERROR_NO_DATA_NETWORK, SmsManager.MMS_ERROR_UNABLE_CONNECT_MMS -> Verdict(if (airplane) SendError.AIRPLANE_MODE else SendError.NO_SERVICE)
        MMS_DATA_DISABLED -> Verdict(SendError.NO_SERVICE)
        MMS_INVALID_SUBSCRIPTION, MMS_INACTIVE_SUBSCRIPTION -> Verdict(SendError.NO_SIM)
        MMS_TOO_LARGE -> Verdict(SendError.TOO_LARGE)
        else -> Verdict(SendError.OTHER)
    }

    private const val MMS_INVALID_SUBSCRIPTION = 9
    private const val MMS_INACTIVE_SUBSCRIPTION = 10
    private const val MMS_DATA_DISABLED = 11
    private const val MMS_TOO_LARGE = 13
}

/** Status of a delivery report (3GPP TS 23.040, 9.2.3.15). */
enum class ReportStatus {
    DELIVERED, WAITING, FAILED;

    companion object {
        fun of(status: Int): ReportStatus = when {
            status == 0 -> DELIVERED
            // 1: passed on, and nobody knows whether it came. 2: replaced by another one. Neither is a proof.
            status in 1..2 || status in 0x20..0x3F -> WAITING
            else -> FAILED
        }
    }
}
