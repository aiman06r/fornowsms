package com.dhananjaytech.messages.telephony

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.provider.Settings
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.fake.FakeData
import com.dhananjaytech.messages.intel.ModelReading
import com.dhananjaytech.messages.intel.ModelReader
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.intel.ScamReason
import com.dhananjaytech.messages.intel.SenderInfo
import com.dhananjaytech.messages.intel.SenderSuffix
import com.dhananjaytech.messages.intel.SmsInsight
import com.dhananjaytech.messages.model.Attachment
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationKind
import com.dhananjaytech.messages.model.ConversationRepository
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.LockRepository
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MessageRepository
import com.dhananjaytech.messages.model.Participant
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderRepository
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.telephony.db.TelephonyDb
import com.dhananjaytech.messages.telephony.mms.MmsInbound
import com.dhananjaytech.messages.telephony.mms.MmsLimits
import com.dhananjaytech.messages.telephony.receive.IncomingKind
import com.dhananjaytech.messages.telephony.receive.IncomingSms
import com.dhananjaytech.messages.telephony.receive.Journal
import com.dhananjaytech.messages.telephony.send.Radio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowSubscriptionManager
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowTelephony
import java.util.concurrent.CountDownLatch
import kotlin.test.assertTrue

/** The Application of the tests: the receivers of the manifest find the telephony of the test here. */
class TestApp : Application(), TelephonyHost {
    var make: () -> Telephony = { error("the graph is broken") }
    override val telephony: Telephony get() = make()
}

class FakeRadio : Radio {
    data class Sent(val sub: Int, val address: String, val parts: List<String>, val id: Long, val position: Int, val attempt: Int)
    data class Mms(val sub: Int, val pdu: ByteArray, val id: Long, val attempt: Int)
    data class Download(val sub: Int, val url: String, val into: Uri, val entry: Long, val attempt: Int)

    val sent = java.util.concurrent.CopyOnWriteArrayList<Sent>()
    val mms = java.util.concurrent.CopyOnWriteArrayList<Mms>()
    val answers = java.util.concurrent.CopyOnWriteArrayList<ByteArray>()
    val downloads = java.util.concurrent.CopyOnWriteArrayList<Download>()
    var airplane = false
    var limits = MmsLimits()
    @Volatile var before: () -> Unit = {}
    @Volatile var after: () -> Unit = {}

    private fun bytes(uri: Uri) = RuntimeEnvironment.getApplication().contentResolver.openInputStream(uri)!!.use { it.readBytes() }

    override fun split(body: String, sub: Int) = body.chunked(153)
    override fun sendSms(sub: Int, address: String, parts: List<String>, id: Long, position: Int, attempt: Int, report: Boolean) {
        before(); sent += Sent(sub, address, parts, id, position, attempt); after()
    }
    override fun sendMms(sub: Int, pdu: Uri, id: Long, attempt: Int) { before(); mms += Mms(sub, bytes(pdu), id, attempt); after() }
    override fun sendMmsAnswer(sub: Int, pdu: Uri) { answers += bytes(pdu) }
    override fun download(sub: Int, url: String, into: Uri, entry: Long, attempt: Int) { before(); downloads += Download(sub, url, into, entry, attempt); after() }
    override fun mmsLimits(sub: Int) = limits
    override fun isAirplaneMode() = airplane
}

/** The rest of the app: an index that reads [FakeStore] and sorts by simple words. */
class FakePorts(private val store: FakeStore) : TelephonyPorts {
    private val graph = FakeAppGraph()
    val settingsState = MutableStateFlow(AppSettings())
    @Volatile var settingsBroken = false
    /** The file is slow: nobody answers. */
    @Volatile var settingsLate = false
    @Volatile var asksSettings: () -> Unit = {}
    override val settings: Flow<AppSettings> = settingsState.map { asksSettings(); if (settingsLate) kotlinx.coroutines.awaitCancellation() else if (settingsBroken) error("the settings file is broken") else it }
    val categoriesState = MutableStateFlow(FakeData.categories)
    override val categories: Flow<List<Category>> = categoriesState
    override fun categoryName(category: Category, context: android.content.Context) = "Food".takeIf { category.spendCategory == "food" }

