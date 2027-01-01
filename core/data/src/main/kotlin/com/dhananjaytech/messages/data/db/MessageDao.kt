package com.dhananjaytech.messages.data.db

import androidx.paging.PagingSource
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Update
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow

/** The few columns needed to compare our index with Android's store. */
data class LightRow(
    val row: Long, val providerId: Long, val at: Long, val sentAt: Long, val threadId: Long,
    val read: Boolean, val outgoing: Boolean, val state: String, val conversation: String,
    val waiting: String?, val keep: Boolean, val sim: Int,
)

/** What sorting needs, without the insight JSON. */
data class SortInput(
    val row: Long, val address: String, val body: String, val outgoing: Boolean, val chat: String, val conversation: String,
    val category: String, val sim: Int, val kind: String?, val fallback: String, val confidence: Float, val spend: String?,
    val ruleWhy: String?, val moved: String?,
)

/** How many messages one side has, the highest id, and the ids of the unread ones, with commas between them. */
data class Numbers(val total: Int, val newest: Long, val unread: String) {
    operator fun minus(o: Numbers) = Gap(total - o.total, newest - o.newest, if (unread == o.unread) emptySet() else (ids(unread) to ids(o.unread)).let { (a, b) -> (a - b) + (b - a).map { -it } })
    private fun ids(text: String) = text.split(',').mapNotNullTo(HashSet()) { it.toLongOrNull() }
}
/** By how much two sides differ. [unread] = what is unread on one side only; below zero = on the second one. */
data class Gap(val total: Int, val newest: Long, val unread: Set<Long>)
/** Enough to find what belongs to a message. */
data class RefRow(val row: Long, val fingerprint: Long, val conversation: String, val source: Int, val providerId: Long, val outbox: Long?, val detail: String?, val sim: Int)
data class PlaceRow(val conversation: String, val fingerprint: Long, val source: Int, val providerId: Long, val outbox: Long?)
/** The messages of one chat, one SIM and one side of the bin. [heardAt] = the newest incoming one, [sent] = how many the user wrote. */
data class GroupCount(val id: String, val binned: Boolean, val sim: Int, val total: Int, val unread: Int, val lastAt: Long, val firstAt: Long, val heardAt: Long?, val sent: Int, val lastRow: Long)
/** When the message that leaves the bin first came there. */
data class BinnedSince(val conversation: String, val sim: Int, val since: Long?)
/** A message that the AI model has not read. */
data class UnreadByModel(val row: Long, val at: Long)
/** Only these two columns change, so no index does. */
data class ReadingOf(val row: Long, val model: Int, @ColumnInfo(name = "model_reading") val modelReading: String?)
data class SenderRow(val conversation: String, val address: String)
data class SentRow(val source: Int, val providerId: Long)
data class Flips(val conversation: String, val sim: Int, val total: Int)
data class FlagRow(
    val row: Long, val source: Int, val providerId: Long, val at: Long, val chat: String, val conversation: String, val read: Boolean,
    val starred: Boolean, val moved: String?, val binned: Boolean, val binnedAt: Long?, val purgeAt: Long?,
)

private const val FOR_MODEL = "model != :model AND outgoing = 0 AND source != 2 AND TRIM(body) != '' " +
    "AND (kind IS NOT 'PERSONAL' OR NOT EXISTS (SELECT 1 FROM contact WHERE `key` = message.chat))"
private const val SORT = "`row`, address, body, outgoing, chat, conversation, category, sim, kind, fallback, confidence, spend, ruleWhy, moved"
private const val FLAGS = "`row`, source, providerId, at, chat, conversation, read, starred, moved, binned, binnedAt, purgeAt"

/** The message's own category, whatever its chat, a rule or the user says. */
private const val OWN = "(CASE WHEN kind IN ('SPAM', 'SCAM') THEN 'spam' ELSE fallback END)"
private const val PERSON = "(chat LIKE 'tel:%' OR chat LIKE 'g:%' OR chat LIKE 'mail:%' OR chat LIKE 'num:%')"

/** So many codes are read at once. */
internal const val CODES = 50

/**
 * What automatic deleting may take. In doubt a message stays: not from a person's chat unless the message itself is of
 * that category, nothing the user starred, restored or moved, and nothing the engine was not sure about. "Spam" said by
 * the user is the one correction that counts, because it asks for exactly this.
 */
