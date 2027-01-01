package com.dhananjaytech.messages.start

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.dhananjaytech.messages.design.phone.SafeWrites
import com.dhananjaytech.messages.design.phone.isPhoneFull
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.AppPermission
import com.dhananjaytech.messages.model.Argb
import com.dhananjaytech.messages.model.BackupError
import com.dhananjaytech.messages.model.DriveCopy
import com.dhananjaytech.messages.model.IndexPhase
import com.dhananjaytech.messages.model.RestorePreview
import com.dhananjaytech.messages.model.Sim
import com.dhananjaytech.messages.model.SimColours
import com.dhananjaytech.messages.model.SimLook
import com.dhananjaytech.messages.model.SystemState
import com.dhananjaytech.messages.model.settings.AppLanguage
import com.dhananjaytech.messages.model.settings.ThemeMode
import com.dhananjaytech.messages.model.updateLook
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Where the old messages were read before. It only chooses what page 2 says. OTHER is every phone that has neither
 * SMS Organizer nor Google Messages as its SMS app: the page then names no app.
 */
internal enum class Source { ORGANIZER, GOOGLE, OTHER }

/** The real steps after the three pages. Each one is shown only when the phone needs it, and can be skipped. */
internal enum class Step { RCS, RESTRICTED, CONTACTS, NOTIFICATIONS, BATTERY, IMPORT }

/** Something only the screen can do: it owns the launchers. */
internal sealed interface StartEffect {
    data object AskRole : StartEffect
    data class AskPermission(val permission: AppPermission) : StartEffect
    data class Open(val page: SystemPage) : StartEffect
    data object PickBackup : StartEffect
}

/** Where "Restore a backup" on the last step stands. Null = not asked for. */
internal sealed interface Restore {
    /** The sheet says where the backups are; no file is chosen yet. */
    data object Choose : Restore
    /** The file is being read. */
    data object Checking : Restore
    /** The backups on Google Drive, newest first. Null = they are being asked for. */
    data class Copies(val list: List<DriveCopy>?) : Restore
    data class Ready(val preview: RestorePreview) : Restore
    /** The file has a password. [wrong] = the one that was typed did not open it. */
    data class Locked(val wrong: Boolean) : Restore
    /** [loading] = while a backup came from Google Drive, which can need Wi-Fi. */
    data class Failed(val error: BackupError, val loading: Boolean = false) : Restore
    /** Messages are being written; the step shows the count. */
    data object Running : Restore
}

/** The text sizes "Aa" on page 3 steps through. */
internal val TextSizes = listOf(0.9f, 1f, 1.15f, 1.3f)

/**
 * The decisions of first start, without any drawing. The pages themselves live in the pager; this holds what
 * comes after them: which step is open, what its buttons do and when first start is over.
 */
