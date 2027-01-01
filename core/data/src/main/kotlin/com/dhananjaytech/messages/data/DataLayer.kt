package com.dhananjaytech.messages.data

import android.app.Application
import android.content.Context
import com.dhananjaytech.messages.data.db.ConversationWithLast
import com.dhananjaytech.messages.data.db.MessagesDb
import com.dhananjaytech.messages.data.db.SimKey
import com.dhananjaytech.messages.data.db.Source
import com.dhananjaytech.messages.data.index.ClockGuard
import com.dhananjaytech.messages.data.index.ContactBook
import com.dhananjaytech.messages.data.index.Indexer
import com.dhananjaytech.messages.data.index.ModelNumber
import com.dhananjaytech.messages.data.index.ModelRead
import com.dhananjaytech.messages.data.index.ModelTimes
import com.dhananjaytech.messages.data.index.MoneyBook
import com.dhananjaytech.messages.data.index.OutboxIndex
import com.dhananjaytech.messages.data.index.ReminderBook
import com.dhananjaytech.messages.data.index.Senders
import com.dhananjaytech.messages.data.index.Region
import com.dhananjaytech.messages.data.index.Syncer
import com.dhananjaytech.messages.data.index.Uptime
import com.dhananjaytech.messages.data.provider.AndroidSmsAccess
import com.dhananjaytech.messages.data.provider.RawMessage
import com.dhananjaytech.messages.data.provider.SmsAccess
import com.dhananjaytech.messages.data.provider.TelephonyStore
import com.dhananjaytech.messages.data.repo.CategoryStore
import com.dhananjaytech.messages.data.repo.Cover
import com.dhananjaytech.messages.data.repo.Downloads
import com.dhananjaytech.messages.data.repo.Drafts
import com.dhananjaytech.messages.data.repo.LockWatch
import com.dhananjaytech.messages.data.repo.Mapper
import com.dhananjaytech.messages.data.repo.Marks
import com.dhananjaytech.messages.data.repo.OrganiserFile
import com.dhananjaytech.messages.data.repo.OwnCopy
import com.dhananjaytech.messages.data.repo.RealCategories
import com.dhananjaytech.messages.data.repo.RealCleanUp
import com.dhananjaytech.messages.data.repo.RealContacts
import com.dhananjaytech.messages.data.repo.RealConversations
import com.dhananjaytech.messages.data.repo.RealHome
import com.dhananjaytech.messages.data.repo.RealIgnored
import com.dhananjaytech.messages.data.repo.RealLock
import com.dhananjaytech.messages.data.repo.RealMessages
import com.dhananjaytech.messages.data.repo.RealMoney
import com.dhananjaytech.messages.data.repo.RealReminders
import com.dhananjaytech.messages.data.repo.RealSearch
import com.dhananjaytech.messages.data.repo.RealSettings
import com.dhananjaytech.messages.data.repo.RealSpam
import com.dhananjaytech.messages.data.repo.UndoCenter
import com.dhananjaytech.messages.data.repo.UserData
import com.dhananjaytech.messages.data.work.WorkPlan
import com.dhananjaytech.messages.intel.ModelReader
import com.dhananjaytech.messages.intel.ModelReading
import com.dhananjaytech.messages.intel.SmsIntel
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.FailedMessage
import com.dhananjaytech.messages.model.IndexState
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageCheck
import com.dhananjaytech.messages.model.MessageId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.withIndex
import kotlinx.coroutines.launch
import java.io.File

/**
 * All real repositories except sending, SIMs and backup. Make one for the process, after the first unlock,
 * with a scope that lives as long as the process (`SupervisorJob() + Dispatchers.Default`).
 */
