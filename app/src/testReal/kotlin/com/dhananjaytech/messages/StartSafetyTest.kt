package com.dhananjaytech.messages

import android.Manifest
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.SettingsCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowTelephony
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** The real app must always start and always send, and must read Android's messages as soon as it may. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = MessagesApplication::class)
class StartSafetyTest {
    private val app: MessagesApplication get() = ApplicationProvider.getApplicationContext()

    @Test fun aFailedFirstReadIsNotPermissionToShowMessages() = runBlocking {
        val file = File(app.filesDir, "settings.json").apply { mkdirs() }
        val data = RealParts(app).data
        data.settings.loaded()
        assertFalse(data.settings.known)
        val ports = Ports(data, null) { data.settings.loaded() }
        val first = async { ports.settings.first() }
        delay(250)
        assertFalse(first.isCompleted)
        assertTrue(file.delete())
        file.writeText(SettingsCodec.encode(AppSettings(startDone = true)))
        assertTrue(withTimeout(8_000) { first.await() }.startDone)
    }

    @Test
    fun theAppStartsAndTelephonyGetsSettingsWhenTheSettingsFileCannotBeReadOrWritten() {
        // A folder in the place of the file: every read and every write fails, as on a damaged or full disk.
        File(app.filesDir, "settings.json").mkdirs()

        val graph = runBlocking { realGraph(app) }
        // The app has marked the default settings with this phone's id.
        assertEquals(AppSettings(), graph.settings.settings.value.copy(phoneId = null))
        // What sending waits for (`Composer.send` reads the first value).
        val forSending = runBlocking { withTimeout(5_000) { Ports(app.parts.data, null, app.parts::settled).settings.first() } }
        assertEquals(AppSettings(), forSending.copy(phoneId = null))
        // What the last start page does. Before, this ended the app at every try, and nobody got into the app.
        runBlocking { graph.settings.update { it.copy(startDone = true) } }
        assertTrue(graph.settings.settings.value.startDone)
        assertTrue("written new", File(app.filesDir, "settings.json").isFile)
    }

    /** Storage that answers late: no page may be made with the default values, or the user sees the first-start page and no lock. */
    @Test
    fun noPageIsMadeBeforeTheSettingsAreRead() {
        val file = File(app.filesDir, "settings.json").apply { parentFile!!.mkdirs() }
        val real = File(app.filesDir, "real.json").apply { writeText(SettingsCodec.encode(AppSettings(startDone = true))) }
        // A pipe in the place of the file: the read waits until somebody writes.
        assertEquals(0, ProcessBuilder("mkfifo", file.path).start().waitFor())
        runBlocking {
            val graph = async(Dispatchers.Default) { realGraph(app) }
            delay(4_000)
            val early = graph.isCompleted
            // The reader holds the pipe, so the real file can take its place for every later read.
            withContext(Dispatchers.IO) { file.outputStream().use { pipe -> assertTrue(real.renameTo(file)); pipe.write(file.readBytes()) } }
            assertTrue("the settings are not the user's", withTimeout(10_000) { graph.await() }.settings.settings.first { it.startDone }.startDone)
            assertFalse("the app was ready before its settings were read", early)
        }
    }

    /** A new or lost index must be ready before the work that waits for the first rows, or the first SMS loses its quick notification. */
    @Test
    fun aNewIndexGetsTheUsersOwnWorkBackAtOnce() = runBlocking {
        val data = app.parts.data // made and started, as by an SMS: no page is opened
        assertTrue("still not back after 2.5 s", withTimeoutOrNull(2_500) { while (!data.ownCopy.isBack()) delay(50); true } == true)
    }

    /** Android's own settings can make the app the SMS app while it runs and is not in front. */
    @Test
    fun theRoleGivenWhileTheAppRunsStartsTheReadWithoutOpeningTheApp() {
        val readsByData = AtomicInteger()
        val store = object : ContentProvider() {
            override fun onCreate() = true
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor {
                // Telephony asks this store too; only a question of `:core:data` counts.
                if (Thread.currentThread().stackTrace.any { it.className.startsWith("com.dhananjaytech.messages.data.") }) readsByData.incrementAndGet()
                return MatrixCursor(projection ?: arrayOf("_id"))
            }
            override fun getType(uri: Uri): String? = null
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
        }
        for (authority in listOf("sms", "mms", "mms-sms")) ShadowContentResolver.registerProviderInternal(authority, store)
        shadowOf(app).grantPermissions(Manifest.permission.READ_SMS)

        val parts = app.parts // made and started without the role
        Thread.sleep(1_500)
        assertEquals("nothing is read without the role", 0, readsByData.get())

        ShadowTelephony.ShadowSms.setDefaultSmsPackage(app.packageName)
        parts.telephony.refresh() // what the receiver of Android's "default SMS app changed" does; no page is opened

        val end = System.currentTimeMillis() + 8_000
        while (readsByData.get() == 0 && System.currentTimeMillis() < end) Thread.sleep(100)
        assertTrue("the data layer did not read Android's store after the role came", readsByData.get() > 0)
    }
}
