package com.dhananjaytech.messages.model

import com.dhananjaytech.messages.model.settings.BottomTab
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * A place in the app that a notification, a launcher shortcut or a widget opens.
 * The sender builds an intent for [ACTIVITY] with `toUri()` as its data; the app shell parses it after the lock gate.
 *
 *     Intent(Intent.ACTION_VIEW, Uri.parse(DeepLink.Chat(id, messageId).toUri())).setClassName(context, DeepLink.ACTIVITY)
 */
sealed interface DeepLink {
    /** Opens the chat; with [messageId] it scrolls to that message and marks it for a moment. */
    data class Chat(val conversationId: ConversationId, val messageId: MessageId? = null) : DeepLink
    /** The detail screen of one message: code, payment, bill, ticket, parcel or scam warning. */
    data class MessageDetail(val messageId: MessageId) : DeepLink
    /** Null = a new reminder. */
    data class ReminderEdit(val reminderId: ReminderId? = null) : DeepLink
    /** [attachments]: files another app shared to us. They are not part of [toUri]; they live only as long as the share. */
    data class Compose(val to: List<String> = emptyList(), val body: String = "", val attachments: List<Attachment> = emptyList()) : DeepLink
    data object Search : DeepLink
    data class Tab(val tab: BottomTab) : DeepLink

    fun toUri(): String = when (this) {
        is Chat -> uri("chat", "c" to conversationId.value, "m" to messageId?.value)
        is MessageDetail -> uri("message", "m" to messageId.value)
        is ReminderEdit -> uri("reminder", "r" to reminderId?.value)
        is Compose -> uri("compose", "to" to to.joinToString(",").ifEmpty { null }, "body" to body.ifEmpty { null })
        Search -> uri("search")
        is Tab -> uri("tab", "t" to tab.name)
    }

    companion object {
        const val SCHEME = "dtmessages"
        /** The one activity that shows the app. Telephony names it by this string, because it cannot see `:app`. */
        const val ACTIVITY = "com.dhananjaytech.messages.MainActivity"

        private fun uri(place: String, vararg query: Pair<String, String?>): String {
            val q = query.filter { it.second != null }.joinToString("&") { (k, v) -> "$k=" + URLEncoder.encode(v, "UTF-8") }
            return "$SCHEME://open/$place" + if (q.isEmpty()) "" else "?$q"
        }

        /** Null for anything that is not one of our links, or that is broken. Never throws. */
        fun parse(uri: String?): DeepLink? = runCatching {
            val u = URI(uri ?: return null)
            if (u.scheme != SCHEME || u.host != "open") return null
            val q = u.rawQuery.orEmpty().split('&').filter { '=' in it }
                .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
            when (u.path.trim('/')) {
                "chat" -> Chat(ConversationId(q.getValue("c")), q["m"]?.let(::MessageId))
                "message" -> MessageDetail(MessageId(q.getValue("m")))
                "reminder" -> ReminderEdit(q["r"]?.let(::ReminderId))
                "compose" -> Compose(q["to"].orEmpty().split(',').filter { it.isNotBlank() }, q["body"].orEmpty())
                "search" -> Search
                "tab" -> Tab(BottomTab.valueOf(q.getValue("t")))
                else -> null
            }
        }.getOrNull()
    }
}
