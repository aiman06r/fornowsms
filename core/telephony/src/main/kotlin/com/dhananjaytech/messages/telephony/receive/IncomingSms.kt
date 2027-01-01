package com.dhananjaytech.messages.telephony.receive

import android.content.Intent
import android.provider.Telephony.Sms.Intents
import android.telephony.SmsMessage
import android.telephony.SubscriptionManager
import com.dhananjaytech.messages.telephony.sim.isSim
import java.security.MessageDigest

/** One received SMS, all its parts joined. */
data class IncomingSms(
    /** Same for the same message on the same SIM, so a second delivery by Android is recognised. */
    val identity: String,
    val address: String,
    val body: String,
    /** Time of the message centre. 0 = missing. */
    val sentAt: Long,
    val sub: Int,
    /** Class 0: shown at once, and stored like any other message so that it is not lost. */
    val flash: Boolean = false,
    val subject: String? = null,
    val serviceCenter: String? = null,
    val protocol: Int = 0,
    val replyPath: Boolean = false,
)

object SmsIntentReader {
    /**
     * Null only when the intent carries no message at all. [unreadable] is the text for a message that cannot be decoded.
     * [unknown] is stored as the sender when the network gave none; a reply to it is not possible.
     */
    fun read(intent: Intent, unreadable: String, unknown: String): IncomingSms? {
        val pdus = pdus(intent)
        if (pdus.isEmpty()) return null
        val sub = subscription(intent)
        val all = runCatching { Intents.getMessagesFromIntent(intent) }.getOrNull().orEmpty().toList<SmsMessage?>()
        // Null = a part that nobody can read. When some are missing, nobody knows where, so it can be between any two.
        val texts = all.map { it?.text() }.let { found -> if (found.size == pdus.size) found else listOf(null) + found.flatMap { listOf(it, null) } }
        // Android may bring it once more, and then whole: that is not a second delivery of this one.
        val identity = identity(pdus, sub) + if (null in texts) ":broken" else ""
        val parts = all.filterNotNull()
        val first = parts.firstOrNull()
        return IncomingSms(
            identity = identity,
            address = parts.firstNotNullOfOrNull { it.sender() } ?: unknown,
            // Form feeds come from some networks as page breaks.
            body = (if (null in texts) readable(texts) ?: unreadable else texts.joinToString("")).replace('\u000C', '\n'),
            sentAt = parts.firstNotNullOfOrNull { it.timestampMillis.takeIf { at -> at > 0 } } ?: 0,
            sub = sub,
            flash = parts.any { it.messageClass == SmsMessage.MessageClass.CLASS_0 },
            subject = first?.pseudoSubject?.takeIf { it.isNotBlank() },
            serviceCenter = first?.serviceCenterAddress,
            protocol = first?.protocolIdentifier ?: 0,
            replyPath = first?.isReplyPathPresent == true,
        )
    }

    /** Android has two names for it. A phone that fills in only one may write "invalid" under the other. */
    fun subscription(intent: Intent): Int =
        listOf(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, "subscription")
            .map { intent.getIntExtra(it, SubscriptionManager.INVALID_SUBSCRIPTION_ID) }.firstOrNull(::isSim) ?: SubscriptionManager.INVALID_SUBSCRIPTION_ID

    fun identity(pdus: List<ByteArray>, sub: Int): String {
        val digest = MessageDigest.getInstance("SHA-256")
        pdus.forEach { digest.update(it.size.toString().toByteArray()); digest.update(it) }
        return digest.digest().joinToString("") { "%02x".format(it) } + ":" + sub
    }

    @Suppress("DEPRECATION")
    private fun pdus(intent: Intent): List<ByteArray> =
        (intent.getSerializableExtra("pdus") as? Array<*>)?.filterIsInstance<ByteArray>().orEmpty()

    private fun SmsMessage.sender(): String? = runCatching { displayOriginatingAddress }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }

    /** Null = it cannot be read: also what Android has no text for, such as compressed words. */
    private fun SmsMessage.text(): String? = runCatching { displayMessageBody ?: messageBody }.getOrNull()

    /**
     * What is left of a message with unreadable parts, with a mark in their place. The number next to a mark goes too: half a
     * code or half an amount is a wrong one. Null = nothing is left.
     */
    private fun readable(texts: List<String?>): String? {
        val pieces = mutableListOf("")
        for (text in texts) if (text == null) pieces += "" else pieces[pieces.lastIndex] += text
        val left = pieces.mapIndexed { i, piece ->
            val end = if (i < pieces.lastIndex) piece.withoutLastNumber() else piece
            if (i > 0) end.reversed().withoutLastNumber().reversed() else end
        }
        return left.filterIndexed { i, piece -> piece.isNotBlank() || i == 0 || i == left.lastIndex }.joinToString(GAP).trim().takeIf { left.any(String::isNotBlank) }
    }

    private fun String.withoutLastNumber(): String {
        var rest = trimEnd()
        while (true) {
            val word = rest.takeLastWhile { it.isDigit() || it in 'a'..'z' || it in 'A'..'Z' || it in ".,:/@#*_+-" }
            if (word.none { it.isDigit() }) return rest
            rest = rest.dropLast(word.length).trimEnd()
        }
    }

    private const val GAP = " […] "
}

/** Which clock to trust for the time of a new message. */
object ReceivedTime {
    /** 1 January 2024: a phone clock before this is wrong (an empty battery resets it). */
    private const val EARLIEST = 1_704_067_200_000L
    private const val DAY = 86_400_000L

    fun choose(now: Long, sentAt: Long): Long = if (now < EARLIEST && sentAt >= EARLIEST) sentAt else now

    private val given = HashSet<Long>()

    /** [choose] for a message that the journal does not have. No two get the same time, or one would take the other's place. */
    @Synchronized
    fun alone(now: Long, sentAt: Long): Long {
        var at = choose(now, sentAt)
        while (!given.add(at)) at++
        return at
    }

    /** False for a missing time and for the wrong clocks some networks have. */
    fun plausible(now: Long, sentAt: Long): Boolean = sentAt in EARLIEST..(maxOf(now, EARLIEST) + DAY)
}
