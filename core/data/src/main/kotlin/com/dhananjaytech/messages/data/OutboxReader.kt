package com.dhananjaytech.messages.data

import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.MessagePart
import com.dhananjaytech.messages.model.MmsWaiting
import com.dhananjaytech.messages.model.SendError
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** A message that is not in Android's store yet: held, scheduled, or waiting to be sent. */
data class OutboxMessage(
    val id: Long,
    val conversationId: ConversationId,
    /** The first recipient, exactly as it will be used. */
    val address: String,
    val body: String,
    val at: Long,
    val sendAt: Long?,
    val state: DeliveryState,
    val error: SendError? = null,
    val sim: Int = -1,
    val parts: List<MessagePart> = emptyList(),
)

/** Telephony owns these messages; the app connects both modules. */
fun interface OutboxReader {
    /** [ids] null = all of them. */
    suspend fun read(ids: List<Long>?): List<OutboxMessage>
}

/** Telephony fetches picture messages; the app connects both modules. Ids are those of Android's MMS store. */
interface MmsDownloads {
    /** What is not on the phone yet, again at every step of a download. */
    val waiting: Flow<Map<Long, MmsWaiting>>
    /** False = it cannot start, for example because another app received the announcement. */
    suspend fun download(mmsId: Long): Boolean

    object None : MmsDownloads {
        override val waiting = emptyFlow<Map<Long, MmsWaiting>>()
        override suspend fun download(mmsId: Long) = false
    }
}
