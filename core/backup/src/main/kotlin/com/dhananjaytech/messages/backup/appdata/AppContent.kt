package com.dhananjaytech.messages.backup.appdata

import com.dhananjaytech.messages.backup.badFile
import com.dhananjaytech.messages.backup.format.backupJson
import com.dhananjaytech.messages.backup.store.KnownMessages
import com.dhananjaytech.messages.backup.store.MessageKey
import com.dhananjaytech.messages.backup.store.MessageRef
import com.dhananjaytech.messages.backup.store.MessageStore
import com.dhananjaytech.messages.model.BlockRule
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.CategoryRepository
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.RuleCondition
import com.dhananjaytech.messages.model.SettingsRepository
import com.dhananjaytech.messages.model.SimFilter
import com.dhananjaytech.messages.model.SimLook
import com.dhananjaytech.messages.model.SimRule
import com.dhananjaytech.messages.model.SortRule
import com.dhananjaytech.messages.model.SpamRepository
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.ChatOverrides
import com.dhananjaytech.messages.model.settings.ChatWallpaper
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import com.dhananjaytech.messages.model.settings.SettingsCodec
import kotlinx.coroutines.flow.first
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray

/** Everything in a backup that is not a message, one small JSON file for each part. */
internal class AppContent(
    private val settings: SettingsRepository,
    private val categories: CategoryRepository,
    private val spam: SpamRepository,
    private val data: AppDataStore,
    /** False when this phone cannot open a photo or sound that a setting names. */
    private val canOpen: (uri: String) -> Boolean,
    /** Those that are in this phone now. */
    private val sims: () -> List<SimData> = { emptyList() },
) {
    suspend fun marks(refs: List<MessageRef>) = data.marks(refs)
    suspend fun mergeMarks(marks: Map<MessageRef, MessageMarks>) = data.mergeMarks(marks)

    /** The parts of a settings file. They need no message. */
    suspend fun readSettings(): Map<String, String> = linkedMapOf(
        SETTINGS to SettingsCodec.encode(settings.settings.value),
        SIMS to encode(SimData.serializer(), sims()),
        CATEGORIES to encode(Category.serializer(), categories.categories.first()),
        RULES to encode(SortRule.serializer(), categories.rules.first()),
        BLOCKS to encode(BlockRule.serializer(), spam.blockRules.first()),
    )

    suspend fun read(store: MessageStore): Map<String, String> {
        val now = settings.settings.value
        fun key(ref: MessageRef?): Long? = when (ref?.kind) {
            null -> null
            MessageRef.Kind.SMS -> store.sms(ref.id)?.let(MessageKey::of)
            MessageRef.Kind.MMS -> store.mms(ref.id)?.let(MessageKey::of)
        }
        fun country(ref: MessageRef?): Int? = ref?.takeIf { it.kind == MessageRef.Kind.SMS }?.let { store.sms(it.id) }?.let { MessageKey.country(it.address) }
        return readSettings() + linkedMapOf(
            CHATS to encode(ChatState.serializer(), data.chats(now.chats.keys + now.lock.chats)),
            CORRECTIONS to encode(SavedCorrectionData.serializer(), data.corrections().map { it.toData() }),
            ACCOUNTS to encode(AccountChoice.serializer(), data.accounts()),
            REMINDERS to encode(ReminderData.serializer(), data.reminders().map {
                it.reminder.toData(key(it.source), key(it.paidBy)).copy(
                    sourceCopy = it.source?.let(store::copyNumber) ?: 0, paidByCopy = it.paidBy?.let(store::copyNumber) ?: 0,
                    sourceCountry = country(it.source), paidByCountry = country(it.paidBy),
                )
            }),
        )
    }

    /** Checks every part before anything changes. True if something can merge even without the settings. */
    suspend fun check(parts: Map<String, String>): Boolean {
        decode(SimData.serializer(), parts[SIMS])
        val tabs = decode(Category.serializer(), parts[CATEGORIES])
        val rules = decode(SortRule.serializer(), parts[RULES]).isNotEmpty()
        val blocks = decode(BlockRule.serializer(), parts[BLOCKS]).isNotEmpty()
        val chats = decode(ChatState.serializer(), parts[CHATS]).isNotEmpty()
        val corrections = decode(SavedCorrectionData.serializer(), parts[CORRECTIONS]).isNotEmpty()
        val accounts = decode(AccountChoice.serializer(), parts[ACCOUNTS]).isNotEmpty()
        val reminders = reminders(parts[REMINDERS]).isNotEmpty()
        return rules || blocks || chats || corrections || accounts || reminders || tabs.isNotEmpty() && tabs != categories.categories.first()
    }

    /** Runs after the messages are in place, so that chats and reminders find them. */
    suspend fun merge(parts: Map<String, String>, known: KnownMessages, withSettings: Boolean) {
        val chatIds = data.mergeChats(decode(ChatState.serializer(), parts[CHATS]))
        data.mergeCorrections(decode(SavedCorrectionData.serializer(), parts[CORRECTIONS]).map { it.toModel() })
        data.mergeAccounts(decode(AccountChoice.serializer(), parts[ACCOUNTS]))
        data.mergeReminders(
            reminders(parts[REMINDERS]).map { LinkedReminder(it.toModel(), it.source?.let { key -> known.findLinked(key, it.sourceCopy, it.sourceCountry) }, it.paidBy?.let { key -> known.findLinked(key, it.paidByCopy, it.paidByCountry) }) },
        )
        mergeRules(parts)
        if (withSettings) mergeSettings(parts, chatIds)
    }

    /**
     * Tabs, rules and the block list. Those that exist only on this phone stay. A tab that is the same is not saved: the
     * app takes a saved tab as the user's own, and it would no longer follow the standard one of a later version.
     */
    suspend fun mergeRules(parts: Map<String, String>) {
        val tabs = decode(Category.serializer(), parts[CATEGORIES])
        if (tabs.isNotEmpty()) {
            val here = categories.categories.first()
            tabs.filterNot { it in here }.forEach { categories.save(it) }
            val now = categories.categories.first().map { it.id }
            val wanted = tabs.mapTo(mutableListOf()) { it.id }
            // A tab that the file does not know, such as one of a newer version, stays in front of the tab that follows it here.
            for (i in now.indices.reversed()) if (now[i] !in wanted) wanted.add(now.getOrNull(i + 1)?.let(wanted::indexOf) ?: wanted.size, now[i])
            if (now != wanted) categories.reorder(wanted)
        }
        // The newest rule stands first and wins. It is saved last, so it is the newest one here too.
        decode(SortRule.serializer(), parts[RULES]).asReversed().forEach { categories.saveRule(it.forOtherPhone()) }
        decode(BlockRule.serializer(), parts[BLOCKS]).forEach { spam.save(it) }
    }

    suspend fun mergeSettings(parts: Map<String, String>, chatIds: Map<ConversationId, ConversationId> = emptyMap()) {
        // Settings of a newer app stay out. The messages of the same file come back all the same.
        val restored = parts[SETTINGS]?.let(SettingsCodec::decode) ?: return
        val oldSims = decode(SimData.serializer(), parts[SIMS])
        val simsHere = sims()
        settings.save { restored.forOtherPhone(it, chatIds, canOpen, looksHere(restored.sims.looks, oldSims, it.sims.looks, simsHere)) }
    }

    fun hasReadableSettings(parts: Map<String, String>) = parts[SETTINGS]?.let(SettingsCodec::decode) != null

    /** The settings of the file lock something. */
    fun hasLock(parts: Map<String, String>) = parts[SETTINGS]?.let(SettingsCodec::decode)?.lock?.let { it.scope != LockScope.OFF } == true

    private fun <T> encode(serializer: KSerializer<T>, list: List<T>) = backupJson.encodeToString(ListSerializer(serializer), list)

    companion object {
        fun reminders(json: String?) = decode(ReminderData.serializer(), json)

        /**
         * An entry that this version does not know, such as a new kind of rule, is left out, so that a file of a newer app
         * still brings the rest. When no entry can be read the part is damaged.
         */
        private fun <T> decode(serializer: KSerializer<T>, json: String?): List<T> {
            if (json == null) return emptyList()
            val entries = try {
                backupJson.parseToJsonElement(json) as? JsonArray ?: badFile("App data is no list")
            } catch (e: SerializationException) {
                badFile("App data cannot be read", e)
            }
            val known = entries.mapNotNull { runCatching { backupJson.decodeFromJsonElement(serializer, it) }.getOrNull() }
            return if (known.isEmpty() && entries.isNotEmpty()) badFile("App data cannot be read") else known
        }

        const val SETTINGS = "settings"
        const val SIMS = "sims"
        const val CATEGORIES = "categories"
        const val RULES = "rules"
        const val BLOCKS = "blocks"
        const val CHATS = "chats"
        const val CORRECTIONS = "corrections"
        const val ACCOUNTS = "accounts"
        const val REMINDERS = "reminders"
        val NAMES = setOf(SETTINGS, SIMS, CATEGORIES, RULES, BLOCKS, CHATS, CORRECTIONS, ACCOUNTS, REMINDERS)
    }
}

