package com.dhananjaytech.messages

import android.content.Context
import android.content.pm.PackageManager
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** The promise of PRIVACY.md: only the encrypted Google Drive backup may use the internet, and only Google's addresses. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = MessagesApplication::class)
class NetworkTest {
    private val app get() = RuntimeEnvironment.getApplication()

    /** A library that brings a permission of its own fails here. */
    @Test fun theMergedManifestHasOnlyTheKnownPermissions() {
        val known = setOf(
            "READ_SMS", "SEND_SMS", "RECEIVE_SMS", "RECEIVE_MMS", "RECEIVE_WAP_PUSH", // the SMS app
            "READ_CONTACTS", "READ_PHONE_STATE", // names and SIMs
            "POST_NOTIFICATIONS", "SCHEDULE_EXACT_ALARM", "RECEIVE_BOOT_COMPLETED", "VIBRATE", "USE_BIOMETRIC", // reminders and the lock
            "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_DATA_SYNC", "WAKE_LOCK", "ACCESS_NETWORK_STATE", // long work, and "Wi-Fi only"
        ).map { "android.permission.$it" } + "${app.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" // of androidx.core, for this app alone
        val online = if (com.dhananjaytech.messages.backup.BuildConfig.DRIVE_CLIENT_ID.isEmpty()) emptyList() else listOf("android.permission.INTERNET")
        val asked = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertEquals((known + online).sorted(), asked.toList().sorted())
    }

    /** Android's own reader of the file, so the rule is what a phone makes of it. */
    @Test fun httpsWorksForGooglesAddressesOnly() {
        assertEquals("network_security_config", app.resources.getResourceEntryName(ReflectionHelpers.getField(app.applicationInfo, "networkSecurityConfigRes")))
        val android = "android.security.net.config"
        val source = ReflectionHelpers.callConstructor(Class.forName("$android.ManifestConfigSource"), ClassParameter.from(Context::class.java, app))
        val rules = ReflectionHelpers.callConstructor(Class.forName("$android.ApplicationConfig"), ClassParameter.from(Class.forName("$android.ConfigSource"), source))
        fun trusted(host: String): Int {
            val rule = ReflectionHelpers.callInstanceMethod<Any>(rules, "getConfigForHostname", ClassParameter.from(String::class.java, host))
            assertEquals(host, false, ReflectionHelpers.callInstanceMethod(rule, "isCleartextTrafficPermitted"))
            return ReflectionHelpers.getField<List<Any>>(rule, "mCertificatesEntryRefs").size
        }
        assertEquals(1, trusted("www.googleapis.com"))
        assertEquals(1, trusted("googleapis.com"))
        listOf("example.org", "google.com", "googleapis.com.example.org", "examplegoogleapis.com", "192.0.2.1").forEach { assertEquals(it, 0, trusted(it)) }
    }

    @Test fun onlyOneFileOpensConnections() {
        val root = File("..").canonicalFile
        val code = listOf("app", "core", "feature").flatMap { part ->
            File(root, part).walk().onEnter { it.name != "build" && it.name != "androidTest" && !it.name.startsWith("test") }.filter { it.extension == "kt" || it.extension == "java" }.toList()
        }
        assertTrue("only ${code.size} files found", code.size > 300)
        // java.net.URI and the like only read a text.
        val network = Regex("""java\.net\.(URL\b|\w*(Connection|Socket)|\*)|javax\.net\.|android\.net\.http|WebView|DownloadManager|openConnection|okhttp|io\.ktor|cronet""")
        val found = code.filter { file -> network.containsMatchIn(file.readText()) }.map { it.relativeTo(root).invariantSeparatorsPath }
        assertEquals(listOf("core/backup/src/main/kotlin/com/dhananjaytech/messages/backup/drive/Http.kt"), found)
    }
}
