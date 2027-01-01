package com.dhananjaytech.messages.telephony.receive

import android.database.Cursor
import com.dhananjaytech.messages.telephony.db.TelephonyDb
import com.dhananjaytech.messages.telephony.db.atomic
import com.dhananjaytech.messages.telephony.db.change
import com.dhananjaytech.messages.telephony.db.flag
import com.dhananjaytech.messages.telephony.db.int
import com.dhananjaytech.messages.telephony.db.long
import com.dhananjaytech.messages.telephony.db.longOrNull
import com.dhananjaytech.messages.telephony.db.rows
import com.dhananjaytech.messages.telephony.db.text

/** How far a received message got. Each step is repeated after a crash until the next one is written down. */
enum class Step {
    /** On our disk only. */
    RECEIVED,
    /** MMS only: Android is downloading the content. */
    DOWNLOADING,
    /** MMS only: waits for the user's tap, or the download failed. */
    ON_DEMAND,
    /** No verified download preference yet. A manual tap still works. */
    SETTINGS,
    /** The complete file is here. Only Android's store needs another try. */
    LOCAL,
    /** In Android's store. */
    STORED,
    /** Stored, sorted and shown. Kept without its text, to recognise a second delivery. */
    DONE,
}

enum class IncomingKind { SMS, MMS }

class Entry(
    val id: Long,
    val kind: IncomingKind,
    val step: Step,
    val sms: IncomingSms,
    /** Time we store it under. Unique, so messages of the same second keep their order. */
    val receivedAt: Long,
    val push: ByteArray?,
    /** Row in Android's store. */
    val storeId: Long?,
    /** A notification was already posted. */
    val shown: Boolean,
    /** It was the sorted one: only the index still has to hear of the message. */
    val sorted: Boolean,
    val attempts: Int,
    val boot: Int,
    val touchedAt: Long,
) {
    /** The same message, now that Android's store has it. */
    fun storedAs(row: Long) = Entry(id, kind, step, sms, receivedAt, push, row, shown, sorted, attempts, boot, touchedAt)
}

/** Every received message is written here first, in one short disk write. */
class Journal(private val helper: TelephonyDb, private val now: () -> Long, private val bootCount: () -> Int) {

    class Added(val entry: Entry, val duplicate: Boolean)

