package com.dhananjaytech.messages.chat.write

import android.content.Context
import androidx.core.content.edit
import com.dhananjaytech.messages.model.ConversationId
import org.json.JSONObject

/** What the user chose for one message besides its text, files and SIM: the time ([sendAt]), and one group MMS (true) or one SMS to each person (false). */
internal data class Choice(val sendAt: Long?, val asGroup: Boolean?) {
    fun write(): String = JSONObject().putOpt("sendAt", sendAt).putOpt("asGroup", asGroup).toString()

    companion object {
        fun read(text: String): Choice? = runCatching {
            JSONObject(text).run { Choice(if (has("sendAt")) getLong("sendAt") else null, if (has("asGroup")) getBoolean("asGroup") else null) }
        }.getOrNull()
    }
}

/** The [Choice] that belongs to the draft of a chat. Without it a message for tomorrow would go out at once when the user comes back to its chat. */
internal class DraftChoices(context: Context) {
    private val file = context.applicationContext.getSharedPreferences("draft-choices", Context.MODE_PRIVATE)

    val shared = SharedFiles(context)

    fun of(chat: ConversationId): Choice? = file.getString(chat.value, null)?.let(Choice::read)

    fun keep(chat: ConversationId, choice: Choice?) {
        if (choice != of(chat)) file.edit { if (choice == null) remove(chat.value) else putString(chat.value, choice.write()) }
    }
}
