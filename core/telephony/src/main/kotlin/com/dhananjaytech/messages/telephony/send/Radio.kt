package com.dhananjaytech.messages.telephony.send

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.telephony.PhoneNumberUtils
import android.telephony.SmsManager
import android.telephony.SmsMessage
import com.dhananjaytech.messages.model.SendCost
import com.dhananjaytech.messages.telephony.mms.MmsLimits

/** Android's sending functions. Results come back later as broadcasts to [ResultReceiver]. */
interface Radio {
    fun split(body: String, sub: Int): List<String>
    fun sendSms(sub: Int, address: String, parts: List<String>, id: Long, position: Int, attempt: Int, report: Boolean)
    fun sendMms(sub: Int, pdu: Uri, id: Long, attempt: Int)
    /** An answer to the message centre. Nobody waits for its result. */
    fun sendMmsAnswer(sub: Int, pdu: Uri)
    fun download(sub: Int, url: String, into: Uri, entry: Long, attempt: Int)
    fun mmsLimits(sub: Int): MmsLimits
    fun isAirplaneMode(): Boolean
}

class SystemRadio(private val context: Context) : Radio {
    private fun manager(sub: Int): SmsManager =
        if (Build.VERSION.SDK_INT >= 31) context.getSystemService(SmsManager::class.java).createForSubscriptionId(sub)
        else @Suppress("DEPRECATION") SmsManager.getSmsManagerForSubscriptionId(sub)

    override fun split(body: String, sub: Int): List<String> = manager(sub).divideMessage(body).orEmpty().ifEmpty { listOf(body) }

    override fun sendSms(sub: Int, address: String, parts: List<String>, id: Long, position: Int, attempt: Int, report: Boolean) {
        val number = if ('@' in address) address else PhoneNumberUtils.stripSeparators(address)
        val sent = parts.indices.map { result(ResultReceiver.SMS_SENT, "$id/$position/$it/$attempt", mutable = false) }
        val delivered = if (report) parts.indices.map { result(ResultReceiver.SMS_DELIVERED, "$id/$position/$it/$attempt", mutable = true) } else null
        if (parts.size == 1) manager(sub).sendTextMessage(number, null, parts[0], sent[0], delivered?.get(0))
        else manager(sub).sendMultipartTextMessage(number, null, ArrayList(parts), ArrayList(sent), delivered?.let { ArrayList(it) })
    }

    override fun sendMms(sub: Int, pdu: Uri, id: Long, attempt: Int) =
        manager(sub).sendMultimediaMessage(context, readable(pdu, write = false), null, null, result(ResultReceiver.MMS_SENT, "$id/0/0/$attempt", mutable = true))

    override fun sendMmsAnswer(sub: Int, pdu: Uri) = manager(sub).sendMultimediaMessage(context, readable(pdu, write = false), null, null, null)

    override fun download(sub: Int, url: String, into: Uri, entry: Long, attempt: Int) =
        manager(sub).downloadMultimediaMessage(context, url, readable(into, write = true), null, result(ResultReceiver.MMS_DOWNLOADED, "$entry/0/0/$attempt", mutable = true))

    override fun mmsLimits(sub: Int): MmsLimits {
        val config = runCatching { manager(sub).carrierConfigValues }.getOrNull() ?: return MmsLimits()
        val standard = MmsLimits()
        fun value(key: String, other: Int) = config.getInt(key, other).takeIf { it > 0 } ?: other
        return MmsLimits(
            maxBytes = value(SmsManager.MMS_CONFIG_MAX_MESSAGE_SIZE, standard.maxBytes),
            maxWidth = value(SmsManager.MMS_CONFIG_MAX_IMAGE_WIDTH, standard.maxWidth),
            maxHeight = value(SmsManager.MMS_CONFIG_MAX_IMAGE_HEIGHT, standard.maxHeight),
            maxRecipients = config.getInt(SmsManager.MMS_CONFIG_RECIPIENT_LIMIT, 0).takeIf { it > 0 } ?: Int.MAX_VALUE,
        )
    }

    override fun isAirplaneMode(): Boolean =
        android.provider.Settings.Global.getInt(context.contentResolver, android.provider.Settings.Global.AIRPLANE_MODE_ON, 0) != 0

    /** The phone process reads and writes our file. Android gives it the right by itself; some phone makers' versions do not. */
    private fun readable(file: Uri, write: Boolean): Uri {
        val rights = Intent.FLAG_GRANT_READ_URI_PERMISSION or if (write) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0
        runCatching { context.grantUriPermission("com.android.phone", file, rights) }
        return file
    }

    /**
     * The address makes each result unique, so Android never mixes two of them. [mutable] lets Android add the delivery
     * report or the answer; the receiver is named and not open to other apps.
     */
    private fun result(action: String, path: String, mutable: Boolean): PendingIntent {
        val intent = Intent(action, Uri.parse("messages-result:$path"), context, ResultReceiver::class.java)
        val kind = if (mutable && Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else if (mutable) 0 else PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or kind)
    }
}

object Cost {
    /** Counts like the network: 160 letters, or 70 with one Indian letter or emoji in it. [isGroupMms] = this group talks by group MMS. */
    fun of(body: String, attachments: Int, recipients: Int, groupAsMms: Boolean, isGroupMms: Boolean = false): SendCost {
        val count = runCatching { SmsMessage.calculateLength(body, false) }.getOrNull() ?: intArrayOf(1, body.length, 160 - body.length, 1)
        return SendCost(
            smsParts = count[0], charsLeftInPart = count[2], asMms = GroupChats.rule(attachments, recipients, groupAsMms || isGroupMms),
            fixedMms = GroupChats.rule(attachments, recipients, isGroupMms),
        )
    }
}
