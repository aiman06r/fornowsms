package com.dhananjaytech.messages.backup

import android.app.Application
import androidx.work.Configuration
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.dhananjaytech.messages.model.settings.BackupSchedule
import com.dhananjaytech.messages.model.settings.BackupSettings
import com.dhananjaytech.messages.model.BackupTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ScheduleTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private var time = ZonedDateTime.of(2026, 12, 25, 21, 0, 0, 0, ZoneId.of("Asia/Kolkata"))
    private lateinit var jobs: WorkManagerJobs

    @Before fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app, Configuration.Builder().setClock { time.toInstant().toEpochMilli() }.build())
        jobs = WorkManagerJobs(app) { time }
    }

    private fun planned(target: String): WorkInfo? =
        WorkManager.getInstance(app).getWorkInfosForUniqueWork(WorkManagerJobs.SCHEDULE + target).get().singleOrNull { !it.state.isFinished }

    @Test fun `the schedule follows the settings`() = runBlocking {
        jobs.schedule(BackupSettings(schedule = BackupSchedule.WEEKLY, driveSchedule = BackupSchedule.OFF, localFolder = "content://x", toDrive = true), signedIn = true)
        assertEquals(TimeUnit.DAYS.toMillis(7), planned("LOCAL_FILE")!!.periodicityInfo!!.repeatIntervalMillis)
        assertEquals(TimeUnit.DAYS.toMillis(7), planned("GOOGLE_DRIVE")!!.periodicityInfo!!.repeatIntervalMillis)
        assertEquals(NetworkType.UNMETERED, planned("GOOGLE_DRIVE")!!.constraints.requiredNetworkType)

        jobs.schedule(BackupSettings(schedule = BackupSchedule.MONTHLY, driveSchedule = BackupSchedule.DAILY, toDrive = true, wifiOnly = false), signedIn = true)
        assertNull(planned("LOCAL_FILE")) // no folder
        assertEquals(TimeUnit.DAYS.toMillis(30), planned("GOOGLE_DRIVE")!!.periodicityInfo!!.repeatIntervalMillis)
        assertEquals(NetworkType.CONNECTED, planned("GOOGLE_DRIVE")!!.constraints.requiredNetworkType)

        jobs.schedule(BackupSettings(schedule = BackupSchedule.DAILY, toDrive = true), signedIn = false)
        assertNull(planned("GOOGLE_DRIVE")) // off until the user signs in
        jobs.schedule(BackupSettings(schedule = BackupSchedule.OFF, localFolder = "content://x"), signedIn = false)
        assertNull(planned("LOCAL_FILE"))
    }

    @Test fun `the test of a backup is planned once a month, after the backups`() = runBlocking {
        fun test() = WorkManager.getInstance(app).getWorkInfosForUniqueWork(WorkManagerJobs.TEST).get().singleOrNull { !it.state.isFinished }
        val choice = BackupSettings(schedule = BackupSchedule.DAILY, localFolder = "content://x")
        jobs.schedule(choice, signedIn = false)
        val planned = test()!!
        assertEquals(TimeUnit.DAYS.toMillis(30), planned.periodicityInfo!!.repeatIntervalMillis)
        assertEquals(TimeUnit.DAYS.toMillis(29) + TimeUnit.HOURS.toMillis(7), planned.initialDelayMillis) // 21:00 to 04:00
        time = time.plusDays(3)
        jobs.schedule(choice, signedIn = false, after = BackupTarget.LOCAL_FILE)
        assertEquals(planned.id, test()!!.id) // a backup does not move it
        assertEquals(planned.initialDelayMillis, test()!!.initialDelayMillis)
        jobs.schedule(choice.copy(schedule = BackupSchedule.OFF), signedIn = false)
        assertNull(test())
    }

    @Test fun `every backup is planned for 3 in the night`() {
        val zone = ZoneId.of("Asia/Kolkata")
        fun at(day: Int, hour: Int, minute: Int = 0) = ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, zone)
        assertEquals(at(25, 3), WorkManagerJobs.nextNight(at(25, 2), 1))
        assertEquals(at(26, 3), WorkManagerJobs.nextNight(at(25, 3), 1))
        assertEquals(at(26, 3), WorkManagerJobs.nextNight(at(25, 21), 1))
        assertEquals(at(31, 3), WorkManagerJobs.nextNight(at(24, 3, 20), 7))
        val summerEnds = ZonedDateTime.of(2026, 10, 24, 12, 0, 0, 0, ZoneId.of("Europe/London"))
        assertEquals(3, WorkManagerJobs.nextNight(summerEnds, 1).hour)
    }

    @Test fun `after a late run the next backup is again at 3`() = runBlocking {
        val choice = BackupSettings(schedule = BackupSchedule.WEEKLY, localFolder = "content://x")
        jobs.schedule(choice, signedIn = false)
        time = ZonedDateTime.of(2026, 12, 26, 9, 47, 0, 0, time.zone) // the phone was off at 3
        jobs.schedule(choice, signedIn = false, after = BackupTarget.LOCAL_FILE)
        assertEquals(ZonedDateTime.of(2027, 1, 2, 3, 0, 0, 0, time.zone).toInstant().toEpochMilli(), planned("LOCAL_FILE")!!.nextScheduleTimeMillis)
    }

    @Test fun `a manual Drive backup needs the same network as a scheduled one`() = runBlocking {
        for ((wifiOnly, type) in listOf(true to NetworkType.UNMETERED, false to NetworkType.CONNECTED)) {
            val waiting = launch(Dispatchers.Default) { jobs.backUpNow(BackupTarget.GOOGLE_DRIVE, BackupSettings(wifiOnly = wifiOnly)) }
            val found = withTimeout(20_000) { WorkManager.getInstance(app).getWorkInfosForUniqueWorkFlow(WorkManagerJobs.NOW + "GOOGLE_DRIVE").first { all -> all.any { !it.state.isFinished } } }
            assertEquals(type, found.single { !it.state.isFinished }.constraints.requiredNetworkType)
            jobs.cancelRunning()
            withTimeout(20_000) { waiting.join() }
        }
    }

    @Test fun `switching Drive off cancels a manual upload waiting for Wi-Fi`() = runBlocking {
        val name = WorkManagerJobs.NOW + BackupTarget.GOOGLE_DRIVE.name
        val states = WorkManager.getInstance(app).getWorkInfosForUniqueWorkFlow(name)
        val waiting = launch(Dispatchers.Default) { jobs.backUpNow(BackupTarget.GOOGLE_DRIVE, BackupSettings(toDrive = true)) }
        withTimeout(20_000) { states.first { all -> all.any { !it.state.isFinished } } }
        jobs.schedule(BackupSettings(toDrive = false), signedIn = true)
        try {
            assertEquals(WorkInfo.State.CANCELLED, states.first().single().state)
        } finally {
            jobs.cancelRunning()
            waiting.join()
        }
    }

    @Test fun `opening the app does not move the backup away from 3 in the night`() = runBlocking {
        val choice = BackupSettings(schedule = BackupSchedule.DAILY, localFolder = "content://x")
        val night = time.plusDays(1).withHour(3).toInstant().toEpochMilli()
        jobs.schedule(choice, signedIn = false)
        assertEquals(night, planned("LOCAL_FILE")!!.nextScheduleTimeMillis)
        time = time.plusHours(5)
        jobs.schedule(choice, signedIn = false)
        assertEquals(night, planned("LOCAL_FILE")!!.nextScheduleTimeMillis)
        time = time.plusHours(6) // the phone was off at 3: the backup is late, but it is not skipped
        jobs.schedule(choice, signedIn = false)
        assertEquals(night, planned("LOCAL_FILE")!!.nextScheduleTimeMillis)
    }
}
