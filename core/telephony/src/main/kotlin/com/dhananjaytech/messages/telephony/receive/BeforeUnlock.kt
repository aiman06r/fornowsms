package com.dhananjaytech.messages.telephony.receive

import android.content.Context
import android.os.UserManager
import com.dhananjaytech.messages.telephony.bootCount
import com.dhananjaytech.messages.telephony.db.TelephonyDb

/**
 * After a restart the phone keeps all app data locked until the first unlock. Android then holds an SMS back itself and
 * delivers it later. If a phone delivers it early all the same, it is kept here, in the small storage that is already open.
 */
object BeforeUnlock {
    fun isLocked(context: Context): Boolean = context.getSystemService(UserManager::class.java)?.isUserUnlocked == false

    @Synchronized
    fun keep(context: Context, sms: IncomingSms, kind: IncomingKind, push: ByteArray?, now: () -> Long) {
        early(context, now) { it.add(sms, kind, push) }
    }

    /** Something is still kept here: our disk refused it at the unlock. */
    fun isWaiting(context: Context): Boolean = context.createDeviceProtectedStorageContext().getDatabasePath(TelephonyDb.FILE).exists()

    /** Moves everything into the normal journal and deletes the copy. A message that Android delivers again is recognised there. */
    @Synchronized
    fun adopt(context: Context, journal: Journal, now: () -> Long) {
        val storage = context.createDeviceProtectedStorageContext()
        if (!storage.getDatabasePath(TelephonyDb.FILE).exists()) return
        early(context, now) { early -> early.open().forEach {
            journal.add(it.sms, it.kind, it.push, it.receivedAt)
            // If the next one fails, all of this comes again.
            runCatching { early.done(it.id) }
        } }
        storage.deleteDatabase(TelephonyDb.FILE)
    }

    private fun early(context: Context, now: () -> Long, block: (Journal) -> Unit) {
        // Not use { }: this class is closeable for Kotlin only from Android 10.
        val db = TelephonyDb(context.createDeviceProtectedStorageContext())
        try { block(Journal(db, now) { bootCount(context) }) } finally { db.close() }
    }
}
