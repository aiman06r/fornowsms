package com.dhananjaytech.messages.telephony.notify

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.database.SQLException
import android.os.Build
import androidx.core.app.RemoteInput
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.telephony.R
import com.dhananjaytech.messages.telephony.Store
import com.dhananjaytech.messages.telephony.StoredRef
import com.dhananjaytech.messages.telephony.TelephonyHost
import com.dhananjaytech.messages.telephony.TelephonyPorts
import com.dhananjaytech.messages.telephony.inBackground
import com.dhananjaytech.messages.telephony.mms.NoRoomException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.ZoneId

/** A tap on a notification button. Closed to other apps. */
class ButtonReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val press = ButtonPress.read(intent) ?: return
        // From Android 12 the notification itself asks for the unlock.
        if (Build.VERSION.SDK_INT < 31 && press.button in Buttons.AFTER_UNLOCK && context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == true) return
        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(ButtonPress.REPLY_TEXT)?.toString()
        inBackground {
            val buttons = TelephonyHost.of(context).buttons
            if (press.button == Button.COPY && !intent.getBooleanExtra(ALREADY_COPIED, false) && !buttons.copy(context, press)) return@inBackground
            buttons.press(press, text)
        }
    }

    companion object { const val ALREADY_COPIED = "copied" }
}

