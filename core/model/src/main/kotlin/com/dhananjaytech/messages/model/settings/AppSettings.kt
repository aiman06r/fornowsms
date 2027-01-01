package com.dhananjaytech.messages.model.settings

import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.SimRule
import com.dhananjaytech.messages.model.SimSettings
import kotlinx.serialization.Serializable

/**
 * Every setting of the app in one immutable value. Each field has a default, so an old file still loads.
 * To add a setting: add a field with a default here (or in a class below), then read it from
 * `graph.settings.settings` and change it with `graph.settings.update { ... }`. See ARCHITECTURE.md.
 */
@Serializable
data class AppSettings(
    val look: LookSettings = LookSettings(),
    val home: HomeLayoutSettings = HomeLayoutSettings(),
    val screens: ScreenOptions = ScreenOptions(),
    val tabs: TabSettings = TabSettings(),
    val sims: SimSettings = SimSettings(),
    val notifications: NotificationSettings = NotificationSettings(),
    val swipes: SwipeSettings = SwipeSettings(),
    val sending: SendSettings = SendSettings(),
    val otp: OtpSettings = OtpSettings(),
    val spam: SpamSettings = SpamSettings(),
    val bin: BinSettings = BinSettings(),
    val cleanUp: CleanUpSettings = CleanUpSettings(),
    val money: MoneySettings = MoneySettings(),
    val backup: BackupSettings = BackupSettings(),
    val lock: LockSettings = LockSettings(),
    val language: LanguageSettings = LanguageSettings(),
    val developer: DeveloperSettings = DeveloperSettings(),
    /** Choices for single chats. A chat that is not in the map uses the app's settings. */
    val chats: Map<ConversationId, ChatOverrides> = emptyMap(),
    /** True after the first-start pages are finished. */
    val startDone: Boolean = false,
    val savedThemes: List<SavedTheme> = emptyList(),
    /**
     * A random id of the phone these settings were last used on. Android's phone-to-phone move copies this file; the
     * app sees the other id at its first start there and calls [forNewPhone]. Null = not marked yet.
     */
    val phoneId: String? = null,
) {
    /**
     * These settings on another phone. Android gives SIMs other numbers there, so every choice that names a SIM goes:
     * a kept one could send from the wrong SIM. The user is asked again.
     */
    fun forNewPhone(phoneId: String): AppSettings = copy(
        sims = SimSettings(
            replyWith = if (sims.replyWith.rule == SimRule.FIXED) SimSettings().replyWith else sims.replyWith.copy(simId = null),
            newMessagesWith = if (sims.newMessagesWith.rule == SimRule.FIXED) SimSettings().newMessagesWith else sims.newMessagesWith.copy(simId = null),
        ),
        chats = chats.mapValues { it.value.copy(simId = null) }.filterValues { it != ChatOverrides() },
        phoneId = phoneId,
    )
}

@Serializable
enum class BottomTab { MESSAGES, REMINDERS, MONEY, SETTINGS }

@Serializable
data class TabSettings(
    /** The category tab the inbox opens on. */
    val start: CategoryId = CategoryId.ALL,
    /** Open on the tab that was used last instead of [start]. */
    val rememberLast: Boolean = false,
    /** The tab that was open last. Used only with [rememberLast]; [start] stays the user's choice. */
    val last: CategoryId? = null,
    /** Bottom bar, in order. A tab that is not in the list is hidden. MESSAGES and SETTINGS always stay. */
    val bottomBar: List<BottomTab> = BottomTab.entries,
    /** A category tab with its own row size. A tab that is not in the map uses `look.density`. */
    val density: Map<CategoryId, ListDensity> = emptyMap(),
)

@Serializable
enum class NotifyMode { SOUND, SILENT, NONE }

@Serializable
enum class NotificationButton { COPY_CODE, MARK_READ, REPLY, DELETE, PAID, ARCHIVE, CALL, REMIND }

@Serializable
enum class LockScreenText { ALL, HIDE_CODES, HIDE_ALL }

