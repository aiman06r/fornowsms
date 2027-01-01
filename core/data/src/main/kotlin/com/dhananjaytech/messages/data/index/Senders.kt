package com.dhananjaytech.messages.data.index

import android.telephony.PhoneNumberUtils
import android.util.LruCache
import com.dhananjaytech.messages.intel.SenderInfo
import com.dhananjaytech.messages.intel.SmsInput
import com.dhananjaytech.messages.intel.SmsIntel

/** Turns raw senders into chat keys, always by the engine's own rules, so that a contact and a message can never disagree. */
class Senders(private val intel: SmsIntel, val region: () -> String) {
    private val cache = LruCache<String, SenderInfo>(4_000)

    @Volatile private var country = ""

    fun info(address: String): SenderInfo {
        val here = region()
        if (here != country) { cache.evictAll(); country = here }
        return cache.get(address) ?: read(address, here).also { cache.put(address, it) }
    }

    private fun read(address: String, here: String): SenderInfo {
        val info = intel.analyze(SmsInput(address, "", 0, region = here)).sender
        // The engine knows the numbers of some countries, Android those of all.
        if (!info.isPhoneNumber || here == "IN" || '+' in address) return info
        return PhoneNumberUtils.formatNumberToE164(address, here)?.let { info.copy(groupKey = "$PHONE$it") } ?: info
    }

    /** One person, one company, or one set of people. [recipients] are the other people of Android's thread. */
    fun chat(address: String, recipients: List<String> = emptyList()): String {
        val people = recipients.map(::single).distinct()
        return if (people.size > 1) GROUP + people.sorted().joinToString(",") else single(address.ifBlank { recipients.firstOrNull().orEmpty() })
    }

    private fun single(address: String) = if ('@' in address) MAIL + address.trim().lowercase() else info(address).groupKey

    fun forget() = cache.evictAll()

    companion object {
        private const val GROUP = "g:"
        private const val MAIL = "mail:"
        const val PHONE = "tel:"
        private const val SHORT = "num:"

        fun isGroup(chat: String) = chat.startsWith(GROUP)
        /** People, groups and short numbers have one conversation. Only a company is split by category. */
        fun isOneChat(chat: String) = chat.startsWith(PHONE) || chat.startsWith(GROUP) || chat.startsWith(MAIL) || chat.startsWith(SHORT)
        fun isPerson(chat: String) = chat.startsWith(PHONE) || chat.startsWith(MAIL)
        /** People and groups. The app learns nothing from their messages. */
        fun isPrivate(chat: String) = isPerson(chat) || isGroup(chat)
        fun canReply(chat: String) = isOneChat(chat)

        fun conversation(chat: String, category: String) = if (isOneChat(chat)) chat else "$chat/$category"
        fun chatOf(conversation: String) = if (isOneChat(conversation)) conversation else conversation.substringBeforeLast(SPEND, conversation.substringBeforeLast('/'))
        /** The numbers under which the people of [conversation] were filed: "+919000000091", or "57575" when nothing says the country. */
        fun filedAs(conversation: String): List<String> =
            chatOf(conversation).removePrefix(GROUP).split(',').filter { it.startsWith(PHONE) || it.startsWith(SHORT) }.map { it.substringAfter(':') }
        /** The tab of a chat with a company. */
        fun tabOf(conversation: String) = conversation.substring(chatOf(conversation).length).removePrefix("/")
        /** The name of a spending tab can have a "/" of its own: "hdr:HDFCBK/spend-emi/loan". */
        private const val SPEND = "/spend-"
    }
}
