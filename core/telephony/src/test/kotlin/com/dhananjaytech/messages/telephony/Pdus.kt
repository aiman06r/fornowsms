package com.dhananjaytech.messages.telephony

import com.dhananjaytech.messages.telephony.mms.MessageType
import com.dhananjaytech.messages.telephony.mms.PduPart
import com.dhananjaytech.messages.telephony.mms.Writer
import com.dhananjaytech.messages.telephony.mms.smil
import android.content.Intent
import android.provider.Telephony.Sms.Intents
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneOffset

/** Builds the bytes that a phone network sends (3GPP TS 23.040), so the real Android parser reads them in the tests. */
object Pdus {
    fun intent(vararg pdus: ByteArray, sub: Int = 1, action: String = Intents.SMS_DELIVER_ACTION): Intent =
        Intent(action).putExtra("pdus", arrayOf<Any>(*pdus) as java.io.Serializable).putExtra("format", "3gpp").putExtra("subscription", sub)

    /** One part in 16-bit letters. [part] = number of this part and of all parts. */
    fun deliver(from: String, text: String, at: Long, flash: Boolean = false, part: Pair<Int, Int>? = null): ByteArray = ByteArrayOutputStream().apply {
        write(0) // the message centre is not named
        write(if (part != null) 0x44 else 0x04)
        address(from)
        write(0) // protocol
        write(if (flash) 0x18 else 0x08)
        time(at)
        val header = if (part != null) byteArrayOf(5, 0, 3, 7, part.second.toByte(), part.first.toByte()) else ByteArray(0)
        val body = text.toByteArray(Charsets.UTF_16BE)
        write(header.size + body.size)
        write(header)
        write(body)
    }.toByteArray()

    private fun ByteArrayOutputStream.address(from: String) {
        val digits = from.removePrefix("+")
        when {
            from.isEmpty() -> { write(0); write(0x81) }
            digits.all { it.isDigit() } -> {
                write(digits.length)
                write(if (from.startsWith("+")) 0x91 else 0x81)
                digits.padEnd(digits.length + digits.length % 2, 'F').chunked(2).forEach { write((it[1].digitToInt(16) shl 4) or it[0].digitToInt(16)) }
            }
            else -> {
                val packed = pack(from)
                write((from.length * 7 + 3) / 4)
                write(0xD0)
                write(packed)
            }
        }
    }

    private fun pack(text: String): ByteArray {
        val out = ByteArray((text.length * 7 + 7) / 8)
        text.forEachIndexed { i, c ->
            val bit = i * 7
            val value = c.code shl (bit % 8)
            out[bit / 8] = (out[bit / 8].toInt() or value).toByte()
            if (value > 0xFF) out[bit / 8 + 1] = (out[bit / 8 + 1].toInt() or (value shr 8)).toByte()
        }
        return out
    }

    private fun ByteArrayOutputStream.time(at: Long) {
        val t = Instant.ofEpochMilli(at).atZone(ZoneOffset.UTC)
        listOf(t.year % 100, t.monthValue, t.dayOfMonth, t.hour, t.minute, t.second, 0).forEach { write((it % 10 shl 4) or it / 10) }
    }
}

/** What the message centre of a phone network sends for picture messages. */
object Centre {
    fun announcement(id: String = "T1", from: String = Phone.ASHA, subject: String? = "Beach", location: String = "http://mms.example/$id") = Writer().apply {
        start(MessageType.NOTIFICATION_IND, id)
        header(0x89).block { octet(128); encoded("$from/TYPE=PLMN") }
        subject?.let { header(0x96).encoded(it) }
        header(0x8A).octet(128)
        header(0x8E).longInteger(120_000)
        header(0x88).block { octet(129); longInteger(259_200) }
        header(0x83).text(location)
    }.bytes()

    /** [layout] = with the small layout file that most phones add. */
    fun message(at: Long, id: String = "M1", from: String = Phone.ASHA, to: List<String> = listOf("+919000000010"), parts: List<PduPart>, layout: Boolean = true) =
        head(at, id, from, to).apply { content(if (layout) listOf(smil(parts)) + parts else parts) }.bytes()

    /** A message that is one picture and nothing else, without any envelope. */
    fun single(at: Long, picture: ByteArray) = head(at, "M1", Phone.ASHA, listOf("+919000000010")).text("image/jpeg").raw(picture).bytes()

    internal fun head(at: Long, id: String, from: String, to: List<String>) = Writer().apply {
        start(MessageType.RETRIEVE_CONF, "T1")
        header(0x8B).text(id)
        header(0x85).longInteger(at / 1000 - 60)
        header(0x89).block { octet(128); encoded("$from/TYPE=PLMN") }
        to.forEach { header(0x97).encoded("$it/TYPE=PLMN") }
        header(0x84)
    }
}
