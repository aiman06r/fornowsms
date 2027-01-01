package com.dhananjaytech.messages.model

import com.dhananjaytech.messages.intel.Why

/**
 * One row of the inbox.
 *
 * A conversation is **one sender group in one category**. HDFC Bank's codes and HDFC Bank's payment alerts are two
 * conversations with the same [groupKey], so each tab shows only its own messages and "All" shows both rows.
 * A person or a group chat is always one conversation. Android's SMS store stays the master copy; this is our index.
 */
data class Conversation(
    val id: ConversationId,
    /** Contact name, known brand, group name, or the raw sender. Never a brand taken from the message text. */
    val title: String,
    val kind: ConversationKind,
    /** One entry for a person or company, many for a group chat. */
    val participants: List<Participant>,
    /** Every raw sender ID merged into this row, for example VM-HDFCBK-T and AD-HDFCBK-S. Always shown to the user. */
    val senderIds: List<String>,
    /** `SenderInfo.groupKey` for a company; null for people and groups. Rows with the same key are siblings. */
    val groupKey: String?,
    val category: CategoryId,
    val folder: Folder = Folder.INBOX,
    /** Newest message: text, time, SIM and the insight for the row (code, bill, parcel). Null when only a draft exists. */
    val last: Message?,
    val unreadCount: Int = 0,
    val pinned: Boolean = false,
    val muted: Boolean = false,
    val blocked: Boolean = false,
    val draft: String? = null,
    /** False for company sender IDs, which cannot receive an SMS. */
    val canReply: Boolean = true,
    /** "Why is this here?": the engine's reasons, or the user's rule. */
    val why: List<Why> = emptyList(),
    /** Only in [Folder.BIN]: when the newest message was put in the bin. */
    val binnedAt: Long? = null,
    /** Opaque high-water mark for reading this chat, supplied with an unread conversation by conversation(id). */
    val readThrough: Long? = null,
)

enum class ConversationKind { PERSON, GROUP, COMPANY }

data class Participant(
    /** Phone number or sender ID, exactly as Android stored it. */
    val address: String,
    val name: String? = null,
    val photoUri: String? = null,
    val isSavedContact: Boolean = false,
)

/**
 * Where a conversation is listed. Spam is not a folder: it is the built-in category [CategoryId.SPAM].
 * BIN lists conversations that have messages in the bin; the same conversation can also be in the inbox.
 */
enum class Folder { INBOX, ARCHIVE, BIN }

data class ConversationFilter(
    val folder: Folder = Folder.INBOX,
    /** Null or [CategoryId.ALL] means the "All" tab: every category except Spam. */
    val category: CategoryId? = null,
    val sim: SimFilter = SimFilter.All,
    val unreadOnly: Boolean = false,
    /** Null = both. Home shows pinned chats in their own section. */
    val pinned: Boolean? = null,
    /** Without the chats of companies ([ConversationKind.COMPANY]): the unread count on the bottom bar is for people only. */
    val peopleOnly: Boolean = false,
)

/**
 * Every action except DELETE_FOREVER can be undone through [UndoRepository].
 * DELETE moves messages to the bin (or deletes at once when the bin is off; the undo still works for some seconds).
 * SPAM moves to the Spam category; NOT_SPAM gives the category back and is remembered for this sender.
 */
enum class ConversationAction {
    MARK_READ, MARK_UNREAD, PIN, UNPIN, MUTE, UNMUTE, ARCHIVE, UNARCHIVE,
    DELETE, RESTORE, DELETE_FOREVER, SPAM, NOT_SPAM, BLOCK, UNBLOCK,
}
