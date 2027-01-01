package com.dhananjaytech.messages.data.work

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkRequest
import androidx.work.WorkerParameters
import com.dhananjaytech.messages.data.DataLayer
import java.util.concurrent.TimeUnit

/** The `Application` implements this, so that a worker finds the one data layer of the process. */
interface DataOwner { val data: DataLayer }

private val Context.data: DataLayer? get() = (applicationContext as? DataOwner)?.data

/** Finishes the first import when the app is closed or killed. */
class ImportWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val data = applicationContext.data ?: return Result.failure()
        data.settings.loaded()
        // Not the default app: nothing to do until it is, and then the app starts this again.
        return if (data.syncer.sync() || !data.canRead) Result.success() else Result.retry()
    }
}

/** Once a day: one full comparison with Android's store, clean-up rules, the bin, and the copy of the user's own work. */
class CleanUpWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val data = applicationContext.data ?: return Result.failure()
        data.settings.loaded()
        data.syncer.sync(again = true)
        // Nothing is deleted with settings that were not read, or while the user's stars are only in the copy.
        if (data.settings.read() && data.ownCopy.isBack()) {
            data.cleanUp.runInBackground()
            data.cleanUp.purge()
        }
        data.ownCopy.write()
        return Result.success()
    }
}

/** Runs when the oldest code is due, deletes what is due, and plans the next run. */
class CodesWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val data = applicationContext.data ?: return Result.failure()
        if (!data.settings.read() || !data.ownCopy.isBack()) return Result.retry()
        data.cleanUp.deleteOldCodes()
        data.planCodes(replace = true, fromWorker = true)
        return Result.success()
    }
}

/** The AI model reads old messages while the phone charges or lies still; see `ModelRead`. */
class ModelWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val data = applicationContext.data ?: return Result.failure()
        // Without a model in the app nothing is left to do. A build before may have planned this.
        val model = data.modelRead ?: return Result.success()
        if (!data.canRead) return Result.success()
        data.settings.loaded()
        data.syncer.sync(onlyIfChanged = true)
        return if (!data.canRead || model.inBackground(LIMIT)) Result.success() else Result.retry()
    }

    /** Android ends a job after ten minutes. */
    private companion object { const val LIMIT = 9 * 60_000L }
}

class WorkPlan(private val context: Context) {
    private val work get() = WorkManager.getInstance(context)

    /** After a kill Android waits this long before it starts the work again; without this it is 30 seconds. */
    fun import() {
        val request = OneTimeWorkRequestBuilder<ImportWorker>().setBackoffCriteria(BackoffPolicy.EXPONENTIAL, WorkRequest.MIN_BACKOFF_MILLIS, TimeUnit.MILLISECONDS).build()
        work.enqueueUniqueWork("import", ExistingWorkPolicy.KEEP, request)
    }

    /** Charging or lying still, whatever comes first: each is a job of its own, because Android wants all conditions of one job. */
    fun model() {
        fun plan(name: String, on: Constraints.Builder) =
            work.enqueueUniqueWork(name, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<ModelWorker>().setConstraints(on.setRequiresBatteryNotLow(true).build()).build())
        plan("model-charging", Constraints.Builder().setRequiresCharging(true))
        plan("model-idle", Constraints.Builder().setRequiresDeviceIdle(true))
    }

    fun daily() {
        val request = PeriodicWorkRequestBuilder<CleanUpWorker>(1, TimeUnit.DAYS).setInitialDelay(6, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build()).build()
        work.enqueueUniquePeriodicWork("clean-up", ExistingPeriodicWorkPolicy.KEEP, request)
    }

    fun codes(delayMs: Long, replace: Boolean, append: Boolean) {
        val policy = if (append) ExistingWorkPolicy.APPEND_OR_REPLACE else if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        work.enqueueUniqueWork("codes", policy, OneTimeWorkRequestBuilder<CodesWorker>().setInitialDelay(delayMs.coerceAtLeast(0), TimeUnit.MILLISECONDS).build())
    }

    fun noCodes() { work.cancelUniqueWork("codes") }
}
