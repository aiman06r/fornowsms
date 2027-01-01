package com.dhananjaytech.messages.data.db

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Transaction
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow

/** Not in a locked chat; `:locked` comes from `Cover.text`. */
private const val OPEN = "(:locked = '' OR instr(:locked, char(10) || m.conversation || char(10)) = 0)"
/** Another message about the same payment that the user can see here. The one of [MoneyRow.same] comes first, then the lowest row. */
private const val SEEN = "o.status = 'DONE' AND t.binned = 0 AND (:locked = '' OR instr(:locked, char(10) || t.conversation || char(10)) = 0)"
private const val HEAD = "SELECT o.`row` FROM money_entry o JOIN message t ON t.`row` = o.`row` WHERE o.`row` = money_entry.same AND $SEEN"
private const val NEXT = "SELECT MIN(o.`row`) FROM money_entry o JOIN message t ON t.`row` = o.`row` WHERE o.same = money_entry.same AND o.`row` < money_entry.`row` AND $SEEN"
private const val COUNTS_FOR = "CASE WHEN money_entry.same IS NULL THEN NULL ELSE COALESCE(($HEAD), ($NEXT)) END"
private const val ENTRY = "SELECT money_entry.*, m.source, m.providerId, m.outbox, m.conversation, c.source AS sameSource, c.providerId AS sameProviderId, c.outbox AS sameOutbox " +
    "FROM money_entry JOIN message m ON m.`row` = money_entry.`row` LEFT JOIN message c ON c.`row` = $COUNTS_FOR WHERE m.binned = 0 AND $OPEN"

private const val PAID = "e.amount, e.currency, e.counterparty, m.chat, m.at, m.fingerprint, COALESCE(e.same, e.`row`) AS one, e.reference, e.byBank, e.ending"
private const val PAYMENT = "e.incoming = 0 AND e.status = 'DONE' AND m.kind NOT IN ('SPAM', 'SCAM')"

/** [one] = the same for all messages about one payment, see `onePayment`. [ending] = the account that paid. */
data class PaymentRow(val amount: Long, val currency: String, val counterparty: String?, val chat: String, val at: Long, val fingerprint: Long, val one: Long, val reference: String?, val byBank: Boolean, val ending: String?)
/** What tells if two messages are about one payment. [at] = when the message came. */
data class ToldRow(
    val row: Long, val account: String?, val ending: String?, val reference: String?, val byBank: Boolean, val byHand: Boolean, val same: Long?, /** When the money moved. */ val paidAt: Long,
    val amount: Long, val currency: String, val incoming: Boolean, val chat: String, val brandName: String?, val at: Long, val fingerprint: Long,
)
/** CROSS JOIN: from the payments to their messages, never through all messages. */
private const val TOLD = "SELECT e.`row`, e.account, e.ending, e.reference, e.byBank, e.byHand, e.same, e.at AS paidAt, e.amount, e.currency, e.incoming, m.chat, m.brandName, m.at, m.fingerprint " +
    "FROM money_entry e CROSS JOIN message m ON m.`row` = e.`row` WHERE e.status = 'DONE' AND (m.kind IS NULL OR m.kind NOT IN ('SPAM', 'SCAM'))"
data class SumRow(val incoming: Boolean, val total: Long, val number: Int)

