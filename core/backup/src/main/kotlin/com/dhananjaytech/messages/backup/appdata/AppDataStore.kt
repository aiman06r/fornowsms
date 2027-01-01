package com.dhananjaytech.messages.backup.appdata

import com.dhananjaytech.messages.backup.store.MessageRef
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.SavedCorrection
import kotlinx.serialization.Serializable

/** What our own index knows about one message and Android does not. */
@Serializable
data class MessageMarks(
    val starred: Boolean = false,
    /** Not null while the message is in the bin. */
    val binnedAt: Long? = null,
    /** Only when the user moved this message or chat by hand. */
    val category: CategoryId? = null,
    /** Values the user fixed in this one message. */
    val correction: CorrectionData? = null,
) {
    val isEmpty: Boolean get() = this == NONE
    companion object { private val NONE = MessageMarks() }
}

/** What the user chose for one chat. */
@Serializable
data class ChatState(
    val id: ConversationId,
    /** Numbers or sender ids, exactly as Android stored them. */
    val participants: List<String>,
    val groupKey: String? = null,
    val category: CategoryId,
    val pinned: Boolean = false,
    val muted: Boolean = false,
    val archived: Boolean = false,
    val blocked: Boolean = false,
)

/** [reminder] has its two message ids set to null; [source] and [paidBy] name the messages on this phone. */
data class LinkedReminder(val reminder: Reminder, val source: MessageRef? = null, val paidBy: MessageRef? = null)

@Serializable
data class AccountChoice(val id: String, val name: String? = null, val hidden: Boolean = false, val kind: String? = null)

/**
 * The part of a backup that only `:core:data` knows. Settings, tabs, rules and the block list go through the
 * normal repositories.
 *
 * Every `merge` function only adds: it never clears a star, never deletes, and never replaces a value that the user
 * changed on this phone. None of them offers an undo. Calling one twice with the same data changes nothing,
 * because a restore that was stopped starts them again.
 */
interface AppDataStore {
    /** Messages without marks can be left out of the result. At most 500 messages for each call. */
    suspend fun marks(refs: List<MessageRef>): Map<MessageRef, MessageMarks>
    /** The messages may be so new that the index has not read them yet: keep the marks until it has. */
    suspend fun mergeMarks(marks: Map<MessageRef, MessageMarks>)

    /** Chats with a choice of the user, and always the chats in [include]. */
    suspend fun chats(include: Set<ConversationId>): List<ChatState>
    /** Returns the id on this phone for each [ChatState.id] of the file. */
    suspend fun mergeChats(chats: List<ChatState>): Map<ConversationId, ConversationId>

    /** Reminders that the user made, changed, snoozed or finished. The others are read again from the messages. */
    suspend fun reminders(): List<LinkedReminder>
    suspend fun mergeReminders(reminders: List<LinkedReminder>)

    suspend fun corrections(): List<SavedCorrection>
    suspend fun mergeCorrections(corrections: List<SavedCorrection>)

    suspend fun accounts(): List<AccountChoice>
    suspend fun mergeAccounts(accounts: List<AccountChoice>)
}
