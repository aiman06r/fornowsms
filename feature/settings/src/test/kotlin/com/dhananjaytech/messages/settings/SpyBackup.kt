package com.dhananjaytech.messages.settings

import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.BackupCheck
import com.dhananjaytech.messages.model.BackupError
import com.dhananjaytech.messages.model.BackupProgress
import com.dhananjaytech.messages.model.BackupRepository
import com.dhananjaytech.messages.model.BackupState
import com.dhananjaytech.messages.model.BackupTarget
import com.dhananjaytech.messages.model.DriveCopy
import com.dhananjaytech.messages.model.ImportResult
import com.dhananjaytech.messages.model.PasswordResult
import com.dhananjaytech.messages.model.RestorePreview
import com.dhananjaytech.messages.model.WaitingBackup
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** A backup whose steps the test decides. */
internal class SpyBackup(private val base: BackupRepository) : BackupRepository by base {
    val flow = MutableStateFlow(base.state.value)
    val open = MutableStateFlow<ImportResult?>(null)
    override val state get() = flow
    override val openRestore get() = open
    override val lastResult = MutableStateFlow<ImportResult?>(null)

    var driveReady = true
    override val isDriveSetUp get() = driveReady
    var signIns = 0
    /** Google's window: the user chooses an account at once. */
    override fun signInToDrive(email: String?) { signIns++; signedIn() }
    override suspend fun setDriveAccount(account: String?) { base.setDriveAccount(account); flow.update { it.copy(driveAccount = account, lastDriveAt = null) } }
    fun signedIn() = flow.update { it.copy(driveAccount = "asha@example.com", lastDriveAt = it.lastLocalAt) }

    var cancels = 0
    var started = 0
    var lastTarget: BackupTarget? = null
    var dropped = 0
    /** Not null = the file has this password. */
    var locked: String? = null
    /** Not null = the backup cannot be read, for this reason. */
    var unreadable: BackupError? = null
    var prepared = 0
    private var end = CompletableDeferred<Unit>()

    val targets = mutableListOf<BackupTarget>()
    /** Null = the user has to choose a folder first. */
    override var firstFolder: String? = null

    override suspend fun backUp(target: BackupTarget) {
        started++
        targets += target
        lastTarget = target
        end = CompletableDeferred()
        flow.update { it.copy(running = BackupProgress(false, target, 0, 0)) }
        end.await()
    }

    fun progress(done: Int, total: Int) = flow.update { it.copy(running = it.running?.copy(done = done, total = total)) }

    fun finish(at: Long?, error: BackupError? = null) {
        flow.update { it.copy(running = null, lastLocalAt = at ?: it.lastLocalAt) }
        failed(lastTarget ?: BackupTarget.LOCAL_FILE, error)
        end.complete(Unit)
    }

    /** As the real engine: each place keeps its own failure, and [BackupState.error] is one of them. */
    fun failed(target: BackupTarget, error: BackupError?) = flow.update { old ->
        val errors = if (error == null) old.errors - target else old.errors + (target to error)
        old.copy(errors = errors, error = errors.values.firstOrNull())
    }
    fun waits(vararg waiting: WaitingBackup) {
        flow.update { it.copy(waiting = waiting.toList()) }
        waiting.forEach { failed(it.target, BackupError.STOPPED) }
    }

    /** What a password does instead of being stored. */
    var refuse: (() -> PasswordResult)? = null
    override suspend fun setPassword(password: String, again: String) = refuse?.invoke() ?: base.setPassword(password, again)
    override suspend fun removePassword() { refuse?.invoke(); base.removePassword() }

    override fun cancel() { cancels++; finish(null) }

    override suspend fun prepareRestore(uri: String?, secret: String?): RestorePreview? {
        prepared++
        unreadable?.let { jobFailed(it); return null }
        if (locked != null && secret != locked) {
            jobFailed(if (secret == null) BackupError.PASSWORD_NEEDED else BackupError.WRONG_PASSWORD)
            return null
        }
        flow.update { it.copy(error = null, jobError = null) }
        return base.prepareRestore(uri, secret)
    }

    val withSettings = mutableListOf<Boolean?>()
    override suspend fun startRestore(withSettings: Boolean?) {
        open.value = ImportResult(0, 0, 0)
        this.withSettings += withSettings
        started++
        end = CompletableDeferred()
        flow.update { it.copy(running = BackupProgress(true, BackupTarget.LOCAL_FILE, 0, 0), jobError = null, error = it.errors.values.firstOrNull()) }
        end.await()
    }

    /** Null = Drive does not answer. */
    var copies: List<DriveCopy>? = emptyList()
    var deleteFails = false
    override suspend fun driveCopies() = copies.also { list -> flow.update { it.copy(error = if (list == null) BackupError.NO_NETWORK else null) } }
    override suspend fun deleteDriveCopies(ids: Set<String>): Boolean {
        if (deleteFails) { flow.update { it.copy(error = BackupError.NO_NETWORK) }; return false }
        copies = copies?.filter { it.id !in ids }
        return true
    }
    fun twoPhones() {
        signedIn()
        val at = flow.value.lastLocalAt!!
        copies = listOf(DriveCopy("a", "Pixel 9", at, 4_600_000, locked = true, thisPhone = true), DriveCopy("b", "Galaxy A54", at - 9 * 86_400_000L, 3_100_000, locked = true, thisPhone = false))
    }

    /** The restore that runs reaches its end. */
    fun restored(result: ImportResult) {
        open.value = null
        lastResult.value = result
        flow.update { it.copy(running = null) }
        end.complete(Unit)
    }

    private fun jobFailed(error: BackupError) = flow.update { it.copy(running = null, jobError = error, error = error) }

    /** Not null = the file that is imported cannot be read. */
    var badImport: BackupError? = null
    override suspend fun importFile(uri: String) = base.importFile(uri).also { badImport?.let(::jobFailed) }

    /** The restore that runs fails. As in the real engine it stays open, so that it can go on. */
    fun restoreFails(error: BackupError) { jobFailed(error); end.complete(Unit) }

    /** Android stops the restore that runs, and there is nothing to say about it. */
    fun restoreStops() { flow.update { it.copy(running = null) }; end.complete(Unit) }

    // The test of a backup
    val lastTest = MutableStateFlow<BackupCheck?>(null)
    val percent = MutableStateFlow<Int?>(null)
    val tested = mutableListOf<BackupTarget>()
    /** What the next test says. Null = nothing was tested. */
    var answer: (BackupTarget) -> BackupCheck? = { good(it) }
    override val lastCheck get() = lastTest
    override val testing get() = percent
    override suspend fun testBackup(target: BackupTarget?): BackupCheck? {
        tested += target!!
        return answer(target).also { if (it != null && (it.error == null || it.isBad)) lastTest.value = it }
    }
    fun good(target: BackupTarget) = BackupCheck(target, flow.value.lastLocalAt!! + 36_000_000, flow.value.lastLocalAt!!, 12_345, 210)

    override suspend fun dropRestore() { dropped++; open.value = null }
}

internal class SpiedGraph(base: FakeAppGraph) : AppGraph by base { override val backup = SpyBackup(base.backup) }
