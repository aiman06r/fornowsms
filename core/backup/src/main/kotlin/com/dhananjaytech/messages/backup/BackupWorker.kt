package com.dhananjaytech.messages.backup

import android.annotation.SuppressLint
import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import androidx.work.workDataOf
import com.dhananjaytech.messages.model.BackupProgress
import com.dhananjaytech.messages.model.BackupTarget
import com.dhananjaytech.messages.model.settings.BackupSchedule
import com.dhananjaytech.messages.model.settings.BackupSettings
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/**
 * Runs one backup or restore as foreground work. Android 12 and later refuse that for a job that starts while the app
 * is closed; such a job may be stopped after ten minutes. After a stop WorkManager starts it again: a restore,
 * the check of a new file and a Drive upload go on where they were. Only writing the file starts from the beginning.
 */
class BackupWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    private val target = inputData.getString(TARGET)?.let(BackupTarget::valueOf)
    private val scheduled = inputData.getBoolean(SCHEDULED, false)
    private val testing = inputData.getBoolean(TEST, false)

    override suspend fun getForegroundInfo(): ForegroundInfo = BackupNotification(applicationContext).info(null, restoring = target == null)

    override suspend fun doWork(): Result {
        val engine = (applicationContext as? BackupHost)?.backupEngine ?: return Result.failure()
        // Another job had the right of way: the test comes later.
        if (testing) return if (engine.readBack(BackupTarget.LOCAL_FILE) != null) Result.success() else if (runAttemptCount < TRIES) Result.retry() else Result.failure()
        val outcome = if (runAttemptCount >= TRIES && !movesOn(engine)) Outcome.FAILED else coroutineScope {
            val shown = launch { showProgress(engine) }
            val outcome = if (target == null) engine.runRestore(::whyStopped) else engine.runBackup(target, inputData.getLong(ASKED_AT, 0), ::whyStopped)
            shown.cancel()
            outcome
        }
        // The user is looking at a manual backup: show the problem instead of trying later in silence.
        if (outcome == Outcome.TRY_LATER && scheduled && (runAttemptCount + 1 < TRIES || movesOn(engine))) return Result.retry()
        // Also after "Back up now": what is left of it goes on in the next night, when there is a schedule.
        if (target != null && (scheduled || outcome != Outcome.DONE && movesOn(engine))) engine.planNext(target, done = outcome == Outcome.DONE)
        return if (outcome == Outcome.DONE) Result.success() else Result.failure()
    }

    private suspend fun movesOn(engine: BackupEngine) = target != null && engine.movesOn(target)

    /**
     * Null = the user or the settings ended this job. "New API": only Android 12 and later give their own reason. Before
     * that the call is safe, a cancel by the app is still known, and any other stop is [BackupProblem.STOPPED].
     */
    @SuppressLint("NewApi")
    private fun whyStopped(): BackupProblem? = when (stopReason) {
        WorkInfo.STOP_REASON_CANCELLED_BY_APP -> null
        WorkInfo.STOP_REASON_CONSTRAINT_CONNECTIVITY -> BackupProblem.NO_NETWORK
        else -> BackupProblem.STOPPED
    }

    private suspend fun showProgress(engine: BackupEngine) {
        if (scheduled) delay(10_000) // most are ready by then, and need no notification at night
        engine.state.map { it.running }.distinctUntilChanged().conflate().takeWhile(::show).collect()
    }

    /** False when Android does not allow foreground work now. The backup goes on without it. */
    private suspend fun show(progress: BackupProgress?): Boolean {
        try {
            setForeground(BackupNotification(applicationContext).info(progress, restoring = target == null))
        } catch (_: IllegalStateException) {
            return false
        }
        delay(1_000)
        return true
    }

    internal companion object {
        const val TARGET = "target"
        const val SCHEDULED = "scheduled"
        const val TEST = "test"
        const val ASKED_AT = "askedAt"
        /** So many runs in a row that got no further. */
        const val TRIES = 5
    }
}

internal class WorkManagerJobs(private val context: Context, private val now: () -> ZonedDateTime = ZonedDateTime::now) : BackupJobs {
    private val manager get() = WorkManager.getInstance(context)

    override suspend fun backUpNow(target: BackupTarget, settings: BackupSettings) = runNow(
        NOW + target.name,
        OneTimeWorkRequestBuilder<BackupWorker>().setInputData(workDataOf(BackupWorker.TARGET to target.name, BackupWorker.ASKED_AT to now().toInstant().toEpochMilli())).setConstraints(needs(target, settings).build()),
    )

    override suspend fun restore() = runNow(RESTORE, OneTimeWorkRequestBuilder<BackupWorker>())