    /** Runs before each sorting. It may be slow, throw, or stop the process. */
    @Volatile var sorting: suspend (StoredRef) -> Unit = {}
        set(value) { field = value; if (!previewSet) previewing = null }
    /**
     * Runs before a message is sorted from its sender and text alone. Null = the answer is "only the index can tell".
     * A test that changes [sorting] alone looks at that longer way.
     */
    @Volatile var previewing: (suspend () -> Unit)? = {}
        set(value) { field = value; previewSet = value != null }
    private var previewSet = false
    val previews = java.util.concurrent.atomic.AtomicInteger()
    override suspend fun preview(sms: IncomingSms, receivedAt: Long): Arrival? {
        (previewing ?: return null)()
        previews.incrementAndGet()
        return sort(MessageId("not stored"), sms.address, sms.body, receivedAt, sms.sub, keep = false)
    }
    /** The small model of the app. A new one needs a new process: [Phone.start]. */
    override var model: ModelReader? = null
    /** Messages that came into the index with a reading of the model. */
    val read = java.util.concurrent.ConcurrentHashMap<StoredRef, ModelReading>()
    @Volatile var joining: () -> Unit = {}
    override suspend fun preview(sms: IncomingSms, receivedAt: Long, reading: ModelReading): Arrival? {
        joining()
        return sort(MessageId("not stored"), sms.address, sms.body, receivedAt, sms.sub, keep = false, reading)
    }
    override suspend fun index(ref: StoredRef, reading: ModelReading): Arrival? { joining(); read[ref] = reading; return index(ref) }
    val changes = java.util.concurrent.CopyOnWriteArrayList<Pair<StoredRef, StoredRef?>>()
    val chats = MutableStateFlow<Map<ConversationId, Conversation>>(emptyMap())
    val indexed = java.util.concurrent.ConcurrentHashMap<MessageId, Message>()
    override val binned = kotlinx.coroutines.flow.MutableSharedFlow<List<StoredRef>>()
    override val restored = kotlinx.coroutines.flow.MutableSharedFlow<List<StoredRef>>()
    /** Closed until the test opens a part. */
    override val lock = object : LockRepository {
        override val unlocked = MutableStateFlow(false)
        override fun unlocked(part: LockScope) = states.getValue(part)
        override fun unlock() = LockScope.entries.forEach(::unlock)
        override fun unlock(part: LockScope) { states.getValue(part).value = true }
        override fun lockNow() = states.values.forEach { it.value = false }
        private val states = LockScope.entries.associateWith { MutableStateFlow(false) }
    }
    val drafts = MutableStateFlow<Map<ConversationId, Draft>>(emptyMap())
    val remindersState = MutableStateFlow<List<Reminder>>(emptyList())
    val chatActions = java.util.concurrent.CopyOnWriteArrayList<Pair<Set<ConversationId>, ConversationAction>>()
    val messageActions = java.util.concurrent.CopyOnWriteArrayList<Pair<Set<MessageId>, MessageAction>>()
    val names = HashMap<String, String>()
    var undo: (suspend () -> Unit)? = null
    @Volatile var keepsNoReminder = false
    var change: (Conversation) -> Conversation = { it }

    fun person(number: String, name: String? = null, keep: Boolean = true): Conversation = Conversation(
        id = ConversationId("chat:$number"), title = name ?: names[number] ?: number, kind = ConversationKind.PERSON,
        participants = listOf(Participant(number, name ?: names[number], isSavedContact = name != null || number in names)), senderIds = listOf(number),
        groupKey = null, category = CategoryId.PERSONAL, last = null, unreadCount = 1,
    ).also { chat -> if (keep) chats.value += chat.id to chat }

    fun group(vararg numbers: String): Conversation = Conversation(
        id = ConversationId("group:" + numbers.joinToString(",")), title = "Friends", kind = ConversationKind.GROUP, participants = numbers.map { Participant(it) },
        senderIds = numbers.toList(), groupKey = null, category = CategoryId.PERSONAL, last = null, unreadCount = 1,
    ).also { chat -> chats.value += chat.id to chat }

