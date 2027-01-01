package com.dhananjaytech.messages.backup

import com.dhananjaytech.messages.backup.appdata.AccountChoice
import com.dhananjaytech.messages.backup.appdata.AppContent
import com.dhananjaytech.messages.backup.appdata.AppDataStore
import com.dhananjaytech.messages.backup.appdata.ChatState
import com.dhananjaytech.messages.backup.appdata.LinkedReminder
import com.dhananjaytech.messages.backup.appdata.MessageMarks
import com.dhananjaytech.messages.backup.appdata.SimData
import com.dhananjaytech.messages.backup.crypto.KeySealer
import com.dhananjaytech.messages.backup.format.BackupInfo
import com.dhananjaytech.messages.backup.format.BackupReader
import com.dhananjaytech.messages.backup.format.BackupWriter
import com.dhananjaytech.messages.backup.format.FORMAT
import com.dhananjaytech.messages.backup.format.FORMAT_VERSION
import com.dhananjaytech.messages.backup.format.Manifest
import com.dhananjaytech.messages.backup.format.MessageVisitor
import com.dhananjaytech.messages.backup.local.BackupFolder
import com.dhananjaytech.messages.backup.local.FolderFile
import com.dhananjaytech.messages.backup.store.Box
import com.dhananjaytech.messages.backup.store.MessageKey
import com.dhananjaytech.messages.backup.store.MessageRef
import com.dhananjaytech.messages.backup.store.MessageStore
import com.dhananjaytech.messages.backup.store.MmsAddress
import com.dhananjaytech.messages.backup.store.MmsPart
import com.dhananjaytech.messages.backup.store.MmsRecord
import com.dhananjaytech.messages.backup.store.PartSource
import com.dhananjaytech.messages.backup.store.SmsRecord
import com.dhananjaytech.messages.backup.store.StoreCounts
import com.dhananjaytech.messages.backup.store.StoredMms
import com.dhananjaytech.messages.backup.store.StoredSms
import com.dhananjaytech.messages.model.BlockRule
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.CategoryRepository
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.RulePreview
import com.dhananjaytech.messages.model.SavedCorrection
import com.dhananjaytech.messages.model.SettingsRepository
import com.dhananjaytech.messages.model.SimFilter
import com.dhananjaytech.messages.model.SortRule
import com.dhananjaytech.messages.model.SpamRepository
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.SettingsCodec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** All numbers, names and texts in these tests are invented. */
internal fun sms(n: Int, body: String = "Test message $n", address: String = "+91 90000 ${10000 + n % 100}", type: Int = Box.INBOX) =
    SmsRecord(address = address, body = body, date = 1_700_000_000_000L + n * 60_000L + n % 1000, type = type)

internal val INDIAN = listOf(
    "नमस्ते, आपका कोड 123456 है 🙏🏽", "तुमचा नंबर ९८७ आहे", "તમારો કોડ", "உங்கள் குறியீடு 👩‍👩‍👧‍👦", "మీ కోడ్", "আপনার কোড",
    "ನಿಮ್ಮ ಕೋಡ್", "നിങ്ങളുടെ കോഡ്", "ਤੁਹਾਡਾ ਕੋਡ", "Line one\nline \"two\" <b>&amp;</b> 'x' \\ 😀 ₹5,000",
)

internal fun picture(size: Int, seed: Int = 1) = ByteArray(size) { ((it * 31 + seed * 17) xor (it shr 7)).toByte() }

internal fun mms(n: Int, text: String = "Photo $n", id: String? = "mms-$n", withPicture: Boolean = true) = MmsRecord(
    date = 1_710_000_000_000L + n * 1000L, box = Box.INBOX, messageType = 132, messageId = id, transactionId = "tr-$n", subject = "Hello 👋",
    recipients = listOf("+919000012345", "+919000054321"),
    addresses = listOf(MmsAddress("+919000012345", 137), MmsAddress("insert-address-token", 151)),
    parts = listOfNotNull(
        MmsPart("text/plain", seq = 0, charset = 106, text = text),
        MmsPart("image/jpeg", seq = 1, name = "a.jpg", contentId = "<a>").takeIf { withPicture },
    ),
)

/** So much of a broken picture can be read. */
private const val HALF = 32 * 1024

