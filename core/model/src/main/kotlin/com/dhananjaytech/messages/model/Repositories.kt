package com.dhananjaytech.messages.model

import androidx.paging.PagingData
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.CleanUpRule
import com.dhananjaytech.messages.model.settings.CleanUpSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/*
 * Rules for every repository:
 *  - A Flow never ends and sends a new value after every change. Collect it; do not ask again.
 *  - A suspend function is safe to call from the main thread: the implementation moves to a background thread itself.
 *  - A change is visible in the Flows before the suspend function returns.
 *  - Functions that change or delete data offer an undo through [UndoRepository] unless they say otherwise.
 */

/** What picking chats has to know about one: no names, words or drafts. */
data class ChatMark(
    val id: ConversationId,
    /** Time of the last message. Null = the chat has only a draft. */
    val at: Long?,
    val unread: Int, val category: CategoryId, val pinned: Boolean, val muted: Boolean,
    /** The last message is a code. False for a locked chat. */
    val code: Boolean,
)

/** The lock picker never needs message text. */
data class ChatName(val id: ConversationId, val title: String, val group: Boolean)

interface ConversationRepository {
    /** Locked chats first (including archived ones), then the ordinary inbox. */
    fun lockChoices(first: Set<ConversationId>): Flow<PagingData<ChatName>>
    /** The inbox list, newest first. */
    fun paged(filter: ConversationFilter): Flow<PagingData<Conversation>>
    /** A short list without paging (pinned chats, unread on Home), newest first. */
    fun top(filter: ConversationFilter, limit: Int): Flow<List<Conversation>>
    fun count(filter: ConversationFilter): Flow<Int>
    /** Null after the conversation is gone. */
    fun conversation(id: ConversationId): Flow<Conversation?>
    /** Other categories of the same sender ("HDFC Bank: Transactions" next to "HDFC Bank: OTP"). */
    fun siblings(id: ConversationId): Flow<List<Conversation>>
    suspend fun apply(ids: Set<ConversationId>, action: ConversationAction)
    /**
     * The same from a list that shows one SIM: MARK_READ, MARK_UNREAD, DELETE, RESTORE and DELETE_FOREVER take only the messages of [sim].
     * The other actions are about the whole chat.
     */
    suspend fun apply(ids: Set<ConversationId>, action: ConversationAction, sim: SimFilter) = apply(ids, action)
    /**
     * The messages that are in these chats now. [always] = later ones too, saved as a visible [SortRule]; of a company only
     * those that would come to the same tab. A person, a group and a short number have one chat, and it stays where it is put.
     */
    suspend fun move(ids: Set<ConversationId>, to: CategoryId, always: Boolean)
    /** Only this message of a company. Of a person the whole chat goes, as with [move]. */
    suspend fun moveMessage(id: MessageId, to: CategoryId)
    suspend fun markAllRead(filter: ConversationFilter)
    /** No undo. [through] is the conversation snapshot at opening, before the write can race an arrival. */
    suspend fun markRead(id: ConversationId, through: Conversation? = null)
    /** Every chat of [filter], for "Select all". */
    fun ids(filter: ConversationFilter): Flow<Set<ConversationId>> = top(filter, Int.MAX_VALUE).map { list -> list.mapTo(HashSet()) { it.id } }
    /** Every chat of [filter] in the order of the list, for picking several. */
    fun marks(filter: ConversationFilter): Flow<List<ChatMark>> = top(filter, Int.MAX_VALUE).map { list ->
        list.map { ChatMark(it.id, it.last?.at, it.unreadCount, it.category, it.pinned, it.muted, it.last?.insight?.detail is Detail.Otp) }
    }.distinctUntilChanged()
    /** For a new message. [recipients] are phone numbers; several make a group chat. */
    suspend fun findOrCreate(recipients: List<String>): ConversationId
}

interface MessageRepository {
    /** Messages of one chat, newest first. [binned] = only its messages in the bin. */
    fun paged(conversationId: ConversationId, binned: Boolean = false): Flow<PagingData<Message>>
    fun message(id: MessageId): Flow<Message?>
    fun starred(): Flow<PagingData<Message>>
    /** Position in [paged], to jump to a search hit. Null = not in this chat. */
    suspend fun indexOf(conversationId: ConversationId, id: MessageId): Int?
    suspend fun apply(ids: Set<MessageId>, action: MessageAction)
    suspend fun emptyBin()
    /** True while any message of this app is held for its undo or on its way, in whatever chat, also a locked one. A scheduled one does not count. */
    fun isSending(): Flow<Boolean>
    /** Fetches a picture message that waits at the network: see [Message.waiting]. */
    suspend fun download(id: MessageId) {}
}