    override suspend fun index(ref: StoredRef): Arrival? {
        sorting(ref)
        val row = store.rows(if (ref.store == Store.MMS) "mms" else "sms", "_id=${ref.id}").firstOrNull() ?: return null
        val address = if (ref.store == Store.MMS) store.rows("addr", "msg_id=${ref.id} AND type=137").first()["address"]!! else row["address"]!!
        val body = if (ref.store == Store.MMS) store.rows("part", "mid=${ref.id} AND ct='text/plain'").firstOrNull()?.get("text").orEmpty() else row["body"].orEmpty()
        val at = row["date"]!!.toLong() * if (ref.store == Store.MMS) 1000 else 1
        val arrival = sort(messageId(ref), address, body, at, row["sub_id"]?.toInt(), model = read[ref])
        return arrival.copy(message = arrival.message.copy(read = row["read"] == "1"))
    }

    fun sort(id: MessageId, address: String, body: String, at: Long, sub: Int?, keep: Boolean = true, model: ModelReading? = null): Arrival {
        val words = when (model?.kind?.value) { null -> body; MessageKind.SCAM -> "scam"; MessageKind.BILL -> "bill of"; MessageKind.OFFER -> "sale"; else -> "" }
        val isPhone = address.count { it.isDigit() } >= 10
        val (kind, category, detail) = when {
            "scam" in words -> Triple(MessageKind.SCAM, CategoryId.SPAM, null)
            "code is" in words -> Triple(MessageKind.OTP, CategoryId.OTP, Detail.Otp(body.substringAfter("code is ").take(6), "Swiggy", Money(45_900).takeIf { "459" in body }, null))
            // Two numbers, and nobody can say which one is the code.
            "one of the codes" in words -> Triple(MessageKind.OTP, CategoryId.OTP, null)
            "debited" in words -> Triple(MessageKind.TRANSACTION, CategoryId.MONEY, Detail.Transaction(Money(45_900), false, "Zepto", "7788", null, Money(1_234_500), at, "food", null))
            "was paid" in words -> Triple(MessageKind.BILL, CategoryId.BILLS, Detail.Bill("Airtel", Money(69_900), null, null, null, "Phone", paid = true))
            "bill of" in words -> Triple(MessageKind.BILL, CategoryId.BILLS, Detail.Bill("Airtel", Money(69_900), null, FakeData.dec(28), null, "Phone"))
            "delivery" in words -> Triple(MessageKind.ORDER, CategoryId.ORDERS, Detail.Parcel("Shoes", "Ekart", null, Detail.Parcel.Stage.OUT_FOR_DELIVERY, null, "4821"))
            "Avl bal" in words -> Triple(MessageKind.SERVICE, CategoryId.MONEY, Detail.Balance(Money(4_821_000), "2468"))
            "sale" in words -> Triple(MessageKind.OFFER, CategoryId.OFFERS, null)
            else -> Triple(MessageKind.PERSONAL, CategoryId.PERSONAL, null)
        }
        val insight = SmsInsight(
            kind, 0.9f, SenderInfo(address, address, null, SenderSuffix.NONE, isPhone), detail,
            if (kind == MessageKind.SCAM) listOf(ScamReason.LINK_NOT_FROM_SENDER) else emptyList(), emptyList(), emptyList(), null, emptyList(), emptyList(), 1,
        )
        val message = Message(id, ConversationId("chat:$address"), address, body, at, simId = sub?.let(::SimId), read = false, insight = insight)
        val chat = change(person(address, keep = keep).copy(category = category, last = message, canReply = isPhone, kind = if (isPhone) ConversationKind.PERSON else ConversationKind.COMPANY))
        if (keep) chats.value += chat.id to chat
        return Arrival(chat, message.copy(conversationId = chat.id)).also { if (keep) indexed[id] = it.message }
    }

    @Volatile var knows: suspend (String) -> Conversation? = { address -> chats.value.values.firstOrNull { it.participants.singleOrNull()?.address == address } }
    override suspend fun known(address: String) = knows(address)

