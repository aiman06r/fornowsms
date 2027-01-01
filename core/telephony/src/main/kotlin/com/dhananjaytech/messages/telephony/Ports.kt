package com.dhananjaytech.messages.telephony

import android.content.Context
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.ModelReader
import com.dhananjaytech.messages.intel.ModelReading
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationRepository
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.LockRepository
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MessageRepository
import com.dhananjaytech.messages.model.ReminderRepository
import com.dhananjaytech.messages.model.mayHoldCode
import com.dhananjaytech.messages.model.plainForCodes
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.telephony.notify.AMOUNT
import com.dhananjaytech.messages.telephony.receive.IncomingSms
import kotlinx.coroutines.flow.Flow

/** Which table holds a message: Android's SMS table, Android's MMS table, or our outbox (not sent yet). */
enum class Store { SMS, MMS, OUTBOX }

data class StoredRef(val store: Store, val id: Long)

/** A new message after the index has read and sorted it. */
data class Arrival(val conversation: Conversation, val message: Message, /** The AI model still reads it, and its text may hold a code. */ val mayBeCode: Boolean = false) {
    /** The same while the answer of the AI model is not there yet: "Hide codes" must not wait for it. */
    internal fun unanswered() = if (!isSureCode && (message.body.mayHoldCode() || isLoneNumber)) copy(mayBeCode = true) else this

    /**
     * "Tell the guard 330918": no word says that it is a code. Only for a stranger or a company, when the rules know nothing
     * about the message and it has no other figures. A year, an amount, a time or the end of an account number is no code.
     */
    private val isLoneNumber: Boolean get() = !isFromContact && message.insight?.detail == null && LONE.matches(message.body.plainForCodes()) && !AMOUNT.containsMatchIn(message.body)

    /** The rules are sure of a code: somebody waits for it, and the AI model has no say in its notification. */
    internal val isSureCode: Boolean get() = message.insight?.let { it.kind == MessageKind.OTP && it.detail is Detail.Otp && it.confidence >= SURE } == true
    internal val isFromContact: Boolean get() = conversation.participants.any { it.isSavedContact }

    private companion object {
        const val SURE = 0.6f
        val LONE = Regex("""\P{Nd}*(?<![\p{L}\p{N}.,/:+#*-])(?!(?:19|20)\p{Nd}{2}(?!\p{Nd}))\p{Nd}{4,6}(?![\p{L}\p{N}/:%*-])\P{Nd}*""")
    }
}

/**
 * What telephony needs from the rest of the app; `:app` connects it to `:core:data`.
 * Every call may be slow or throw. Telephony stores and shows a message without waiting for any of them.
 */
interface TelephonyPorts {
    /** Sends nothing until the settings file is read, so a cold start by a message does not use the defaults. */
    val settings: Flow<AppSettings>
    val binned: Flow<List<StoredRef>> get() = kotlinx.coroutines.flow.emptyFlow()
    /** Taken out of the bin. */
    val restored: Flow<List<StoredRef>> get() = kotlinx.coroutines.flow.emptyFlow()
    val categories: Flow<List<Category>>

    /**
     * The name that the app shows for a category without a name of its own, such as the spending tab "Food". [context]
     * speaks the user's language. It becomes the name of the notification channel in Android's settings.
     */
    fun categoryName(category: Category, context: Context): String? = null

    /**
     * What [index] will answer for an SMS that has just come in, from its sender and text alone: reads nothing of it from
     * Android's store and writes nothing, so its notification need not wait for the index. The message id is not used.
     * Null = only [index] can tell. [index] always follows.
     */
    suspend fun preview(sms: IncomingSms, receivedAt: Long): Arrival? = null

    /** Reads this message from Android's store into the index and sorts it. Calling it twice gives the same result. */
    suspend fun index(ref: StoredRef): Arrival?

    /** The small AI model that reads a new SMS beside the rules (docs/build/AI_IN_APP.md). Null = this app has none, and nothing waits for it. */
    val model: ModelReader? get() = null

    /** [preview] once more, now that the [model] has answered. The rules do not read the message again. */
    suspend fun preview(sms: IncomingSms, receivedAt: Long, reading: ModelReading): Arrival? = null

    /**
     * [index] with the answer of the [model], which the index keeps, so that the model never reads this message again. It
     * also comes after an [index] without it, when the model was late: the message is then sorted once more.
     */
    suspend fun index(ref: StoredRef, reading: ModelReading): Arrival? = index(ref)

    /**
     * The chat that this sender already has, from the index alone: quick, reads and sorts nothing new. Null = a new sender.
     * An error or no answer = unknown; a message that is not sorted yet is then shown with care. Asked before [index] ends.
     */
    suspend fun known(address: String): Conversation? = error("not connected")

    /** The message at [ref] changed, was added or is gone. [was] = its earlier place, when an outbox message got its Android id. */
    suspend fun changed(ref: StoredRef, was: StoredRef? = null)

    /**
     * The people of a chat as it was filed: "+919000000001", also when their messages say "90000 00001", and only the digits
     * where the chat names no country, such as "57575". Empty = nobody knows. Reads nothing.
     */
    fun filedAs(chat: ConversationId): List<String> = emptyList()

    fun messageId(ref: StoredRef): MessageId
    /** Only after indexing can a follow-up inherit Ignore from an earlier bill. */
    suspend fun isIgnored(id: MessageId): Boolean
    /** Where this message is now. Null = unknown or gone. */
    suspend fun ref(id: MessageId): StoredRef?

    /**
     * Which locks are open now. A list that telephony gives to a screen has the words of a locked chat only while "chosen
     * chats" is open. Null = not connected: a lock that is on then counts as closed. Notifications never ask it.
     */
    val lock: LockRepository? get() = null

    val conversations: ConversationRepository
    val messages: MessageRepository
    val reminders: ReminderRepository

    fun draft(id: ConversationId): Flow<Draft?>
    suspend fun saveDraft(id: ConversationId, draft: Draft?)
    /** Addresses of the files in all drafts. An error = nobody knows, and no old file is deleted. */
    suspend fun draftFiles(): Set<String>

    /** Shows the app's undo bar for [windowMs] after a message was held back. */
    fun offerSendUndo(windowMs: Long, undo: suspend () -> Unit)
}