/** The files or the text do not fit into one picture message. */
class TooLargeToSendException(cause: Throwable? = null) : Exception("too large to send", cause)

/** The time that the user chose for this message is over. They meant it for later, so it does not go out now. */
class TimePassedException : Exception("the chosen time has passed")

/** The number has no country, and the SIM of this message is from another one than the chat: it could reach a stranger. */
class CountryNeededException : Exception("the number needs its country")

/** Writing and sending. [cost] and [send] put the user's signature under the text themselves: give it without, see [signed]. */
interface ComposerRepository {
    fun draft(conversationId: ConversationId): Flow<Draft?>
    /** Null or blank removes the draft. Not undoable. */
    suspend fun saveDraft(conversationId: ConversationId, draft: Draft?)
    /**
     * [SendCost.asMms] says how [send] will send it. Give [conversationId] in an existing chat: an answer in a group that
     * talks by group MMS stays a group MMS, whatever the setting says. Null = a new message, the setting alone counts.
     */
    fun cost(body: String, attachments: Int, recipients: Int, conversationId: ConversationId? = null): SendCost
    /**
     * Returns at once with the new message's id. With a send delay the message is HELD first and [UndoRepository]
     * offers the undo; with [SendRequest.sendAt] it is SCHEDULED. Watch [Message.state] for the result. An error, such as
     * [TooLargeToSendException], [TimePassedException], [CountryNeededException] or a file that cannot be read, means that nothing was sent and the draft is still there.
     */
    suspend fun send(request: SendRequest): MessageId
    /** True when a message with this [SendRequest.session] was accepted, also when the app ended right after that. Its text must not come back. */
    suspend fun wasSent(session: String): Boolean = false
    /** Stops a HELD or SCHEDULED message and puts its text back as the draft. */
    suspend fun cancel(id: MessageId)
    /** A [sendAt] that is over changes nothing: the message keeps its time. */
    suspend fun reschedule(id: MessageId, sendAt: Long)
    /** Sends a FAILED message again, to the same people on the same SIM. */
    suspend fun retry(id: MessageId)
    fun scheduled(): Flow<List<Message>>
}

interface SimRepository {
    /** SIMs in the phone now. One entry on a single-SIM phone, none without a SIM. */
    val sims: StateFlow<List<Sim>>
    /** The SIM a reply in this chat uses by the user's rules. Null = ask the user. */
    fun replySim(conversationId: ConversationId): Flow<Sim?>
    /** The SIM for a new message. Null = ask the user. */
    fun newMessageSim(): Flow<Sim?>
}

interface CategoryRepository {
    /** All tabs in tab order, hidden ones included. */
    val categories: Flow<List<Category>>
    fun unreadCounts(sim: SimFilter = SimFilter.All): Flow<Map<CategoryId, Int>>
    /**
     * Messages (not chats) in each category of the inbox, without Spam, the archive and the bin; [CategoryId.ALL] holds
     * their sum. A category without messages may be missing. Empty until the store can count.
     */
    fun messageCounts(): Flow<Map<CategoryId, Int>> = flowOf(emptyMap())
    /** Adds or changes. */
    suspend fun save(category: Category)
    suspend fun reorder(ids: List<CategoryId>)
    /** Own and spending categories only. Its chats go back to the engine's category. */
    suspend fun delete(id: CategoryId)

    val rules: Flow<List<SortRule>>
    suspend fun saveRule(rule: SortRule)
    suspend fun deleteRule(id: String)
    /** Live preview of a rule that is not saved yet. */
    fun preview(rule: SortRule): Flow<RulePreview>
}

interface ReminderRepository {
    /** Sorted by time: UPCOMING soonest first, DONE newest first. */
    fun reminders(filter: ReminderFilter = ReminderFilter.UPCOMING): Flow<List<Reminder>>
    fun reminder(id: ReminderId): Flow<Reminder?>
    /** The reminder made from this message, if any. */
    fun forMessage(id: MessageId): Flow<Reminder?>
    /** The same for all messages on the screen, with one reading. A message without a reminder is not in the map. */
    fun forMessages(ids: Set<MessageId>): Flow<Map<MessageId, Reminder>> =
        if (ids.isEmpty()) flowOf(emptyMap()) else combine(ids.map { id -> forMessage(id).map { id to it } }) { all -> all.mapNotNull { (id, reminder) -> reminder?.let { id to it } }.toMap() }
    /** The bill that came meanwhile and took the place of this [round], see [Reminder.roundOf]. */
    suspend fun billOf(round: Reminder): Reminder? = null
    /** Adds or changes; sets [Reminder.edited]. Returns the id. */
    suspend fun save(reminder: Reminder): ReminderId
    suspend fun delete(id: ReminderId)
    /** Also "paid". With a repeat, the next one is created. */
    suspend fun setDone(id: ReminderId, done: Boolean)
    suspend fun snooze(id: ReminderId, until: Long)
}

