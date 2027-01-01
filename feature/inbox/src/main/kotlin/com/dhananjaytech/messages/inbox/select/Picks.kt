package com.dhananjaytech.messages.inbox.select

import androidx.compose.runtime.Immutable
import com.dhananjaytech.messages.inbox.row.RowMaker
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ChatMark
import com.dhananjaytech.messages.model.ConversationId

/** The quick picks above the list. */
internal enum class Pick { UNREAD, READ, CODES, OFFERS, OLDER }

/** What can be picked in one tab. Made in the background when picking starts, so "All" also covers rows that are not loaded yet. */
@Immutable
internal data class Picks(
    val all: Set<ConversationId> = emptySet(),
    val quick: Map<Pick, Set<ConversationId>> = emptyMap(),
    /** By the key of the day band; [PINNED] for pinned chats. */
    val groups: Map<String, Set<ConversationId>> = emptyMap(),
    val pinned: Set<ConversationId> = emptySet(),
    val muted: Set<ConversationId> = emptySet(),
) {
    companion object {
        const val PINNED = "pinned"
    }
}

/** All sets in one pass over the chats. [above]: the chat stands above the list, not under a day. */
internal fun RowMaker.picks(chats: List<ChatMark>, above: (ChatMark) -> Boolean): Picks {
    val old = today.minusDays(30).atStartOfDay(words.zone).toInstant().toEpochMilli()
    val all = LinkedHashSet<ConversationId>(chats.size * 2)
    val quick = Pick.entries.associateWith { LinkedHashSet<ConversationId>() }
    val groups = HashMap<String, HashSet<ConversationId>>()
    val pinned = LinkedHashSet<ConversationId>()
    val muted = LinkedHashSet<ConversationId>()
    for (c in chats) {
        all += c.id
        quick.getValue(if (c.unread > 0) Pick.UNREAD else Pick.READ) += c.id
        if (c.code) quick.getValue(Pick.CODES) += c.id
        if (c.category == CategoryId.OFFERS) quick.getValue(Pick.OFFERS) += c.id
        if ((c.at ?: Long.MAX_VALUE) < old) quick.getValue(Pick.OLDER) += c.id
        if (c.pinned) pinned += c.id
        if (c.muted) muted += c.id
        groups.getOrPut(if (above(c)) Picks.PINNED else groupKey(c.at), ::HashSet) += c.id
    }
    return Picks(all, quick.filterValues { it.isNotEmpty() }, groups, pinned, muted)
}