    private suspend fun runNow(name: String, request: OneTimeWorkRequest.Builder) {
        val jobs = manager.getWorkInfosForUniqueWorkFlow(name)
        // One that Android stopped waits for its next turn. The user wants it now.
        val policy = if (jobs.first().any { it.state == WorkInfo.State.RUNNING }) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE
        manager.enqueueUniqueWork(name, policy, request.build()).await()
        jobs.first { all -> all.all { it.state.isFinished || it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount > 0 } }
    }

    private fun needs(target: BackupTarget, settings: BackupSettings) = Constraints.Builder().setRequiredNetworkType(
        when {
            target == BackupTarget.LOCAL_FILE -> NetworkType.NOT_REQUIRED
            settings.wifiOnly -> NetworkType.UNMETERED
            else -> NetworkType.CONNECTED
        },
    )

    override suspend fun schedule(settings: BackupSettings, signedIn: Boolean, after: BackupTarget?, soon: Boolean) {
        if (!settings.toDrive) manager.cancelUniqueWork(NOW + BackupTarget.GOOGLE_DRIVE.name).await()
        repeat(BackupTarget.LOCAL_FILE, settings.schedule.days().takeIf { settings.localFolder != null }, settings, after, soon)
        // One schedule for all places. `driveSchedule` is not read any more.
        repeat(BackupTarget.GOOGLE_DRIVE, settings.schedule.days().takeIf { settings.toDrive && signedIn }, settings, after, soon)
        testMonthly(settings.schedule != BackupSchedule.OFF && settings.localFolder != null)
    }

    /** Only the file on the phone: a copy on Drive would have to be loaded for it. An hour after the backups. */
    private suspend fun testMonthly(on: Boolean) {
        if (!on) { manager.cancelUniqueWork(TEST); return }
        val wait = Duration.between(now(), nextNight(now(), TEST_DAYS).plusHours(1))
        val request = PeriodicWorkRequestBuilder<BackupWorker>(TEST_DAYS, TimeUnit.DAYS)
            .setInitialDelay(wait)
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
            .setInputData(workDataOf(BackupWorker.TEST to true))
            .build()
        manager.enqueueUniquePeriodicWork(TEST, ExistingPeriodicWorkPolicy.KEEP, request).await()
    }

    private fun BackupSchedule.days(): Long? = when (this) {
        BackupSchedule.OFF -> null
        BackupSchedule.DAILY -> 1L
        BackupSchedule.WEEKLY -> 7L
        BackupSchedule.MONTHLY -> 30L
    }

    private suspend fun repeat(target: BackupTarget, days: Long?, settings: BackupSettings, after: BackupTarget?, soon: Boolean) {
        val name = SCHEDULE + target.name
        if (days == null) {
            manager.cancelUniqueWork(name)
            return
        }
        val needs = needs(target, settings).setRequiresBatteryNotLow(true).build()
        val planned = manager.getWorkInfosForUniqueWorkFlow(name).first().firstOrNull { !it.state.isFinished }
        val same = planned?.periodicityInfo?.repeatIntervalMillis == TimeUnit.DAYS.toMillis(days) && planned.constraints.requiredNetworkType == needs.requiredNetworkType
        // Opening the app changes nothing, so a backup that missed its night still runs as soon as it can.
        if (same && after != target) return
        val next = nextNight(now(), if (after == target && !soon) days else 1)
        val request = PeriodicWorkRequestBuilder<BackupWorker>(days, TimeUnit.DAYS)
            // Without this every run would count from the end of the last one, and the time would move through the day.
            .setNextScheduleTimeOverride(next.toInstant().toEpochMilli())
            .setConstraints(needs)
            .setInputData(workDataOf(BackupWorker.TARGET to target.name, BackupWorker.SCHEDULED to true))
            .build()
        manager.enqueueUniquePeriodicWork(name, ExistingPeriodicWorkPolicy.UPDATE, request).await()
    }

    override fun cancelRunning() {
        manager.cancelUniqueWork(RESTORE)
        BackupTarget.entries.forEach { manager.cancelUniqueWork(NOW + it.name) }
    }

    internal companion object {
        const val NOW = "backup-now-"
        const val SCHEDULE = "backup-schedule-"
        const val RESTORE = "backup-restore"
        const val TEST = "backup-test"
        private const val TEST_DAYS = 30L
        private val NIGHT = LocalTime.of(3, 0)

        /** 03:00 in the night that ends the [days]th day from now. */
        fun nextNight(now: ZonedDateTime, days: Long): ZonedDateTime {
            val today = now.with(NIGHT)
            return (if (today.isAfter(now)) today else today.plusDays(1)).plusDays(days - 1)
        }
    }
}