private const val AUTOMATIC = "binned = 0 AND starred = 0 AND kept = 0 AND moved IS NULL AND outgoing = 0 AND source != 2 AND category != 'personal' " +
    "AND (confidence >= 0.6 OR ruleWhy IS NOT NULL) " +
    "AND ($OWN = category OR NOT $PERSON) AND (ruleWhy IS NULL OR (ruleWhy NOT LIKE '%\"NOT_SURE\"%' AND (category = 'spam' OR ruleWhy NOT LIKE '%\"CORRECTION\"%'))) " +
    "AND NOT EXISTS (SELECT 1 FROM chat_state s WHERE s.conversation = message.conversation AND s.movedTo IS NOT NULL)"
/** Not in a locked chat; `:locked` comes from `Cover.text`. */
private const val OPEN = "(:locked = '' OR instr(:locked, char(10) || conversation || char(10)) = 0)"
private val NEWEST_ROW = SimpleSQLiteQuery("SELECT COALESCE((SELECT seq FROM sqlite_sequence WHERE name = 'message'), 0)")
private const val CLEAN = "category = :category AND (at < :before OR offerExpiresAt < :expiredBefore) AND $AUTOMATIC"
private const val CODE = "hasCode = 1 AND kind = 'OTP' AND category = 'otp' AND $AUTOMATIC"

@Dao
interface MessageDao {
    /** With their own row numbers, see [newestRow]: to ask SQLite for them costs two more statements for each message. */
    @Insert suspend fun insert(rows: List<MessageRow>)
    /** The highest row number that was ever given. */
    @RawQuery suspend fun value(query: SupportSQLiteQuery): Long
    suspend fun newestRow(): Long = value(NEWEST_ROW)
    @Query("SELECT providerId FROM message WHERE source = :source AND providerId IN (:ids)") suspend fun there(source: Int, ids: List<Long>): List<Long>
    @Update suspend fun update(rows: List<MessageRow>)
    @Insert suspend fun insertText(texts: List<MessageText>)
    @Query("DELETE FROM message_fts") suspend fun clearText()
    @Query("DELETE FROM message WHERE NOT (starred OR binned OR kept OR moved IS NOT NULL OR outbox IS NOT NULL)") suspend fun clearRebuildable()
    @Query("DELETE FROM message_fts WHERE rowid IN (:rows)") suspend fun deleteText(rows: List<Long>)
    @Query("INSERT OR REPLACE INTO mark(fingerprint, source, sim, seal, starred, binned, binnedAt, purgeAt, kept, moved) SELECT fingerprint, source, sim, seal, starred, binned, binnedAt, purgeAt, kept, moved FROM message WHERE `row` IN (:rows) AND (starred OR binned OR kept OR moved IS NOT NULL)")
    suspend fun saveMarks(rows: List<Long>)
    @Query("DELETE FROM message WHERE `row` IN (:rows)") suspend fun deleteRows(rows: List<Long>)

