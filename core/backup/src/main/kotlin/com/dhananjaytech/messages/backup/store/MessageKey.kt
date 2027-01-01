package com.dhananjaytech.messages.backup.store

import com.dhananjaytech.messages.backup.format.isHalfCharacter
import com.dhananjaytech.messages.backup.format.isMedia
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * A 64-bit fingerprint: the same message has the same key on every phone and in every file format.
 * The time counts in whole seconds, because some apps drop the milliseconds.
 */
internal object MessageKey {
    fun of(sms: SmsRecord): Long = of(sms, addressKey(sms.address))

    private fun of(sms: SmsRecord, people: String) = hash("S", people, (sms.date / 1000).toString(), direction(sms.type), plain(sms.body))

    /**
     * The key has only the last ten digits, and it stands in older files, so it stays. This says more about the same
     * address: two people of two countries can have those digits. 0 = a number is written without its country.
     */
    fun country(address: String): Int {
        val people = address.split(SEVERAL).map(String::trim).filter(String::isNotEmpty)
        val full = people.map { one -> one.filter { it.isDigit() }.takeIf { one.startsWith('+') && it.length > 10 } ?: return 0 }
        return if (full.isEmpty()) 0 else full.distinct().sorted().joinToString(";").hashCode().let { if (it == 0) 1 else it }
    }

    /** False = certainly another message, though the keys are equal. */
    fun mayBeOne(a: Int, b: Int) = a == 0 || b == 0 || a == b

    /** The key of an SMS to several people in older files, where only the last person counted. Null for one person. */
    fun old(sms: SmsRecord): Long? = if (SEVERAL in sms.address) of(sms, onePerson(sms.address)) else null

    fun of(mms: MmsRecord): Long {
        val id = mms.messageId?.trim().orEmpty()
        val time = (mms.date / 1000).toString()
        if (id.isNotEmpty()) return hash("M", time, direction(mms.box), "id:$id")
        // Several photos sent at once have the same second and no text, so the people and the pictures count too.
        val text = mms.parts.filter { it.contentType == "text/plain" }.joinToString("\n") { plain(it.text.orEmpty()) }
        return hash("M", time, direction(mms.box), text, people(mms), mms.parts.filter { it.contentType.isMedia() }.joinToString("\n") { it.label })
    }

    /**
     * The name that this app gave to a picture message before it was sent. The network's own name comes later, so a backup
     * made in between has another key for the same message. Null for a message of another app: its name may not be unique.
     */
    fun sent(mms: MmsRecord): String? = mms.transactionId?.takeIf { mms.box != Box.INBOX && OWN_NAME.matches(it) }

    /** The sender, or the receivers. The addresses first: they come back the same, the chat's list depends on another table. */
    private fun people(mms: MmsRecord): String {
        val own = mms.addresses.filter { (it.type == MMS_FROM) == (mms.box == Box.INBOX) }.map { it.address }
        return own.real().ifEmpty { mms.recipients.real() }.joinToString(",")
    }

    private fun List<String>.real() = filterNot { it.isBlank() || it == OWN_NUMBER || it == UNKNOWN_SENDER }.map(::addressKey).distinct().sorted()

    /** One SMS to several people is one row with the address "a;b". Their order does not matter. */
    fun addressKey(address: String): String =
        if (SEVERAL !in address) onePerson(address) else address.split(SEVERAL).filter(String::isNotBlank).map(::onePerson).distinct().sorted().joinToString(";")

    /** +91 98765 43210, 098765-43210 and 9876543210 are one person. VM-HDFCBK stays as it is. */
    private fun onePerson(address: String): String {
        val trimmed = address.trim()
        if (trimmed.any { it.isLetter() || it == '@' }) return trimmed.uppercase()
        val digits = trimmed.filter { it.isDigit() }
        return if (digits.length > 10) digits.takeLast(10) else digits.ifEmpty { trimmed }
    }

    private fun direction(box: Int) = if (box == Box.INBOX) "in" else "out"

    /** XML and CSV files cannot carry control characters or half an emoji, so these do not count. */
    private fun plain(text: String) =
        text.filterIndexed { i, c -> c == '\n' || !c.isISOControl() && c !in '\uFFFD'..'\uFFFF' && !text.isHalfCharacter(i) }.trimEnd()

    private fun hash(vararg fields: String): Long {
        val digest = MessageDigest.getInstance("SHA-256")
        fields.forEach { digest.update(it.toByteArray()); digest.update(0) }
        return ByteBuffer.wrap(digest.digest()).long
    }