internal class FakeStore : MessageStore {
    val sms = linkedMapOf<Long, SmsRecord>()
    val mms = linkedMapOf<Long, MmsRecord>()
    val pictures = mutableMapOf<Long, ByteArray>()
    private val partIds = mutableMapOf<Long, List<Long>>()
    private var nextId = 1L
    var isDefault = true
    /** False = Android or the user took the messages away from the app. */
    var readable = true
    /** Acts as if the app dies when this many messages were written. */
    var dieAfter = Int.MAX_VALUE
    var halfWritten: Long? = null
    var afterInsert: () -> Unit = {}
    var onReadMms: () -> Unit = {}
    var onInsertMms: () -> Unit = {}

    fun add(record: SmsRecord): Long = nextId++.also { sms[it] = record }
    fun add(record: MmsRecord, picture: ByteArray): Long = nextId++.also { id ->
        mms[id] = record
        partIds[id] = record.parts.map { part -> nextId++.also { if (part.text == null) pictures[it] = picture } }
    }

    fun picturesOf(id: Long) = partIds.getValue(id).mapNotNull(pictures::get)

    override fun counts() = if (readable) StoreCounts(sms.size, mms.size) else throw BackupException(BackupProblem.NOT_DEFAULT_APP)
    override suspend fun readSms(onGroup: suspend (List<StoredSms>) -> Unit) =
        sms.entries.chunked(500).forEach { group -> onGroup(group.map { StoredSms(MessageRef(MessageRef.Kind.SMS, it.key), it.value) }) }
    override suspend fun readMms(onEach: suspend (StoredMms) -> Unit) =
        mms.entries.toList().forEach { onReadMms(); onEach(StoredMms(MessageRef(MessageRef.Kind.MMS, it.key), it.value, partIds.getValue(it.key))) }
    override fun sms(id: Long) = counts().let { sms[id] }
    override fun mms(id: Long) = counts().let { mms[id] }
    override fun copyNumber(ref: MessageRef) = if (ref.kind == MessageRef.Kind.SMS) before(sms, ref.id, MessageKey::of) else before(mms, ref.id, MessageKey::of)
    private fun <T> before(all: Map<Long, T>, id: Long, key: (T) -> Long) = all[id]?.let(key).let { mine -> all.count { it.key < id && key(it.value) == mine } }
    /** The storage fails in the middle of every picture. */
    var broken = false
    /** Comes before each opening of a picture, and may throw. */
    var onOpenPart: () -> Unit = {}
    override fun openPart(partId: Long): InputStream? = pictures[partId]?.let { bytes ->
        onOpenPart()
        if (!broken) bytes.inputStream() else object : InputStream() {
            private val start = bytes.inputStream(0, HALF)
            override fun read(): Int = start.read().also { if (it < 0) throw java.io.IOException("damaged") }
            override fun read(b: ByteArray, off: Int, len: Int): Int = start.read(b, off, len).also { if (it < 0) throw java.io.IOException("damaged") }
        }
    }
    override fun canWrite() = isDefault

    private fun live() { if (dieAfter-- <= 0) throw Died() }

    override suspend fun insertSms(messages: List<SmsRecord>) = messages.map { live(); add(it.copy(marks = MessageMarks())) }.also { afterInsert() }

    override suspend fun insertMms(mms: MmsRecord, parts: PartSource): Long {
        val id = nextId++
        halfWritten = id
        onInsertMms()
        val saved = mutableListOf<Long>()
        while (true) {
            val (_, bytes) = parts.next() ?: break
            live()
            val part = nextId++
            bytes?.let { pictures[part] = it.readBytes() }
            saved += part
        }
        partIds[id] = saved
        this.mms[id] = mms.copy(marks = MessageMarks())
        halfWritten = null
        return id
    }

    override fun removeHalfWrittenMms() { halfWritten = null }

    private fun mediaIds(id: Long) = partIds.getValue(id).zip(mms.getValue(id).parts).filter { it.second.isFile }.map { it.first }
    override fun lacksPictures(mmsId: Long) = mediaIds(mmsId).any { it !in pictures }
    override suspend fun addPictures(mmsId: Long, parts: PartSource): Boolean {
        val places = mediaIds(mmsId).iterator()
        while (true) {
            val (part, bytes) = parts.next() ?: return true
            if (!part.isFile) continue
            val place = places.next()
            if (place !in pictures && bytes != null) pictures[place] = bytes.readBytes()
        }
    }
}

/** Not an Exception, so nothing in the app can catch it: like a killed process. */
internal class Died : Error("killed")