    @Query("SELECT `row`, providerId, at, sentAt, threadId, read, outgoing, state, conversation, waiting, sim, (starred OR binned OR kept OR moved IS NOT NULL OR outbox IS NOT NULL) AS keep FROM message WHERE source = :source")
    suspend fun light(source: Int): List<LightRow>
    @Query("SELECT `row`, providerId, at, sentAt, threadId, read, outgoing, state, conversation, waiting, sim, (starred OR binned OR kept OR moved IS NOT NULL OR outbox IS NOT NULL) AS keep FROM message WHERE source = :source AND providerId IN (:ids)")
    suspend fun light(source: Int, ids: List<Long>): List<LightRow>
    /** From indexes, without a row. A sent message is always read. */
    @Query("SELECT (SELECT COUNT(*) FROM message WHERE source = :source AND providerId > 0) AS total, (SELECT COALESCE(MAX(providerId), 0) FROM message WHERE source = :source) AS newest, COALESCE(GROUP_CONCAT(providerId), '') AS unread FROM message WHERE read = 0 AND source = :source")
    suspend fun numbers(source: Int): Numbers
    /** What Android may have changed without another number: texts that were sent since then, and picture messages that wait. */
    @Query("SELECT source, providerId FROM message WHERE at > :since AND outgoing = 1 AND source != 2 AND providerId > 0 UNION SELECT source, providerId FROM message WHERE source = 1 AND providerId > 0 AND waiting IS NOT NULL")
    suspend fun mayHaveChanged(since: Long): List<SentRow>
    /** The other rows of one text that went to several people as single SMS. */
    @Query("SELECT * FROM message WHERE chat = :chat AND at = :at AND body = :body AND outgoing = 1 AND source = 0 AND sim = :sim") suspend fun sameSending(chat: String, at: Long, body: String, sim: Int): List<MessageRow>
    /** The same, whatever their time: see `Indexer.sameSending`. */
    @Query("SELECT * FROM message WHERE chat = :chat AND body = :body AND outgoing = 1 AND source = 0 AND sim = :sim") suspend fun sendings(chat: String, body: String, sim: Int): List<MessageRow>
    @Query("SELECT COUNT(*) FROM message") suspend fun total(): Int
    @Query("SELECT * FROM message WHERE fingerprint = :fingerprint") suspend fun byFingerprint(fingerprint: Long): List<MessageRow>
    @Query("SELECT * FROM message WHERE fingerprint IN (:fingerprints)") suspend fun byFingerprints(fingerprints: List<Long>): List<MessageRow>
    @Query("SELECT * FROM message WHERE `row` = :row") suspend fun byRow(row: Long): MessageRow?
    @Query("SELECT * FROM message WHERE `row` IN (:rows)") suspend fun byRows(rows: List<Long>): List<MessageRow>
    @Query("SELECT * FROM message WHERE source = :source AND providerId = :id") suspend fun byProvider(source: Int, id: Long): MessageRow?
    @Query("SELECT `row` FROM message WHERE outbox IN (:ids)") suspend fun rowsOfOutbox(ids: List<Long>): List<Long>
    @Query("SELECT * FROM message WHERE outbox = :id") suspend fun byOutbox(id: Long): MessageRow?
    @Query("SELECT `row`, fingerprint, conversation, source, providerId, outbox, detail, sim FROM message WHERE source = :source AND providerId IN (:ids)") suspend fun refs(source: Int, ids: List<Long>): List<RefRow>
    @Query("SELECT `row`, fingerprint, conversation, source, providerId, outbox, detail, sim FROM message WHERE outbox IN (:ids)") suspend fun refsOfOutbox(ids: List<Long>): List<RefRow>
    @Query("SELECT * FROM message WHERE source = :source AND providerId = :id") fun watchProvider(source: Int, id: Long): Flow<MessageRow?>
    /** A message that goes out at once has no row of `outbox`; the young ones count too. An old one can stay "on its way" for ever. */
    @Query("SELECT EXISTS(SELECT 1 FROM message WHERE outbox >= 0 AND state IN ('HELD', 'SENDING')) OR EXISTS(SELECT 1 FROM message WHERE at > :since AND state IN ('HELD', 'SENDING'))")
    fun isSending(since: Long): Flow<Boolean>
    @Query("SELECT * FROM message WHERE outbox = :id") fun watchOutbox(id: Long): Flow<MessageRow?>
    /** Rows whose Android id is gone; they wait to be matched with the same message under a new id. */
    @Query("SELECT * FROM message WHERE source IN (0, 1) AND providerId < 0") suspend fun parked(): List<MessageRow>
    @Query("UPDATE message SET providerId = -`row` WHERE `row` IN (:rows)") suspend fun park(rows: List<Long>)