    /** As `Outbox` in `:core:telephony` makes it. */
    private val OWN_NAME = Regex("M[0-9a-f]{32}")

    /** Between the people of one SMS in Android's store. */
    const val SEVERAL = ';'
}

/**
 * Keys and ids of all messages on the phone. 40 bytes for each message or less, so 100,000 need about 5 MB.
 * The network brings some messages twice in one second. Such copies have one key, and each has its own entry, in the
 * order in which they were added. A file [take]s one copy for each of its own, so what is left over must be written.
 */
internal class KnownMessages(expected: Int = 0) {
    private var keys = LongArray(capacityFor(expected))
    private var refs = LongArray(keys.size)
    /** [MessageKey.country] of each SMS. */
    private var countries = IntArray(keys.size)
    private val oldKeys = HashMap<Long, MessageRef>()
    /** What each picture message of the file is on this phone, by its key in the file, in the order of the file. Its key here can be another one. */
    private val ofFile = HashMap<Long, ArrayList<MessageRef?>>()
    /** Only keep SMS copies that a reminder references. Reserve each slot in file order, before a batch is written. */
    class SmsCopy(val country: Int, var ref: MessageRef?)
    private val smsOfFile = HashMap<Long, ArrayList<SmsCopy>>()

    fun track(key: Long) { smsOfFile.getOrPut(key) { ArrayList(1) } }

    /** The keys of our own picture messages, by [MessageKey.sent], and the name of each such row. */
    private val sentKeys = HashMap<String, List<Long>>()
    private val names = HashMap<MessageRef, String>()
    var size = 0
        private set

    /** The copy with this number, or the last one when there are fewer. */
    fun find(key: Long, copy: Int = 0): MessageRef? = findAt(key, copy) { true }

    private inline fun findAt(key: Long, copy: Int, fits: (Int) -> Boolean): MessageRef? {
        var found = EMPTY
        var left = copy
        var at = start(key)
        while (refs[at] != EMPTY && left >= 0) {
            if (keys[at] == key && fits(at)) { found = refs[at]; left-- }
            at = after(at)
        }
        return refOf(found)
    }

    /** The first copy that was not taken yet, one with the very same number first. Null = the phone has no more of them. */
    fun take(sms: SmsRecord, onMissingLink: (SmsCopy) -> Unit = {}): MessageRef? {
        val key = MessageKey.of(sms)
        val country = MessageKey.country(sms.address)
        val ref = takeAt(key) { countries[it] == country } ?: takeAt(key) { MessageKey.mayBeOne(countries[it], country) }
        smsOfFile[key]?.let { copies ->
            val slot = SmsCopy(country, ref)
            copies += slot
            if (ref == null) onMissingLink(slot)
        }
        return ref
    }

    fun take(key: Long): MessageRef? = take(key) { true }

    private inline fun take(key: Long, fits: (MessageRef) -> Boolean): MessageRef? = takeAt(key) { at -> refOf(refs[at])?.let(fits) == true }

    private inline fun takeAt(key: Long, fits: (Int) -> Boolean): MessageRef? {
        var at = start(key)
        while (refs[at] != EMPTY) {
            if (keys[at] == key && refs[at] and TAKEN == 0L && fits(at)) { refs[at] = refs[at] or TAKEN; return refOf(refs[at]) }
            at = after(at)
        }
        return null
    }

    /**
     * The copy on the phone also when only one side knows the network's name. A copy with the very same key comes first.
     * Two photos of one second can have one key, so a row with another name of ours is another message.
     */
    fun take(mms: MmsRecord): MessageRef? {
        val key = MessageKey.of(mms)
        val name = MessageKey.sent(mms) ?: return take(key) { it !in names } ?: take(key)
        val keys = sentKeys[name].orEmpty().sortedBy { it != key }
        return keys.firstNotNullOfOrNull { k -> take(k) { names[it] == name } } ?: take(key) { it !in names }
    }

