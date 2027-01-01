package com.dhananjaytech.messages.data.repo

import androidx.paging.LoadState
import androidx.paging.LoadStates
import androidx.paging.PagingData
import androidx.paging.PagingConfig
import androidx.sqlite.db.SimpleSQLiteQuery
import com.dhananjaytech.messages.data.db.SimKey
import com.dhananjaytech.messages.data.search.SearchText
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.Folder
import com.dhananjaytech.messages.model.RuleCondition
import com.dhananjaytech.messages.model.SearchQuery
import com.dhananjaytech.messages.model.SimFilter
import com.dhananjaytech.messages.model.SortRule

internal fun SimFilter.key(): Int = when (this) {
    SimFilter.All -> SimKey.ANY
    is SimFilter.One -> simId.value
    SimFilter.Unknown -> SimKey.UNKNOWN
}

/** Builds the queries that depend on what the user chose. Every value is bound; only fixed text is joined. */
internal object Queries {
    val LIST = PagingConfig(pageSize = 40, prefetchDistance = 40, initialLoadSize = 80, enablePlaceholders = false)
    /** Placeholders, so that a jump to an old search hit does not load everything in between. */
    val CHAT = PagingConfig(pageSize = 50, prefetchDistance = 50, initialLoadSize = 100, enablePlaceholders = true, jumpThreshold = 300)

    const val MARK_COLUMNS = "id, CASE WHEN lastRow IS NOT NULL THEN lastAt END AS at, unread, category, pinned, muted, COALESCE((SELECT m.detail = 'Otp' FROM message m WHERE m.`row` = lastRow), 0) AS code"

    fun conversations(f: ConversationFilter, columns: String = "*", limit: Int? = null): SimpleSQLiteQuery {
        val where = StringBuilder("sim = ? AND binned = ?")
        val args = arrayListOf<Any>(f.sim.key(), if (f.folder == Folder.BIN) 1 else 0)
        if (f.folder != Folder.BIN) { where.append(" AND archived = ?"); args += if (f.folder == Folder.ARCHIVE) 1 else 0 }
        when (val c = f.category) {
            // An archived chat of Spam is in no other list, so the archive shows it.
            null, CategoryId.ALL -> if (f.folder == Folder.INBOX) where.append(" AND category != 'spam'")
            else -> { where.append(" AND category = ?"); args += c.value }
        }
        if (f.unreadOnly) where.append(" AND unread > 0")
        if (f.peopleOnly) where.append(" AND kind != 'COMPANY'")
        f.pinned?.let { where.append(" AND pinned = ?"); args += if (it) 1 else 0 }
        val order = if (columns.startsWith("COUNT")) "" else " ORDER BY lastAt DESC, rowid DESC" + if (limit != null) " LIMIT $limit" else ""
        return SimpleSQLiteQuery("SELECT $columns FROM conversation WHERE $where$order", args.toTypedArray())
    }

    /** So many hits are enough to find a page of them quickly from the newest message on. */
    const val MANY = 2_000
    /** How many messages have these words, but no more than [MANY]. */
    fun hits(text: String): SimpleSQLiteQuery? = SearchText.matchQuery(text)?.let { SimpleSQLiteQuery("SELECT COUNT(*) FROM (SELECT rowid FROM message_fts WHERE message_fts MATCH ? LIMIT $MANY)", arrayOf(it)) }