@Dao
interface MoneyDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(rows: List<MoneyRow>)
    @Query("DELETE FROM money_entry WHERE `row` IN (:rows)") suspend fun remove(rows: List<Long>)
    @Query("SELECT * FROM money_entry WHERE `row` IN (:rows)") suspend fun stored(rows: List<Long>): List<MoneyRow>
    @Query("$ENTRY AND (:all OR money_entry.account IN (:accounts)) ORDER BY money_entry.at DESC, money_entry.`row` DESC") fun paged(all: Boolean, accounts: List<String>, locked: String): PagingSource<Int, MoneyWithMessage>
    @Query("$ENTRY ORDER BY money_entry.at DESC, money_entry.`row` DESC LIMIT :limit") fun recent(limit: Int, locked: String): Flow<List<MoneyWithMessage>>
    /** What a page shows: no hidden account, and one SIM. [sim] = `SimKey`; a payment has the SIM of its account. */
    @Query(
        "$ENTRY AND NOT EXISTS (SELECT 1 FROM account a WHERE a.id = money_entry.account AND a.hidden = 1 AND a.brand != '') AND (:sim = -2 OR :sim = " +
            "COALESCE((SELECT a.sim FROM account a WHERE a.id = money_entry.account AND a.brand != ''), ${SimKey.UNKNOWN})) ORDER BY money_entry.at DESC, money_entry.`row` DESC LIMIT :limit",
    )
    fun recent(limit: Int, sim: Int, locked: String): Flow<List<MoneyWithMessage>>
    @Query("$ENTRY AND money_entry.at >= :from ORDER BY money_entry.at DESC, money_entry.`row` DESC") fun since(from: Long, locked: String): Flow<List<MoneyWithMessage>>
    /** Every name that a payment has in the lists. */
    @Query("SELECT DISTINCT counterparty FROM money_entry WHERE counterparty IS NOT NULL") suspend fun names(): List<String>
    @Query("$ENTRY AND money_entry.`row` = :row") suspend fun entry(row: Long, locked: String): MoneyWithMessage?
    @Query("$ENTRY AND money_entry.`row` IN (:rows)") suspend fun entries(rows: List<Long>, locked: String): List<MoneyWithMessage>
    @Query(
        "SELECT money_entry.incoming, SUM(money_entry.amount) AS total, COUNT(*) AS number FROM money_entry JOIN message m ON m.`row` = money_entry.`row` " +
            "WHERE m.binned = 0 AND $OPEN AND money_entry.at >= :from AND money_entry.at < :until AND money_entry.currency = :currency AND money_entry.status = 'DONE' AND $COUNTS_FOR IS NULL GROUP BY money_entry.incoming",
    )
    fun sums(from: Long, until: Long, currency: String, locked: String): Flow<List<SumRow>>
    /** All payments of this amount: see `onePayment`. */
    @Query("$TOLD AND e.amount = :amount AND e.currency = :currency AND e.incoming = :incoming") suspend fun told(amount: Long, currency: String, incoming: Boolean): List<ToldRow>
    @Query("$TOLD AND e.amount IN (:amounts)") suspend fun told(amounts: List<Long>): List<ToldRow>
    @Query(TOLD) suspend fun told(): List<ToldRow>
    /** What this sender wrote since then about the account with these digits, oldest first. */
    @Query("SELECT * FROM message WHERE chat = :chat AND at >= :from AND outgoing = 0 AND instr(insight, :ending) > 0 ORDER BY at, `row`") suspend fun accountMessagesSince(chat: String, ending: String, from: Long): List<MessageRow>
    /** The messages whose payment counts for this account, also when the user said so. */
    @Query("SELECT m.* FROM money_entry e CROSS JOIN message m ON m.`row` = e.`row` WHERE e.account = :account AND m.at >= :from AND m.outgoing = 0 ORDER BY m.at, m.`row`") suspend fun messagesOf(account: String, from: Long): List<MessageRow>
    @Query("UPDATE money_entry SET same = :same WHERE `row` = :row") suspend fun setSame(row: Long, same: Long?)
    /** Money that went out, by messages since then that are not in the bin; also the ones that only the user understood. */
    @Query(
        "SELECT $PAID FROM message m JOIN money_entry e ON e.`row` = m.`row` WHERE m.detail = 'Transaction' AND m.at >= :from AND m.binned = 0 AND $PAYMENT UNION ALL " +
            "SELECT $PAID FROM correction c CROSS JOIN message m ON m.fingerprint = c.fingerprint JOIN money_entry e ON e.`row` = m.`row` WHERE m.detail IS NOT 'Transaction' AND m.at >= :from AND m.binned = 0 AND $PAYMENT",
    )
    suspend fun payments(from: Long): List<PaymentRow>
    /** Also by a message in the bin: this only says which bill was meant, and that stays true. */
    @Query("SELECT EXISTS(SELECT 1 FROM message m JOIN money_entry e ON e.`row` = m.`row` WHERE m.at > :from AND m.at < :until AND e.amount = :amount AND e.currency = :currency AND $PAYMENT)")
    suspend fun paid(amount: Long, currency: String, from: Long, until: Long): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(row: AccountRow)
    @Query("SELECT * FROM account WHERE id = :id") suspend fun account(id: String): AccountRow?
    /** Narrow by the indexed sender first. The book checks the exact account, including wallets and closure notices. */
    @Query("SELECT * FROM message WHERE chat = :chat AND at <= :at AND (at < :at OR `row` < :row) AND outgoing = 0 AND instr(insight, :ending) > 0 ORDER BY at DESC, `row` DESC LIMIT 500")
    suspend fun accountMessages(chat: String, ending: String, at: Long, row: Long): List<MessageRow>
    /** The accounts whose payments, balance or bill come from this chat. */
    @Query(
        "SELECT account FROM message m JOIN money_entry e ON e.`row` = m.`row` WHERE m.conversation = :conversation AND account IS NOT NULL " +
            "UNION SELECT a.id FROM account a JOIN message m ON m.at IN (a.balanceAt, a.dueAt) WHERE m.conversation = :conversation",
    )
    suspend fun accountsOf(conversation: String): List<String>
    @Query("SELECT * FROM account WHERE brand != '' ORDER BY hidden, brand, ending") fun accounts(): Flow<List<AccountRow>>
    /** Wallets without a payment that the user never touched. */
    @Query("SELECT id FROM account WHERE id LIKE '%:wallet' AND userName IS NULL AND hidden = 0 AND userKind IS NULL AND id NOT IN (SELECT account FROM money_entry WHERE account IS NOT NULL)") suspend fun emptyWallets(): List<String>
    @Query("DELETE FROM account WHERE id = :id") suspend fun removeAccount(id: String)
    @Query("SELECT * FROM account WHERE hidden = 1 OR userName IS NOT NULL OR userKind IS NOT NULL") suspend fun chosenAccounts(): List<AccountRow>
    @Query("SELECT * FROM account WHERE brand != ''") suspend fun accountsNow(): List<AccountRow>
    /** Everything the messages said. An account that the user named, hid or gave a kind waits without a brand until a message speaks of it again. */
    @Transaction
    suspend fun clearFacts(id: String? = null) {
        dropAccounts(id)
        clearAccounts(id)
    }
    @Query("DELETE FROM account WHERE (:id IS NULL OR id = :id) AND hidden = 0 AND userName IS NULL AND userKind IS NULL") suspend fun dropAccounts(id: String?)
    @Query(
        "UPDATE account SET brand = '', kind = 'OTHER', balance = NULL, balanceCurrency = NULL, balanceAt = NULL, due = NULL, dueCurrency = NULL, dueAt = NULL, closedAt = NULL, lastAt = NULL, " +
            "paidOut = 0, paidAt = NULL, available = NULL, availableCurrency = NULL, availableAt = NULL WHERE :id IS NULL OR id = :id",
    )
    suspend fun clearAccounts(id: String?)

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(row: CorrectionRow)
    @Query("SELECT * FROM correction WHERE fingerprint = :fingerprint") suspend fun correction(fingerprint: Long): CorrectionRow?
    @Query("SELECT * FROM correction WHERE fingerprint IN (:fingerprints)") suspend fun corrections(fingerprints: List<Long>): List<CorrectionRow>
    @Query("SELECT * FROM correction") suspend fun corrections(): List<CorrectionRow>
    @Query("DELETE FROM correction WHERE fingerprint = :fingerprint") suspend fun removeCorrection(fingerprint: Long)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(row: SavedCorrectionRow)
    @Query("SELECT * FROM saved_correction ORDER BY at DESC") suspend fun saved(): List<SavedCorrectionRow>
    @Query("SELECT * FROM saved_correction ORDER BY at DESC") fun watchSaved(): Flow<List<SavedCorrectionRow>>
    @Query("DELETE FROM saved_correction WHERE id = :id") suspend fun removeSaved(id: String)
}

