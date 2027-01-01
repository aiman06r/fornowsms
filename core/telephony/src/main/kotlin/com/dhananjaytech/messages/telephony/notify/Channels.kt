package com.dhananjaytech.messages.telephony.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.NotifyMode
import com.dhananjaytech.messages.telephony.R

/**
 * One channel for each category, and one for a person when the user chose it. Android lets nobody but the user change a
 * channel after it is made, so another mode means another id. The user's own changes in Android's settings always win.
 */
class Channels(private val context: Context) {
    private val manager get() = context.getSystemService(NotificationManager::class.java)

    fun id(key: ChannelKey, vibrate: Boolean = true): String {
        val shake = if (vibrate) "" else ":still"
        return when (key) {
            is ChannelKey.OfCategory -> CATEGORY + key.id.value + mode(key.mode) + shake
            is ChannelKey.OfChat -> CHAT + key.id.value.hash() + mode(key.mode) + (key.sound?.let { ":" + it.hash() } ?: "") + shake
            ChannelKey.New -> "new$shake"
            ChannelKey.Sticky -> STICKY
            ChannelKey.Scam -> "scam"
            ChannelKey.Reminders -> "reminders"
            ChannelKey.Failed -> "failed"
        }
    }

    /**
     * Makes the channel if it is missing and returns its id. [name] = the person or the category in the user's words.
     * [shortcut] is asked only for a new channel of a person.
     */
    fun ensure(key: ChannelKey, name: String?, vibrate: Boolean, words: Context = context, shortcut: () -> String? = { null }): String {
        val id = id(key, vibrate)
        // Android keeps the user's changes on the old id. An app setting must never bypass a block or a mute.
        val current = manager.getNotificationChannel(id)
        if (current?.importance == NotificationManager.IMPORTANCE_NONE) return id
        val other = id(key, !vibrate)
        if (other != id) {
            val prior = manager.getNotificationChannel(other)
            if (prior != null && (prior.importance == NotificationManager.IMPORTANCE_NONE || prior.onLock() < current.onLock() || prior.onLock() == current.onLock() && prior.restricted() && current?.restricted() != true)) return other
        }
        if (current != null) return id
        val quiet = when (key) {
            is ChannelKey.OfCategory -> key.mode != NotifyMode.SOUND
            is ChannelKey.OfChat -> key.mode != NotifyMode.SOUND
            ChannelKey.Scam -> true
            else -> false
        }
        val channel = NotificationChannel(id, name ?: label(key, words), if (quiet) NotificationManager.IMPORTANCE_LOW else NotificationManager.IMPORTANCE_HIGH)
        channel.enableVibration(vibrate && !quiet && key != ChannelKey.Sticky)
        channel.setShowBadge(!(key is ChannelKey.OfCategory && (key.id == CategoryId.OFFERS || key.id == CategoryId.SPAM)) && key != ChannelKey.Scam)
        if (key is ChannelKey.OfChat) {
            group(CHATS, words.getString(R.string.tel_channel_group_chats))
            channel.group = CHATS
            if (key.sound != null && !quiet) channel.setSound(Uri.parse(key.sound), SOUND)
            if (Build.VERSION.SDK_INT >= 30) shortcut()?.let { channel.setConversationId(ensure(ChannelKey.New, null, vibrate, words), it) }
        } else {
            group(MESSAGES, words.getString(R.string.tel_channel_group_messages))
            channel.group = MESSAGES
            if (key == ChannelKey.Sticky) channel.setSound(null, null)
            else if (!quiet) channel.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION), SOUND)
            // Their payments came through this channel before, and the user may have changed it in Android's settings.
            if (key is ChannelKey.OfCategory && (key.id == CategoryId.HEALTH || key.id == CategoryId.FOOD)) manager.getNotificationChannel(id(key.copy(id = CategoryId.MONEY), vibrate))?.let {
                channel.importance = it.importance
                channel.setSound(it.sound, it.audioAttributes)
                channel.enableVibration(it.shouldVibrate())
            }
        }
        manager.createNotificationChannel(channel)
        return id
    }

    /**
     * After a change of the settings, the categories or the language: makes what is missing, names everything in the
     * language of [words] and removes what is no longer used. Android takes the notifications of a removed channel off the
     * screen. So a channel that still has one stays until a later call; nothing new goes to it. [coming] = the channels of those
     * that Android is still taking over.
     */
    fun sync(settings: AppSettings, categories: List<Category>, words: Context, coming: Set<String> = emptySet(), nameOf: (Category, Context) -> String?) {
        val vibrate = settings.notifications.vibrate
        val wanted = HashSet<String>()
        group(MESSAGES, words.getString(R.string.tel_channel_group_messages))
        if (manager.notificationChannelGroups.any { it.id == CHATS }) group(CHATS, words.getString(R.string.tel_channel_group_chats))
        for (key in listOf(ChannelKey.New, ChannelKey.Scam, ChannelKey.Reminders, ChannelKey.Failed)) wanted += ensure(key, null, vibrate, words).also { rename(it, label(key, words)) }
        if (settings.otp.sticky) wanted += ensure(ChannelKey.Sticky, null, vibrate, words).also { rename(it, label(ChannelKey.Sticky, words)) }
        for (category in categories.filter { it.id != CategoryId.ALL }) {
            val mode = settings.notifications.modeOf(category.id)
            if (mode == NotifyMode.NONE) continue
            val name = category.name ?: builtIn(category.id)?.let(words::getString) ?: runCatching { nameOf(category, words) }.getOrNull() ?: category.iconKey
            wanted += ensure(ChannelKey.OfCategory(category.id, mode), name, vibrate, words).also { rename(it, name) }
        }
        // A person's channel is made with the first message, when the name is known.
        for ((chat, own) in settings.chats) if (own.notify != null || own.sound != null) {
            wanted += id(ChannelKey.OfChat(chat, own.notify ?: NotifyMode.SOUND, own.sound), vibrate)
            wanted += id(ChannelKey.OfChat(chat, NotifyMode.SILENT, own.sound), vibrate)
        }
        // No answer: nobody knows what is on the screen, so everything stays.
        val inUse = runCatching { manager.activeNotifications.map { it.notification.channelId }.toSet() + coming }.getOrNull() ?: return
        for (channel in manager.notificationChannels) {
            val ours = channel.id.startsWith(CATEGORY) || channel.id.startsWith(CHAT) || channel.id.startsWith("new") || channel.id == STICKY
            if (ours && channel.id !in wanted && channel.id !in inUse && !channel.restricted()) manager.deleteNotificationChannel(channel.id)
        }
    }

    private fun NotificationChannel.restricted() = isQuieted() || hidesOnLock()

    private fun NotificationChannel.isQuieted() = importance == NotificationManager.IMPORTANCE_NONE ||
        (":sound" in id || id.startsWith("new")) && (importance < NotificationManager.IMPORTANCE_HIGH || sound == null) ||
        Build.VERSION.SDK_INT >= 30 && hasUserSetSound() || Build.VERSION.SDK_INT >= 29 && hasUserSetImportance()

    /** Only for an unclassified message. Its final channel may be one the user silenced. */
    fun hasQuietOverride() = manager.notificationChannels.any {
        (it.id.startsWith(CATEGORY) || it.id.startsWith(CHAT)) && it.isQuieted()
    } || Build.VERSION.SDK_INT >= 28 && manager.notificationChannelGroups.any { (it.id == MESSAGES || it.id == CHATS) && it.isBlocked }

    /** True when the user switched this channel, or the whole group it is in, off in Android's settings. */
    fun isOff(id: String): Boolean {
        val channel = manager.getNotificationChannel(id) ?: return false
        if (channel.importance == NotificationManager.IMPORTANCE_NONE) return true
        return Build.VERSION.SDK_INT >= 28 && channel.group?.let(manager::getNotificationChannelGroup)?.isBlocked == true
    }

    /** What Android shows of this channel on the lock screen: everything, unless the user chose less there. */
    private fun NotificationChannel?.onLock() = this?.lockscreenVisibility?.takeIf { it in Notification.VISIBILITY_SECRET..Notification.VISIBILITY_PRIVATE } ?: Notification.VISIBILITY_PUBLIC
    private fun NotificationChannel.hidesOnLock() = onLock() != Notification.VISIBILITY_PUBLIC

    fun exists(id: String) = manager.getNotificationChannel(id) != null

    /** The user keeps codes off the lock screen, or off altogether, in Android's settings. "Silent" and "Sound" are two channels: what is hidden on one stays hidden after a change. */
    fun hidesCodes() = offTheLock(NotifyMode.SOUND) != null || offTheLock(NotifyMode.SILENT) != null
    private fun offTheLock(mode: NotifyMode) = listOf(true, false).map { id(ChannelKey.OfCategory(CategoryId.OTP, mode), it) }.firstOrNull { isOff(it) || manager.getNotificationChannel(it)?.hidesOnLock() == true }

    /** True when Android shows all of this channel on the lock screen. */
    fun showsOnLock(id: String) = !isOff(id) && manager.getNotificationChannel(id)?.hidesOnLock() == false

    /** True when the lock screen shows less of [id] than of [other]. */
    fun showsLess(id: String, other: String) = manager.getNotificationChannel(id).onLock() < manager.getNotificationChannel(other).onLock()

    /** The channel that keeps the banner of a code from [own] on the screen. Null = the user wants no banner, keeps it off the lock screen, or gave that channel a sound: it would ring each time. */
    fun banner(own: String, words: Context): String? {
        val from = manager.getNotificationChannel(own) ?: return null
        if (isOff(own) || from.hidesOnLock() || from.importance < NotificationManager.IMPORTANCE_HIGH) return null
        val to = manager.getNotificationChannel(ensure(ChannelKey.Sticky, null, vibrate = false, words)) ?: return null
        return to.id.takeIf { to.importance >= NotificationManager.IMPORTANCE_HIGH && !to.isLoud() }
    }
    private fun NotificationChannel.isLoud() = sound != null || shouldVibrate()

    /** A channel of codes that the user changed in Android's settings: quiet, off, off the lock screen, or a sound where the banner is only kept. */
    fun hidingCodes(): String? = listOf(true, false).flatMap { vibrate -> CODE_CHANNELS.map { id(it, vibrate) } }.firstOrNull { id ->
        val channel = manager.getNotificationChannel(id) ?: return@firstOrNull false
        isOff(id) || channel.importance < NotificationManager.IMPORTANCE_HIGH || channel.hidesOnLock() || id == STICKY && channel.isLoud()
    } ?: offTheLock(NotifyMode.SILENT)

    private fun rename(id: String, name: String) {
        val channel = manager.getNotificationChannel(id) ?: return
        if (channel.name?.toString() == name) return
        channel.name = name
        manager.createNotificationChannel(channel)
    }

    private fun group(id: String, name: String) = manager.createNotificationChannelGroup(NotificationChannelGroup(id, name))

    private fun label(key: ChannelKey, words: Context): String = when (key) {
        is ChannelKey.OfCategory -> words.getString(builtIn(key.id) ?: R.string.tel_category_other)
        is ChannelKey.OfChat -> words.getString(R.string.tel_channel_group_chats)
        ChannelKey.New -> words.getString(R.string.tel_channel_new)
        ChannelKey.Sticky -> words.getString(R.string.tel_channel_sticky)
        ChannelKey.Scam -> words.getString(R.string.tel_channel_scam)
        ChannelKey.Reminders -> words.getString(R.string.tel_channel_reminders)
        ChannelKey.Failed -> words.getString(R.string.tel_channel_failed)
    }

    private fun builtIn(category: CategoryId): Int? = when (category) {
        CategoryId.PERSONAL -> R.string.tel_category_personal
        CategoryId.MONEY -> R.string.tel_category_money
        CategoryId.OTP -> R.string.tel_category_otp
        CategoryId.BILLS -> R.string.tel_category_bills
        CategoryId.TRAVEL -> R.string.tel_category_travel
        CategoryId.ORDERS -> R.string.tel_category_orders
        CategoryId.SERVICES -> R.string.tel_category_services
        CategoryId.OFFERS -> R.string.tel_category_offers
        CategoryId.SPAM -> R.string.tel_category_spam
        else -> null
    }

    private fun mode(mode: NotifyMode) = if (mode == NotifyMode.SOUND) ":sound" else ":silent"
    private fun String.hash() = Integer.toHexString(hashCode())

    private companion object {
        const val CATEGORY = "category:"
        const val CHAT = "chat:"
        const val MESSAGES = "messages"
        const val CHATS = "chats"
        const val STICKY = "sticky"
        val CODE_CHANNELS = listOf(ChannelKey.OfCategory(CategoryId.OTP, NotifyMode.SOUND), ChannelKey.Sticky)
        val SOUND: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    }
}
