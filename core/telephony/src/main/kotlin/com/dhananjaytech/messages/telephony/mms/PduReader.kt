package com.dhananjaytech.messages.telephony.mms

/** Reads what the network sent. Wrong data gives null, never an error: it comes from outside the phone. */
object PduReader {
    /** More parts than any phone sends. */
    private const val MAX_PARTS = 200
    /** Envelopes in envelopes. */
    private const val MAX_DEPTH = 4

    fun read(bytes: ByteArray): Pdu? = runCatching { Reader(bytes).pdu() }.getOrNull()

    /** The kind of the message, also when the rest of it cannot be read. Null = not even that. */
    fun type(bytes: ByteArray): Int? = if (bytes.size >= 2 && bytes[0].toInt() and 0xFF == Header.MESSAGE_TYPE) bytes[1].toInt() and 0xFF else null

    /** Reads [bytes] from [at] to [end]. Inner blocks are read in place: nothing is copied before it is a finished part. */
    private class Reader(
        private val bytes: ByteArray, private var at: Int = 0, private val end: Int = bytes.size,
        private val depth: Int = 0,
    ) {
        private val more get() = at < end
        /** Every part that the envelope announced is there. A single file cannot tell. */
        private var whole = false

        fun pdu(): Pdu? {
            var type = 0
            var transaction: String? = null
            var messageId: String? = null
            var location: String? = null
            var from: String? = null
            val to = mutableListOf<String>()
            val cc = mutableListOf<String>()
            var subject: String? = null
            var messageClass = "personal"
            var size = 0L
            var expiry: Long? = null
            var relative = false
            var date: Long? = null
            var status: Int? = null
            var response: Int? = null
            var responseText: String? = null
            var report = false
            var contentType: String? = null
            headers@ while (more) {
                if (peek() in 32..127) { value(); value(); continue } // a header with a written-out name
                when (byte()) {
                    Header.MESSAGE_TYPE -> type = byte()
                    Header.TRANSACTION_ID -> transaction = value().text()
                    Header.MESSAGE_ID -> messageId = value().text()
                    Header.CONTENT_LOCATION -> location = value().text()
                    Header.FROM -> from = value().sub()?.run { if (byte() == Token.ADDRESS_PRESENT) value().encoded()?.address() else null }
                    Header.TO -> value().encoded()?.address()?.let(to::add)
                    Header.CC -> value().encoded()?.address()?.let(cc::add)
                    Header.SUBJECT -> subject = value().encoded()
                    Header.MESSAGE_CLASS -> messageClass = value().run { text() ?: CLASSES.getOrNull((number ?: 128) - 128) ?: "personal" }
                    Header.MESSAGE_SIZE -> size = value().long() ?: 0
                    Header.EXPIRY -> value().sub()?.run { relative = byte() != Token.ABSOLUTE; expiry = value().long() }
                    Header.DATE -> date = value().long()
                    Header.STATUS, Header.RETRIEVE_STATUS -> status = value().number
                    Header.DELIVERY_REPORT -> report = value().number == Token.YES
                    Header.RESPONSE_STATUS -> response = value().number
                    Header.RESPONSE_TEXT -> responseText = value().encoded()
                    Header.CONTENT_TYPE -> { contentType = mediaType().mime; break@headers }
                    else -> value()
                }
            }
            return when (type) {
                MessageType.NOTIFICATION_IND ->
                    NotificationInd(transaction ?: return null, location ?: return null, from, subject, messageClass, size, expiry, relative)
                MessageType.RETRIEVE_CONF ->
                    RetrieveConf(transaction, messageId, from, to, cc, subject, date, status, contentType ?: return null, body(contentType), whole)
                MessageType.SEND_REQ -> SendReq(transaction ?: return null, to, subject, date ?: 0, report, body(contentType ?: return null))
                MessageType.SEND_CONF -> SendConf(transaction, messageId, response ?: return null, responseText)
                MessageType.DELIVERY_IND -> DeliveryInd(transaction, messageId ?: return null, to.firstOrNull(), status ?: return null)
                else -> null
            }
        }

        private fun body(type: String): List<PduPart> {
            if (!type.contains("multipart", ignoreCase = true)) {
                return listOf(PduPart(type, bytes.copyOfRange(at, end)))
            }
            val count = uintvar()
            whole = true
            return buildList {
                for (i in 0 until count) {
                    if (!more) { whole = false; break }
                    // Up to 35 bits each: as Int a wrong length could look like a small one.
                    val headerLength = uintvar()
                    val dataLength = uintvar()
                    require(headerLength + dataLength <= end - at)
                    val headerEnd = at + headerLength.toInt()
                    val dataEnd = headerEnd + dataLength.toInt()
                    val child = Reader(bytes, at, headerEnd, depth)
                    addAll(child.part(headerEnd, dataEnd))
                    if (!child.whole) whole = false
                    require(size <= MAX_PARTS)
                    at = dataEnd
                }
            }
        }

        /** This reader stands on the headers of a part; its content is at [from] until [to]. */
        private fun part(from: Int, to: Int): List<PduPart> {
            val type = mediaType()
            var id: String? = null
            var location: String? = null
            var name = type.name
            var encoding: String? = null
            while (more) {
                if (peek() in 32..127) {
                    val header = value().text()
                    val value = value().text()
                    if (header.equals("Content-Transfer-Encoding", ignoreCase = true)) encoding = value
                    continue
                }
                when (byte()) {
                    0x8E -> location = value().text()
                    0xC0 -> id = value().text()?.trim('"', '<', '>')
                    0xAE, 0xC5 -> value().sub()?.run { value(); name = name ?: parameters().name }
                    else -> value()
                }
            }
            val decoded = if (encoding.equals("base64", ignoreCase = true)) java.util.Base64.getMimeDecoder().decode(bytes.copyOfRange(from, to)) else null
            // Some phones wrap the picture and its text in one more envelope.
            if (type.mime.contains("multipart", ignoreCase = true)) {
                require(depth < MAX_DEPTH)
                val nested = if (decoded != null) Reader(decoded, depth = depth + 1) else Reader(bytes, from, to, depth + 1)
                return nested.body(type.mime).also { whole = nested.whole }
            }
            whole = true
            return listOf(PduPart(type.mime, decoded ?: bytes.copyOfRange(from, to), type.charset, name, id, location))
        }

        private class Media(val mime: String, val charset: Int? = null, val name: String? = null)

        private fun mediaType(): Media {
            val first = value()
            first.number?.let { return Media(WELL_KNOWN_MEDIA.getOrNull(it - 128) ?: "application/octet-stream") }
            first.text()?.let { return Media(it) }
            val inner = first.sub() ?: return Media("application/octet-stream")
            val media = inner.value()
            val mime = media.number?.let { WELL_KNOWN_MEDIA.getOrNull(it - 128) } ?: media.text() ?: "application/octet-stream"
            val parameters = inner.parameters()
            return Media(mime, parameters.charset, parameters.name)
        }

        private class Parameters(var charset: Int? = null, var name: String? = null)

        private fun parameters() = Parameters().also { found ->
            while (more) {
                val key = value()
                val value = value()
                when (key.number ?: key.text()?.lowercase()) {
                    0x81, "charset" -> found.charset = value.integer()?.toInt() ?: value.text()?.let(Charsets::number)
                    0x85, 0x86, 0x97, 0x98, "name", "filename" -> found.name = found.name ?: value.encoded()?.trim('"')
                }
            }
        }

        /** One WSP value: a number in one byte, a text that ends with zero, or a block with its length in front. */
        private inner class Value(val number: Int?, val start: Int, val stop: Int, val isText: Boolean) {
            fun text(): String? = if (isText) String(bytes, start, stop - start, kotlin.text.Charsets.UTF_8) else null
            fun sub(): Reader? = if (number == null && !isText) Reader(bytes, start, stop) else null
            fun long(): Long? = number?.let { (it - 128).toLong() } ?: if (isText) null else (start until stop).fold(0L) { sum, i -> (sum shl 8) or (bytes[i].toLong() and 0xFF) }
            fun integer(): Long? = long()

            /** A text that may carry its character set in front. */
            fun encoded(): String? = text() ?: sub()?.run {
                val charset = value().integer()?.toInt() ?: Charsets.UTF8
                val from = if (more && peek() == 127) at + 1 else at
                val wide = charset in WIDE
                var to = from
                while (to < end && (wide || bytes[to].toInt() != 0)) to++
                if (wide && to - from >= 2 && bytes[to - 1].toInt() == 0 && (to - from) % 2 == 1) to--
                decodeText(bytes.copyOfRange(from, to), charset).trimEnd('\u0000')
            }
        }

        private fun value(): Value {
            val first = byte()
            return when {
                first < 31 -> block(first.toLong())
                first == 31 -> block(uintvar())
                first < 128 -> {
                    val start = if (first == 127) at else at - 1 // 127 only says "text follows"
                    var stop = start
                    while (stop < end && bytes[stop].toInt() != 0) stop++
                    at = minOf(stop + 1, end)
                    Value(null, start, stop, isText = true)
                }
                else -> Value(first, 0, 0, isText = false)
            }
        }

        private fun block(length: Long): Value {
            require(length <= end - at)
            val start = at
            at += length.toInt()
            return Value(null, start, at, isText = false)
        }

        private fun uintvar(): Long {
            var result = 0L
            repeat(5) {
                val next = byte()
                result = (result shl 7) or (next and 0x7F).toLong()
                if (next and 0x80 == 0) return result
            }
            error("length too long")
        }

        private fun peek(): Int = bytes[at].toInt() and 0xFF
        private fun byte(): Int { require(more); return bytes[at++].toInt() and 0xFF }
    }

    private val CLASSES = listOf("personal", "advertisement", "informational", "auto")
    private val WIDE = setOf(1000, 1013, 1014, 1015)
}

/** "+919000000001/TYPE=PLMN" gives the number. Some networks also send "Name <number>". */
internal fun String.address(): String? {
    val plain = substringBefore("/TYPE=").trim()
    val inner = if (plain.endsWith(">") && '<' in plain) plain.substringAfterLast('<').dropLast(1) else plain
    return inner.trim().takeIf { it.isNotEmpty() }
}