@Serializable
data class NotificationSettings(
    /** A category that is not in the map uses SOUND. */
    val categories: Map<CategoryId, NotifyMode> = mapOf(CategoryId.OFFERS to NotifyMode.SILENT, CategoryId.SPAM to NotifyMode.NONE),
    /** At most three, in the order shown. A button that does not fit a message is left out (PAID only on bills). */
    val buttons: List<NotificationButton> = listOf(NotificationButton.COPY_CODE, NotificationButton.MARK_READ, NotificationButton.REPLY),
    val lockScreen: LockScreenText = LockScreenText.ALL,
    val vibrate: Boolean = true,
    /** Show the message text in the notification. */
    val preview: Boolean = true,
    /** No sound and no vibration during [QuietNight]. Codes, Personal and scam warnings still ring. */
    val quietAtNight: Boolean = false,
) {
    /** Health and Food hold payments that came from Transactions, so they sound like it until the user chooses for them. */
    fun modeOf(id: CategoryId): NotifyMode = categories[id] ?: categories[CategoryId.MONEY].takeIf { id == CategoryId.HEALTH || id == CategoryId.FOOD } ?: NotifyMode.SOUND
}

/** The hours of [NotificationSettings.quietAtNight], for the page that names them and the rule that obeys them. */
object QuietNight {
    const val FROM_HOUR = 22
    const val UNTIL_HOUR = 7

    fun covers(hour: Int): Boolean = hour >= FROM_HOUR || hour < UNTIL_HOUR
}

/** Choices for one chat. Null = same as app. */
@Serializable
data class ChatOverrides(
    val look: ChatLook? = null,
    val notify: NotifyMode? = null,
    /** Sound as a URI string. */
    val sound: String? = null,
    /** Always reply with this SIM. */
    val simId: SimId? = null,
    /** Hide the text of this chat in notifications. */
    val hideText: Boolean? = null,
)

@Serializable
enum class SwipeAction { NONE, ARCHIVE, DELETE, MARK_READ, PIN, STAR, SPAM, CALL, REMIND, MOVE }

@Serializable
data class SwipeSettings(
    /** Finger moves towards the left edge. */
    val toLeft: SwipeAction = SwipeAction.ARCHIVE,
    val toRight: SwipeAction = SwipeAction.MARK_READ,
    /** Part of the row width the finger must travel: 0.2 to 0.6. */
    val distance: Float = 0.35f,
)

@Serializable
data class SendSettings(
    /** Send delay with undo. 0 = off. */
    val delaySeconds: Int = 0,
    val signature: String = "",
    /** The user's own ready replies. Empty = only the app's suggestions. */
    val quickReplies: List<String> = emptyList(),
    val deliveryReports: Boolean = true,
    /** A message to several people goes as one group MMS; off = one SMS to each. */
    val groupAsMms: Boolean = false,
    /** Fetch picture messages when they arrive. Off = each waits for a tap ([com.dhananjaytech.messages.model.Message.waiting]). */
    val autoDownloadMms: Boolean = true,
    /** Also fetch them while roaming, where data can cost money. */
    val autoDownloadWhenRoaming: Boolean = false,
)

@Serializable
enum class OtpAutoDelete(val hours: Int?) { NEVER(null), ONE_HOUR(1), ONE_DAY(24), THREE_DAYS(72) }

@Serializable
data class OtpSettings(
    val autoDelete: OtpAutoDelete = OtpAutoDelete.NEVER,
    /** Show dots instead of the code in the list until tapped. */
    val hideInList: Boolean = false,
    val codeTicket: Boolean = true,
    /** How a code is split for reading: "123 456". AUTO = by its length. */
    val grouping: CodeGrouping = CodeGrouping.AUTO,
    /** The code ticket leaves Home after this many minutes. Null = when the code is no longer valid. */
    val ticketMinutes: Int? = null,
    /** The notification of a code stays until it is copied or swiped away, and is a banner for as long as Android allows. */
    val sticky: Boolean = false,
)

@Serializable
enum class CodeGrouping { AUTO, NONE, PAIRS, THREES }

@Serializable
enum class SpamStrictness { RELAXED, NORMAL, STRICT }

@Serializable
data class SpamSettings(
    val strictness: SpamStrictness = SpamStrictness.NORMAL,
    /** The label Promotional / Service / Transactional / Government on company chats. */
    val senderTypeLabel: Boolean = false,
    val scamWarnings: Boolean = true,
)

@Serializable
data class BinSettings(val on: Boolean = true, val keepDays: Int = 30)

/** Deletes messages of [category] older than [olderThanDays]. Starred messages are never touched. */
@Serializable
data class CleanUpRule(val id: String, val category: CategoryId, val olderThanDays: Int, val on: Boolean = true)

@Serializable
data class CleanUpSettings(
    val rules: List<CleanUpRule> = emptyList(),
    val deleteExpiredOffers: Boolean = false,
)