/** What each button does. The notification changes only after the action really worked. */
class Buttons(
    private val ports: TelephonyPorts?,
    private val notifier: Notifier,
    /** Writes "read" into Android's store and tells the index. */
    private val markRead: suspend (List<StoredRef>) -> Unit,
    /** Sends an answer. The operation makes a repeated tap harmless. */
    private val reply: suspend (press: ButtonPress, text: String, operation: String) -> Unit,
    private val retry: suspend (StoredRef) -> Boolean,
    private val download: suspend (storeId: Long) -> Boolean,
    private val now: () -> Long,
    private val zone: () -> ZoneId,
) {
    suspend fun copy(context: Context, press: ButtonPress): Boolean = withContext(Dispatchers.Main.immediate) {
        press.button == Button.COPY && notifier.allowed(press) && press.code?.let { Copy.code(context, it) } == true
    }

    suspend fun press(press: ButtonPress, text: String? = null) {
        if (!notifier.allowed(press)) return
        when (press.button) {
            // The code is copied, so its notification has done its work.
            Button.COPY -> { notifier.cancel(press); markRead(press.refs) }
            Button.READ -> { markRead(press.refs); notifier.cancelIfRead(press) }
            Button.REPLY -> {
                val answer = text?.trim()?.ifEmpty { null } ?: return
                val operation = "reply:${press.nonce}:${UUID.nameUUIDFromBytes(answer.toByteArray())}"
                try {
                    reply(press, answer, operation)
                } catch (e: Exception) {
                    if (e !is SQLException && e !is NoRoomException) throw e
                    return notifier.notKept(press.recipients, answer, press.conversation, press, operation)
                }
                notifier.replied(press, answer)
                markRead(press.refs)
            }
            Button.DELETE -> {
                val ports = ports ?: return
                // The notification may be quicker than the index, and only what stands there can go to the bin.
                val there = press.refs.filter { ports.index(it) != null }
                ports.messages.apply(there.map(ports::messageId).toSet(), MessageAction.DELETE)
                if (there.size == press.refs.size) notifier.cancel(press)
            }
            Button.ARCHIVE -> organise(press, ConversationAction.ARCHIVE)
            Button.BLOCK -> organise(press, ConversationAction.BLOCK)
            Button.PAID -> {
                val reminders = ports?.reminders ?: return
                val bill = reminder(press)?.reminder ?: return
                val source = press.refs.firstOrNull()?.let(ports::messageId) ?: bill.sourceMessageId
                if ((bill.kind == ReminderKind.BILL || bill.kind == ReminderKind.CARD) && !ports.canChange(source)) return
                reminders.setDone(bill.id, true)
                if (withTimeoutOrNull(READ_LIMIT) { reminders.reminder(bill.id).first() }?.done != true) return
                notifier.done(press) { it.context.getString(if (press.reminder == null) R.string.tel_paid_done else R.string.tel_action_done) }
                markRead(press.refs)
            }
            Button.REMIND -> notifier.askWhen(press)
            Button.TONIGHT -> remind(press) { time(0, Notifier.EVENING).takeIf { it > now() + SOON } ?: time(1, Notifier.MORNING) }
            Button.TOMORROW -> remind(press) { time(1, Notifier.MORNING) }
            Button.DOWNLOAD -> if (press.refs.firstOrNull()?.let { download(it.id) } == true) notifier.done(press) { it.context.getString(R.string.tel_downloading) }
            Button.RETRY -> press.refs.firstOrNull()?.let { if (retry(it)) notifier.cancel(press.tag) }
            // These open the app or the dialler; they never come here.
            Button.CALL, Button.WHY -> Unit
        }
    }

    private suspend fun organise(press: ButtonPress, action: ConversationAction) {
        ports?.conversations?.apply(setOf(press.conversation ?: return), action) ?: return
        if (action != ConversationAction.BLOCK || notifier.allowed(press.copy(button = Button.READ))) markRead(press.refs)
        // Nothing of a blocked sender stays.
        if (action == ConversationAction.BLOCK) notifier.cancel(press.tag) else notifier.cancel(press)
    }

    /** [reminder] null = there is none. */
    private class Found(val reminder: Reminder?)

    /** Null = nobody knows. The notification may be out before the index has written the reminder of its bill. */
    private suspend fun reminder(press: ButtonPress): Found? {
        val ports = ports ?: return Found(null)
        val ref = press.refs.firstOrNull { it.store != Store.OUTBOX }
        suspend fun look() = withTimeoutOrNull(READ_LIMIT) {
            Found(press.reminder?.let { ports.reminders.reminder(it).first() } ?: ref?.let { ports.reminders.forMessage(ports.messageId(it)).first() })
        }
        val found = look() ?: return null
        if (found.reminder != null || press.reminder != null || ref == null) return found
        return if (withTimeoutOrNull(READ_LIMIT) { ports.index(ref) } != null) look() else null
    }

    private suspend fun TelephonyPorts.canChange(source: MessageId?): Boolean =
        source == null || withTimeoutOrNull(READ_LIMIT) { runCatching { isIgnored(source) }.getOrNull() } == false

    private fun time(daysLater: Long, hour: Int) =
        Instant.ofEpochMilli(now()).atZone(zone()).toLocalDate().plusDays(daysLater).atTime(hour, 0).atZone(zone()).toInstant().toEpochMilli()

    /** [time] is asked last: the question may have stood there until the evening was over, and looking takes time too. */
    private suspend fun remind(press: ButtonPress, time: () -> Long) {
        val reminders = ports?.reminders ?: return
        val known = (reminder(press) ?: return).reminder
        val title = known?.title ?: press.conversation?.let { id -> withTimeoutOrNull(READ_LIMIT) { ports.conversations.conversation(id).first() } }?.title ?: press.recipients.firstOrNull() ?: return
        // A time button can outlive Ignore. Check after indexing and just before changing the reminder.
        val source = press.refs.firstOrNull()?.let(ports::messageId)
        if (!ports.canChange(source)) return
        val at = time()
        val id = known?.id?.also { reminders.snooze(it, at) }
            ?: reminders.save(Reminder(ReminderId(""), ReminderKind.OWN, title, at, allDay = false, snoozedUntil = at, sourceMessageId = source))
        // Says only what is really there. Else the buttons stay.
        if (withTimeoutOrNull(READ_LIMIT) { reminders.reminder(id).first() }?.snoozedUntil != at) return
        notifier.done(press) { words -> words.context.getString(R.string.tel_reminder_set, words.day(at)) }
        markRead(press.refs)
    }

    companion object {
        /** These do nothing on the locked phone. */
        val AFTER_UNLOCK = setOf(Button.DELETE, Button.BLOCK, Button.RETRY, Button.DOWNLOAD)
        private const val READ_LIMIT = 3_000L
        /** A time that is nearly over would be over before it is stored. */
        private const val SOON = 60_000L
    }
}
