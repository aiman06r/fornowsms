package com.dhananjaytech.messages.data

import android.app.Application
import android.content.Context
import androidx.paging.PagingData
import androidx.paging.testing.asSnapshot
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.dhananjaytech.messages.data.db.MessagesDb
import com.dhananjaytech.messages.data.index.Indexer
import com.dhananjaytech.messages.data.provider.SmsAccess
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.Folder
import com.dhananjaytech.messages.model.Message
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

/** One data layer on a fake phone. [restart] is what happens when Android kills the process and starts it again. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
abstract class DataTest {
    /** [time] moves like real time. Add the same amount to [jumped] when only the clock was set, and no time went by. */
    class Clock(@Volatile var time: Long) : AppClock {
        @Volatile var jumped = 0L
        override fun now() = time
        @Volatile override var zone = "Asia/Kolkata"
        fun jump(by: Long) { jumped += by; time += by }
    }
    class Access(@Volatile var default: Boolean = true) : SmsAccess {
        @Volatile var asked = 0
        override fun isDefaultApp() = default
        override fun canRead(): Boolean { asked++; return default }
    }

    class Times : com.dhananjaytech.messages.data.index.ModelTimes {
        @Volatile var front = false
        @Volatile var strong = true
        override fun inFront() = front
        override fun power() = strong
    }

    val context: Context get() = ApplicationProvider.getApplicationContext()
    val clock = Clock(NOW)
    val access = Access()
    val intel = TestIntel()
    lateinit var phone: FakeTelephony
    lateinit var data: DataLayer
    val outbox = LinkedHashMap<Long, OutboxMessage>()
    /** Telephony's part of a download. */
    class Downloads(@Volatile var canStart: Boolean = true) : MmsDownloads {
        val asked = java.util.concurrent.CopyOnWriteArrayList<Long>()
        override val waiting = kotlinx.coroutines.flow.MutableStateFlow(emptyMap<Long, com.dhananjaytech.messages.model.MmsWaiting>())
        override suspend fun download(mmsId: Long): Boolean { asked += mmsId; return canStart }
    }
    val downloads = Downloads()
    /** Set it to a list to write down every statement the database runs. */
    @Volatile var statements: MutableCollection<String>? = null
    /** Null = an app without the AI model. Then [restart]. */
    var model: com.dhananjaytech.messages.intel.ModelReader? = null
    val times = Times()
    /** How often the phone was started. */
    @Volatile var boots = 1
    private lateinit var scope: CoroutineScope
    var dbName = "test-${UUID.randomUUID()}.db"
    val settingsFile by lazy { File(context.filesDir, "settings-${UUID.randomUUID()}.json") }

    @Before fun open() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        org.robolectric.Shadows.shadowOf(context.getSystemService(android.telephony.TelephonyManager::class.java)).setSimCountryIso("in")
        phone = FakeTelephony.install()
        start()
    }

    /** Waits for the end of all work, as the end of a process does: two objects must not hold one settings file. */
    @After fun close() { runBlocking { withTimeoutOrNull(5_000) { scope.coroutineContext.job.cancelAndJoin() } }; data.db.close() }

    fun start(engine: com.dhananjaytech.messages.intel.SmsIntel = intel, app: Context = context) {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val db = MessagesDb.builder(context, dbName)
            .setQueryCallback({ sql, _ -> statements?.add(sql) }, { it.run() }).build()
        data = DataLayer(app, engine, clock, scope, { ids -> if (ids == null) outbox.values.toList() else ids.mapNotNull(outbox::get) }, access, db, settingsFile, { com.dhananjaytech.messages.data.index.Uptime(boots, clock.time - clock.jumped) }, downloads, model, times)
    }

    fun restart() { close(); start() }

    /** The only one that writes; private in [DataLayer], because no other module may use it. */
    val indexer get() = DataLayer::class.java.getDeclaredField("indexer").apply { isAccessible = true }.get(data) as Indexer

    fun rows(sql: String): List<String> = data.db.openHelper.readableDatabase.query(sql).use { c ->
        buildList { while (c.moveToNext()) add((0 until c.columnCount).joinToString("|") { i -> if (c.isNull(i)) "-" else c.getString(i).replace("\n", "\\n") }) }
    }

    /** Every row of the index and of what the user did, with names instead of row numbers. */
    fun everything(): Map<String, List<String>> {
        val last = "(SELECT m.source || ':' || m.providerId FROM message m WHERE m.`row` = x.lastRow)"
        return mapOf(
            "message" to "SELECT source, providerId, outbox, threadId, address, body, subject, at, sentAt, outgoing, state, error, sim, read, parts, fingerprint, chat, brandName, conversation, category, kind, fallback, confidence, insight, ruleWhy, spend, amount, currency, hasCode, codeExpiresAt, hasLink, detail, offerExpiresAt, moved, starred, binned, binnedAt, purgeAt, kept, waiting, refused FROM message ORDER BY source, providerId",
            "conversation" to "SELECT id, sim, binned, chat, kind, category, $last, lastAt, lastBinnedAt, unread, total, brand, senderIds, participants, archived, pinned, muted, hasDraft FROM conversation x ORDER BY id, sim, binned",
            "words" to "SELECT m.source, m.providerId, f.body, f.sender FROM message m JOIN message_fts f ON f.rowid = m.`row` ORDER BY m.source, m.providerId",
            "money" to "SELECT m.source, m.providerId, e.account, e.amount, e.currency, e.incoming, e.counterparty, e.at, e.spend, e.status, e.corrected, e.ending, e.reference, e.byBank, e.byHand, (SELECT s.source || ':' || s.providerId FROM message s WHERE s.`row` = e.same) FROM money_entry e JOIN message m ON m.`row` = e.`row` ORDER BY m.source, m.providerId",
            "account" to "SELECT id, brand, kind, ending, balance, balanceCurrency, balanceAt, due, dueCurrency, dueAt, sim, userName, hidden FROM account ORDER BY id",
            "reminder" to "SELECT id, kind, title, at, allDay, amount, currency, minimumDue, note, repeat, alerts, snoozedUntil, done, doneAt, sourceFingerprint, paidByFingerprint, detail, edited, doneByUser, deleted, senderKey, ending, sourceAt, createdAt, maybePaidBy, zone, parts FROM reminder ORDER BY id",
        ).mapValues { rows(it.value) } + listOf("chat_state", "thread", "contact", "spam_log", "mark", "unreadable", "draft").associateWith { rows("SELECT * FROM $it ORDER BY 1, 2") }
    }

    /** So much time goes by that the offer to undo is over too. Its timer runs on real time, not on [clock]. */
    fun later(ms: Long) { clock.time += ms; data.undo.pending.value?.let { data.undo.dismiss(it.id) } }

    /** With an end: a test that waits for ever would hold the Mac for all others. */
    fun test(seconds: Int = 60, block: suspend () -> Unit) {
        val guard = guard(seconds + 60)
        try { runBlocking { withTimeout(seconds * 1_000L) { block() } } } finally { guard.interrupt() }
    }

    /** A thread that never pauses cannot be cancelled. So this writes down where all threads are, and ends the process. */
    private fun guard(seconds: Int) = Thread {
        try { Thread.sleep(seconds * 1_000L) } catch (_: InterruptedException) { return@Thread }
        File("build/reports").apply { mkdirs() }.resolve("hang-${javaClass.simpleName}.txt")
            .writeText(Thread.getAllStackTraces().entries.joinToString("\n\n") { (t, stack) -> "${t.name} ${t.state}\n" + stack.joinToString("\n") { "    $it" } })
        Runtime.getRuntime().halt(3)
    }.apply { isDaemon = true; start() }

    suspend fun inbox(category: CategoryId? = null, folder: Folder = Folder.INBOX): List<Conversation> = data.conversations.top(ConversationFilter(folder, category), 1_000).first()
    suspend fun chat(title: String, category: CategoryId? = null) = (inbox(category) + inbox(CategoryId.SPAM)).first { it.title == title && (category == null || it.category == category) }
    suspend fun texts(c: Conversation, binned: Boolean = false): List<Message> = data.messages.paged(c.id, binned).all()
    suspend fun bodies(c: Conversation) = texts(c).map { it.body }
    suspend fun <T : Any> Flow<PagingData<T>>.all(): List<T> = asSnapshot { appendScrollWhile { true } }
    suspend fun total() = data.db.messages().total()

    companion object {
        /** 25 December 2026, 09:41 in India. */
        const val NOW = 1_798_171_860_000L
        const val MIN = 60_000L
        const val DAY = 86_400_000L
    }
}
