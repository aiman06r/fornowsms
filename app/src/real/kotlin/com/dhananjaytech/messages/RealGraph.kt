package com.dhananjaytech.messages

import android.app.Application
import android.content.Context
import android.util.Log
import com.dhananjaytech.messages.backup.BackupEngine
import com.dhananjaytech.messages.backup.appdata.AccountChoice
import com.dhananjaytech.messages.backup.appdata.AppDataStore
import com.dhananjaytech.messages.backup.appdata.ChatState
import com.dhananjaytech.messages.backup.appdata.LinkedReminder
import com.dhananjaytech.messages.backup.appdata.MessageMarks
import com.dhananjaytech.messages.backup.appdata.toData
import com.dhananjaytech.messages.backup.store.MessageRef
import com.dhananjaytech.messages.data.DataLayer
import com.dhananjaytech.messages.data.MmsDownloads
import com.dhananjaytech.messages.data.OutboxMessage
import com.dhananjaytech.messages.data.OutboxReader
import com.dhananjaytech.messages.data.Ref
import com.dhananjaytech.messages.data.index.Senders
import com.dhananjaytech.messages.data.index.Uptime
import com.dhananjaytech.messages.data.repo.UserData
import com.dhananjaytech.messages.design.icon.spendIcon
import com.dhananjaytech.messages.intel.ModelReader
import com.dhananjaytech.messages.intel.ModelReading
import com.dhananjaytech.messages.intel.RuleIntel
import com.dhananjaytech.messages.intel.SmsInput
import com.dhananjaytech.messages.intel.SmsInsight
import com.dhananjaytech.messages.intel.SmsIntel
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.HealthCheck
import com.dhananjaytech.messages.model.HealthFix
import com.dhananjaytech.messages.model.HealthItem
import com.dhananjaytech.messages.model.HealthResult
import com.dhananjaytech.messages.model.IndexPhase
import com.dhananjaytech.messages.model.IndexState
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.SavedCorrection
import com.dhananjaytech.messages.model.SystemRepository
import com.dhananjaytech.messages.model.SystemState
import com.dhananjaytech.messages.model.UndoKind
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.telephony.Arrival
import com.dhananjaytech.messages.telephony.Store
import com.dhananjaytech.messages.telephony.StoredRef
import com.dhananjaytech.messages.telephony.Telephony
import com.dhananjaytech.messages.telephony.TelephonyPorts
import com.dhananjaytech.messages.telephony.receive.IncomingSms
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** False in a build made with -Pmessages.uiOnly. */
internal const val REAL_GRAPH = true

/**
 * The real app: `:core:data` (index and settings), `:core:telephony` (receive, send, SIMs, notifications),
 * `:core:backup`, the rules of `:core:intel` and the small model of `:core:ai`. Nothing else in the app knows these modules.
 *
 * It waits for the settings file (a few milliseconds) so the first frame already has the user's look and never
 * shows the first-start screen by mistake. Never on the main thread: MainActivity keeps the splash for that time, and an
 * empty page when it takes long. No time limit: the default values would show the wrong page.
 */
internal suspend fun realGraph(app: Application): AppGraph {
    val parts = (app as HostApplication).parts
    parts.settled()
    // Setup can offer a pending restore immediately. Keep its first file read off the UI thread.
    if (!parts.data.settings.settings.value.startDone) parts.backup
    return parts.graph
}

/** So long the work that only keeps the index right waits for the first rows, or for an SMS that started the process. */
private const val ROWS_WAIT = 3_000L

/** Made once for the process, at the first use and only after the phone was unlocked. See [HostApplication]. */
internal class RealParts(app: Application) {
    // Only the kind of error: a message text must never reach the log.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> Log.e("Messages", "background work failed: ${e.javaClass.name}") })
    private val clock: AppClock = object : AppClock {
        override fun now() = System.currentTimeMillis()
        override val zone: String get() = ZoneId.systemDefault().id
    }

