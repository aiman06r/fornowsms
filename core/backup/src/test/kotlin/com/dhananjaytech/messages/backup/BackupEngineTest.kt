package com.dhananjaytech.messages.backup

import com.dhananjaytech.messages.backup.appdata.ChatState
import com.dhananjaytech.messages.backup.appdata.LinkedReminder
import com.dhananjaytech.messages.backup.appdata.MessageMarks
import com.dhananjaytech.messages.backup.crypto.LockedFile
import com.dhananjaytech.messages.backup.crypto.Unlock
import com.dhananjaytech.messages.backup.drive.DriveAccess
import com.dhananjaytech.messages.backup.drive.DriveClient
import com.dhananjaytech.messages.backup.drive.GoogleSignIn
import com.dhananjaytech.messages.backup.drive.SignInAnswer
import com.dhananjaytech.messages.backup.exchange.XmlExport
import com.dhananjaytech.messages.backup.store.MessageRef
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.BackupCheck
import com.dhananjaytech.messages.model.BackupError
import com.dhananjaytech.messages.model.BackupTarget
import com.dhananjaytech.messages.model.SettingsImport
import com.dhananjaytech.messages.model.BlockKind
import com.dhananjaytech.messages.model.BlockRule
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.ImportResult
import com.dhananjaytech.messages.model.PasswordResult
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderAlert
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.Repeat
import com.dhananjaytech.messages.model.RuleCondition
import com.dhananjaytech.messages.model.SavedCorrection
import com.dhananjaytech.messages.model.SimChoice
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.SimRule
import com.dhananjaytech.messages.model.SimSettings
import com.dhananjaytech.messages.model.SortRule
import com.dhananjaytech.messages.model.WaitingBackup
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.BackupSchedule
import com.dhananjaytech.messages.model.settings.BackupSettings
import com.dhananjaytech.messages.model.settings.BubbleShape
import com.dhananjaytech.messages.model.settings.ChatLook
import com.dhananjaytech.messages.model.settings.ChatOverrides
import com.dhananjaytech.messages.model.settings.FontChoice
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockScreenText
import com.dhananjaytech.messages.model.settings.LockSettings
import com.dhananjaytech.messages.model.settings.SettingsCodec
import com.dhananjaytech.messages.model.settings.LookSettings
import com.dhananjaytech.messages.model.settings.MoneySettings
import com.dhananjaytech.messages.model.settings.NotificationSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlinx.serialization.json.Json
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val PASSWORD = "long password"

@OptIn(ExperimentalCoroutinesApi::class)
class BackupEngineTest {
    @get:Rule val limit: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(60)
    @get:Rule val temp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val google = FakeDrive()
    private lateinit var folder: File
    private var time = 1_766_600_000_000L
    @Volatile private var net = Network.FREE
    private var zone = ZoneId.of("Asia/Kolkata")

    @Before fun makeFolder() { folder = temp.newFolder("picked") }
    @After fun stop() { scope.cancel(); google.close() }

    private inner class Phone(name: String, choice: BackupSettings = BackupSettings(localFolder = folder.path, includePictures = true), drive: Boolean = true) {
        val parts = FakePhone(AppSettings(backup = choice))
        val documents = DiskDocuments()
        val files = File(temp.root, "private-$name")
        /** False = a build without Google. It counts from the next [open]. */
        var usesDrive = drive
        /** The user removed the Google account from the phone. */
        var accountGone = false
        val scheduled = java.util.concurrent.CopyOnWriteArrayList<BackupSettings>()
        /** Whether somebody was signed in at each of [scheduled]. */
        val signedIn = java.util.concurrent.CopyOnWriteArrayList<Boolean>()
        var onToken: () -> Unit = {}
        var onSeal: () -> Unit = {}
        var onUnseal: () -> Unit = {}
        /** Android's key store was emptied, for example by a new screen lock. */
        var keysLost = false
        var free = Long.MAX_VALUE
        private val sealer = object : com.dhananjaytech.messages.backup.crypto.KeySealer by TestSealer { override fun seal(plain: ByteArray) = TestSealer.seal(plain).also { onSeal() }; override fun open(sealed: ByteArray) = if (keysLost) null else TestSealer.open(sealed).also { onUnseal() } }
        val picked get() = documents.folder(folder.path) as DiskFolder
        var engine = open()
        /** The app was killed and starts again. */
        fun open(): BackupEngine {
            lateinit var it: BackupEngine
            val jobs = object : BackupJobs {
                override suspend fun backUpNow(target: BackupTarget, settings: BackupSettings) { it.runBackup(target, askedAt = time) }
                private var running: Job? = null
                override suspend fun restore() {
                    val job = scope.async { it.runRestore() }.also { running = it }
                    job.join()
                    (job.getCompletionExceptionOrNull() as? Died)?.let { throw it }
                }
                override suspend fun schedule(settings: BackupSettings, signedIn: Boolean, after: BackupTarget?, soon: Boolean) { this@Phone.signedIn += signedIn; scheduled += settings }
                override fun cancelRunning() { running?.cancel() }
            }
            val access = object : DriveAccess {
                override suspend fun token() = onToken().let { if (accountGone) throw BackupException(BackupProblem.SIGN_IN_NEEDED) else google.goodToken }
                override suspend fun forget(token: String) = Unit
            }
            val door = object : GoogleSignIn {
                override suspend fun authorize(email: String?) = SignInAnswer(google.goodToken, null)
                override fun openWindow(email: String?) = Unit
                override fun forAccount(email: String) = access
            }
            it = BackupEngine(
                store = parts.store, content = parts.content, settings = parts.settings, documents = documents, sealer = sealer, jobs = jobs, scope = scope,
                files = files, scratch = File(temp.root, "scratch"), google = if (usesDrive) door else null, driveFor = { DriveClient(it, google.url, pause = {}) },
                network = { net }, freeBytes = { free }, device = "Test phone", appVersion = "1", now = { time }, zone = { zone },
            )
            return it
        }
        suspend fun changeAccount(email: String) { google.email = email; accountGone = false; engine.finishSignIn("token-1"); engine.state.first { it.driveAccount == email } }
        /** Only the account, as for a restore on a new phone. */
        suspend fun signInOnly() { engine.finishSignIn("token-1"); engine.state.first { it.driveAccount != null } }
        /** Drive as the Backup page turns it on: the password, the account, the switch. */
        suspend fun signIn() {
            if (!engine.hasPassword) assertIs<PasswordResult.Saved>(engine.setPassword(PASSWORD, PASSWORD))
            signInOnly()
            settings.update { it.copy(backup = it.backup.copy(toDrive = true)) }
        }
        val settings get() = parts.settings
        val store get() = parts.store
    }

    private fun names() = folder.list()!!.sorted()

    @Test fun `a draft from before picture checks is packed again in both places`() = runBlocking {
        for (target in BackupTarget.entries) {
            val phone = Phone(target.name, BackupSettings(localFolder = folder.path, keepFiles = 1, includePictures = true))
            val local = target == BackupTarget.LOCAL_FILE
            if (!local) phone.signIn()
            phone.store.add(mms(1), picture(50_000))
            assertEquals(Outcome.DONE, phone.engine.runBackup(target))
            val good = if (local) names().single() else google.files.keys.single()
            time += 60_000
            phone.stoppedRun(target) { stop -> if (local) phone.picked.onOpenIn = stop else phone.onSeal = stop }
            phone.picked.onOpenIn = {}
            phone.onSeal = {}
            val draft = phone.privateFile(if (local) "local.json" else "upload.json")
            val old = Json.parseToJsonElement(draft.readText()) as kotlinx.serialization.json.JsonObject
            draft.writeText(kotlinx.serialization.json.JsonObject(old - "writer").toString())
            phone.engine = phone.open()
            phone.store.broken = true
            time += 60_000
            assertEquals(Outcome.DONE, phone.engine.runBackup(target))
            assertEquals(BackupError.INCOMPLETE, phone.engine.state.value.errors[target])
            assertTrue(if (local) good in names() else good in google.files)
        }
    }

    @Test fun `restore counts only whole pictures and warns about cut and missing ones`() = runBlocking {
        val phone = Phone("a")
        phone.store.add(mms(1), picture(50_000))
        phone.store.add(mms(2), picture(50_000))
        phone.store.pictures.remove(phone.store.pictures.keys.last())
        phone.store.broken = true
        phone.engine.backUp(BackupTarget.LOCAL_FILE)
        val new = Phone("new")
        val preview = assertNotNull(new.engine.prepareRestore(File(folder, names().single()).path))
        assertEquals(0, preview.pictures)
        assertFalse(preview.picturesLeftOut)
        assertEquals(2, preview.incompletePictures)
        new.store.isDefault = false
        new.engine.startRestore()
        new.engine = new.open()
        assertEquals(2, new.engine.openRestore.value?.incompletePictures)
        new.store.isDefault = true
        new.engine.startRestore()
        assertEquals(2, new.engine.lastResult.value?.incompletePictures)
    }