/**
 * Names and colours of SIMs, for the SIMs that are in this phone too. The ids of SIMs differ between phones, so a SIM is
 * known by its phone number only: the one that Android tells, or the one that the user typed. What the user chose here wins.
 */
internal fun looksHere(old: Map<Int, SimLook>, oldSims: List<SimData>, here: Map<Int, SimLook>, simsHere: List<SimData>): Map<Int, SimLook> {
    fun person(number: String?) = number?.takeIf { text -> text.count { it.isDigit() } >= 7 }?.let(MessageKey::addressKey)
    val byNumber = old.entries.mapNotNull { (id, look) -> person(look.number ?: oldSims.find { it.id == id }?.number)?.let { it to look } }.toMap()
    val back = simsHere.mapNotNull { sim ->
        val mine = here[sim.id] ?: SimLook()
        val look = byNumber[person(mine.number ?: sim.number)] ?: return@mapNotNull null
        sim.id to SimLook(mine.label ?: look.label, mine.colour ?: look.colour, mine.shortName ?: look.shortName, mine.number ?: look.number)
    }
    return here + back
}

/**
 * Android gives SIMs new numbers on another phone. A rule or a setting that names a SIM could then send from the
 * wrong one, so these choices are not restored: the user is asked again.
 */
internal fun SortRule.forOtherPhone(): SortRule = if (conditions.any { it is RuleCondition.OnSim }) copy(enabled = false) else this