    /**
     * Null = nothing can match. The names are looked up in the query itself, so that hits, count and place always agree. [place] = only [size] hits from there on. [many] = the text is in
     * [MANY] messages: then SQLite goes from the newest message on until the page is full, and does not sort all hits. The "+" does that.
     */
    fun search(q: SearchQuery, count: Boolean, locked: Set<String> = emptySet(), place: Int? = null, size: Int = 1, many: Boolean = false, columns: String = if (count) "COUNT(*)" else "*"): SimpleSQLiteQuery? {
        val where = ArrayList<String>()
        val args = ArrayList<Any>()
        if (q.text.isNotBlank()) {
            val match = SearchText.matchQuery(q.text) ?: return null
            // A message is found by its words or by who sent it.
            val name = SearchText.normalise(q.text)
            val byName = if (name.isEmpty()) "" else " OR chat IN (SELECT `key` FROM contact WHERE searchName LIKE ? OR searchName LIKE ?)"
            // "98765 00002" must find +91 98765 00002. The list of chats is short, so it is searched instead of the messages.
            val number = phoneDigits(q.text)
            val byNumber = if (number == null) "" else " OR chat IN (SELECT chat FROM conversation WHERE chat LIKE ?)"
            where += "(${if (many) "+" else ""}`row` IN (SELECT rowid FROM message_fts WHERE message_fts MATCH ?)$byName$byNumber)"
            args += match
            if (name.isNotEmpty()) { args += "$name%"; args += "% $name%" }
            if (number != null) args += "tel:%$number%"
        }
        where += "binned = 0"
        where += "conversation NOT LIKE '~%'"
        // A hit would tell what is in the chat.
        if (locked.isNotEmpty()) { where += OPEN; args += Cover.text(locked) }
        q.category?.takeIf { it != CategoryId.ALL }?.let { where += "category = ?"; args += it.value }
        if (q.sim != SimFilter.All) { where += "sim = ?"; args += q.sim.key() }
        q.conversationId?.let { where += "conversation = ?"; args += it.value }
        q.groupKey?.let { where += "chat = ?"; args += it }
        q.from?.let { where += "at >= ?"; args += it }
        q.until?.let { where += "at < ?"; args += it }
        q.minAmount?.let { where += "amount >= ? AND currency = ?"; args += it.minor; args += it.currency }
        q.maxAmount?.let { where += "amount <= ? AND currency = ?"; args += it.minor; args += it.currency }
        if (q.hasCode) where += "hasCode = 1"
        if (q.hasLink) where += "hasLink = 1"
        if (q.starredOnly) where += "starred = 1"
        if (q.withoutPayments) where += NO_PAYMENT
        if (!q.includeArchive) where += "conversation NOT IN (SELECT conversation FROM chat_state WHERE archivedAt IS NOT NULL)"
        return SimpleSQLiteQuery("SELECT $columns FROM message WHERE ${where.joinToString(" AND ")}" + (if (count) "" else " ORDER BY at DESC, `row` DESC") + (if (place == null) "" else " LIMIT $size OFFSET $place"), args.toTypedArray())
    }

    private const val NO_PAYMENT = "COALESCE(kind, '') NOT IN ('TRANSACTION', 'BILL') AND COALESCE(detail, '') NOT IN ('Transaction', 'Bill', 'Balance')"
    /** Not in a locked chat; its value is `Cover.text`. */
    private const val OPEN = "instr(?, char(10) || conversation || char(10)) = 0"

    /** The digits of every script as 0 to 9. */
    fun digits(text: String) = text.filter(Char::isDigit).map { it.digitToInt() }.joinToString("")

    private fun phoneDigits(text: String): String? {
        if (!text.all { it.isDigit() || it in "+-(). " }) return null
        val digits = digits(text)
        // A long number may start with the 0 of a call inside the country.
        return (if (digits.length > 8) digits.trimStart('0') else digits).takeIf { it.length >= 5 }
    }

    /**
     * Messages a rule may touch, found by SQLite so that only these are looked at again. It may find a few too many
     * (the exact test is `Prepared.matches`), never too few. [keyOf] = chat keys of the "sender is" conditions. What
     * a preview must not tell, also not by its number, is left out with [locked] and [withoutPayments].
     */
    fun candidates(rule: SortRule, columns: String, locked: Set<String> = emptySet(), withoutPayments: Boolean = false, keyOf: (String) -> String): SimpleSQLiteQuery {
        val args = ArrayList<Any>()
        fun like(column: String, text: String): String { args += "%" + text.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"; return "$column LIKE ? ESCAPE '\\'" }
        val tests = rule.conditions.map { c ->
            when (c) {
                is RuleCondition.SenderIs -> { args += c.key; args += keyOf(c.key); "chat IN (?, ?)" }
                is RuleCondition.SenderContains -> like("address", c.text)
                is RuleCondition.BodyContains -> like("body", c.text)
                is RuleCondition.KindIs -> { args += c.kind.name; "kind = ?" }
                is RuleCondition.OnSim -> { args += c.simId.value; "sim = ?" }
                is RuleCondition.InTab -> "1"
            }
        }
        val test = if (tests.isEmpty()) "0" else tests.joinToString(if (rule.matchAll) " AND " else " OR ", "(", ")")
        val hidden = (if (withoutPayments) " AND $NO_PAYMENT" else "") + if (locked.isEmpty()) "" else { args += Cover.text(locked); " AND $OPEN" }
        return SimpleSQLiteQuery("SELECT $columns FROM message WHERE outgoing = 0 AND $test$hidden ORDER BY at DESC", args.toTypedArray())
    }

    const val SORT_COLUMNS = "`row`, address, body, outgoing, chat, conversation, category, sim, kind, fallback, confidence, spend, ruleWhy, moved"
}

/** An empty list that is ready. A bare `PagingData.empty()` says nothing about loading, and a screen then waits for ever. */
internal fun <T : Any> noPages(): PagingData<T> = LoadState.NotLoading(endOfPaginationReached = true).let { PagingData.empty(LoadStates(it, it, it)) }