    @Query("SELECT * FROM message WHERE source = :source AND providerId IN (:ids)") suspend fun byProviders(source: Int, ids: List<Long>): List<MessageRow>
    @Query("UPDATE message SET read = :read WHERE `row` IN (:rows)") suspend fun setRead(rows: List<Long>, read: Boolean)
    @Query("UPDATE message SET state = :state, error = :error WHERE `row` = :row") suspend fun setState(row: Long, state: String, error: String?)
    @Query("UPDATE message SET waiting = :waiting WHERE `row` = :row") suspend fun setWaiting(row: Long, waiting: String?)
    @Query("UPDATE message SET threadId = :thread, engine = -1 WHERE `row` = :row") suspend fun setThread(row: Long, thread: Long)
    /** Also when nothing changes: every list that shows these messages is then drawn again. */
    @Query("UPDATE message SET refused = :refused WHERE source = 1 AND providerId IN (:ids) AND waiting IS NOT NULL") suspend fun setRefused(ids: List<Long>, refused: Boolean)
    @Query("UPDATE message SET at = :at, sentAt = :sentAt, state = :state, fingerprint = :fingerprint WHERE `row` = :row") suspend fun setTime(row: Long, at: Long, sentAt: Long, state: String, fingerprint: Long)
    @Query("UPDATE message SET spend = :spend WHERE `row` IN (:rows)") suspend fun setSpend(rows: List<Long>, spend: String?)
    @Query("SELECT conversation, fingerprint, source, providerId, outbox FROM message WHERE fingerprint IN (:fingerprints)") suspend fun places(fingerprints: List<Long>): List<PlaceRow>
    @Query("SELECT fingerprint FROM message WHERE fingerprint IN (:fingerprints) AND binned = 0") suspend fun notBinned(fingerprints: List<Long>): List<Long>
    @Query("SELECT DISTINCT chat FROM message WHERE detail = :detail AND at >= :since AND outgoing = 0") suspend fun chatsAbout(detail: String, since: Long): List<String>
    /** Messages with these details, for example "Bill"; of one sender or of all. Also the ones in the bin. */
    @Query("SELECT * FROM message WHERE detail = :detail AND at >= :since AND outgoing = 0 AND (:chat IS NULL OR chat = :chat)") suspend fun about(detail: String, chat: String?, since: Long): List<MessageRow>
    /** Messages of all senders that say that a parcel came or went back. */
    @Query("SELECT * FROM message WHERE detail = 'Parcel' AND at >= :since AND outgoing = 0 AND (instr(insight, '\"DELIVERED\"') > 0 OR instr(insight, '\"RETURNED\"') > 0)") suspend fun parcelEnds(since: Long): List<MessageRow>
    @Query("SELECT * FROM message WHERE chat = :chat AND kind = 'TRANSACTION'") suspend fun paymentsOf(chat: String): List<MessageRow>
    /** Payments of all senders with one of these names in the lists. */
    @Query("SELECT m.* FROM money_entry e CROSS JOIN message m ON m.`row` = e.`row` WHERE e.counterparty IN (:names)") suspend fun paymentsTo(names: List<String>): List<MessageRow>
    /** Payments that a correction reaches. Their message can have another name than the lists. */
    @Query("SELECT m.* FROM money_entry e CROSS JOIN message m ON m.`row` = e.`row` WHERE e.corrected = 1") suspend fun paymentsCorrected(): List<MessageRow>
    @Query("UPDATE message SET starred = :starred WHERE `row` IN (:rows)") suspend fun setStarred(rows: List<Long>, starred: Boolean)
    @Query("UPDATE message SET binned = 1, binnedAt = :at, purgeAt = :purgeAt WHERE `row` IN (:rows)") suspend fun bin(rows: List<Long>, at: Long, purgeAt: Long)
    @Query("UPDATE message SET seal = :seal WHERE `row` = :row") suspend fun setSeal(row: Long, seal: String)
    /** Only a person restores. */
    @Query("UPDATE message SET binned = 0, binnedAt = NULL, purgeAt = NULL, kept = 1 WHERE `row` IN (:rows)") suspend fun unbin(rows: List<Long>)
    @Query("UPDATE message SET moved = :to WHERE `row` IN (:rows)") suspend fun setMoved(rows: List<Long>, to: String?)
    @Query("UPDATE message SET category = :category, conversation = :conversation, ruleWhy = :why WHERE `row` = :row")
    suspend fun setPlace(row: Long, category: String, conversation: String, why: String?)
    @Query("UPDATE message SET category = :category, conversation = :conversation, ruleWhy = :why WHERE `row` IN (:rows)")
    suspend fun setPlaces(rows: List<Long>, category: String, conversation: String, why: String?)
    @Query("UPDATE message SET category = :category, ruleWhy = :why WHERE `row` IN (:rows)") suspend fun setReason(rows: List<Long>, category: String, why: String)
    @Query("UPDATE message SET category = :category WHERE conversation IN (:conversations) AND category != :category")
    suspend fun setCategoryOfChats(conversations: List<String>, category: String)
    @Query("UPDATE message SET category = :category WHERE `row` IN (:rows)") suspend fun setCategory(rows: List<Long>, category: String)
    @Query("UPDATE message SET engine = -1") suspend fun markAllStale()