/** What Money knows about one message: see [MoneyRepository.entry], [MoneyRepository.correction] and [MoneyRepository.spendCategory]. */
data class MoneyFacts(val entry: MoneyEntry? = null, val correction: Correction? = null, val spendCategory: String? = null)

interface MoneyRepository {
    /** Hidden accounts included; the screen filters. */
    val accounts: Flow<List<MoneyAccount>>
    /** Newest first. Null = every account. */
    fun entries(accountId: AccountId? = null): Flow<PagingData<MoneyEntry>>
    fun recent(limit: Int): Flow<List<MoneyEntry>>
    /** The newest [limit] payments that a page shows: none of a hidden account, and only of [sim]. A payment has the SIM of its account; without an account it has none. */
    fun recent(limit: Int, sim: SimFilter): Flow<List<MoneyEntry>> = combine(recent(Int.MAX_VALUE), accounts) { list, accounts ->
        list.filter { entry ->
            val account = accounts.firstOrNull { it.owns(entry.accountId) }
            account?.hidden != true && when (sim) { SimFilter.All -> true; is SimFilter.One -> account?.simId == sim.simId; SimFilter.Unknown -> account?.simId == null }
        }.take(limit)
    }.distinctUntilChanged()
    /** Every payment since then, also what is still to come. */
    fun since(from: Long): Flow<List<MoneyEntry>> = recent(Int.MAX_VALUE).map { list -> list.filter { it.at >= from } }.distinctUntilChanged()
    fun entry(messageId: MessageId): Flow<MoneyEntry?>
    /** Entry, correction and spending category of all messages on the screen, with one reading. A message with none of the three is not in the map. */
    fun forMessages(ids: Set<MessageId>): Flow<Map<MessageId, MoneyFacts>> =
        if (ids.isEmpty()) flowOf(emptyMap()) else combine(ids.map { id -> combine(entry(id), correction(id), spendCategory(id), ::MoneyFacts).map { id to it } }) { all -> all.filter { it.second != MoneyFacts() }.toMap() }
    fun summary(from: Long, until: Long): Flow<MoneySummary>
    val notRecognised: Flow<List<NotRecognised>>
    /**
     * Fixes one message. [remember] = use it for the other payments too, earlier and later: the spending category for every
     * payment to this shop, whichever bank writes, the rest for this sender and payee. Offers an Undo.
     */
    suspend fun correct(messageId: MessageId, correction: Correction, remember: Boolean)
    val corrections: Flow<List<SavedCorrection>>
    /** Offers an Undo. */
    suspend fun forget(correctionId: String)
    /** What the user fixed on this message, also "not a payment". Null = nothing. */
    fun correction(messageId: MessageId): Flow<Correction?> = flowOf(null)
    /** The user's spending category for a message that has no money entry (a parcel, a bill). Null = none. */
    fun spendCategory(messageId: MessageId): Flow<String?> = flowOf(null)
    suspend fun setSpendCategory(messageId: MessageId, key: String?) {}
    suspend fun rename(id: AccountId, name: String)
    suspend fun setHidden(id: AccountId, hidden: Boolean)
    /** Null = as the messages say. */
    suspend fun setKind(id: AccountId, kind: AccountKind?)
}

interface SearchRepository {
    /** Newest first. An empty query gives an empty list. */
    fun search(query: SearchQuery): Flow<PagingData<SearchHit>>
    fun count(query: SearchQuery): Flow<Int>
    /** Every hit of [search] with its chat, newest first. For "All". */
    suspend fun all(query: SearchQuery): Map<MessageId, ConversationId>
    /** The hit at this place of [search], 0 = the newest. Null = there is none. Reads only this one. */
    suspend fun hit(query: SearchQuery, place: Int): SearchHit?
    val recent: Flow<List<String>>
    suspend fun remember(text: String)
    suspend fun clearRecent()
}

interface SpamRepository {
    val blockRules: Flow<List<BlockRule>>
    suspend fun save(rule: BlockRule)
    suspend fun delete(id: String)
    /** Chats moved to Spam or blocked since [since], for the daily "what was blocked" list. */
    fun blockedSince(since: Long): Flow<List<Conversation>>
}

