package com.dhananjaytech.messages.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** Everything the user made or chose, and the small lookup tables. */
@Dao
interface UserDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(state: ChatState)
    @Query("SELECT * FROM chat_state WHERE conversation = :id") suspend fun state(id: String): ChatState?
    @Query("SELECT * FROM chat_state WHERE conversation IN (:ids)") suspend fun states(ids: List<String>): List<ChatState>
    @Query("DELETE FROM chat_state WHERE conversation = :id") suspend fun removeState(id: String)
    @Query("UPDATE chat_state SET chat = substr(conversation, 1, instr(conversation, '/spend-') - 1) WHERE conversation LIKE '%/spend-%/%'") suspend fun placeSlashes()
    @Query("SELECT * FROM chat_state WHERE chat IN (:chats)") suspend fun statesOfChats(chats: List<String>): List<ChatState>
    @Query("DELETE FROM chat_state WHERE chat IN (:chats)") suspend fun removeStatesOfChats(chats: List<String>)
    @Query("SELECT * FROM chat_state WHERE pinned = 1 OR muted = 1 OR archivedAt IS NOT NULL OR movedTo IS NOT NULL") suspend fun chosenStates(): List<ChatState>
    @Query("SELECT * FROM chat_state WHERE movedTo = :category") suspend fun statesMovedTo(category: String): List<ChatState>
    @Query("SELECT * FROM chat_state WHERE conversation = :id") fun watchState(id: String): Flow<ChatState?>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(draft: DraftRow)
    @Query("DELETE FROM draft WHERE conversation = :id") suspend fun removeDraft(id: String)
    @Query("SELECT * FROM draft WHERE conversation = :id") suspend fun draft(id: String): DraftRow?
    @Query("SELECT * FROM draft WHERE conversation IN (:ids)") suspend fun drafts(ids: List<String>): List<DraftRow>
    @Query("SELECT * FROM draft") suspend fun allDrafts(): List<DraftRow>
    @Query("SELECT * FROM draft WHERE conversation = :id") fun watchDraft(id: String): Flow<DraftRow?>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putCategories(rows: List<CategoryRow>)
    @Query("SELECT * FROM category ORDER BY position") suspend fun categories(): List<CategoryRow>
    @Query("SELECT * FROM category ORDER BY position") fun watchCategories(): Flow<List<CategoryRow>>
    @Query("DELETE FROM category WHERE id = :id") suspend fun removeCategory(id: String)
    @Query("DELETE FROM category") suspend fun clearCategories()

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(rule: RuleRow)
    @Query("SELECT * FROM sort_rule ORDER BY position DESC") suspend fun rules(): List<RuleRow>
    @Query("SELECT * FROM sort_rule ORDER BY position DESC") fun watchRules(): Flow<List<RuleRow>>
    @Query("DELETE FROM sort_rule WHERE id = :id") suspend fun removeRule(id: String)
    @Query("DELETE FROM sort_rule") suspend fun clearRules()

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(rule: BlockRow)
    @Query("SELECT * FROM block_rule ORDER BY at DESC") suspend fun blocks(): List<BlockRow>
    @Query("SELECT * FROM block_rule ORDER BY at DESC") fun watchBlocks(): Flow<List<BlockRow>>
    @Query("DELETE FROM block_rule WHERE id = :id") suspend fun removeBlock(id: String)
    @Query("DELETE FROM block_rule") suspend fun clearBlocks()

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(log: SpamLogRow)
    @Query("DELETE FROM spam_log WHERE conversation = :id") suspend fun removeSpamLog(id: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putThreads(rows: List<ThreadRow>)
    @Query("SELECT * FROM thread") suspend fun threads(): List<ThreadRow>
    @Query("SELECT * FROM thread WHERE threadId = :id") suspend fun thread(id: Long): ThreadRow?
    @Query("SELECT threadId FROM thread WHERE chat IN (:chats)") suspend fun threadsOf(chats: List<String>): List<Long>
    @Query("SELECT * FROM thread WHERE chat = :chat LIMIT 1") suspend fun threadOf(chat: String): ThreadRow?

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putContacts(rows: List<ContactRow>)
    @Query("SELECT * FROM contact") suspend fun contacts(): List<ContactRow>
    @Query("DELETE FROM contact WHERE `key` IN (:keys)") suspend fun removeContacts(keys: List<String>)
    @Query("SELECT * FROM contact WHERE searchName LIKE :start || '%' OR searchName LIKE '% ' || :start || '%' OR (:digits != '' AND `key` LIKE '%' || :digits || '%') ORDER BY name LIMIT :limit")
    suspend fun searchContacts(start: String, digits: String, limit: Int): List<ContactRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(row: RecentSearchRow)
    @Query("SELECT text FROM recent_search ORDER BY at DESC LIMIT 10") fun recentSearches(): Flow<List<String>>
    @Query("DELETE FROM recent_search") suspend fun clearRecent()

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(row: MetaRow)
    @Query("DELETE FROM meta WHERE `key` = :key") suspend fun removeMeta(key: String)
    @Query("SELECT value FROM meta WHERE `key` = :key") suspend fun meta(key: String): String?
    @Query("SELECT value FROM meta WHERE `key` = :key") fun watchMeta(key: String): Flow<String?>

    @Query("SELECT EXISTS(SELECT 1 FROM mark)") suspend fun hasMarks(): Boolean
    @Query("SELECT * FROM mark WHERE fingerprint IN (:fingerprints)") suspend fun marks(fingerprints: List<Long>): List<MarkRow>
    @Delete suspend fun removeMarks(rows: List<MarkRow>)

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(row: UnreadableRow)
    @Query("SELECT * FROM unreadable ORDER BY at DESC") suspend fun unreadable(): List<UnreadableRow>
    @Query("SELECT * FROM unreadable ORDER BY at DESC") fun watchUnreadable(): Flow<List<UnreadableRow>>
    @Query("DELETE FROM unreadable WHERE source = :source AND providerId = :id") suspend fun removeUnreadable(source: Int, id: Long)
    @Query("DELETE FROM unreadable") suspend fun clearUnreadable()
}