    /** Null in a build without a model pack. For `:core:data`, which reads with it in the background and calls `intel.join` (docs/build/AI_IN_APP.md). */
    val model: ModelReader? = ModelChoice(app).model
    // The word lists load on a background thread. A caller that is earlier waits for them.
    private val rules = lazy { RuleIntel() }.also {
        scope.launch {
            it.value.analyze(SmsInput("VM-BANK-S", "Rs 5 debited from a/c XX1", 0))
            // Two times in milliseconds, once after a cold start. Never a text of a message.
            Log.i("intel", it.value.timing ?: "")
        }
    }
    private val intel = object : SmsIntel {
        override fun analyze(input: SmsInput) = rules.value.analyze(input)
        override fun join(input: SmsInput, rules: SmsInsight, model: ModelReading?) = this@RealParts.rules.value.join(input, rules, model)
    }

    // Null in every build but the build type "phone", which measures speed with invented messages: StandIn.kt.
    private val standIn = standIn(app)

    // Data and telephony need each other: data reads telephony's outbox, telephony tells data about new messages.
    private val outbox = OutboxReader { ids -> telephony.unsent(ids).mapNotNull(::outboxMessage) }
    private val mms = object : MmsDownloads {
        // Read only when somebody listens: telephony is made after data.
        override val waiting = flow { emitAll(telephony.waitingMms.map { all -> all.filterKeys { it.store == Store.MMS }.mapKeys { it.key.id } }) }
        override suspend fun download(mmsId: Long) = telephony.download(StoredRef(Store.MMS, mmsId))
    }
    val data: DataLayer = standIn?.let { DataLayer(it.context, intel, clock, scope, outbox, access = it.access, uptime = { Uptime.of(app) }, mms = mms, model = model) }
        ?: DataLayer(app, intel, clock, scope, outbox = outbox, mms = mms, model = model)
    private val phone = PhoneMark(app, data.settings)

    /** The settings are read, and SIM choices of another phone are out of them. Nothing is sent or shown before this. */
    suspend fun settled() {
        data.settings.loaded()
        standIn?.settled(data.settings)
        phone.check()
    }

    val telephony: Telephony by lazy { Telephony(app, Ports(data, model, ::settled)) }
    val backup: BackupEngine by lazy { BackupEngine(app, scope, data.settings, data.categories, data.spam, BackupData(data.userData)) }

    val graph: AppGraph by lazy {
        object : AppGraph {
            override val clock: AppClock = this@RealParts.clock
            override val settings = data.settings
            override val conversations = data.conversations
            override val messages = data.messages
            override val composer = checkNotNull(telephony.composer)
            override val sims = telephony.sims
            override val categories = data.categories
            override val home = data.home
            override val reminders = data.reminders
            override val ignored = data.ignored
            override val money = data.money
            override val search = data.search
            override val spam = data.spam
            override val cleanUp = data.cleanUp
            override val contacts = data.contacts
            override val backup get() = this@RealParts.backup
            override val lock = data.lock
            override val system: SystemRepository = RealSystem(data, telephony).let { standIn?.system(it) ?: it }
            override val undo = data.undo
        }
    }

    /** Gives the memory of the model back; it opens again at the next question. That can wait for an opening, so not here. */
    fun closeModel() { (model as? AutoCloseable)?.let { scope.launch { it.close() } } }

    private val rowsDrawn = CompletableDeferred<Unit>()

    /** See [start]. */
    fun firstRowsDrawn() { rowsDrawn.complete(Unit) }

    /**
     * Telephony starts at once. Data compares the index with Android's store, reads the contacts, plans the workers and
     * empties the bin: that waits until the first rows are drawn, so it does not take their place on the processor and in
     * the database. In a process that an SMS started nothing is drawn, and it waits [ROWS_WAIT], so the notification comes
     * first. An SMS itself does not need it: `DataLayer.arrival` reads the new message into the index at any time.
     */
    fun start() {
        // Opens the database now, with a number that Home asks for anyway. On a full disk Home gets the error, as before.
        scope.launch { runCatching { data.conversations.count(ConversationFilter()).first() } }
        scope.launch { data.settings.loaded(); phone.keep() }
        // One question for the database on a usual start. A new or lost index gets the user's own work back before the first
        // SMS needs it: `DataLayer.preview` gives no quick answer until then.
        scope.launch { data.settings.loaded(); data.ownCopy.restoreIfNew() }
        telephony.start()
        // Android's own settings can give or take the SMS role while the app runs and no page is open: the first
        // read and the watch on Android's store must begin then, not at the next opening of the app.
        scope.launch { telephony.defaultApp.held.drop(1).collect { data.onAccessChanged() } }
        scope.launch {
            withTimeoutOrNull(ROWS_WAIT) { rowsDrawn.await() }
            try {
                data.start()
            } finally {
                // The backup comes last and alone. Only the kind of error, never its message.
                runCatching { backup.start() }.onFailure { Log.e("Messages", "backup did not start: ${it.javaClass.name}") }
            }
        }
    }

