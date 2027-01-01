package com.dhananjaytech.messages.telephony.send

import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.telephony.store.MmsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * One MMS to all, or one SMS to each person: the one rule for everything that the app sends. A group that somebody wrote to
 * by group MMS stays one, whatever the setting says; else the others would get a private SMS out of nowhere.
 */
class GroupChats(private val store: MmsStore, private val scope: CoroutineScope) {
    /** The last answer of Android's store, for the screen, which may not wait. */
    private val known = ConcurrentHashMap<ConversationId, Boolean>()

    /** For the text field: the last answer. The chat was looked up when it was opened. */
    fun isKnown(chat: ConversationId?): Boolean = chat != null && known[chat] == true

    suspend fun asMms(files: Int, people: List<String>, chat: ConversationId?, setting: Boolean): Boolean =
        rule(files, people.size, setting || files == 0 && isGroupMms(people, chat))

    /** A group MMS came in. */
    fun saw(chat: ConversationId) { known[chat] = true }

    /** In its own job, because a busy store does not stop when it is asked to. Without an answer the last one counts. */
    suspend fun isGroupMms(people: List<String>, chat: ConversationId?, limitMs: Long = READ_LIMIT): Boolean {
        if (people.size < 2) return false
        val answer = scope.async { runCatching { store.hasGroupMms(people.toSet()) }.getOrNull()?.also { if (chat != null) known[chat] = it } }
        return withTimeoutOrNull(limitMs) { answer.await() } ?: isKnown(chat)
    }

    companion object {
        private const val READ_LIMIT = 2_000L

        fun rule(files: Int, people: Int, groupMms: Boolean): Boolean = files > 0 || people > 1 && groupMms
    }
}