    /** [sim] = `SimKey`, here and in the next one. */
    @Query("SELECT $FLAGS FROM message WHERE conversation IN (:conversations) AND binned = :binned AND (:sim = ${SimKey.ANY} OR sim = :sim)")
    suspend fun flagsOf(conversations: List<String>, binned: Boolean, sim: Int = SimKey.ANY): List<FlagRow>
    @Query("SELECT $FLAGS FROM message WHERE conversation IN (:conversations) AND binned = 0 AND read = 0 AND (:sim = ${SimKey.ANY} OR sim = :sim)")
    suspend fun unreadOf(conversations: List<String>, sim: Int = SimKey.ANY): List<FlagRow>
    @Query("SELECT $FLAGS FROM message WHERE conversation = :id AND binned = 0 AND read = 0 AND outgoing = 0 AND waiting IS NULL AND `row` <= :through")
    suspend fun unreadThrough(id: String, through: Long): List<FlagRow>
    @Query("SELECT $FLAGS FROM message WHERE chat IN (:chats) AND (moved IS NOT NULL OR binned = 1)") suspend fun flagsOfChats(chats: List<String>): List<FlagRow>
    @Query("UPDATE message SET moved = NULL WHERE conversation = :conversation AND moved IS NOT NULL") suspend fun clearMoved(conversation: String)
    @Query("UPDATE message SET moved = NULL WHERE chat IN (:chats) AND moved IS NOT NULL") suspend fun clearMovedOfChats(chats: List<String>)
    @Query("UPDATE message SET moved = :to WHERE conversation = :conversation AND outgoing = 0") suspend fun setMovedOf(conversation: String, to: String)
    @Query("SELECT DISTINCT fallback FROM message WHERE conversation = :conversation") suspend fun fallbacksOf(conversation: String): List<String>
    @Query("SELECT DISTINCT kind FROM message WHERE conversation = :conversation AND kind IS NOT NULL") suspend fun kindsOf(conversation: String): List<String>
    @Query("SELECT address FROM message WHERE chat = :chat LIMIT 1") suspend fun addressOf(chat: String): String?
    @Query("SELECT brandName FROM message WHERE conversation = :conversation AND brandName IS NOT NULL LIMIT 1") suspend fun brandOf(conversation: String): String?
    @Query("SELECT $FLAGS FROM message WHERE `row` IN (:rows)") suspend fun flags(rows: List<Long>): List<FlagRow>

    @Query("SELECT $SORT FROM message WHERE chat IN (:chats)") suspend fun sortInputs(chats: List<String>): List<SortInput>
    /** The groups in which the people of these chats write. */
    @Query("SELECT DISTINCT chat FROM message WHERE chat >= 'g:' AND chat < 'g;' AND outgoing = 0 AND (address IN (:chats) OR address IN (SELECT address FROM message WHERE chat IN (:chats)))")
    suspend fun groupsOf(chats: List<String>): List<String>
    @Query("SELECT $SORT FROM message WHERE `row` > :after ORDER BY `row` LIMIT :limit") suspend fun sortInputs(after: Long, limit: Int): List<SortInput>
    @Query("SELECT $SORT FROM message WHERE conversation = :conversation AND outgoing = 0 AND binned = 0 AND (:sim = ${SimKey.ANY} OR sim = :sim) ORDER BY at DESC, `row` DESC LIMIT 1")
    suspend fun newestIncoming(conversation: String, sim: Int = SimKey.ANY): SortInput?
    @Query("UPDATE message SET engine = -1 WHERE chat IN (:chats)") suspend fun markStale(chats: List<String>)
    @Query("UPDATE message SET engine = -1 WHERE threadId IN (:threads)") suspend fun markStaleOfThreads(threads: List<Long>): Int
    /** Also the ones that have only a draft. */
    @Query("SELECT conversation FROM message UNION SELECT conversation FROM draft") suspend fun allConversations(): List<String>
    @Query("SELECT category FROM message WHERE chat = :chat ORDER BY at DESC LIMIT 1") suspend fun newestCategory(chat: String): String?
    @Query("SELECT $SORT FROM message WHERE spend = :spend") suspend fun sortInputsOfSpend(spend: String): List<SortInput>
    @Query("SELECT $SORT FROM message WHERE kind IN ('SPAM', 'SCAM')") suspend fun sortInputsOfBadKinds(): List<SortInput>
    @Query("SELECT $SORT FROM message WHERE category = :category") suspend fun sortInputsOfCategory(category: String): List<SortInput>
    @Query("SELECT $SORT FROM message WHERE `row` IN (:rows)") suspend fun sortInputsOf(rows: List<Long>): List<SortInput>
    @Query("SELECT `row` FROM message WHERE moved = :category") suspend fun rowsMovedTo(category: String): List<Long>
    /** Sends a value after every change of the message table. */
    @Query("SELECT MAX(`row`) FROM message") fun watchAny(): Flow<Long?>
    @RawQuery suspend fun sortInputs(query: SupportSQLiteQuery): List<SortInput>
    @RawQuery suspend fun rows(query: SupportSQLiteQuery): List<MessageRow>
    @RawQuery suspend fun flags(query: SupportSQLiteQuery): List<FlagRow>
    @RawQuery suspend fun places(query: SupportSQLiteQuery): List<PlaceRow>
    @RawQuery suspend fun number(query: SupportSQLiteQuery): Int

