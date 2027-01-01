package com.dhananjaytech.messages.model

import kotlinx.coroutines.flow.Flow

/** Something that the app read wrongly in an SMS and the user took away. */
data class Ignored(
    val id: String,
    /** Who wrote it, or what the reminder was called when no message of it is here any more. */
    val title: String,
    val at: Long,
    /** The newest message it was made from. Null = no longer on the phone. */
    val message: Message?,
)

/**
 * The messages behind reminders and payments, and the ones that the user ignored. The SMS itself is never touched. What is
 * ignored stays so: it belongs to the message, not to what an engine reads in it.
 */
interface IgnoredRepository {
    /** The messages this reminder was made from, newest first. Empty = its own words, or its messages are gone. */
    fun messages(id: ReminderId): Flow<List<Message>>

    /** Newest first. Without what lies behind a closed lock. */
    val ignored: Flow<List<Ignored>>
    fun isIgnored(id: MessageId): Flow<Boolean>

    /** Takes the reminder of this message, and its payment, out of every list, sum and alert. Offers an undo. */
    suspend fun ignore(id: MessageId)
    suspend fun ignore(id: ReminderId)

    suspend fun bringBack(id: MessageId)
    suspend fun bringBack(item: Ignored)
}
