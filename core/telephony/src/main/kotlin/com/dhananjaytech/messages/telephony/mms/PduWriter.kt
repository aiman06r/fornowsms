package com.dhananjaytech.messages.telephony.mms

import java.io.ByteArrayOutputStream

/** Writes the messages we send to the message centre. */
object PduWriter {
    fun write(message: SendReq): ByteArray = Writer().apply {
        start(MessageType.SEND_REQ, message.transactionId)
        header(Header.DATE).longInteger(message.dateSeconds)
        // The network fills in our own number.
        header(Header.FROM).block { octet(Token.INSERT_ADDRESS) }
        message.to.forEach { header(Header.TO).encoded(it.withType()) }
        message.subject?.takeIf { it.isNotBlank() }?.let { header(Header.SUBJECT).encoded(it) }
        header(Header.MESSAGE_CLASS).octet(Token.PERSONAL)
        header(Header.PRIORITY).octet(Token.PRIORITY_NORMAL)
        header(Header.DELIVERY_REPORT).octet(if (message.deliveryReport) Token.YES else Token.NO)
        header(Header.READ_REPORT).octet(Token.NO)
        header(Header.CONTENT_TYPE).content(message.parts)
    }.bytes()

    /** An announcement as the message centre sends it, for our journal. */
    fun announcement(note: NotificationInd): ByteArray = Writer().apply {
        start(MessageType.NOTIFICATION_IND, note.transactionId)
        note.from?.let { from -> header(Header.FROM).block { octet(Token.ADDRESS_PRESENT); encoded(from) } }
        header(Header.MESSAGE_CLASS).octet(Token.PERSONAL)
        header(Header.MESSAGE_SIZE).longInteger(note.sizeBytes)
        note.expiry?.let { at -> header(Header.EXPIRY).block { octet(Token.ABSOLUTE); longInteger(at) } }
        header(Header.CONTENT_LOCATION).text(note.contentLocation)
    }.bytes()

    /** Tells the message centre that a picture message arrived, so that it stops announcing it. */
    fun received(transactionId: String, deferred: Boolean = false): ByteArray = Writer().apply {
        start(MessageType.NOTIFY_RESP_IND, transactionId)
        header(Header.STATUS).octet(if (deferred) Token.STATUS_DEFERRED else Token.STATUS_RETRIEVED)
        header(Header.REPORT_ALLOWED).octet(Token.YES)
    }.bytes()

    /** The same after a download that the user started later. */
    fun acknowledged(transactionId: String): ByteArray = Writer().apply {
        start(MessageType.ACKNOWLEDGE_IND, transactionId)
        header(Header.REPORT_ALLOWED).octet(Token.YES)
    }.bytes()

    /** Phone numbers carry a type mark; email addresses do not. */
    private fun String.withType(): String = if ('@' in this) this else filterNot { it == ' ' || it == '-' || it == '(' || it == ')' } + "/TYPE=PLMN"
}

internal class Writer {
    private val out = ByteArrayOutputStream()

    fun bytes(): ByteArray = out.toByteArray()

    fun start(type: Int, transactionId: String?) {
        header(Header.MESSAGE_TYPE).octet(type)
        transactionId?.let { header(Header.TRANSACTION_ID).text(it) }
        header(Header.MMS_VERSION).octet(Token.VERSION_1_2)
    }

    fun header(code: Int) = octet(code)

    fun octet(value: Int) = apply { out.write(value) }

    fun raw(data: ByteArray) = apply { out.write(data) }

    fun text(value: String) = apply {
        val bytes = value.toByteArray(kotlin.text.Charsets.UTF_8)
        if (bytes.isNotEmpty() && bytes[0].toInt() and 0xFF > 127) out.write(127)
        out.write(bytes)
        out.write(0)
    }

    /** UTF-8 text with its character set in front. */
    fun encoded(value: String) = block {
        octet(Charsets.UTF8 or 0x80)
        text(value)
    }

    fun longInteger(value: Long) = apply {
        val bytes = (7 downTo 0).map { (value shr (it * 8)).toInt() and 0xFF }.dropWhile { it == 0 }.ifEmpty { listOf(0) }
        out.write(bytes.size)
        bytes.forEach(out::write)
    }

    fun uintvar(value: Long) = apply {
        val groups = generateSequence(value) { it shr 7 }.takeWhile { it > 0 }.map { (it and 0x7F).toInt() }.toList().ifEmpty { listOf(0) }.reversed()
        groups.forEachIndexed { i, group -> out.write(if (i < groups.lastIndex) group or 0x80 else group) }
    }

    /** A value with its length in front. */
    fun block(content: Writer.() -> Unit) = apply {
        val inner = Writer().apply(content).bytes()
        if (inner.size < 31) out.write(inner.size) else { out.write(31); uintvar(inner.size.toLong()) }
        out.write(inner)
    }

    /** Media type and parts. A layout part (SMIL) comes first and is named as the start. */
    fun content(parts: List<PduPart>) = apply {
        val layout = parts.firstOrNull { it.mime == SMIL }
        block {
            octet(WELL_KNOWN_MEDIA.indexOf(if (layout != null) MULTIPART_RELATED else MULTIPART_MIXED) or 0x80)
            if (layout != null) {
                octet(0x8A).text("<${layout.contentId}>")
                octet(0x89).text(SMIL)
            }
        }
        uintvar(parts.size.toLong())
        parts.forEach(::part)
    }

    private fun part(part: PduPart) {
        val header = Writer().apply {
            block {
                val known = WELL_KNOWN_MEDIA.indexOf(part.mime)
                if (known >= 0) octet(known or 0x80) else text(part.mime)
                part.charset?.let { octet(0x81).octet(it or 0x80) }
                part.name?.let { octet(0x85).text(it) }
            }
            part.contentId?.let { octet(0xC0).octet('"'.code).text("<$it>") }
            part.contentLocation?.let { octet(0x8E).text(it) }
        }.bytes()
        uintvar(header.size.toLong())
        uintvar(part.data.size.toLong())
        out.write(header)
        out.write(part.data)
    }
}

/** The small layout file that older phones need to show picture and text together. */
internal fun smil(parts: List<PduPart>): PduPart {
    val media = parts.filterNot { it.isText }
    val texts = parts.filter { it.isText }
    fun tag(part: PduPart): String {
        val name = when {
            part.isText -> "text"
            part.mime.startsWith("image/") -> "img"
            part.mime.startsWith("video/") -> "video"
            part.mime.startsWith("audio/") -> "audio"
            else -> "ref"
        }
        val region = if (part.isText) "Text" else "Image"
        return """<$name src="${part.contentLocation}" region="$region"/>"""
    }
    val slides = maxOf(media.size, 1)
    val body = (0 until slides).joinToString("") { i ->
        val inside = listOfNotNull(media.getOrNull(i)) + if (i == slides - 1) texts else emptyList()
        """<par dur="5000ms">${inside.joinToString("") { tag(it) }}</par>"""
    }
    val text = """<smil><head><layout><root-layout/><region id="Image" top="0" left="0" height="80%" width="100%" fit="meet"/>""" +
        """<region id="Text" top="80%" left="0" height="20%" width="100%" fit="scroll"/></layout></head><body>$body</body></smil>"""
    return PduPart(SMIL, text.toByteArray(), charset = Charsets.UTF8, contentId = "smil", contentLocation = "smil.xml")
}