interface CleanUpRepository {
    /** How many messages this rule would delete now. */
    fun preview(rule: CleanUpRule): Flow<Int>
    /** Distinct messages covered by active rules and expired offers together. */
    fun preview(choice: CleanUpSettings): Flow<Int>
    /** Recheck eligibility at the write. Never remove more than the user saw. */
    suspend fun runNow(maximum: Int = Int.MAX_VALUE): Int
}

/** What became of a change of the settings that the phone had no room for. */
enum class Unsaved {
    /** It counts until the app ends, and is stored as soon as there is room. */
    FOR_NOW,
    /** It was about a lock: nobody may believe in a lock that is gone at the next start. */
    NOT_CHANGED,
}

interface SettingsRepository {
    /** Loaded before the first screen is drawn, so the theme never flashes. */
    val settings: StateFlow<AppSettings>
    /**
     * Atomic: [change] gets the newest value. Saved at once. Never fails for a full phone or a damaged file: then the
     * change counts in memory and is saved later, or, when it is about a lock, nothing changes. See [unsaved].
     */
    suspend fun update(change: (AppSettings) -> AppSettings)
    /** For who must know that it is stored: throws an `IOException` when it is not, and then nothing changed. */
    suspend fun save(change: (AppSettings) -> AppSettings) = update(change)
    /** For the one place of the app that tells the user. Comes once, and again only after there was room in between. */
    val unsaved: Flow<Unsaved> get() = emptyFlow()
    /** Everything as it is stored, for an undo on this phone. A file for the user comes from [BackupRepository.exportSettings]. */
    suspend fun export(): String
    /** Takes [json] as it is, with the ids of SIMs and photos. For a file of the user: [BackupRepository.importSettings]. False = it could not be read; nothing changed. Throws as [save] does. */
    suspend fun import(json: String): Boolean
    /** Throws as [save] does. */
    suspend fun reset()
}

interface HomeRepository {
    /** The sections above the message list, already in the user's order, size and count. */
    fun content(sim: SimFilter = SimFilter.All): Flow<List<HomeContent>>
}

interface ContactRepository {
    /** By name or number, for the "To" field. */
    suspend fun search(text: String, limit: Int = 20): List<Participant>
    fun frequent(limit: Int): Flow<List<Participant>>
    /**
     * One text for all ways to write one number in this phone's country ("98765…", "098765…", "+91 98765…"), as chats are
     * told apart. Two numbers with the same last digits in two countries have two texts. Only this may say "the same number".
     */
    fun numberKey(address: String): String
    /** [address] exactly as it is given, with the name and photo of the contact who has this number, if there is one. */
    suspend fun named(address: String): Participant
}

private val NoBackupCheck: StateFlow<BackupCheck?> = MutableStateFlow(null)
private val NoBackupTest: StateFlow<Int?> = MutableStateFlow(null)

enum class SettingsImport { IMPORTED, CONFIRM_LOCK, FAILED }

interface BackupRepository {
    val state: StateFlow<BackupState>
    /** Progress and errors arrive in [state]. Encryption uses the password of [setPassword]. */
    suspend fun backUp(target: BackupTarget)
    /** [uri] = a local file; null = the newest backup on Google Drive. */
    suspend fun restore(uri: String?, password: String? = null)
    /** Reads a file of "SMS Backup & Restore" (XML) or a CSV export. */
    suspend fun importFile(uri: String): ImportResult
    suspend fun exportXml(uri: String)
    /** [account] = email chosen in the Google sign-in screen, which the Backup screen shows. Null signs out. */
    suspend fun setDriveAccount(account: String?)
    /** Stops what runs now. A restore can go on later with [startRestore]. */
    fun cancel()

    /** Not null while a restore that the user has started runs, or after it was stopped: offer "Continue". Null while a file is only looked at. */
    val openRestore: StateFlow<ImportResult?>
    /** The numbers of the last restore or import that reached its end. */
    val lastResult: StateFlow<ImportResult?>
    /** Checks the file and counts what is new. [uri] = a local file, a [DriveCopy.uri], or null for the newest backup on Google Drive. [secret] = password or recovery key. */
    suspend fun prepareRestore(uri: String?, secret: String? = null): RestorePreview?
    /** Starts the prepared restore, or goes on with a stopped one. Null = as the user chose before. One that has written messages keeps its first [withSettings]. */
    suspend fun startRestore(withSettings: Boolean? = null)
    /** Gives up a stopped restore. Messages that are already on the phone stay. */
    suspend fun dropRestore()

