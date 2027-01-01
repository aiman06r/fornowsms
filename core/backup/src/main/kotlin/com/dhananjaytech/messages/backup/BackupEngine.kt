package com.dhananjaytech.messages.backup

import com.dhananjaytech.messages.backup.appdata.AppContent
import com.dhananjaytech.messages.backup.crypto.BackupLock
import com.dhananjaytech.messages.backup.crypto.KeySealer
import com.dhananjaytech.messages.backup.crypto.LockedFile
import com.dhananjaytech.messages.backup.crypto.LockingOutputStream
import com.dhananjaytech.messages.backup.crypto.OpenedBackup
import com.dhananjaytech.messages.backup.crypto.RecoveryKey
import com.dhananjaytech.messages.backup.crypto.Unlock
import com.dhananjaytech.messages.backup.crypto.base64
import com.dhananjaytech.messages.backup.crypto.fromBase64
import com.dhananjaytech.messages.backup.crypto.randomBytes
import com.dhananjaytech.messages.backup.drive.DriveAccess
import com.dhananjaytech.messages.backup.drive.DriveClient
import com.dhananjaytech.messages.backup.drive.DriveFile
import com.dhananjaytech.messages.backup.drive.GoogleSignIn
import com.dhananjaytech.messages.backup.drive.SignInStep
import com.dhananjaytech.messages.backup.drive.UploadJob
import com.dhananjaytech.messages.backup.exchange.CsvExport
import com.dhananjaytech.messages.backup.exchange.SettingsFile
import com.dhananjaytech.messages.backup.exchange.XmlExport
import com.dhananjaytech.messages.backup.exchange.importFeed
import com.dhananjaytech.messages.backup.format.BackupInfo
import com.dhananjaytech.messages.backup.format.BackupReader
import com.dhananjaytech.messages.backup.format.BackupWriter
import com.dhananjaytech.messages.backup.format.CollectingVisitor
import com.dhananjaytech.messages.backup.format.FORMAT
import com.dhananjaytech.messages.backup.format.FORMAT_VERSION
import com.dhananjaytech.messages.backup.format.Manifest
import com.dhananjaytech.messages.backup.format.MessageFeed
import com.dhananjaytech.messages.backup.format.MessageVisitor
import com.dhananjaytech.messages.backup.format.hex
import com.dhananjaytech.messages.backup.format.jsonBytes
import com.dhananjaytech.messages.backup.format.readLimited
import com.dhananjaytech.messages.backup.local.BackupFiles
import com.dhananjaytech.messages.backup.local.BackupHistory
import com.dhananjaytech.messages.backup.local.BackupFolder
import com.dhananjaytech.messages.backup.restore.RestoreProgress
import com.dhananjaytech.messages.backup.restore.Restorer
import com.dhananjaytech.messages.backup.store.MessageStore
import com.dhananjaytech.messages.model.BackupCheck
import com.dhananjaytech.messages.model.BackupError
import com.dhananjaytech.messages.model.BackupProgress
import com.dhananjaytech.messages.model.BackupRepository
import com.dhananjaytech.messages.model.BackupState
import com.dhananjaytech.messages.model.BackupTarget
import com.dhananjaytech.messages.model.SettingsImport
import com.dhananjaytech.messages.model.DriveCopy
import com.dhananjaytech.messages.model.ImportResult
import com.dhananjaytech.messages.model.PasswordResult
import com.dhananjaytech.messages.model.RestorePreview
import com.dhananjaytech.messages.model.SettingsRepository
import com.dhananjaytech.messages.model.WaitingBackup
import com.dhananjaytech.messages.model.settings.BackupSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger

/** The `Application` implements this, so that a job started by Android finds the engine. Make it lazy. */
interface BackupHost { val backupEngine: BackupEngine }

/** Remembered between runs. No message content and no password. */
@Serializable
internal data class EngineMemory(
    val phone: String = randomBytes(3).hex(),
    val driveAccount: String? = null,
    val lastLocalAt: Long? = null,
    val lastDriveAt: Long? = null,
    val lastSizeBytes: Long? = null,
    val localProblem: BackupProblem? = null,
    val driveProblem: BackupProblem? = null,
    /** The backup that runs now. Still here at the next start = the app was killed meanwhile. */
    val unfinished: BackupTarget? = null,
    /** Name to folder of files that are only half a backup and could not be deleted. */
    val halfFiles: Map<String, String> = emptyMap(),
    val finished: Map<BackupTarget, Finished> = emptyMap(),
    val kept: Map<BackupTarget, KeptBackups> = emptyMap(),
    /** Separate histories even when two destinations use the same backup name. */
    val history: Map<String, BackupHistory> = emptyMap(),
    val check: SavedCheck? = null,
) {
    fun errors() = buildMap {
        localProblem?.let { put(BackupTarget.LOCAL_FILE, it.shown) }
        driveProblem?.let { put(BackupTarget.GOOGLE_DRIVE, it.shown) }
    }

    fun afterStart() = when (unfinished) {
        null -> this
        BackupTarget.LOCAL_FILE -> copy(localProblem = BackupProblem.STOPPED, unfinished = null)
        BackupTarget.GOOGLE_DRIVE -> copy(driveProblem = BackupProblem.STOPPED, unfinished = null)
    }
}

/** A restore that is ready to run or was stopped. */
@Serializable
internal data class RestoreJob(
    /** Null = the file that was downloaded from Drive. */
    val uri: String?,
    val fileKey: String?,
    val sha256: String,
    val total: Int,
    val withSettings: Boolean = true,
    /** The user has said "Restore". Until then the file was only looked at. */
    val asked: Boolean = false,
    /** Messages may be written already. From then on [withSettings] stays as it is. */
    val begun: Boolean = false,
    val progress: RestoreProgress = RestoreProgress(),
    /** Of the file when it was checked. Null = unknown, so it is checked again before the first message is written. */
    val stamp: FileStamp? = null,
    val incompletePictures: Int = 0,
)

/**
 * Backup, restore, import and export. One job at a time.
 * Everything here is also safe without a user: the scheduled jobs call [runBackup].
 */
