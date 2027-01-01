package com.dhananjaytech.messages.design.phone

import android.content.ClipData
import android.os.PersistableBundle
import com.dhananjaytech.messages.model.MessageId
import java.util.UUID

/** Only a random token travels with the clipboard. The source message stays in this process. */
object CodeCopy {
    private const val KEY = "com.dhananjaytech.messages.copy"
    @Volatile private var last: Pair<String, MessageId?>? = null

    /** A notification button already dismisses its own alert and has no need for the clipboard listener. */
    fun mark(clip: ClipData, source: MessageId? = null) {
        val token = UUID.randomUUID().toString()
        last = token to source
        clip.description.extras = (clip.description.extras ?: PersistableBundle()).apply { putString(KEY, token) }
    }

    fun matches(clip: ClipData, source: MessageId): Boolean {
        val token = clip.description.extras?.getString(KEY) ?: return true
        return last == token to source
    }
}
