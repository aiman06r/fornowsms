package com.dhananjaytech.messages.chat.talk

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import com.dhananjaytech.messages.chat.common.HeaderPhoto
import com.dhananjaytech.messages.chat.common.closedBy
import com.dhananjaytech.messages.chat.common.moneyClosed
import com.dhananjaytech.messages.chat.common.readPhotoOf
import com.dhananjaytech.messages.chat.write.DraftChoices
import com.dhananjaytech.messages.design.component.photo
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.chat
import com.dhananjaytech.messages.model.settings.ChatWallpaper
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.with
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** A chat that was touched and does not open is forgotten after so long. */
private const val Keep = 5_000L

/**
 * Reads a chat while the finger is still on its row, so its page has the messages in its first frame. One chat at a time;
 * the page takes over what is here. Nothing is read or kept of a chat that a lock hides. [photos] reads the photo in the
 * header and the one behind the chat; its answer is held until the page is there.
 */
@Stable
class ChatAhead internal constructor(private val graph: AppGraph, private val choices: DraftChoices? = null, private val photos: suspend (Conversation) -> Any?) {
    private class Ready(val model: ChatModel, val work: Job)

    private var ready: Ready? = null

    /** The finger is on the row of [chat]. Null: it moves or holds, so no chat opens. */
    fun touch(chat: ConversationId?) {
        if (chat != null && ready?.model?.id == chat) return
        drop()
        if (chat == null || graph.closedBy(chat) != null) return
        val model = ChatModel(graph, chat, choices)
        ready = Ready(model, model.ahead(photos) { withTimeoutOrNull(Keep) { lockMoves(chat) }; if (ready?.model === model) drop() })
    }

    internal fun take(chat: ConversationId): ChatModel? {
        val now = ready?.takeIf { it.model.id == chat && graph.closedBy(chat) == null } ?: return null
        ready = null
        // The page listens from now on. What was read stays, and what is still being read goes on.
        now.work.cancel()
        return now.model
    }

    private fun drop() {
        ready?.model?.close()
        ready = null
    }

    /** Returns when any lock over [chat] or its payments opens or closes. */
    private suspend fun lockMoves(chat: ConversationId) {
        fun locks() = graph.closedBy(chat) to graph.moneyClosed()
        val before = locks()
        combine(LockScope.entries.map(graph.lock::unlocked) + graph.settings.settings) { locks() }.first { it != before }
    }
}

/** One for all lists of chats. The app gives it to them and to [com.dhananjaytech.messages.chat.ChatScreen]. */
@Composable
fun rememberChatAhead(graph: AppGraph): ChatAhead {
    val context = LocalContext.current.applicationContext
    val header = with(LocalDensity.current) { HeaderPhoto.roundToPx() }
    val ahead = remember(graph, header) {
        ChatAhead(graph, DraftChoices(context)) { chat ->
            readPhotoOf(chat, context, header)
            val settings = graph.settings.settings.value
            (settings.look.with(settings.chat(chat.id).look).chatWallpaper as? ChatWallpaper.Photo)?.let { photo(context, it.uri) }
        }
    }
    DisposableEffect(ahead) { onDispose { ahead.touch(null) } }
    return ahead
}