/** A bill that the user called not paid. [account] = see `AccountId`, [toldAt] = its newest message. */
data class NotPaid(val account: String, val toldAt: Long)

data class PaidLink(val id: String, val paidByFingerprint: Long)

@Dao
interface ReminderDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(row: ReminderRow)
    @Query("SELECT * FROM reminder WHERE zone != :zone AND allDay = 0 AND at IS NOT NULL AND (id LIKE 'trip:%' OR id LIKE 'event:%')")
    suspend fun timedElsewhere(zone: String): List<ReminderRow>
    @Query("SELECT * FROM reminder WHERE id = :id") suspend fun byId(id: String): ReminderRow?
    @Query("SELECT senderKey || ':' || ending AS account, sourceAt AS toldAt FROM reminder WHERE id LIKE 'bill:%' AND doneByUser = 1 AND done = 0 AND deleted = 0 AND senderKey IS NOT NULL AND ending IS NOT NULL AND sourceFingerprint IS NOT NULL")
    fun notPaid(): Flow<List<NotPaid>>
    @Query("SELECT * FROM reminder WHERE substr(id, 1, length(:start)) = :start") suspend fun startingWith(start: String): List<ReminderRow>
    @Query("SELECT * FROM reminder WHERE id = :id AND deleted = 0") fun watch(id: String): Flow<ReminderRow?>
    @Query("SELECT * FROM reminder WHERE deleted = 0") suspend fun now(): List<ReminderRow>
    /** The payments that belong to a reminder. One that was wrong takes no payment away from the real bill. */
    @Query("SELECT id, paidByFingerprint FROM reminder WHERE paidByFingerprint IS NOT NULL AND (deleted = 0 OR doneByUser = 1)") suspend fun links(): List<PaidLink>
    /** Open, or closed by a payment. What the user answered is final. */
    @Query("SELECT * FROM reminder WHERE kind IN ('BILL', 'CARD', 'INSURANCE') AND doneByUser = 0 AND deleted = 0") suspend fun billsNotAnswered(): List<ReminderRow>
    @Query("SELECT * FROM reminder WHERE (deleted = 0 AND sourceFingerprint IS NULL) OR edited = 1 OR doneByUser = 1 OR snoozedUntil IS NOT NULL OR repeat != 'NONE'") suspend fun ofUser(): List<ReminderRow>
    /** Also the ones that ended or were removed, and those that the user made something else. */
    @Query("SELECT * FROM reminder WHERE (kind = 'PARCEL' OR id LIKE 'parcel:%') AND senderKey = :chat AND sourceAt >= :since") suspend fun parcels(chat: String, since: Long): List<ReminderRow>
    /** Who wrote about the parcel with this number, in capitals. */
    @RawQuery suspend fun parcelSenders(query: SupportSQLiteQuery): List<String>
    suspend fun parcelSenders(numbers: List<String>) = parcelSenders(SimpleSQLiteQuery(
        "SELECT DISTINCT senderKey FROM reminder WHERE (kind = 'PARCEL' OR id LIKE 'parcel:%') AND senderKey IS NOT NULL AND (" +
            numbers.joinToString(" OR ") { "instr(upper(parts), ?) > 0" } + ")", numbers.toTypedArray(),
    ))
    /** All journeys of a booking (`bookingId`), also the removed ones. */
    @Query("SELECT * FROM reminder WHERE id LIKE 'trip:%'") suspend fun journeys(): List<ReminderRow>
    @Query("SELECT * FROM reminder WHERE id = :booking OR substr(id, 1, length(:booking) + 1) = :booking || ':'") suspend fun journeys(booking: String): List<ReminderRow>
    @Query("SELECT * FROM reminder WHERE (kind IN ('BILL', 'CARD', 'INSURANCE') OR id LIKE 'bill:%') AND sourceAt >= :since") suspend fun billsSince(since: Long): List<ReminderRow>
    @Query("SELECT * FROM reminder WHERE kind IN ('BILL', 'CARD', 'INSURANCE') AND senderKey = :chat AND at BETWEEN :from AND :until AND done = 0 AND deleted = 0") suspend fun billsBetween(chat: String, from: Long, until: Long): List<ReminderRow>
    /** Candidates only. A substring or a cancellation shared by several journeys is not enough. */
    @Query("SELECT * FROM reminder WHERE id NOT LIKE 'own:%' AND (:deleted IS NULL OR deleted = :deleted) AND (sourceFingerprint = :fingerprint OR instr(parts, CAST(:fingerprint AS TEXT)) > 0)")
    suspend fun withMessage(fingerprint: Long, deleted: Boolean?): List<ReminderRow>
    /** The visits, tables and shows of one sender. */
    @Query("SELECT * FROM reminder WHERE id LIKE 'event:%' AND senderKey = :chat") suspend fun events(chat: String): List<ReminderRow>

    /** What the user took away of the app's own reminders. */
    @Query("SELECT * FROM reminder WHERE deleted = 1 AND id NOT LIKE 'own:%'") suspend fun removed(): List<ReminderRow>
    @Query("DELETE FROM reminder WHERE id = :id") suspend fun remove(id: String)
}
