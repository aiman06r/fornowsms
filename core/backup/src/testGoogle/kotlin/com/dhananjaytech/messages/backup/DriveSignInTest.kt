package com.dhananjaytech.messages.backup

import android.os.Bundle
import com.dhananjaytech.messages.backup.drive.DriveSignInActivity
import com.dhananjaytech.messages.backup.drive.GoogleAccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** This phone has no Google Play, so Google refuses every question and the window must close. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = HostApp::class)
class DriveSignInTest {
    @get:Rule val temp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val app get() = RuntimeEnvironment.getApplication() as HostApp

    @Before fun setUp() {
        val phone = FakePhone()
        val jobs = object : BackupJobs {
            override suspend fun backUpNow(target: com.dhananjaytech.messages.model.BackupTarget, settings: com.dhananjaytech.messages.model.settings.BackupSettings) = Unit
            override suspend fun restore() = Unit
            override suspend fun schedule(settings: com.dhananjaytech.messages.model.settings.BackupSettings, signedIn: Boolean, after: com.dhananjaytech.messages.model.BackupTarget?, soon: Boolean) = Unit
            override fun cancelRunning() = Unit
        }
        app.backupEngine = BackupEngine(
            store = phone.store, content = phone.content, settings = phone.settings, documents = DiskDocuments(), sealer = TestSealer, jobs = jobs, scope = scope,
            files = temp.newFolder("private"), scratch = temp.newFolder("scratch"), google = GoogleAccess(app),
            network = { Network.FREE }, freeBytes = { Long.MAX_VALUE }, device = "Test phone", appVersion = "1",
        )
    }

    @After fun stop() = scope.cancel()

    private fun closes(state: Bundle?): Boolean {
        val window = Robolectric.buildActivity(DriveSignInActivity::class.java).create(state).get()
        repeat(100) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            if (window.isFinishing) return true
            Thread.sleep(20)
        }
        return false
    }

    @Test fun `a phone that is turned before Google's window opened does not stay blocked`() {
        assertTrue(closes(null))
        assertTrue(closes(Bundle()))
    }

    @Test fun `under Google's open window nothing is asked twice`() = assertFalse(closes(Bundle().apply { putBoolean("asked", true) }))
}