internal fun AppSettings.forOtherPhone(
    current: AppSettings,
    chatIds: Map<ConversationId, ConversationId>,
    canOpen: (String) -> Boolean,
    simLooks: Map<Int, SimLook> = current.sims.looks,
): AppSettings {
    fun here(id: ConversationId) = chatIds[id] ?: id
    fun wallpaper(it: ChatWallpaper) = if (it is ChatWallpaper.Photo && !canOpen(it.uri)) ChatWallpaper.None else it
    fun overrides(it: ChatOverrides) = it.copy(
        simId = null,
        sound = it.sound?.takeIf(canOpen),
        look = it.look?.let { look -> look.copy(wallpaper = look.wallpaper?.let(::wallpaper)) },
    )
    val restoredChats = chats.map { (id, choice) -> here(id) to overrides(choice) }.filter { it.second != ChatOverrides() }.map { (id, choice) ->
        val mine = current.chats[id] ?: return@map id to choice
        // The SIM is one of this phone. A text that is hidden on one of the two phones stays hidden.
        id to choice.copy(simId = mine.simId, hideText = if (mine.hideText == true) true else choice.hideText)
    }
    return copy(
        look = look.copy(chatWallpaper = wallpaper(look.chatWallpaper)),
        sims = sims.copy(
            filter = SimFilter.All,
            replyWith = if (sims.replyWith.rule == SimRule.FIXED) current.sims.replyWith else sims.replyWith.copy(simId = null),
            newMessagesWith = if (sims.newMessagesWith.rule == SimRule.FIXED) current.sims.newMessagesWith else sims.newMessagesWith.copy(simId = null),
            looks = simLooks,
        ),
        lock = lock.copy(chats = lock.chats.mapTo(mutableSetOf(), ::here)).joinedWith(current.lock),
        notifications = notifications.copy(
            lockScreen = maxOf(notifications.lockScreen, current.notifications.lockScreen), preview = notifications.preview && current.notifications.preview,
        ),
        money = money.copy(hideAmounts = money.hideAmounts || current.money.hideAmounts),
        chats = current.chats + restoredChats,
        // The places, the schedule and the password belong to this phone. A schedule from the file could write open copies here, in the night and without a question.
        backup = current.backup.copy(includePictures = backup.includePictures, keepFiles = backup.keepFiles, wifiOnly = backup.wifiOnly),
        phoneId = current.phoneId,
        startDone = current.startDone,
    )
}

/**
 * A file never opens what is closed on this phone, and what was closed on the other one stays closed here: every lock that
 * is on in one of the two is on, with the stricter of the two choices. A phone where nothing was chosen takes the file's.
 */
private fun LockSettings.joinedWith(here: LockSettings): LockSettings {
    if (here == LockSettings()) return this
    val delays = listOfNotNull(afterSeconds.takeIf { scope != LockScope.OFF }, here.afterSeconds.takeIf { here.scope != LockScope.OFF })
    return parts.fold(here) { all, part -> all.with(part, true) }.copy(
        chats = chats + here.chats,
        afterSeconds = delays.minOrNull() ?: here.afterSeconds,
        hideInRecents = hideInRecents || here.hideInRecents,
        hideCodesWhenSharing = hideCodesWhenSharing || here.hideCodesWhenSharing,
    )
}