    /** The numbers of a chat, as it was filed. */
    @Volatile var filed: (Conversation) -> List<String> = { emptyList() }
    override fun filedAs(chat: ConversationId) = chats.value[chat]?.let(filed).orEmpty()

    /** The chat that these people have already, though it was written in another way. */
    @Volatile var files: (List<String>) -> Conversation? = { null }
    /** Runs when the chat of these people is looked up; it may be slow. */
    @Volatile var finding: suspend () -> Unit = {}
    /** Runs when the index hears about a message; it may be slow. */
    @Volatile var hearing: suspend () -> Unit = {}
    override suspend fun changed(ref: StoredRef, was: StoredRef?) { changes += ref to was; hearing() }
    override fun messageId(ref: StoredRef) = MessageId("${ref.store}:${ref.id}")
    var ignored: suspend (MessageId) -> Boolean = { false }
    override suspend fun isIgnored(id: MessageId) = ignored(id)
    /** True = the index does not have the new outbox message yet. */
    @Volatile var behind = false
    override suspend fun ref(id: MessageId): StoredRef? = if (behind) null else StoredRef(Store.valueOf(id.value.substringBefore(':')), id.value.substringAfter(':').toLong())

    override val conversations: ConversationRepository = object : ConversationRepository by graph.conversations {
        override fun conversation(id: ConversationId) = chats.map { it[id] }
        override suspend fun apply(ids: Set<ConversationId>, action: ConversationAction) { chatActions += ids to action }
        override suspend fun findOrCreate(recipients: List<String>) = finding().let { files(recipients) ?: if (recipients.size == 1) person(recipients[0]) else group(*recipients.toTypedArray()) }.id
    }
    @Volatile var readingMessage: () -> Unit = {}
    override val messages: MessageRepository = object : MessageRepository by graph.messages {
        override fun message(id: MessageId): Flow<Message?> = readingMessage().let { kotlinx.coroutines.flow.flowOf(indexed[id]) }
        override suspend fun apply(ids: Set<MessageId>, action: MessageAction) { messageActions += ids to action }
    }
    override val reminders: ReminderRepository = object : ReminderRepository {
        override fun reminders(filter: ReminderFilter) = remindersState.map { all -> all.filter { filter == ReminderFilter.ALL || it.done == (filter == ReminderFilter.DONE) } }
        override fun reminder(id: ReminderId) = remindersState.map { all -> all.firstOrNull { it.id == id } }
        override fun forMessage(id: MessageId) = remindersState.map { all -> all.firstOrNull { it.sourceMessageId == id } }
        override suspend fun save(reminder: Reminder): ReminderId {
            if (keepsNoReminder) return ReminderId("lost")
            val id = if (reminder.id.value.isBlank()) ReminderId("own:${remindersState.value.size}") else reminder.id
            remindersState.value = remindersState.value.filter { it.id != id } + reminder.copy(id = id)
            return id
        }
        override suspend fun delete(id: ReminderId) { remindersState.value = remindersState.value.filter { it.id != id } }
        override suspend fun setDone(id: ReminderId, done: Boolean) = edit(id) { it.copy(done = done) }
        override suspend fun snooze(id: ReminderId, until: Long) = edit(id) { it.copy(snoozedUntil = until) }
        private fun edit(id: ReminderId, change: (Reminder) -> Reminder) { remindersState.value = remindersState.value.map { if (it.id == id) change(it) else it } }
    }

    override fun draft(id: ConversationId): Flow<Draft?> = drafts.map { readingDraft(); it[id] }
    @Volatile var readingDraft: () -> Unit = {}
    /** Run before and after a draft is written. They may throw, or stop the process. */
    @Volatile var beforeDraft: () -> Unit = {}
    @Volatile var afterDraft: () -> Unit = {}
    override suspend fun saveDraft(id: ConversationId, draft: Draft?) {
        beforeDraft()
        drafts.value = if (draft == null) drafts.value - id else drafts.value + (id to draft)
        afterDraft()
    }
    override suspend fun draftFiles() = drafts.value.values.flatMapTo(HashSet()) { draft -> draft.attachments.map { it.uri } }
    /** How long "Undo" was offered. */
    @Volatile var undoMs = 0L
    override fun offerSendUndo(windowMs: Long, undo: suspend () -> Unit) { undoMs = windowMs; this.undo = undo }
}