internal class FakeAppData : AppDataStore {
    val marks = mutableMapOf<MessageRef, MessageMarks>()
    var chats = listOf<ChatState>()
    var reminders = listOf<LinkedReminder>()
    var corrections = listOf<SavedCorrection>()
    var accounts = listOf<AccountChoice>()
    override suspend fun marks(refs: List<MessageRef>) = refs.mapNotNull { ref -> marks[ref]?.let { ref to it } }.toMap()
    override suspend fun mergeMarks(marks: Map<MessageRef, MessageMarks>) { this.marks += marks }
    override suspend fun chats(include: Set<ConversationId>) = chats
    override suspend fun mergeChats(chats: List<ChatState>): Map<ConversationId, ConversationId> { this.chats = chats; return chats.associate { it.id to ConversationId("new-" + it.id.value) } }
    override suspend fun reminders() = reminders
    override suspend fun mergeReminders(reminders: List<LinkedReminder>) { this.reminders = reminders }
    override suspend fun corrections() = corrections
    override suspend fun mergeCorrections(corrections: List<SavedCorrection>) { this.corrections = corrections }
    override suspend fun accounts() = accounts
    override suspend fun mergeAccounts(accounts: List<AccountChoice>) { this.accounts = accounts }
}

internal class FakeSettings(start: AppSettings = AppSettings()) : SettingsRepository {
    override val settings = MutableStateFlow(start)
    private var onDisk: AppSettings? = null
    /** As in an app that has just started: the defaults are shown until the file was read. */
    fun notReadYet() { onDisk = settings.value; settings.value = AppSettings() }
    /** The phone has no room left. */
    var full = false
    /** As the real one: a page never gets the error, the change counts in memory. */
    override suspend fun update(change: (AppSettings) -> AppSettings) { if (!full) onDisk?.let { settings.value = it; onDisk = null }; settings.update(change) }
    override suspend fun save(change: (AppSettings) -> AppSettings) { if (full) throw java.io.IOException("No space left"); update(change) }
    override suspend fun export() = SettingsCodec.encode(settings.value)
    override suspend fun import(json: String) = SettingsCodec.decode(json)?.let { settings.value = it } != null
    override suspend fun reset() { settings.value = AppSettings() }
}

internal class FakeCategories : CategoryRepository {
    override val categories = MutableStateFlow(listOf<Category>())
    override val rules = MutableStateFlow(listOf<SortRule>())
    override fun unreadCounts(sim: SimFilter): Flow<Map<CategoryId, Int>> = emptyFlow()
    /** In the app each of them stores all tabs, and from then on they no longer follow the standard ones. */
    var writes = 0
    override suspend fun save(category: Category) { writes++; categories.update { all -> if (all.any { it.id == category.id }) all.map { if (it.id == category.id) category else it } else all + category } }
    override suspend fun reorder(ids: List<CategoryId>) { writes++; categories.update { all -> ids.mapNotNull { id -> all.find { it.id == id } } } }
    override suspend fun delete(id: CategoryId) = error("A restore must not delete")
    /** As in the app: a new rule stands first, an edited one keeps its place. */
    override suspend fun saveRule(rule: SortRule) = rules.update { all -> if (all.any { it.id == rule.id }) all.map { if (it.id == rule.id) rule else it } else listOf(rule) + all }
    override suspend fun deleteRule(id: String) = error("A restore must not delete")
    override fun preview(rule: SortRule): Flow<RulePreview> = emptyFlow()
}

internal class FakeSpam : SpamRepository {
    override val blockRules = MutableStateFlow(listOf<BlockRule>())
    override suspend fun save(rule: BlockRule) = blockRules.update { all -> all.filterNot { it.id == rule.id } + rule }
    override suspend fun delete(id: String) = error("A restore must not delete")
    override fun blockedSince(since: Long): Flow<List<Conversation>> = emptyFlow()
}

internal class FakePhone(settings: AppSettings = AppSettings()) {
    var sims = listOf<SimData>()
    val store = FakeStore()
    val data = FakeAppData()
    val settings = FakeSettings(settings)
    val categories = FakeCategories()
    val spam = FakeSpam()
    val content = AppContent(this.settings, categories, spam, data, { false }) { sims }
}

