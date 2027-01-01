package com.dhananjaytech.messages.data

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Phone
import org.robolectric.Robolectric

/** The phone's contacts: number to name. */
class FakeContacts : ContentProvider() {
    val people = LinkedHashMap<String, String>()
    /** When a contact last changed. 0 = this phone does not say. */
    var changedAt = 0L
    /** How often all numbers were read. */
    var reads = 0
    override fun onCreate() = true
    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): Cursor = MatrixCursor(projection!!).apply {
        if (uri.lastPathSegment == "contacts") { people.forEach { _ -> addRow(arrayOf(changedAt)) }; return@apply }
        reads++
        people.forEach { (number, name) -> addRow(projection.map { when (it) { Phone.NUMBER -> number; Phone.DISPLAY_NAME_PRIMARY -> name; Phone.PHOTO_THUMBNAIL_URI -> "content://photo/$name"; else -> null } }) }
    }
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0

    companion object {
        fun install(): FakeContacts = Robolectric.buildContentProvider(FakeContacts::class.java).create(ProviderInfo().apply { authority = "com.android.contacts" }).get()
    }
}
