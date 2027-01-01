package com.dhananjaytech.messages.backup.exchange

import com.dhananjaytech.messages.backup.badFile
import com.dhananjaytech.messages.backup.format.Limits
import com.dhananjaytech.messages.backup.format.MessageFeed
import com.dhananjaytech.messages.backup.format.MessageVisitor
import com.dhananjaytech.messages.backup.store.Box
import com.dhananjaytech.messages.backup.store.MMS_FETCHED
import com.dhananjaytech.messages.backup.store.MMS_FROM
import com.dhananjaytech.messages.backup.store.MMS_RECEIVED
import com.dhananjaytech.messages.backup.store.MMS_SEND
import com.dhananjaytech.messages.backup.store.MMS_TO
import com.dhananjaytech.messages.backup.store.MmsAddress
import com.dhananjaytech.messages.backup.store.MmsPart
import com.dhananjaytech.messages.backup.store.MmsRecord
import com.dhananjaytech.messages.backup.store.OWN_NUMBER
import com.dhananjaytech.messages.backup.store.PartSource
import com.dhananjaytech.messages.backup.store.SmsRecord
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.InputStream

/**
 * Reads files of the app "SMS Backup & Restore".
 * Fields: https://www.synctech.com.au/sms-backup-restore/fields-in-xml-backup-files/
 * The pictures of one MMS wait in [scratch], because its addresses come after them.
 */
internal class XmlImport(private val scratch: File, private val open: () -> InputStream) : MessageFeed {
    override suspend fun read(visitor: MessageVisitor) {
        scratch.mkdirs()
        open().use { input ->
            val xml = XmlScanner(input)
            var rows = 0
            var tag = xml.nextTag()
            if (tag == null || xml.name.trimStart('\uFEFF') != "smses") badFile("Not a file of SMS Backup & Restore")
            while (true) {
                tag = xml.nextTag() ?: break
                if (tag == XmlScanner.Tag.END) continue
                xml.startRow()
                if (++rows % 200 == 0) currentCoroutineContext().ensureActive()
                when (xml.name) {
                    "sms" -> readSms(xml.attributes())?.let { visitor.onSms(it) } ?: visitor.onSkipped()
                    "mms" -> readMms(xml, visitor)
                }
            }
        }
    }

    private fun readSms(row: Map<String, String>): SmsRecord? {
        val type = row["type"]?.toIntOrNull() ?: return null
        val date = row["date"]?.toLongOrNull() ?: return null
        val address = row["address"].orNull() ?: return null
        if (type == Box.DRAFT || type !in Box.INBOX..Box.QUEUED) return null
        return SmsRecord(
            address = address, body = row["body"].orEmpty(), date = date, type = type,
            dateSent = row["date_sent"]?.toLongOrNull() ?: 0,
            read = row["read"] != "0",
            status = row["status"]?.toIntOrNull() ?: -1,
            serviceCenter = row["service_center"].orNull(), subject = row["subject"].orNull(),
            protocol = row["protocol"]?.toIntOrNull(), locked = row["locked"] == "1",
            subId = row["sub_id"]?.toIntOrNull()?.takeIf { it >= 0 },
        )
    }

    private suspend fun readMms(xml: XmlScanner, visitor: MessageVisitor) {
        val row = xml.attributes()
        val parts = mutableListOf<MmsPart>()
        val files = mutableListOf<File>()
        val addresses = mutableListOf<MmsAddress>()
        try {
            while (!(xml.nextTag() == XmlScanner.Tag.END && xml.name == "mms")) {
                currentCoroutineContext().ensureActive()
                if (parts.size > Limits.MMS_PARTS || addresses.size > Limits.MMS_PARTS) badFile("Too many parts")
                when (xml.name) {
                    "part" -> readPart(xml, files)?.let(parts::add)
                    "addr" -> xml.attributes().let { a -> a["address"].orNull()?.let { addresses += MmsAddress(it, a["type"]?.toIntOrNull() ?: MMS_TO, a["charset"]?.toIntOrNull() ?: 106) } }
                }
            }
            val mms = mms(row, parts, addresses)
            if (mms == null) visitor.onSkipped() else visitor.onMms(mms, FileParts(parts, files))
        } finally {
            files.forEach { it.delete() }
        }
    }

