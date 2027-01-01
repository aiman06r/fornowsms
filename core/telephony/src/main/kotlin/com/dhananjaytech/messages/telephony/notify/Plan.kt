package com.dhananjaytech.messages.telephony.notify

import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.SmsInsight
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.hasCode
import com.dhananjaytech.messages.model.isMoney
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockScreenText
import com.dhananjaytech.messages.model.settings.NotificationButton
import com.dhananjaytech.messages.model.settings.NotifyMode
import com.dhananjaytech.messages.telephony.Arrival

/** What a notification looks like. */
enum class Face { CHAT, CODE, BILL, PARCEL, SCAM }

enum class Button { COPY, READ, REPLY, DELETE, ARCHIVE, CALL, PAID, REMIND, BLOCK, WHY, TONIGHT, TOMORROW, DOWNLOAD, RETRY }

/** Android's channel for a message. The sound is fixed when a channel is made, so mode and sound are part of its id. */
sealed interface ChannelKey {
    data class OfCategory(val id: CategoryId, val mode: NotifyMode) : ChannelKey
    data class OfChat(val id: ConversationId, val mode: NotifyMode, val sound: String?) : ChannelKey
    /** For a message that is not sorted yet. */
    data object New : ChannelKey
    /** Holds the banner of a sticky code: shown like any other, without a sound. */
    data object Sticky : ChannelKey
    data object Scam : ChannelKey
    data object Reminders : ChannelKey
    data object Failed : ChannelKey
}

data class Plan(
    val face: Face,
    val channel: ChannelKey,
    /** No sound although the channel has one. */
    val silent: Boolean,
    /** Makes its sound also while it is "Quiet at night": a code, a person, a scam warning. */
    val wakes: Boolean,
    /** The text is hidden everywhere: only who wrote. */
    val hideText: Boolean,
    /** Money is locked, or the user hides amounts: no amount and no balance. A payment does not show its own words either. */
    val hideMoney: Boolean,
    /** The text is hidden while the phone is locked, whatever Android's own setting is. */
    val hideOnLock: Boolean,
    /** The text holds a code, whatever the settings say now: "Hide codes" can be switched on later. */
    val hasCode: Boolean,
    /** At most three. */
    val buttons: List<Button>,
    /** The code that Copy copies. */
    val code: String?,
) {
    companion object {
        const val MAX_BUTTONS = 3
        /** Without the PIN nobody writes in a locked chat, and nobody changes or removes its messages. */
        private val BEHIND_LOCK = setOf(Button.REPLY, Button.READ, Button.DELETE, Button.ARCHIVE)

        /** Null = the user wants no notification for this message. */
        fun of(arrival: Arrival, settings: AppSettings, flash: Boolean = false, allowBill: Boolean = true): Plan? {
            val chat = arrival.conversation
            val insight = arrival.message.insight
            if (chat.blocked) return null
            val scam = insight?.kind == MessageKind.SCAM
            // Behind a lock it looks like any message, and no button gives its code away.
            val locked = locked(settings, chat.id)
            val detail = insight?.detail.takeIf { !locked }
            val face = when {
                scam -> Face.SCAM
                detail is Detail.Otp -> Face.CODE
                detail is Detail.Bill && !detail.paid && allowBill -> Face.BILL
                detail is Detail.Parcel && detail.deliveryCode != null -> Face.PARCEL
                else -> Face.CHAT
            }
            val own = settings.chats[chat.id]
            val mode = mode(settings, chat)
            val channel = when {
                // Spam is quiet by default, but a scam is worth a warning.
                scam && settings.spam.scamWarnings && own?.notify != NotifyMode.NONE -> ChannelKey.Scam
                // Louder than its category, but not louder than the user's choice for this chat.
                flash && own?.notify == null && mode != NotifyMode.SOUND -> ChannelKey.New
                mode == NotifyMode.NONE -> return null
                else -> ofChat(settings, chat) ?: ChannelKey.OfCategory(chat.category, mode)
            }
            val code = detail?.code.takeIf { !scam }
            val lock = settings.notifications.lockScreen
            val hasCode = arrival.message.hasCode || arrival.mayBeCode
            val chosen = settings.notifications.buttons.let { if (allowBill) it else it - NotificationButton.REMIND }
            return Plan(
                face = face,
                channel = channel,
                silent = chat.muted,
                wakes = channel == ChannelKey.Scam || insight?.kind == MessageKind.OTP || insight?.detail is Detail.Otp || chat.category == CategoryId.PERSONAL,
                hideText = hidesText(settings, chat.id),
                hideMoney = hidesMoney(settings),
                hideOnLock = lock == LockScreenText.HIDE_ALL || lock == LockScreenText.HIDE_CODES && hasCode,
                hasCode = hasCode,
                buttons = buttons(face, code != null, chat.canReply && !scam, insight?.sender?.isPhoneNumber == true || insight == null && chat.canReply, chosen, locked),
                code = code,
            )
        }

        /** The user's choice for this chat comes before its category. Who picks a sound for a chat wants to hear it. */
        fun mode(settings: AppSettings, chat: Conversation): NotifyMode {
            val own = settings.chats[chat.id]
            return own?.notify ?: NotifyMode.SOUND.takeIf { own?.sound != null } ?: settings.notifications.modeOf(chat.category)
        }

        /** The own channel of a chat with an own choice, with its own sound. */
        fun ofChat(settings: AppSettings, chat: Conversation): ChannelKey.OfChat? =
            settings.chats[chat.id]?.takeIf { it.notify != null || it.sound != null }?.let { ChannelKey.OfChat(chat.id, mode(settings, chat), it.sound) }

        /** The text of this chat is never shown outside of the app. */
        fun hidesText(settings: AppSettings, chat: ConversationId?): Boolean = !settings.notifications.preview || hidesChat(settings, chat)

        /** The same for the words that are not a message, such as a reminder: the user's choice for this chat, or a lock. */
        fun hidesChat(settings: AppSettings, chat: ConversationId?): Boolean =
            chat != null && settings.chats[chat]?.hideText == true || locked(settings, chat)

        /** Amounts are never shown outside of the app: by the lock on Money, or by "Hide amounts". */
        fun hidesMoney(settings: AppSettings): Boolean = settings.lock.locks(LockScope.MONEY) || settings.money.hideAmounts

        /** Something is hidden, so a message of an unknown chat is too. */
        fun hidesSome(settings: AppSettings): Boolean = settings.chats.values.any { it.hideText == true } || locksSome(settings)

        /**
         * The whole app or this chat is locked. A lock counts as long as it is on, also while the user has its part open in
         * the app: a notification is still there when the part closes again, or when the process is gone.
         */
        fun locked(settings: AppSettings, chat: ConversationId?): Boolean =
            settings.lock.locks(LockScope.WHOLE_APP) || chat != null && settings.lock.locks(LockScope.CHOSEN_CHATS) && chat in settings.lock.chats

        /** The same for something from a chat that nobody knows. */
        fun locksSome(settings: AppSettings): Boolean =
            settings.lock.locks(LockScope.WHOLE_APP) || settings.lock.locks(LockScope.CHOSEN_CHATS) && settings.lock.chats.isNotEmpty()

        /** What this kind of message is for comes first, then the user's own choice. */
        private fun buttons(face: Face, hasCode: Boolean, canReply: Boolean, canCall: Boolean, chosen: List<NotificationButton>, locked: Boolean): List<Button> {
            val banned = if (locked) BEHIND_LOCK else emptySet()
            if (face == Face.SCAM) return listOf(Button.BLOCK, Button.WHY, Button.DELETE) - banned
            val first = when (face) {
                Face.CODE, Face.PARCEL -> listOf(Button.COPY)
                Face.BILL -> listOf(Button.PAID, Button.REMIND)
                else -> emptyList()
            }
            val rest = chosen.mapNotNull { button ->
                when (button) {
                    NotificationButton.COPY_CODE -> Button.COPY.takeIf { hasCode }
                    NotificationButton.MARK_READ -> Button.READ
                    NotificationButton.REPLY -> Button.REPLY.takeIf { canReply }
                    NotificationButton.DELETE -> Button.DELETE
                    NotificationButton.PAID -> Button.PAID.takeIf { face == Face.BILL }
                    NotificationButton.ARCHIVE -> Button.ARCHIVE
                    NotificationButton.CALL -> Button.CALL.takeIf { canCall }
                    NotificationButton.REMIND -> Button.REMIND
                }
            }
            return (first + rest - banned).distinct().take(MAX_BUTTONS)
        }
    }
}

