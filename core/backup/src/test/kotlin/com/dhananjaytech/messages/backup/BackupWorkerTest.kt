package com.dhananjaytech.messages.backup

import android.app.Application
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.work.ForegroundInfo
import androidx.work.ForegroundUpdater
import androidx.work.ListenableWorker.Result
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.work.workDataOf
import com.dhananjaytech.messages.model.BackupError
import com.dhananjaytech.messages.model.BackupTarget
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.BackupSchedule
import com.dhananjaytech.messages.model.settings.BackupSettings
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.ZonedDateTime
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HostApp : Application(), BackupHost { override lateinit var backupEngine: BackupEngine }

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = HostApp::class)
class BackupWorkerTest {
    @get:Rule val temp = TemporaryFolder()
    private val app: HostApp get() = RuntimeEnvironment.getApplication() as HostApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val phone by lazy { FakePhone(AppSettings(backup = BackupSettings(schedule = BackupSchedule.WEEKLY, localFolder = temp.root.path))) }
    private var time = ZonedDateTime.parse("2026-12-25T21:00:00+05:30[Asia/Kolkata]")
    private lateinit var jobs: WorkManagerJobs
    private val documents = DiskDocuments()

    @Before fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        jobs = WorkManagerJobs(app) { time }
        app.backupEngine = BackupEngine(
            store = phone.store, content = phone.content, settings = phone.settings, documents = documents, sealer = TestSealer, jobs = jobs, scope = scope,
            files = temp.newFolder("private"), scratch = temp.newFolder("scratch"), google = null,
            network = { Network.FREE }, freeBytes = { Long.MAX_VALUE }, device = "Test phone", appVersion = "1",
        )
        phone.store.add(mms(1), picture(5_000))
    }

    @After fun stop() = scope.cancel()

    private class Answer : CompletableFuture<Void?>(), ListenableFuture<Void?> {
        override fun addListener(listener: Runnable, executor: Executor) { whenComplete { _, _ -> executor.execute(listener) } }
    }

    private fun worker(scheduled: Boolean = false, tries: Int = 0, foreground: ForegroundUpdater = ForegroundUpdater { _, _, _ -> Answer().apply { complete(null) } }) =
        TestListenableWorkerBuilder<BackupWorker>(app)
            .setInputData(workDataOf(BackupWorker.TARGET to BackupTarget.LOCAL_FILE.name, BackupWorker.SCHEDULED to scheduled))
            .setRunAttemptCount(tries).setForegroundUpdater(foreground).build()

    private fun tester(tries: Int = 0) = TestListenableWorkerBuilder<BackupWorker>(app).setInputData(workDataOf(BackupWorker.TEST to true)).setRunAttemptCount(tries).build()

    @Test fun `the monthly test reads the newest backup, and comes later when there is none`() = runBlocking {
        assertEquals(Result.retry(), tester().doWork())
        assertEquals(Result.failure(), tester(BackupWorker.TRIES).doWork()) // the next month
        worker().doWork()
        assertEquals(Result.success(), tester().doWork())
        assertEquals(listOf(null, 1, 1), app.backupEngine.lastCheck.value!!.run { listOf(error, messages, pictures) })
        java.io.File(temp.root, copies().single()).run { writeBytes(readBytes().also { it[it.size / 2]++ }) }
        assertEquals(Result.success(), tester().doWork()) // the test was made, its result is on the page
        assertEquals(BackupError.BAD_FILE, app.backupEngine.lastCheck.value!!.error)
    }

    private fun copies() = temp.root.list()!!.filter { it.startsWith("sms-backup-") }

    @Test fun `a backup is foreground work with progress, and its button stops it`() = runBlocking {
        val shown = CopyOnWriteArrayList<ForegroundInfo>()
        phone.store.onReadMms = {
            while (shown.isEmpty()) Thread.sleep(5)
            BackupStopReceiver().onReceive(app, Intent())
        }
        assertEquals(Result.failure(), worker(foreground = { _, _, info -> shown += info; Answer().apply { complete(null) } }).doWork())
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, shown[0].foregroundServiceType)
        assertEquals("Stop", shown[0].notification.actions.single().title)
        assertEquals("Backing up messages", shown[0].notification.extras.getString("android.title"))
        assertNull(app.backupEngine.problem.value) // the user wanted it
        assertEquals(emptyList(), copies())
    }

    @Test fun `without the right to run in the foreground the backup is made all the same`() = runBlocking {
        assertEquals(Result.success(), worker(foreground = { _, _, _ -> Answer().apply { completeExceptionally(IllegalStateException("not allowed")) } }).doWork())
        assertEquals(1, copies().size)
    }

    @Test fun `a scheduled backup plans the next one for 3 in the night`() = runBlocking {
        jobs.schedule(phone.settings.settings.value.backup, signedIn = false)
        time = ZonedDateTime.parse("2026-12-26T03:12:00+05:30[Asia/Kolkata]")
        assertEquals(Result.success(), worker(scheduled = true).doWork())
        val planned = WorkManager.getInstance(app).getWorkInfosForUniqueWork(WorkManagerJobs.SCHEDULE + "LOCAL_FILE").get().single()
        assertEquals(ZonedDateTime.parse("2027-01-02T03:00:00+05:30[Asia/Kolkata]").toInstant().toEpochMilli(), planned.nextScheduleTimeMillis)
    }

    private fun plannedAt() = WorkManager.getInstance(app).getWorkInfosForUniqueWork(WorkManagerJobs.SCHEDULE + "LOCAL_FILE").get().single().nextScheduleTimeMillis

    @Test fun `a weekly backup that Android stopped five times is tried again in the next night`() = runBlocking {
        jobs.schedule(phone.settings.settings.value.backup, signedIn = false)
        time = ZonedDateTime.parse("2026-12-26T05:00:00+05:30[Asia/Kolkata]")
        assertEquals(Result.failure(), worker(scheduled = true, tries = BackupWorker.TRIES).doWork())
        assertTrue(copies().isEmpty())
        assertEquals(ZonedDateTime.parse("2026-12-27T03:00:00+05:30[Asia/Kolkata]").toInstant().toEpochMilli(), plannedAt())
    }

    @Test fun `a night without settings ends with a word, whatever try it is`() = runBlocking {
        phone.settings.full = true
        for (tries in listOf(0, BackupWorker.TRIES)) {
            app.backupEngine.checkFolder()
            assertEquals(Result.failure(), worker(scheduled = true, tries = tries).doWork())
            assertEquals(BackupError.NO_SPACE, app.backupEngine.state.value.errors[BackupTarget.LOCAL_FILE], "$tries")
        }
    }

    @Test fun `a backup that gets further in every run may be stopped more than five times`() = runBlocking {
        val folder = documents.folder(temp.root.path) as DiskFolder
        val job = scope.async(start = CoroutineStart.LAZY) { app.backupEngine.runBackup(BackupTarget.LOCAL_FILE) }
        folder.onOpenIn = { job.cancel() }
        job.join()
        folder.onOpenIn = {}
        assertEquals(1, app.backupEngine.state.value.waiting.size)
        assertEquals(Result.success(), worker(scheduled = true, tries = BackupWorker.TRIES + 3).doWork())
        assertEquals(1, copies().size)
        assertEquals(emptyList(), app.backupEngine.state.value.waiting)
    }
}