    /**
     * For a link to a message, such as the bill of a reminder: files from before have another key for some messages.
     * Two people of two countries can have one key. So the messages of the file, which are taken, come before the others of
     * the phone, and never one of another [country]. Null = an older file, which does not say it.
     */
    fun findLinked(key: Long, copy: Int = 0, country: Int? = null): MessageRef? {
        // One that could not be written gives no link: another photo of the same second would be the wrong one.
        ofFile[key]?.let { if (copy < it.size) return it[copy] }
        smsOfFile[key]?.takeIf { it.isNotEmpty() }?.let { copies ->
            if (country == null) {
                // An old reminder has no country, and both chats can have a copy numbered zero.
                val first = copies.firstOrNull { it.country != 0 }?.country
                if (copies.any { it.country != 0 && it.country != first }) return null
                return copies.getOrNull(copy)?.ref
            }
            // Android counts within a chat, which can contain both bare and full numbers.
            val inFile = copies.getOrNull(copy)?.takeIf { it.country == country }
            val inCountry = copies.asSequence().filter { it.country == country }.elementAtOrNull(copy)
            val separateChats = copies.any { it.country != 0 && it.country != country }
            // The copies before it can have other countries. When only one has this country, it is the one.
            val only = copies.filter { it.country == country }.singleOrNull()
            return ((if (separateChats) inCountry ?: inFile else inFile ?: inCountry) ?: only)?.ref
        }
        fun fits(at: Int) = country == null || MessageKey.mayBeOne(countries[at], country)
        return findAt(key, copy) { refs[it] and TAKEN != 0L && countries[it] == country }
            ?: findAt(key, copy) { refs[it] and TAKEN != 0L && fits(it) }
            ?: findAt(key, copy) { countries[it] == country }
            ?: findAt(key, copy, ::fits) ?: oldKeys[key]
    }

    /** Call it for every picture message of the file. [ref] null = it could not be written. */
    fun note(mms: MmsRecord, ref: MessageRef?) { ofFile.getOrPut(MessageKey.of(mms)) { ArrayList(1) } += ref }

    fun add(sms: SmsRecord, ref: MessageRef, taken: Boolean = false) {
        add(MessageKey.of(sms), ref, taken, MessageKey.country(sms.address))
        MessageKey.old(sms)?.let { oldKeys.putIfAbsent(it, ref) }
    }

    fun add(mms: MmsRecord, ref: MessageRef, taken: Boolean = false) {
        val key = MessageKey.of(mms)
        add(key, ref, taken)
        val name = MessageKey.sent(mms) ?: return
        sentKeys[name] = sentKeys[name].orEmpty() + key
        names[ref] = name
    }

    /** [taken] = it was just written for a message of the file. */
    fun add(key: Long, ref: MessageRef, taken: Boolean = false, country: Int = 0) {
        if ((size + 1) * 2 > keys.size) grow()
        put(key, (ref.id shl 2) or (if (taken) TAKEN else 0L) or (if (ref.kind == MessageRef.Kind.MMS) MMS else 0L), country)
        size++
    }

    private fun refOf(stored: Long) = if (stored == EMPTY) null else MessageRef(if (stored and MMS == MMS) MessageRef.Kind.MMS else MessageRef.Kind.SMS, stored shr 2)

    private fun start(key: Long) = (key xor (key ushr 32)).toInt() and (keys.size - 1)
    private fun after(at: Int) = (at + 1) and (keys.size - 1)

    private fun put(key: Long, stored: Long, country: Int) {
        var at = start(key)
        while (refs[at] != EMPTY) at = after(at)
        keys[at] = key
        refs[at] = stored
        countries[at] = country
    }

    private fun grow() {
        val oldKeys = keys
        val oldRefs = refs
        val oldCountries = countries
        keys = LongArray(oldKeys.size * 2)
        refs = LongArray(keys.size)
        countries = IntArray(keys.size)
        // From a gap on, so that copies which go over the end of the table keep their order.
        val gap = oldRefs.indexOf(EMPTY)
        for (i in oldRefs.indices) ((gap + i) and (oldRefs.size - 1)).let { if (oldRefs[it] != EMPTY) put(oldKeys[it], oldRefs[it], oldCountries[it]) }
    }

    companion object {
        /** Android ids start at 1, so an encoded ref is never 0. */
        private const val EMPTY = 0L
        private const val MMS = 1L
        private const val TAKEN = 2L
        private fun capacityFor(expected: Int) = Integer.highestOneBit(maxOf(512, expected) * 2 - 1) * 2

        suspend fun of(store: MessageStore): KnownMessages {
            val known = KnownMessages(store.counts().total)
            store.readSms { group -> group.forEach { known.add(it.sms, it.ref) } }
            store.readMms { known.add(it.mms, it.ref) }
            return known
        }
    }
}