@Serializable
data class MoneySettings(
    /** Off hides the Money tab's balances and the BALANCES section of Home. */
    val balances: Boolean = true,
    /** Show dots instead of amounts until tapped. */
    val hideAmounts: Boolean = false,
    val offers: Boolean = true,
    /** Mark a bill paid when a matching payment message arrives. */
    val autoMarkPaid: Boolean = true,
    /** The parts of the Money tab from top to bottom. Read [order]: a part that a later version adds is not in here. */
    val sections: List<MoneySection> = emptyList(),
    val sectionsOff: Set<MoneySection> = setOf(MoneySection.CLOSED),
) {
    val order: List<MoneySection> get() = (sections + MoneySection.entries).distinct()
}

/** [BANK]: accounts whose messages do not say if they are savings or current. [SAVINGS] has the salary accounts too. */
@Serializable
enum class MoneySection { SAVINGS, CURRENT, BANK, CREDIT_CARDS, DEBIT_CARDS, WALLETS, LOANS, TO_PAY, UNREAD, RECENT, CLOSED }

@Serializable
enum class BackupSchedule { OFF, DAILY, WEEKLY, MONTHLY }

@Serializable
data class BackupSettings(
    /** For the file on the phone. */
    val schedule: BackupSchedule = BackupSchedule.OFF,
    val toDrive: Boolean = false,
    /** For Google Drive; used only when [toDrive] is on. */
    val driveSchedule: BackupSchedule = BackupSchedule.OFF,
    /** Folder for local backup files, as a URI string from the system file picker. */
    val localFolder: String? = null,
    val includePictures: Boolean = true,
    /** Off by default. The password itself is never stored in settings. */
    val encrypt: Boolean = false,
    val keepFiles: Int = 3,
    val wifiOnly: Boolean = true,
    /** The user hid the card "No backup yet" on Home. */
    val reminderHidden: Boolean = false,
)

@Serializable
enum class LockScope { OFF, WHOLE_APP, MONEY, CHOSEN_CHATS }

@Serializable
data class LockSettings(
    val scope: LockScope = LockScope.OFF,
    val chats: Set<ConversationId> = emptySet(),
    /** Lock again after this many seconds in the background. 0 = at once. */
    val afterSeconds: Int = 30,
    /** Hide the app's content in the recent-apps view. */
    val hideInRecents: Boolean = false,
    /** Locks that are on beside [scope]. [scope] always holds the strongest one. Change them only with [with]. */
    val also: Set<LockScope> = emptySet(),
    /**
     * While the screen is shared or recorded, Android 15 and later show a black window as long as a code is on the
     * page. Older versions cannot do it: do not show the choice there.
     */
    val hideCodesWhenSharing: Boolean = true,
) {
    /** The locks that are on, strongest first. */
    val parts: List<LockScope> get() = LockScope.entries.filter { it != LockScope.OFF && locks(it) }

    fun locks(part: LockScope): Boolean = part != LockScope.OFF && (scope == part || part in also)

    /** The recent-apps view shows no page of the app: by the user's switch, and always while the whole app is locked. */
    val hidesRecents: Boolean get() = hideInRecents || locks(LockScope.WHOLE_APP)

    fun with(part: LockScope, on: Boolean): LockSettings {
        val next = LockScope.entries.filter { it != LockScope.OFF && if (it == part) on else locks(it) }
        return copy(scope = next.firstOrNull() ?: LockScope.OFF, also = next.drop(1).toSet())
    }
}

/** [tag] is the Android language tag. */
@Serializable
enum class AppLanguage(val tag: String) {
    ENGLISH("en"), HINDI("hi"), MARATHI("mr"), GUJARATI("gu"), TAMIL("ta"),
    TELUGU("te"), BENGALI("bn"), KANNADA("kn"), MALAYALAM("ml"), PUNJABI("pa"),
}

@Serializable
data class LanguageSettings(
    /** Null = the phone's language. */
    val app: AppLanguage? = null,
    /** Null = the phone's choice. */
    val use24Hour: Boolean? = null,
)

@Serializable
data class DeveloperSettings(
    /** Shows the Developer Options row in Settings. */
    val shown: Boolean = true,
    /** Show how sure the reading engine was, next to "Why is this here?". */
    val showConfidence: Boolean = false,
    /** Draw screen names and frame times on top, for bug reports. */
    val debugOverlay: Boolean = false,
)