    private fun outboxMessage(message: Message): OutboxMessage? {
        val id = data.ref(message.id)?.takeIf { it.source == Store.OUTBOX.ordinal }?.id ?: return null
        return OutboxMessage(
            id, message.conversationId, message.address, message.body, message.at, message.sendAt, message.state, message.error,
            sim = message.simId?.value ?: -1, parts = message.parts,
        )
    }
}

// `Ref.source` of :core:data is 0 SMS, 1 MMS, 2 outbox: the order of telephony's `Store`.
private fun StoredRef.toData() = Ref(store.ordinal, id)
private fun Ref.toStored() = StoredRef(Store.entries[source], id)

/** What telephony needs from the index. */
internal class Ports(private val data: DataLayer, override val model: ModelReader?, private val settled: suspend () -> Unit) : TelephonyPorts {
    // Nothing is sent or shown with the default settings while the file is still being read, or with the SIM choices of another phone.
    override val settings: Flow<AppSettings> = flow { settled(); data.settings.verified(); emitAll(data.settings.settings) }
    override val binned = data.conversations.binned.map { refs -> refs.map { it.toStored() } }
    override val restored = data.conversations.restored.map { refs -> refs.map { it.toStored() } }
    override val categories: Flow<List<Category>> get() = data.categories.categories
    // The notification of a new SMS does not wait for the index; `index` follows it.
    override suspend fun preview(sms: IncomingSms, receivedAt: Long): Arrival? = previewed(sms, receivedAt, null)
    override suspend fun index(ref: StoredRef): Arrival? = data.arrival(ref.toData())?.toStored()
    // The same once more with the answer of the small model, which telephony asked: docs/build/AI_IN_APP.md, "A new message".
    override suspend fun preview(sms: IncomingSms, receivedAt: Long, reading: ModelReading): Arrival? = previewed(sms, receivedAt, reading)
    override suspend fun index(ref: StoredRef, reading: ModelReading): Arrival? = data.arrival(ref.toData(), reading)?.toStored()
    private suspend fun previewed(sms: IncomingSms, at: Long, reading: ModelReading?): Arrival? =
        data.preview(sms.address, sms.body, sms.subject, at, if (sms.sentAt > 0) sms.sentAt else at, sms.sub, reading)?.toStored()
    private fun DataLayer.Arrived.toStored() = Arrival(conversation, message)
    override suspend fun changed(ref: StoredRef, was: StoredRef?) { data.changed(ref.toData(), was?.toData()) }
    // "90000 00001" is no number of a SIM from another country; the chat knows which country was meant.
    override fun filedAs(chat: ConversationId): List<String> = Senders.filedAs(chat.value)
    override fun messageId(ref: StoredRef): MessageId = data.messageId(ref.toData())
    override suspend fun isIgnored(id: MessageId) = data.ignored.isIgnored(id).first()
    // A message that the index has not read yet still has its place in its id.
    override suspend fun ref(id: MessageId): StoredRef? = (data.place(id) ?: data.ref(id))?.toStored()
    // From the index alone, so telephony can respect a blocked, silent or hidden chat before the message is sorted.
    override suspend fun known(address: String) = data.known(address)
    // The name of a spending tab ("Food") for its notification channel in Android's settings.
    override fun categoryName(category: Category, context: Context): String? = spendIcon(category.spendCategory)?.let { context.getString(it.label) }
    // Without it telephony counts every lock that is on as closed: a scheduled message of a locked chat would stay without words.
    override val lock get() = data.lock
    override val conversations get() = data.conversations
    override val messages get() = data.messages
    override val reminders get() = data.reminders
    override fun draft(id: ConversationId): Flow<Draft?> = data.drafts.draft(id)
    override suspend fun saveDraft(id: ConversationId, draft: Draft?) { data.drafts.save(id, draft) }
    override suspend fun draftFiles() = data.drafts.files()
    override fun offerSendUndo(windowMs: Long, undo: suspend () -> Unit) { data.undo.offer(UndoKind.SEND, 1, windowMs) { undo() } }
}

