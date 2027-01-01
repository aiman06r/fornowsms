package com.dhananjaytech.messages.telephony.notify

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.DeepLink
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.settings.BottomTab
import com.dhananjaytech.messages.telephony.Store
import com.dhananjaytech.messages.telephony.StoredRef

/** Opens the app at one place. The app shell reads the link; see [DeepLink]. */
object OpenIntent {
    fun of(context: Context, link: DeepLink): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(link.toUri())).setClassName(context, DeepLink.ACTIVITY)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    /** The list, for a message that is not sorted yet. */
    fun list(context: Context): Intent = of(context, DeepLink.Tab(BottomTab.MESSAGES))

    fun pending(context: Context, intent: Intent): PendingIntent =
        PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}

/** A notification button. Everything it needs is inside, so it works when the index is slow or the app was just started. */
data class ButtonPress(
    val button: Button,
    val tag: String,
    val conversation: ConversationId? = null,
    val refs: List<StoredRef> = emptyList(),
    val recipients: List<String> = emptyList(),
    val sub: Int = -1,
    val code: String? = null,
    val reminder: ReminderId? = null,
    /** New for each notification that is shown: the same reply delivered twice is sent once. */
    val nonce: String = "",
) {
    fun write(intent: Intent): Intent = intent
        .setData(Uri.parse("messages-button:" + Uri.encode("$tag/$button/$nonce")))
        .putExtra("button", button.name).putExtra("tag", tag).putExtra("conversation", conversation?.value)
        .putExtra("refs", refs.map { "${it.store}:${it.id}" }.toTypedArray()).putExtra("recipients", recipients.toTypedArray())
        .putExtra("sub", sub).putExtra("code", code).putExtra("reminder", reminder?.value).putExtra("nonce", nonce)

    /** [mutable] only for the reply field: Android writes the text into it. The receiver is named and closed to other apps. */
    fun pending(context: Context, receiver: Class<*>, mutable: Boolean = false): PendingIntent {
        val kind = if (!mutable) PendingIntent.FLAG_IMMUTABLE else if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val intent = write(Intent(context, receiver))
        return if (android.app.Activity::class.java.isAssignableFrom(receiver)) PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or kind)
        else PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or kind)
    }

    companion object {
        const val REPLY_TEXT = "reply"

        fun read(intent: Intent): ButtonPress? {
            val button = intent.getStringExtra("button")?.let { name -> Button.entries.firstOrNull { it.name == name } } ?: return null
            return ButtonPress(
                button = button,
                tag = intent.getStringExtra("tag") ?: return null,
                conversation = intent.getStringExtra("conversation")?.let(::ConversationId),
                refs = refs(intent.getStringArrayExtra("refs")),
                recipients = intent.getStringArrayExtra("recipients")?.toList().orEmpty(),
                sub = intent.getIntExtra("sub", -1),
                code = intent.getStringExtra("code"),
                reminder = intent.getStringExtra("reminder")?.let(::ReminderId),
                nonce = intent.getStringExtra("nonce").orEmpty(),
            )
        }

        fun refs(texts: Array<String>?): List<StoredRef> = texts.orEmpty().mapNotNull { text ->
            val store = Store.entries.firstOrNull { it.name == text.substringBefore(':') }
            val id = text.substringAfter(':').toLongOrNull()
            if (store != null && id != null) StoredRef(store, id) else null
        }
    }
}