@Stable
internal class StartState(
    private val graph: AppGraph,
    private val env: StartEnvironment,
    private val scope: CoroutineScope,
    private val done: () -> Unit,
    saved: List<String>? = null,
) {
    var source by mutableStateOf(
        saved?.getOrNull(1)?.let(::sourceOf) ?: when (env.previous) {
            PreviousApp.GOOGLE_MESSAGES -> Source.GOOGLE
            PreviousApp.SMS_ORGANIZER -> Source.ORGANIZER
            PreviousApp.NONE, PreviousApp.OTHER -> Source.OTHER
        },
    )
        private set

    /** Null while the three pages show. */
    var step by mutableStateOf(saved?.getOrNull(0)?.let(::stepOf))
        private set

    /** The system page of the open step was visited: its main button now says what comes next. */
    var opened by mutableStateOf(saved?.getOrNull(2) == "1")
        private set

    /** The user has finished setup and the host is opening the inbox. */
    var leaving by mutableStateOf(saved?.getOrNull(3) == "1")
        private set

    var restore by mutableStateOf<Restore?>(null)
        private set

    val effects = Channel<StartEffect>(Channel.BUFFERED)

    /** Every change the user makes here is stored through this, so a full phone cannot close the app. */
    val writes = SafeWrites(scope)

    private var roleJustGranted = saved?.getOrNull(4) == "1"
    private val seen = saved?.getOrNull(5).orEmpty().split(',').mapNotNull(::stepOf).toMutableSet()
    private var finished = false
    private var backupFile: String? = null
    /** Reads a file, or asks Google Drive. */
    private var asking: Job? = null

    private val system: SystemState get() = graph.system.state.value

    val isDefault: Boolean get() = system.isDefaultSmsApp

    /** The arrow at the top is there while Back really goes back: on the pages and on the two steps before the role. */
    val hasBackArrow: Boolean get() = step == null || step == Step.RCS || step == Step.RESTRICTED

    fun save(): List<String> = listOf(
        step?.name.orEmpty(), source.name, if (opened) "1" else "0", if (leaving) "1" else "0",
        if (roleJustGranted) "1" else "0", seen.joinToString(",") { it.name },
    )

    fun pickSource(next: Source) {
        source = next
    }

    // ---- The main and the second button ----

    /** "Set as default SMS app" on page 3, or the main button of the open step. */
    fun primary() {
        when (step) {
            null -> askDefault()
            Step.RCS -> if (opened) askRole() else open(SystemPage.GOOGLE_MESSAGES)
            Step.RESTRICTED -> if (opened) effects.trySend(StartEffect.AskRole) else open(SystemPage.APP_INFO)
            Step.CONTACTS -> effects.trySend(StartEffect.AskPermission(AppPermission.CONTACTS))
            Step.NOTIFICATIONS ->
                if (env.sdk >= 33) effects.trySend(StartEffect.AskPermission(AppPermission.NOTIFICATIONS)) else open(SystemPage.NOTIFICATIONS)
            // "Try again" opens App info, where the setting that the app can check is.
            Step.BATTERY -> open(if (opened) SystemPage.APP_INFO else SystemPage.BATTERY)
            Step.IMPORT -> finish()
        }
    }

    /** "Not now", "Skip", "Continue" or "Restore a backup". */
    fun secondary() {
        when (step) {
            null, Step.RESTRICTED -> notNow()
            Step.RCS -> if (opened) open(SystemPage.GOOGLE_MESSAGES) else askRole()
            Step.IMPORT -> restore = Restore.Choose
            else -> skip()
        }
    }

    /** Back on a step: always to page 3, never on to the next step. False = the pager handles it. */
    fun back(): Boolean {
        if (step == null) return false
        opened = false
        step = null
        return true
    }

    private fun askDefault() {
        if (isDefault) return advance()
        val rcs = system.rcsWarning || env.previous == PreviousApp.GOOGLE_MESSAGES
        if (rcs && Step.RCS !in seen) return show(Step.RCS)
        effects.trySend(StartEffect.AskRole)
    }

    private fun askRole() {
        seen += Step.RCS
        effects.trySend(StartEffect.AskRole)
    }

    private fun open(page: SystemPage) {
        effects.trySend(StartEffect.Open(page))
    }

    private fun skip() {
        step?.let { seen += it }
        advance()
    }

    // ---- Answers from Android ----

    /** The role dialog closed, with any answer. */
    fun roleAnswered() = scope.launch {
        graph.system.refresh()
        when {
            isDefault -> {
                roleJustGranted = true
                advance()
            }
            env.restrictedSettingsBlock() -> show(Step.RESTRICTED)
            // Declined: page 3 stays, with both buttons. No pretend success.
            else -> step = null
        }
    }

    /** A permission dialog closed, or the user came back from a settings screen. */
    fun answered() = scope.launch {
        graph.system.refresh()
        when (val now = step) {
            null -> Unit
            Step.RCS, Step.RESTRICTED -> opened = true
            // The setting is still as it was: stay once, with "Try again" and "Skip".
            Step.BATTERY -> if (!opened && system.batteryUnrestricted == false) opened = true else passed(now)
            else -> passed(now)
        }
    }

    private fun passed(step: Step) {
        seen += step
        advance()
    }

    /** No screen could be opened for this step: do not leave the user stuck on it. */
    fun unavailable() {
        when (step) {
            Step.RCS -> askRole()
            Step.RESTRICTED -> opened = true
            null, Step.IMPORT -> Unit
            else -> skip()
        }
    }

    private fun show(next: Step) {
        opened = false
        step = next
    }

    private fun advance() {
        val state = system
        val next = Order.firstOrNull { it !in seen && needed(it, state) }
        if (next == null) finish() else show(next)
    }

    private fun needed(step: Step, state: SystemState): Boolean = when (step) {
        Step.CONTACTS -> AppPermission.CONTACTS !in state.granted
        Step.NOTIFICATIONS -> AppPermission.NOTIFICATIONS !in state.granted
        Step.BATTERY -> state.batteryUnrestricted == false
        Step.IMPORT -> roleJustGranted || graph.system.index.value.phase.let { it == IndexPhase.FIRST_READ || it == IndexPhase.REBUILDING }
        Step.RCS, Step.RESTRICTED -> false
    }

    // ---- The end ----

    /** The real inbox is owned by the host. Do not wait for a sample page to grow. */
    private fun finish() {
        seen += Step.IMPORT
        leaving = true
        complete()
    }

    /** "Not now": the app opens in its limited state, at once and without a show. */
    private fun notNow() = complete()

    /** Calls [done] once, including repeated taps during the settings write. */
    fun complete() {
        if (finished) return
        finished = true
        done()
    }

    // ---- Restore a backup, on the last step ----

    /** The user chose a file, or closed the file window ([uri] null). */
    fun backupPicked(uri: String?) {
        if (uri == null) return
        backupFile = uri
        check(null)
    }

    /** The file that is open came from Google Drive, so "Choose another file" goes back to the list. */
    val fromDrive: Boolean get() = backupFile?.startsWith(DriveCopy.URI_START) == true

    /** "Google Drive": the backups there, after Google's own window when nobody is signed in yet. Signing in switches no backup on. */
    fun pickFromDrive() {
        val backup = graph.backup
        asking?.cancel()
        asking = scope.launch {
            if (backup.state.value.driveAccount == null) {
                backup.signInToDrive()
                if (backup.state.first { it.driveAccount != null || it.jobError != null }.driveAccount == null) {
                    restore = Restore.Failed(backupError())
                    return@launch
                }
            }
            restore = Restore.Copies(null)
            val copies = backupJob { backup.driveCopies() }
            val error = if (copies == null) backupError() else null
            // The right to the folder is gone: the next tap asks Google again.
            if (error == BackupError.SIGN_IN_NEEDED) backupJob { backup.setDriveAccount(null) }
            restore = error?.let { Restore.Failed(it) } ?: Restore.Copies(copies)
        }
    }

    fun copyPicked(copy: DriveCopy) = backupPicked(copy.uri)

    fun unlockBackup(secret: String) = check(secret)

    private fun check(secret: String?) {
        asking?.cancel()
        asking = scope.launch {
            restore = Restore.Checking
            val preview = backupJob { graph.backup.prepareRestore(backupFile, secret) }
            restore = when {
                preview != null -> Restore.Ready(preview)
                else -> when (val error = backupError()) {
                    BackupError.PASSWORD_NEEDED -> Restore.Locked(wrong = false)
                    BackupError.WRONG_PASSWORD -> Restore.Locked(wrong = true)
                    else -> Restore.Failed(error, loading = fromDrive)
                }
            }
        }
    }

    /**
     * Writes the messages of the checked file, and with [withSettings] also the look and settings in it. The step
     * shows the count. It goes on when the user opens the inbox meanwhile, which ends first start and its scope.
     */
    fun startRestore(withSettings: Boolean = true) = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        restore = Restore.Running
        withContext(NonCancellable) {
            val worked = backupJob {
                graph.backup.startRestore(withSettings)
                true
            } == true
            val error = if (worked) graph.backup.state.value.jobError else backupError()
            restore = error?.let { Restore.Failed(it) }
        }
    }

    /** The sheet was closed without "Restore": the file that was checked is given up. A restore that has begun and failed stays: Settings offers "Continue". */
    fun closeRestore() {
        val open = restore
        if (open == Restore.Running) return
        asking?.cancel()
        restore = null
        if (open != null && open != Restore.Choose) scope.launch {
            backupJob {
                // A backup from Google Drive can take minutes to come.
                if (open == Restore.Checking) graph.backup.cancel()
                if (graph.backup.openRestore.value == null) graph.backup.dropRestore()
            }
        }
    }

    /** "Choose a file" and "Choose another file": Android's file window opens. */
    fun pickBackup() {
        effects.trySend(StartEffect.PickBackup)
    }

    /** Null = the job failed. A failure never closes the app; the reason is asked from the backup's state. */
    private suspend fun <T> backupJob(job: suspend () -> T): T? = try {
        job()
    } catch (stop: CancellationException) {
        throw stop
    } catch (error: Exception) {
        failure = if (isPhoneFull(error)) BackupError.NO_SPACE else BackupError.OTHER
        null
    }

    private var failure: BackupError? = null

    private fun backupError(): BackupError {
        val state = graph.backup.state.value
        // Not `state.error`: that one is about an older backup, not about this file.
        return (failure ?: state.jobError ?: BackupError.BAD_FILE).also { failure = null }
    }

    // ---- Settings that change at once ----

    fun pickAccent(colour: Argb) = writes.write { graph.settings.updateLook { it.copy(accent = colour, wallpaperColours = false) } }

    fun pickMode(mode: ThemeMode) = writes.write { graph.settings.updateLook { it.copy(mode = mode) } }

    /** "Aa": the next of [TextSizes], and the first one after the last. */
    fun nextTextSize() = writes.write {
        graph.settings.updateLook { look ->
            val now = TextSizes.indices.minBy { abs(TextSizes[it] - look.textScale) }
            look.copy(textScale = TextSizes[(now + 1) % TextSizes.size])
        }
    }

    fun pickLanguage(language: AppLanguage?) = writes.write { graph.settings.update { it.copy(language = it.language.copy(app = language)) } }

    fun renameSim(sim: Sim, name: String) = changeSim(sim) { it.copy(label = name.trim().take(SimNameLength).ifEmpty { null }) }

    fun nextSimColour(sim: Sim, shown: Argb) = changeSim(sim) { it.copy(colour = SimColours[(SimColours.indexOf(shown) + 1) % SimColours.size]) }

    private fun changeSim(sim: Sim, change: (SimLook) -> SimLook) = writes.write {
        graph.settings.update { all ->
            val key = sim.id.value
            all.copy(sims = all.sims.copy(looks = all.sims.looks + (key to change(all.sims.looks[key] ?: SimLook()))))
        }
    }

    companion object {
        const val SimNameLength = 10
        private val Order = listOf(Step.CONTACTS, Step.NOTIFICATIONS, Step.BATTERY, Step.IMPORT)

        // A name that this version does not know (kept from an older one) is read as "none".
        private fun stepOf(name: String): Step? = Step.entries.firstOrNull { it.name == name }
        private fun sourceOf(name: String): Source? = Source.entries.firstOrNull { it.name == name }
    }
}
