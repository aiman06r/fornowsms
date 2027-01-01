package com.dhananjaytech.messages.data.index

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.Contacts
import com.dhananjaytech.messages.data.db.ContactRow
import com.dhananjaytech.messages.data.db.MetaRow
import com.dhananjaytech.messages.data.db.UserDao
import com.dhananjaytech.messages.data.search.SearchText
import com.dhananjaytech.messages.model.Participant

/** Names and photos by chat key. A copy in Room makes names appear at once at the next start. */
class ContactBook(private val context: Context, private val dao: UserDao, private val senders: Senders) {
    @Volatile private var names: Map<String, ContactRow>? = null
    /** Counts the changes of [names], so that rows which were read before a change are not kept after it. */
    private var changes = 0

    /** Without a lock: a change of the index asks for them inside its transaction, and must not wait for one that waits for the database. */
    suspend fun all(): Map<String, ContactRow> {
        names?.let { return it }
        val before = synchronized(this) { changes }
        val rows = dao.contacts().associateBy { it.key }
        return synchronized(this) { names ?: rows.also { if (changes == before) names = it } }
    }

    private fun set(rows: Map<String, ContactRow>?) = synchronized(this) { changes++; names = rows }

    fun known(chat: String): ContactRow? = names?.get(chat)

    fun participant(address: String): Participant {
        val row = known(senders.chat(address))
        return Participant(address, row?.name, row?.photoUri, row != null)
    }

    /** The contacts of the phone. [stamp] changes whenever one of them does. */
    class Found(val rows: Map<String, ContactRow>, val stamp: String?)

    /**
     * Reads the phone's contacts. Without the permission the names go away. Null = nothing changed, or they cannot be read.
     * [onlyIfChanged] = first ask when a contact last changed: each SMS can start a new process.
     */
    suspend fun load(onlyIfChanged: Boolean): Found? {
        val stamp = stamp()
        if (stamp != null && onlyIfChanged && stamp == dao.meta(STAMP)) return null
        val rows = read() ?: return null
        return if (rows == all() && stamp == dao.meta(STAMP)) null else Found(rows, stamp)
    }

    /** Call inside [Indexer.change]. Returns the chats whose messages must be read again. */
    suspend fun store(found: Found): Set<String> {
        val old = all()
        val new = found.rows
        found.stamp?.let { dao.put(MetaRow(STAMP, it)) } ?: dao.removeMeta(STAMP)
        val changed = (old.keys + new.keys).filterTo(HashSet()) { old[it] != new[it] }
        if (changed.isEmpty()) return emptySet()
        changed.filter { it !in new }.chunked(900).forEach { dao.removeContacts(it) }
        dao.putContacts(changed.mapNotNull(new::get))
        set(new)
        // Only "is this a saved contact" changes how a message is read.
        return changed.filterTo(HashSet()) { (it in old) != (it in new) }
    }

    /** Call when a change failed. */
    fun forget() = set(null)

    private val allowed get() = context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** Null = the phone does not say. */
    private fun stamp(): String? = if (!allowed) "none" else runCatching {
        context.contentResolver.query(Contacts.CONTENT_URI, arrayOf(Contacts.CONTACT_LAST_UPDATED_TIMESTAMP), null, null, Contacts.CONTACT_LAST_UPDATED_TIMESTAMP + " DESC")
            ?.use { c -> if (c.moveToFirst() && c.getLong(0) > 0) "${c.count} ${c.getLong(0)} ${senders.region()}" else null }
    }.getOrNull()

    private fun read(): Map<String, ContactRow>? {
        if (!allowed) return emptyMap()
        val columns = arrayOf(Phone.NUMBER, Phone.DISPLAY_NAME_PRIMARY, Phone.PHOTO_THUMBNAIL_URI, Phone.IS_SUPER_PRIMARY)
        val cursor = runCatching { context.contentResolver.query(Phone.CONTENT_URI, columns, null, null, null) }.getOrNull() ?: return null
        return cursor.use { c ->
            val out = HashMap<String, ContactRow>()
            while (c.moveToNext()) {
                val number = c.getString(0)?.takeIf { it.isNotBlank() } ?: continue
                val name = c.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                val key = senders.chat(number)
                // Two contacts with one number: the first name in the alphabet, so the choice never flips.
                val row = ContactRow(key, number, name, c.getString(2), SearchText.normalise(name))
                val other = out[key]
                if (other == null || row.name < other.name) out[key] = row
            }
            out
        }
    }

    private companion object { const val STAMP = "contacts" }
}