/** Role, permissions and health come from telephony; the state of the index from data. */
private class RealSystem(private val data: DataLayer, private val telephony: Telephony) : SystemRepository {
    private val current = MutableStateFlow(telephony.health.state())
    override val state: StateFlow<SystemState> = current
    override val index: StateFlow<IndexState> get() = data.index

    override suspend fun refresh() = withContext(Dispatchers.IO) {
        telephony.refresh()
        val next = telephony.health.state()
        if (next != current.value) {
            current.value = next
            data.onAccessChanged() // The role or a permission is new: read what was missed.
        }
    }

    override suspend fun rebuildIndex() { data.rebuildIndex() }

    override suspend fun healthCheck(): List<HealthItem> = telephony.health.check() + indexHealth(data.index.value)
    override suspend fun codesBlocked() = telephony.health.codesBlocked()

    // "Message check": how many messages the phone has and how many are here, and those that could not be read.
    override val messageCheck get() = data.messageCheck
    override suspend fun readFailedAgain() = data.readFailedAgain()
    // Stars, pins and corrections that came back from the app's own copy after the app's data was lost.
    override val organisingRestoredFrom get() = data.ownCopy.restoredFrom
    override suspend fun organisingSeen() = data.ownCopy.seen()
}

/**
 * "All messages are read" is true only when the first read has ended once and the last comparison with Android's
 * store ended too. While a read runs there is nothing to repair; after a failed or missing one, "Read again" helps.
 */
internal fun indexHealth(index: IndexState): HealthItem {
    val busy = index.phase == IndexPhase.FIRST_READ || index.phase == IndexPhase.REBUILDING
    val whole = !busy && index.complete && !index.failed
    return HealthItem(HealthCheck.INDEX, if (whole) HealthResult.OK else HealthResult.WARNING, HealthFix.REBUILD_INDEX.takeIf { !busy })
}

/** A backup keeps stars, pins, reminders and corrections through this. Backup and data use their own words for the same things. */
internal class BackupData(private val user: UserData) : AppDataStore {
    private fun MessageRef.toData() = Ref(kind.ordinal, id) // SMS = 0, MMS = 1 on both sides
    private fun Ref.toBackup() = MessageRef(MessageRef.Kind.entries[source], id)

    override suspend fun marks(refs: List<MessageRef>): Map<MessageRef, MessageMarks> =
        user.marks(refs.map { it.toData() }).entries.associate { (ref, mark) -> ref.toBackup() to MessageMarks(mark.starred, mark.binnedAt, mark.category, mark.correction?.toData()) }

    override suspend fun mergeMarks(marks: Map<MessageRef, MessageMarks>) {
        user.keepMarks(marks.entries.associate { (ref, mark) -> ref.toData() to UserData.Mark(mark.starred, mark.binnedAt, mark.category, mark.correction?.toModel()) })
    }

    override suspend fun chats(include: Set<ConversationId>): List<ChatState> =
        user.chats(include).map { ChatState(it.id, it.participants, it.groupKey, it.category, it.pinned, it.muted, it.archived, it.blocked) }

    override suspend fun mergeChats(chats: List<ChatState>): Map<ConversationId, ConversationId> =
        user.keepChats(chats.map { UserData.Chat(it.id, it.participants, it.groupKey, it.category, it.pinned, it.muted, it.archived, it.blocked) })

    override suspend fun reminders(): List<LinkedReminder> = user.reminders().map { LinkedReminder(it.reminder, it.source?.toBackup(), it.paidBy?.toBackup()) }

    override suspend fun mergeReminders(reminders: List<LinkedReminder>) {
        user.keepReminders(reminders.map { UserData.LinkedReminder(it.reminder, it.source?.toData(), it.paidBy?.toData()) })
    }

    override suspend fun corrections(): List<SavedCorrection> = user.corrections()
    override suspend fun mergeCorrections(corrections: List<SavedCorrection>) { user.keepCorrections(corrections) }

    override suspend fun accounts(): List<AccountChoice> = user.accounts().map { AccountChoice(it.id, it.name, it.hidden, it.kind) }
    override suspend fun mergeAccounts(accounts: List<AccountChoice>) { user.keepAccounts(accounts.map { UserData.Account(it.id, it.name, it.hidden, it.kind) }) }
}
