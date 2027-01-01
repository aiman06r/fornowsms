package com.dhananjaytech.messages.telephony.notify

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import androidx.core.content.LocusIdCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import com.dhananjaytech.messages.design.phone.CodeCopy
import com.dhananjaytech.messages.design.phone.isDefaultSmsApp
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationKind
import com.dhananjaytech.messages.model.DeepLink
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.SendError
import com.dhananjaytech.messages.model.Sim
import com.dhananjaytech.messages.model.hasCode
import com.dhananjaytech.messages.model.mayHoldCode
import com.dhananjaytech.messages.model.plainForCodes
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockScreenText
import com.dhananjaytech.messages.model.settings.NotifyMode
import com.dhananjaytech.messages.model.settings.QuietNight
import com.dhananjaytech.messages.telephony.Arrival
import com.dhananjaytech.messages.telephony.CAREFUL
import com.dhananjaytech.messages.telephony.R
import com.dhananjaytech.messages.telephony.Store
import com.dhananjaytech.messages.telephony.StoredRef
import com.dhananjaytech.messages.telephony.backgroundScope
import com.dhananjaytech.messages.telephony.receive.ArrivalNotifier
import com.dhananjaytech.messages.telephony.receive.Entry
import com.dhananjaytech.messages.telephony.receive.Inbound
import com.dhananjaytech.messages.telephony.receive.IncomingKind
import com.dhananjaytech.messages.telephony.send.OutboxItem
import com.dhananjaytech.messages.telephony.send.Phase
import com.dhananjaytech.messages.telephony.send.Target
import com.dhananjaytech.messages.telephony.send.TargetState
import com.dhananjaytech.messages.telephony.sim.Sims
import com.dhananjaytech.messages.telephony.store.messageTimes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Shows, improves and removes notifications. What is on screen now is always asked from Android, so a restart changes nothing. */
class Notifier(
    private val context: Context,
    private val channels: Channels,
    private val pictures: Pictures,
    private val settings: suspend () -> AppSettings,
    private val sims: suspend () -> List<Sim>,
    /** For a message that is not sorted yet. Null = not saved, or the contacts do not answer. */
    private val contactName: suspend (String) -> String?,
    /** The chat that this sender already has. Null = a new sender. An error or no answer = nobody knows. */
    private val known: suspend (String) -> Conversation?,
    /** The chat of the message that a reminder comes from. Null = nobody knows. */
    private val chatOf: suspend (MessageId) -> Conversation?,
    private val conversationOnScreen: () -> ConversationId?,
    /** What the index says about a message that is on the screen already. */
    private val arrivalOf: suspend (StoredRef) -> Arrival?,
    private val restoreWaiting: suspend (Long, suspend (Entry) -> Unit) -> Unit,
    private val isIgnored: suspend (MessageId) -> Boolean,
    /** Read, or gone. Null = Android's store did not answer. */
    private val isRead: (StoredRef) -> Boolean?,
    /** Deleted, or in the bin. */
    private val isGone: suspend (StoredRef) -> Boolean,
    /** Deleted: its row is not there any more. */
    private val isMissing: (StoredRef) -> Boolean,
    private val messageId: (StoredRef) -> MessageId?,
    private val now: () -> Long,
    private val zone: () -> ZoneId,
) : ArrivalNotifier {
    private val manager get() = context.getSystemService(NotificationManager::class.java)
    private val sound = SoundRules(now)

    override fun lost() = lostMessage(context)

    // ---- New messages ----

    /** What is certain about a message before it is sorted. */
    private class Unsorted(
        val chat: Conversation?, val silent: Boolean, val hideText: Boolean, /** Quiet only because it is night. */ val night: Boolean,
        /** Quiet only because nobody could say who it is; see [overdue]. */ val unsure: Boolean = false,
    )

    /** Null = the user wants no notification from this sender, or is looking at the chat. */
    private suspend fun unsorted(entry: Entry, all: AppSettings, wait: Long = KNOWN_WAIT): Unsorted? {
        val answer = withTimeoutOrNull(wait) { runCatching { known(entry.sms.address) } }
        val chat = answer?.getOrNull()
        val unknown = answer == null || answer.isFailure
        // A push names the sender, not the group. Keep a chosen sender sound, but never a subject, chat link or
        // direct-chat suppression. Only the downloaded envelope can tell which conversation is on screen.
        if (entry.kind == IncomingKind.MMS) return Unsorted(
            chat, silent = unknown || chat != null && (chat.blocked || chat.muted || Plan.mode(all, chat) != NotifyMode.SOUND),
            hideText = true, night = isNight(all) && !isPhoneNumber(entry.sms.address), unsure = unknown,
        )
        // Nobody knows yet whether it is a payment, and a payment shows none of its words while amounts are hidden.
        val hideMoney = Plan.hidesMoney(all) && mayBePayment(entry.sms.address, entry.sms.body)
        if (chat == null) {
            // The sender may be blocked or silent. And also where the index says "new": a hidden chat that was emptied is not
            // in it any more, so no such message shows its text while something is hidden.
            return Unsorted(null, silent = unknown, hideText = hideMoney || Plan.hidesText(all, null) || Plan.hidesSome(all), night = isNight(all) && !isPhoneNumber(entry.sms.address), unsure = unknown)
        }
        val own = all.chats[chat.id]
        if (chat.blocked || own?.notify == NotifyMode.NONE || conversationOnScreen() == chat.id) return null
        val rings = Plan.mode(all, chat) == NotifyMode.SOUND || entry.sms.flash && own?.notify == null
        return Unsorted(chat, silent = chat.muted || !rings, hideText = hideMoney || Plan.hidesText(all, chat.id) || chat.isOneOfSeveral() && Plan.hidesSome(all), night = isNight(all) && chat.category != CategoryId.PERSONAL)
    }

    /** A company has one chat for each category, and nobody knows yet into which one this message goes. */
    private fun Conversation.isOneOfSeveral() = kind == ConversationKind.COMPANY

    /** By the clock on the wall at this moment, so a journey or a clock that is set needs nothing. */
    private fun isNight(all: AppSettings) = all.notifications.quietAtNight && QuietNight.covers(Instant.ofEpochMilli(now()).atZone(zone()).hour)

    /** The own channel of this chat when it has one: its sound is the one that is heard. */
    private fun firstChannel(chat: Conversation?, all: AppSettings, words: Words): String {
        if (chat != null) {
            val key = Plan.ofChat(all, chat) ?: ChannelKey.OfCategory(chat.category, Plan.mode(all, chat))
            return channel(key, chat, all, words) { shortcut(chat) }
        }
        return channels.ensure(ChannelKey.New, null, all.notifications.vibrate, words.context)
    }

    override suspend fun plain(entry: Entry): Boolean {
        val post = change {
            val all = settingsNow()
            unsorted(entry, all)?.let { placeholder(entry, all, it) }
        }
        return post?.isOn() ?: false
    }

    /** Nobody could say who sent it, so it was quiet. Now it is known, or it rings all the same. */
    override suspend fun overdue(entry: Entry) {
        change {
            val now = active()
            val shown = placeholderOf(entry, now)?.takeIf { it.notification.extras.getBoolean(UNSURE) } ?: return@change null
            // The sorted one is on its way and makes the sound.
            if (now.any { !it.isUnsorted() && refOf(entry) in refsOf(it.notification) }) return@change null
            val all = settingsNow()
            val place = unsorted(entry, all)
            if (place == null) cancel(shown.tag)
            place?.let { placeholder(entry, all, if (it.unsure) Unsorted(null, silent = false, it.hideText, it.night) else it) }
        }?.isOn()
    }

    private fun refsOf(shown: Notification) = ButtonPress.refs(shown.extras.getStringArray(REFS))

    /** The unsorted version of this message. A picture that was fetched later may have it under another time. */
    private fun placeholderOf(entry: Entry, now: List<Shown>): Shown? {
        val ref = refOf(entry)
        return now.firstOrNull { it.isUnsorted() && ref != null && ref in refsOf(it.notification) } ?: now.firstOrNull { it.tag == plainTag(entry) }
    }

    override suspend fun repeated(entry: Entry) {
        lock.withLock {
            val shown = placeholderOf(entry, active()) ?: return
            if (shown.isUnsorted() || refsOf(shown.notification).isEmpty()) cancel(shown.tag)
        }
    }

    override suspend fun find(entry: Entry): Boolean? {
        // Only what Android really has: the answer is written down as "shown".
        val now = onScreen()
        // First the unsorted one: killed between the two, both are there, and sorting it again takes that one away.
        placeholderOf(entry, now)?.let { return !it.isUnsorted() }
        val ref = refOf(entry) ?: return null
        return true.takeIf { now.any { ref in refsOf(it.notification) } }
    }

    private suspend fun placeholder(entry: Entry, all: AppSettings, place: Unsorted): Post {
        val words = words(all)
        val tag = plainTag(entry)
        val sender = place.chat?.title ?: sender(entry, words)
        val lockScreen = all.notifications.lockScreen
        val hasCode = holdsCode(entry.sms.body)
        val silent = place.silent || (place.chat == null || place.chat.isOneOfSeveral()) && channels.hasQuietOverride()
        // A code or an offer from a company: nobody knows yet. If it may ring at night, it rings when it is sorted.
        val quieted = !silent && !place.night && sound.quiet(entry.sms.address, urgent = entry.sms.flash)
        val channel = firstChannel(place.chat, all, words)
        fun version(title: String, showText: Boolean): NotificationCompat.Builder {
            val text = entry.sms.body.takeIf { showText && it.isNotBlank() }
                ?: words.context.getString(if (showText && entry.kind == IncomingKind.MMS) R.string.tel_picture_message else R.string.tel_new_message)
            return base(channel, words)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setWhen(entry.receivedAt)
                .setContentIntent(OpenIntent.pending(context, OpenIntent.list(context)))
                .setPublicVersion(redacted(channels.ensure(ChannelKey.New, null, all.notifications.vibrate, words.context), all, words, null))
                .addExtras(extras(place.chat?.id?.takeUnless { entry.kind == IncomingKind.MMS }, listOfNotNull(refOf(entry)), Face.CHAT))
                .addExtras(Bundle().apply { putBoolean(RANG, !silent); putBoolean(QUIETED, quieted); putBoolean(NIGHT, place.night); putBoolean(UNSURE, place.unsure) })
                .apply { if (showText) addExtras(cover(place.chat?.takeIf { !it.isOneOfSeveral() }?.id?.value ?: UNKNOWN, money = mayBePayment(entry.sms.address, entry.sms.body), code = hasCode)) }
        }
        val full = version(sender, showText = !place.hideText)
        val hideOnLock = lockScreen == LockScreenText.HIDE_ALL || lockScreen == LockScreenText.HIDE_CODES && hasCode
        val builder = if (hideOnLock && isLocked()) {
            afterUnlock(tag, full.setSilent(true))
            version(if (lockScreen == LockScreenText.HIDE_ALL) words.context.getString(R.string.tel_new_message) else sender, showText = false)
        } else {
            if (hideOnLock) full.setVisibility(NotificationCompat.VISIBILITY_SECRET)
            full
        }
        if (silent || place.night || quieted) builder.setSilent(true)
        return send(tag, builder)
    }

    override suspend fun waiting(entry: Entry) {
        val storeId = entry.storeId ?: return
        val all = settingsNow()
        // It stays like this until the user taps it, so who it is may take longer. Not in the lock: others need not wait.
        val place = unsorted(entry, all, KNOWN_WAIT_LAST) ?: return
        change { waiting(entry, storeId, all, place) }?.isOn()
    }

    private suspend fun waiting(entry: Entry, storeId: Long, all: AppSettings, place: Unsorted, restore: Shown? = null): Post? {
        val tag = plainTag(entry)
        val before = active(tag)
        if (entry.shown && before == null) return null
        // Nobody knows who it is, and nothing follows that could still make the sound.
        val quiet = place.silent && !place.unsure || place.chat == null && channels.hasQuietOverride()
        val rang = before?.notification?.extras?.getBoolean(UNSURE) == false
        val words = words(all)
        val press = ButtonPress(Button.DOWNLOAD, tag, refs = listOf(StoredRef(Store.MMS, storeId)))
        val channel = firstChannel(place.chat, all, words)
        fun version(title: String, text: Int) = base(channel, words)
            .setContentTitle(title)
            .setContentText(words.context.getString(text))
            .setWhen(entry.receivedAt)
            .setContentIntent(OpenIntent.pending(context, OpenIntent.list(context)))
            .addExtras(extras(null, press.refs, Face.CHAT))
            .addExtras(Bundle().apply { putBoolean(RANG, !quiet) })
        val full = version(place.chat?.title ?: sender(entry, words), R.string.tel_picture_waiting).addAction(afterUnlock(R.string.tel_action_download, press, words))
        val hidden = version(words.context.getString(R.string.tel_new_message), R.string.tel_picture_message)
            .addExtras(Bundle().apply { putBoolean(RESTORE, true) })
        if (restore != null && (isLocked() || active(tag)?.isSame(restore) != true)) return null
        return postHidden(tag, full, hidden, all.notifications.lockScreen == LockScreenText.HIDE_ALL, silent = restore != null || rang || quiet || place.night)
    }

    /**
     * Ignore can be inherited during indexing. If it cannot be checked, still show the ordinary message. Ask before [change]:
     * the index may need all of [wait], and no other message may stand still for it.
     */
    private suspend fun allowsBill(arrival: Arrival, wait: Long = KNOWN_WAIT): Boolean = !arrival.isBill ||
        withTimeoutOrNull(wait) { runCatching { isIgnored(arrival.message.id) }.getOrNull() } == false

    private val Arrival.isBill get() = message.insight?.detail is Detail.Bill

    private suspend fun planFor(arrival: Arrival, all: AppSettings, flash: Boolean = false, wait: Long = KNOWN_WAIT): Plan? = Plan.of(arrival, all, flash, allowsBill(arrival, wait))

    override suspend fun sorted(entry: Entry, arrival: Arrival, improves: Boolean): Boolean {
        var plain: String? = null
        val allowed = allowsBill(arrival)
        val asked = clock()
        var old = false
        val first = change {
            // Another message held the lock for long, so the user may have ignored this bill since then.
            old = arrival.isBill && clock() - asked > IGNORE_HOLDS
            if (old) null else sorted(entry, arrival, improves, allowed) { plain = it }
        }
        val post = (if (old) allowsBill(arrival).let { now -> change { sorted(entry, arrival, improves, now) { plain = it } } } else first) ?: return false
        val isOn = post.isOn()
        // The message is out. What is only tidying may not make it look as if it were not.
        plain?.let { runCatching { lock.withLock { cancel(it) } } }
        return isOn
    }

    /** [outdated] gets the first version when it stands under another name: it goes when Android has this one. */
    private suspend fun sorted(entry: Entry, arrival: Arrival, improves: Boolean, allowBill: Boolean, outdated: (String) -> Unit): Post? {
        val all = settingsNow()
        val ref = refOf(entry)
        val now = active()
        val first = placeholderOf(entry, now)
        val plain = first?.tag ?: plainTag(entry)
        val stillThere = first != null
        // Without the mark it is the sorted version already, from before a kill.
        val marks = first?.notification?.extras
        val rang = marks?.getBoolean(RANG, true) ?: improves
        val plan = Plan.of(arrival, all, entry.sms.flash, allowBill)
        // Opening the sender's waiting notice could not have shown a picture that belongs to a group.
        val groupPicture = entry.kind == IncomingKind.MMS && arrival.conversation.kind == ConversationKind.GROUP
        if (plan == null || improves && !stillThere && !groupPicture || conversationOnScreen() == arrival.conversation.id) {
            cancel(plain)
            return null
        }
        val older = if (plan.face == Face.CHAT) now.firstOrNull { it.tag != plain && !it.isUnsorted() && it.conversation() == arrival.conversation.id && it.face() == Face.CHAT } else null
        val tag = when {
            older != null -> older.tag
            improves -> plain
            plan.face == Face.CHAT -> "chat:" + arrival.conversation.id.value
            else -> "message:${entry.kind}:${entry.storeId ?: entry.receivedAt}"
        }
        val urgent = plan.face == Face.CODE || entry.sms.flash
        // A code that came in a burst, or at night, was quiet as long as nobody knew that it is one.
        val stillOwed = marks != null && (urgent && marks.getBoolean(QUIETED) || marks.getBoolean(NIGHT))
        val silent = plan.silent || !plan.wakes && isNight(all) || improves && rang && !stillOwed || sound.quiet(arrival.conversation.id.value, urgent)
        val post = merge(tag, ref, arrival, plan, all, older?.let(::full), silent) ?: return null
        if (tag != plain && stillThere) outdated(plain)
        return post
    }

    private suspend fun merge(tag: String, ref: StoredRef?, arrival: Arrival, plan: Plan, all: AppSettings, before: Notification?, silent: Boolean): Post? {
        val at = arrival.message.at
        val sameTime = before?.takeIf { it.`when` == at }?.let { refsOf(it).lastOrNull() }
        val earlierRow = sameTime != null && ref != null && byRow.compare(ref, sameTime) < 0
        if (before == null || before.`when` <= at && !earlierRow) {
            return show(tag, arrival, plan, all, listOfNotNull(ref), before, silent)
        }
        val newest = newestOf(tag, before)?.takeIf { it.message.at >= at }
        return if (newest == null) {
            // The newer row is slow or missing. Android still has the right link, reply intent and SIM.
            val current = active(tag)?.notification ?: return null
            if (mustCover(tag, current.extras, all)) { coverShown(all); return null }
            val merged = withLine(current, ref, arrival, plan, words(all))
            val builder = NotificationCompat.Builder(context, merged).setNumber(maxOf(current.number, refsOf(merged).size)).setSilent(true)
            if (hidesOnLock(merged.extras, all)) builder.setVisibility(NotificationCompat.VISIBILITY_SECRET)
            send(tag, builder)
        } else {
            // The newer message was ready first. It keeps the time, the link and the SIM of the reply; this one only adds its line.
            val count = maxOf(newest.conversation.unreadCount, arrival.conversation.unreadCount, (refsOf(before) + listOfNotNull(ref)).distinct().size)
            show(tag, newest.copy(conversation = newest.conversation.copy(unreadCount = count)), planFor(newest, all, wait = IN_LOCK)?.copy(face = Face.CHAT) ?: plan, all, emptyList(), withLine(before, ref, arrival, plan, words(all)), silent)
        }
    }

    /** A chat that is hidden on the locked phone still has its texts in the version for the unlock. */
    private fun full(shown: Shown): Notification = waitingForUnlock[shown.tag]?.build() ?: shown.notification

    /** The newest message of each chat on the screen. Only for the case above: nothing is lost with the process, the index knows it too. */
    private val latest = ConcurrentHashMap<String, Arrival>()

    private suspend fun newestOf(tag: String, shown: Notification): Arrival? =
        latest[tag]?.takeIf { it.message.at == shown.`when` }
            ?: refsOf(shown).lastOrNull()?.let { ref -> withTimeoutOrNull(KNOWN_WAIT) { runCatching { arrivalOf(ref) }.getOrNull() } }?.takeIf { shown.isAbout(it) }

    /** False = Android gave the row of its message to one of another chat. That one brings no words, no answer and no SIM into this notification. */
    private fun Notification.isAbout(arrival: Arrival) = extras.getString(CONVERSATION).let { it == null || it == arrival.conversation.id.value }

    /** The same notification with one more message in its place by time. The newest one stays the last. */
    private fun withLine(shown: Notification, ref: StoredRef?, arrival: Arrival, plan: Plan, words: Words): Notification {
        val money = !plan.hideText && !plan.hideMoney && hasMoney(arrival.message) || shown.extras.getBoolean(MONEY)
        val refs = (listOfNotNull(ref) + refsOf(shown)).distinct()
        val ordered = if (refs.size <= 2) refs else inOrder(refs, shown, arrival)
        val builder = NotificationCompat.Builder(context, shown).addExtras(Bundle().apply {
            putStringArray(REFS, texts(ordered))
            putBoolean(MONEY, money)
            putBoolean(CODE_IN, plan.hasCode || shown.extras.holdsCode())
        })
        if (!plan.hideText) NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(shown)?.let { style ->
            style.removeLine(arrival.message.id)
            // addMessage drops the first line even when the incoming line itself is the oldest.
            style.messages.add(line(arrival, plan, words))
            style.orderLines(ordered)
            builder.setStyle(style)
        }
        return builder.build()
    }

    override suspend fun corrected(entry: Entry, before: Arrival, after: Arrival, again: suspend (StoredRef) -> Arrival?) {
        val all = settingsNow()
        val was = planFor(before, all, entry.sms.flash)
        val plan = planFor(after, all, entry.sms.flash)
        if (was?.face == plan?.face && was?.hideOnLock == plan?.hideOnLock && before.conversation.category == after.conversation.category) return
        // The user wanted nothing of what the rules said. This is its first notification, not a correction.
        if (was == null) { sorted(entry, after, improves = false); return }
        val ref = refOf(entry) ?: return
        // First the new one, and only when Android has it, the message leaves the old one.
        val old = change { moved(ref, after, plan, all, again) } ?: return
        old.post?.isOn()
        without(old.tag, setOf(ref), setOf(before.message.id.value))
    }

    /** [tag] = the notification that still has to lose the message. */
    private class Moved(val tag: String, val post: Post?)

    /** Shows a message of a notification as [arrival] says. Nothing here makes a sound. Null = the old notification needs nothing more. */
    private suspend fun moved(ref: StoredRef, arrival: Arrival, plan: Plan?, all: AppSettings, again: suspend (StoredRef) -> Arrival?): Moved? {
        val now = active()
        // Opened or removed by the user: it stays as it is.
        val shown = now.firstOrNull { ref in refsOf(it.notification) } ?: return null
        val chat = arrival.conversation.id
        if (plan?.face == Face.CHAT && shown.conversation() == chat && shown.face() == Face.CHAT) {
            // Its line is right and only the category is another one. A newer message may stand below it.
            val lines = full(shown)
            val refs = inOrder(refsOf(shown.notification), lines)
            val last = if (refs.last() == ref) arrival else again(refs.last())?.takeIf { shown.notification.isAbout(it) } ?: return null
            lines.extras.putStringArray(REFS, texts(refs))
            // Only this line was covered, as long as the model had not answered.
            if (last === arrival && !plan.hasCode && lines.extras.getString(MAY_BE_CODE) == texts(listOf(ref)).single()) lines.extras.apply { putBoolean(CODE_IN, false); putBoolean(COVERS_CODE, false) }
            val lastPlan = planFor(last, all, wait = IN_LOCK)?.copy(face = Face.CHAT)
            if (lastPlan == null) cancel(shown.tag) else show(shown.tag, last, lastPlan, all, emptyList(), lines, silent = true)
            tidy("")
            return null
        }
        val older = if (plan?.face == Face.CHAT) now.firstOrNull { !it.isUnsorted() && it.conversation() == chat && it.face() == Face.CHAT } else null
        val tag = older?.tag ?: if (plan?.face == Face.CHAT) "chat:" + chat.value else "message:${ref.store}:${ref.id}"
        val post = plan?.let { merge(tag, ref, arrival, it, all, older?.let(::full), silent = true) ?: return null }
        if (tag == shown.tag && plan != null) { tidy(""); return null }
        return Moved(shown.tag, post)
    }

    // Before Android 14 nobody could swipe an "ongoing" notification away.
    // First in the list, where Android does not sort it by time. [liftIfNeeded] does the same for Android 16.
    private fun NotificationCompat.Builder.stick(sticky: Boolean) = if (sticky) setPriority(NotificationCompat.PRIORITY_MAX).setAutoCancel(false).setOngoing(Build.VERSION.SDK_INT >= 34) else this

    private suspend fun show(tag: String, arrival: Arrival, asked: Plan, all: AppSettings, refs: List<StoredRef>, older: Notification?, silent: Boolean): Post {
        // The lines of before stay, and one of them may hold a code.
        val plan = if (all.notifications.lockScreen == LockScreenText.HIDE_CODES && older?.extras?.holdsCode() == true) asked.copy(hideOnLock = true) else asked
        val words = words(all)
        val sims = sims()
        val chat = arrival.conversation
        val sticky = all.otp.sticky && plan.face == Face.CODE
        val shortcut by lazy(LazyThreadSafetyMode.NONE) { shortcut(chat) }
        val channel = channel(plan.channel, chat, all, words) { shortcut }
        val builder = base(channel, words).stick(sticky)
            .setWhen(arrival.message.at)
            .setContentIntent(OpenIntent.pending(context, OpenIntent.of(context, DeepLink.Chat(chat.id, arrival.message.id))))
            .setGroup(groupOf(plan, all, tag))
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setNumber(chat.unreadCount.coerceAtLeast(1))
            .setAllowSystemGeneratedContextualActions(plan.face != Face.SCAM && !plan.hideText && chat.participants.any { it.isSavedContact })
        simName(sims, arrival.message.simId?.value)?.let(builder::setSubText)

        val shownRefs = (ButtonPress.refs(older?.extras?.getStringArray(REFS)) + refs).distinct()
        val sub = Sims.answer(sims, all.chats[chat.id]?.simId, all.sims.replyWith, arrival.message.simId)?.value ?: NO_SIM
        val press = ButtonPress(
            Button.READ, tag, chat.id, shownRefs, chat.participants.map { it.address }, sub, plan.code, nonce = UUID.randomUUID().toString(),
        )
        when {
            plan.hideText -> builder.setContentTitle(chat.title).setContentText(words.context.getString(R.string.tel_new_message))
            plan.face == Face.CODE -> code(builder, arrival, plan, words)
            plan.face == Face.PARCEL -> parcel(builder, arrival, plan, words)
            plan.face == Face.BILL -> bill(builder, arrival, plan, words)
            plan.face == Face.SCAM -> scam(builder, arrival, words)
            else -> chat(builder, arrival, plan, words, older)
        }
        // Without a known SIM the answer is written in the app, which asks for one.
        plan.buttons.filter { it != Button.REPLY || sub != NO_SIM }.forEach { builder.addAction(action(it, press, arrival, words, plan, simName(sims, sub))) }
        val codeBefore = older?.extras?.holdsCode() == true
        builder.addExtras(extras(chat.id, shownRefs, plan.face).apply {
            putBoolean(ACTIONS, plan.buttons.isNotEmpty() && !Plan.locked(all, chat.id))
            if (all === CAREFUL) putBoolean(RESTORE, true)
            putBoolean(CODE_IN, plan.hasCode || codeBefore)
            if (arrival.mayBeCode && !arrival.message.hasCode && !codeBefore) putString(MAY_BE_CODE, texts(refs).singleOrNull())
        })
        if (sticky) { watchUnlock(); if (!isLocked()) shownOpen = tag }
        if (sticky && !plan.silent) builder.addExtras(Bundle().apply { putLong(BANNER_UNTIL, now() + BANNER_STAYS); putLong(CODE_AT, arrival.message.at) })
        // The lines of before may hold an amount too.
        if (!plan.hideText) builder.addExtras(cover(chat.id.value, money = !plan.hideMoney && hasMoney(arrival.message) || older?.extras?.getBoolean(MONEY) == true))
        if (chat.kind != ConversationKind.COMPANY && !plan.hideText && !plan.hideOnLock) shortcut?.let { builder.setShortcutId(it).setLocusId(LocusIdCompat(it)) }

        val hidden = redacted(channel, all, words, chat, plan)
        builder.setPublicVersion(hidden)
        if (plan.face == Face.CHAT) latest[tag] = arrival
        val post = if (plan.hideOnLock && isLocked()) {
            // Android's own setting may show everything on the lock screen, so the text stays out until the unlock.
            val locked = NotificationCompat.Builder(context, hidden).setSilent(silent).setPublicVersion(hidden)
            // Before Android 12 a button cannot ask for the unlock: everybody could copy the code.
            Button.COPY.takeIf { it in plan.buttons && Build.VERSION.SDK_INT >= 31 }?.let { locked.addAction(action(it, press, arrival, words, plan, null)) }
            afterUnlock(tag, builder.setSilent(true))
            send(tag, locked.stick(sticky).setWhen(arrival.message.at).setGroup(groupOf(plan, all, tag)).addExtras(extras(chat.id, shownRefs, plan.face).apply {
                putBoolean(RESTORE, true)
                putBoolean(COVERS_CODE, plan.hasCode || codeBefore)
                putBoolean(ACTIONS, Button.COPY in plan.buttons)
            }))
        } else {
            waitingForUnlock.remove(tag)
            // "Secret" keeps it off the lock screen when the phone is locked later.
            if (plan.hideOnLock) builder.setVisibility(NotificationCompat.VISIBILITY_SECRET)
            send(tag, builder.setSilent(silent))
        }
        if (!post.end.isCompleted) runCatching { summary(groupOf(plan, all, tag), plan, all, words) }
        return post
    }

    private fun chat(builder: NotificationCompat.Builder, arrival: Arrival, plan: Plan, words: Words, older: Notification?) {
        val chat = arrival.conversation
        val style = style(older, words)
        if (chat.kind == ConversationKind.GROUP) style.setConversationTitle(chat.title).setGroupConversation(true)
        val line = line(arrival, plan, words)
        style.removeLine(arrival.message.id)
        style.addMessage(line)
        builder.setStyle(style).setContentTitle(chat.title).setContentText(line.text)
    }

    /** MMS times have only second precision. The stored id distinguishes two lines at the same time. */
    private fun NotificationCompat.MessagingStyle.removeLine(id: MessageId) = messages.removeAll { it.extras.getString(LINE_ID) == id.value }

    private fun NotificationCompat.MessagingStyle.orderLines(refs: List<StoredRef>) {
        val order = refs.takeLast(LINES).map { messageId(it)?.value }
        messages.sortWith(compareBy({ it.timestamp }, { order.indexOf(it.extras.getString(LINE_ID)) }))
        while (messages.size > LINES) messages.removeAt(0)
    }

    private fun line(arrival: Arrival, plan: Plan, words: Words): NotificationCompat.MessagingStyle.Message {
        val chat = arrival.conversation
        val message = arrival.message
        val writer = if (chat.kind == ConversationKind.GROUP) message.senderName ?: message.address else chat.title
        val person = Person.Builder().setName(writer).setKey(message.address).setIcon(pictures.contact(chat, message.address)).build()
        val covered = plan.hideMoney && message.insight?.isPayment == true
        val text = if (covered) words.payment(message.insight) else words.text(message).let { if (plan.hideMoney) words.quiet(it) else it }
        val line = NotificationCompat.MessagingStyle.Message(text, message.at, person)
        line.extras.putString(LINE_ID, message.id.value)
        if (!covered) message.parts.firstOrNull { it.mime.startsWith("image/") }?.let { part -> pictures.shareable(part)?.let { line.setData(it.first, it.second) } }
        return line
    }

    private fun style(older: Notification?, words: Words): NotificationCompat.MessagingStyle =
        older?.let { NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(it) }
            ?: NotificationCompat.MessagingStyle(Person.Builder().setName(words.context.getString(R.string.tel_you)).build())

    private fun code(builder: NotificationCompat.Builder, arrival: Arrival, plan: Plan, words: Words) {
        val otp = arrival.message.insight?.detail as Detail.Otp
        val code = words.spaced(plan.code!!)
        val from = arrival.conversation.title
        val purpose = words.purpose(otp, plan.hideMoney)
        val amount = otp.amount?.takeIf { !plan.hideMoney }?.let(words::money)
        builder.setSmallIcon(R.drawable.tel_ic_code)
        builder.setContentTitle(code).setContentText(listOfNotNull(amount, purpose, from).joinToString(" · "))
        large(builder, code, words.spoken(plan.code), purpose ?: from, from.takeIf { purpose != null }, amount, shop = purpose != null && otp.amount != null)
    }

    private fun parcel(builder: NotificationCompat.Builder, arrival: Arrival, plan: Plan, words: Words) {
        val parcel = arrival.message.insight?.detail as Detail.Parcel
        val code = words.spaced(plan.code!!)
        val what = listOfNotNull(parcel.item, parcel.courier ?: arrival.conversation.title).joinToString(" · ").let { if (plan.hideMoney) words.quiet(it) else it }
        builder.setContentTitle(code).setContentText(what)
        large(builder, code, words.spoken(plan.code), what, words.context.getString(R.string.tel_delivery_code))
    }

    private fun bill(builder: NotificationCompat.Builder, arrival: Arrival, plan: Plan, words: Words) {
        val bill = arrival.message.insight?.detail as Detail.Bill
        val who = bill.biller ?: arrival.conversation.title
        val amount = bill.amount?.takeIf { !plan.hideMoney }?.let(words::money)
        val due = words.due(bill.dueAt)
        builder.setContentTitle(listOfNotNull(who, amount).joinToString(" · ")).setContentText(due ?: if (plan.hideMoney) words.payment(arrival.message.insight) else words.text(arrival.message))
        if (amount != null) large(builder, amount, spoken = amount, who, due)
    }

    private fun scam(builder: NotificationCompat.Builder, arrival: Arrival, words: Words) {
        val title = words.context.getString(R.string.tel_scam_title)
        val reasons = arrival.message.insight?.scamReasons.orEmpty().map(words::scam)
        val reason = words.sentences(reasons.getOrNull(0), reasons.getOrNull(1))
        // Only our words and the sender: nothing in it can be tapped or mistaken for a real message.
        val from = words.withoutLinks(arrival.conversation.title)
        val text = if (from.isBlank() || reason.isBlank()) from + reason else words.context.getString(R.string.tel_scam_from, from, reason)
        val red = ContextCompat.getColor(words.context, R.color.tel_warning)
        val view = RemoteViews(context.packageName, R.layout.tel_notify_warning).apply {
            setTextViewText(R.id.tel_value, title)
            setTextViewText(R.id.tel_above, text)
        }
        builder.setSmallIcon(R.drawable.tel_ic_warning).setColor(red).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle()).setCustomContentView(view).setCustomBigContentView(view)
    }

    /** [value] is a code or an amount. [amount] = what a payment code pays; with [shop], [what] is where. Each has its own colour: Android drops the colours of a text, but not those of a layout. */
    private fun large(builder: NotificationCompat.Builder, value: String, spoken: String, what: String, below: String?, amount: String? = null, shop: Boolean = false) {
        fun fill(layout: Int) = RemoteViews(context.packageName, layout).apply {
            fun line(id: Int, text: String?) { setTextViewText(id, text); setViewVisibility(id, if (text == null) View.GONE else View.VISIBLE) }
            setTextViewText(R.id.tel_value, value)
            setContentDescription(R.id.tel_value, spoken)
            line(R.id.tel_amount, amount)
            line(R.id.tel_shop, what.takeIf { shop })
            line(R.id.tel_what, what.takeIf { !shop })
            line(R.id.tel_below, below)
        }
        val small = fill(R.layout.tel_notify_small)
        builder.setStyle(NotificationCompat.DecoratedCustomViewStyle()).setCustomContentView(small).setCustomHeadsUpContentView(small).setCustomBigContentView(fill(R.layout.tel_notify_big))
    }

    private fun action(button: Button, press: ButtonPress, arrival: Arrival, words: Words, plan: Plan, sim: String?): NotificationCompat.Action {
        val own = press.copy(button = button)
        fun text(id: Int) = words.context.getString(id)
        return when (button) {
            Button.REPLY -> {
                val label = if (sim != null) words.context.getString(R.string.tel_reply_with, sim) else text(R.string.tel_action_reply)
                NotificationCompat.Action.Builder(0, text(R.string.tel_action_reply), own.pending(context, ButtonReceiver::class.java, mutable = true))
                    .addRemoteInput(RemoteInput.Builder(ButtonPress.REPLY_TEXT).setLabel(label).build())
                    .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY).setAllowGeneratedReplies(!plan.hideText).setShowsUserInterface(false).build()
            }
            Button.COPY -> NotificationCompat.Action.Builder(0, text(R.string.tel_action_copy), own.pending(context, if (Copy.needsWindow()) CopyActivity::class.java else ButtonReceiver::class.java))
                .setShowsUserInterface(false).setAuthenticationRequired(plan.hideOnLock).build()
            Button.CALL -> NotificationCompat.Action.Builder(0, text(R.string.tel_action_call), OpenIntent.pending(context, Intent(Intent.ACTION_DIAL, android.net.Uri.fromParts("tel", arrival.message.address, null))))
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_CALL).build()
            Button.WHY -> NotificationCompat.Action.Builder(0, text(R.string.tel_action_why), OpenIntent.pending(context, OpenIntent.of(context, DeepLink.MessageDetail(arrival.message.id)))).build()
            else -> NotificationCompat.Action.Builder(0, text(LABELS.getValue(button)), own.pending(context, ButtonReceiver::class.java))
                .setSemanticAction(if (button == Button.READ) NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ else if (button == Button.DELETE) NotificationCompat.Action.SEMANTIC_ACTION_DELETE else NotificationCompat.Action.SEMANTIC_ACTION_NONE)
                .setAuthenticationRequired(button in Buttons.AFTER_UNLOCK).setShowsUserInterface(false).build()
        }
    }

    /** What a locked phone or a shared screen shows. */
    private fun redacted(channel: String, all: AppSettings, words: Words, chat: Conversation?, plan: Plan? = null): Notification {
        val title = chat?.title?.takeIf { all.notifications.lockScreen != LockScreenText.HIDE_ALL }
        val isCode = plan?.face == Face.CODE
        return base(channel, words)
            .setContentTitle(if (isCode && title != null) words.context.getString(R.string.tel_code_from, title) else title ?: words.context.getString(R.string.tel_new_message))
            .setContentText(words.context.getString(if (isCode) R.string.tel_code_hidden else R.string.tel_new_message))
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .apply { if (chat != null) setContentIntent(OpenIntent.pending(context, OpenIntent.of(context, DeepLink.Chat(chat.id)))) }
            .build()
    }

    // ---- After a button ----

    /** A PendingIntent can outlive its notification, the process, a lock change and even the SMS role. */
    suspend fun allowed(press: ButtonPress): Boolean {
        val all = settingsNow()
        if (all === CAREFUL || press.button != Button.BLOCK && Plan.locked(all, press.conversation)) return false
        if (press.reminder == null && !context.isDefaultSmsApp()) return false
        if (press.button == Button.COPY && all.notifications.lockScreen != LockScreenText.ALL && isLocked()) return false
        return true
    }

    /** Android waits for an update after a reply. It shows the words that were sent. */
    suspend fun replied(press: ButtonPress, text: String?): Unit = change {
        val all = settingsNow()
        val shown = current(press.tag, all) ?: return@change
        val words = words(all)
        val builder = answered(shown, press).clearActions()
        // The user's own words are words of the chat too: where those are hidden, only Android's waiting sign stops.
        if (text != null && !Plan.hidesText(all, press.conversation)) {
            val style = style(shown, words)
            val line = if (Plan.hidesMoney(all)) words.quiet(text) else text
            // Android may deliver one tap two times.
            if (style.messages.lastOrNull()?.let { it.person == null && it.text == line } != true) style.addMessage(NotificationCompat.MessagingStyle.Message(line, now(), null as Person?))
            builder.setStyle(style)
            // It may have come without its text, and so without this mark. Now it shows words.
            if (!shown.extras.containsKey(OWNER)) builder.addExtras(Bundle().apply { putString(OWNER, press.conversation?.value ?: UNKNOWN) })
            if (AMOUNT.containsMatchIn(line)) builder.addExtras(Bundle().apply { putBoolean(MONEY, true) })
            // This code stays, whatever the AI model says about the message above it.
            if (holdsCode(text, words)) builder.addExtras(Bundle().apply { putBoolean(CODE_IN, true); putString(MAY_BE_CODE, null) })
            if (hidesOnLock(builder.extras, all)) builder.setVisibility(NotificationCompat.VISIBILITY_SECRET)
        }
        // The next answer is a new message, also when it has the same words. The same tap again still sends once.
        val next = press.copy(nonce = UUID.randomUUID().toString()).pending(context, ButtonReceiver::class.java, mutable = true)
        for (i in 0 until NotificationCompat.getActionCount(shown)) {
            val action = NotificationCompat.getAction(shown, i) ?: continue
            val field = action.remoteInputs?.firstOrNull()
            // A message that came in the meantime brought its own button, with its own SIM.
            builder.addAction(
                if (field == null || others(shown, press).isNotEmpty()) action
                else NotificationCompat.Action.Builder(0, action.title, next).addRemoteInput(field).setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
                    .setAllowGeneratedReplies(action.allowGeneratedReplies).setShowsUserInterface(false).build(),
            )
        }
        send(press.tag, builder)
    }

    /** The clipboard alone identifies a message only when the entire value matches exactly one active code. */
    suspend fun codeCopied(clip: ClipData) {
        val value = clip.getItemAt(0).text?.toString()?.takeIf { it.isNotBlank() } ?: return
        var match: Pair<String, StoredRef>? = null
        for (shown in active().filter { shown -> MESSAGES.any(shown.tag::startsWith) }) {
            val ref = refsOf(shown.notification).singleOrNull() ?: continue
            val message = runCatching { arrivalOf(ref) }.getOrNull()?.message ?: continue
            if (value != message.insight?.detail?.code || !CodeCopy.matches(clip, message.id)) continue
            if (match != null) return
            match = shown.tag to ref
        }
        match?.let { (tag, ref) -> lock.withLock { cancelRead(tag, listOf(ref)) } }
    }

    // ---- Sticky codes ----

    private fun Shown.isSticky(all: AppSettings) = all.otp.sticky && face() == Face.CODE

    /** Only the lock screen of Android 16 and later has a use for more than the banner. */
    private fun Notification.isFresh() = extras.getLong(BANNER_UNTIL) - now() in 1 - (if (Build.VERSION.SDK_INT >= 36 && visibility != Notification.VISIBILITY_SECRET) CODE_FRESH else 0)..BANNER_STAYS
    private fun Notification.holdsBanner() = extras.getLong(BANNER_UNTIL) - now() in 1..BANNER_STAYS

    /**
     * Android hides a banner after 5 seconds. The same notification once more, on a channel without a sound, keeps it
     * there. After a swipe up Android shows no banner of this app for a minute and tells nobody, so [BANNER_STAYS] is not
     * longer than that: what the user put away does not come back. False = there is nothing to hold any more.
     */
    suspend fun holdBanner(): Boolean = lock.withLock {
        if (!context.isDefaultSmsApp()) return false
        // Only the user's own: what Android hides needs the right channel here, and no other version.
        val all = ownSettings()
        val there = active()
        val shown = there.newestCode(all)
        val holds = shown?.notification?.holdsBanner() == true
        val isLocked = isLocked()
        val quiet = if (holds && !isLocked) channels.banner(shown!!.notification.ownChannel(), words(all).context) else null
        val moved = there.filter { (it !== shown || quiet == null) && sendHome(it, all) }.isNotEmpty()
        // Android may drop what comes too fast. So after each change there is one more look, but not for ever.
        homeTries = if (moved) homeTries + 1 else 0
        // Not before the banner of the newest one: it would be gone at the next look.
        if (moved && quiet == null && homeTries <= HOME_TRIES) return true
        // First [coverShown] takes the digits away.
        if (shown == null || isOutdated(shown, all)) return holds
        if (isLocked) {
            liftIfNeeded(shown, there)
            // The phone may be opened and locked again.
            return true
        }
        if (holds && quiet == null && (Build.VERSION.SDK_INT < 36 || !channels.showsOnLock(shown.notification.ownChannel()))) return false
        shownOpen = shown.tag
        // Without a banner it only waits for the lock.
        if (quiet != null && context.getSystemService(PowerManager::class.java)?.isInteractive == true) again(shown, quiet, loud = true)
        true
    }

    /** One after the other in which a code had to go back to its own channel. */
    private var homeTries = 0

    private fun Notification.ownChannel() = extras.getString(OWN_CHANNEL) ?: channelId

    /** A setting that hides it is newer than this version. */
    private fun isOutdated(shown: Shown, all: AppSettings) = shown.notification.let { mustCover(shown.tag, it.extras, all) || hidesOnLock(it.extras, all) && it.visibility != Notification.VISIBILITY_SECRET }

    /** What the user limits in Android's settings holds only on its own channel. So a code is on the other one only as long as its banner is held. True = it was posted again or taken away. */
    private fun sendHome(shown: Shown, all: AppSettings): Boolean {
        val now = shown.notification.channelId
        val own = shown.notification.ownChannel()
        if (own == now) return false
        when {
            // Android takes away what is on a channel that is switched off, but not from here.
            channels.isOff(own) -> cancel(shown.tag)
            isOutdated(shown, all) || !channels.exists(own) || channels.showsLess(now, own) -> return false
            else -> again(shown, own, loud = false)
        }
        return true
    }

    /** Not one from before the clock was put back. */
    private fun List<Shown>.newestCode(all: AppSettings) = filter { it.isSticky(all) && it.notification.extras.getLong(BANNER_UNTIL) - now() <= BANNER_STAYS }.maxByOrNull { it.notification.extras.getLong(CODE_AT) }?.takeIf { it.notification.isFresh() }

    /**
     * The lock screen of Android 16 shows one notification that was not seen yet, the newest, and small icons for the others. A
     * banner counts as seen. So a code that is still needed comes once more, without a sound, with the time of now: after
     * the phone is locked, and after a newer message. The line of its group too. What Android drops comes with the next look.
     */
    private fun liftIfNeeded(code: Shown, there: List<Shown>) {
        val old = code.notification
        if (Build.VERSION.SDK_INT < 36 || old.visibility == Notification.VISIBILITY_SECRET) return
        val at = now()
        if (code.tag == shownOpen) { shownOpen = null; liftTo = code.tag to at }
        val line = there.firstOrNull { it.tag == GROUP + old.group }
        val place = minOf(old.`when`, line?.notification?.`when` ?: old.`when`)
        // A time that is still to come (the clock was put back) does not count: each look would try again.
        val later = place + 1..at
        val isBehind = there.any { !it.tag.startsWith(GROUP) && it.tag != code.tag && it.notification.`when` in later }
        if (!isBehind && openedAt !in later && (liftTo?.first != code.tag || liftTo?.second !in later)) return
        // The way back to its own channel may have failed, and what the user hides there must not come up here.
        val own = old.ownChannel()
        again(code, if (!channels.exists(own) || channels.showsLess(old.channelId, own)) old.channelId else own, loud = false, at)
        // For the line itself this is the silent one.
        if (line != null) again(line, line.notification.channelId, loud = true, at)
    }

    /** The code and the time that it must have at least. */
    private var liftTo: Pair<String, Long>? = null

    /** The same notification once more. Not what was swiped away or copied in the meantime, and not what Android has not shown yet: that one still has to ring. */
    private fun again(shown: Shown, channel: String, loud: Boolean, at: Long = shown.notification.`when`) {
        if (synchronized(coming) { shown.tag in coming } || onScreen().none { it.tag == shown.tag && it.isSame(shown) }) return
        val own = Bundle().apply { putString(OWN_CHANNEL, shown.notification.ownChannel()) }
        val next = Notification.Builder.recoverBuilder(context, shown.notification.clone()).setChannelId(channel).setWhen(at).setGroupAlertBehavior(if (loud) Notification.GROUP_ALERT_CHILDREN else Notification.GROUP_ALERT_SUMMARY).addExtras(own)
        manager.notify(shown.tag, ID, next.build())
    }

    /** The last unlock. It may lie between two looks. */
    @Volatile private var openedAt = 0L

    /** The code that was there while the phone was open. */
    private var shownOpen: String? = null

    /** The builder does not take the large digits of a code along. */
    @Suppress("DEPRECATION")
    private fun NotificationCompat.Builder.keepViews(old: Notification) =
        setCustomContentView(old.contentView).setCustomBigContentView(old.bigContentView).setCustomHeadsUpContentView(old.headsUpContentView)

    /** The result of a button in place of the buttons: "Paid", "Reminder set, 26 Dec", "Downloading". */
    suspend fun done(press: ButtonPress, text: (Words) -> String): Unit = change {
        val all = settingsNow()
        val shown = current(press.tag, all) ?: return@change
        // The download may already have replaced this waiting notification.
        if (press.button == Button.DOWNLOAD && !shown.extras.containsKey(RANG)) return@change
        // Another message came into it in the meantime, and the user has not seen that one.
        if (others(shown, press).isNotEmpty()) return@change
        val words = words(all)
        val builder = answered(shown, press).clearActions().setStyle(null).setCustomContentView(null).setCustomBigContentView(null).setCustomHeadsUpContentView(null)
        // A picture that is loading keeps its place until the picture is there.
        if (press.button == Button.DOWNLOAD) builder.setTimeoutAfter(0).addExtras(Bundle().apply { putStringArray(REFS, texts(press.refs)) })
        send(press.tag, builder.setContentText(text(words)))
    }

    /** What stands there now. A lock or "hide the text" that came after it covers it first: a button must not bring the words back. */
    private suspend fun current(tag: String, all: AppSettings): Notification? {
        val shown = active(tag)?.notification ?: return null
        if (!mustCover(tag, shown.extras, all)) return shown
        coverShown(all)
        return active(tag)?.notification
    }

    /** What the notification holds now and did not hold when the user saw the button. */
    private fun others(shown: Notification, press: ButtonPress) = refsOf(shown) - press.refs.toSet()

    /** Stays for a moment although its message is read now, so that the user sees the result. With another message in it, it stays. */
    private fun answered(shown: Notification, press: ButtonPress): NotificationCompat.Builder {
        val others = others(shown, press)
        return NotificationCompat.Builder(context, shown).setSilent(true).setTimeoutAfter(if (others.isEmpty()) RESULT_STAYS else 0)
            .addExtras(Bundle().apply { putStringArray(REFS, texts(others)) })
    }

    /** "Remind me" asks when, in place. */
    suspend fun askWhen(press: ButtonPress): Unit = change {
        val all = settingsNow()
        val shown = current(press.tag, all) ?: return@change
        val words = words(all)
        val builder = NotificationCompat.Builder(context, shown).setSilent(true).clearActions()
        for (button in listOf(Button.TONIGHT, Button.TOMORROW)) {
            if (button == Button.TONIGHT && Instant.ofEpochMilli(now()).atZone(zone()).hour >= EVENING) continue
            val label = if (button == Button.TOMORROW) words.context.getString(R.string.tel_action_tomorrow, words.hour(MORNING)) else words.context.getString(R.string.tel_action_tonight)
            builder.addAction(0, label, press.copy(button = button).pending(context, ButtonReceiver::class.java))
        }
        send(press.tag, builder)
    }

    // ---- Failed messages and reminders ----

    /** An answer that the full phone could not even keep. Its words stand in a notification, because no page shows them. */
    suspend fun notKept(people: List<String>, text: String, chat: ConversationId?, press: ButtonPress? = null, operation: String = UUID.randomUUID().toString()) {
        // Only ends Android's waiting sign.
        if (press != null) replied(press, null)
        val failed = Target(0, people.first(), TargetState.FAILED, now(), 0, 0, 0, 0, handed = false, "", "", SendError.OTHER)
        val item = OutboxItem(NOT_KEPT, chat, Phase.CLOSED, Store.SMS, people, text, NO_SIM, scheduled = false, null, now(), report = false, null, null, null, listOf(failed))
        sendResult(item, "failed:$NOT_KEPT:$operation")
    }

    suspend fun sendResult(item: OutboxItem, tag: String = "failed:${item.id}"): Unit = change {
        if (item.error == null) return@change cancel(tag)
        val chat = item.conversationId
        if (chat != null && conversationOnScreen() == chat) return@change
        val all = settingsNow()
        val words = words(all)
        val hidden = Plan.hidesText(all, chat) || chat == null && Plan.hidesSome(all)
        val body = if (Plan.hidesMoney(all)) words.quiet(item.body) else item.body
        val text = words.sentences(words.error(item.error), body.takeIf { !hidden })
        val press = ButtonPress(Button.RETRY, tag, chat, listOf(StoredRef(Store.OUTBOX, item.id)), nonce = "${item.targets.sumOf { it.attempt }}")
        val intent = OpenIntent.pending(context, chat?.let { OpenIntent.of(context, DeepLink.Chat(it)) } ?: OpenIntent.list(context))
        fun version() = base(channels.ensure(ChannelKey.Failed, null, true, words.context), words)
            .setSmallIcon(R.drawable.tel_ic_warning)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setContentIntent(intent)
            .apply { if (item.id != NOT_KEPT) addExtras(Bundle().apply { putString(ABOUT, texts(listOf(item.ref)).single()) }) }
        val full = version()
            .setContentTitle(words.context.getString(R.string.tel_not_sent_to, item.recipients.joinToString(", ")))
            .setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
        val hasCode = holdsCode(item.body)
        if (!hidden) full.addExtras(cover(chat?.value ?: UNKNOWN, money = AMOUNT.containsMatchIn(body), code = hasCode))
        if (item.error != SendError.TOO_LARGE && item.id != NOT_KEPT) full.addAction(afterUnlock(R.string.tel_action_retry, press, words))
        val lockScreen = all.notifications.lockScreen
        val hide = lockScreen == LockScreenText.HIDE_ALL || lockScreen == LockScreenText.HIDE_CODES && hasCode
        postHidden(tag, full, version().setContentTitle(words.context.getString(R.string.tel_channel_failed)), hide)
    }

    suspend fun reminder(reminder: Reminder): Unit = change {
        val all = settingsNow()
        val words = words(all)
        val tag = REMINDER + reminder.id.value
        val hideMoney = Plan.hidesMoney(all)
        val fromMessage = reminder.sourceMessageId != null || reminder.detail != null
        val chat = reminder.sourceMessageId?.let { chatOf(it) }
        val appLocked = all.lock.locks(LockScope.WHOLE_APP)
        val chatHidden = if (chat != null) Plan.hidesChat(all, chat.id) else fromMessage && Plan.hidesSome(all)
        val isBill = !chatHidden && (reminder.kind == ReminderKind.BILL || reminder.kind == ReminderKind.CARD)
        val time = reminder.at?.let { if (isBill) words.due(it) else if (reminder.allDay) words.day(it) else words.dayTime(it) }
        val amount = reminder.amount?.takeIf { !hideMoney }?.let(words::money)
        val note = reminder.note?.let { if (hideMoney) words.quiet(it) else it }
        val name = reminder.title.let { if (hideMoney) words.quiet(it) else it }
        val nameless = words.context.getString(R.string.tel_reminder)
        val press = ButtonPress(Button.PAID, tag, reminder = reminder.id)
        fun version() = base(channels.ensure(ChannelKey.Reminders, null, true, words.context), words)
            .setSmallIcon(R.drawable.tel_ic_bell)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(OpenIntent.pending(context, OpenIntent.of(context, DeepLink.ReminderEdit(reminder.id))))
        val full = version()
        // The title can be the first line of a message with a code. An amount is no code.
        val hasCode = holdsCode(reminder.title, words) || holdsCode(reminder.note.orEmpty(), words) || words.quiet("${reminder.title} ${reminder.note.orEmpty()}").mayHoldCode()
        when {
            appLocked -> full.setContentTitle(nameless)
            // Of a locked or hidden chat only its name.
            chatHidden -> full.setContentTitle(chat?.title?.ifBlank { null } ?: nameless).setContentText(time)
            else -> full.setContentTitle(listOfNotNull(name.ifBlank { nameless }, amount).joinToString(" · ")).setContentText(listOfNotNull(time, note).joinToString(" · "))
                .addExtras(cover(chat?.id?.value ?: if (fromMessage) UNKNOWN else NOBODY, money = amount != null || AMOUNT.containsMatchIn("$name $note"), code = hasCode))
        }
        if (!appLocked) full
            .addAction(0, words.context.getString(if (isBill) R.string.tel_action_paid else R.string.tel_action_done), press.pending(context, ButtonReceiver::class.java))
            .addAction(0, words.context.getString(R.string.tel_action_remind), press.copy(button = Button.REMIND).pending(context, ButtonReceiver::class.java))
        val lockScreen = all.notifications.lockScreen
        val hide = lockScreen == LockScreenText.HIDE_ALL || lockScreen == LockScreenText.HIDE_CODES && hasCode
        postHidden(tag, full, version().setContentTitle(words.context.getString(R.string.tel_reminder)), hide)
    }

    /**
     * [hide] = the locked phone shows only [hidden], whatever Android's own setting is; [full] follows after the unlock.
     * A watch and a car also get only what is posted.
     */
    private suspend fun postHidden(tag: String, full: NotificationCompat.Builder, hidden: NotificationCompat.Builder, hide: Boolean, silent: Boolean = false): Post {
        hidden.setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        full.setPublicVersion(hidden.build())
        if (hide && isLocked()) {
            afterUnlock(tag, full.setSilent(true))
            return send(tag, hidden.setSilent(silent))
        }
        waitingForUnlock.remove(tag)
        // "Secret" keeps it off the lock screen when the phone is locked later.
        if (hide) full.setVisibility(NotificationCompat.VISIBILITY_SECRET)
        return send(tag, full.setSilent(silent))
    }

    /** A button that costs money or sends something: not for everybody who holds the locked phone. */
    private fun afterUnlock(label: Int, press: ButtonPress, words: Words) =
        NotificationCompat.Action.Builder(0, words.context.getString(label), press.pending(context, ButtonReceiver::class.java)).setAuthenticationRequired(true).setShowsUserInterface(false).build()

    /** The self-test. The caller looks with [isShown] whether Android really shows it. */
    suspend fun test(): String {
        val words = words(settingsNow())
        val channel = channels.ensure(ChannelKey.New, null, settingsNow().notifications.vibrate, words.context)
        post(TEST, base(channel, words).setContentTitle(words.context.getString(R.string.tel_test_title)).setContentText(words.context.getString(R.string.tel_test_text)).setTimeoutAfter(TEST_STAYS))
        return channel
    }

    fun isShown(tag: String) = onScreen().any { it.tag == tag }

    // ---- Taking away ----

    fun cancel(tag: String) {
        if (tag.isEmpty()) return
        waitingForUnlock.remove(tag)
        latest.remove(tag)
        take(tag)
        tidy(tag)
    }

    /** Also when it is still on its way: it does not come again. */
    private fun take(tag: String) = synchronized(coming) {
        coming.remove(tag)?.let { it.answer = true }
        manager.cancel(tag, ID)
    }

    /** The user opened this chat. A sticky code waits for its own tap or swipe. */
    suspend fun cancelConversation(id: ConversationId) {
        val all = settingsNow()
        active().filter { it.conversation() == id && !it.isSticky(all) }.forEach { cancel(it.tag) }
    }

    /** A reminder that was finished or deleted in the app. */
    fun keepReminders(open: Set<ReminderId>) =
        active().filter { it.tag.startsWith(REMINDER) && ReminderId(it.tag.removePrefix(REMINDER)) !in open }.forEach { cancel(it.tag) }

    /** Another app shows the messages now. Reminders and "Not sent" are still ours. */
    fun cancelMessages() = active().filter { shown -> MESSAGES.any(shown.tag::startsWith) }.forEach { cancel(it.tag) }

    /** The user deleted these. A chat keeps its notification for its other messages, without the words of these. */
    suspend fun binned(refs: List<StoredRef>) {
        val gone = refs.toSet()
        lock.withLock {
            active().forEach { shown ->
                val held = refsOf(shown.notification)
                if (about(shown) in gone || held.isNotEmpty() && held.all { it in gone }) cancel(shown.tag)
            }
        }
        val lines = refs.mapNotNullTo(HashSet()) { messageId(it)?.value }
        active().filter { it.holds(gone, lines) }.forEach { without(it.tag, gone, lines) }
    }

    /** The message that could not be sent. */
    private fun about(shown: Shown) = shown.notification.extras.getString(ABOUT)?.let { ButtonPress.refs(arrayOf(it)).singleOrNull() }

    private fun linesOf(shown: Notification) = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(shown)

    private fun Shown.holds(gone: Set<StoredRef>, lines: Set<String>) =
        refsOf(notification).any { it in gone } || linesOf(full(this))?.messages.orEmpty().any { it.extras.getString(LINE_ID) in lines }

    /** The index may be slow, so it is asked outside of the lock. What changed in the meantime is looked at again. */
    private suspend fun without(tag: String, gone: Set<StoredRef>, lines: Set<String>) {
        repeat(REBUILD_TRIES) {
            val shown = active(tag)?.takeIf { it.holds(gone, lines) } ?: return
            val remaining = refsOf(shown.notification) - gone
            val candidates = if (remaining.size > LINES) inOrder(remaining) else remaining
            val (left, strangers) = found(candidates).partition { shown.notification.isAbout(it.arrival) }
            val ours = candidates - strangers.mapTo(HashSet()) { it.ref }
            val resolved = left.map { it.ref }
            val refs = (ours - resolved.toSet()) + resolved
            val old = lines + strangers.map { it.arrival.message.id.value }
            val allowed = left.lastOrNull()?.let { allowsBill(it.arrival) } == true
            val isDone = change {
                val now = active(tag) ?: return@change true
                if (!now.isSame(shown)) return@change false
                if (left.isEmpty() || ours.last() !in resolved) cancel(tag) else showLeft(now, refs, left, old, settingsNow(), allowed)
                true
            }
            if (isDone) return
        }
        // No notification is better than one with words that the user deleted. The others are still unread in the app.
        lock.withLock { if (active(tag)?.holds(gone, lines) == true) cancel(tag) }
    }

    private class Found(val ref: StoredRef, val arrival: Arrival)

    private val byRow = compareBy<StoredRef>({ it.store }, { it.id })
    private fun byTime(times: Map<StoredRef, Long?>) = compareBy<StoredRef> { times[it] }.then(byRow)

    private fun inOrder(refs: List<StoredRef>, shown: Notification? = null, added: Arrival? = null): List<StoredRef> {
        if (refs.size < 2) return refs
        // The displayed lines usually have all the dates. Hidden or longer chats need the store.
        if (shown != null && refs.size <= LINES) {
            val times = linesOf(shown)?.messages.orEmpty().associate { it.extras.getString(LINE_ID) to it.timestamp }.toMutableMap()
            if (added != null) times[added.message.id.value] = added.message.at
            val dates = refs.associateWith { times[messageId(it)?.value] }
            if (null !in dates.values) return refs.sortedWith(byTime(dates))
        }
        val times = runCatching { context.messageTimes(refs, unreadOnly = false) }.getOrNull() ?: return refs
        return refs.sortedWith(byTime(times))
    }

    /** Android shows no more than the last 25 lines of a chat. */
    private suspend fun found(refs: List<StoredRef>): List<Found> = refs.takeLast(LINES).mapNotNull { ref ->
        withTimeoutOrNull(KNOWN_WAIT_LAST) { runCatching { arrivalOf(ref) }.getOrNull() }?.let { Found(ref, it) }
    }.sortedWith(compareBy<Found> { it.arrival.message.at }.thenBy(byRow) { it.ref })

    /** What [shown] covered as a possible code stays one: after a new start nobody knows whether the AI model answered. */
    private fun List<Found>.asCoveredIn(shown: Shown) = if (shown.notification.extras.holdsCode()) map { Found(it.ref, it.arrival.unanswered()) } else this
    private fun Bundle.holdsCode() = getBoolean(CODE_IN) || getBoolean(COVERS_CODE)

    /**
     * The notification of a chat once more, without a sound, for the messages [refs]. The last one of [found] gives the link,
     * the answer and its SIM. The lines [gone] go, and lines that only the index still has come back.
     */
    private suspend fun showLeft(shown: Shown, refs: List<StoredRef>, found: List<Found>, gone: Set<String>, all: AppSettings, allowBill: Boolean) {
        val left = found.asCoveredIn(shown)
        val last = left.last().arrival
        val plan = Plan.of(last, all, allowBill = allowBill)?.copy(face = Face.CHAT)
        if (plan == null || conversationOnScreen() == last.conversation.id) return cancel(shown.tag)
        val words = words(all)
        val before = full(shown)
        val style = style(before, words)
        style.messages.removeAll { it.extras.getString(LINE_ID) in gone }
        var money = before.extras.getBoolean(MONEY)
        var code = before.extras.holdsCode()
        for (one in left.dropLast(1)) {
            val own = Plan.of(one.arrival, all)?.takeIf { !it.hideText } ?: continue
            money = money || !own.hideMoney && hasMoney(one.arrival.message)
            code = code || own.hasCode
            if (style.messages.none { it.extras.getString(LINE_ID) == one.arrival.message.id.value }) style.addMessage(line(one.arrival, own, words))
        }
        style.orderLines(refs)
        val lines = NotificationCompat.Builder(context, before).setStyle(style)
            .addExtras(Bundle().apply { putStringArray(REFS, texts(refs)); putBoolean(MONEY, money); putBoolean(CODE_IN, code) }).build()
        show(shown.tag, last, plan, all, emptyList(), lines, silent = true)
    }

    /** Removes what was read or deleted elsewhere: in the app, on a watch, or by another app. */
    suspend fun refresh() {
        val all = settingsNow()
        val (sticky, others) = active().partition { it.isSticky(all) }
        // Android's store may be slow, so it is asked outside of the lock.
        fun List<Shown>.read() = associate { it.tag to refsOf(it.notification) }
            .filterValues(::allRead)
        removeRead(others.read())
        // A sticky code stays when it is only read.
        removeRead(sticky.read().filterValues { refs -> refs.all { isGone(it) } })
        // Another app deleted one of several.
        for (shown in others) refsOf(shown.notification).takeIf { it.size > 1 }?.filterTo(HashSet(), isMissing)?.takeIf { it.isNotEmpty() }?.let { gone ->
            without(shown.tag, gone, gone.mapNotNullTo(HashSet()) { messageId(it)?.value })
        }
        for (shown in others) about(shown)?.takeIf(isMissing)?.let { ref -> lock.withLock { if (active(shown.tag)?.let(::about) == ref) cancel(shown.tag) } }
    }

    private fun allRead(refs: List<StoredRef>) = refs.isNotEmpty() && refs.all { it.store == Store.OUTBOX || isRead(it) == true }

    suspend fun cancelIfRead(press: ButtonPress) {
        if (allRead(press.refs)) cancel(press)
    }

    private suspend fun removeRead(read: Map<String, List<StoredRef>>) {
        for ((tag, refs) in read) lock.withLock { if (active(tag)?.let { refsOf(it.notification).isNotEmpty() } == true) cancelRead(tag, refs) }
    }

    /** The user is done with these messages. Another one that came into the notification in the meantime keeps it. */
    suspend fun cancel(press: ButtonPress): Unit = lock.withLock { cancelRead(press.tag, press.refs) }

    private fun cancelRead(tag: String, refs: List<StoredRef>) {
        if (active(tag)?.let { refs.containsAll(refsOf(it.notification)) } == true) cancel(tag)
    }

    /** A group whose last message went away must not stay as an empty line. */
    private fun tidy(gone: String) {
        val left = active().filter { it.tag != gone }
        left.filter { it.tag.startsWith(GROUP) }.forEach { group ->
            if (left.none { it.notification.group == group.notification.group && !it.tag.startsWith(GROUP) }) take(group.tag)
        }
    }

    /**
     * After a change of the settings, the categories or the language. In the lock, so that no notification comes onto a
     * channel that is just being removed. [nameOf] = the app's own name for a category.
     */
    suspend fun syncChannels(all: AppSettings, categories: List<Category>, nameOf: (Category, Context) -> String?): Unit = change {
        try {
            coverShown(all)
            // After a restart of the app nobody may hold those banners any more. The job, if there is one, takes the code back in 3 seconds.
            active().forEach { sendHome(it, all) }
        } finally {
            channels.sync(all, categories, context.speaking(all.language), active().flatMap { listOf(it.notification.channelId, it.notification.ownChannel()) }.toSet(), nameOf)
        }
    }

    // ---- A lock, or "hide the text", that is switched on later

    /** Goes with every notification that shows words or an amount. [owner] = the chat, [UNKNOWN] or [NOBODY]. */
    private fun cover(owner: String, money: Boolean) = Bundle().apply { putString(OWNER, owner); putBoolean(MONEY, money) }
    private fun cover(owner: String, money: Boolean, code: Boolean) = cover(owner, money).apply { putBoolean(CODE_IN, code) }

    /** Nobody sorted this text, so every number that can be a code counts as one. */
    private fun holdsCode(text: String) = CODE.containsMatchIn(text.plainForCodes()) || text.mayHoldCode()

    /** The same for the user's own words: an amount alone is no code. */
    private fun holdsCode(text: String, words: Words) = CODE.containsMatchIn(words.quiet(text).plainForCodes()) || text.mayHoldCode()

    /** What [shown] says must not stand on the lock screen. */
    private fun hidesOnLock(shown: Bundle, all: AppSettings) = when (all.notifications.lockScreen) {
        LockScreenText.HIDE_ALL -> shown.containsKey(OWNER) || shown.containsKey(FACE)
        LockScreenText.HIDE_CODES -> shown.getBoolean(CODE_IN)
        else -> false
    }

    private fun hasMoney(message: Message): Boolean =
        message.insight?.let { it.isPayment || (it.detail as? Detail.Otp)?.amount != null } == true || AMOUNT.containsMatchIn(message.body + " " + message.subject.orEmpty())

    private fun mustCover(tag: String, shown: Bundle, all: AppSettings): Boolean {
        // Even a previewless notification can have Copy, Reply or Delete.
        if (shown.getBoolean(ACTIONS) && Plan.locked(all, shown.getString(CONVERSATION)?.let(::ConversationId))) return true
        val hidden = when (val owner = shown.getString(OWNER) ?: return false) {
            UNKNOWN -> Plan.hidesSome(all)
            NOBODY -> Plan.locked(all, null)
            else -> Plan.hidesChat(all, ConversationId(owner))
        }
        // "Show the text" is about messages; a reminder keeps its words.
        val noText = !all.notifications.preview && !tag.startsWith(REMINDER)
        return hidden || noText || shown.getBoolean(MONEY) && Plan.hidesMoney(all)
    }

    /** What is on the screen from before a lock keeps only its version for a locked phone. It is silent and still goes when it is read. */
    private fun coverShown(all: AppSettings) {
        waitingForUnlock.entries.removeAll { mustCover(it.key, it.value.extras, all) }
        for (shown in active()) {
            val old = shown.notification
            if (!mustCover(shown.tag, old.extras, all)) {
                val hideName = all.notifications.lockScreen == LockScreenText.HIDE_ALL && (shown.tag.startsWith("failed:") || shown.tag.startsWith(REMINDER))
                if ((hideName || hidesOnLock(old.extras, all)) && old.visibility != Notification.VISIBILITY_SECRET) send(
                    shown.tag,
                    NotificationCompat.Builder(context, old).setSilent(true).setVisibility(NotificationCompat.VISIBILITY_SECRET).setChannelId(old.ownChannel()).keepViews(old),
                )
                continue
            }
            val hidden = old.publicVersion
            if (hidden == null) { cancel(shown.tag); continue }
            val marks = Bundle(old.extras).apply { keySet().toList().filterNot { it in KEPT }.forEach(::remove) }
            // Keep the code's identity for dismissal and grouping, never the digits, actions or banner.
            if (old.extras.holdsCode()) marks.putBoolean(COVERS_CODE, true)
            if (old.extras.containsKey(FACE)) marks.putString(FACE, if (shown.face() == Face.CODE) Face.CODE.name else Face.CHAT.name)
            val covered = NotificationCompat.Builder(context, hidden).stick(shown.isSticky(all)).setSilent(true)
                .setGroup(old.group).setWhen(old.`when`).setNumber(old.number).setContentIntent(old.contentIntent).addExtras(marks)
            if (all.notifications.lockScreen == LockScreenText.HIDE_ALL) covered.setVisibility(NotificationCompat.VISIBILITY_SECRET)
            send(shown.tag, covered)
        }
    }

    // ---- Parts ----

    /** Android draws the group itself; it only needs one entry that stands for it. */
    private fun summary(group: String, plan: Plan, all: AppSettings, words: Words) {
        if (active(GROUP + group) != null) return
        val channel = if (plan.channel is ChannelKey.OfChat) channels.ensure(ChannelKey.New, null, all.notifications.vibrate, words.context) else channels.ensure(plan.channel, null, all.notifications.vibrate, words.context)
        // Android gives the whole group the place of its lowest entry.
        hand(GROUP + group, base(channel, words).setPriority(if (group.startsWith(STICKY_CODE)) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_HIGH).setContentTitle(words.context.getString(R.string.tel_channel_new)).setGroup(group).setGroupSummary(true).setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN).setSilent(true).setNumber(0))
    }

    private fun groupOf(plan: Plan, all: AppSettings, tag: String): String {
        val key = plan.channel
        return when {
            // Each alone: Android gives a group the place of its lowest entry, also when that is an old code.
            all.otp.sticky && plan.face == Face.CODE -> STICKY_CODE + tag
            key is ChannelKey.OfCategory -> key.id.value
            key is ChannelKey.OfChat || key == ChannelKey.New -> "chats"
            key == ChannelKey.Scam -> "scam"
            else -> "other"
        }
    }

    private fun channel(key: ChannelKey, chat: Conversation, all: AppSettings, words: Words, shortcut: () -> String?): String =
        channels.ensure(key, chat.title.takeIf { key is ChannelKey.OfChat }, all.notifications.vibrate, words.context) { if (chat.kind != ConversationKind.COMPANY) shortcut() else null }

    private fun base(channel: String, words: Words) = NotificationCompat.Builder(context, channel)
        .setSmallIcon(R.drawable.tel_ic_message)
        .setColor(ContextCompat.getColor(words.context, R.color.tel_accent))
        .setCategory(NotificationCompat.CATEGORY_MESSAGE)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .setShowWhen(true)
        .setAutoCancel(true)
        .setOnlyAlertOnce(false)

    private fun extras(chat: ConversationId?, refs: List<StoredRef>, face: Face) = Bundle().apply {
        putString(CONVERSATION, chat?.value)
        putStringArray(REFS, texts(refs))
        putString(FACE, face.name)
    }

    private fun texts(refs: List<StoredRef>) = refs.map { "${it.store}:${it.id}" }.toTypedArray()

    private suspend fun sender(entry: Entry, words: Words) = contactName(entry.sms.address) ?: words.sender(entry.sms.address)

    /** Android's "conversation" look and its priority settings need a shortcut for the person. */
    private fun shortcut(chat: Conversation): String? = runCatching {
        val id = chat.id.value
        val person = Person.Builder().setName(chat.title).setKey(id).setIcon(pictures.contact(chat, chat.participants.firstOrNull()?.address)).build()
        val shortcut = ShortcutInfoCompat.Builder(context, id).setShortLabel(chat.title.ifBlank { id }).setLongLived(true).setPerson(person)
            .setIntent(OpenIntent.of(context, DeepLink.Chat(chat.id))).setLocusId(LocusIdCompat(id)).apply { person.icon?.let(::setIcon) }.build()
        ShortcutManagerCompat.pushDynamicShortcut(context, shortcut)
        id
    }.getOrNull()

    private fun simName(all: List<Sim>, sub: Int?): String? {
        if (all.size < 2 || sub == null) return null
        return all.firstOrNull { it.id.value == sub }?.let { it.label ?: it.carrier }
    }

    /**
     * Codes that are off the lock screen in Android's settings are so for the whole app: the limit holds only on the channel of the codes, and one
     * that is not sorted yet, or that the AI model still reads, is on another one.
     */
    private suspend fun settingsNow(): AppSettings = ownSettings().let {
        if (it.notifications.lockScreen == LockScreenText.ALL && channels.hidesCodes()) it.copy(notifications = it.notifications.copy(lockScreen = LockScreenText.HIDE_CODES)) else it
    }

    /** A message does not wait for the settings. When they do not come, nobody knows whether its text may be seen. */
    private suspend fun ownSettings(): AppSettings = withTimeoutOrNull(1_500) { runCatching { settings() }.getOrNull() }
        ?: CAREFUL

    private fun words(all: AppSettings) = Words(context.speaking(all.language), now(), zone(), all.language.use24Hour)

    private fun refOf(entry: Entry): StoredRef? = entry.storeId?.let { StoredRef(if (entry.kind == IncomingKind.SMS) Store.SMS else Store.MMS, it) }

    private fun plainTag(entry: Entry) = NEW + entry.receivedAt

    @SuppressLint("MissingPermission")
    private fun post(tag: String, builder: NotificationCompat.Builder) = NotificationManagerCompat.from(context).notify(tag, ID, builder.build())

    /** A notification of ours, on the screen or on its way there. */
    private class Shown(val tag: String, val notification: Notification)

    /** Given to Android, which takes it over in its own time and may also drop it. */
    private class Post(val shown: Shown, val stamp: String) {
        /** True = Android has or had it, or it is not wanted any more. False = the user has switched it off. */
        @Volatile var answer: Boolean? = null
        /** A later one with the same name. It holds the messages of this one too, so its end is also the end of this one. */
        @Volatile var next: Post? = null
        @Volatile var given = 0L
        val end = CompletableDeferred<Boolean?>()
        /** After [change]. False = the user has switched these notifications off. */
        suspend fun isOn(): Boolean = end.await() ?: error(NOT_SHOWN)
    }

    /**
     * One change of the notifications at a time. Whether Android took them over is looked at after the lock, so a slow
     * one holds up no other message. Do not leave [block] with a plain "return": nobody would look then.
     */
    private suspend fun <T> change(block: suspend () -> T): T {
        val mine = ArrayList<Post>()
        try {
            val result = lock.withLock { try { block() } finally { mine += sent; sent.clear() } }
            // The last one first: an earlier one of the same name waits for it. The line of a group is worth no waiting.
            for (post in mine.asReversed().sortedBy { it.shown.tag.startsWith(GROUP) }) confirm(post)
            return result
        } finally {
            for (post in mine.asReversed()) end(post, null)
        }
    }

    private fun end(post: Post, answer: Boolean?) {
        synchronized(coming) { coming.remove(post.shown.tag, post) }
        post.end.complete(answer)
    }

    /** In the lock. [change] sees to it that it arrives. */
    private fun send(tag: String, builder: NotificationCompat.Builder): Post {
        return hand(tag, builder, child = true)
    }

    private fun hand(tag: String, builder: NotificationCompat.Builder, child: Boolean = false): Post {
        val stamp = UUID.randomUUID().toString()
        val post = Post(Shown(tag, builder.addExtras(Bundle().apply { putString(STAMP, stamp) }).build()), stamp)
        if (!eligible(post)) {
            if (child) cancel(tag)
            post.end.complete(false)
            return post
        }
        if (child) { makeRoom(tag, post.shown.notification.group); forget(tag) }
        sent += post
        synchronized(coming) {
            coming.put(tag, post)?.next = post
            give(post)
        }
        return post
    }

    private fun eligible(post: Post) =
        (!(MESSAGES.any(post.shown.tag::startsWith) || post.shown.tag.startsWith(GROUP)) || context.isDefaultSmsApp()) &&
            manager.areNotificationsEnabled() && !channels.isOff(post.shown.notification.channelId)

    @SuppressLint("MissingPermission")
    private fun give(post: Post) {
        if (post.given != 0L && !eligible(post)) { post.answer = false; coming.remove(post.shown.tag, post); return }
        post.given = clock()
        manager.notify(post.shown.tag, ID, post.shown.notification)
    }

    /**
     * Android silently drops an update when an app posts more than about five in a second, and a new notification
     * when the app already has 25. Neither may cost a message.
     */
    private suspend fun confirm(post: Post) {
        repeat(POST_TRIES) { round ->
            if (round > 0) again(post)
            while (true) {
                post.next?.let { return end(post, it.end.await()) }
                // One look answers for all that are on their way.
                if (post.answer == null && (looked <= post.given || clock() - looked >= ARRIVAL_PAUSE)) active()
                post.answer?.let { isOn ->
                    end(post, isOn)
                    if (isOn && post.shown.notification.holdsBanner()) BannerJob.start(context)
                    return
                }
                if (clock() - post.given >= ARRIVAL_WAIT) break
                delay(ARRIVAL_PAUSE)
            }
        }
    }

    /** Not the clock of the user, which may be set. */
    private fun clock() = System.nanoTime() / 1_000_000

    /** Once more, but only what is still wanted: not when it was read, deleted, copied, covered by a lock, or when a newer one took its place. */
    private suspend fun again(post: Post) {
        val all = settingsNow()
        val refs = refsOf(post.shown.notification)
        // Android's store may be slow, so it is asked outside of the lock.
        val isDone = refs.isNotEmpty() && refs.all { it.store == Store.OUTBOX || isRead(it) == true } && (!post.shown.isSticky(all) || refs.all { isGone(it) })
        change {
            synchronized(coming) { if (isDone && coming[post.shown.tag] === post) cancel(post.shown.tag) }
            coverShown(all)
            synchronized(coming) { if (coming[post.shown.tag] === post) give(post) }
        }
    }

    /** What the user or Android took off the screen needs no memory. Android's store and the index still have the message. */
    private fun forget(except: String) {
        val kept = synchronized(coming) { runCatching { manager.activeNotifications.mapNotNull { it.tag } }.getOrNull()?.plus(coming.keys) } ?: return
        for (known in listOf(latest.keys, waitingForUnlock.keys)) known.retainAll((kept + except).toSet())
    }

    /** Offers and other quiet ones go first, codes last. The messages stay unread in the app. */
    private fun makeRoom(tag: String, group: String?) {
        val (lines, shown) = active().partition { it.tag.startsWith(GROUP) }
        if (shown.any { it.tag == tag }) return
        val left = shown.toMutableList()
        // Each group has a line of its own. This one may bring a new group with it.
        val groups = lines.map { it.tag.removePrefix(GROUP) }.toMutableSet()
        fun isFull() = left.size + 1 > minOf(MAX_SHOWN, ANDROID_LIMIT - (groups + listOfNotNull(group)).size)
        fun rank(it: Shown) = when {
            it.face() == Face.CODE -> 2
            (manager.getNotificationChannel(it.notification.channelId)?.importance ?: 0) <= NotificationManager.IMPORTANCE_LOW -> 0
            else -> 1
        }
        // Never turn a pending post into a confirmed one. Temporary overflow can retry through its own journal.
        for (old in shown.filter { synchronized(coming) { it.tag !in coming } }.sortedWith(compareBy({ rank(it) }, { it.notification.`when` }))) {
            if (!isFull()) return
            cancel(old.tag)
            left -= old
            // The line of a group goes with its last message.
            if (left.none { it.notification.group == old.notification.group }) groups -= old.notification.group.orEmpty()
        }
    }

    /** What Android has now. */
    private fun onScreen(): List<Shown> = runCatching { manager.activeNotifications.mapNotNull { shown -> shown.tag?.let { Shown(it, shown.notification) } } }.getOrDefault(emptyList())

    /** And what is on its way there: the next message of a chat must see the one before it. */
    private fun active(): List<Shown> = synchronized(coming) {
        val there = onScreen()
        looked = clock()
        for (shown in there) coming[shown.tag]?.takeIf { it.stamp == shown.notification.extras.getString(STAMP) }?.let { it.answer = true; coming.remove(shown.tag) }
        there.filter { it.tag !in coming } + coming.values.map { it.shown }
    }
    private fun active(tag: String) = active().firstOrNull { it.tag == tag }
    private fun Shown.isSame(other: Shown) = notification.extras.getString(STAMP) == other.notification.extras.getString(STAMP)
    private fun Shown.conversation() = notification.extras.getString(CONVERSATION)?.let(::ConversationId)
    private fun Shown.isUnsorted() = notification.extras.containsKey(RANG)
    private fun Shown.face() = notification.extras.getString(FACE)?.let { name -> Face.entries.firstOrNull { it.name == name } }

    private fun isLocked() = context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

    private val waitingForUnlock = ConcurrentHashMap<String, NotificationCompat.Builder>()
    private var unlockReceiver: BroadcastReceiver? = null

    private fun afterUnlock(tag: String, full: NotificationCompat.Builder) {
        waitingForUnlock[tag] = full
        watchUnlock()
    }

    private fun watchUnlock() {
        synchronized(this) {
            if (unlockReceiver != null) return
            unlockReceiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) { openedAt = now(); backgroundScope.launch { restore() } }
                // Exported: the lock screen is an app of its own, so "not exported" would keep its word out. No other app may send this one.
            }.also { ContextCompat.registerReceiver(context, it, IntentFilter(Intent.ACTION_USER_PRESENT), ContextCompat.RECEIVER_EXPORTED) }
        }
    }

    /** The phone is open: the codes that were hidden show themselves. */
    suspend fun restore() {
        if (!context.isDefaultSmsApp()) return
        if (isLocked()) { watchUnlock(); return }
        val all = settingsNow()
        if (all === CAREFUL) return
        change {
            coverShown(all)
            for (tag in waitingForUnlock.keys.toList()) {
                val full = waitingForUnlock.remove(tag) ?: continue
                if (!isLocked() && active(tag) != null) send(tag, full.setVisibility(NotificationCompat.VISIBILITY_SECRET))
            }
        }
        // After process death only the redacted notification survives. Read outside the posting lock and check again
        // after the read: a swipe or a newer message during the lookup wins.
        for (shown in onScreen().filter { it.notification.extras.getBoolean(RESTORE) }) {
            val refs = refsOf(shown.notification)
            if (shown.isUnsorted()) {
                val ref = refs.singleOrNull()?.takeIf { it.store == Store.MMS } ?: continue
                runCatching {
                    restoreWaiting(ref.id) { entry ->
                        if (plainTag(entry) != shown.tag) return@restoreWaiting
                        val place = unsorted(entry, all, KNOWN_WAIT_LAST) ?: return@restoreWaiting
                        change { waiting(entry, ref.id, all, place, shown) }
                    }
                }
                continue
            }
            // Only the lines need the index. The buttons also act on earlier unread messages.
            val candidates = if (refs.size <= LINES) refs else {
                val times = runCatching { context.messageTimes(refs, unreadOnly = true) }.getOrNull() ?: continue
                times.filterValues { it <= shown.notification.`when` }.keys.sortedWith(byTime(times))
            }
            val found = found(candidates).asCoveredIn(shown)
            val left = found.filter {
                shown.notification.isAbout(it.arrival) && it.arrival.message.at <= shown.notification.`when` &&
                    it.arrival.message.binnedAt == null && (!it.arrival.message.read || shown.isSticky(all))
            }
            val newest = left.lastOrNull()
            // An unanswered lookup is not proof that the message is gone. Until all of them are there the notification stays covered:
            // its buttons must not act on a message that nobody saw, and none may go from it without a word.
            if (newest == null && candidates.size > LINES || !(candidates.takeLast(LINES) - found.map { it.ref }.toSet()).all(isMissing)) {
                watchUnlock()
                continue
            }
            val allowed = newest?.let { allowsBill(it.arrival) } == true
            change {
                val settings = settingsNow()
                if (settings === CAREFUL || isLocked() || active(shown.tag)?.isSame(shown) != true) return@change
                if (newest == null) return@change cancel(shown.tag)
                if (refs.size > 1) {
                    val unread = candidates.dropLast(LINES) + left.map { it.ref }
                    showLeft(shown, unread, left, emptySet(), settings, allowed)
                    return@change
                }
                val arrival = newest.arrival
                if (arrival.message.at != shown.notification.`when`) return@change
                val plan = Plan.of(arrival, settings, allowBill = allowed)
                if (plan == null || conversationOnScreen() == arrival.conversation.id || arrival.message.read && !shown.isSticky(settings)) cancel(shown.tag)
                else show(shown.tag, arrival, plan, settings, listOf(newest.ref), null, silent = true)
            }
        }
    }

    companion object {
        /**
         * Two messages of one chat in the same moment: the second one must see the first. One for the process: the small
         * telephony without the index may still be at work when the whole one starts.
         */
        private val lock = Mutex()
        /** Given to Android and not seen on the screen yet, by tag. Guarded by itself. */
        private val coming = HashMap<String, Post>()
        /** When [active] last looked. */
        @Volatile private var looked = 0L
        /** Given to Android by the one who holds [lock]. */
        private val sent = ArrayList<Post>()
        const val ID = 1
        const val CONVERSATION = "messages.conversation"
        const val REFS = "messages.refs"
        private const val LINE_ID = "messages.lineId"
        /** The message of ours that a "Not sent" is about. */
        private const val ABOUT = "messages.about"
        const val FACE = "messages.face"
        const val STAMP = "messages.stamp"
        /** The first, unsorted version was allowed to ring, so the sorted one must not ring again. */
        const val RANG = "messages.rang"
        /** The first version made no sound only because another message had just made one. */
        const val QUIETED = "messages.quieted"
        /** The first version made no sound only because it is night. */
        const val NIGHT = "messages.night"
        /** The first version made no sound only because nobody could say who the sender is. */
        const val UNSURE = "messages.unsure"
        /** See [cover]. */
        private const val OWNER = "messages.owner"
        private const val ACTIONS = "messages.actions"
        private const val RESTORE = "messages.restore"
        private const val MONEY = "messages.money"
        /** One of its lines holds a code, whatever the settings say. */
        private const val CODE_IN = "messages.code"
        /** The same for a notification that says nothing until the unlock. */
        private const val COVERS_CODE = "messages.code.covered"
        /** The only message here that may be a code, until the AI model has read it. */
        private const val MAY_BE_CODE = "messages.code.maybe"
        /** Until this moment a sticky code is held as a banner. */
        const val BANNER_UNTIL = "messages.banner"
        /** When a sticky code came. [liftIfNeeded] changes the time of its notification. */
        private const val CODE_AT = "messages.code.at"
        /** The channel on which a sticky code rang. The user may have limited that one in Android's settings. */
        private const val OWN_CHANNEL = "messages.channel"
        const val BANNER_STAYS = 60_000L
        /** So much longer a sticky code is put on the lock screen once more when the phone is locked. */
        const val CODE_FRESH = 4 * 60_000L
        private const val HOME_TRIES = 5
        private const val UNKNOWN = "?"
        private const val NOBODY = "-"
        private val KEPT = setOf(CONVERSATION, REFS, ABOUT, RANG, QUIETED, NIGHT, UNSURE, MAY_BE_CODE)
        const val NEW = "new:"
        const val GROUP = "group:"
        private const val STICKY_CODE = "sticky:"
        const val REMINDER = "reminder:"
        const val TEST = "test"
        const val LOCKED = "locked"
        private const val DAMAGED = "damaged"
        private const val LOST = "lost"
        private const val NO_SIM = -1
        /** Stands for the id of a message that is not in the outbox. */
        private const val NOT_KEPT = 0L
        private const val RESULT_STAYS = 30_000L
        /** More than this helps nobody. */
        const val MAX_SHOWN = 18
        /** Android drops new notifications of an app from the 25th on; the group entries count too. */
        private const val ANDROID_LIMIT = 24
        private val MESSAGES = listOf(NEW, "chat:", "message:", LOCKED)
        /** The index answers this from memory or one look at the disk. */
        private const val KNOWN_WAIT = 500L
        /** The same for another message of a chat, which is only known in the lock. Without an answer it has no "Remind" button. */
        private const val IN_LOCK = 100L
        /** For so long an answer about Ignore counts. */
        private const val IGNORE_HOLDS = 100L
        /** Shorter than [Inbound.OVERDUE]: else the first version rings, and this one, silent, ends its sound at once. */
        private const val KNOWN_WAIT_LAST = 2_000L
        private const val POST_TRIES = 3
        private const val REBUILD_TRIES = 3
        private const val LINES = 25
        /** Android takes it over in its own time. Posting again too early would ring twice. */
        private const val ARRIVAL_WAIT = 1_100L
        private const val ARRIVAL_PAUSE = 60L
        private const val NOT_SHOWN = "Android did not show the notification"
        private val CODE = Regex("""(?<!\p{Nd})\p{Nd}{3,4}(?: *|-)\p{Nd}{1,4}(?!\p{Nd})""")
        private const val TEST_STAYS = 60_000L
        const val EVENING = 20
        const val MORNING = 9
        private val LABELS = mapOf(
            Button.READ to R.string.tel_action_read, Button.DELETE to R.string.tel_action_delete, Button.ARCHIVE to R.string.tel_action_archive,
            Button.PAID to R.string.tel_action_paid, Button.REMIND to R.string.tel_action_remind, Button.BLOCK to R.string.tel_action_block,
        )

        /** Our small database was damaged and is empty now. */
        fun lostScheduled(context: Context) {
            runCatching {
                val shown = NotificationCompat.Builder(context, Channels(context).ensure(ChannelKey.Failed, null, true)).setSmallIcon(R.drawable.tel_ic_warning)
                    .setContentTitle(context.getString(R.string.tel_scheduled_lost)).setCategory(NotificationCompat.CATEGORY_ERROR).setAutoCancel(true)
                    .setContentIntent(OpenIntent.pending(context, OpenIntent.list(context)))
                context.getSystemService(NotificationManager::class.java).notify(DAMAGED, ID, shown.build())
            }
        }

        /** Before the first unlock no text and no setting can be read. */
        fun beforeUnlock(context: Context) = post(context, LOCKED, R.string.tel_new_message)

        /** A message from before the first unlock that no storage took. This one stays after the unlock. */
        fun lostMessage(context: Context) = post(context, LOST, R.string.tel_unreadable)

        private fun post(context: Context, tag: String, title: Int) {
            val channel = Channels(context).ensure(ChannelKey.New, null, true)
            val shown = NotificationCompat.Builder(context, channel).setSmallIcon(R.drawable.tel_ic_message)
                .setContentTitle(context.getString(title)).setCategory(NotificationCompat.CATEGORY_MESSAGE).setAutoCancel(true)
                .setContentIntent(OpenIntent.pending(context, OpenIntent.list(context)))
            runCatching { context.getSystemService(NotificationManager::class.java).notify(tag, ID, shown.build()) }
        }
    }
}