    val hasPassword: Boolean
    /** Turns encryption on. The password itself is not kept. */
    suspend fun setPassword(password: String, again: String): PasswordResult
    /** Later backups are open again, and those to Google Drive are off, because they need a password. Old files keep theirs. */
    suspend fun removePassword()

    /** Not encrypted: warn the user before. */
    suspend fun exportCsv(uri: String)
    /** Settings, tabs, rules and the block list in one file. It can hold phone numbers. */
    suspend fun exportSettings(uri: String)
    /** Without a screen lock, ask before importing a lock. Nothing changes until the user agrees. */
    suspend fun importSettings(uri: String, allowLock: Boolean): SettingsImport
    /** Finds out now that the chosen folder is gone, not at the next backup. The result is in [state]. */
    suspend fun checkFolder()

    /**
     * The name of the folder that is used while `BackupSettings.localFolder` is null, such as "Documents/Messages".
     * Null = there is none (before Android 10), so the user must choose one first.
     */
    val firstFolder: String? get() = null

    /** The last test that could judge a backup. A bad one goes away with the next good backup. Null = never tested. */
    val lastCheck: StateFlow<BackupCheck?> get() = NoBackupCheck
    /** Percent of the test that runs now. Null = no test runs. */
    val testing: StateFlow<Int?> get() = NoBackupTest
    /**
     * Reads the newest backup of [target] back and compares it; null = the file on the phone, or the copy on Google Drive
     * when there is no file. Changes nothing. Null as result = no backup yet, or another job runs.
     */
    suspend fun testBackup(target: BackupTarget? = null): BackupCheck? = null

    /** False = show "Not set up" and no sign-in. */
    val isDriveSetUp: Boolean
    /** Opens Google's own window. The result is in [state]. */
    fun signInToDrive(email: String? = null)
    /** The backups of all phones on Drive, newest first. Null = Drive cannot be asked; the reason is in [state]. */
    suspend fun driveCopies(): List<DriveCopy>?
    /** For good: Drive keeps no bin for them. Ask the user before. False = see [state]. */
    suspend fun deleteDriveCopies(ids: Set<String>): Boolean
}

/** App lock for this run of the app. What is locked is in `AppSettings.lock`. */
interface LockRepository {
    /** False = the strongest lock that is on (`LockSettings.scope`) is closed. Always true when the lock is off. */
    val unlocked: StateFlow<Boolean>
    /** Call after the phone's fingerprint, face or PIN check succeeded. Opens every lock. */
    fun unlock()
    /** Closes every lock that is on. */
    fun lockNow()
    /** One lock (whole app, Money, chosen chats). True when that lock is not on. Each opens by itself with [unlock]. */
    fun unlocked(part: LockScope): StateFlow<Boolean> = unlocked
    fun unlock(part: LockScope) = unlock()
}

interface SystemRepository {
    val state: StateFlow<SystemState>
    /** Reads role and permissions again. Call when the app comes to the front. */
    suspend fun refresh()
    val index: StateFlow<IndexState>
    /** Throws our index away and reads Android's SMS store again. Pins, stars and settings are kept. */
    suspend fun rebuildIndex()
    suspend fun healthCheck(): List<HealthItem>
    /** What stops codes on the lock screen and above other apps now, outside the app's own settings. */
    suspend fun codesBlocked(): List<CodeBlocked> = emptyList()
    /** Counted at most once a day. Null = not counted yet. */
    val messageCheck: Flow<MessageCheck?> get() = flowOf(null)
    /** Tries the messages of [MessageCheck.failed] once more. */
    suspend fun readFailedAgain() {}
    /** The index was damaged and the user's own work (pins, stars, rules, reminders) came back from the copy made at this time. Say it once, then call [organisingSeen]. Null = nothing to say. */
    val organisingRestoredFrom: Flow<Long?> get() = flowOf(null)
    suspend fun organisingSeen() {}
}

interface UndoRepository {
    /** The undo bar shows this. Null = nothing to undo. */
    val pending: StateFlow<PendingUndo?>
    suspend fun undo(id: Long)
    /** The user swiped the bar away, or it timed out. */
    fun dismiss(id: Long)
    /** A screen that draws its own Undo for [kind] (the "Paid" stamp on Home) says so while it is shown. The app's bar then stays away: [PendingUndo.shownByScreen]. */
    fun showsItself(kind: UndoKind, on: Boolean) {}
}