    /** Rows that must be read again, newest first. */
    @Query("SELECT `row` FROM message WHERE engine = -1 AND source != 2 ORDER BY at DESC, `row` DESC") suspend fun marked(): List<Long>
    /** The next rows of a new engine, newest first, after the place ([at], [row]). */
    @Query("SELECT * FROM message WHERE at <= :at AND (at < :at OR `row` < :row) AND source != 2 ORDER BY at DESC, `row` DESC LIMIT :limit")
    suspend fun older(at: Long, row: Long, limit: Int): List<MessageRow>
    @Query("SELECT COUNT(*) FROM message WHERE at <= :at") suspend fun countUntil(at: Long): Int

    /** For at most one page, sort only the new rows. */
    @Query("SELECT `row`, at FROM message NOT INDEXED WHERE `row` > :from AND `row` <= :top AND $FOR_MODEL ORDER BY at DESC, `row` DESC")
    suspend fun newForModel(from: Long, top: Long, model: Int): List<UnreadByModel>

    /** A fixed upper bound keeps arrivals for the next pass. The cursor also orders equal timestamps.
     * Unary + keeps SQLite on the date index instead of sorting the entire row range on every page. */
    @Query("SELECT `row`, at FROM message WHERE at <= :at AND (at < :at OR `row` < :row) " +
        "AND +`row` > :from AND +`row` <= :top AND $FOR_MODEL " +
        "AND (:sure IS NULL OR (confidence >= :threshold) = :sure) ORDER BY at DESC, `row` DESC LIMIT :limit")
    suspend fun unreadByModel(from: Long, top: Long, model: Int, at: Long, row: Long, sure: Boolean?, threshold: Float, limit: Int): List<UnreadByModel>
    @Update(entity = MessageRow::class) suspend fun setReadings(rows: List<ReadingOf>)

    // The inbox rows, see `ChatRows`
    @Query(
        "SELECT g.*, (SELECT MAX(l.`row`) FROM message l WHERE l.conversation = g.id AND l.binned = g.binned AND l.at = g.lastAt AND l.sim = g.sim) AS lastRow FROM (" +
            "SELECT conversation AS id, binned, sim, COUNT(*) AS total, SUM(read = 0) AS unread, MAX(at) AS lastAt, MIN(at) AS firstAt, MAX(CASE WHEN outgoing = 0 THEN at END) AS heardAt, SUM(outgoing) AS sent " +
            "FROM message WHERE conversation IN (:ids) GROUP BY conversation, binned, sim) g",
    )
    suspend fun groups(ids: List<String>): List<GroupCount>
    /** Not a column of [groups]: that one reads only the index, and this one the messages, but only those in the bin. */
    @Query("SELECT conversation, sim, MIN(binnedAt) AS since FROM message WHERE conversation IN (:ids) AND binned = 1 GROUP BY conversation, sim") suspend fun binnedSince(ids: List<String>): List<BinnedSince>
    /** Who wrote in these chats; of each chat the one who wrote last comes first. */
    @Query("SELECT conversation, address FROM message WHERE conversation IN (:ids) AND outgoing = 0 GROUP BY conversation, address ORDER BY conversation, MAX(at) DESC, address")
    suspend fun senders(ids: List<String>): List<SenderRow>
    @Query("SELECT address FROM message WHERE conversation = :id ORDER BY at DESC, `row` DESC LIMIT 1") suspend fun newestAddress(id: String): String?
    /** How many of these messages are not yet [read] (or not yet unread), by chat and SIM. In the bin nothing counts as unread. */
    @Query("SELECT conversation, sim, COUNT(*) AS total FROM message WHERE `row` IN (:rows) AND read != :read AND binned = 0 GROUP BY conversation, sim") suspend fun flips(rows: List<Long>, read: Boolean): List<Flips>
    @Query("SELECT DISTINCT conversation FROM message WHERE chat IN (:chats)") suspend fun conversationsOf(chats: List<String>): List<String>
    @Query("SELECT DISTINCT conversation FROM message WHERE `row` IN (:rows)") suspend fun conversationsOfRows(rows: List<Long>): List<String>