class DataLayer(
    context: Context,
    intel: SmsIntel,
    private val clock: AppClock,
    private val scope: CoroutineScope,
    outbox: OutboxReader = OutboxReader { emptyList() },
    access: SmsAccess = AndroidSmsAccess(context),
    val db: MessagesDb = MessagesDb.open(context),
    settingsFile: File = File(context.filesDir, "settings.json"),
    uptime: () -> Uptime = { Uptime.of(context) },
    mms: MmsDownloads = MmsDownloads.None,
    /** The small AI model beside the rules. Null = the rules decide alone, and nothing here runs. */
    private val model: ModelReader? = null,
    modelTimes: ModelTimes = ModelTimes.OfPhone(context.applicationContext),
) {
    private val app = context.applicationContext
    private val region: () -> String = Region(app)::now
    private val plan = WorkPlan(app)

    val settings = RealSettings(settingsFile, scope)
    private val store = TelephonyStore(app, access)
    private val senders = Senders(intel, region)
    private val book = ContactBook(app, db.user(), senders)
    private val moneyBook = MoneyBook(db.money(), clock)
    private val categoryStore = CategoryStore(db.user())
    private val indexer = Indexer(
        db, store, intel, senders, book, moneyBook, ReminderBook(db.reminders(), db.messages(), db.money(), moneyBook, clock) { settings.settings.value.money.autoMarkPaid }, categoryStore, settings, clock, region, ClockGuard(db, clock, uptime),
        ModelNumber(db.user(), model),
    )
    /** The user's own work outside the database, for the day when the database is damaged. */
    val ownCopy = OwnCopy(indexer, categoryStore, clock, File(app.noBackupFilesDir, "organising.json"))
    val syncer = Syncer(app, indexer, store, scope, uptime, ownCopy::restoreIfNew)
    /** Null = no model. */
    val modelRead: ModelRead? = model?.let { ModelRead(indexer, syncer, indexer.model, it, scope, modelTimes, plan::model) }
    private val outboxIndex = OutboxIndex(indexer, store, outbox)
    private val downloads = Downloads(indexer, mms)
    val lock = RealLock(settings, scope)
    private val cover = Cover(settings, lock)
    private val mapper = Mapper(book, indexer, db.user(), downloads, cover)
    val undo = UndoCenter(clock, scope)
    private val marks = Marks(indexer, store, syncer, undo, clock)

    val conversations = RealConversations(indexer, mapper, marks, categoryStore, settings, clock, cover, ::purgeSoon)
    val messages = RealMessages(indexer, mapper, marks, conversations, downloads, cover)
    val drafts = Drafts(indexer, clock)
    val categories = RealCategories(indexer, categoryStore, mapper, undo, cover)
    val reminders = RealReminders(indexer, messages, undo, clock, mapper, cover, scope)
    val money = RealMoney(indexer, mapper, messages, moneyBook, undo, clock, cover = cover)
    val ignored = RealIgnored(indexer, messages, mapper, money, moneyBook, undo, clock, cover)
    val search = RealSearch(indexer, mapper, clock, cover)
    val spam = RealSpam(indexer, categoryStore, mapper, clock, cover)
    val cleanUp = RealCleanUp(indexer, conversations, marks, undo, settings, clock)
    val contacts = RealContacts(indexer, book, clock)
    val home = RealHome(indexer, conversations, reminders, money, messages, mapper, settings, clock, cover)
    /** What a backup carries besides messages, settings, tabs, rules and blocks. */
    val userData = UserData(indexer, syncer, conversations, reminders, money, settings, clock)

    /** False without the role or the permission: there is nothing to read then. */
    val canRead: Boolean get() = store.access.canRead()

    /** For `SystemRepository.index`. */
    val index: StateFlow<IndexState> get() = syncer.state

    /** For `SystemRepository.messageCheck`. The sender of a closed chat is left out. */
    val messageCheck: Flow<MessageCheck?> = combine(syncer.counted, db.user().watchUnreadable(), cover.chats) { counted, failed, closed ->
        counted?.let { (phone, here) ->
            MessageCheck(phone, here, failed.map { row -> FailedMessage(MessageIds.of(Ref(row.source, row.providerId)).value, row.sender?.takeIf { from -> closed.isEmpty() || senders.chat(from).let { chat -> closed.none { Senders.chatOf(it) == chat } } }, row.at) })
        }
    }.distinctUntilChanged()

    /** For `SystemRepository.readFailedAgain`. */
    suspend fun readFailedAgain() { syncer.sync(again = true) }

    init {
        settings.extras = OrganiserFile(indexer, categoryStore, clock)
        indexer.finishChats = { undo.over(); conversations.finish() }
        (app as? Application)?.let { LockWatch(it, lock) { settings.writeAgain(); modelRead?.look() }.start() }
    }

    /** Call once when the app starts, and again is harmless. */
    fun start() {
        syncer.start()
        modelRead?.start()
        scope.launch { downloads.follow() }
        scope.launch {
            settings.loaded()
            plan.daily()
            // On a full phone the database may not even open. Then the worker comes again too.
            if (!syncer.safely { ownCopy.restoreIfNew(); outboxIndex.sync(); db.user().meta(Syncer.IMPORTED) != null }) plan.import()
            if (!settings.read()) return@launch
            syncer.safely {
                cleanUp.keepFor(settings.settings.value.bin.keepDays)
                cleanUp.purge()
                planCodes(replace = false)
                true
            }
        }
        scope.launch {
            settings.read()
            settings.settings.map { it.spam.strictness }.distinctUntilChanged().withIndex().filter { (i, now) -> i > 0 || indexer.sortsUnlike(now) }.collect { indexer.change { indexer.forgetRules(); indexer.sortDoubtful() } }
        }
        scope.launch { settings.read(); settings.settings.map { it.otp.autoDelete }.distinctUntilChanged().drop(1).collect { planCodes(replace = true) } }
        scope.launch { settings.read(); settings.settings.map { it.bin.keepDays }.distinctUntilChanged().drop(1).collect { cleanUp.keepFor(it) } }
    }

    /** The app came back, or its role or a permission changed: read what happened in the meantime. */
    fun onAccessChanged() {
        syncer.accessChanged()
        if (canRead) modelRead?.look()
        scope.launch { syncer.refreshContacts(onlyIfChanged = true) }
        // The first read must go on when the app is closed. The work that the start planned ended without the role.
        scope.launch { if (canRead && !syncer.safely { db.user().meta(Syncer.IMPORTED) != null }) plan.import() }
    }

    suspend fun rebuildIndex() = syncer.rebuild()

    // ---- For telephony

    /** The chat this sender already has, from the index alone: reads nothing from Android's store. Null = a new sender. */
    suspend fun known(address: String): Conversation? = conversations.known(address)

    /** With its words, also when the chat is locked: telephony decides from them, and hides them by the user's settings. */
    class Arrived(val conversation: Conversation, val message: Message)

    /**
     * Reads one message of Android's store into the index now. Calling it twice gives the same result. [model] = what the
     * model read in it; it may also come later, in a second call, and is then joined with the row that is here.
     */
    suspend fun arrival(ref: Ref, model: ModelReading? = null): Arrived? {
        settings.loaded()
        if (ref.source == Source.OUTBOX) outboxIndex.sync(listOf(ref.id)) else {
            val said = model?.let { indexer.model.said(it) }
            val rows = syncer.syncIds(ref.source, listOf(ref.id), said, arrival = true)
            // A failed membership lookup must not return a cached sender or an earlier group's Reply addresses.
            if (ref.source == Source.MMS && rows.none { it.providerId == ref.id && it.waiting == null }) return null
            if (said != null) indexer.heard(ref.source, ref.id, said)
        }
        val message = messages.rowNow(MessageIds.of(ref))?.let { mapper.message(it, covered = false) } ?: return null
        val conversation = conversations.now(message.conversationId) ?: return null
        // The caller shows the message now; WorkManager can wait.
        if (message.insight?.detail is com.dhananjaytech.messages.intel.Detail.Otp) scope.launch { planCodes(replace = false) }
        return Arrived(conversation, message)
    }

    /**
     * What [arrival] will answer for an SMS that has just come in, before the index has it: worked out in memory, writes
     * nothing and does not wait for the index. The id of the message has no place yet. Null = only [arrival] can tell.
     * [arrival] must follow; it takes over the reading. With [model] it may come a second time: the rules do not read again.
     */
    suspend fun preview(address: String, body: String, subject: String?, at: Long, sentAt: Long, sim: Int?, model: ModelReading? = null): Arrived? {
        settings.loaded()
        // A new or lost database gets the user's rules and blocks back first.
        if (!ownCopy.isBack()) return null
        val raw = RawMessage(Source.SMS, 0, 0, address, body, subject?.takeIf { it.isNotBlank() }, at, sentAt, outgoing = false, DeliveryState.NONE, sim ?: SimKey.UNKNOWN, read = false, emptyList())
        val found = indexer.preview(raw, model) ?: return null
        return Arrived(mapper.conversation(ConversationWithLast(found.chat, null), blocked = found.blocked), mapper.message(found.message, covered = false, insight = found.insight))
    }

    /**
     * The message at [ref] changed, was added or is gone. [was] = its place in the outbox before. The caller may stop
     * waiting: the work goes on, because a half-told change would show the message twice.
     */
    suspend fun changed(ref: Ref, was: Ref? = null) = scope.async { follow(ref, was) }.await()

    private suspend fun follow(ref: Ref, was: Ref?) {
        if (ref.source == Source.OUTBOX) return outboxIndex.sync(listOf(ref.id))
        if (was?.source == Source.OUTBOX && outboxIndex.stored(was.id, ref.source, ref.id)) return
        syncer.syncIds(ref.source, listOf(ref.id))
    }

    fun messageId(ref: Ref): MessageId = MessageIds.of(ref)
    fun ref(id: MessageId): Ref? = MessageIds.parse(id)
    /** Where the message is now: an "out" id gives its place in Android's store after it was sent. */
    suspend fun place(id: MessageId): Ref? = messages.rowNow(id)?.let { Ref(it.source, it.providerId) }

    /** The people a text in this chat goes to, exactly as Android stored them. */
    suspend fun recipients(id: ConversationId): List<String> = conversations.now(id)?.participants?.map { it.address }.orEmpty()

    // ---- Timers

    suspend fun planCodes(replace: Boolean, fromWorker: Boolean = false) {
        val at = cleanUp.nextCodeAt()
        if (at == null) { if (!fromWorker) plan.noCodes() } else plan.codes(at - clock.now(), replace, append = fromWorker)
    }

    private fun purgeSoon() { scope.launch { delay(UndoCenter.WINDOW + 4_000); cleanUp.purge() } }
}