    /**
     * [at] = the time under which it was worked on before, in this process or an earlier one: it goes the careful way.
     * [shown] = its notification is on the screen already.
     */
    fun add(sms: IncomingSms, kind: IncomingKind = IncomingKind.SMS, push: ByteArray? = null, at: Long? = null, shown: Boolean = false): Added = helper.writableDatabase.atomic {
        val now = now()
        var receivedAt = at ?: ReceivedTime.choose(now, sms.sentAt)
        // A centre can reuse the location and transaction id for a different sender.
        val known = rows("SELECT * FROM incoming WHERE identity=? AND (kind!='MMS' OR address=?) ORDER BY id DESC LIMIT 1", sms.identity, sms.address) { it.entry() }.firstOrNull()
        if (known != null && isSecondDelivery(known, sms, receivedAt, now)) return@atomic Added(known, duplicate = true)
        while (rows("SELECT 1 FROM incoming WHERE received_at=?", receivedAt) { true }.isNotEmpty()) receivedAt++
        val id = compileStatement(
            """INSERT INTO incoming(identity, kind, step, address, body, subject, sent_at, received_at, sub, flash, service_center,
            protocol, reply_path, push, shown, boot, touched_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
        ).use { insert ->
            val values = listOf(
                sms.identity, kind, Step.RECEIVED, sms.address, sms.body, sms.subject, sms.sentAt, receivedAt, sms.sub, sms.flash,
                sms.serviceCenter, sms.protocol, sms.replyPath, push, shown, bootCount(), now,
            )
            values.forEachIndexed { i, value ->
                when (value) {
                    null -> insert.bindNull(i + 1)
                    is ByteArray -> insert.bindBlob(i + 1, value)
                    is Boolean -> insert.bindLong(i + 1, if (value) 1 else 0)
                    is Number -> insert.bindLong(i + 1, value.toLong())
                    else -> insert.bindString(i + 1, value.toString())
                }
            }
            insert.executeInsert()
        }
        // Before the message can be seen in the journal: the start of the app may find it at once.
        // The other way also takes away the mark of an insert that the disk refused at its end: its number comes again.
        if (kind == IncomingKind.SMS && at == null) helper.untouched += id else helper.untouched -= id
        Added(rows("SELECT * FROM incoming WHERE id=?", id) { it.entry() }.first(), duplicate = false)
    }

    /** True for the first one who works on a message that this process received. */
    fun isUntouched(id: Long): Boolean = helper.untouched.remove(id)

    /**
     * Android sends a message again when the phone process restarted before it was marked as delivered. The PDU, with
     * the message centre's second, is then identical. Where that clock is missing or wrong, two real messages can look
     * the same, so only a repeat within a minute counts, also while the first one is unfinished.
     */
    private fun isSecondDelivery(known: Entry, sms: IncomingSms, receivedAt: Long, now: Long): Boolean =
        ReceivedTime.plausible(now, sms.sentAt) || receivedAt - known.receivedAt in -60_000..60_000

    fun entry(id: Long): Entry? = helper.readableDatabase.rows("SELECT * FROM incoming WHERE id=?", id) { it.entry() }.firstOrNull()

    fun open(): List<Entry> = helper.readableDatabase.rows("SELECT * FROM incoming WHERE step<>'DONE' ORDER BY id") { it.entry() }

    /** Alarm scheduling needs no message bodies, push data or pictures waiting for a tap. */
    fun recovery() = helper.readableDatabase.rows("SELECT MIN(id) AS id, kind, MIN(attempts) AS attempts FROM incoming WHERE step NOT IN ('DONE','ON_DEMAND','SETTINGS') AND (step!='LOCAL' OR attempts<$STORE_ATTEMPTS) GROUP BY kind") {
        val attempts = it.int("attempts")
        it.long("id") to if (it.text("kind") == IncomingKind.SMS.name) Recovery.FIRST shl attempts.coerceIn(0, 8)
        else 60_000L * attempts.coerceIn(1, 10)
    }

    fun awaitingSettings() = helper.readableDatabase.rows("SELECT id FROM incoming WHERE step='SETTINGS'") { it.long("id") }

    fun byStoreId(kind: IncomingKind, storeId: Long): Entry? =
        helper.readableDatabase.rows("SELECT * FROM incoming WHERE kind=? AND store_id=? ORDER BY id DESC LIMIT 1", kind, storeId) { it.entry() }.firstOrNull()

    fun setStep(id: Long, step: Step) = helper.writableDatabase.change("UPDATE incoming SET step=?, touched_at=? WHERE id=?", step, now(), id)

    /** False = the message has another row already: two parts of the app stored it in the same moment. */
    fun stored(id: Long, storeId: Long): Boolean =
        helper.writableDatabase.change("UPDATE incoming SET step='STORED', store_id=?, touched_at=? WHERE id=? AND (store_id IS NULL OR store_id=?)", storeId, now(), id, storeId) == 1

    /** False as in [stored]. */
    fun setStoreId(id: Long, storeId: Long, previous: Long = storeId): Boolean =
        helper.writableDatabase.change("UPDATE incoming SET store_id=? WHERE id=? AND (store_id IS NULL OR store_id=?)", storeId, id, previous) == 1

    fun downloading(id: Long) = helper.writableDatabase.change(
        "UPDATE incoming SET step='DOWNLOADING', attempts=attempts+1, boot=?, touched_at=? WHERE id=?", bootCount(), now(), id,
    )

    fun shown(id: Long) = helper.writableDatabase.change("UPDATE incoming SET shown=1 WHERE id=?", id)

    fun sorted(id: Long) = helper.writableDatabase.change("UPDATE incoming SET shown=$SORTED WHERE id=?", id)

    fun attempt(id: Long) = helper.writableDatabase.change("UPDATE incoming SET attempts=attempts+1, touched_at=? WHERE id=?", now(), id)

    /** The text is dropped here: from now on only Android's store has it. */
    fun done(id: Long) = helper.writableDatabase.change(
        "UPDATE incoming SET step='DONE', body=NULL, subject=NULL, push=NULL, touched_at=? WHERE id=?", now(), id,
    )

    /** The user deleted the waiting row of this picture message, perhaps while its download was running. */
    fun setDeleted(id: Long, deleted: Boolean) = if (deleted) helper.setNote(DELETED + id, "") else helper.dropNote(DELETED + id)

    fun isDeleted(id: Long): Boolean = helper.note(DELETED + id) != null

    /** The tries of the download do not count for the sorting. */
    fun sortFresh(id: Long) = helper.writableDatabase.change("UPDATE incoming SET attempts=0 WHERE id=? AND step='STORED'", id)

    fun isWritable(id: Long): Boolean = runCatching { helper.writableDatabase.change("UPDATE incoming SET touched_at=touched_at WHERE id=?", id) }.isSuccess

    fun purge() = helper.writableDatabase.change("DELETE FROM incoming WHERE step='DONE' AND touched_at<?", now() - KEEP)

    fun lastReceivedAt(): Long? =
        helper.readableDatabase.rows("SELECT MAX(received_at) FROM incoming WHERE address<>''") { if (it.isNull(0)) null else it.getLong(0) }.firstOrNull()

    private fun Cursor.entry() = Entry(
        id = long("id"),
        kind = IncomingKind.valueOf(text("kind")!!),
        step = Step.valueOf(text("step")!!),
        sms = IncomingSms(
            identity = text("identity")!!, address = text("address")!!, body = text("body").orEmpty(), sentAt = long("sent_at"),
            sub = int("sub"), flash = flag("flash"), subject = text("subject"), serviceCenter = text("service_center"),
            protocol = int("protocol"), replyPath = flag("reply_path"),
        ),
        receivedAt = long("received_at"),
        push = getBlob(getColumnIndexOrThrow("push")),
        storeId = longOrNull("store_id"),
        shown = flag("shown"),
        sorted = int("shown") == SORTED,
        attempts = int("attempts"),
        boot = int("boot"),
        touchedAt = long("touched_at"),
    )

    companion object {
        internal const val STORE_ATTEMPTS = 8
        private const val KEEP = 14L * 86_400_000
        /** Name of a note, with the id of the entry. */
        private const val DELETED = "mms-deleted:"
        /** In the column `shown`. */
        private const val SORTED = 2
    }
}