    // Lists
    /** For the search, which also asks for names and for the archive. */
    @RawQuery(observedEntities = [MessageRow::class, ContactRow::class, ChatState::class]) fun watchCount(query: SupportSQLiteQuery): Flow<Int>
    @Query("SELECT * FROM message WHERE conversation = :id AND binned = :binned ORDER BY at DESC, `row` DESC")
    fun ofConversation(id: String, binned: Boolean): PagingSource<Int, MessageRow>
    @Query("SELECT * FROM message WHERE starred = 1 AND binned = 0 AND conversation NOT LIKE '~%' AND $OPEN ORDER BY at DESC, `row` DESC") fun starred(locked: String): PagingSource<Int, MessageRow>
    @Query("SELECT COUNT(*) FROM message WHERE conversation = :id AND binned = :binned AND (at > :at OR (at = :at AND `row` > :row))")
    suspend fun countNewer(id: String, binned: Boolean, at: Long, row: Long): Int
    @Query("SELECT * FROM message WHERE source = 2") suspend fun outboxRows(): List<MessageRow>
    @Query("SELECT * FROM message WHERE hasCode = 1 AND kind = 'OTP' AND category != 'spam' AND binned = 0 AND outgoing = 0 AND at > :since AND (:sim = -2 OR sim = :sim) AND $OPEN " +
        // The end of a code, as `RealHome.ends` has it: old ones must not push a good one out of the list.
        "AND (CASE WHEN :ms IS NULL THEN COALESCE(codeExpiresAt, at + :usualMs) ELSE MIN(COALESCE(codeExpiresAt, at + :ms), at + :ms) END) > :now ORDER BY at DESC, `row` DESC LIMIT $CODES")
    fun codes(since: Long, now: Long, ms: Long?, usualMs: Long, sim: Int, locked: String): Flow<List<MessageRow>>
    @Query("SELECT * FROM message WHERE kind = 'TRANSACTION' AND binned = 0 AND (detail IS NULL OR detail != 'Transaction') AND fingerprint NOT IN (SELECT fingerprint FROM correction) AND $OPEN ORDER BY at DESC LIMIT 200")
    fun notRecognised(locked: String): Flow<List<MessageRow>>

    // Cleaning
    /** Moves the end of every bin entry: another bin time was chosen, or the clock was set. */
    @Query("UPDATE message SET purgeAt = MAX(purgeAt + :by, :notBefore) WHERE binned = 1") suspend fun shiftPurge(by: Long, notBefore: Long)
    @Query("UPDATE message SET purgeAt = :at WHERE `row` IN (:rows) AND binned = 1") suspend fun setPurgeAt(rows: List<Long>, at: Long)
    @Query("SELECT $FLAGS FROM message WHERE binned = 1 AND purgeAt <= :now ORDER BY purgeAt LIMIT :limit") suspend fun toPurge(now: Long, limit: Int): List<FlagRow>
    @Query("SELECT $FLAGS FROM message WHERE binned = 1") suspend fun allBinned(): List<FlagRow>
    @Query("SELECT $FLAGS FROM message WHERE $CODE AND at < :before") suspend fun oldCodes(before: Long): List<FlagRow>
    @Query("SELECT MIN(at) FROM message WHERE $CODE") suspend fun oldestCode(): Long?
    @Query("SELECT $FLAGS FROM message WHERE $CLEAN") suspend fun due(category: String, before: Long?, expiredBefore: Long?): List<FlagRow>
    @Query("SELECT COUNT(*) FROM message WHERE $CLEAN") fun countDue(category: String, before: Long?, expiredBefore: Long?): Flow<Int>
}
