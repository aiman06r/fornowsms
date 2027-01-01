package com.dhananjaytech.messages

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.testing.FakeAppUpdateManager
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.InstallErrorCode
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

private const val HOUR = 60 * 60_000L
private const val DAY = 24 * HOUR

/** With Google's own stand-in for Google Play. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class PlayUpdatesTest {
    private val app = RuntimeEnvironment.getApplication()
    private val play = FakeAppUpdateManager(app)
    private var time = 1_798_000_000_000
    private var updates = open()
    /** The app was closed and starts again. */
    private fun open(play: AppUpdateManager = this.play) = PlayUpdates(play, app.getSharedPreferences("test", Context.MODE_PRIVATE)) { time }
    private val ask = object : ActivityResultLauncher<IntentSenderRequest>() {
        override val contract: ActivityResultContract<IntentSenderRequest, *> = ActivityResultContracts.StartIntentSenderForResult()
        override fun launch(input: IntentSenderRequest, options: androidx.core.app.ActivityOptionsCompat?) = Unit
        override fun unregister() = Unit
    }
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    /** The Messages page comes to the front. */
    private fun visit(): UpdateStep { if (updates.due()) updates.look(); idle(); return updates.step.value }

    @Test fun `without a newer version nothing is shown and Play is asked again after some hours only`() {
        play.setUpdateNotAvailable()
        assertEquals(UpdateStep.NONE, visit())
        play.setUpdateAvailable(6)
        time += 5 * HOUR
        assertEquals(UpdateStep.NONE, visit())
        updates = open() // also not after a new start
        assertEquals(UpdateStep.NONE, visit())
        time += HOUR
        assertEquals(UpdateStep.OFFERED, visit())
    }

    @Test fun `an update is downloaded while the user goes on, and a restart installs it`() {
        play.setUpdateAvailable(6)
        assertEquals(UpdateStep.OFFERED, visit())
        updates.update(ask)
        assertTrue(play.isConfirmationDialogVisible)
        assertEquals(AppUpdateType.FLEXIBLE, play.typeForUpdateInProgress)
        assertEquals(UpdateStep.NONE, updates.step.value)
        play.userAcceptsUpdate()
        updates.answered(Activity.RESULT_OK)
        play.downloadStarts(); idle()
        assertEquals(UpdateStep.NONE, visit())
        play.downloadCompletes(); idle()
        assertEquals(UpdateStep.READY, updates.step.value)
        updates.restart(); idle()
        assertTrue(play.isInstallSplashScreenVisible)
    }

    @Test fun `a download that ended while the app was closed is seen at the next start`() {
        play.setUpdateAvailable(6)
        visit()
        updates.update(ask)
        play.userAcceptsUpdate()
        updates.answered(Activity.RESULT_OK)
        play.downloadStarts()
        updates = open()
        play.downloadCompletes()
        time += 60_000
        assertEquals(UpdateStep.READY, visit())
        updates.later()
        assertEquals(UpdateStep.NONE, visit()) // quiet for some hours, then the downloaded version is offered again
        time += 6 * HOUR
        assertEquals(UpdateStep.READY, visit())
    }

    @Test fun `later is quiet for five days for this version, not for the next one`() {
        play.setUpdateAvailable(6)
        visit()
        updates.later()
        assertEquals(UpdateStep.NONE, updates.step.value)
        time += 4 * DAY
        updates = open()
        assertEquals(UpdateStep.NONE, visit())
        play.setUpdateAvailable(7)
        time += 6 * HOUR
        assertEquals(UpdateStep.OFFERED, visit())
        updates.later()
        time += 5 * DAY
        assertEquals(UpdateStep.OFFERED, visit())
    }

    @Test fun `no in Play's own window counts as later`() {
        play.setUpdateAvailable(6)
        visit()
        updates.update(ask)
        play.userRejectsUpdate()
        updates.answered(Activity.RESULT_CANCELED)
        assertFalse(updates.due())
        time += DAY
        assertEquals(UpdateStep.NONE, visit())
        time += 5 * DAY
        assertEquals(UpdateStep.OFFERED, visit())
    }

    @Test fun `only a high priority opens Play's full page at once`() {
        play.setUpdateAvailable(6)
        play.setUpdatePriority(3)
        assertEquals(UpdateStep.OFFERED, visit())
        assertFalse(play.isImmediateFlowVisible)
        play.setUpdatePriority(4)
        time += 6 * HOUR
        // Play's answer opens nothing by itself: the user may be somewhere else by now.
        assertEquals(UpdateStep.URGENT, visit())
        assertFalse(play.isImmediateFlowVisible)
        updates.update(ask)
        assertTrue(play.isImmediateFlowVisible)
        assertEquals(UpdateStep.NONE, updates.step.value)
        // Said no: once more after some hours, never in a circle.
        play.userRejectsUpdate()
        updates.answered(Activity.RESULT_CANCELED)
        assertFalse(updates.due())
    }

    @Test fun `a high priority that Play does not allow at once is offered like any other`() {
        play.setUpdateAvailable(6, AppUpdateType.FLEXIBLE)
        play.setUpdatePriority(5)
        assertEquals(UpdateStep.OFFERED, visit())
    }

    @Test fun `a download that fails is silent`() {
        play.setUpdateAvailable(6)
        visit()
        updates.update(ask)
        play.userAcceptsUpdate()
        updates.answered(Activity.RESULT_OK)
        play.downloadStarts()
        play.setInstallErrorCode(InstallErrorCode.ERROR_INTERNAL_ERROR)
        play.downloadFails(); idle()
        assertEquals(UpdateStep.NONE, updates.step.value)
        assertFalse(updates.due())
    }

    /** No Play, no network, a broken Play: an answer with an error, or an exception at once. */
    @Test fun `errors of Play are never seen`() {
        play.setInstallErrorCode(InstallErrorCode.ERROR_API_NOT_AVAILABLE)
        assertEquals(UpdateStep.NONE, visit())
        val broken = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(AppUpdateManager::class.java)) { _, _, _ -> error("broken") } as AppUpdateManager
        time += DAY
        updates = open(broken)
        assertEquals(UpdateStep.NONE, visit())
        updates.update(ask)
        updates.restart()
        updates.later()
        assertEquals(UpdateStep.NONE, updates.step.value)
    }

    @Test fun `an app that did not come from Google Play does not ask`() {
        assertNull(playUpdates(app))
        shadowOf(app.packageManager).setInstallSourceInfo(app.packageName, "org.fdroid.fdroid", "org.fdroid.fdroid")
        assertNull(playUpdates(app))
        shadowOf(app.packageManager).setInstallSourceInfo(app.packageName, "com.android.vending", "com.android.vending")
        assertTrue(playUpdates(app) is PlayUpdates)
    }
}