    /** Null for the second call that [XmlScanner] gives at the end of the same tag. */
    private fun readPart(xml: XmlScanner, files: MutableList<File>): MmsPart? {
        val row = HashMap<String, String>()
        var file: String? = null
        var attribute = xml.nextAttribute() ?: return null
        while (true) {
            if (attribute == "data") {
                val target = File(scratch, "part-${files.size}").also(files::add)
                target.outputStream().buffered().use { xml.decodeBase64(it, Limits.PART) }
                file = (files.size - 1).toString()
            } else {
                row[attribute] = xml.value()
            }
            attribute = xml.nextAttribute() ?: break
        }
        return MmsPart(
            contentType = row["ct"].orNull() ?: "application/octet-stream",
            seq = row["seq"]?.toIntOrNull() ?: 0,
            name = row["name"].orNull(), charset = row["chset"]?.toIntOrNull(), disposition = row["cd"].orNull(),
            fileName = row["fn"].orNull(), contentId = row["cid"].orNull(), contentLocation = row["cl"].orNull(),
            text = if (file == null) row["text"].orNull() else null,
            file = file,
        )
    }

    private fun mms(row: Map<String, String>, parts: List<MmsPart>, addresses: List<MmsAddress>): MmsRecord? {
        val box = row["msg_box"]?.toIntOrNull() ?: return null
        val date = row["date"].time() ?: return null
        val type = row["m_type"]?.toIntOrNull() ?: if (box == Box.INBOX) MMS_RECEIVED else MMS_SEND
        if (box == Box.DRAFT || box !in Box.INBOX..Box.QUEUED || type != MMS_SEND && type != MMS_RECEIVED) return null
        val people = row["address"].orNull()?.split('~')?.map { it.trim() }?.filter { it.isNotEmpty() && !it.endsWith("@rcs.google.com") }.orEmpty()
        return MmsRecord(
            date = date, box = box, dateSent = row["date_sent"].time() ?: 0, read = row["read"] != "0",
            messageType = type, messageId = row["m_id"].orNull(),
            // Google Messages hides messages that carry its own mark for chat messages.
            transactionId = row["tr_id"].orNull()?.let { if (it.startsWith("proto:")) "imported-" + it.drop(6) else it },
            subject = row["sub"].orNull(), subjectCharset = row["sub_cs"]?.toIntOrNull(),
            contentType = row["ct_t"].orNull(), version = row["v"]?.toIntOrNull(), size = row["m_size"]?.toLongOrNull(),
            priority = row["pri"]?.toIntOrNull(), messageClass = row["m_cls"].orNull(),
            textOnly = row["text_only"] == "1", locked = row["locked"] == "1",
            subId = row["sub_id"]?.toIntOrNull()?.takeIf { it >= 0 },
            recipients = people.ifEmpty { others(addresses, box) }, addresses = addresses, parts = parts,
            delivered = box == Box.SENT && row["st"]?.toIntOrNull() == MMS_FETCHED,
        )
    }

    /** Without `address`: the sender, or the receivers of a sent one. The own number cannot be told apart in a received one. */
    private fun others(addresses: List<MmsAddress>, box: Int) =
        addresses.filter { (it.type == MMS_FROM) == (box == Box.INBOX) }.map { it.address }.filter { it != OWN_NUMBER }

    /** The documentation says milliseconds, but `date_sent` of an MMS is often in seconds. */
    private fun String?.time(): Long? = this?.toLongOrNull()?.let { if (it in 1 until 100_000_000_000) it * 1000 else it }

    private fun String?.orNull(): String? = takeUnless { it == null || it == "null" || it.isEmpty() }

    private fun XmlScanner.attributes(): Map<String, String> = buildMap {
        while (true) { val name = nextAttribute() ?: break; put(name, value()) }
    }

    private class FileParts(parts: List<MmsPart>, private val files: List<File>) : PartSource {
        private val left = parts.iterator()
        private var open: InputStream? = null

        override suspend fun next(): Pair<MmsPart, InputStream?>? {
            open?.close()
            open = null
            if (!left.hasNext()) return null
            val part = left.next()
            open = part.file?.let { files[it.toInt()].inputStream() }
            return part to open
        }
    }
}