/** A real folder on disk behind the same interface as Android's picked folder. */
internal class DiskFolder(val dir: File) : BackupFolder {
    var renames = true
    var full = false
    /** The card is taken out when a backup is written. */
    var lostWhileWriting = false
    private var lost = false
    fun comeBack() { lostWhileWriting = false; lost = false }
    /** Runs when a backup is opened, to write or to check it. */
    var onOpenOut: () -> Unit = {}
    var onOpenIn: () -> Unit = {}
    var afterRename: () -> Unit = {}
    var onDelete: () -> Unit = {}
    private fun check() { if (lost || !dir.isDirectory) throw BackupException(BackupProblem.FOLDER_LOST) }
    override fun canRename(file: FolderFile) = renames
    override fun list(): List<FolderFile> { check(); return dir.listFiles()!!.map { FolderFile(it.path, it.name, it.length()) } }
    override fun create(name: String, mime: String): FolderFile { check(); return File(dir, name).also { it.createNewFile() }.let { FolderFile(it.path, name, 0) } }
    override fun openOut(file: FolderFile): OutputStream = onOpenOut().let {
        if (!full && !lostWhileWriting) File(file.id).outputStream() else object : OutputStream() {
            override fun write(b: Int) {
                if (full) throw java.io.IOException("write failed: ENOSPC (No space left on device)")
                File(file.id).writeText("half")
                lost = true
                throw BackupException(BackupProblem.FOLDER_LOST)
            }
        }
    }
    override fun openIn(file: FolderFile): InputStream = File(file.id).inputStream().also { onOpenIn() }
    override fun rename(file: FolderFile, name: String) = File(dir, name).let { File(file.id).renameTo(it); afterRename(); FolderFile(it.path, name, it.length()) }
    override fun delete(file: FolderFile) { check(); onDelete(); File(file.id).delete() }
}

internal class DiskDocuments : Documents {
    val folders = mutableMapOf<String, DiskFolder>()
    /** Set = Android 10 or later. */
    var first: File? = null
    override val firstFolder get() = first?.let { "Documents/Messages" }
    /** Of all picked files together. */
    var bytesRead = 0L
    override fun openIn(uri: String): InputStream = object : java.io.FilterInputStream(File(uri).inputStream()) {
        override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, len).also { if (it > 0) bytesRead += it }
    }
    override fun stamp(uri: String) = File(uri).run { if (exists()) FileStamp(length(), lastModified()) else null }
    override fun name(uri: String) = File(uri).name
    override fun openOut(uri: String): OutputStream = File(uri).outputStream()
    override fun folder(uri: String): BackupFolder = folders.getOrPut(uri) { DiskFolder(if (uri == FIRST_FOLDER) first!! else File(uri)) }
    override fun keepGrant(uri: String) = Unit
    override fun deleteUnfinished(uri: String) { File(uri).delete() }
    override fun canOpen(uri: String) = File(uri).exists()
}

/** Not a lock at all: only shows that what is on disk went through the sealer. */
internal object TestSealer : KeySealer {
    override fun seal(plain: ByteArray) = plain.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
    override fun open(sealed: ByteArray) = seal(sealed)
}

internal suspend fun FakePhone.write(pictures: Boolean = true): ByteArray = ByteArrayOutputStream().also {
    BackupWriter(it, BackupInfo(FORMAT, FORMAT_VERSION, 1_766_600_000_000L, "Test phone", "1", pictures), content::marks).write(content.read(store), store)
}.toByteArray()

internal class Collected : MessageVisitor {
    val app = mutableMapOf<String, String>()
    val sms = mutableListOf<SmsRecord>()
    val mms = mutableListOf<Pair<MmsRecord, List<ByteArray>>>()
    var skipped = 0
    override suspend fun onApp(name: String, json: String) { app[name] = json }
    override suspend fun onSms(sms: SmsRecord) { this.sms += sms }
    override suspend fun onMms(mms: MmsRecord, parts: PartSource) {
        val bytes = mutableListOf<ByteArray>()
        while (true) { val (_, stream) = parts.next() ?: break; stream?.let { bytes += it.readBytes() } }
        this.mms += mms to bytes
    }
    override suspend fun onSkipped() { skipped++ }
}

internal suspend fun readAll(bytes: ByteArray): Pair<Collected, Manifest> = Collected().let { it to BackupReader(ByteArrayInputStream(bytes)).read(it) }

internal inline fun problemOf(action: () -> Unit): BackupProblem? = try { action(); null } catch (e: BackupException) { e.problem }
