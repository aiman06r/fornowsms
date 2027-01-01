package com.dhananjaytech.messages.telephony.mms

/*
 * The MMS message format, written from the public specifications: OMA MMS Encapsulation 1.2 for the headers and
 * WAP-230 WSP for the encoding of values and of the parts.
 */

/** One picture, text or file inside an MMS. */
class PduPart(
    val mime: String,
    val data: ByteArray,
    /** IANA number of the character set of a text part. */
    val charset: Int? = null,
    val name: String? = null,
    val contentId: String? = null,
    val contentLocation: String? = null,
) {
    val isText get() = mime.startsWith("text/", ignoreCase = true)
    val text get() = decodeText(data, charset ?: Charsets.UTF8)
}

sealed interface Pdu {
    val transactionId: String?
}

/** "A picture message waits at this address". Arrives as a WAP push. */
data class NotificationInd(
    override val transactionId: String,
    val contentLocation: String,
    val from: String?,
    val subject: String?,
    val messageClass: String,
    val sizeBytes: Long,
    /** Epoch seconds, or seconds from now when [expiryIsRelative]. */
    val expiry: Long?,
    val expiryIsRelative: Boolean,
) : Pdu

/** The downloaded message. */
class RetrieveConf(
    override val transactionId: String?,
    val messageId: String?,
    val from: String?,
    val to: List<String>,
    val cc: List<String>,
    val subject: String?,
    /** Epoch seconds. */
    val date: Long?,
    /** Null or 128 = fine; anything else is an error of the message centre. */
    val status: Int?,
    val contentType: String,
    val parts: List<PduPart>,
    /** False = parts may be missing, for example because the file is still being written. */
    val whole: Boolean,
) : Pdu

/** The message centre's answer to a message we sent. */
data class SendConf(override val transactionId: String?, val messageId: String?, val responseStatus: Int, val text: String?) : Pdu {
    val accepted get() = responseStatus == OK
    companion object { const val OK = 128 }
}

class SendReq(
    override val transactionId: String,
    val to: List<String>,
    val subject: String?,
    val dateSeconds: Long,
    val deliveryReport: Boolean,
    val parts: List<PduPart>,
) : Pdu

/** A report that a message we sent was delivered, or not. */
data class DeliveryInd(override val transactionId: String?, val messageId: String, val to: String?, val status: Int) : Pdu {
    val delivered get() = status == RETRIEVED
    companion object { const val RETRIEVED = 129 }
}

internal object Header {
    const val CC = 0x82
    const val CONTENT_LOCATION = 0x83
    const val CONTENT_TYPE = 0x84
    const val DATE = 0x85
    const val DELIVERY_REPORT = 0x86
    const val EXPIRY = 0x88
    const val FROM = 0x89
    const val MESSAGE_CLASS = 0x8A
    const val MESSAGE_ID = 0x8B
    const val MESSAGE_TYPE = 0x8C
    const val MMS_VERSION = 0x8D
    const val MESSAGE_SIZE = 0x8E
    const val PRIORITY = 0x8F
    const val READ_REPORT = 0x90
    const val REPORT_ALLOWED = 0x91
    const val RESPONSE_STATUS = 0x92
    const val RESPONSE_TEXT = 0x93
    const val STATUS = 0x95
    const val SUBJECT = 0x96
    const val TO = 0x97
    const val TRANSACTION_ID = 0x98
    const val RETRIEVE_STATUS = 0x99
}

internal object MessageType {
    const val SEND_REQ = 128
    const val SEND_CONF = 129
    const val NOTIFICATION_IND = 130
    const val NOTIFY_RESP_IND = 131
    const val RETRIEVE_CONF = 132
    const val ACKNOWLEDGE_IND = 133
    const val DELIVERY_IND = 134
}

internal object Token {
    const val YES = 128
    const val NO = 129
    const val VERSION_1_2 = 0x92
    const val ADDRESS_PRESENT = 128
    const val INSERT_ADDRESS = 129
    const val ABSOLUTE = 128
    const val PERSONAL = 128
    const val PRIORITY_NORMAL = 129
    const val STATUS_RETRIEVED = 129
    const val STATUS_DEFERRED = 131
}

/** Character sets by their IANA number. */
object Charsets {
    const val UTF8 = 106
    private val names = mapOf(
        3 to "US-ASCII", 4 to "ISO-8859-1", 5 to "ISO-8859-2", 6 to "ISO-8859-3", 7 to "ISO-8859-4", 8 to "ISO-8859-5",
        9 to "ISO-8859-6", 10 to "ISO-8859-7", 11 to "ISO-8859-8", 12 to "ISO-8859-9", 17 to "Shift_JIS", 18 to "EUC-JP",
        36 to "EUC-KR", 38 to "EUC-KR", 106 to "UTF-8", 113 to "GBK", 114 to "GB18030", 1000 to "UTF-16BE", 1013 to "UTF-16BE",
        1014 to "UTF-16LE", 1015 to "UTF-16", 2025 to "GB2312", 2026 to "Big5",
    )
    fun name(number: Int): String = names[number] ?: "UTF-8"
    fun number(name: String): Int? = names.entries.firstOrNull { it.value.equals(name, ignoreCase = true) }?.key
}

internal fun decodeText(bytes: ByteArray, charset: Int): String =
    String(bytes, runCatching { charset(Charsets.name(charset)) }.getOrDefault(kotlin.text.Charsets.UTF_8))

/** Media types that WSP writes as one number. The position is the number. */
internal val WELL_KNOWN_MEDIA = listOf(
    "*/*", "text/*", "text/html", "text/plain", "text/x-hdml", "text/x-ttml", "text/x-vCalendar", "text/x-vCard", "text/vnd.wap.wml",
    "text/vnd.wap.wmlscript", "text/vnd.wap.wta-event", "multipart/*", "multipart/mixed", "multipart/form-data", "multipart/byterantes",
    "multipart/alternative", "application/*", "application/java-vm", "application/x-www-form-urlencoded", "application/x-hdmlc",
    "application/vnd.wap.wmlc", "application/vnd.wap.wmlscriptc", "application/vnd.wap.wta-eventc", "application/vnd.wap.uaprof",
    "application/vnd.wap.wtls-ca-certificate", "application/vnd.wap.wtls-user-certificate", "application/x-x509-ca-cert",
    "application/x-x509-user-cert", "image/*", "image/gif", "image/jpeg", "image/tiff", "image/png", "image/vnd.wap.wbmp",
    "application/vnd.wap.multipart.*", "application/vnd.wap.multipart.mixed", "application/vnd.wap.multipart.form-data",
    "application/vnd.wap.multipart.byteranges", "application/vnd.wap.multipart.alternative", "application/xml", "text/xml",
    "application/vnd.wap.wbxml", "application/x-x968-cross-cert", "application/x-x968-ca-cert", "application/x-x968-user-cert",
    "text/vnd.wap.si", "application/vnd.wap.sic", "text/vnd.wap.sl", "application/vnd.wap.slc", "text/vnd.wap.co",
    "application/vnd.wap.coc", "application/vnd.wap.multipart.related",
)

internal const val MULTIPART_RELATED = "application/vnd.wap.multipart.related"
internal const val MULTIPART_MIXED = "application/vnd.wap.multipart.mixed"
internal const val SMIL = "application/smil"