class BackupEngine internal constructor(
    private val store: MessageStore,
    private val content: AppContent,
    private val settings: SettingsRepository,
    private val documents: Documents,
    private val sealer: KeySealer,
    private val jobs: BackupJobs,
    private val scope: CoroutineScope,
    /** Private folder that Android's own backup does not copy. */
    private val files: File,
    private val scratch: File,
    /** Null = this build has no Google Cloud client id. */
    private val google: GoogleSignIn?,
    private val driveFor: (DriveAccess) -> DriveClient = { DriveClient(it) },
    private val network: () -> Network,
    private val freeBytes: () -> Long,
    private val device: String,
    private val appVersion: String,
    private val now: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) : BackupRepository {
    private val memoryFile = StateFile(File(files, "state.json"), EngineMemory.serializer())
    private val restoreFile = StateFile(File(files, "restore.json"), RestoreJob.serializer())
    private val localDraft = StateFile(File(files, "local.json"), Draft.serializer())
    private val driveDraft = StateFile(File(files, "upload.json"), Draft.serializer())
    private val lockFile = File(files, "keys.bin")
    private val uploadData = File(files, "upload.data")
    private val downloadData = File(files, "download.data")
    /** A copy from Drive that is only tested. Not [downloadData], which a restore may need. */
    private val checkData = File(files, "check.data")
    private val importParts = File(scratch, "import")
    /** There while an import writes. Not in [scratch], which Android may empty at any time. */
    private val importMark = File(files, "import")

    // Nothing here may throw: the app cannot open without this engine, also when the disk is full.
    private val memory = MutableStateFlow(memoryFile.read().let { saved ->
        (saved ?: EngineMemory()).afterStart().also { if (it != saved) runCatching { memoryFile.write(it) } }
    })
    /** [memory] as this build may use it: without Google nobody is signed in. On the disk the account stays for a build with Google. */
    private val known get() = memory.value.let { if (google != null) it else it.withAccount(null) }
    /** Of a restore, an import or a sign-in. A failed backup is in [memory], so it is still shown tomorrow. */
    private var otherProblem: BackupProblem? = null
    private val _state = MutableStateFlow(known.toState(null, findWaiting()))
    override val state: StateFlow<BackupState> = _state.asStateFlow()

    /** More exact than [BackupState.error]. */
    val problem: StateFlow<BackupProblem?> get() = _problem.asStateFlow()
    private val _problem = MutableStateFlow(known.localProblem ?: known.driveProblem)

    /** Not null while a restore that the user has started runs, or after it was stopped: offer "Continue". */
    override val openRestore: StateFlow<ImportResult?> get() = _openRestore.asStateFlow()
    private val _openRestore = MutableStateFlow(restoreFile.read()?.let { job ->
        if (job.asked || job.begun) job.result()
        else { restoreFile.delete(); downloadData.delete(); null } // the app was closed while the user only looked at the file
    })

    /** The numbers of the last restore or import that reached its end. */
    override val lastResult: StateFlow<ImportResult?> get() = _lastResult.asStateFlow()
    private val _lastResult = MutableStateFlow<ImportResult?>(null)

    /** False = this build has no Google Cloud client id: show "Not set up" and no sign-in. */
    override val isDriveSetUp: Boolean get() = google != null
    override val hasPassword: Boolean get() = lockFile.exists()

    private val _lastCheck = MutableStateFlow(known.check?.toModel())
    override val lastCheck: StateFlow<BackupCheck?> = _lastCheck.asStateFlow()
    private val _testing = MutableStateFlow<Int?>(null)
    /** A test is not [BackupState.running], because it holds up no other job. */
    override val testing: StateFlow<Int?> = _testing.asStateFlow()

    override val firstFolder: String? get() = documents.firstFolder

    private val oneAtATime = Mutex()
    /** Jobs that have [oneAtATime] or wait for it. */
    private val wanted = AtomicInteger()
    @Volatile private var test: Job? = null
    private val inApp = SupervisorJob(scope.coroutineContext.job)
    @Volatile private var running: Running? = null
    /** False = the settings may still be the defaults. */
    @Volatile private var settingsKnown = false
    /** The download of a restore whose password is still missing, so that the next try does not load it again. */
    @Volatile private var kept: Download? = null

    /** [asked] null = the newest copy. */
    private data class Download(val asked: String?, val account: String?)

    private class Running(private val job: Job, val about: About, val account: String?) {
        @Volatile var byUser = false
            private set
        fun stop() { byUser = true; job.cancel() }
    }

    /** Call once from `Application`, after the first unlock of the phone. Keeps the schedule equal to the settings. */
    fun start() {
        scope.launch(Dispatchers.IO) { if (importMark.exists() || importParts.exists()) alone { cleanAfterImport() } } // killed in an import
        scope.launch {
            followSettings()
            combine(settings.settings.map { it.backup }, memory.map { known.driveAccount != null }) { backup, signedIn -> backup to signedIn }
                .distinctUntilChanged()
                .collect { (backup, signedIn) ->
                    if (!backup.toDrive) running?.takeIf { it.about == About.DRIVE }?.stop()
                    try {
                        backup.localFolder?.let(documents::keepGrant)
                        jobs.schedule(backup.withPlace(), signedIn)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) { // WorkManager has a database, and the disk can be full
                        report(e.toProblem())
                    }
                    withContext(Dispatchers.IO) { removeLeftoversWhenIdle() }
                    showWaiting() // a draft without pictures is of no use after they were switched on
                }
        }
    }

    /**
     * Waits until the settings were read: the defaults have no schedule, so they would end the one that is planned, and a
     * job that runs now. When they cannot be read the user hears it. The next try is at their next change, and also after a
     * pause: a damaged file is repaired without a change that can be seen here.
     */
    private suspend fun followSettings() {
        var told: BackupProblem? = null
        while (true) {
            val before = settings.settings.value
            try {
                settingsRead()
                if (told != null && otherProblem == told) report(null)
                return
            } catch (e: IOException) {
                told = e.toProblem().also(::report)
                withTimeoutOrNull(READ_AGAIN) { settings.settings.first { it != before } }
            }
        }
    }

    /**
     * Android starts the app for a backup in the night. Until the settings were read they show the defaults: no folder
     * and no password. [SettingsRepository.save] starts from what is stored, fails when that cannot be read, and changes nothing here.
     */
    private suspend fun settingsRead() { settings.save { it }; settingsKnown = true }

    /** The folder that the user chose, else the one that needs no question. Null = the user must choose one. */
    private fun BackupSettings.withPlace() = if (localFolder == null && documents.firstFolder != null) copy(localFolder = FIRST_FOLDER) else this
    private fun choice() = settings.settings.value.backup.withPlace()

    /** Every job except the test. It never waits for a test: that one ends at once and is made again later. */
    private suspend fun <T> alone(work: suspend () -> T): T {
        wanted.incrementAndGet()
        return try {
            test?.cancel()
            oneAtATime.withLock { work() }
        } finally {
            wanted.decrementAndGet()
        }
    }

    /** A copy of the messages that nobody will use any more can take gigabytes. Only while no job runs. */
    private fun removeLeftovers() {
        checkData.delete()
        if (kept == null && restoreFile.read() == null) downloadData.delete()
        if (!settingsKnown) return
        runCatching {
            if (uploadData.exists() && usable(BackupTarget.GOOGLE_DRIVE) == null) forgetUpload()
            if (localDraft.read() != null && usable(BackupTarget.LOCAL_FILE) == null) dropLocalDraft()
        }
    }

    /** A job that runs does it at its end. */
    private fun removeLeftoversWhenIdle() { if (oneAtATime.tryLock()) try { removeLeftovers() } finally { oneAtATime.unlock() } }

    // ---- Password ----

    /** Turns encryption on. The password itself is not kept. */
    override suspend fun setPassword(password: String, again: String): PasswordResult = withContext(Dispatchers.Default) {
        when {
            password != again -> PasswordResult.NotTheSame
            password.length < MIN_PASSWORD -> PasswordResult.TooShort
            else -> {
                val recovery = RecoveryKey.create()
                val lock = BackupLock.create(password, recovery)
                try {
                    withContext(NonCancellable) { saveLock(lock) }
                    PasswordResult.Saved(recovery.text)
                } catch (_: Exception) { // also Android's key store needs room
                    PasswordResult.NotSaved
                }
            }
        }
    }

    /** Later backups are open again, and there are none to Drive, which gets only locked files. Old files keep their password. */
    override suspend fun removePassword() = withContext(Dispatchers.IO) {
        settings.save { it.copy(backup = it.backup.copy(encrypt = false, toDrive = false)) }
        lockFile.delete()
        dropWaiting()
    }

    private suspend fun saveLock(lock: BackupLock) {
        lockFile.replaceWith(sealer.seal(keysJson.encodeToString(BackupLock.serializer(), lock).toByteArray())) {
            // Before the old password goes: this can fail too.
            settings.save { it.copy(backup = it.backup.copy(encrypt = true)) }
        }
        dropWaiting() // those copies may have no password
        remember { saved ->
            saved.copy(
                localProblem = saved.localProblem?.takeUnless { it == BackupProblem.PASSWORD_NEEDED },
                driveProblem = saved.driveProblem?.takeUnless { it == BackupProblem.PASSWORD_NEEDED },
            )
        }
    }

    /** Drive never gets an open file, whatever the settings say. */
    private fun lockForDrive(): BackupLock = lockIfWanted() ?: throw BackupException(BackupProblem.PASSWORD_NEEDED)

    /** Null = encryption is off. Never falls back to an open file when it is on. */
    private fun lockIfWanted(): BackupLock? {
        if (!settings.settings.value.backup.encrypt) return null
        val opened = if (lockFile.exists()) sealer.open(lockFile.readBytes()) else null
        return opened?.let { keysJson.decodeFromString(BackupLock.serializer(), String(it)) }
            ?: throw BackupException(BackupProblem.PASSWORD_NEEDED)
    }

    // ---- Backup ----

    override suspend fun backUp(target: BackupTarget) {
        try {
            // The job itself would wait for the network in silence.
            if (target == BackupTarget.GOOGLE_DRIVE) {
                if (!choice().toDrive) return
                readyDrive()
                lockForDrive()
            }
            jobs.backUpNow(target, settings.settings.value.backup)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            report(e.toProblem(), target.about)
        }
    }

    private val BackupTarget.about get() = if (this == BackupTarget.LOCAL_FILE) About.LOCAL else About.DRIVE

    /** A backup has ended. [done] false = it tries again, or goes on, in the next night, also when it is a weekly one. */
    internal suspend fun planNext(target: BackupTarget, done: Boolean) = orSay(target, Unit) {
        settingsRead()
        jobs.schedule(choice(), known.driveAccount != null, after = target, soon = !done)
    }

    /** True while each run gets a waiting backup further. Then the limit for useless tries does not count. */
    internal suspend fun movesOn(target: BackupTarget): Boolean = orSay(target, false) {
        settingsRead()
        usable(target)?.let { it.stalled < BackupWorker.TRIES } ?: false
    }

    /** For what the job does outside [run]. An error there would end the job without a word. */
    private suspend fun <T> orSay(target: BackupTarget, otherwise: T, work: suspend () -> T): T = try {
        work()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        report(e.toProblem(), target.about)
        otherwise
    }

    /**
     * Goes on with a waiting backup, or makes a new one. [askedAt] = when the user wanted it: a waiting backup that is
     * older is finished first, because it is nearly there, and then a new one is made.
     * [whyStopped] is asked when the job is stopped from outside. Null = on purpose, so it is not a problem.
     * A build without Google ends a job for Drive that an earlier build planned, without a word.
     */
    internal suspend fun runBackup(target: BackupTarget, askedAt: Long = 0, whyStopped: () -> BackupProblem? = { BackupProblem.STOPPED }): Outcome = if (target == BackupTarget.GOOGLE_DRIVE && google == null) Outcome.CANCELLED else run(target, restoring = false, target.about, whyStopped) {
        suspend fun once() = if (target == BackupTarget.LOCAL_FILE) backUpToFolder() else backUpToDrive()
        if (once() < askedAt) once()
    }

    private fun draft(target: BackupTarget) = if (target == BackupTarget.LOCAL_FILE) localDraft else driveDraft

    /** The waiting backup, when it can still become the backup that the settings ask for. */
    private fun usable(target: BackupTarget): Draft? {
        val choice = choice()
        val place = if (target == BackupTarget.LOCAL_FILE) choice.localFolder else known.driveAccount.takeIf { choice.toDrive }
        return draft(target).read()?.takeIf {
            it.writer == DRAFT_WRITER && it.written != null && it.place == place && it.lock == lockId(choice) &&
                it.pictures == choice.includePictures && now() - it.madeAt in 0..DRAFT_KEEPS &&
                (target == BackupTarget.LOCAL_FILE || it.lock != null && uploadData.length() == it.written.size)
        }
    }

    private fun lockId(choice: BackupSettings) = if (choice.encrypt && lockFile.exists()) sha256(lockFile) else null

    private fun showWaiting() { val waiting = findWaiting(); _state.update { it.copy(waiting = waiting) } }

    private fun findWaiting() = BackupTarget.entries.mapNotNull { target ->
        val draft = runCatching { usable(target) }.getOrNull() ?: return@mapNotNull null
        // A file is half ready when it is written and not checked. For Drive only what has arrived counts.
        val percent = if (target == BackupTarget.LOCAL_FILE) 50 else percent(draft.sent, draft.written!!.size).coerceAtMost(99)
        WaitingBackup(target, draft.madeAt, percent)
    }

    /** Returns the time up to which messages are in the backup. */
    private suspend fun backUpToFolder(): Long {
        val choice = choice()
        val place = choice.localFolder ?: throw BackupException(BackupProblem.FOLDER_LOST)
        val folder = documents.folder(place)
        val lockId = lockId(choice) // before the lock: a password that is set in between makes this backup too old, not good
        val lock = lockIfWanted()
        val phone = memory.value.phone
        val waiting = usable(BackupTarget.LOCAL_FILE)?.takeIf { draft -> folder.fileOf(draft)?.size == draft.written!!.size }
        val draft = waiting?.also { localDraft.write(it.copy(stalled = it.stalled + 1)) } ?: run {
            dropLocalDraft()
            localDraft.read()?.takeIf { it.direct }?.let { old -> remember { it.copy(halfFiles = it.halfFiles + (old.name to old.place)) } }
            folder.list().filter { BackupFiles.isUnfinished(it.name, phone) }.forEach(folder::delete)
            val madeAt = now()
            // Two backups can start in one second. A name that is in use belongs to a good copy.
            val taken = folder.list().mapTo(mutableSetOf()) { it.name } + memory.value.halfFiles.keys
            val name = generateSequence(madeAt) { it + 1000 }.map { BackupFiles.name(it, phone, lock != null) }.first { it !in taken }
            var new = Draft(madeAt, name, place, lockId, choice.includePictures, writer = DRAFT_WRITER)
            localDraft.write(new)
            try {
                // "application/octet-stream" for the first name: other types make Android add their own ending.
                var file = folder.create(BackupFiles.unfinished(new.name), "application/octet-stream")
                if (!folder.canRename(file)) {
                    folder.delete(file)
                    // Before the file: after a kill the next run knows that this name is only half a backup.
                    new = new.copy(direct = true).also(localDraft::write)
                    file = folder.create(new.name, BackupFiles.mime(lock != null))
                }
                new.copy(written = write(BackupTarget.LOCAL_FILE, choice, lock, madeAt) { folder.openOut(file) }).also(localDraft::write)
            } catch (e: Exception) {
                dropLocalDraft()
                throw e
            }
        }

        val file = folder.fileOf(draft) ?: throw BackupException(BackupProblem.FOLDER_LOST)
        compare(draft.written!!, { folder.openIn(file) }, { dropLocalDraft() })
        notePartial(draft)
        if (file.name != draft.name) folder.rename(file, draft.name)
        remember { it.copy(lastLocalAt = draft.madeAt, lastSizeBytes = draft.written.size).with(BackupTarget.LOCAL_FILE, draft) }
        localDraft.delete()
        // Only now there is a new good copy.
        dropHalfFiles(folder, place)
        val whole = folder.list().filterNot { it.name in memory.value.halfFiles }
        // The picker, the folder and MediaStore can give the same file different URIs.
        val source = restoreFile.read()?.uri
        val protectedName = source?.let(documents::name)
        if (source == null || protectedName != null) {
            val old = BackupFiles.old(whole, phone, choice.keepFiles, draft.name, memory.value.history.getValue(draft.placeId)) { it.name }
            old.filterNot { it.id == source || it.name == protectedName }.forEach { runCatching { folder.delete(it) } }
        }
        countLocal(folder)
        return draft.madeAt
    }

    // Do not retain folder addresses or email addresses after the user changes destinations.
    private val Draft.placeId get() = MessageDigest.getInstance("SHA-256").digest(place.toByteArray()).hex()

    /** A crash after rename or upload can leave the final file there long after its draft expires. */
    private fun notePartial(draft: Draft) {
        if (draft.written!!.manifest.isWhole) return
        val key = draft.placeId
        val saved = remember {
            val previous = it.history[key] ?: BackupHistory()
            val partial = (previous.partial - draft.name + draft.name).toList().takeLast(PARTIAL_NAMES).toSet()
            it.copy(history = it.history + (key to previous.copy(partial = partial)))
        }
        if (!saved) throw BackupException(BackupProblem.OTHER)
    }

    private fun EngineMemory.with(target: BackupTarget, done: Draft) = copy(
        finished = finished + (target to Finished(done.name, done.place, done.madeAt, done.written!!)),
        history = if (done.written.manifest.isWhole) history + (done.placeId to BackupHistory(whole = done.name)) else history,
        check = check?.takeUnless { it.target == target && it.problem != null },
    )

    /** The newest copy there was deleted by the user, or belongs to another account. */
    private fun EngineMemory.withoutDriveTest() = copy(finished = finished - BackupTarget.GOOGLE_DRIVE, check = check?.takeUnless { it.target == BackupTarget.GOOGLE_DRIVE })

    private fun EngineMemory.withAccount(account: String?) = copy(driveAccount = account, lastDriveAt = null, driveProblem = null, kept = kept - BackupTarget.GOOGLE_DRIVE).withoutDriveTest()

    private fun countLocal(folder: BackupFolder) {
        val files = runCatching { folder.list() }.getOrNull() ?: return
        keep(BackupTarget.LOCAL_FILE, files.filter { BackupFiles.isOurs(it.name, memory.value.phone) && it.name !in memory.value.halfFiles }.map { it.size })
    }

    private fun countDrive(files: List<DriveFile>) = keep(BackupTarget.GOOGLE_DRIVE, files.filter { BackupFiles.isOurs(it.name, memory.value.phone) }.map { it.size })

    private fun keep(target: BackupTarget, sizes: List<Long>) {
        val now = KeptBackups(sizes.size, sizes.sum())
        if (memory.value.kept[target] != now) remember { it.copy(kept = it.kept + (target to now)) }
    }

    private fun BackupFolder.fileOf(draft: Draft) = list().find { it.name == BackupFiles.unfinished(draft.name) || it.name == draft.name }

    /** Only the file that is not ready: one that already has its last name by a rename is a good backup. */
    private fun BackupFolder.halfOf(draft: Draft) = (if (draft.direct) draft.name else BackupFiles.unfinished(draft.name)).let { name -> list().find { it.name == name } }

    /**
     * When the folder cannot be reached now, the draft stays: in a folder that cannot rename, nothing else tells that
     * the file is only half a backup.
     */
    private fun dropLocalDraft() {
        val draft = localDraft.read() ?: return
        val gone = runCatching { documents.folder(draft.place).run { halfOf(draft)?.let(::delete); halfOf(draft) == null } }.getOrDefault(false)
        if (gone) localDraft.delete() else if (draft.written != null) runCatching { localDraft.write(draft.copy(written = null)) }
    }

    /** Those that could not be deleted when they were made. They never count as a copy. */
    private fun dropHalfFiles(folder: BackupFolder, place: String) {
        val half = memory.value.halfFiles.filterValues { it == place }.keys
        if (half.isEmpty()) return
        folder.list().filter { it.name in half }.forEach { runCatching { folder.delete(it) } }
        val left = folder.list().mapTo(mutableSetOf()) { it.name }
        remember { it.copy(halfFiles = it.halfFiles.filterKeys { name -> name !in half || name in left }) }
    }

    private suspend fun write(target: BackupTarget, choice: BackupSettings, lock: BackupLock?, madeAt: Long, openOut: () -> OutputStream): Written {
        val total = store.counts().total
        val parts = content.read(store)
        // A zip stream that cannot write its end leaves the file open, and an open file keeps its space after it is deleted.
        return HashingOutputStream(openOut()).use { raw ->
            val buffered = raw.buffered(64 * 1024)
            val locked = lock?.let { LockingOutputStream(buffered, it) }
            val info = BackupInfo(FORMAT, FORMAT_VERSION, madeAt, device, appVersion, choice.includePictures)
            val manifest = BackupWriter(locked ?: buffered, info, content::marks) { progress(false, target, it, total) }.write(parts, store)
            store.counts() // fails when the access was lost on the way: then what is missing in this file is not known
            Written(raw.count, raw.sha256(), manifest, locked?.let { sealer.seal(it.fileKey).base64() })
        }
    }

    /** Reads a new backup from the start and compares. [drop] removes it when it is not good. */
    private suspend fun compare(written: Written, openIn: () -> InputStream, drop: () -> Unit) {
        try {
            readAndCompare(written, openIn)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e.toProblem() != BackupProblem.FOLDER_LOST) drop()
            throw e
        }
    }

    private suspend fun readAndCompare(written: Written, openIn: () -> InputStream, onBytes: (Long) -> Unit = {}) {
        val fileKey = written.fileKey?.let { sealer.open(it.fromBase64()) ?: throw BackupException(BackupProblem.PASSWORD_NEEDED) }
        openIn().use { file ->
            val opened = LockedFile.open(file.buffered(64 * 1024), fileKey?.let(Unlock::FileKey))
            if (opened.fileKey == null && fileKey != null) badFile("The file has no lock")
            if (BackupReader(opened.input, onBytes).read(object : MessageVisitor {}) != written.manifest) badFile("The copy is not the same")
        }
    }

    // ---- Test of a backup ----

    /**
     * Reads the newest backup back from its place and compares its counts and checksums with what was written. Changes
     * nothing: no message, no setting and no backup. [target] null = the file on the phone, or the copy on Drive when
     * there is no file. The copy on Drive is loaded for it, so it needs the network and room.
     * Null = not tested, because there is no backup yet or another job runs. One that starts meanwhile ends the test.
     */
    override suspend fun testBackup(target: BackupTarget?): BackupCheck? {
        var result: BackupCheck? = null
        inApp { result = readBack(target) }
        return result
    }

    internal suspend fun readBack(target: BackupTarget?): BackupCheck? = withContext(Dispatchers.IO) {
        try {
            coroutineScope {
                if (!oneAtATime.tryLock()) return@coroutineScope null
                try {
                    test = coroutineContext.job
                    // A job that came in between has not seen this test and waits already.
                    if (wanted.get() > 0) null else testNewest(target)
                } finally {
                    test = null
                    _testing.value = null
                    removeLeftovers()
                    oneAtATime.unlock()
                }
            }
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            null // another job wanted to start
        }
    }

    private suspend fun testNewest(asked: BackupTarget?): BackupCheck? {
        val finished = known.finished
        val target = asked ?: BackupTarget.entries.firstOrNull { it in finished } ?: return null
        val backup = finished[target] ?: return null
        val written = backup.written
        _testing.value = 0
        val problem = try {
            val open = if (target == BackupTarget.LOCAL_FILE) {
                val folder = documents.folder(backup.place)
                val file = folder.list().find { it.name == backup.name } ?: throw BackupException(BackupProblem.NO_BACKUP_FOUND)
                ({ folder.openIn(file) })
            } else {
                mustBe(backup.place)
                settingsRead() // only on Wi-Fi?
                val drive = readyDrive()
                val file = drive.list().find { it.name == backup.name } ?: throw BackupException(BackupProblem.NO_BACKUP_FOUND)
                load(drive, file, checkData) { _testing.value = percent(it, file.size) / 2 }
                ({ checkData.inputStream() })
            }
            val digest = MessageDigest.getInstance("SHA-256")
            var size = 0L
            readAndCompare(written, { CountingInputStream(DigestInputStream(open(), digest)) { size += it } }) {
                val percent = percent(it, written.size).coerceAtMost(100)
                _testing.value = if (target == BackupTarget.LOCAL_FILE) percent else 50 + percent / 2
            }
            if (size != written.size || digest.digest().hex() != written.sha256) badFile("The file is not the one that was written")
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.toProblem()
        }
        val result = SavedCheck(target, now(), backup.madeAt, written.manifest.messages, written.manifest.wholePictures, problem)
        if (result.counts) remember { it.copy(check = result) }
        return result.toModel()
    }

    private class CountingInputStream(input: InputStream, private val onBytes: (Int) -> Unit) : FilterInputStream(input) {
        override fun read(): Int = super.read().also { if (it >= 0) onBytes(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = `in`.read(b, off, len).also { if (it > 0) onBytes(it) }
        override fun skip(n: Long): Long { // skipped bytes must count too
            val some = ByteArray(minOf(n, 8_192L).toInt())
            return if (some.isEmpty()) 0 else maxOf(read(some, 0, some.size), 0).toLong()
        }
        override fun markSupported() = false
    }

    private fun requireUpload() {
        if (!settings.settings.value.backup.toDrive) throw CancellationException("Drive backup is off")
    }

    /** Returns the time up to which messages are in the backup. */
    private suspend fun backUpToDrive(): Long {
        requireUpload()
        usable(BackupTarget.GOOGLE_DRIVE)?.let { driveDraft.write(it.copy(stalled = it.stalled + 1)) }
        val drive = readyDrive(upload = true)
        val account = memory.value.driveAccount!!
        val choice = settings.settings.value.backup
        val lockId = lockId(choice)
        val lock = lockForDrive()
        var draft = usable(BackupTarget.GOOGLE_DRIVE) ?: run {
            requireUpload()
            forgetUpload()
            files.mkdirs()
            val madeAt = now()
            val new = Draft(madeAt, BackupFiles.name(madeAt, memory.value.phone, locked = true), account, lockId, choice.includePictures, writer = DRAFT_WRITER)
            try {
                new.copy(written = write(BackupTarget.GOOGLE_DRIVE, choice, lock, madeAt) { SyncedFileOutputStream(uploadData) }).also(driveDraft::write)
            } catch (e: Exception) {
                forgetUpload()
                throw e
            }
        }
        val written = draft.written!!
        fun save(next: Draft) { draft = next.copy(stalled = 0); driveDraft.write(draft) }
        if (!draft.checked) {
            compare(written, { uploadData.inputStream() }, ::forgetUpload)
            save(draft.copy(checked = true))
        }
        val job = UploadJob(draft.name, BackupFiles.mime(locked = true), written.size, written.sha256, draft.session, device)
        requireUpload()
        notePartial(draft)
        try {
            drive.upload(uploadData, job, save = { save(draft.copy(session = it.session)) }) {
                if (it != draft.sent) save(draft.copy(sent = it))
                progress(false, BackupTarget.GOOGLE_DRIVE, percent(it, job.size), 100)
            }
        } catch (e: BackupException) {
            if (e.problem == BackupProblem.OTHER) forgetUpload() // the same file would fail again
            throw e
        }
        mustBe(account)
        // Not "now": messages that came after the file was made are not in it.
        remember { it.copy(lastDriveAt = draft.madeAt, lastSizeBytes = job.size).with(BackupTarget.GOOGLE_DRIVE, draft) }
        forgetUpload()
        // The backup is safe already. Old copies can also go next time.
        try {
            val all = drive.list()
            countDrive(all)
            val old = BackupFiles.old(all, memory.value.phone, choice.keepFiles, job.name, memory.value.history.getValue(draft.placeId), DriveFile::name)
            old.forEach { drive.delete(it.id) }
            countDrive(all - old.toSet())
        } catch (_: BackupException) {
        }
        return draft.madeAt
    }

    /** [large] = messages are sent or loaded, so "only on Wi-Fi" counts. */
    private fun readyDrive(large: Boolean = true, upload: Boolean = false): DriveClient {
        val google = google ?: throw BackupException(BackupProblem.DRIVE_NOT_SET_UP)
        val account = memory.value.driveAccount ?: throw BackupException(BackupProblem.SIGN_IN_NEEDED)
        networkFor(large)
        val access = google.forAccount(account)
        return driveFor(object : DriveAccess {
            // Every request needs a key, so the account and the network are right for each piece, not only for the first.
            override suspend fun token(): String {
                mustBe(account)
                networkFor(large)
                return access.token().also { if (upload) requireUpload() }
            }
            override suspend fun forget(token: String) = access.forget(token)
        })
    }

    private fun mustBe(account: String) { if (memory.value.driveAccount != account) throw BackupException(BackupProblem.SIGN_IN_NEEDED) }

    private fun networkFor(large: Boolean) {
        val net = network()
        if (net == Network.NONE || large && net == Network.PAID && settings.settings.value.backup.wifiOnly) throw BackupException(BackupProblem.NO_NETWORK)
    }

    private fun forgetUpload() { driveDraft.delete(); uploadData.delete() }

    private fun stopUpload() {
        running?.takeIf { it.about == About.DRIVE }?.stop()
        forgetUpload()
        showWaiting()
    }

    /** The password is another one now, so no waiting copy may be finished. One that is being written ends as it began. */
    private fun dropWaiting() {
        // Not while a job runs: the draft may be its own. It drops what is of no use at its end.
        if (oneAtATime.tryLock()) try { dropLocalDraft() } finally { oneAtATime.unlock() }
        stopUpload()
    }

    // ---- Restore ----

    /**
     * Reads the whole file, checks it, and counts what is new. Writes no message.
     * [uri] is a local file, a [DriveCopy.uri], or null for the newest backup on Drive.
     * [secret] is the password or the recovery key. Null when the file cannot be used: see [problem].
     */
    override suspend fun prepareRestore(uri: String?, secret: String?): RestorePreview? {
        var preview: RestorePreview? = null
        val copy = uri?.takeIf { it.startsWith(DriveCopy.URI_START) }?.removePrefix(DriveCopy.URI_START)
        prepare(uri.takeIf { copy == null }, copy, secret) { preview = it }
        return preview
    }

    /** [uri] null = from Drive: [copy], or the newest one. */
    private suspend fun prepare(uri: String?, copy: String?, secret: String?, onReady: (RestorePreview) -> Unit) {
        inApp { run(if (uri == null) BackupTarget.GOOGLE_DRIVE else BackupTarget.LOCAL_FILE, restoring = true) { target ->
            val asked = Download(copy, memory.value.driveAccount)
            if (uri != null || kept != asked || !downloadData.exists()) {
                forgetRestore()
                if (uri == null) download(copy) else documents.keepGrant(uri)
            }
            kept = null
            val source = { if (uri == null) downloadData.inputStream() else documents.openIn(uri) }
            val stamp = stamp(uri)
            val fileKey = try {
                unlock(source, secret)
            } catch (e: BackupException) {
                if (uri == null && (e.problem == BackupProblem.WRONG_PASSWORD || e.problem == BackupProblem.PASSWORD_NEEDED)) kept = asked
                throw e
            }

            // Checks and counts at once, because the file can be large. A bad one fails here too: nothing is written yet.
            val parts = mutableMapOf<String, String>()
            lateinit var info: BackupInfo
            lateinit var manifest: Manifest
            val count = Restorer(store, content::mergeMarks).preview { visitor ->
                val input = LockedFile.open(source().buffered(64 * 1024), fileKey?.let(Unlock::FileKey)).input
                var shown = -1
                val reader = BackupReader(input) { read ->
                    val percent = if (stamp == null) 0 else percent(read, stamp.size).coerceAtMost(100)
                    if (stamp != null && percent != shown) { shown = percent; progress(true, target, percent, 100) }
                }
                manifest = reader.read(CollectingVisitor(AppContent.NAMES, parts, visitor))
                info = reader.info
            }
            val hasAppData = content.check(parts)
            if (count.pictureBytes + count.new * 1024L > freeBytes()) throw BackupException(BackupProblem.NO_SPACE)
            val incomplete = manifest.cut + manifest.missing
            restoreFile.write(RestoreJob(uri, fileKey?.let { sealer.seal(it).base64() }, manifest.sha256, manifest.messages, stamp = stamp, incompletePictures = incomplete))
            onReady(RestorePreview(
                manifest.createdAt, info.device, count.messages, count.new, count.firstDate, count.lastDate, manifest.wholePictures, fileKey != null,
                picturesLeftOut = !info.pictures && manifest.mms > 0, picturesToAdd = count.fillable, hasLock = content.hasLock(parts),
                incompletePictures = incomplete, hasAppData = count.hasMarks || hasAppData,
            ))
        } }
    }

    /** Starts the prepared restore, or goes on with a stopped one. From the first message on, the first [withSettings] holds. */
    override suspend fun startRestore(withSettings: Boolean?) {
        try {
            val job = withContext(Dispatchers.IO) {
                restoreFile.update { if (it.begun) it else it.copy(asked = true, withSettings = withSettings ?: it.withSettings) }
            } ?: return report(BackupProblem.OTHER) // gone or unreadable: the job would end without a word
            _openRestore.value = job.result()
            jobs.restore()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            report(e.toProblem())
        }
    }

    /** [uri] null = the file that was downloaded from Drive. */
    private fun stamp(uri: String?): FileStamp? = if (uri == null) FileStamp(downloadData.length(), downloadData.lastModified()) else documents.stamp(uri)

    /** Gives up a restore, also one whose password is still missing. Messages that are already on the phone stay. */
    override suspend fun dropRestore() = withContext(Dispatchers.IO) {
        // Waits until a restore that was just stopped is really at its end.
        alone { forgetRestore(); removeHalfWritten() }
    }

    private fun removeHalfWritten() { runCatching { store.removeHalfWrittenMms() } }

    override suspend fun restore(uri: String?, password: String?) {
        if (prepareRestore(uri, password) != null) startRestore()
    }

    internal suspend fun runRestore(whyStopped: () -> BackupProblem? = { null }): Outcome {
        val first = withContext(Dispatchers.IO) { restoreFile.read() } ?: return Outcome.DONE
        return run(if (first.uri == null) BackupTarget.GOOGLE_DRIVE else BackupTarget.LOCAL_FILE, restoring = true, whyStopped = whyStopped) { target ->
            // It may have waited: the user can have dropped it meanwhile, or look at another file now.
            var job = restoreFile.read()?.takeIf { it.asked || it.begun } ?: return@run
            val fileKey = job.fileKey?.let { sealer.open(it.fromBase64()) ?: throw BackupException(BackupProblem.PASSWORD_NEEDED) }
            fun open() = LockedFile.open(
                (if (job.uri == null) downloadData.inputStream() else documents.openIn(job.uri!!)).buffered(64 * 1024), fileKey?.let(Unlock::FileKey),
            ).input

            fun sameFile(manifest: Manifest) { if (manifest.sha256 != job.sha256) badFile("This is another file now") }
            // The file may have changed since the user saw the preview.
            if (job.stamp == null || job.stamp != stamp(job.uri)) sameFile(BackupReader(open()).read(object : MessageVisitor {}))
            if (!job.begun && store.canWrite()) job = restoreFile.update { it.copy(begun = true) } ?: return@run
            val parts = mutableMapOf<String, String>()
            val (progress, known) = Restorer(store, content::mergeMarks).restore({ sameFile(BackupReader(open()).read(CollectingVisitor(AppContent.NAMES, parts, it))) }, job.progress) {
                job = job.copy(progress = it)
                restoreFile.write(job)
                _openRestore.value = job.result()
                progress(true, target, it.position, job.total)
            }
            content.merge(parts, known, job.withSettings)
            forgetRestore()
            _lastResult.value = job.result(progress)
        }
    }

    private fun unlock(source: () -> InputStream, secret: String?): ByteArray? {
        fun open(unlock: Unlock?): OpenedBackup = source().buffered().use { LockedFile.open(it, unlock) }
        val recovery = secret?.let(RecoveryKey::parse)
        if (recovery != null) try {
            return open(Unlock.Recovery(recovery)).fileKey
        } catch (e: BackupException) {
            if (e.problem != BackupProblem.WRONG_PASSWORD) throw e // it can still be a password that looks like a key
        }
        return open(secret?.let(Unlock::Password)).fileKey
    }

    private suspend fun download(id: String?) {
        val drive = readyDrive()
        val file = drive.list().firstOrNull { if (id == null) BackupFiles.madeAt(it.name) != null else it.id == id } ?: throw BackupException(BackupProblem.NO_BACKUP_FOUND)
        load(drive, file, downloadData) { progress(true, BackupTarget.GOOGLE_DRIVE, percent(it, file.size), 100) }
    }

    private suspend fun load(drive: DriveClient, file: DriveFile, to: File, onBytes: (Long) -> Unit) {
        if (file.size > freeBytes()) throw BackupException(BackupProblem.NO_SPACE)
        files.mkdirs()
        var nextLook = 0L
        drive.download(file, to) {
            if (it >= nextLook) { networkFor(large = true); nextLook = it + 1024 * 1024 }
            onBytes(it)
        }
    }

    private fun forgetRestore() { kept = null; restoreFile.delete(); downloadData.delete(); _openRestore.value = null }

    // ---- Copies on Drive ----

    /** The backups of all phones, newest first. Null when Drive cannot be asked: see [problem]. */
    override suspend fun driveCopies(): List<DriveCopy>? = askDrive { drive ->
        drive.list().also(::countDrive).mapNotNull { file ->
            val madeAt = BackupFiles.madeAt(file.name) ?: return@mapNotNull null
            DriveCopy(file.id, file.appProperties[DriveClient.DEVICE].orEmpty(), madeAt, file.size, BackupFiles.isLocked(file.name), BackupFiles.isOurs(file.name, memory.value.phone))
        }.sortedByDescending { it.madeAt }
    }

    /** For good: Drive keeps no bin for the hidden folder. Ask the user before. False = see [problem]. */
    override suspend fun deleteDriveCopies(ids: Set<String>): Boolean = askDrive { drive ->
        val names = drive.list().filter { it.id in ids }.map { it.name }
        ids.forEach { drive.delete(it) }
        if (memory.value.finished[BackupTarget.GOOGLE_DRIVE]?.name in names) remember { it.withoutDriveTest() }
        runCatching { countDrive(drive.list()) }
        true
    } ?: false

    private suspend fun <T> askDrive(question: suspend (DriveClient) -> T): T? = withContext(Dispatchers.IO) {
        try {
            question(readyDrive(large = false)).also { report(null) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            report(e.toProblem())
            null
        }
    }

    // ---- Other files ----

    /** Unlike join(), await() tells the caller when cancel() stopped a queued or running file job. */
    private suspend fun fileJob(restoring: Boolean, work: suspend (BackupTarget) -> Unit) {
        val outcome = scope.async(inApp) { run(BackupTarget.LOCAL_FILE, restoring, work = work) }.await()
        if (outcome == Outcome.CANCELLED) throw CancellationException("File job cancelled")
    }

    /** [ImportResult.failed] also counts rows that cannot be restored, such as drafts. */
    override suspend fun importFile(uri: String): ImportResult {
        var result = ImportResult(0, 0, 0)
        fileJob(restoring = true) { target ->
            files.mkdirs()
            importMark.createNewFile() // tells the next start that an import was killed
            importParts.mkdirs()
            try {
                val feed: MessageFeed = importFeed(importParts) { documents.openIn(uri) }
                val restorer = Restorer(store, content::mergeMarks)
                // Reads the file to its end first, so that a cut-off file adds nothing.
                val count = restorer.preview(feed)
                val (done, _) = restorer.restore(feed) {
                    progress(true, target, it.position, count.messages)
                }
                currentCoroutineContext().ensureActive()
                result = ImportResult(done.added, done.alreadyThere, done.failed + count.skipped, done.filled, count.messages + count.skipped)
                _lastResult.value = result
            } finally {
                cleanAfterImport()
            }
        }
        return result
    }

    private fun cleanAfterImport() { removeHalfWritten(); importParts.deleteRecursively(); importMark.delete() }

    /** Not encrypted: warn the user before. */
    override suspend fun exportXml(uri: String) = export(uri) { out, total ->
        XmlExport(store, settings.settings.value.backup.includePictures) { progress(false, BackupTarget.LOCAL_FILE, it, total) }.write(out)
    }

    /** Not encrypted: warn the user before. */
    override suspend fun exportCsv(uri: String) = export(uri) { out, total ->
        CsvExport(store, zone()) { progress(false, BackupTarget.LOCAL_FILE, it, total) }.write(out)
    }

    private suspend fun export(uri: String, write: suspend (OutputStream, Int) -> Unit) = fileJob(restoring = false) {
        try {
            val total = store.counts().total
            documents.openOut(uri).let { write(it, total) }
            currentCoroutineContext().ensureActive()
        } catch (e: Throwable) {
            runCatching { documents.deleteUnfinished(uri) }
            throw e
        }
    }

    /** Settings, tabs, rules and the block list in one file. It can hold phone numbers. */
    override suspend fun exportSettings(uri: String) = fileJob(restoring = false) {
        val parts = content.readSettings()
        documents.openOut(uri).use { it.write(SettingsFile.encode(parts).jsonBytes()) }
    }

    override suspend fun importSettings(uri: String, allowLock: Boolean): SettingsImport {
        var result = SettingsImport.FAILED
        run(BackupTarget.LOCAL_FILE, restoring = true) {
            val text = documents.openIn(uri).use { String(it.readLimited(SettingsFile.MAX_SIZE)) }
            val parts = SettingsFile.decode(text)?.filterKeys { it in SETTINGS_PARTS } ?: badFile("Not a settings file")
            content.check(parts)
            if (!content.hasReadableSettings(parts)) badFile("The settings cannot be read")
            if (!allowLock && content.hasLock(parts)) {
                result = SettingsImport.CONFIRM_LOCK
                return@run
            }
            content.mergeRules(parts)
            content.mergeSettings(parts)
            result = SettingsImport.IMPORTED
        }
        return result
    }

    /** For the Backup screen: finds out now that the folder is gone, not at the next backup. Also counts the backups in it. */
    override suspend fun checkFolder() {
        val place = choice().localFolder ?: return
        val lost = withContext(Dispatchers.IO) { runCatching { documents.folder(place).run { list(); countLocal(this) } }.exceptionOrNull() }
        if (lost != null) report(BackupProblem.FOLDER_LOST, About.LOCAL)
        else if (memory.value.localProblem == BackupProblem.FOLDER_LOST) report(null, About.LOCAL)
    }

    // ---- Google account ----

    /** Opens Google's own window. The result is in [state]. */
    override fun signInToDrive(email: String?) {
        report(null) // as for every other job: what is said from now on is about this one
        google?.openWindow(email) ?: report(BackupProblem.DRIVE_NOT_SET_UP)
    }

    /**
     * Signing out keeps the copies on Drive. It does not take back Google's permission, because Google then may
     * delete the hidden folder with the backups.
     */
    override suspend fun setDriveAccount(account: String?) {
        if (account != null) return signInToDrive(account)
        withContext(Dispatchers.IO) {
            useAccount(null)
            settings.save { it.copy(backup = it.backup.copy(toDrive = false)) }
        }
    }

    /** Nothing that was started for the old account may go on: it would put the messages there. */
    private fun useAccount(account: String?) {
        stopUpload()
        // Not saved = the old account would be back at the next start. Without the file nobody is signed in.
        if (!remember { it.withAccount(account) }) memoryFile.delete()
        kept = null
        removeLeftoversWhenIdle()
    }

    internal suspend fun startSignIn(email: String?): SignInStep = try {
        val answer = google!!.authorize(email)
        if (answer.window != null) SignInStep.Ask(answer.window) else { finishSignIn(answer.token); SignInStep.Done }
    } catch (e: BackupException) {
        report(e.problem)
        SignInStep.Done
    }

    /** [token] null = the user said no. Signing in switches no backup on: on a new phone it is only for the restore. */
    internal fun finishSignIn(token: String?) {
        scope.launch(Dispatchers.IO) {
            if (token == null) return@launch report(BackupProblem.SIGN_IN_NEEDED)
            try {
                val account = driveFor(OneToken(token)).account() ?: throw BackupException(BackupProblem.SIGN_IN_NEEDED)
                if (account != memory.value.driveAccount) useAccount(account)
                else remember { it.copy(driveProblem = it.driveProblem.takeUnless { old -> old == BackupProblem.SIGN_IN_NEEDED }) }
                report(null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                report(e.toProblem())
            }
        }
    }

    private class OneToken(private val token: String) : DriveAccess {
        override suspend fun token() = token
        override suspend fun forget(token: String) = Unit
    }

    // ---- Shared ----

    /** Stops what runs now. A restore can go on later with [startRestore]. */
    override fun cancel() {
        running?.stop()
        test?.cancel()
        inApp.cancelChildren()
        jobs.cancelRunning()
    }

    /** For work that needs no job of its own: it goes on when the screen closes, and stops with [cancel]. */
    private suspend fun inApp(work: suspend () -> Unit) = scope.launch(inApp) { work() }.join()

    private enum class About { LOCAL, DRIVE, OTHER }

    private suspend fun run(
        target: BackupTarget, restoring: Boolean, about: About = About.OTHER, whyStopped: () -> BackupProblem? = { null }, work: suspend (BackupTarget) -> Unit,
    ): Outcome = withContext(Dispatchers.IO) {
        alone {
            val account = memory.value.driveAccount
            var own: Running? = null
            report(null, About.OTHER)
            // Not taken back when the app is killed, so the next start knows it.
            if (about != About.OTHER) remember { it.copy(unfinished = target) }
            fun ended() { if (about != About.OTHER) remember { it.copy(unfinished = null) }; removeLeftovers() }
            progress(restoring, target, 0, 0)
            try {
                coroutineScope {
                    own = Running(coroutineContext.job, about, account).also { running = it }
                    settingsRead()
                    work(target)
                }
                report(BackupProblem.INCOMPLETE.takeIf { about != About.OTHER && memory.value.finished[target]?.written?.manifest?.isWhole == false }, about)
                ended()
                Outcome.DONE
            } catch (e: Exception) {
                val byUser = own?.byUser == true || about == About.DRIVE && (memory.value.driveAccount != account || e is CancellationException && !choice().toDrive)
                val problem = if (byUser) null else if (e is CancellationException) whyStopped() else e.toProblem()
                if (problem != null) report(problem, about)
                ended()
                when {
                    !currentCoroutineContext().isActive -> throw e
                    problem == null -> Outcome.CANCELLED
                    problem.worthRetry -> Outcome.TRY_LATER
                    else -> Outcome.FAILED
                }
            } finally {
                running = null
                // The account is gone or changed: no copy of the messages may wait for it.
                if (about == About.DRIVE && (memory.value.driveAccount != account || memory.value.driveProblem == BackupProblem.SIGN_IN_NEEDED)) forgetUpload()
                if (about != About.OTHER) showWaiting()
                _state.update { it.copy(running = null) }
            }
        }
    }

    private fun progress(restoring: Boolean, target: BackupTarget, done: Int, total: Int) =
        _state.update { it.copy(running = BackupProgress(restoring, target, done, total)) }

    private fun report(problem: BackupProblem?, about: About = About.OTHER) {
        when (about) {
            About.LOCAL -> remember { it.copy(localProblem = problem) }
            About.DRIVE -> remember { it.copy(driveProblem = problem) }
            About.OTHER -> { otherProblem = problem; show() }
        }
    }

    private fun shownProblem() = otherProblem ?: known.localProblem ?: known.driveProblem

    private fun show() {
        _problem.value = shownProblem()
        _lastCheck.value = known.check?.toModel()
        _state.update { known.toState(it.running, it.waiting) }
    }

    /** False = not on the disk, which can be full. What the screen shows never waits for that: it may be this very problem. */
    private fun remember(change: (EngineMemory) -> EngineMemory): Boolean {
        // One after the other, or the file could end with an older state than the one that is shown.
        val saved = synchronized(memoryFile) {
            memory.update(change)
            runCatching { memoryFile.write(memory.value) }.isSuccess
        }
        show()
        return saved
    }

    private fun EngineMemory.toState(running: BackupProgress?, waiting: List<WaitingBackup>) = BackupState(driveAccount, lastLocalAt, lastDriveAt, lastSizeBytes, running, shownProblem()?.shown, waiting, errors(), otherProblem?.shown, kept.values.sumOf { it.bytes }.takeIf { kept.isNotEmpty() }, kept.mapValues { it.value.files })
    private fun RestoreJob.result(done: RestoreProgress = progress) = ImportResult(done.added, done.alreadyThere, done.failed, done.filled, total, incompletePictures)
    private fun percent(done: Long, size: Long) = if (size <= 0) 100 else (done * 100 / size).toInt()

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        DigestInputStream(file.inputStream(), digest).use { val buffer = ByteArray(64 * 1024); while (it.read(buffer) >= 0) Unit }
        return digest.digest().hex()
    }

    private class HashingOutputStream(out: OutputStream) : FilterOutputStream(out) {
        private val digest = MessageDigest.getInstance("SHA-256")
        var count = 0L
            private set
        override fun write(b: Int) { out.write(b); digest.update(b.toByte()); count++ }
        override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); digest.update(b, off, len); count += len }
        fun sha256() = digest.digest().hex()
    }

    /** On the disk when it is closed, so that the draft never promises a file that a restart of the phone has lost. */
    internal class SyncedFileOutputStream(file: File, private val sync: (FileDescriptor) -> Unit = FileDescriptor::sync) : FileOutputStream(file) {
        override fun close() { try { if (fd.valid()) sync(fd) } finally { super.close() } }
    }

    companion object {
        const val MIN_PASSWORD = 8
        /** More than anybody keeps. */
        private const val PARTIAL_NAMES = 200
        private val keysJson = Json { encodeDefaults = true }
        /** As long as Google keeps an upload. After that a new backup is better than an old one. */
        private const val READ_AGAIN = 30_000L
        private const val DRAFT_KEEPS = 7 * 24 * 60 * 60 * 1000L
        private val SETTINGS_PARTS = setOf(AppContent.SETTINGS, AppContent.SIMS, AppContent.CATEGORIES, AppContent.RULES, AppContent.BLOCKS)
    }
}