    @Test fun `Drive switched off while a local backup runs drops the queued upload`() = runBlocking {
        val phone = Phone("a")
        phone.signIn()
        phone.store.add(sms(1))
        val finishLocal = phone.busy()
        val queued = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE) }
        phone.settings.update { it.copy(backup = it.backup.copy(toDrive = false)) }
        finishLocal()
        assertEquals(Outcome.CANCELLED, queued.await())
        phone.engine.backUp(BackupTarget.GOOGLE_DRIVE)
        assertTrue(waitingCopy(phone).isEmpty())
        assertTrue(google.requests.none { "upload" in it })
        assertEquals(emptyList(), phone.engine.driveCopies())
    }

    @Test fun `local retention waits for a prepared or stopped restore`() = runBlocking {
        val phone = Phone("a", BackupSettings(localFolder = folder.path, keepFiles = 1))
        repeat(500) { phone.store.add(sms(it)) }
        suspend fun next() { time += 60_000; assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.LOCAL_FILE)) }
        next()
        val source = File(folder, names().single())
        phone.store.sms.clear()
        assertNotNull(phone.engine.prepareRestore(source.path))
        next()
        assertTrue(source.exists())
        phone.store.afterInsert = { if (phone.store.sms.size == 200) phone.engine.cancel() }
        phone.engine.startRestore()
        phone.engine = phone.open()
        assertEquals(200, phone.engine.openRestore.value?.added)
        next()
        assertTrue(source.exists())
        phone.engine.startRestore()
        assertEquals(500, phone.store.sms.size)
        next()
        assertEquals(1, names().size)
        assertFalse(source.exists())
        assertNotNull(phone.engine.prepareRestore(File(folder, names().single()).path))
        phone.engine.dropRestore()
        next()
        assertEquals(1, names().size)
    }

    @Test fun `a star alone can be restored without the look and settings`() = runBlocking {
        val old = Phone("old")
        val ref = MessageRef(MessageRef.Kind.SMS, old.store.add(sms(1)))
        old.parts.data.marks[ref] = MessageMarks(starred = true)
        old.engine.backUp(BackupTarget.LOCAL_FILE)
        val new = Phone("new")
        new.store.add(sms(1))
        val preview = assertNotNull(new.engine.prepareRestore(File(folder, names().single()).path))
        assertEquals(0, preview.new)
        assertTrue(preview.brings(withSettings = false))
        new.engine.startRestore(withSettings = false)
        assertTrue(new.parts.data.marks.getValue(ref).starred)
    }

    @Test fun `reminders corrections and chats can each come back without the look and settings`() = runBlocking {
        val old = Phone("old", BackupSettings(localFolder = folder.path, keepFiles = 1))
        val new = Phone("new")
        old.store.add(sms(1))
        new.store.add(sms(1))
        suspend fun bringsData(): Boolean {
            time += 60_000
            old.engine.backUp(BackupTarget.LOCAL_FILE)
            return assertNotNull(new.engine.prepareRestore(File(folder, names().single()).path)).brings(false)
        }
        assertFalse(bringsData())
        old.parts.data.reminders = listOf(LinkedReminder(Reminder(ReminderId("r"), ReminderKind.OWN, "Recharge", at = 5), source = null))
        assertTrue(bringsData())
        old.parts.data.reminders = emptyList()
        old.parts.data.corrections = listOf(SavedCorrection("c", "Bank", "Shop", Correction(Money(500), incoming = false, spendCategory = "food"), 7))
        assertTrue(bringsData())
        old.parts.data.corrections = emptyList()
        old.parts.data.chats = listOf(ChatState(ConversationId("chat"), listOf("9000001234"), category = CategoryId.PERSONAL, pinned = true))
        assertTrue(bringsData())
    }

    @Test fun `a cancelled file job cannot return as a successful export or import`() = runBlocking {
        val phone = Phone("a")
        phone.store.add(mms(1), picture(100))
        phone.store.onReadMms = { phone.engine.cancel() }
        val xml = File(temp.root, "a.xml")
        val csv = File(temp.root, "a.csv")
        kotlin.test.assertFailsWith<kotlinx.coroutines.CancellationException> { phone.engine.exportXml(xml.path) }
        kotlin.test.assertFailsWith<kotlinx.coroutines.CancellationException> { phone.engine.exportCsv(csv.path) }
        assertFalse(xml.exists())
        assertFalse(csv.exists())
        phone.store.onReadMms = {}
        repeat(500) { phone.store.add(sms(it)) }
        phone.engine.exportXml(xml.path)
        val new = Phone("new")
        new.store.afterInsert = { new.engine.cancel() }
        kotlin.test.assertFailsWith<kotlinx.coroutines.CancellationException> { new.engine.importFile(xml.path) }
        assertNull(new.engine.lastResult.value)
        assertNull(new.engine.state.value.jobError)
    }

    @Test fun `everything moves to a new phone`() = runBlocking {
        val old = Phone("old")
        val billRef = MessageRef(MessageRef.Kind.SMS, old.store.add(sms(1, "Bill Rs.500")))
        INDIAN.forEachIndexed { i, text -> old.store.add(sms(10 + i, text)) }
        old.store.add(mms(1), picture(50_000))
        val chat = ConversationId("chat-1")
        val reminder = Reminder(ReminderId("r"), ReminderKind.BILL, "बिजली bill", at = 5, amount = Money(50_000), repeat = Repeat.MONTHLY, alerts = listOf(ReminderAlert(1, 540)), edited = true)
        val tab = Category(CategoryId("own-school"), "School", colour = 1, iconKey = "education")
        val simRule = SortRule("s", CategoryId.PERSONAL, listOf(RuleCondition.OnSim(SimId(3))))
        val rule = SortRule("a", tab.id, listOf(RuleCondition.SenderContains("GVSCHL")))
        val correction = SavedCorrection("c", "HDFC", "Swiggy", Correction(Money(9_900), incoming = false, spendCategory = "food"), 7)
        old.parts.run {
            data.marks[billRef] = MessageMarks(starred = true)
            data.chats = listOf(ChatState(chat, listOf("+919000012345"), category = CategoryId.PERSONAL, pinned = true, archived = true))
            data.reminders = listOf(LinkedReminder(reminder, source = billRef))
            data.corrections = listOf(correction)
            categories.save(tab); categories.saveRule(rule); categories.saveRule(simRule)
            spam.save(BlockRule("b", BlockKind.WORD, "lottery"))
        }
        old.settings.update {
            it.copy(
                look = LookSettings(font = FontChoice.MONO),
                chats = mapOf(chat to ChatOverrides(look = ChatLook(bubble = BubbleShape.CLOUD), simId = SimId(3)), ConversationId("only-sim") to ChatOverrides(simId = SimId(3))),
                sims = SimSettings(replyWith = SimChoice(SimRule.FIXED, SimId(3))),
            )
        }
        old.engine.backUp(BackupTarget.LOCAL_FILE)
        assertNull(old.engine.state.value.error)
        assertEquals(listOf("sms-backup-20251224-181320-${phoneId(old)}.zip"), names())

        val new = Phone("new")
        repeat(20) { new.store.add(sms(500 + it)) } // so the message ids differ from the old phone
        val file = File(folder, names().single()).path
        val preview = assertNotNull(new.engine.prepareRestore(file))
        assertEquals(listOf(12, 12, 1, false, "Test phone"), listOf(preview.messages, preview.new, preview.pictures, preview.locked, preview.device))
        assertEquals(20, new.store.counts().total) // a preview writes nothing
        new.engine.startRestore()
        assertEquals(ImportResult(12, 0, 0, total = 12), new.engine.lastResult.value)

        val bill = MessageRef(MessageRef.Kind.SMS, new.store.sms.entries.single { it.value.body == "Bill Rs.500" }.key)
        assertTrue(new.parts.data.marks.getValue(bill).starred)
        assertEquals(LinkedReminder(reminder, source = bill), new.parts.data.reminders.single())
        assertEquals(listOf(correction), new.parts.data.corrections)
        assertEquals(old.parts.data.chats, new.parts.data.chats)
        assertEquals(listOf(tab), new.parts.categories.categories.value)
        // SIM numbers mean nothing on this phone.
        // The newest rule wins, so the order counts.
        assertEquals(listOf(simRule.copy(enabled = false), rule), new.parts.categories.rules.value)
        assertEquals("lottery", new.parts.spam.blockRules.value.single().value)
        val settings = new.settings.settings.value
        assertEquals(FontChoice.MONO, settings.look.font)
        assertEquals(mapOf(ConversationId("new-chat-1") to ChatOverrides(look = ChatLook(bubble = BubbleShape.CLOUD))), settings.chats)
        assertEquals(SimRule.SAME_SIM, settings.sims.replyWith.rule)
        assertNull(new.engine.openRestore.value)
    }

    private fun phoneId(phone: Phone) = Regex("\"phone\":\"([0-9a-f]{6})\"").find(File(phone.files, "state.json").readText())!!.groupValues[1]

    @Test fun `keeps the last copies and never touches other files`() = runBlocking {
        val phone = Phone("a", BackupSettings(localFolder = folder.path, keepFiles = 2))
        File(folder, "holiday.zip").writeText("x")
        File(folder, "sms-backup-20200101-000000-abcdef.zip").writeText("another phone")
        File(folder, "sms-backup-20200101-000000-${phoneId(phone)}.zip.unfinished").writeText("half")
        repeat(4) { phone.engine.backUp(BackupTarget.LOCAL_FILE); time += 60_000 }
        val own = names().filter { phoneId(phone) in it }
        assertEquals(2, own.size)
        assertTrue(own.all { it.endsWith(".zip") } && own.last().contains("181620"), own.toString())
        assertTrue(names().containsAll(listOf("holiday.zip", "sms-backup-20200101-000000-abcdef.zip")))
    }

    @Test fun `messages that are taken away on the way never cost the good copy`() = runBlocking {
        val phone = Phone("a", BackupSettings(localFolder = folder.path, includePictures = true, keepFiles = 1))
        phone.store.add(mms(1), picture(1_000))
        phone.engine.backUp(BackupTarget.LOCAL_FILE)
        val good = names()
        val bytes = File(folder, good.single()).readBytes()
        val madeAt = assertNotNull(phone.engine.state.value.lastLocalAt)
        time += 60_000
        phone.store.onReadMms = { phone.store.readable = false }
        phone.engine.backUp(BackupTarget.LOCAL_FILE)
        assertEquals(BackupError.NOT_DEFAULT_APP, phone.engine.state.value.errors[BackupTarget.LOCAL_FILE])
        assertEquals(good, names())
        assertTrue(bytes.contentEquals(File(folder, good.single()).readBytes()))
        assertEquals(madeAt, phone.engine.state.value.lastLocalAt)
    }

    @Test fun `says when the folder is gone and when the card is full, and keeps the old copy`() = runBlocking {
        val phone = Phone("a")
        phone.store.add(sms(1))
        phone.engine.backUp(BackupTarget.LOCAL_FILE)
        val good = names()
        (phone.documents.folder(folder.path) as DiskFolder).full = true
        time += 60_000
        phone.engine.backUp(BackupTarget.LOCAL_FILE)
        assertEquals(BackupError.NO_SPACE, phone.engine.state.value.error)
        assertEquals(good, names())

        folder.renameTo(File(temp.root, "moved"))
        phone.engine.backUp(BackupTarget.LOCAL_FILE)
        assertEquals(BackupError.FOLDER_LOST, phone.engine.state.value.error)
        assertEquals(BackupError.FOLDER_LOST, phone.open().state.value.error) // still shown after a restart
        File(temp.root, "moved").renameTo(folder)
        phone.engine.checkFolder()
        assertNull(phone.engine.state.value.error)
    }

    @Test fun `works in a folder that cannot rename`() = runBlocking {
        val phone = Phone("a")
        (phone.documents.folder(folder.path) as DiskFolder).renames = false
        phone.engine.backUp(BackupTarget.LOCAL_FILE)
        assertTrue(names().single().endsWith(".zip"))
    }

    @Test fun `with a password nothing is ever written open`() = runBlocking {
        val phone = Phone("a")
        phone.store.add(sms(1, "very private text"))
        assertEquals(PasswordResult.NotTheSame, phone.engine.setPassword("long password", "long passwort"))
        assertEquals(PasswordResult.TooShort, phone.engine.setPassword("short", "short"))
        assertFalse(phone.settings.settings.value.backup.encrypt)
        val key = assertIs<PasswordResult.Saved>(phone.engine.setPassword("long password", "long password")).recoveryKey

        phone.engine = phone.open() // the scheduled job runs later in a new process and asks nobody
        phone.engine.runBackup(BackupTarget.LOCAL_FILE)
        val file = File(folder, names().single())
        assertTrue(file.name.endsWith(".smsbackup"))
        assertFalse(phone.files.walk().filter { it.isFile }.any { "long password" in it.readText(Charsets.ISO_8859_1) })

        val new = Phone("b")
        assertNull(new.engine.prepareRestore(file.path))
        assertEquals(BackupProblem.PASSWORD_NEEDED, new.engine.problem.value)
        assertNull(new.engine.prepareRestore(file.path, "wrong password"))
        assertEquals(BackupProblem.WRONG_PASSWORD, new.engine.problem.value)
        assertEquals(1, new.engine.prepareRestore(file.path, key)?.new)
        new.engine.restore(file.path, "long password")
        assertEquals("very private text", new.store.sms.values.single().body)

        // The keys are lost, for example after a reset: no backup is better than an open one.
        File(phone.files, "keys.bin").delete()
        time += 60_000
        phone.engine.backUp(BackupTarget.LOCAL_FILE)
        assertEquals(BackupProblem.PASSWORD_NEEDED, phone.engine.problem.value)
        assertEquals(listOf(file.name), names())
    }

    @Test fun `a restore goes on after the app was killed`() = runBlocking {
        val old = Phone("old")
        repeat(1_000) { old.store.add(sms(it)) }
        old.engine.setPassword("long password", "long password")
        old.engine.backUp(BackupTarget.LOCAL_FILE)

        val new = Phone("new")
        new.engine.prepareRestore(File(folder, names().single()).path, "long password")
        new.store.dieAfter = 450
        runCatching { new.engine.startRestore() }.exceptionOrNull().let { assertIs<Died>(it) }
        new.store.dieAfter = Int.MAX_VALUE

        new.engine = new.open()
        assertEquals(400, new.engine.openRestore.value?.added)
        new.engine.startRestore() // no password is asked again
        assertEquals(1_000, new.store.sms.size)
        assertEquals(1_000, new.engine.lastResult.value!!.run { added + alreadyThere })
        assertNull(new.engine.openRestore.value)
    }

    @Test fun `the user stops a restore and goes on later`() = runBlocking {
        val old = Phone("old")
        repeat(1_000) { old.store.add(sms(it)) }
        old.store.add(mms(1), picture(5_000))
        old.engine.backUp(BackupTarget.LOCAL_FILE)
        val new = Phone("new")
        new.engine.prepareRestore(File(folder, names().single()).path)
        new.store.afterInsert = { if (new.store.sms.size == 600) new.engine.cancel() }
        new.engine.startRestore()
        assertEquals(ImportResult(600, 0, 0, total = 1_001), new.engine.openRestore.value)
        assertNull(new.engine.state.value.running)
        assertNull(new.engine.state.value.error)
        new.engine.startRestore()
        assertEquals(ImportResult(1_001, 0, 0, total = 1_001), new.engine.lastResult.value) // exact, nothing counted twice
        assertEquals(1_001, new.store.counts().total)
    }

    @Test fun `a restore that goes on keeps the choice about look and settings`() = runBlocking {
        val old = Phone("old")
        repeat(1_000) { old.store.add(sms(it)) }
        old.settings.update { it.copy(look = LookSettings(font = FontChoice.SERIF)) }
        old.engine.backUp(BackupTarget.LOCAL_FILE)
        val file = File(folder, names().single()).path
        for (withSettings in listOf(false, true)) for (diesAt in listOf(0, 450)) {
            val new = Phone("new $withSettings $diesAt")
            new.engine.prepareRestore(file)
            new.store.dieAfter = diesAt // 0 = before the first progress is saved
            assertIs<Died>(runCatching { new.engine.startRestore(withSettings) }.exceptionOrNull())
            new.store.dieAfter = Int.MAX_VALUE
            new.engine = new.open()
            new.engine.startRestore(!withSettings) // the page does not know the first choice any more
            assertEquals(1_000, new.store.sms.size)
            assertEquals(if (withSettings) FontChoice.SERIF else LookSettings().font, new.settings.settings.value.look.font, "$withSettings, $diesAt")
        }
    }

    @Test fun `until a restore has written something the choice about look and settings can change`() = runBlocking {
        val old = Phone("old")
        old.store.add(sms(1))
        old.settings.update { it.copy(look = LookSettings(font = FontChoice.SERIF)) }
        old.engine.backUp(BackupTarget.LOCAL_FILE)
        val new = Phone("new")
        new.engine.prepareRestore(File(folder, names().single()).path)
        new.store.isDefault = false
        new.engine.startRestore(withSettings = true)
        assertEquals(BackupProblem.NOT_DEFAULT_APP, new.engine.problem.value)
        new.store.isDefault = true
        new.engine.startRestore(withSettings = false)
        assertEquals(1, new.store.sms.size)
        assertEquals(LookSettings().font, new.settings.settings.value.look.font)
    }

    @Test fun `a file that changed after the preview is refused`() = runBlocking {
        val old = Phone("old")
        old.store.add(sms(1))
        old.engine.backUp(BackupTarget.LOCAL_FILE)
        val file = File(folder, names().single())
        val new = Phone("new")
        new.engine.prepareRestore(file.path)
        file.writeBytes(FakePhone().apply { store.add(sms(2)) }.write())
        new.engine.startRestore()
        assertEquals(BackupProblem.BAD_FILE, new.engine.problem.value)
        assertEquals(0, new.store.counts().total)
    }

    @Test fun `imports XML and refuses a cut-off file without writing`() = runBlocking {
        val source = FakePhone().apply { repeat(300) { store.add(sms(it)) }; store.add(mms(1), picture(5_000)) }
        val xml = ByteArrayOutputStream().also { XmlExport(source.store, pictures = true).write(it) }.toByteArray()
        val file = temp.newFile("sms-20261220.xml")
        val phone = Phone("a")
        file.writeBytes(xml.copyOf(xml.size - 20))
        assertEquals(ImportResult(0, 0, 0), phone.engine.importFile(file.path))
        assertEquals(BackupError.BAD_FILE, phone.engine.state.value.error)
        assertEquals(0, phone.store.counts().total)
        file.writeBytes(xml)
        assertEquals(ImportResult(301, 0, 0, total = 301), phone.engine.importFile(file.path))
        assertEquals(ImportResult(0, 301, 0, total = 301), phone.engine.importFile(file.path))
        assertNull(phone.engine.state.value.error)
        phone.store.isDefault = false
        phone.engine.importFile(file.path)
        assertEquals(BackupProblem.NOT_DEFAULT_APP, phone.engine.problem.value)
    }

    @Test fun `settings import waits before applying rules or locks without a screen lock`() = runBlocking {
        val old = Phone("old")
        val new = Phone("new")
        val file = File(temp.root, "settings.json").path
        old.parts.categories.saveRule(SortRule("a", CategoryId.OFFERS, listOf(RuleCondition.BodyContains("sale"))))
        old.settings.update { it.copy(lock = LockSettings(LockScope.WHOLE_APP)) }
        old.engine.exportSettings(file)
        assertEquals(SettingsImport.CONFIRM_LOCK, new.engine.importSettings(file, allowLock = false))
        assertNull(new.engine.state.value.jobError)
        assertEquals(LockScope.OFF, new.settings.settings.value.lock.scope)
        assertTrue(new.parts.categories.rules.value.isEmpty())
        assertEquals(SettingsImport.IMPORTED, new.engine.importSettings(file, allowLock = true))
        assertEquals(LockScope.WHOLE_APP, new.settings.settings.value.lock.scope)
        assertEquals(1, new.parts.categories.rules.value.size)
    }

    @Test fun `the settings file carries tabs and rules`() = runBlocking {
        val old = Phone("old")
        old.parts.categories.saveRule(SortRule("a", CategoryId.OFFERS, listOf(RuleCondition.BodyContains("sale"))))
        old.settings.update { it.copy(look = LookSettings(font = FontChoice.SERIF)) }
        val file = File(temp.root, "settings.json").path
        old.engine.exportSettings(file)
        val new = Phone("new")
        assertEquals(SettingsImport.IMPORTED, new.engine.importSettings(file, allowLock = false))
        assertEquals(FontChoice.SERIF, new.settings.settings.value.look.font)
        assertEquals(1, new.parts.categories.rules.value.size)
        File(file).writeText("{}")
        assertEquals(SettingsImport.FAILED, new.engine.importSettings(file, allowLock = false))
    }

    /** Look > Developer options wrote such files up to 0.3.2, as they are inside the app. */
    @Test fun `a settings file of the older kind opens, without the SIMs of the other phone`() = runBlocking {
        val sale = SortRule("a", CategoryId.OFFERS, listOf(RuleCondition.BodyContains("sale")))
        val onSim = SortRule("b", CategoryId.PERSONAL, listOf(RuleCondition.OnSim(SimId(3))))
        val there = AppSettings(
            look = LookSettings(font = FontChoice.SERIF), sims = SimSettings(newMessagesWith = SimChoice(SimRule.FIXED, SimId(3))),
            chats = mapOf(ConversationId("tel:+919000000001") to ChatOverrides(simId = SimId(3))), backup = BackupSettings(localFolder = "content://there", schedule = BackupSchedule.DAILY), phoneId = "there",
        )
        val file = File(temp.root, "settings.json")
        file.writeText(SettingsCodec.encode(there).dropLast(1) + ""","organiser":{"rules":[${Json.encodeToString(SortRule.serializer(), sale)},${Json.encodeToString(SortRule.serializer(), onSim)}]}}""")
        val new = Phone("new", BackupSettings())
        new.settings.update { it.copy(phoneId = "here", lock = LockSettings(LockScope.WHOLE_APP)) }
        val before = new.settings.settings.value
        assertEquals(SettingsImport.IMPORTED, new.engine.importSettings(file.path, allowLock = false))
        assertEquals(before.copy(look = there.look), new.settings.settings.value)
        assertEquals(setOf(sale, onSim.copy(enabled = false)), new.parts.categories.rules.value.toSet())
        // An export of an app with nothing changed holds only a version. Other JSON is no settings file.
        file.writeText("""{"version":1}""")
        assertEquals(SettingsImport.IMPORTED, new.engine.importSettings(file.path, allowLock = false))
        for (text in listOf("{}", "[1]", """{"version":1,"look":{}}""")) { file.writeText(text); assertEquals(SettingsImport.FAILED, new.engine.importSettings(file.path, allowLock = false), text) }
    }

    @Test fun `the settings file needs no message, also when a reminder came from one`() = runBlocking {
        val old = Phone("old")
        val bill = MessageRef(MessageRef.Kind.SMS, old.store.add(sms(1, "Bill Rs.500")))
        old.parts.data.reminders = listOf(LinkedReminder(Reminder(ReminderId("r"), ReminderKind.BILL, "Bill", at = 5), source = bill))
        old.settings.update { it.copy(look = LookSettings(font = FontChoice.SERIF)) }
        old.store.readable = false
        val file = File(temp.root, "settings.json").path
        old.engine.exportSettings(file)
        assertNull(old.engine.problem.value)
        val new = Phone("new")
        assertEquals(SettingsImport.IMPORTED, new.engine.importSettings(file, allowLock = false))
        assertEquals(FontChoice.SERIF, new.settings.settings.value.look.font)
    }

    /** A page may go on with a setting that is only in memory. The backup may not: it says that nothing was stored. */
    @Test fun `settings that find no room are never said to be stored`() = runBlocking {
        val old = Phone("old")
        old.settings.update { it.copy(look = LookSettings(font = FontChoice.SERIF)) }
        val file = File(temp.root, "settings.json").path
        old.engine.exportSettings(file)
        val phone = Phone("a")
        phone.settings.full = true
        assertEquals(SettingsImport.FAILED, phone.engine.importSettings(file, allowLock = false))
        assertEquals(BackupError.NO_SPACE, phone.engine.state.value.jobError)
        assertEquals(LookSettings(), phone.settings.settings.value.look)
        // The sign-in stores no setting, so it works here too. The switch that signing out turns off is one.
        val other = Phone("b")
        other.settings.full = true
        other.signInOnly()
        assertNull(other.engine.state.value.error)
        kotlin.test.assertFailsWith<java.io.IOException> { other.engine.setDriveAccount(null) }
        assertNull(other.engine.state.value.driveAccount) // signed out all the same
    }

    @Test fun `Drive backup, keep, and restore on a new phone`() = runBlocking {
        val old = Phone("old", BackupSettings(keepFiles = 1))
        old.store.add(sms(1))
        old.signIn()
        assertEquals("tester@example.com", old.engine.state.value.driveAccount)
        repeat(3) { old.engine.backUp(BackupTarget.GOOGLE_DRIVE); time += 60_000 }
        assertNull(old.engine.problem.value)
        assertEquals(1, google.files.size)
        assertEquals(setOf("state.json", "keys.bin"), old.files.list()!!.toSet()) // no copy of the messages stays behind

        val new = Phone("new", BackupSettings())
        new.engine.restore(null)
        assertEquals(BackupError.SIGN_IN_NEEDED, new.engine.state.value.error)
        new.signInOnly()
        assertFalse(new.settings.settings.value.backup.toDrive) // a restore switches no backup on
        new.engine.restore(null)
        assertEquals(BackupError.PASSWORD_NEEDED, new.engine.state.value.error)
        new.engine.restore(null, PASSWORD)
        assertEquals(1, new.store.sms.size)
        new.engine.setDriveAccount(null)
        assertNull(new.engine.state.value.driveAccount)
        assertFalse(new.settings.settings.value.backup.toDrive)
        assertEquals(1, google.files.size) // signing out deletes nothing
    }

    @Test fun `an upload that stopped goes on with the same file`() = runBlocking {
        val phone = Phone("a", BackupSettings(includePictures = true))
        phone.store.add(mms(1), kotlin.random.Random(1).nextBytes(9_000_000))
        phone.signIn()
        google.failAfterPieces = 1
        assertEquals(Outcome.TRY_LATER, phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE))
        google.failAfterPieces = Int.MAX_VALUE
        google.bytesReceived = 0
        phone.engine = phone.open()
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE))
        assertTrue(google.bytesReceived < 6_000_000, "${google.bytesReceived}")
    }

    @Test fun `Drive waits for Wi-Fi and says when it is not set up`() = runBlocking {
        val phone = Phone("a", BackupSettings())
        phone.signIn()
        net = Network.PAID
        phone.engine.backUp(BackupTarget.GOOGLE_DRIVE)
        assertEquals(BackupError.NO_NETWORK, phone.engine.state.value.error)
        phone.settings.update { it.copy(backup = it.backup.copy(wifiOnly = false)) }
        phone.engine.backUp(BackupTarget.GOOGLE_DRIVE)
        assertNull(phone.engine.state.value.error)

        val without = Phone("b", drive = false)
        assertFalse(without.engine.isDriveSetUp)
        without.engine.signInToDrive()
        assertEquals(BackupProblem.DRIVE_NOT_SET_UP, without.engine.problem.value)
    }

    /** The account and the switch of an earlier build with Google are there, and this build has no Google. */
    @Test fun `a build without Google shows and does nothing for Drive`() = runBlocking {
        val phone = Phone("a")
        phone.store.add(sms(1))
        phone.signIn()
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE))
        phone.accountGone = true
        phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE) // leaves an error
        assertNotNull(phone.engine.state.value.error)

        phone.usesDrive = false
        phone.signedIn.clear()
        phone.engine = phone.open().apply { start() }
        until { phone.signedIn.isNotEmpty() }
        assertEquals(Outcome.CANCELLED, phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE)) // a job that was planned before
        phone.engine.planNext(BackupTarget.GOOGLE_DRIVE, done = false)
        assertEquals(setOf(false), phone.signedIn.toSet()) // so its schedule ends
        phone.engine.state.value.run {
            assertNull(driveAccount); assertNull(lastDriveAt); assertNull(error)
            assertFalse(BackupTarget.GOOGLE_DRIVE in keptFiles)
        }
        assertNull(phone.engine.problem.value)
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.LOCAL_FILE))
        assertTrue(phone.settings.settings.value.backup.toDrive) // the choice stays

        phone.usesDrive = true
        phone.accountGone = false
        phone.engine = phone.open()
        assertNotNull(phone.engine.state.value.driveAccount)
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE))
    }

    /** A phone with an upload to the first account that stopped after the first of three pieces. */
    private suspend fun stoppedUpload() = Phone("a", BackupSettings(includePictures = true)).also { phone ->
        phone.store.add(mms(1), kotlin.random.Random(1).nextBytes(9_000_000))
        phone.signIn()
        google.failAfterPieces = 1
        assertEquals(Outcome.TRY_LATER, phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE))
        google.failAfterPieces = Int.MAX_VALUE
    }

    private fun waitingCopy(phone: Phone) = phone.files.list()!!.filter { it.startsWith("upload") }

    @Test fun `a waiting upload never goes into the old account after a change`() = runBlocking {
        val phone = stoppedUpload()
        phone.changeAccount("second@example.com")
        assertEquals(emptyList(), waitingCopy(phone))
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE))
        assertEquals(listOf("second@example.com"), google.files.keys.map { google.owners[it] })
    }

    @Test fun `the same account goes on with its upload after a new sign-in`() = runBlocking {
        val phone = stoppedUpload()
        google.bytesReceived = 0
        phone.engine.finishSignIn("token-1")
        phone.changeAccount("tester@example.com")
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE))
        assertTrue(google.bytesReceived < 6_000_000, "${google.bytesReceived}")
    }

    @Test fun `an upload that runs stops when the account changes`() = runBlocking {
        val phone = Phone("a", BackupSettings(includePictures = true))
        phone.store.add(mms(1), kotlin.random.Random(1).nextBytes(9_000_000))
        phone.signIn()
        google.onPiece = { if (it == 1) runBlocking { phone.changeAccount("second@example.com") } }
        phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE)
        assertEquals(emptyList(), google.files.keys.toList())
        assertNull(phone.engine.state.value.lastDriveAt)
        assertNull(phone.engine.problem.value)
        assertEquals(emptyList(), waitingCopy(phone))
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE))
        assertEquals(listOf("second@example.com"), google.files.keys.map { google.owners[it] })
    }

    @Test fun `an upload that runs stops at the sign-out`() = runBlocking {
        val phone = Phone("a", BackupSettings(includePictures = true))
        phone.store.add(mms(1), kotlin.random.Random(1).nextBytes(9_000_000))
        phone.signIn()
        google.onPiece = { if (it == 1) runBlocking { phone.engine.setDriveAccount(null) } }
        phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE)
        assertEquals(emptyList(), google.files.keys.toList())
        assertEquals(4L * 1024 * 1024, google.bytesReceived)
        assertEquals(emptyList(), waitingCopy(phone))
        assertNull(phone.engine.state.value.lastDriveAt)
        assertNull(phone.engine.problem.value)
    }

    @Test fun `a copy with the old password is not sent any more after a new one`() = runBlocking {
        val phone = Phone("a", BackupSettings(includePictures = true))
        phone.store.add(mms(1), kotlin.random.Random(1).nextBytes(9_000_000))
        phone.signIn()
        google.onPiece = { if (it == 1) runBlocking { phone.engine.setPassword("other password", "other password") } }
        phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE)
        assertEquals(emptyList(), google.files.keys.toList())
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE))
        assertEquals(1, messagesIn(google.files.values.single(), "other password"))
    }

    @Test fun `a removed account leaves no copy behind and says so`() = runBlocking {
        val phone = stoppedUpload()
        phone.accountGone = true
        phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE)
        assertEquals(BackupError.SIGN_IN_NEEDED, phone.engine.state.value.error)
        assertEquals(emptyList(), waitingCopy(phone))
        phone.changeAccount("second@example.com")
        assertNull(phone.engine.state.value.error)
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE))
        assertEquals(listOf("second@example.com"), google.files.keys.map { google.owners[it] })
    }

    @Test fun `a backup that waited has the date when it was made`() = runBlocking {
        val phone = stoppedUpload()
        val made = time
        time += 10 * 60 * 60 * 1000
        phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE)
        assertEquals(made, phone.engine.state.value.lastDriveAt)
    }

    @Test fun `an upload stops when Wi-Fi goes away and goes on when it is back`() = runBlocking {
        val phone = Phone("a", BackupSettings(includePictures = true))
        phone.store.add(mms(1), kotlin.random.Random(1).nextBytes(9_000_000))
        phone.signIn()
        google.onPiece = { if (it == 1) net = Network.PAID }
        assertEquals(Outcome.TRY_LATER, phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE))
        assertEquals(4L * 1024 * 1024, google.bytesReceived)
        net = Network.FREE
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE))
        assertTrue(google.bytesReceived < 10_000_000, "${google.bytesReceived}")
    }

    @Test fun `a download stops when Wi-Fi goes away`() = runBlocking {
        val phone = Phone("a", BackupSettings(includePictures = true))
        phone.store.add(mms(1), kotlin.random.Random(1).nextBytes(9_000_000))
        phone.signIn()
        phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE)
        google.onDownload = { net = Network.PAID }
        assertNull(phone.engine.prepareRestore(null))
        assertEquals(BackupProblem.NO_NETWORK, phone.engine.problem.value)
    }

    @Test fun `the copy just made stays when the clock or the time zone goes back`() = runBlocking {
        val phone = Phone("a", BackupSettings(localFolder = folder.path, keepFiles = 1))
        suspend fun backUpAndCount(n: Int): Int {
            phone.store.add(sms(n))
            phone.engine.backUp(BackupTarget.LOCAL_FILE)
            return readAll(File(folder, names().single()).readBytes()).first.sms.size
        }
        assertEquals(1, backUpAndCount(1))
        time += 210 * 60_000
        zone = ZoneId.of("Europe/London")
        assertEquals(2, backUpAndCount(2))
        time -= 24 * 60 * 60_000
        assertEquals(3, backUpAndCount(3))
    }

    @Test fun `a stop by the system is remembered, a stop by the user is not a problem`() = runBlocking {
        val phone = Phone("a")
        phone.store.add(mms(1), picture(100))
        val reading = kotlinx.coroutines.CompletableDeferred<Unit>()
        phone.store.onReadMms = { reading.complete(Unit); Thread.sleep(200) }
        val job = scope.async { phone.engine.runBackup(BackupTarget.LOCAL_FILE) }
        reading.await()
        job.cancel()
        job.join()
        assertEquals(BackupError.STOPPED, phone.engine.state.value.error)
        assertEquals(BackupError.STOPPED, phone.open().state.value.error)
        assertEquals(emptyList(), names())
        phone.store.onReadMms = {}
        phone.engine.backUp(BackupTarget.LOCAL_FILE)
        assertNull(phone.engine.problem.value)

        phone.store.onReadMms = { phone.engine.cancel() }
        phone.engine.runBackup(BackupTarget.LOCAL_FILE)
        assertNull(phone.engine.problem.value)
        assertEquals(1, names().size)
    }

    @Test fun `a backup during which the app was killed is remembered`() = runBlocking {
        val phone = Phone("a")
        phone.store.add(mms(1), picture(100))
        phone.store.onReadMms = { throw Died() }
        assertIs<Died>(runCatching { phone.engine.runBackup(BackupTarget.LOCAL_FILE) }.exceptionOrNull())
        assertEquals(BackupError.STOPPED, phone.open().state.value.error)
    }

    @Test fun `nothing half-written stays after a dropped restore or a failed import`() = runBlocking {
        val phone = Phone("a")
        phone.store.halfWritten = 7
        phone.engine.dropRestore()
        assertNull(phone.store.halfWritten)

        val source = FakePhone().apply { store.add(mms(1), picture(5_000)) }
        val file = temp.newFile("x.xml").also { file -> file.outputStream().use { XmlExport(source.store, pictures = true).write(it) } }
        phone.store.dieAfter = 1
        runCatching { phone.engine.importFile(file.path) }
        assertNull(phone.store.halfWritten)
    }

    @Test fun `the preview says that pictures were left out, and a later restore brings them`() = runBlocking {
        val old = Phone("old", BackupSettings(localFolder = folder.path, includePictures = false))
        old.store.add(mms(1), picture(5_000))
        old.engine.backUp(BackupTarget.LOCAL_FILE)
        time += 60_000
        old.settings.update { it.copy(backup = it.backup.copy(includePictures = true)) }
        old.engine.backUp(BackupTarget.LOCAL_FILE)
        val (without, with) = names().map { File(folder, it).path }

        val new = Phone("new")
        assertEquals(listOf(1, true, 0), new.engine.prepareRestore(without)?.run { listOf(this.new, picturesLeftOut, picturesToAdd) })
        new.engine.startRestore()
        assertEquals(listOf(0, false, 1), new.engine.prepareRestore(with)?.run { listOf(this.new, picturesLeftOut, picturesToAdd) })
        new.engine.startRestore()
        assertEquals(ImportResult(0, 1, 0, filled = 1, total = 1), new.engine.lastResult.value)
        assertEquals(1, new.store.counts().total)
        assertEquals(5_000, new.store.picturesOf(new.store.mms.keys.single()).single().size)
        assertTrue(BackupSettings().includePictures)
    }

    @Test fun `after a new installation the copies of all phones can be chosen and deleted`() = runBlocking {
        val before = Phone("before")
        before.store.add(sms(1))
        before.signIn()
        before.engine.backUp(BackupTarget.GOOGLE_DRIVE)
        val made = time
        time += 60_000
        val after = Phone("after")
        repeat(2) { after.store.add(sms(it + 5)) }
        after.signIn()
        after.engine.backUp(BackupTarget.GOOGLE_DRIVE)

        net = Network.PAID // a list is small
        val copies = assertNotNull(after.engine.driveCopies())
        assertEquals(listOf(time, made), copies.map { it.madeAt })
        assertEquals(listOf(true, false), copies.map { it.thisPhone })
        assertEquals(listOf(true, true), copies.map { it.locked })
        assertEquals(listOf("Test phone", "Test phone"), copies.map { it.device })
        assertEquals(copies.map { it.sizeBytes }, copies.map { google.files.getValue(it.id).size.toLong() })
        net = Network.FREE
        assertEquals(1, after.engine.prepareRestore(copies[1].uri, PASSWORD)?.messages)
        after.engine.startRestore()
        assertEquals(3, after.store.sms.size)

        assertTrue(after.engine.deleteDriveCopies(setOf(copies[1].id)))
        assertEquals(setOf(copies[0].id), google.files.keys)
        assertNull(after.engine.prepareRestore(copies[1].uri))
        assertEquals(BackupProblem.NO_BACKUP_FOUND, after.engine.problem.value)
        net = Network.NONE
        assertNull(after.engine.driveCopies())
        assertEquals(BackupProblem.NO_NETWORK, after.engine.problem.value)
    }

    // ---- Android stops the job, and the next run goes on ----

    /** Android stops the job at the moment that [arm] chooses, then the app starts again. */
    private suspend fun Phone.stoppedRun(target: BackupTarget, arm: (stop: () -> Unit) -> Unit) {
        val job = scope.async(start = kotlinx.coroutines.CoroutineStart.LAZY) { engine.runBackup(target) }
        arm { job.cancel() }
        job.join()
        assertTrue(job.isCancelled, "The run was not stopped")
        assertEquals(BackupError.STOPPED, engine.state.value.error)
        engine = open()
    }

    private suspend fun Phone.killedRun(target: BackupTarget) {
        assertIs<Died>(runCatching { engine.runBackup(target) }.exceptionOrNull())
        engine = open()
    }

    private fun Phone.countPacking(): () -> Int { var count = 0; store.onReadMms = { count++ }; return { count } }
    private suspend fun messagesIn(bytes: ByteArray, password: String = PASSWORD) =
        readAll(LockedFile.open(bytes.inputStream(), Unlock.Password(password)).input.readBytes()).first.let { it.sms.size + it.mms.size }

    @Test fun `an upload that Android stops in every run ends all the same`() = runBlocking {
        val phone = Phone("a")
        phone.store.add(mms(1), kotlin.random.Random(1).nextBytes(20_000_000))
        phone.signIn()
        val packed = phone.countPacking()
        val made = time
        repeat(4) {
            phone.stoppedRun(BackupTarget.GOOGLE_DRIVE) { stop -> google.onPiece = { stop() } }
            assertNull(phone.engine.state.value.lastDriveAt)
            assertEquals(0, google.files.size)
            time += 30 * 60 * 60_000 // no Wi-Fi for more than a day
            phone.store.add(sms(it))
        }
        google.onPiece = {}
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE))
        assertEquals(1, packed())
        assertEquals(made, phone.engine.state.value.lastDriveAt)
        val file = google.files.values.single()
        assertEquals(file.size.toLong(), google.bytesReceived) // no byte twice
        assertEquals(1, messagesIn(file)) // one point in time: what came later is not in it
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE))
        assertEquals(setOf(1, 5), google.files.values.map { messagesIn(it) }.toSet())
    }

    @Test fun `a local backup that was stopped in the check goes on with the check`() = runBlocking {
        val phone = Phone("a", BackupSettings(localFolder = folder.path, keepFiles = 1))
        phone.store.add(mms(1), picture(5_000))
        phone.engine.runBackup(BackupTarget.LOCAL_FILE)
        val good = names().single()
        phone.store.add(sms(1))
        time += 60_000
        val made = time
        val packed = phone.countPacking()
        phone.stoppedRun(BackupTarget.LOCAL_FILE) { stop -> phone.picked.onOpenIn = { stop() } }
        phone.picked.onOpenIn = {}
        assertTrue(good in names())
        assertEquals(listOf(good), names().filterNot { it.endsWith(".unfinished") })
        assertEquals(made - 60_000, phone.engine.state.value.lastLocalAt)

        time += 60_000
        phone.store.add(sms(2))
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.LOCAL_FILE))
        assertEquals(1, packed())
        assertEquals(made, phone.engine.state.value.lastLocalAt)
        assertEquals(2, messagesIn(File(folder, names().single()).readBytes()))
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.LOCAL_FILE))
        assertEquals(3, messagesIn(File(folder, names().single()).readBytes()))
    }

    @Test fun `a Drive backup that was stopped in the check goes on with the check`() = runBlocking {
        val phone = Phone("a")
        phone.store.add(mms(1), picture(5_000))
        phone.signIn()
        val packed = phone.countPacking()
        phone.stoppedRun(BackupTarget.GOOGLE_DRIVE) { stop -> phone.onSeal = stop } // the file is written, its key is put away
        phone.onSeal = {}
        assertEquals(0, google.files.size)
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE))
        assertEquals(1, packed())
        assertTrue(google.names.getValue(google.files.keys.single()).endsWith(".smsbackup"))
    }

    @Test fun `a backup that was stopped while it was written starts again and leaves nothing`() = runBlocking {
        for (target in BackupTarget.entries) {
            val phone = Phone("a$target")
            phone.store.add(mms(1), picture(5_000))
            phone.signIn()
            phone.stoppedRun(target) { stop -> phone.store.onReadMms = stop }
            phone.store.onReadMms = {}
            assertEquals(0, names().size + google.files.size)
            assertEquals(Outcome.DONE, phone.engine.runBackup(target))
            assertEquals(1, names().size + google.files.size)
            folder.listFiles()!!.forEach { it.delete() }
        }
    }

    @Test fun `the last good copy on Drive stays until the new one is complete`() = runBlocking {
        val phone = Phone("a", BackupSettings(keepFiles = 1))
        phone.signIn()
        phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE)
        val good = google.files.keys.single()
        phone.store.add(mms(1), kotlin.random.Random(1).nextBytes(9_000_000))
        time += 60_000
        phone.stoppedRun(BackupTarget.GOOGLE_DRIVE) { stop -> google.onPiece = { stop() } }
        google.onPiece = {}
        assertEquals(listOf(good), google.files.keys.toList())
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE))
        assertTrue(google.files.keys.single() != good)
    }

    @Test fun `after a restart of the phone a half file never counts as a backup`() = runBlocking {
        val phone = Phone("a")
        phone.picked.renames = false // so the file has its last name from the start
        phone.store.add(mms(1), picture(5_000))
        phone.store.onReadMms = { throw Died() }
        phone.killedRun(BackupTarget.LOCAL_FILE)
        phone.store.onReadMms = {}
        time += 60_000
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.LOCAL_FILE))
        assertEquals(1, messagesIn(File(folder, names().single()).readBytes()))
    }

    @Test fun `after a restart of the phone the check and the upload go on`() = runBlocking {
        val phone = Phone("a")
        phone.store.add(mms(1), kotlin.random.Random(1).nextBytes(9_000_000))
        phone.signIn()
        val packed = phone.countPacking()
        phone.picked.onOpenIn = { throw Died() }
        phone.killedRun(BackupTarget.LOCAL_FILE)
        phone.picked.onOpenIn = {}
        time += 60_000
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.LOCAL_FILE))
        assertEquals(1, names().size)
        assertEquals(1, packed())

        google.onPiece = { phone.onToken = { throw Died() } }
        phone.killedRun(BackupTarget.GOOGLE_DRIVE)
        google.onPiece = {}
        phone.onToken = {}
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE))
        assertEquals(2, packed())
        assertEquals(google.files.values.single().size.toLong(), google.bytesReceived)
    }

    @Test fun `a password that is set between two runs is on every copy`() = runBlocking {
        val phone = Phone("a")
        phone.store.add(mms(1), kotlin.random.Random(1).nextBytes(9_000_000))
        phone.stoppedRun(BackupTarget.LOCAL_FILE) { stop -> phone.picked.onOpenIn = { stop() } }
        phone.picked.onOpenIn = {}
        phone.signIn()
        assertEquals(emptyList(), names()) // the open file does not wait for the next night
        phone.stoppedRun(BackupTarget.GOOGLE_DRIVE) { stop -> google.onPiece = { stop() } }
        google.onPiece = {}
        phone.engine.setPassword("other password", "other password")
        assertEquals(emptyList(), waitingCopy(phone))
        BackupTarget.entries.forEach { assertEquals(Outcome.DONE, phone.engine.runBackup(it)) }
        assertEquals(1, messagesIn(File(folder, names().single()).readBytes(), "other password"))
        assertEquals(1, messagesIn(google.files.values.single(), "other password"))
    }

    @Test fun `another folder between two runs gets a whole new backup`() = runBlocking {
        val phone = Phone("a")
        phone.store.add(mms(1), picture(5_000))
        phone.stoppedRun(BackupTarget.LOCAL_FILE) { stop -> phone.picked.onOpenIn = { stop() } }
        phone.picked.onOpenIn = {}
        val other = temp.newFolder("other")
        phone.settings.update { it.copy(backup = it.backup.copy(localFolder = other.path)) }
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.LOCAL_FILE))
        assertEquals(emptyList(), names())
        assertEquals(1, other.list()!!.size)
    }

    @Test fun `pictures that were switched off between two runs are not sent`() = runBlocking {
        val phone = stoppedUpload()
        phone.settings.update { it.copy(backup = it.backup.copy(includePictures = false)) }
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE))
        assertTrue(google.files.values.single().size < 100_000)
    }

    @Test fun `a backup by hand also has the messages that came after the waiting copy`() = runBlocking {
        val phone = stoppedUpload()
        time += 60 * 60_000
        phone.store.add(sms(1))
        phone.engine.backUp(BackupTarget.GOOGLE_DRIVE)
        assertEquals(setOf(1, 2), google.files.values.map { messagesIn(it) }.toSet())
        assertEquals(time, phone.engine.state.value.lastDriveAt)
    }

    @Test fun `a waiting copy that was damaged on the phone is replaced`() = runBlocking {
        val phone = stoppedUpload()
        java.io.RandomAccessFile(File(phone.files, "upload.data"), "rw").use { it.seek(8_000_000); it.write(byteArrayOf(1, 2, 3)) }
        assertEquals(Outcome.FAILED, phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE))
        assertEquals(0, google.files.size)
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE))
        assertEquals(1, messagesIn(google.files.values.single()))
    }

    @Test fun `the screen hears how far a waiting backup is`() = runBlocking {
        val phone = stoppedUpload()
        val made = time
        assertEquals(listOf(WaitingBackup(BackupTarget.GOOGLE_DRIVE, made, 46)), phone.engine.state.value.waiting)
        assertEquals(listOf(WaitingBackup(BackupTarget.GOOGLE_DRIVE, made, 46)), phone.open().state.value.waiting)
        assertNull(phone.engine.state.value.lastDriveAt)
        phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE)
        assertEquals(emptyList(), phone.engine.state.value.waiting)
        assertEquals(made, phone.engine.state.value.lastDriveAt)

        time += 60_000
        google.failAfterPieces = 0
        phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE)
        assertEquals(listOf(0), phone.engine.state.value.waiting.map { it.percent })
        phone.engine.setDriveAccount(null)
        assertEquals(emptyList(), phone.engine.state.value.waiting)
    }

    @Test fun `a backup that gets no further is not tried for ever`() = runBlocking {
        val phone = stoppedUpload()
        assertTrue(phone.engine.movesOn(BackupTarget.GOOGLE_DRIVE))
        google.failAfterPieces = 0
        repeat(BackupWorker.TRIES) { phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE) }
        assertFalse(phone.engine.movesOn(BackupTarget.GOOGLE_DRIVE))
        google.failAfterPieces = Int.MAX_VALUE
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE)) // the next night
    }

    @Test fun `a waiting copy that is older than a week makes room for a new one`() = runBlocking {
        val phone = stoppedUpload()
        time += 8 * 24 * 60 * 60_000L
        assertEquals(emptyList(), phone.open().state.value.waiting)
        phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE)
        assertEquals(time, phone.engine.state.value.lastDriveAt)
    }

    @Test fun `a backup in the night waits until the settings were read`() = runBlocking {
        val phone = Phone("a", BackupSettings(localFolder = folder.path, schedule = BackupSchedule.DAILY))
        phone.store.add(sms(1))
        phone.signIn()
        for (target in BackupTarget.entries) {
            phone.settings.notReadYet()
            phone.engine = phone.open()
            assertEquals(Outcome.DONE, phone.engine.runBackup(target))
        }
        assertTrue(names().single().endsWith(".smsbackup"))
        assertTrue(google.names.getValue(google.files.keys.single()).endsWith(".smsbackup"))

        phone.settings.notReadYet()
        phone.scheduled.clear()
        phone.open().start()
        kotlinx.coroutines.withTimeout(5_000) { while (phone.scheduled.isEmpty()) kotlinx.coroutines.delay(5) }
        assertEquals(BackupSchedule.DAILY, phone.scheduled.first().schedule) // the defaults would end the schedule
    }

    // ---- After the review of 25 Dec: a full disk, files left behind, large files ----

    /** A folder of this name lets nothing be saved, as a full disk does. */
    private fun Phone.fullDisk(vararg names: String) = names.forEach { File(files, "$it.new/x").mkdirs() }
    private fun Phone.roomAgain() { files.listFiles()!!.filter { it.isDirectory }.forEach { it.deleteRecursively() } }
    private fun Phone.privateFile(name: String) = File(files, name)
    private suspend fun until(what: () -> Boolean) = kotlinx.coroutines.withTimeout(5_000) { while (!what()) kotlinx.coroutines.delay(5) }

    @Test fun `the app opens when nothing can be saved`() = runBlocking {
        val phone = Phone("a")
        phone.store.add(sms(1))
        phone.engine.backUp(BackupTarget.LOCAL_FILE)
        phone.fullDisk("state.json", "local.json")
        assertNotNull(phone.open().apply { start() }.state.value.lastLocalAt)
        File(phone.files, "state.json").delete()
        assertNull(phone.open().apply { start() }.state.value.lastLocalAt)
        // A file that cannot be read.
        File(phone.files, "restore.json").mkdirs()
        assertNull(phone.open().openRestore.value)
    }

    @Test fun `a disk that gets full in a backup is shown as full`() = runBlocking {
        val phone = Phone("a")
        phone.store.add(sms(1))
        phone.picked.full = true
        phone.picked.onOpenOut = { phone.fullDisk("state.json") }
        assertEquals(Outcome.FAILED, phone.engine.runBackup(BackupTarget.LOCAL_FILE))
        assertEquals(BackupError.NO_SPACE, phone.engine.state.value.error)
        assertNull(phone.engine.state.value.running)
        phone.roomAgain()
        phone.picked.full = false
        phone.picked.onOpenOut = {}
        phone.engine.backUp(BackupTarget.LOCAL_FILE)
        assertNull(phone.engine.state.value.error)
        assertEquals(1, names().size)
    }

    @Test fun `a restore that cannot be saved says so and does not crash`() = runBlocking {
        val old = Phone("old")
        old.store.add(sms(1))
        old.engine.backUp(BackupTarget.LOCAL_FILE)
        val new = Phone("new")
        new.engine.prepareRestore(File(folder, names().single()).path)
        new.fullDisk("restore.json")
        new.engine.startRestore()
        assertNotNull(new.engine.state.value.error)
        assertEquals(0, new.store.sms.size)
    }

    @Test fun `a sign-out holds after a restart, also when it cannot be saved`() = runBlocking {
        val phone = Phone("a")
        phone.signIn()
        phone.fullDisk("state.json")
        phone.engine.setDriveAccount(null)
        assertNull(phone.open().state.value.driveAccount)
    }

    @Test fun `a private file is closed when the disk is full at its end`() {
        val file = BackupEngine.SyncedFileOutputStream(temp.newFile()) { throw java.io.SyncFailedException("No space left") }
        assertTrue(runCatching { file.close() }.isFailure)
        assertTrue(runCatching { file.write(1) }.isFailure)
    }

    @Test fun `half a backup in a folder that went away never replaces a good one`() = runBlocking {
        val phone = Phone("a", BackupSettings(localFolder = folder.path, keepFiles = 2))
        phone.picked.renames = false
        phone.store.add(sms(1))
        phone.engine.runBackup(BackupTarget.LOCAL_FILE)
        val good = names().single()
        time += 60_000
        phone.picked.lostWhileWriting = true
        phone.engine.runBackup(BackupTarget.LOCAL_FILE)
        assertEquals(BackupError.FOLDER_LOST, phone.engine.state.value.error)
        assertEquals(2, names().size)
        phone.engine = phone.open()
        phone.picked.comeBack()
        time += 60_000
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.LOCAL_FILE))
        assertEquals(2, names().size)
        assertTrue(good in names())
        names().forEach { assertEquals(1, messagesIn(File(folder, it).readBytes())) }
    }

    @Test fun `a stopped backup never deletes the good one of the same second`() = runBlocking {
        for (renames in listOf(true, false)) {
            val dir = temp.newFolder("renames $renames")
            val phone = Phone("a $renames", BackupSettings(localFolder = dir.path, keepFiles = 5))
            (phone.documents.folder(dir.path) as DiskFolder).renames = renames
            phone.store.add(mms(1), picture(100))
            assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.LOCAL_FILE))
            phone.store.onReadMms = { phone.engine.cancel() }
            phone.engine.runBackup(BackupTarget.LOCAL_FILE)
            assertEquals(1, messagesIn(dir.listFiles()!!.single().readBytes()), "renames: $renames")
            phone.store.onReadMms = {}
            assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.LOCAL_FILE))
            assertEquals(2, dir.listFiles()!!.size, "renames: $renames")
        }
    }

    @Test fun `half a backup in the old folder is remembered while another folder is used`() = runBlocking {
        val phone = Phone("a", BackupSettings(localFolder = folder.path, keepFiles = 2))
        phone.picked.renames = false
        phone.engine.runBackup(BackupTarget.LOCAL_FILE)
        val good = names().single()
        time += 60_000
        phone.picked.lostWhileWriting = true
        phone.engine.runBackup(BackupTarget.LOCAL_FILE)
        val other = temp.newFolder("other")
        phone.settings.update { it.copy(backup = it.backup.copy(localFolder = other.path)) }
        time += 60_000
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.LOCAL_FILE))
        phone.engine = phone.open()
        phone.picked.comeBack()
        phone.settings.update { it.copy(backup = it.backup.copy(localFolder = folder.path)) }
        time += 60_000
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.LOCAL_FILE))
        assertEquals(2, names().size)
        assertTrue(good in names())
    }

    /** A backup with a password on Drive, and a new phone that is signed in. */
    private suspend fun lockedOnDrive(): Phone {
        val old = Phone("old")
        old.store.add(mms(1), kotlin.random.Random(1).nextBytes(3_000_000))
        old.signIn()
        old.engine.backUp(BackupTarget.GOOGLE_DRIVE)
        return Phone("new", BackupSettings()).also { it.signInOnly() }
    }

    @Test fun `a wrong password does not load the file again`() = runBlocking {
        val new = lockedOnDrive()
        var downloads = 0
        google.onDownload = { downloads++ }
        assertNull(new.engine.prepareRestore(null))
        assertNull(new.engine.prepareRestore(null, "wrong password"))
        assertEquals(BackupProblem.WRONG_PASSWORD, new.engine.problem.value)
        assertEquals(1, new.engine.prepareRestore(null, "long password")?.new)
        assertEquals(1, downloads)
        new.engine.startRestore()
        assertEquals(1, new.store.mms.size)
        assertFalse(new.privateFile("download.data").exists())
        // Another copy is another file.
        assertNull(new.engine.prepareRestore(null, "wrong password"))
        assertNotNull(new.engine.prepareRestore(new.engine.driveCopies()!!.single().uri, "long password"))
        assertEquals(3, downloads)
    }

    @Test fun `a download is deleted when the user leaves, signs out, or the app starts again`() = runBlocking {
        val new = lockedOnDrive()
        suspend fun wrong() { assertNull(new.engine.prepareRestore(null, "wrong password")); assertTrue(new.privateFile("download.data").exists()) }
        wrong()
        new.engine.dropRestore()
        assertFalse(new.privateFile("download.data").exists())
        wrong()
        new.engine = new.open().apply { start() }
        until { !new.privateFile("download.data").exists() }
        wrong()
        new.engine.setDriveAccount(null)
        assertFalse(new.privateFile("download.data").exists())
    }

    @Test fun `a restore that fails leaves no download, one that is open keeps it`() = runBlocking {
        val new = lockedOnDrive()
        google.onDownload = { new.free = 100_000 } // room for the file, but then not for its picture
        new.free = 100_000_000
        assertNull(new.engine.prepareRestore(null, "long password"))
        assertEquals(BackupError.NO_SPACE, new.engine.state.value.error)
        assertFalse(new.privateFile("download.data").exists())
        google.onDownload = {}
        new.free = Long.MAX_VALUE
        assertNotNull(new.engine.prepareRestore(null, "long password"))
        new.store.isDefault = false // so it is stopped before its first message
        new.engine.startRestore()
        new.store.isDefault = true
        new.engine = new.open().apply { start() }
        until { new.scheduled.isNotEmpty() }
        kotlinx.coroutines.delay(100)
        assertTrue(new.privateFile("download.data").exists())
        new.engine.startRestore()
        assertEquals(1, new.store.mms.size)
    }

    @Test fun `a waiting upload that nobody will finish is deleted`() = runBlocking {
        val changes = listOf<(BackupSettings) -> BackupSettings>({ it.copy(toDrive = false) }, { it.copy(includePictures = false) })
        for (change in changes) {
            val phone = stoppedUpload()
            phone.engine = phone.open().apply { start() }
            until { phone.scheduled.isNotEmpty() }
            kotlinx.coroutines.delay(100)
            assertEquals(2, waitingCopy(phone).size) // it can still go on
            phone.settings.update { it.copy(backup = change(it.backup)) }
            until { waitingCopy(phone).isEmpty() }
            until { phone.engine.state.value.waiting.isEmpty() }
            phone.files.deleteRecursively()
        }
        val phone = stoppedUpload()
        time += 8 * 24 * 60 * 60_000L
        phone.open().start()
        until { waitingCopy(phone).isEmpty() }
    }

    @Test fun `a copy for Drive that was being written when the app was killed is deleted at the next start`() = runBlocking {
        val phone = Phone("a")
        phone.signIn()
        phone.privateFile("upload.data").writeText("half")
        phone.open().start()
        until { waitingCopy(phone).isEmpty() }
    }

    @Test fun `a large backup is read once to look at it and once to restore it`() = runBlocking {
        val old = Phone("old")
        repeat(3) { old.store.add(mms(it), kotlin.random.Random(it).nextBytes(1_000_000)) }
        old.engine.backUp(BackupTarget.LOCAL_FILE)
        val file = File(folder, names().single())
        val new = Phone("new")
        assertEquals(3, new.engine.prepareRestore(file.path)?.new)
        assertTrue(new.documents.bytesRead < file.length() * 1.2, "${new.documents.bytesRead} of ${file.length()}")
        new.documents.bytesRead = 0
        new.engine.startRestore()
        assertEquals(3, new.store.mms.size)
        assertTrue(new.documents.bytesRead < file.length() * 1.2, "${new.documents.bytesRead} of ${file.length()}")
    }

    @Test fun `looking at a large backup shows how far it is`() = runBlocking {
        val old = Phone("old")
        repeat(3) { old.store.add(mms(it), kotlin.random.Random(it).nextBytes(1_000_000)) }
        old.engine.backUp(BackupTarget.LOCAL_FILE)
        val new = Phone("new")
        val seen = java.util.Collections.synchronizedSet(mutableSetOf<Int>())
        val watch = scope.async(Dispatchers.Unconfined) { new.engine.state.collect { state -> state.running?.let { seen += it.done } } }
        new.engine.prepareRestore(File(folder, names().single()).path)
        watch.cancel()
        assertTrue(seen.any { it in 1..99 }, "$seen")
    }

    @Test fun `one new message needs no room for the pictures that are there already`() = runBlocking {
        val old = Phone("old")
        old.store.add(mms(1), kotlin.random.Random(1).nextBytes(3_000_000))
        old.store.add(sms(1))
        old.engine.backUp(BackupTarget.LOCAL_FILE)
        val file = File(folder, names().single()).path
        val new = Phone("new")
        new.store.add(mms(1), kotlin.random.Random(1).nextBytes(3_000_000))
        new.free = 1_000_000
        assertEquals(1, new.engine.prepareRestore(file)?.new)
        val empty = Phone("empty").apply { free = 1_000_000 }
        assertNull(empty.engine.prepareRestore(file))
        assertEquals(BackupError.NO_SPACE, empty.engine.state.value.error)
    }

    @Test fun `saving a password clears only backup password warnings immediately and after restart`() = runBlocking {
        val phone = Phone("a", BackupSettings(localFolder = folder.path, encrypt = true, toDrive = true))
        phone.signInOnly()
        val local = BackupTarget.LOCAL_FILE
        val drive = BackupTarget.GOOGLE_DRIVE
        phone.engine.runBackup(local)
        phone.engine.runBackup(drive)
        val needed = mapOf(local to BackupError.PASSWORD_NEEDED, drive to BackupError.PASSWORD_NEEDED)
        assertEquals(needed, phone.engine.state.value.errors)
        assertEquals(PasswordResult.NotTheSame, phone.engine.setPassword(PASSWORD, "different"))
        assertEquals(needed, phone.engine.state.value.errors)
        assertIs<PasswordResult.Saved>(phone.engine.setPassword(PASSWORD, PASSWORD))
        assertTrue(phone.engine.state.value.errors.isEmpty())
        val reopened = phone.open().state.value.errors
        assertTrue(BackupError.PASSWORD_NEEDED !in reopened.values, "Errors after reopening: $reopened")

        val other = Phone("b", BackupSettings(localFolder = folder.path, encrypt = true, toDrive = true))
        other.signInOnly()
        net = Network.NONE
        other.engine.runBackup(drive)
        other.engine.runBackup(local)
        assertIs<PasswordResult.Saved>(other.engine.setPassword(PASSWORD, PASSWORD))
        assertEquals(mapOf(drive to BackupError.NO_NETWORK), other.engine.state.value.errors)
    }

    @Test fun `a new password never leaves half a key file`() = runBlocking {
        val phone = Phone("a")
        phone.engine.setPassword("long password", "long password")
        val keys = phone.privateFile("keys.bin")
        val before = keys.readBytes()
        // A second name for the same bytes: they change when the file is written over instead of replaced.
        val old = File(temp.root, "old-keys").also { java.nio.file.Files.createLink(it.toPath(), keys.toPath()) }
        phone.engine.setPassword("other password", "other password")
        assertFalse(before.contentEquals(keys.readBytes()))
        assertTrue(before.contentEquals(old.readBytes()))
    }

    @Test fun `half an MMS of a killed import goes away when Android emptied the cache`() = runBlocking {
        val source = FakePhone().apply { store.add(mms(1), picture(5_000)) }
        val file = temp.newFile("y.xml").also { file -> file.outputStream().use { XmlExport(source.store, pictures = true).write(it) } }
        val phone = Phone("a")
        // As the disk is in the middle of the import.
        val during = File(temp.root, "during")
        phone.store.onInsertMms = { if (!during.exists()) phone.files.copyRecursively(during) }
        assertEquals(1, phone.engine.importFile(file.path).added)
        phone.files.deleteRecursively()
        during.copyRecursively(phone.files)
        File(temp.root, "scratch").deleteRecursively()
        phone.store.halfWritten = 7
        phone.open().start()
        until { phone.store.halfWritten == null }
        until { phone.files.list()!!.toSet() == setOf("state.json") }
    }

    @Test fun `the folder and Drive each have their own error`() = runBlocking {
        val phone = Phone("a")
        phone.signIn()
        phone.picked.full = true
        phone.engine.backUp(BackupTarget.LOCAL_FILE)
        net = Network.NONE
        phone.engine.backUp(BackupTarget.GOOGLE_DRIVE)
        val both = mapOf(BackupTarget.LOCAL_FILE to BackupError.NO_SPACE, BackupTarget.GOOGLE_DRIVE to BackupError.NO_NETWORK)
        assertEquals(both, phone.engine.state.value.errors)
        assertEquals(both, phone.open().state.value.errors)
        net = Network.FREE
        phone.engine.backUp(BackupTarget.GOOGLE_DRIVE)
        assertEquals(mapOf(BackupTarget.LOCAL_FILE to BackupError.NO_SPACE), phone.engine.state.value.errors)
        phone.picked.full = false
        phone.engine.backUp(BackupTarget.LOCAL_FILE)
        assertEquals(emptyMap(), phone.engine.state.value.errors)
        assertEquals(emptyMap(), phone.open().state.value.errors)
    }

    @Test fun `a waiting backup whose folder is gone shows the error`() = runBlocking {
        val phone = Phone("a")
        phone.store.add(mms(1), kotlin.random.Random(1).nextBytes(9_000_000)) // large, so that the stop comes before its end
        phone.stoppedRun(BackupTarget.LOCAL_FILE) { stop -> phone.picked.onOpenIn = { stop() } }
        phone.picked.onOpenIn = {}
        assertEquals(1, phone.engine.state.value.waiting.size)
        val away = File(temp.root, "away")
        assertTrue(folder.renameTo(away))
        phone.engine.runBackup(BackupTarget.LOCAL_FILE)
        for (state in listOf(phone.engine.state.value, phone.open().state.value)) {
            assertEquals(BackupTarget.LOCAL_FILE, state.waiting.single().target)
            assertEquals(mapOf(BackupTarget.LOCAL_FILE to BackupError.FOLDER_LOST), state.errors)
        }
        assertTrue(away.renameTo(folder))
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.LOCAL_FILE))
        assertEquals(emptyMap(), phone.engine.state.value.errors)
        assertEquals(emptyList(), phone.engine.state.value.waiting)
    }

    @Test fun `a password on a full disk is not saved, and the old one still works`() = runBlocking {
        val phone = Phone("a")
        phone.store.add(sms(1))
        val full = listOf<(Boolean) -> Unit>({ if (it) phone.fullDisk("keys.bin") else phone.roomAgain() }, { phone.settings.full = it })
        full.forEach { set ->
            set(true)
            assertEquals(PasswordResult.NotSaved, phone.engine.setPassword("first password", "first password"))
            set(false)
            assertFalse(phone.engine.hasPassword)
            assertFalse(phone.settings.settings.value.backup.encrypt)
        }
        assertIs<PasswordResult.Saved>(phone.engine.setPassword("long password", "long password"))
        full.forEachIndexed { i, set ->
            set(true)
            assertEquals(PasswordResult.NotSaved, phone.engine.setPassword("other password", "other password"))
            set(false)
            time += 60_000
            assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.LOCAL_FILE))
            val new = Phone("new $i")
            val file = File(folder, names().last()).path
            assertNull(new.engine.prepareRestore(file, "other password"))
            assertEquals(1, new.engine.prepareRestore(file, "long password")?.new)
        }
    }

    @Test fun `a reminder of an older backup finds its message to several people`() = runBlocking {
        val old = Phone("old")
        val both = sms(1, "Dinner at 8", address = "+919000000001;+919000000002", type = 2)
        old.store.add(both)
        old.engine.backUp(BackupTarget.LOCAL_FILE)
        val file = File(folder, names().single())
        // Older files name such a message by its last person only.
        val reminder = Reminder(ReminderId("r"), ReminderKind.OWN, "Dinner", at = 5)
        val oldKey = com.dhananjaytech.messages.backup.store.MessageKey.of(both.copy(address = "+919000000002"))
        old.parts.data.reminders = listOf(LinkedReminder(reminder, source = MessageRef(MessageRef.Kind.SMS, 99)))
        old.store.sms[99] = both.copy(address = "+919000000002")
        val parts = old.parts.content.read(old.store)
        assertTrue("$oldKey" in parts.getValue("reminders"))
        old.store.sms.remove(99)
        file.outputStream().use {
            com.dhananjaytech.messages.backup.format.BackupWriter(it, com.dhananjaytech.messages.backup.format.BackupInfo("sms-backup", 1, 1), old.parts.content::marks).write(parts, old.store)
        }
        val new = Phone("new")
        new.engine.restore(file.path)
        assertEquals(new.store.sms.keys.single(), new.parts.data.reminders.single().source?.id)
    }

    // ---- Round 3: first folder, one schedule, test of a backup, what a file may not change ----

    @Test fun `without a chosen folder the first backup goes to the folder that needs no question`() = runBlocking {
        val phone = Phone("a", BackupSettings())
        phone.store.add(sms(1))
        phone.engine.backUp(BackupTarget.LOCAL_FILE)
        assertEquals(BackupError.FOLDER_LOST, phone.engine.state.value.error) // before Android 10 the user must choose
        assertNull(phone.engine.firstFolder)

        val first = temp.newFolder("Documents")
        phone.documents.first = first
        assertEquals("Documents/Messages", phone.engine.firstFolder)
        phone.engine.backUp(BackupTarget.LOCAL_FILE)
        assertNull(phone.engine.state.value.error)
        assertEquals(1, messagesIn(first.listFiles()!!.single().readBytes()))
        assertNull(phone.settings.settings.value.backup.localFolder) // nobody chose one
        phone.engine.planNext(BackupTarget.LOCAL_FILE, done = true)
        assertEquals(FIRST_FOLDER, phone.scheduled.last().localFolder) // so the schedule runs too

        time += 60_000
        phone.settings.update { it.copy(backup = it.backup.copy(localFolder = folder.path)) }
        phone.engine.backUp(BackupTarget.LOCAL_FILE)
        assertEquals(listOf(1, 1), listOf(first.list()!!.size, names().size)) // the chosen folder replaces it, and the old file stays
    }

    @Test fun `a first folder that is full or gone is said, and comes back`() = runBlocking {
        val phone = Phone("a", BackupSettings())
        val first = temp.newFolder("Documents").also { phone.documents.first = it }
        phone.store.add(sms(1))
        val disk = phone.documents.folder(FIRST_FOLDER) as DiskFolder
        disk.full = true
        phone.engine.backUp(BackupTarget.LOCAL_FILE)
        assertEquals(BackupError.NO_SPACE, phone.engine.state.value.error)
        assertEquals(0, first.list()!!.size)
        disk.full = false
        first.delete()
        phone.engine.checkFolder()
        assertEquals(mapOf(BackupTarget.LOCAL_FILE to BackupError.FOLDER_LOST), phone.engine.state.value.errors)
        first.mkdirs()
        phone.engine.checkFolder()
        assertEquals(emptyMap(), phone.engine.state.value.errors)
        phone.store.onReadMms = { throw Died() }
        phone.store.add(mms(1), picture(100))
        phone.killedRun(BackupTarget.LOCAL_FILE)
        assertEquals(BackupError.STOPPED, phone.engine.state.value.error)
        phone.store.onReadMms = {}
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.LOCAL_FILE))
        assertEquals(2, messagesIn(first.listFiles()!!.single().readBytes()))
    }

    @Test fun `signing in to Drive changes no setting`() = runBlocking {
        val phone = Phone("a", BackupSettings(schedule = BackupSchedule.MONTHLY))
        val before = phone.settings.settings.value
        phone.signInOnly()
        kotlinx.coroutines.delay(100)
        assertEquals(before, phone.settings.settings.value)
    }

    @Test fun `Drive never gets an open file`() = runBlocking {
        val phone = Phone("a", BackupSettings(toDrive = true))
        phone.store.add(sms(1, "Rs.500 debited from a/c XX1234"))
        phone.signInOnly()
        phone.engine.backUp(BackupTarget.GOOGLE_DRIVE)
        assertEquals(mapOf(BackupTarget.GOOGLE_DRIVE to BackupError.PASSWORD_NEEDED), phone.engine.state.value.errors)
        assertEquals(Outcome.FAILED, phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE)) // in the night
        assertEquals(emptyList(), waitingCopy(phone))
        assertTrue(google.requests.none { "upload" in it })

        assertIs<PasswordResult.Saved>(phone.engine.setPassword(PASSWORD, PASSWORD))
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE))
        assertEquals(emptyMap(), phone.engine.state.value.errors)
        val sent = google.files.values.single()
        assertEquals(1, messagesIn(sent))
        assertEquals(BackupProblem.PASSWORD_NEEDED, problemOf { LockedFile.open(sent.inputStream(), null) })
        assertFalse("PK" == String(sent.copyOf(2)) || "sms/" in String(sent, Charsets.ISO_8859_1))
        assertTrue(google.lastMetadata.contains(""".smsbackup","mimeType""""), google.lastMetadata) // not .smsbackup.gz

        phone.engine.removePassword() // then there is no backup to Drive any more, and what is there stays locked
        assertFalse(phone.settings.settings.value.backup.toDrive)
        assertEquals(Outcome.CANCELLED, phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE))
        assertEquals(1, google.files.size)
    }

    @Test fun `an open copy that is on Drive already can still be restored`() = runBlocking {
        val old = Phone("old")
        old.store.add(sms(1))
        old.engine.backUp(BackupTarget.LOCAL_FILE)
        google.files["open"] = File(folder, names().single()).readBytes()
        google.names["open"] = names().single()
        val new = Phone("new")
        new.signInOnly()
        val copy = new.engine.driveCopies()!!.single()
        assertFalse(copy.locked)
        assertEquals(1, new.engine.prepareRestore(copy.uri)?.new)
    }

    @Test fun `an upload that runs stops when Drive is switched off`() = runBlocking {
        val phone = Phone("a", BackupSettings(includePictures = true))
        phone.store.add(mms(1), kotlin.random.Random(1).nextBytes(9_000_000))
        phone.signIn()
        phone.engine.start()
        until { phone.scheduled.isNotEmpty() }
        google.onPiece = { if (it == 1) runBlocking { phone.settings.update { s -> s.copy(backup = s.backup.copy(toDrive = false)) }; kotlinx.coroutines.delay(500) } }
        assertEquals(Outcome.CANCELLED, phone.engine.runBackup(BackupTarget.GOOGLE_DRIVE))
        assertEquals(0, google.files.size)
        until { waitingCopy(phone).isEmpty() }
        assertNotNull(phone.engine.state.value.driveAccount) // the copies can still be restored and deleted
        assertNull(phone.engine.problem.value)
    }

    @Test fun `access that was taken away and a full Drive are said, and the good copy stays`() = runBlocking {
        val phone = Phone("a", BackupSettings(keepFiles = 1))
        phone.store.add(sms(1))
        phone.signIn()
        phone.engine.backUp(BackupTarget.GOOGLE_DRIVE)
        val good = google.files.keys.toList()
        time += 60_000
        google.refuse = "storageQuotaExceeded"
        phone.engine.backUp(BackupTarget.GOOGLE_DRIVE)
        assertEquals(BackupError.NO_SPACE, phone.engine.state.value.errors[BackupTarget.GOOGLE_DRIVE])
        google.refuse = null
        google.accepts = "none" // the user removed the app in the Google account
        phone.engine.backUp(BackupTarget.GOOGLE_DRIVE)
        assertEquals(BackupError.SIGN_IN_NEEDED, phone.engine.state.value.errors[BackupTarget.GOOGLE_DRIVE])
        assertNull(phone.engine.driveCopies())
        assertEquals(emptyList(), waitingCopy(phone))
        assertEquals(good, google.files.keys.toList())
        google.accepts = "token-1"
        phone.engine.finishSignIn("token-1")
        until { phone.engine.state.value.errors.isEmpty() }
        phone.engine.backUp(BackupTarget.GOOGLE_DRIVE)
        assertEquals(1, google.files.size)
        assertTrue(google.files.keys.toList() != good)
    }

    @Test fun `an export that failed has its own error beside the one of a backup`() = runBlocking {
        val phone = Phone("a")
        phone.store.add(sms(1))
        folder.renameTo(File(temp.root, "moved"))
        phone.engine.backUp(BackupTarget.LOCAL_FILE)
        assertEquals(listOf(BackupError.FOLDER_LOST, null), phone.engine.state.value.run { listOf(error, jobError) })
        phone.engine.exportXml(File(temp.root, "no such folder/a.xml").path)
        assertNotNull(phone.engine.state.value.jobError)
        phone.engine.exportXml(File(temp.root, "a.xml").path)
        assertEquals(listOf(BackupError.FOLDER_LOST, null), phone.engine.state.value.run { listOf(error, jobError) })
        phone.engine.importFile(temp.newFile("b.xml").also { it.writeText("no messages") }.path)
        assertEquals(BackupError.BAD_FILE, phone.engine.state.value.jobError)
        assertEquals(mapOf(BackupTarget.LOCAL_FILE to BackupError.FOLDER_LOST), phone.engine.state.value.errors)
    }

    @Test fun `a file changes neither the places, the schedule nor a lock of this phone`() = runBlocking {
        val old = Phone("old", BackupSettings(localFolder = folder.path, schedule = BackupSchedule.DAILY, toDrive = true, keepFiles = 9, reminderHidden = true))
        old.settings.update { it.copy(phoneId = "old", lock = LockSettings(LockScope.OFF)) }
        old.engine.backUp(BackupTarget.LOCAL_FILE)
        val settingsOnly = File(temp.root, "settings.json").path
        old.engine.exportSettings(settingsOnly)
        for (import in listOf(true, false)) {
            val new = Phone("new$import", BackupSettings(schedule = BackupSchedule.OFF))
            new.documents.first = temp.newFolder("Documents$import")
            new.settings.update { it.copy(phoneId = "here", lock = LockSettings(LockScope.WHOLE_APP, afterSeconds = 0)) }
            if (import) assertEquals(SettingsImport.IMPORTED, new.engine.importSettings(settingsOnly, allowLock = false)) else new.engine.restore(File(folder, names().single()).path)
            val now = new.settings.settings.value
            assertEquals("here", now.phoneId)
            assertEquals(LockSettings(LockScope.WHOLE_APP, afterSeconds = 0), now.lock)
            assertEquals(BackupSettings(schedule = BackupSchedule.OFF, keepFiles = 9), now.backup)
        }
    }

    /** Restores the settings of [there] on a phone with [here]. */
    private suspend fun joined(there: AppSettings, here: AppSettings): AppSettings {
        val old = Phone("old")
        old.settings.update { there }
        val file = File(temp.root, "joined.json").path
        old.engine.exportSettings(file)
        val new = Phone("new")
        new.settings.update { here }
        assertEquals(SettingsImport.IMPORTED, new.engine.importSettings(file, allowLock = true))
        return new.settings.settings.value
    }

    @Test fun `the locks of both phones are on after a restore, each with the stricter choice`() = runBlocking {
        val asha = ConversationId("tel:+919000000001")
        val ravi = ConversationId("tel:+919000000002")
        val chats = LockSettings(LockScope.CHOSEN_CHATS, setOf(asha), afterSeconds = 0, hideInRecents = true)
        val money = LockSettings(LockScope.MONEY, setOf(ravi), afterSeconds = 300)
        for ((there, here) in listOf(chats to money, money to chats)) {
            val lock = joined(AppSettings(lock = there), AppSettings(lock = here)).lock
            assertEquals(listOf(LockScope.MONEY, LockScope.CHOSEN_CHATS), lock.parts)
            assertEquals(setOf(asha, ravi), lock.chats)
            assertEquals(0, lock.afterSeconds)
            assertTrue(lock.hideInRecents)
        }
        // The time of a phone without a lock is nobody's choice.
        assertEquals(300, joined(AppSettings(), AppSettings(lock = money)).lock.afterSeconds)
        // The switch for recent apps works without a lock too.
        assertTrue(joined(AppSettings(lock = money), AppSettings(lock = LockSettings(hideInRecents = true))).lock.hideInRecents)
    }

    @Test fun `a text that is hidden on one phone stays hidden after a restore`() = runBlocking {
        val chat = ConversationId("tel:+919000000001")
        val hidden = AppSettings(
            notifications = NotificationSettings(lockScreen = LockScreenText.HIDE_ALL, preview = false), money = MoneySettings(hideAmounts = true),
            chats = mapOf(chat to ChatOverrides(hideText = true)),
        )
        val open = AppSettings(chats = mapOf(chat to ChatOverrides(look = ChatLook(bubble = BubbleShape.CLOUD), hideText = false)))
        for (now in listOf(joined(hidden, open), joined(open, hidden))) {
            assertEquals(LockScreenText.HIDE_ALL, now.notifications.lockScreen)
            assertFalse(now.notifications.preview)
            assertTrue(now.money.hideAmounts)
            assertEquals(true, now.chats.getValue(chat).hideText)
        }
    }

    @Test fun `a restored look of a chat keeps the SIM that was chosen for it here`() = runBlocking {
        val chat = ConversationId("tel:+919000000001")
        val look = ChatLook(bubble = BubbleShape.CLOUD)
        val now = joined(AppSettings(chats = mapOf(chat to ChatOverrides(look = look, simId = SimId(7)))), AppSettings(chats = mapOf(chat to ChatOverrides(simId = SimId(2)))))
        assertEquals(ChatOverrides(look = look, simId = SimId(2)), now.chats.getValue(chat))
    }

    @Test fun `a picture that cannot be read to its end does not count as saved`() = runBlocking {
        val phone = Phone("a")
        phone.store.add(mms(1), picture(200_000))
        phone.store.broken = true
        phone.engine.backUp(BackupTarget.LOCAL_FILE)
        // One damaged picture never stops every backup, and the user hears of it.
        assertEquals(1, names().size)
        assertEquals(mapOf(BackupTarget.LOCAL_FILE to BackupError.INCOMPLETE), phone.engine.state.value.errors)
        assertEquals(phone.engine.state.value.errors, phone.open().state.value.errors)
        assertEquals(listOf(1, 0), assertNotNull(phone.engine.testBackup()).run { listOf(messages, pictures) })
    }

    @Test fun `empty and absent picture streams keep the last complete backup`() = runBlocking {
        val phone = Phone("a", BackupSettings(localFolder = folder.path, keepFiles = 1, includePictures = true))
        val target = BackupTarget.LOCAL_FILE
        phone.store.add(mms(1), picture(100))
        assertEquals(Outcome.DONE, phone.engine.runBackup(target))
        val whole = names().single()
        val part = phone.store.pictures.keys.single()
        for (empty in listOf(true, false)) {
            // Android also returns null for a picture left half written by a restore.
            if (empty) phone.store.pictures[part] = byteArrayOf() else phone.store.pictures.remove(part)
            time += 60_000
            assertEquals(Outcome.DONE, phone.engine.runBackup(target))
            assertEquals(BackupError.INCOMPLETE, phone.engine.state.value.errors[target])
            assertTrue(whole in names())
            assertEquals(2, names().size)
        }
    }

    @Test fun `a crash after renaming an incomplete backup keeps the complete one after draft expiry`() = runBlocking {
        val phone = Phone("a", BackupSettings(localFolder = folder.path, keepFiles = 1))
        val target = BackupTarget.LOCAL_FILE
        phone.store.add(mms(1), picture(200_000))
        assertEquals(Outcome.DONE, phone.engine.runBackup(target))
        val whole = names().single()
        time += 60_000
        phone.store.broken = true
        phone.picked.afterRename = { throw Died() }
        phone.killedRun(target)
        phone.picked.afterRename = {}
        val interrupted = names().last()
        assertTrue(interrupted.endsWith(".zip") && interrupted != whole)
        time += 8 * 86_400_000L
        assertEquals(Outcome.DONE, phone.engine.runBackup(target))
        assertTrue(whole in names())
        assertFalse(interrupted in names())
        assertEquals(2, names().size)
    }

    @Test fun `a partial backup in another folder with the same name cannot displace a complete one`() = runBlocking {
        val phone = Phone("a", BackupSettings(localFolder = folder.path, keepFiles = 1))
        val target = BackupTarget.LOCAL_FILE
        phone.store.add(mms(1), picture(200_000))
        assertEquals(Outcome.DONE, phone.engine.runBackup(target))
        val whole = names().single()
        val other = temp.newFolder("other")
        phone.settings.update { it.copy(backup = it.backup.copy(localFolder = other.path)) }
        phone.store.broken = true
        assertEquals(Outcome.DONE, phone.engine.runBackup(target))
        assertEquals(whole, other.list()!!.single())
        phone.settings.update { it.copy(backup = it.backup.copy(localFolder = folder.path)) }
        time += 60_000
        assertEquals(Outcome.DONE, phone.engine.runBackup(target))
        assertTrue(whole in names())
    }

    @Test fun `an unknown file after an upgrade is not proof of a complete backup`() = runBlocking {
        val phone = Phone("a", BackupSettings(localFolder = folder.path, keepFiles = 1))
        val target = BackupTarget.LOCAL_FILE
        phone.store.add(mms(1), picture(200_000))
        val unknown = listOf("20251201", "20251202").map { "sms-backup-$it-030000-${phoneId(phone)}.zip" }
        unknown.forEach { File(folder, it).writeText("older version") }
        phone.store.broken = true
        repeat(2) {
            time += 60_000
            assertEquals(Outcome.DONE, phone.engine.runBackup(target))
            assertTrue(names().containsAll(unknown))
            assertEquals(3, names().size)
        }
        phone.store.broken = false
        time += 60_000
        assertEquals(Outcome.DONE, phone.engine.runBackup(target))
        assertEquals(1, names().size)
    }

    @Test fun `a backup that lacks a picture never costs the last complete one`() = runBlocking {
        for (target in BackupTarget.entries) for (opens in listOf(true, false)) {
            val phone = Phone("a $target $opens", BackupSettings(localFolder = folder.path, keepFiles = 1))
            if (target == BackupTarget.GOOGLE_DRIVE) phone.signIn()
            fun files() = if (target == BackupTarget.LOCAL_FILE) names().filter { phoneId(phone) in it } else google.files.keys.toList()
            suspend fun next() { time += 60_000; assertEquals(Outcome.DONE, phone.engine.runBackup(target)) }
            phone.store.add(mms(1), picture(200_000))
            google.files.clear()
            next()
            val whole = files().single()
            if (opens) phone.store.broken = true else phone.store.onOpenPart = { throw java.io.IOException("not now") }
            repeat(3) {
                next()
                assertEquals(BackupError.INCOMPLETE, phone.engine.state.value.errors[target])
                assertEquals(2, files().size, "the newest one, and the last complete one")
                assertTrue(whole in files(), "$target $opens $it")
            }
            phone.engine = phone.open() // it is still known after the app was closed
            next()
            assertTrue(whole in files())
            phone.store.broken = false
            phone.store.onOpenPart = {}
            next()
            assertNull(phone.engine.state.value.errors[target])
            assertEquals(1, files().size)
            assertFalse(whole in files())
        }
    }

    /** It was read a moment ago, so it is not left out without a word, and the backup before stays the newest one. */
    @Test fun `a picture that is good and then cannot be opened ends the backup`() = runBlocking {
        val phone = Phone("a", BackupSettings(localFolder = folder.path, keepFiles = 1))
        phone.store.add(mms(1), picture(200_000))
        phone.engine.backUp(BackupTarget.LOCAL_FILE)
        val good = names()
        time += 60_000
        var opened = 0
        phone.store.onOpenPart = { if (++opened == 2) throw java.io.IOException("not now") }
        phone.engine.backUp(BackupTarget.LOCAL_FILE)
        assertEquals(BackupError.OTHER, phone.engine.state.value.errors[BackupTarget.LOCAL_FILE])
        assertEquals(good, names())
        time += 60_000
        phone.engine.backUp(BackupTarget.LOCAL_FILE)
        assertNull(phone.engine.state.value.error)
        assertEquals(1, phone.engine.testBackup()!!.pictures)
    }

    @Test fun `says before a restore that the settings have a lock`() = runBlocking {
        val old = Phone("old")
        old.engine.backUp(BackupTarget.LOCAL_FILE)
        assertFalse(assertNotNull(Phone("new").engine.prepareRestore(File(folder, names().last()).path, null)).hasLock)
        time += 60_000
        old.settings.update { it.copy(lock = LockSettings(LockScope.MONEY)) }
        old.engine.backUp(BackupTarget.LOCAL_FILE)
        assertTrue(assertNotNull(Phone("new").engine.prepareRestore(File(folder, names().last()).path, null)).hasLock)
    }

    @Test fun `the lock of the file comes to a phone without one`() = runBlocking {
        val old = Phone("old")
        old.settings.update { it.copy(lock = LockSettings(LockScope.MONEY, afterSeconds = 60)) }
        old.engine.backUp(BackupTarget.LOCAL_FILE)
        val new = Phone("new")
        new.engine.restore(File(folder, names().single()).path)
        assertEquals(LockSettings(LockScope.MONEY, afterSeconds = 60), new.settings.settings.value.lock)
    }

    /** All that a test may not change. */
    private fun Phone.everything() = listOf(
        folder.listFiles()!!.map { Triple(it.name, it.lastModified(), it.readBytes().contentHashCode()) }.sortedBy { it.first },
        settings.settings.value, store.sms.toMap(), store.mms.toMap(), parts.data.marks.toMap(), google.files.mapValues { it.value.contentHashCode() },
        files.list()!!.toSet(), engine.state.value,
    )

    @Test fun `a test reads the newest backup back and changes nothing`() = runBlocking {
        val phone = Phone("a")
        assertNull(phone.engine.testBackup()) // there is no backup yet
        phone.store.add(sms(1))
        phone.store.add(mms(1), picture(200_000))
        phone.engine.backUp(BackupTarget.LOCAL_FILE)
        val first = time
        time += 60_000
        phone.store.add(sms(2))
        phone.engine.setPassword("long password", "long password")
        phone.engine.backUp(BackupTarget.LOCAL_FILE)
        val made = time
        time += 60_000
        phone.engine = phone.open() // the password was asked days ago
        val before = phone.everything()
        val check = BackupCheck(BackupTarget.LOCAL_FILE, checkedAt = time, madeAt = made, messages = 3, pictures = 1)
        assertTrue(made > first)
        assertEquals(check, phone.engine.testBackup())
        assertEquals(before, phone.everything())
        assertEquals(check, phone.engine.lastCheck.value)
        assertEquals(check, phone.open().lastCheck.value)
        assertNull(phone.engine.testing.value)
    }

    @Test fun `a test of the copy on Drive loads it and leaves nothing`() = runBlocking {
        val phone = Phone("a", BackupSettings())
        phone.store.add(mms(1), kotlin.random.Random(1).nextBytes(2_000_000))
        phone.signIn()
        phone.engine.backUp(BackupTarget.GOOGLE_DRIVE)
        val before = phone.everything()
        assertEquals(BackupCheck(BackupTarget.GOOGLE_DRIVE, time, time, 1, 1), phone.engine.testBackup())
        assertEquals(before, phone.everything())

        // These say nothing about the backup, so the good result stays.
        net = Network.PAID
        assertEquals(BackupError.NO_NETWORK, phone.engine.testBackup()!!.error)
        net = Network.FREE
        phone.free = 1_000
        assertEquals(BackupError.NO_SPACE, phone.engine.testBackup()!!.error)
        phone.free = Long.MAX_VALUE
        phone.keysLost = true
        assertEquals(BackupError.PASSWORD_NEEDED, phone.engine.testBackup()!!.error)
        phone.keysLost = false
        assertNull(phone.engine.lastCheck.value!!.error)
        assertEquals(before, phone.everything())

        val id = google.files.keys.single()
        google.files[id] = google.files.getValue(id).copyOf().also { it[1_000_000]++ }
        assertEquals(BackupError.BAD_FILE, phone.engine.testBackup()!!.error)
        assertEquals(BackupError.BAD_FILE, phone.engine.lastCheck.value!!.error)
        assertFalse(phone.privateFile("check.data").exists())
        phone.engine.deleteDriveCopies(setOf(id)) // by the user, so it is not lost
        assertNull(phone.engine.testBackup())
        assertNull(phone.engine.lastCheck.value)
    }

    @Test fun `a test finds a damaged, a cut and a lost file, and the next good backup ends the warning`() = runBlocking {
        val phone = Phone("a", BackupSettings(localFolder = folder.path, keepFiles = 1))
        phone.store.add(mms(1), kotlin.random.Random(1).nextBytes(300_000))
        phone.store.add(sms(1))
        val damage = listOf<(File) -> BackupError>(
            { file -> file.writeBytes(file.readBytes().also { it[it.size / 2]++ }); BackupError.BAD_FILE },
            { file -> file.writeBytes(file.readBytes().dropLast(20).toByteArray()); BackupError.BAD_FILE },
            { file -> file.appendBytes(ByteArray(3)); BackupError.BAD_FILE },
            // The list at the end of a zip: our restore does not need it, a zip program does.
            { file -> file.writeBytes(file.readBytes().also { it[it.size - 60]++ }); BackupError.BAD_FILE },
            { file -> file.delete(); BackupError.BAD_FILE },
            { _ -> folder.renameTo(File(temp.root, "moved")); BackupError.FOLDER_LOST },
        )
        for (locked in listOf(false, true)) {
            if (locked) phone.engine.setPassword("long password", "long password")
            damage.forEachIndexed { i, change ->
                phone.engine.backUp(BackupTarget.LOCAL_FILE)
                assertNull(phone.engine.state.value.error)
                assertNull(phone.engine.lastCheck.value?.error, "$i")
                val expected = change(File(folder, names().single()))
                assertEquals(expected, phone.engine.testBackup()!!.error, "$i")
                assertEquals(expected, phone.open().lastCheck.value!!.error, "$i")
                assertNull(phone.engine.state.value.error) // it is not the error of a backup
                File(temp.root, "moved").renameTo(folder)
                time += 60_000
            }
        }
    }

    @Test fun `a test never runs beside another job, and a job never waits for a test`() = runBlocking {
        val phone = Phone("a")
        phone.store.add(mms(1), kotlin.random.Random(1).nextBytes(9_000_000))
        phone.engine.backUp(BackupTarget.LOCAL_FILE)
        time += 60_000
        var asked = 0
        phone.picked.onOpenOut = { asked++; assertNull(runBlocking { phone.engine.testBackup() }) }
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.LOCAL_FILE))
        phone.picked.onOpenOut = {}
        assertEquals(1, asked)
        assertNull(phone.engine.lastCheck.value)

        time += 60_000
        lateinit var backup: kotlinx.coroutines.Deferred<Outcome>
        phone.picked.onOpenIn = {
            phone.picked.onOpenIn = {}
            assertNull(runBlocking { phone.engine.testBackup() }) // two tests: the first goes on
            backup = scope.async { phone.engine.runBackup(BackupTarget.LOCAL_FILE) }
            Thread.sleep(1_000)
        }
        assertNull(phone.engine.testBackup())
        assertEquals(Outcome.DONE, backup.await())
        assertNull(phone.engine.lastCheck.value)
        assertNull(phone.engine.testing.value)
        assertNull(phone.engine.testBackup()!!.error)
    }

    @Test fun `the user can stop a test, and a killed one leaves nothing`() = runBlocking {
        val phone = Phone("a")
        phone.store.add(mms(1), kotlin.random.Random(1).nextBytes(9_000_000))
        phone.signIn()
        BackupTarget.entries.forEach { phone.engine.backUp(it) }
        phone.picked.onOpenIn = { phone.engine.cancel() }
        assertNull(phone.engine.testBackup())
        assertNull(phone.engine.problem.value)
        phone.picked.onOpenIn = { throw Died() }
        assertIs<Died>(runCatching { phone.engine.readBack(null) }.exceptionOrNull())
        phone.picked.onOpenIn = {}
        phone.privateFile("check.data").writeText("half of a copy from Drive")
        phone.engine = phone.open().apply { start() }
        until { !phone.privateFile("check.data").exists() }
        assertNull(phone.engine.problem.value)
        assertNull(phone.engine.testBackup()!!.error)
        assertNull(phone.engine.testBackup(BackupTarget.GOOGLE_DRIVE)!!.error)
    }

    @Test fun `a test on a full disk still gives its result`() = runBlocking<Unit> {
        val phone = Phone("a")
        phone.store.add(sms(1))
        phone.engine.backUp(BackupTarget.LOCAL_FILE)
        phone.fullDisk("state.json")
        assertNull(phone.engine.testBackup()!!.error)
        assertNotNull(phone.engine.lastCheck.value)
    }

    // ---- After the review of 25 Dec, 22:35: state is read under the lock, and a full disk is never silent ----

    /** Another job holds the lock until the returned function is called. */
    private suspend fun Phone.busy(): suspend () -> Unit {
        val gate = java.util.concurrent.CountDownLatch(1)
        val started = java.util.concurrent.CountDownLatch(1)
        picked.onOpenOut = { started.countDown(); gate.await() }
        val job = scope.async { engine.runBackup(BackupTarget.LOCAL_FILE) }
        started.await()
        return { picked.onOpenOut = {}; gate.countDown(); assertEquals(Outcome.DONE, job.await()) }
    }

    private suspend fun oldBackup(): String {
        val old = Phone("old")
        old.store.add(sms(1))
        old.settings.update { it.copy(look = LookSettings(font = FontChoice.SERIF)) }
        old.engine.backUp(BackupTarget.LOCAL_FILE)
        time += 60_000
        return File(folder, names().single()).path
    }

    @Test fun `a restore that was dropped while it waited does not run`() = runBlocking {
        val new = Phone("new")
        new.engine.prepareRestore(oldBackup())
        val goOn = new.busy()
        val dropped = scope.async { new.engine.dropRestore() }
        kotlinx.coroutines.delay(200)
        val restored = scope.async { new.engine.startRestore() }
        kotlinx.coroutines.delay(200)
        goOn()
        dropped.await()
        restored.await()
        assertEquals(0, new.store.sms.size)
        assertFalse(new.privateFile("restore.json").exists())
        assertNull(new.engine.openRestore.value)
        assertNull(new.engine.problem.value)
    }

    @Test fun `a restore that waits follows the last choice about look and settings`() = runBlocking {
        val new = Phone("new")
        new.engine.prepareRestore(oldBackup())
        val goOn = new.busy()
        val first = scope.async { new.engine.startRestore(withSettings = true) }
        kotlinx.coroutines.delay(200)
        val second = scope.async { new.engine.startRestore(withSettings = false) }
        kotlinx.coroutines.delay(200)
        goOn()
        first.await()
        second.await()
        assertEquals(1, new.store.sms.size)
        assertEquals(LookSettings().font, new.settings.settings.value.look.font)
    }

    @Test fun `Android starts an old restore again, but not with a file that the user only looks at`() = runBlocking {
        val new = Phone("new")
        new.engine.prepareRestore(oldBackup())
        assertEquals(Outcome.DONE, new.engine.runRestore())
        assertEquals(0, new.store.sms.size)
        new.engine.startRestore()
        assertEquals(1, new.store.sms.size)
    }

    @Test fun `a restore that the user only looked at is no stopped one`() = runBlocking {
        val new = Phone("new")
        assertNotNull(new.engine.prepareRestore(oldBackup()))
        assertNull(new.engine.openRestore.value)
        new.engine = new.open() // Android ended the app while the question was on the screen
        assertNull(new.engine.openRestore.value)
        assertFalse(new.privateFile("restore.json").exists())
    }

    @Test fun `a restore that goes on keeps the choice also before its first message`() = runBlocking {
        val new = Phone("new")
        new.engine.prepareRestore(oldBackup())
        new.store.isDefault = false
        new.engine.startRestore(withSettings = false)
        assertNotNull(new.engine.openRestore.value)
        new.engine = new.open()
        assertNotNull(new.engine.openRestore.value)
        new.store.isDefault = true
        new.engine.startRestore()
        assertEquals(1, new.store.sms.size)
        assertEquals(LookSettings().font, new.settings.settings.value.look.font)
    }

    @Test fun `a restore that cannot start says why, also after the page has dropped it`() = runBlocking {
        val new = Phone("new")
        new.store.isDefault = false
        val file = oldBackup()
        new.engine.prepareRestore(file)
        new.engine.startRestore()
        assertEquals(BackupError.NOT_DEFAULT_APP, new.engine.state.value.jobError)
        new.engine.cancel()
        new.engine.dropRestore()
        assertEquals(BackupError.NOT_DEFAULT_APP, new.engine.state.value.jobError)
        new.store.isDefault = true
        new.engine.prepareRestore(file)
        assertNull(new.engine.state.value.jobError)
        // The note of what to restore is gone or cannot be read.
        new.privateFile("restore.json").writeText("{")
        new.engine.startRestore()
        assertEquals(BackupError.OTHER, new.engine.state.value.jobError)
        assertEquals(0, new.store.sms.size)
    }

    @Test fun `a test says something also when the settings cannot be read`() = runBlocking {
        val phone = Phone("a")
        phone.store.add(sms(1))
        phone.signIn()
        BackupTarget.entries.forEach { phone.engine.backUp(it) }
        phone.settings.full = true
        assertNull(phone.engine.testBackup(BackupTarget.LOCAL_FILE)!!.error) // needs no setting
        assertEquals(BackupError.NO_SPACE, phone.engine.testBackup(BackupTarget.GOOGLE_DRIVE)!!.error)
        assertNull(phone.engine.testing.value)
    }

    @Test fun `a start without settings is said, and the schedule follows as soon as they are there`() = runBlocking {
        val phone = Phone("a")
        phone.settings.full = true
        phone.engine.start()
        until { phone.engine.state.value.error == BackupError.NO_SPACE }
        assertTrue(phone.scheduled.isEmpty())
        phone.settings.full = false
        phone.settings.update { it.copy(backup = it.backup.copy(schedule = BackupSchedule.DAILY)) }
        until { phone.scheduled.any { it.schedule == BackupSchedule.DAILY } }
        until { phone.engine.state.value.error == null }
    }

    @Test fun `a new password never takes the note of a backup that has just started`() = runBlocking {
        val phone = Phone("a")
        phone.store.add(mms(1), picture(5_000))
        phone.stoppedRun(BackupTarget.LOCAL_FILE) { stop -> phone.picked.onOpenIn = { stop() } }
        phone.picked.onOpenIn = {}
        assertTrue(phone.privateFile("local.json").exists())
        time += 60_000
        lateinit var backup: kotlinx.coroutines.Deferred<Outcome>
        val saved = java.util.concurrent.CountDownLatch(1)
        var noted: Boolean? = null
        phone.picked.onOpenOut = { saved.await(); noted = phone.privateFile("local.json").exists() }
        phone.picked.onDelete = {
            phone.picked.onDelete = {}
            backup = scope.async { phone.engine.runBackup(BackupTarget.LOCAL_FILE) }
            Thread.sleep(500)
        }
        phone.engine.setPassword("long password", "long password")
        saved.countDown()
        assertEquals(Outcome.DONE, backup.await())
        assertEquals(true, noted)
        assertTrue(names().single().endsWith(".smsbackup"))
    }

    @Test fun `a backup with the old password is not finished after a new one`() = runBlocking<Unit> {
        val phone = Phone("a")
        phone.store.add(mms(1), picture(5_000))
        phone.engine.setPassword("old password", "old password")
        phone.onUnseal = { phone.onUnseal = {}; runBlocking { phone.engine.setPassword("new password", "new password") } }
        phone.stoppedRun(BackupTarget.LOCAL_FILE) { stop -> phone.picked.onOpenIn = { stop() } }
        phone.picked.onOpenIn = {}
        time += 60_000
        assertEquals(Outcome.DONE, phone.engine.runBackup(BackupTarget.LOCAL_FILE))
        assertNotNull(Phone("new").engine.prepareRestore(File(folder, names().single()).path, "new password"))
    }

    @Test fun `what is on the disk is what was said last`() = runBlocking {
        val phone = Phone("a")
        phone.store.add(sms(1))
        phone.engine.backUp(BackupTarget.LOCAL_FILE)
        repeat(300) { round ->
            val both = listOf(
                scope.async { phone.settings.update { it.copy(backup = it.backup.copy(localFolder = if (round % 2 == 0) "/gone" else folder.path)) }; phone.engine.checkFolder() },
                scope.async { phone.engine.finishSignIn("token-1"); phone.engine.setDriveAccount(null) },
                scope.async { phone.engine.testBackup() },
            )
            both.forEach { it.await() }
        }
        kotlinx.coroutines.delay(300)
        assertEquals(phone.engine.state.value.copy(waiting = emptyList()), phone.open().state.value.copy(waiting = emptyList()))
    }

    @Test fun `a change of a state file never brings back what was deleted meanwhile`() {
        val file = File(temp.root, "state")
        val state = StateFile(file, kotlinx.serialization.serializer<String>())
        state.write("old")
        lateinit var deleting: Thread
        state.update { deleting = kotlin.concurrent.thread { state.delete() }; Thread.sleep(200); "new" }
        deleting.join()
        assertFalse(file.exists())
        assertNull(state.update { "again" })
        assertFalse(file.exists())
    }

    @Test fun `the used space and the number of backups follow what is really there`() = runBlocking {
        val phone = Phone("a", BackupSettings(localFolder = folder.path, keepFiles = 2))
        assertNull(phone.engine.state.value.usedBytes)
        assertEquals(emptyMap(), phone.engine.state.value.keptFiles)
        phone.store.add(mms(1), picture(5_000))
        File(folder, "sms-backup-20200101-000000-abcdef.zip").writeText("another phone")
        suspend fun all() { BackupTarget.entries.forEach { phone.engine.backUp(it) }; time += 60_000 }
        fun local() = folder.listFiles()!!.filter { "abcdef" !in it.name }.map { it.length() }
        phone.signIn()
        repeat(3) { all() }
        fun check(drive: Int, onDisk: Int) {
            assertEquals(listOf(onDisk, drive), listOf(local().size, google.files.size))
            for (state in listOf(phone.engine.state.value, phone.open().state.value)) {
                assertEquals(mapOf(BackupTarget.LOCAL_FILE to onDisk, BackupTarget.GOOGLE_DRIVE to drive), state.keptFiles)
                assertEquals(local().sum() + google.files.values.sumOf { it.size.toLong() }, state.usedBytes)
            }
        }
        check(drive = 2, onDisk = 2)
        phone.engine.deleteDriveCopies(setOf(google.files.keys.first()))
        check(drive = 1, onDisk = 2)
        File(folder, names().last()).delete() // with another app
        phone.engine.checkFolder()
        check(drive = 1, onDisk = 1)
        phone.engine.setDriveAccount(null)
        assertEquals(mapOf(BackupTarget.LOCAL_FILE to 1), phone.engine.state.value.keptFiles)
        assertEquals(local().sum(), phone.engine.state.value.usedBytes)
    }
}
