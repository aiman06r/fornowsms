package com.dhananjaytech.messages.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.dhananjaytech.messages.design.motion.AppHaptics
import com.dhananjaytech.messages.design.phone.SafeWrites
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.BackupError
import com.dhananjaytech.messages.model.BackupRepository
import com.dhananjaytech.messages.model.BackupTarget
import com.dhananjaytech.messages.model.ImportResult
import java.util.WeakHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive

/** What came of the jobs of the Backup page. It outlives the page, so a result waits there until the user has seen it. */
@Stable
internal class JobNews {
    /** The backup and the restore that were tapped and are not yet at their end. Each run is an object of its own. */
    var backup by mutableStateOf<Any?>(null)
    var restore by mutableStateOf<Any?>(null)
    var saved by mutableStateOf(false)
    var restored by mutableStateOf<ImportResult?>(null)
    var fromBackup by mutableStateOf(false)
    var seen by mutableStateOf<BackupError?>(null)
    /** The last file came through "Import", so its error is about that file. */
    var importing by mutableStateOf(false)
}

/** Only for the main thread. */
private val newsOf = WeakHashMap<BackupRepository, JobNews>()

/** The backup or restore that the user started on this page, from the tap to its result. */
@Stable
internal class BackupJobs(
    private val graph: AppGraph, private val news: JobNews, private val writes: SafeWrites, private val scope: CoroutineScope, private val haptics: AppHaptics,
) {
    private val backup = graph.backup
    /** Tapped and not yet at its end. */
    val saving get() = news.backup != null
    val restoring get() = news.restore != null
    /** Every place has just got its backup: the button shows a tick. */
    val saved get() = news.saved
    /** The numbers of a finished restore or import, until the user has seen them. */
    val restored get() = news.restored
    /** [restored] comes from a backup of this app, not from an imported file. */
    val fromBackup get() = news.fromBackup
    /** The error that the user has already read in a sheet or put away. The same one from a new job counts as new. */
    val seen get() = news.seen
    val importing get() = news.importing

    private fun lastAt(target: BackupTarget) = backup.state.value.run { if (target == BackupTarget.LOCAL_FILE) lastLocalAt else lastDriveAt }

    /** One place after the other. A failure in one does not stop the next, and it shows beside its own place. */
    fun backUp(targets: List<BackupTarget>) {
        val run = Any()
        news.backup = run
        news.saved = false
        writes.write(onFull = { if (news.backup === run) news.backup = null }) {
            var good = true
            for (target in targets) {
                if (target == BackupTarget.GOOGLE_DRIVE && !graph.settings.settings.value.backup.toDrive) {
                    good = false
                    continue
                }
                val before = lastAt(target)
                backup.backUp(target)
                // Cancelled in the meantime: there is nothing to celebrate.
                if (news.backup !== run) return@write
                // An older copy may be finished while the new one stopped on its way, or could not even begin.
                if (lastAt(target) == before || backup.state.value.run { waiting.any { it.target == target } || errors[target] != null }) good = false
            }
            news.backup = null
            if (!good) return@write
            news.saved = true
            if (scope.isActive) haptics.confirm()
        }
    }

    /** Without [withSettings] a stopped restore keeps the choice that the user made for it. */
    fun restore(withSettings: Boolean? = null) {
        val run = Any()
        news.restore = run
        forgetSeen()
        writes.write(onFull = { if (news.restore === run) news.restore = null }) {
            backup.startRestore(withSettings)
            // Cancelled in the meantime, and perhaps started again.
            if (news.restore !== run) return@write
            news.restore = null
            if (backup.state.value.jobProblem == null && backup.openRestore.value == null) {
                if (scope.isActive) haptics.confirm()
                show(backup.lastResult.value, fromBackup = true)
            }
        }
    }

    /** Only a finished job has a result. Cancel on the page stops the file job, not the caller. */
    suspend fun <T : Any> fileResult(work: suspend () -> T): T? = try {
        work().takeIf { backup.state.value.jobProblem == null }
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive()
        null
    }

    fun show(result: ImportResult?, fromBackup: Boolean) {
        news.fromBackup = fromBackup
        news.restored = result
    }

    fun resultSeen() { news.restored = null }
    fun tickSeen() { news.saved = false }
    fun errorSeen() { news.seen = backup.state.value.error }
    /** Another job begins, and its error is a new one. */
    fun forgetSeen(importing: Boolean = false) { news.seen = null; news.importing = importing }

    /** A backup is about to be read for a restore. */
    fun preparing() { news.importing = false }

    fun cancel() {
        news.backup = null
        news.restore = null
        backup.cancel()
    }
}

@Composable
internal fun rememberBackupJobs(graph: AppGraph, page: PageState): BackupJobs {
    val scope = rememberCoroutineScope()
    val haptics = AppTheme.haptics
    val jobs = remember(graph, page) { BackupJobs(graph, newsOf.getOrPut(graph.backup) { JobNews() }, page.writes, scope, haptics) }
    LaunchedEffect(jobs, jobs.saved) { if (jobs.saved) { delay(2_000); jobs.tickSeen() } }
    return jobs
}
