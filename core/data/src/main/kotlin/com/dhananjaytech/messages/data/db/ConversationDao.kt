package com.dhananjaytech.messages.data.db

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Transaction
import androidx.room.Update
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow

data class NameRow(val id: String, val chat: String, val brand: String?, val participants: String)
data class OpenChat(@Embedded val item: ConversationWithLast, val readThrough: Long?)
data class CategoryTotal(val category: String, val total: Int)
data class CategoryUnread(val category: String, val unread: Int)
data class MarkOfChat(val id: String, val at: Long?, val unread: Int, val category: String, val pinned: Boolean, val muted: Boolean, val code: Boolean)
data class FrequentRow(val chat: String, val address: String, val total: Int)

@Dao
interface ConversationDao {
    @Insert suspend fun insert(rows: List<ConversationRow>)
    @Update suspend fun update(rows: List<ConversationRow>)
    @Update(entity = ConversationRow::class) suspend fun setUnread(rows: List<UnreadOf>)
    @Update(entity = ConversationRow::class) suspend fun setChoices(rows: List<ChoicesOf>)
    @Delete suspend fun remove(rows: List<ConversationRow>)
    @Query("SELECT * FROM conversation WHERE id IN (:ids)") suspend fun rows(ids: List<String>): List<ConversationRow>
    @Query("DELETE FROM conversation") suspend fun clear()

    @Transaction @RawQuery(observedEntities = [ConversationRow::class, MessageRow::class, ContactRow::class, BlockRow::class, DraftRow::class])
    fun paged(query: SupportSQLiteQuery): PagingSource<Int, ConversationWithLast>
    @Transaction @RawQuery(observedEntities = [ConversationRow::class, MessageRow::class, ContactRow::class, BlockRow::class, DraftRow::class])
    fun list(query: SupportSQLiteQuery): Flow<List<ConversationWithLast>>
    // The same snapshot as the unread count. Even a delayed SMS with an earlier date gets a higher sequence.
    @Transaction @RawQuery(observedEntities = [ConversationRow::class, MessageRow::class, ContactRow::class, BlockRow::class, DraftRow::class])
    fun openChat(query: SupportSQLiteQuery): Flow<OpenChat?>
    @RawQuery(observedEntities = [ConversationRow::class, ContactRow::class, ChatState::class])
    fun names(query: SupportSQLiteQuery): PagingSource<Int, NameRow>
    @Transaction @RawQuery suspend fun listNow(query: SupportSQLiteQuery): List<ConversationWithLast>
    @Transaction
    @Query("SELECT * FROM conversation WHERE sim = -2 AND binned = 0 AND category = 'spam' AND (lastAt >= :since OR id IN (SELECT conversation FROM spam_log WHERE at >= :since)) ORDER BY lastAt DESC LIMIT 200")
    fun blockedSince(since: Long): Flow<List<ConversationWithLast>>
    @RawQuery(observedEntities = [ConversationRow::class]) fun count(query: SupportSQLiteQuery): Flow<Int>
    @RawQuery suspend fun ids(query: SupportSQLiteQuery): List<String>
    @RawQuery(observedEntities = [ConversationRow::class, MessageRow::class]) fun marks(query: SupportSQLiteQuery): Flow<List<MarkOfChat>>
    @RawQuery(observedEntities = [ConversationRow::class]) fun watchIds(query: SupportSQLiteQuery): Flow<List<String>>
    @Query("SELECT * FROM conversation WHERE id = :id AND sim = -2 ORDER BY binned LIMIT 1") suspend fun summary(id: String): ConversationRow?
    @Query("SELECT * FROM conversation WHERE id IN (:ids) AND sim = -2") suspend fun summaries(ids: List<String>): List<ConversationRow>
    @Query("SELECT DISTINCT chat FROM conversation WHERE id IN (:ids)") suspend fun chatsOf(ids: List<String>): List<String>
    @Query("SELECT DISTINCT id FROM conversation WHERE chat IN (:chats)") suspend fun idsOf(chats: List<String>): List<String>
    @Query("SELECT DISTINCT id FROM conversation WHERE category IN (:categories)") suspend fun idsIn(categories: Collection<String>): List<String>
    @Query("SELECT DISTINCT id FROM conversation WHERE id LIKE '%/spend-%/%'") suspend fun withSlash(): List<String>

    @Query("SELECT category, SUM(unread) AS unread FROM conversation WHERE sim = :sim AND binned = 0 AND archived = 0 AND unread > 0 GROUP BY category")
    fun unread(sim: Int): Flow<List<CategoryUnread>>

    @Query("SELECT category, SUM(total) AS total FROM conversation WHERE sim = -2 AND binned = 0 AND archived = 0 AND category != 'spam' GROUP BY category")
    fun totals(): Flow<List<CategoryTotal>>

    @Query("SELECT chat, address, COUNT(*) AS total FROM message WHERE outgoing = 1 AND at > :since AND chat LIKE 'tel:%' GROUP BY chat ORDER BY total DESC LIMIT :limit")
    fun frequent(since: Long, limit: Int): Flow<List<FrequentRow>>
}
