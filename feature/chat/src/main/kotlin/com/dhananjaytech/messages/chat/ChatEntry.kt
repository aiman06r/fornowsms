package com.dhananjaytech.messages.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import com.dhananjaytech.messages.chat.detail.MessageDetail
import com.dhananjaytech.messages.chat.fresh.NewMessage
import com.dhananjaytech.messages.chat.talk.Chat
import com.dhananjaytech.messages.chat.talk.ChatAhead
import com.dhananjaytech.messages.model.AccountId
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Attachment
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.settings.LockScope

/* Public entry points of :feature:chat. Final signatures. */

@Immutable
class ChatNav(
    val back: () -> Unit,
    /** The detail screen of one message. */
    val openMessage: (MessageId) -> Unit,
    /** Another chat, for example the same sender's other category. */
    val openChat: (ConversationId) -> Unit,
    val openChatLook: (ConversationId) -> Unit,
    /** Reminder to edit, or null and the message a new reminder comes from. */
    val editReminder: (ReminderId?, MessageId?) -> Unit,
)

@Immutable
class NewMessageNav(val back: () -> Unit, /** Replaces this screen with the chat. */ val openChat: (ConversationId) -> Unit)

@Immutable
class DetailNav(
    val back: () -> Unit,
    /** Opens the chat at this message. */
    val openChat: (ConversationId, MessageId) -> Unit,
    val editReminder: (ReminderId?, MessageId?) -> Unit,
    /** What the messages say about one account. */
    val openAccount: (AccountId) -> Unit,
)

/**
 * One chat. [focusMessage] scrolls to that message and marks it for a moment (from search or a detail screen). [ahead] may have read it already.
 * Change [focusRequest] to jump again, even to the same message.
 * [onNewestShown], only with a [focusMessage]: true when the newest message is on the screen for the first time, false when the page goes.
 */
@Composable
fun ChatScreen(graph: AppGraph, conversationId: ConversationId, nav: ChatNav, modifier: Modifier = Modifier, focusMessage: MessageId? = null, ahead: ChatAhead? = null, focusRequest: Int = 0, onNewestShown: (Boolean) -> Unit = {}) =
    Chat(graph, conversationId, nav, modifier, focusMessage, ahead, focusRequest, onNewestShown)

/**
 * New message. [to], [body] and [attachments] are filled in when another app asks us to write or share; the page takes them once.
 * [page]: the id of the page. With it, what is being written is kept until it is sent or thrown away. [under]: the locks that [body] comes from; when one
 * of them closes, the page asks for it.
 */
@Composable
fun NewMessageScreen(
    graph: AppGraph, nav: NewMessageNav, modifier: Modifier = Modifier, to: List<String> = emptyList(), body: String = "", attachments: List<Attachment> = emptyList(), page: String? = null,
    under: Set<LockScope> = emptySet(),
) = NewMessage(graph, nav, modifier, to, body, attachments, page, under)

/** Detail of one message. It shows the payment, bill, code, ticket, parcel or scam screen that fits the message's insight. */
@Composable
fun MessageDetailScreen(graph: AppGraph, messageId: MessageId, nav: DetailNav, modifier: Modifier = Modifier) = MessageDetail(graph, messageId, nav, modifier)