/** One phone. [start] begins a new process of our app; the disk, Android's store and the notifications stay. */
class Phone {
    val app: Application = RuntimeEnvironment.getApplication()
    val store = FakeStore.install()
    val radio = FakeRadio()
    val ports = FakePorts(store)
    @Volatile var time = FakeData.NOW
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    lateinit var telephony: Telephony
    @Volatile private var dead = CountDownLatch(1)
    private val manager = app.getSystemService(NotificationManager::class.java)

    var bootCount: Int
        get() = Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, 0)
        set(value) { Settings.Global.putInt(app.contentResolver, Settings.Global.BOOT_COUNT, value) }

    init {
        // It remembers the folder of the first test, and each test has its own.
        val folders = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.get(null) as MutableMap<*, *>
        synchronized(folders) { folders.clear() }
        ShadowTelephony.ShadowSms.setDefaultSmsPackage(app.packageName)
        shadowOf(app).grantPermissions(Manifest.permission.READ_PHONE_STATE, Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS, Manifest.permission.RECEIVE_SMS)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        bootCount = 1
        sims(1 to "Airtel", 2 to "Jio")
        shadowOf(app.getSystemService(TelephonyManager::class.java)).setSimCountryIso("in")
        start()
    }

    fun sims(vararg sims: Pair<Int, String>) {
        val list = sims.mapIndexed { slot, (id, name) -> ShadowSubscriptionManager.SubscriptionInfoBuilder.newBuilder().setId(id).setSimSlotIndex(slot).setCarrierName(name).setDisplayName(name).buildSubscriptionInfo() }
        shadowOf(app.getSystemService(SubscriptionManager::class.java)).setActiveSubscriptionInfoList(list)
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** The SIM [sub] is from this country, and its own number is [number]. */
    fun simFrom(sub: Int, country: String, number: String? = null) {
        // Robolectric keeps the countries by the SIM that the manager is for.
        val own = Shadow.newInstance(TelephonyManager::class.java, arrayOf(Context::class.java, Int::class.javaPrimitiveType), arrayOf(app, sub))
        shadowOf(own).run { setSimCountryIso(country); setLine1Number(number) }
        shadowOf(app.getSystemService(TelephonyManager::class.java)).setTelephonyManagerForSubscriptionId(sub, own)
    }

    /** A new process. The one before it is dead. */
    fun start(ports: TelephonyPorts? = this.ports): Telephony {
        scope.cancel()
        TelephonyDb.of(app).untouched.clear()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        telephony = Telephony(app, ports, scope, { time }, radio)
        // Robolectric knows the files of other apps only as streams.
        telephony.fitter.opens = { uri, _ -> app.contentResolver.openInputStream(uri) }
        shadowOf(Looper.getMainLooper()).idle()
        (app as? TestApp)?.make = { telephony }
        return telephony
    }

    /** The end of a test: nothing of it may reach the next one. */
    fun stop() = kotlinx.coroutines.runBlocking {
        // The receivers work in the scope of the whole process, for example on the notification after a reply.
        val jobs = backgroundScope.coroutineContext[kotlinx.coroutines.Job]!!.children.toList() + scope.coroutineContext[kotlinx.coroutines.Job]!!
        jobs.forEach { it.cancel() }
        kotlinx.coroutines.withTimeoutOrNull(1_000) { jobs.forEach { it.join() } }
        Unit
    }

    /** The process ends at this line: nothing after it runs, no `finally` and no other job of it. */
    fun kill() {
        scope.cancel()
        dead.countDown()
        CountDownLatch(1).await()
    }

    fun awaitKill() { assertTrue(dead.await(10, java.util.concurrent.TimeUnit.SECONDS), "the process should have been killed"); dead = CountDownLatch(1) }

    /** The process of the present [telephony] does this, and may die in it. */
    fun launch(block: suspend () -> Unit) = Thread { runCatching { kotlinx.coroutines.runBlocking { block() } } }.apply { isDaemon = true; start() }

    val journal get() = Journal(TelephonyDb.of(app), { time }) { bootCount }

    fun sms(body: String, from: String = ASHA, sentAt: Long = time - 2_000, sub: Int = 1, flash: Boolean = false) =
        IncomingSms(identity = "$from|$body|$sentAt|$sub", address = from, body = body, sentAt = sentAt, sub = sub, flash = flash)

    /** Android delivers a message and the app does everything for it. */
    suspend fun deliver(sms: IncomingSms) = telephony.inbound.receive(journal.add(sms))

    suspend fun announce(push: ByteArray, sub: Int = 1) = telephony.mmsInbound.receive(journal.add(MmsInbound.announcement(push, sub, time, UNKNOWN)!!, IncomingKind.MMS, push))

    /** A file that the user picked in another app. */
    fun picked(bytes: ByteArray, mime: String = "image/jpeg", name: String = "photo.jpg", address: String = "content://media/picker/$name"): Attachment {
        shadowOf(app.contentResolver).registerInputStreamSupplier(Uri.parse(address)) { bytes.inputStream() }
        return Attachment(address, mime, name, bytes.size.toLong())
    }

    val all get() = manager.activeNotifications.toList()
    /** Without the entries that stand for a group. */
    val shown get() = all.filter { it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }

    val alarms get() = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms
    fun alarm(action: String) = alarms.firstOrNull { shadowOf(it.operation).savedIntent.action == action }

    companion object {
        const val ASHA = "+919000000001"
        const val RAVI = "+919000000002"
        /** `tel_unknown_sender` */
        const val UNKNOWN = "Unknown sender"
    }
}