/** What Copy copies. */
internal val Detail.code: String? get() = when (this) {
    is Detail.Otp -> code
    is Detail.Parcel -> deliveryCode
    else -> null
}

/** What the lock on Money covers. The same rule as in the inbox and in the chat. */
internal val SmsInsight.isPayment: Boolean get() = isMoney

/** Before the sorting: every company can be a bank, and anybody can write an amount. */
internal fun mayBePayment(address: String, body: String): Boolean = !isPhoneNumber(address) || AMOUNT.containsMatchIn(body)

/** Of a person, as far as the address tells. Companies write with letters or a short number. */
internal fun isPhoneNumber(address: String): Boolean = address.none { it.isLetter() } && address.count { it.isDigit() } >= 7

/** Keeps a burst of messages from ringing again and again. */
class SoundRules(private val now: () -> Long) {
    private var lastAny = Long.MIN_VALUE / 2
    private val lastOf = HashMap<String, Long>()

    /** [urgent] = a code: somebody waits for it, so it always sounds. Notes the sound when the answer is false. */
    @Synchronized
    fun quiet(chat: String, urgent: Boolean): Boolean {
        val time = now()
        val quiet = !urgent && (time - lastAny in 0 until ANY_PAUSE || time - (lastOf[chat] ?: (Long.MIN_VALUE / 2)) in 0 until CHAT_PAUSE)
        if (!quiet) { lastAny = time; lastOf[chat] = time }
        return quiet
    }

    companion object {
        const val ANY_PAUSE = 2_000L
        const val CHAT_PAUSE = 10_000L
    }
}