fun Notification.title() = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
fun Notification.text() = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
fun Notification.buttons() = actions.orEmpty().map { it.title.toString() }
/** Android makes no sound for it, whatever its channel says. */
fun Notification.isSilent() = groupAlertBehavior == Notification.GROUP_ALERT_SUMMARY
/** The texts of a chat notification. */
fun Notification.lines() = androidx.core.app.NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(this)?.messages.orEmpty().map { it.text.toString() }
/**
 * Every text that a watch, a car, TalkBack or an app with access to notifications can get out of it: all extras to the
 * bottom, the ticker, the buttons, the drawn layouts with their descriptions, and the version for the locked phone.
 */
fun Notification.readable(): String {
    val found = mutableListOf<Any?>(tickerText)
    fun read(value: Any?) {
        when (value) {
            is CharSequence -> found += value
            is android.os.Bundle -> (value.keySet() - com.dhananjaytech.messages.telephony.notify.Notifier.STAMP).forEach { @Suppress("DEPRECATION") read(value.get(it)) }
            is Array<*> -> value.forEach(::read)
            is Iterable<*> -> value.forEach(::read)
            is android.app.Person -> found += value.name
            is Uri -> found += value.toString()
        }
    }
    read(extras)
    actions.orEmpty().forEach { action -> found += action.title; read(action.extras); action.remoteInputs?.forEach { found += it.label } }
    fun look(view: android.view.View) {
        found += view.contentDescription
        if (view is android.widget.TextView) found += view.text
        if (view is android.view.ViewGroup) for (i in 0 until view.childCount) look(view.getChildAt(i))
    }
    val app = RuntimeEnvironment.getApplication()
    @Suppress("DEPRECATION")
    for (layout in listOfNotNull(contentView, bigContentView, headsUpContentView)) look(layout.apply(app, android.widget.FrameLayout(app)))
    return found.filterNotNull().joinToString(" | ") + (publicVersion?.let { " || public: " + it.readable() } ?: "")
}
fun Notification.intentOf(button: String): Intent = shadowOf(actions.first { it.title.toString() == button }.actionIntent).savedIntent

/** Waits for work in other threads. */
fun eventually(what: String, limitMs: Long = 6_000, check: () -> Boolean) {
    val end = System.currentTimeMillis() + limitMs
    while (System.currentTimeMillis() < end) {
        if (runCatching(check).getOrDefault(false)) return
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(15)
    }
    assertTrue(check(), what)
}
